package com.smartdock.assistant.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.redisson.api.RScript;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 记忆自动记每日调用上限（P1-4，D6）：每用户每日自动记/自动整理的模型调用次数，
 * 与正常对话的回合额度分开计数（不抢 {@code AssistantDailyQuota} 的 turn 键）。
 *
 * <p>照 {@link AssistantDailyQuota} 的 Redis Lua 原子口径：先比限后 INCR（被拒不计数），
 * 首访设 26 小时 TTL（跨日界自然蒸发）；键用东八区日期。自动记/整理共用同一个人的额度。</p>
 *
 * <p>fail-closed：Redis 不可用一律不放行（返回 false + warn 日志）——自动调用是后台可放弃的
 * 锦上添花，没有配额保障的自动模型调用不做。</p>
 */
@Slf4j
@Component
public class AssistantMemoryAutoQuota {

    /** 计数 key 模板：t:<租户>:quota:memauto:<yyyyMMdd>:<用户> */
    static final String KEY_TEMPLATE = "t:%s:quota:memauto:%s:%s";
    /** 首访 TTL：26h 覆盖全时区极值，跨日界自然蒸发 */
    static final long TTL_MS = 26 * 3600_000L;
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    static final ZoneId TZ = ZoneId.of("Asia/Shanghai");

    /** 判定脚本：先比限后 INCR，超限返回 0 且不计数；首访设 TTL */
    static final String ACQUIRE_LUA = """
        local c = tonumber(redis.call('GET', KEYS[1]) or '0')
        if c >= tonumber(ARGV[1]) then return 0 end
        c = redis.call('INCR', KEYS[1])
        if c == 1 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2])) end
        return 1
        """;

    /** 抽取脚本执行口：生产走 RedisUtils + Redisson RScript，纯单测可注入假模板验证键/参数/故障分支 */
    @FunctionalInterface
    interface ScriptRunner {
        Object eval(RScript.Mode mode, String lua, RScript.ReturnType returnType,
                    List<Object> keys, List<Object> args);
    }

    private final ScriptRunner scriptRunner;

    public AssistantMemoryAutoQuota() {
        this(AssistantMemoryAutoQuota::redisEval);
    }

    AssistantMemoryAutoQuota(ScriptRunner scriptRunner) {
        this.scriptRunner = scriptRunner;
    }

    private static Object redisEval(RScript.Mode mode, String lua, RScript.ReturnType returnType,
                                    List<Object> keys, List<Object> args) {
        RScript script = RedisUtils.getClient().getScript(StringCodec.INSTANCE);
        return script.eval(mode, lua, returnType, keys, args.toArray());
    }

    static String key(String tenantId, Long userId, LocalDate day) {
        return String.format(KEY_TEMPLATE, tenantId, day.format(DAY), userId);
    }

    static String key(String tenantId, Long userId, Instant now) {
        return key(tenantId, userId, LocalDate.ofInstant(now, TZ));
    }

    /**
     * 尝试占一次今日自动调用额度。
     *
     * @param limit 每日上限（来自系统参数键 assistant.memory.auto.daily-limit，默认 60）；
     *              <=0 表示不允许任何自动调用，直接拒绝且不触发 Redis
     * @return true=已占一次（调用方必须真的发起这次模型调用）；false=到量/limit&lt;=0/Redis 故障（fail-closed）
     */
    public boolean tryAcquire(String tenantId, Long userId, int limit) {
        if (tenantId == null || tenantId.isBlank() || userId == null || limit <= 0) {
            return false;
        }
        String counterKey = key(tenantId, userId, LocalDate.now(TZ));
        try {
            // PD-2 裸键契约（同 AssistantDailyQuota）：ignore 包住防流线程/请求线程键前缀形态错位
            Object result = TenantHelper.ignore(() -> scriptRunner.eval(RScript.Mode.READ_WRITE, ACQUIRE_LUA,
                RScript.ReturnType.INTEGER, List.of(counterKey),
                List.of(String.valueOf(limit), String.valueOf(TTL_MS))));
            if (result instanceof Number number) {
                return number.longValue() == 1L;
            }
            return result != null && "1".equals(result.toString());
        } catch (Exception e) {
            log.warn("[MemoryAutoQuota] Redis 不可用，记忆自动记每日上限 fail-closed tenant={} user={} limit={}",
                tenantId, userId, limit, e);
            return false;
        }
    }

    /** 今日已用自动调用次数（设置页展示用；Redis 故障按 0 只读降级） */
    public long usedToday(String tenantId, Long userId) {
        if (tenantId == null || tenantId.isBlank() || userId == null) {
            return 0L;
        }
        try {
            Object value = TenantHelper.ignore(() -> scriptRunner.eval(RScript.Mode.READ_ONLY,
                "return redis.call('GET', KEYS[1]) or '0'", RScript.ReturnType.VALUE,
                List.of(key(tenantId, userId, LocalDate.now(TZ))), List.of()));
            return value == null ? 0L : Long.parseLong(value.toString());
        } catch (Exception e) {
            log.warn("[MemoryAutoQuota] 今日自动调用次数读取失败，展示按 0 降级 tenant={} user={}",
                tenantId, userId, e);
            return 0L;
        }
    }
}
