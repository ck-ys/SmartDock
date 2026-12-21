package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.domain.model.AssistantWebSearchLog;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 联网搜索配额/缓存/账本组件（业务批3-④ #17；2026-12-19 搜索增强 Q9 案1）。
 *
 * <p><b>三键原子闸</b>（{@link #trySearchReserve}）：日配额（单人覆盖 &gt; 租户默认，-1 不限仍计数、
 * 0 拒绝）+ 每回合 {@value #TURN_LIMIT} 次 + 每会话 {@value #SESSION_LIMIT} 次。顺序为
 * 「（缓存命中由工具层提前返回）→ 日 → 回合 → 会话」；单条 Lua 先把三键全读出来再判、全过才一起
 * INCR，任一超限拒绝且不对其它键加 1（被拒尝试不消耗任何额度，宁少拒不多扣）。键：
 * <ul>
 *   <li>日 {@code t:{tenant}:quota:websearch:{user}:{yyyyMMdd}}（TTL 26h）</li>
 *   <li>回合 {@code t:{tenant}:quota:websearch:turn:{user}:{runId}}（TTL 2h）</li>
 *   <li>会话 {@code t:{tenant}:quota:websearch:sess:{user}:{threadId}}（TTL 24h）</li>
 * </ul>
 * <b>fail 口径</b>（Q9 拍板）：Redis 故障/异常=明确拒绝（{@link Gate#DENIED_REDIS}，fail-closed），
 * 不再放行未计数；原 {@link Gate#PASSED_UNCOUNTED} 仅为源码兼容保留、不再返回。</p>
 *
 * <p><b>退款</b>：上游失败/超时/异常/200 非数组结构时按<b>本次计数生成的那组三键</b>原子回退
 * （{@link #refundSearch(SearchKeys)}，跨午夜不会退错天）；旧 {@link #refundSearch(String, Long, String, String)}
 * 是当刻重算键的便捷入口，仅兼容调用用。缓存命中不进任何计数、也不退款。</p>
 *
 * <p><b>缓存</b>：Redis String JSON，TTL {@value #CACHE_TTL_SECONDS} 秒（10 分钟），键由工具层
 * 按租户+脱敏词+参数算好（SHA-256）；读失败按未命中（随后限额闸仍会 fail-closed），写失败忽略。</p>
 *
 * <p><b>账本</b>：不论成功/缓存/失败/拒绝/限流都经 {@link #log(WebSearchLogData)} 写一行
 * assistant_web_search_log（WP-A 的 mapper；不存明文 key/响应体；写入失败只打日志绝不影响搜索）。</p>
 */
@Slf4j
@Component
public class AssistantWebSearchQuota {

    /** 计数 key 模板（t:{tenantId}:quota:websearch:{userId}:{yyyyMMdd}，与回合键同命名族） */
    static final String SEARCH_KEY_TEMPLATE = "t:%s:quota:websearch:%s:%s";
    /** 回合计数 key 模板（Q9：每回合 8 次，按 runId 计） */
    static final String TURN_KEY_TEMPLATE = "t:%s:quota:websearch:turn:%s:%s";
    /** 会话计数 key 模板（Q9：每会话 40 次，按 threadId 计） */
    static final String SESSION_KEY_TEMPLATE = "t:%s:quota:websearch:sess:%s:%s";
    /** 日键首访 TTL：26h 覆盖全时区极值，跨日界自然蒸发 */
    static final long TTL_MS = 26 * 3600_000L;
    /** 会话键 TTL：24h（自然跨日蒸发） */
    static final long SESSION_TTL_MS = 24 * 3600_000L;
    /** 回合键 TTL：2h（一轮最坏也到不了） */
    static final long TURN_TTL_MS = 2 * 3600_000L;
    /** 每会话搜索上限（板上 Q9 案1 常量） */
    public static final int SESSION_LIMIT = 40;
    /** 每回合搜索上限（板上 Q9 案1 常量） */
    public static final int TURN_LIMIT = 8;
    /** 同条件结果缓存 TTL（10 分钟） */
    public static final int CACHE_TTL_SECONDS = 600;
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    static final ZoneId TZ = ZoneId.of("Asia/Shanghai");

    /** 搜索判定（旧日配额三态闸）：先比限后 INCR（超限被拒不计数）+首访 TTL，单脚本原子 */
    static final String SEARCH_LUA = """
        local c = tonumber(redis.call('GET', KEYS[1]) or '0')
        if c >= tonumber(ARGV[1]) then return 0 end
        c = redis.call('INCR', KEYS[1])
        if c == 1 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2])) end
        return 1
        """;

    /**
     * 三键原子闸（Q9）：先读日/回合/会话三键 → 日（-1 跳过比限）→ 回合 → 会话 → 全过才一起 INCR+首访 TTL。
     * 返回码：1=COUNTED；2=DENIED_DAILY；3=DENIED_TURN；4=DENIED_SESSION。
     * ARGV：1=日上限 2=日TTL 3=回合上限 4=会话上限 5=回合TTL 6=会话TTL。
     */
    static final String TRIPLE_GATE_LUA = """
        local daily = tonumber(redis.call('GET', KEYS[1]) or '0')
        local turn = tonumber(redis.call('GET', KEYS[2]) or '0')
        local session = tonumber(redis.call('GET', KEYS[3]) or '0')
        local dailyLimit = tonumber(ARGV[1])
        local turnLimit = tonumber(ARGV[3])
        local sessionLimit = tonumber(ARGV[4])
        if dailyLimit ~= -1 then
          if dailyLimit <= 0 then return 2 end
          if daily >= dailyLimit then return 2 end
        end
        if turn >= turnLimit then return 3 end
        if session >= sessionLimit then return 4 end
        daily = redis.call('INCR', KEYS[1])
        if daily == 1 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2])) end
        turn = redis.call('INCR', KEYS[2])
        if turn == 1 then redis.call('PEXPIRE', KEYS[2], tonumber(ARGV[5])) end
        session = redis.call('INCR', KEYS[3])
        if session == 1 then redis.call('PEXPIRE', KEYS[3], tonumber(ARGV[6])) end
        return 1
        """;

    /** 三键回退（>0 才减；Lua 原子，跨午夜也按原键回退） */
    static final String TRIPLE_REFUND_LUA = """
        local function dec(k)
          local c = tonumber(redis.call('GET', k) or '0')
          if c > 0 then redis.call('DECR', k) end
        end
        dec(KEYS[1])
        dec(KEYS[2])
        dec(KEYS[3])
        return 1
        """;

    /**
     * 额度三级管控批（Q12=1）：<b>「不限」记号</b>——只给联网列（回合列不给，-1 会在
     * {@code AssistantDailyQuota.tryTurn} 里被当成 0 急停抛 503）。
     * 与 {@code AssistantUserQuotaService.UNLIMITED_CREDIT} 同值同义（积分列也用 -1）。
     */
    public static final int UNLIMITED_WEBSEARCH = -1;

    /** 不限档的计数脚本：只 INCR 不比限（状态卡仍要显示今天搜了多少次） */
    static final String SEARCH_COUNT_LUA = """
        local c = redis.call('INCR', KEYS[1])
        if c == 1 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1])) end
        return c
        """;

    /** 一次计数/退款绑定的一组键（计数当时生成，退款原样回传——跨午夜退的是原日键） */
    public record SearchKeys(String daily, String turn, String session) {
    }

    /** 闸判定结果 + 本次使用的键（COUNTED 后失败退款用） */
    public record SearchDecision(Gate gate, SearchKeys keys) {
    }

    /**
     * 搜索闸判定（细分态）：补偿链只认 COUNTED。
     * PASSED_UNCOUNTED 仅为旧源码兼容保留，不再返回（Q9：Redis 故障改为显式拒绝）。
     */
    public enum Gate {
        /** 已计数放行——上游失败时调用方可 refundSearch 补偿 */
        COUNTED,
        /** fail-open 放行未计数（Redis 故障窗）——旧语义，已停用，不再返回 */
        @Deprecated
        PASSED_UNCOUNTED,
        /** 旧调用方兼容态：日配额拒绝（新方法返回 DENIED_DAILY） */
        DENIED,
        /** 今日已用完或额度为 0——本次未计数 */
        DENIED_DAILY,
        /** 本回合已达上限——本次未计数 */
        DENIED_TURN,
        /** 本会话已达上限——本次未计数 */
        DENIED_SESSION,
        /** 计数服务（Redis）不可用——fail-closed 拒绝 */
        DENIED_REDIS
    }

    /** 搜索账本行（§3.4 字段；不存明文 key / 响应体；turnKey=runId） */
    public record WebSearchLogData(
        String tenantId, Long userId, String threadId, String runId,
        String queryHash, String queryMasked, int countRequested, String freshness,
        String includeJson, String excludeJson, boolean cacheHit, int resultCount,
        String status, String errorCode, boolean refunded, long latencyMs,
        Long keyId, String keySource) {
    }

    /** 搜索账本 mapper（WP-A 新建；可选注入——纯单测无参构造仍可用） */
    private AssistantWebSearchLogMapper logMapper;

    @Autowired(required = false)
    public void setLogMapper(AssistantWebSearchLogMapper logMapper) {
        this.logMapper = logMapper;
    }

    /**
     * 限额判定纯函数（与 {@link #TRIPLE_GATE_LUA} 同序同口径，供单测直测）：
     * 日（-1 不限；0 拒绝；正数比已用）→ 回合 → 会话；任一超限返回对应拒绝态。
     */
    public static Gate decide(long dailyUsed, int limit, long turnUsed, long sessionUsed) {
        if (limit != UNLIMITED_WEBSEARCH) {
            if (limit <= 0) {
                return Gate.DENIED_DAILY;
            }
            if (dailyUsed >= limit) {
                return Gate.DENIED_DAILY;
            }
        }
        if (turnUsed >= TURN_LIMIT) {
            return Gate.DENIED_TURN;
        }
        if (sessionUsed >= SESSION_LIMIT) {
            return Gate.DENIED_SESSION;
        }
        return Gate.COUNTED;
    }

    /** Lua 返回码 → Gate（纯函数）；未知码按 Redis 故障拒绝（fail-closed） */
    static Gate gateOfCode(long code) {
        return switch ((int) code) {
            case 1 -> Gate.COUNTED;
            case 2 -> Gate.DENIED_DAILY;
            case 3 -> Gate.DENIED_TURN;
            case 4 -> Gate.DENIED_SESSION;
            default -> Gate.DENIED_REDIS;
        };
    }

    /** 今日已用联网搜索次数（status 端点展示用；Redis 故障=0 只读降级） */
    public long searchesUsed(String tenantId, Long userId) {
        return readCount(tenantId, userId, "daily", searchKey(tenantId, userId));
    }

    /** 本会话已用联网搜索次数（status 端点展示 / 日志；Redis 故障=0 只读降级） */
    public long sessionUsed(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return 0;
        }
        return readCount(tenantId, userId, "sess",
            String.format(SESSION_KEY_TEMPLATE, tenantId, userId, threadId));
    }

    /** 本回合已用联网搜索次数（日志/排错用；Redis 故障=0 只读降级） */
    public long turnUsed(String tenantId, Long userId, String runId) {
        if (runId == null || runId.isBlank()) {
            return 0;
        }
        return readCount(tenantId, userId, "turn",
            String.format(TURN_KEY_TEMPLATE, tenantId, userId, runId));
    }

    private long readCount(String tenantId, Long userId, String kind, String key) {
        try {
            RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
            // PD-2 裸键契约（同 AssistantDailyQuota.turnsUsed）：读写一律 TenantHelper.ignore
            // 包住强制裸键，防「流线程写/请求线程读」前缀键形态错位读非所写
            Object v = TenantHelper.ignore(() -> script.eval(RScript.Mode.READ_ONLY,
                "return redis.call('GET', KEYS[1]) or '0'",
                RScript.ReturnType.VALUE, List.of(key)));
            return v == null ? 0 : Long.parseLong(v.toString());
        } catch (Exception e) {
            log.warn("[WebSearchQuota] {} 计数读取失败, 展示按 0 降级 tenant={} user={}", kind, tenantId, userId, e);
            return 0;
        }
    }

    /**
     * 旧日配额闸（兼容旧调用方与 p0probe 语义）：仅日键、不读写回合/会话键。
     * Redis 故障改为 fail-closed（返回 DENIED，不再放行未计数）。
     *
     * @param limit 每用户每日联网搜索上限（effectiveLimits 联网列）
     */
    public Gate trySearch(String tenantId, Long userId, int limit) {
        // 额度三级管控批（Q12=1 / Q20=1）：-1 = 不限。仍然计数（状态卡要显示今天搜了多少次），
        // 只是不比上限。**必须在 limit<=0 之前判**——旧口径「见 0 就拒」会把 -1 也变成关停，
        // 界面上写「不限」实际还在拦，正是板上说的「漏一处就是假」。
        if (limit == UNLIMITED_WEBSEARCH) {
            try {
                RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
                TenantHelper.ignore(() -> script.eval(RScript.Mode.READ_WRITE, SEARCH_COUNT_LUA,
                    RScript.ReturnType.INTEGER, List.of(searchKey(tenantId, userId)),
                    String.valueOf(TTL_MS)));
                return Gate.COUNTED;
            } catch (Exception e) {
                log.warn("[WebSearchQuota] 不限档计数失败(拒绝) tenant={} user={}", tenantId, userId, e);
                return Gate.DENIED;
            }
        }
        if (limit <= 0) {
            // 0=租户/单人侧把联网关到零（回合额度仍在）：当日全部搜索拒绝
            return Gate.DENIED;
        }
        try {
            RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
            // PD-2 裸键契约（见 searchesUsed 注释）
            Long ok = TenantHelper.ignore(() -> script.eval(RScript.Mode.READ_WRITE, SEARCH_LUA,
                RScript.ReturnType.INTEGER,
                List.of(searchKey(tenantId, userId)), String.valueOf(limit), String.valueOf(TTL_MS)));
            return ok != null && ok == 1 ? Gate.COUNTED : Gate.DENIED;
        } catch (Exception redisDown) {
            // fail-closed：计数服务故障不再放行未计数
            log.warn("[WebSearchQuota] Redis 不可用, 旧日配额闸拒绝(fail-closed) tenant={} user={}", tenantId, userId, redisDown);
            return Gate.DENIED;
        }
    }

    /** 三键判定（新工具路径）：日 → 回合 → 会话原子判定并计数，返回细分 Gate + 本次键 */
    public SearchDecision trySearchReserve(String tenantId, Long userId, String threadId, String runId, int limit) {
        SearchKeys keys = keysOf(tenantId, userId, threadId, runId);
        // 0（或其它非 -1 的负值）= 租户/单人侧关停：直接拒绝、不触 Redis
        if (limit != UNLIMITED_WEBSEARCH && limit <= 0) {
            return new SearchDecision(Gate.DENIED_DAILY, keys);
        }
        try {
            RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
            // PD-2 裸键契约：ignore 包住强制裸键（见 searchesUsed 注释）
            Long code = TenantHelper.ignore(() -> script.eval(RScript.Mode.READ_WRITE, TRIPLE_GATE_LUA,
                RScript.ReturnType.INTEGER, List.of(keys.daily(), keys.turn(), keys.session()),
                String.valueOf(limit), String.valueOf(TTL_MS), String.valueOf(TURN_LIMIT),
                String.valueOf(SESSION_LIMIT), String.valueOf(TURN_TTL_MS), String.valueOf(SESSION_TTL_MS)));
            Gate gate = code == null ? Gate.DENIED_REDIS : gateOfCode(code);
            return new SearchDecision(gate, keys);
        } catch (Exception redisDown) {
            // fail-closed：Redis 故障明确拒绝，不放行未计数
            log.warn("[WebSearchQuota] Redis 不可用, 三键搜索闸拒绝(fail-closed) tenant={} user={} thread={} run={}",
                tenantId, userId, threadId, runId, redisDown);
            return new SearchDecision(Gate.DENIED_REDIS, keys);
        }
    }

    /** 三键判定只取 Gate 的简写 */
    public Gate trySearch(String tenantId, Long userId, String threadId, String runId, int limit) {
        return trySearchReserve(tenantId, userId, threadId, runId, limit).gate();
    }

    /** 生成计数键（计数当时调用一次并随 SearchDecision 带出，退款原样回传） */
    public SearchKeys keysOf(String tenantId, Long userId, String threadId, String runId) {
        String day = LocalDate.now(TZ).format(DAY);
        return new SearchKeys(
            String.format(SEARCH_KEY_TEMPLATE, tenantId, userId, day),
            String.format(TURN_KEY_TEMPLATE, tenantId, userId, runId == null ? "" : runId),
            String.format(SESSION_KEY_TEMPLATE, tenantId, userId, threadId == null ? "" : threadId));
    }

    /**
     * 搜索补偿（三键原子回退，按本次计数时的原键——跨午夜不退错天）。
     * 返回 true=回退脚本执行成功（账本 refunded=1）；false=Redis 异常未回退。
     */
    public boolean refundSearch(SearchKeys keys) {
        if (keys == null) {
            return false;
        }
        try {
            RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
            TenantHelper.ignore(() -> script.eval(RScript.Mode.READ_WRITE, TRIPLE_REFUND_LUA,
                RScript.ReturnType.INTEGER, List.of(keys.daily(), keys.turn(), keys.session())));
            return true;
        } catch (Exception e) {
            log.warn("[WebSearchQuota] 三键搜索补偿失败(可容忍, 计数偏保守)", e);
            return false;
        }
    }

    /**
     * 三键回退便捷入口（当刻按 LocalDate.now 重算日键）：仅兼容调用方用；
     * 工具层请用 {@link #refundSearch(SearchKeys)} 传计数当时那组键，避免跨午夜退错天。
     */
    public void refundSearch(String tenantId, Long userId, String threadId, String runId) {
        refundSearch(keysOf(tenantId, userId, threadId, runId));
    }

    /** 搜索补偿（旧日配额单键版，兼容旧调用方）：只回退日键 */
    public void refundSearch(String tenantId, Long userId) {
        try {
            RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
            TenantHelper.ignore(() -> script.eval(RScript.Mode.READ_WRITE,
                "local c = tonumber(redis.call('GET', KEYS[1]) or '0')" +
                    " if c > 0 then redis.call('DECR', KEYS[1]) end return 1",
                RScript.ReturnType.INTEGER, List.of(searchKey(tenantId, userId))));
        } catch (Exception e) {
            log.warn("[WebSearchQuota] 搜索补偿失败(可容忍, 计数偏保守) tenant={} user={}", tenantId, userId);
        }
    }

    /**
     * 读搜索缓存（Redis String JSON；异常按未命中返回 null——随后限额闸会 fail-closed）。
     */
    public String getCache(String cacheKey) {
        if (cacheKey == null || cacheKey.isBlank()) {
            return null;
        }
        try {
            return TenantHelper.ignore(() -> {
                RBucket<String> bucket = RedisUtils.getClient().getBucket(cacheKey, StringCodec.INSTANCE);
                return bucket.get();
            });
        } catch (Exception e) {
            log.warn("[WebSearchQuota] 搜索缓存读取失败(按未命中) key={}: {}", cacheKey, e.getMessage());
            return null;
        }
    }

    /** 写搜索缓存（Redis String JSON，TTL 10 分钟）；异常忽略，不影响搜索 */
    public void putCache(String cacheKey, String json) {
        if (cacheKey == null || cacheKey.isBlank() || json == null) {
            return;
        }
        try {
            TenantHelper.ignore(() -> {
                RBucket<String> bucket = RedisUtils.getClient().getBucket(cacheKey, StringCodec.INSTANCE);
                bucket.set(json, Duration.ofSeconds(CACHE_TTL_SECONDS));
                return null;
            });
        } catch (Exception e) {
            log.warn("[WebSearchQuota] 搜索缓存写入失败(忽略) key={}: {}", cacheKey, e.getMessage());
        }
    }

    /**
     * 写一行搜索账本（§3.4 字段）：失败只 warn，绝不影响搜索返回；不存明文 key / 响应体。
     */
    public void log(WebSearchLogData data) {
        if (data == null) {
            return;
        }
        AssistantWebSearchLogMapper mapper = this.logMapper;
        if (mapper == null) {
            return;
        }
        try {
            AssistantWebSearchLog row = new AssistantWebSearchLog();
            row.setTenantId(data.tenantId());
            row.setUserId(data.userId());
            row.setThreadId(data.threadId());
            row.setRunId(data.runId());
            row.setTurnKey(data.runId());
            row.setQueryHash(data.queryHash());
            row.setQueryMasked(data.queryMasked());
            row.setCountRequested(data.countRequested());
            row.setFreshness(data.freshness());
            row.setIncludeJson(data.includeJson());
            row.setExcludeJson(data.excludeJson());
            row.setCacheHit(data.cacheHit() ? "1" : "0");
            row.setResultCount(data.resultCount());
            row.setStatus(data.status());
            row.setErrorCode(data.errorCode());
            row.setRefunded(data.refunded() ? "1" : "0");
            row.setLatencyMs((int) Math.min(Integer.MAX_VALUE, Math.max(0L, data.latencyMs())));
            row.setKeyId(data.keyId());
            row.setKeySource(data.keySource());
            TenantHelper.ignore(() -> {
                mapper.insert(row);
                return null;
            });
        } catch (Exception e) {
            log.warn("[WebSearchQuota] 搜索账本写入失败(不影响搜索): {}", e.getMessage());
        }
    }

    /**
     * 管理员重置某用户今日联网次数（批③用户额度页「重置今日」联动，业务批3-④ 接线）：
     * DEL 当日键——键格式与 trySearch/searchesUsed 写读逐字同源。Redis 故障抛
     * ServiceException（管理操作不静默假装成功，与回合 resetToday 同口径）。
     */
    public void resetToday(String tenantId, Long userId) {
        try {
            TenantHelper.ignore(() -> {
                RedisUtils.getClient().getBucket(searchKey(tenantId, userId)).delete();
                return null;
            });
            log.info("[WebSearchQuota] 管理员重置今日联网次数: tenant={} user={}", tenantId, userId);
        } catch (Exception e) {
            log.error("[WebSearchQuota] 重置失败(Redis): tenant={} user={}", tenantId, userId, e);
            throw new ServiceException("重置失败：计数服务暂不可用，请稍后再试", 503);
        }
    }

    private String searchKey(String tenantId, Long userId) {
        return String.format(SEARCH_KEY_TEMPLATE, tenantId, userId, LocalDate.now(TZ).format(DAY));
    }
}
