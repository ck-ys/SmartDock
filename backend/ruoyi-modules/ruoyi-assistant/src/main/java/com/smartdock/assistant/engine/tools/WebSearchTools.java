package com.smartdock.assistant.engine.tools;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.domain.vo.AiSearchServiceVo;
import com.smartdock.service.IAiSearchService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolEmitter;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.service.ConfigService;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 联网搜索工具：web_search（2026-10-06 用户拍板接入博查 Web Search API）。
 *
 * <p><b>key 走系统参数</b>（用户要求"放系统参数随时可改"）：{@code assistant.websearch.key}，
 * 每次调用实时读取——参数为空即视为未启用，返回 DISABLED JSON（模型会转告用户功能未开放），
 * 填入 key 立即生效无需重启。注意 sys_config 有缓存口径：改值请走系统管理「参数设置」
 * 界面或 API（直改库不刷缓存）。钥匙池（ai_search_service 表）优先，表里没配再回落系统参数。</p>
 *
 * <p><b>出网脱敏</b>：搜索词出网前过 {@link AssistantPiiFilter#mask}（与模型出网装饰器同
 * 口径）——用户把手机号/身份证写进搜索词时先脱敏再发给博查。</p>
 *
 * <p><b>计费配额（业务批3-④ #17；2026-12-19 搜索增强）</b>：先读 10 分钟结果缓存（同租户 +
 * 脱敏词 + 条数 + 时间范围 + 站点集合的 SHA-256 键，命中不扣次），未命中再过 {@link AssistantWebSearchQuota}
 * 的三键原子闸（日配额 → 每回合 {@value AssistantWebSearchQuota#TURN_LIMIT} 次 → 每会话
 * {@value AssistantWebSearchQuota#SESSION_LIMIT} 次；顺序先全查再全加，任一超限不扣任何键）。
 * Redis 故障/异常=明确拒绝（fail-closed），不再放行未计数。日配额上限来自 effectiveLimits
 * 的联网列（单人覆盖 &gt; 租户默认），{@code -1}=不限仍计数，{@code 0}=未开放。上游 HTTP 失败/超时/
 * 异常/200 非数组结构时由 {@code refundSearch(SearchKeys)} 按本次计数的原三键回退（跨午夜安全）；
 * HTTP 200 正常但本地站点过滤后剩 0 条仍算已消耗一次（上游确实返回了结果，板上明确不退款）。</p>
 *
 * <p><b>站点范围（Q8A → Q7 案1）</b>：include/exclude 管道分隔域名（≤100 个）。校验通过后
 * 同时作为博查请求体的 {@code include}/{@code exclude} 字段下发（服务端过滤是否生效按计划待实测；
 * 不生效则以下游本地兜底为准），本地仍按 url 主机名做后缀匹配兜底过滤：include 指定后仅保留
 * 命中站点，exclude 剔除命中站点。域名语法非法返回 BAD_REQUEST。条数默认 {@value #DEFAULT_COUNT}、
 * 上限 {@value #MAX_COUNT}；时间范围 freshness 只认 oneDay/oneWeek/oneMonth/oneYear/noLimit，
 * 非法或空回落 noLimit。</p>
 *
 * <p><b>账本</b>：成功/缓存/失败/拒绝/限流都写一行 assistant_web_search_log（经 quota 组件的
 * log 方法落库；不存明文 key 与上游响应体；日志失败不影响搜索返回）。</p>
 *
 * <p><b>契约</b>：POST https://api.bocha.cn/v1/web-search（Bearer 鉴权，Bing 兼容响应，
 * data.webPages.value[]）。返回紧凑 JSON：query/rows（name/siteName/datePublished/summary/
 * url）/total/truncated/filteredOut/status；上游 403（余额不足）/401/410/429 等人话转告（模型
 * 可直接念给用户）；超时单独文案；上游异常返回错误 JSON 不炸会话（QueryTools 同款防御）。</p>
 */
@Slf4j
public class WebSearchTools {

    /** 系统参数 key：博查 API Key（空=未启用） */
    public static final String CONFIG_KEY = "assistant.websearch.key";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** O-3 口径：空/off/disabled 占位与非 sk- 前缀一律视为不可用 */
    public static boolean isUsableKey(String keyTrim) {
        return !keyTrim.isEmpty()
            && !keyTrim.equalsIgnoreCase("off")
            && !keyTrim.equalsIgnoreCase("disabled")
            && keyTrim.startsWith("sk-");
    }

    /**
     * 搜索 key 解析（2026-10-23 N3 拍板）：只认本租户自己的 key。
     *
     * <p>平台兜底已删除——未配置的租户就是搜索不可用，不再借用默认租户（000000）的 key，
     * 避免「没配也能搜」与账单串户。默认租户自身同样按本租户 key 解析。</p>
     *
     * <p>2026-12-19（WP-C）：改为返回 {@link IAiSearchService.PickedKey}，把本次实际选中的
     * 钥匙 id 与来源（POOL / SYS_CONFIG）一路带到回报、资源包计数与账本——账本只记 key_id，
     * 绝不记明文 key。</p>
     */
    private IAiSearchService.PickedKey resolveSearchKey(String tenantId) {
        // 额度三级管控批（Q16=1）：新表（ai_search_service）填了就用它——那是「钥匙管理」页上
        // 管理员看得见的那一份；没填仍回落到系统参数，存量租户零影响。
        if (searchService != null) {
            try {
                IAiSearchService.PickedKey picked =
                    normalizePickedKey(searchService.pickKey(tenantId, "BOCHA"));
                if (picked != null) {
                    return picked;
                }
            } catch (Exception e) {
                log.warn("[smartdock-assistant] 搜索服务表读 key 失败, 回落系统参数 tenant={}", tenantId, e);
            }
        }
        // 2026-11-11 STEP02：走先存后还的包装——裸 dynamic 在登录线程上会删掉「切换单位」持久态
        String key = com.smartdock.assistant.engine.core.AssistantTenantScope.call(
            tenantId, () -> configService.getConfigValue(CONFIG_KEY));
        return sysConfigPickedKey(key);
    }

    /** 钥匙池选中结果的归一化（纯函数）：非 sk- 前缀/空白一律视为无可用 key，返回 null 走回落 */
    static IAiSearchService.PickedKey normalizePickedKey(IAiSearchService.PickedKey picked) {
        if (picked == null || picked.apiKey() == null) {
            return null;
        }
        String keyTrim = picked.apiKey().trim();
        if (!isUsableKey(keyTrim)) {
            return null;
        }
        String source = picked.source() == null || picked.source().isBlank()
            ? IAiSearchService.PickedKey.SOURCE_POOL : picked.source();
        return new IAiSearchService.PickedKey(keyTrim, picked.keyId(), source);
    }

    /** 系统参数兜底结果（纯函数）：key_id=null、key_source=SYS_CONFIG */
    static IAiSearchService.PickedKey sysConfigPickedKey(String rawKey) {
        String keyTrim = rawKey == null ? "" : rawKey.trim();
        return new IAiSearchService.PickedKey(isUsableKey(keyTrim) ? keyTrim : "", null,
            IAiSearchService.PickedKey.SOURCE_SYS_CONFIG);
    }

    /**
     * 注册闸用：指定租户是否已配置可用搜索 key（租户为空按未配置处理，失败即关闭）。
     *
     * <p>N3 三审回修（2026-10-23）：租户必须由调用方显式传入——建 agent 的 supplier 跑在
     * 响应式线程池，没有 Sa-Token 上下文，{@code TenantHelper.getTenantId()} 恒为 null，
     * 原实现会让联网搜索对所有人生效不了。</p>
     */
    public static boolean hasUsableTenantKey(ConfigService configService, String tenantId) {
        return hasUsableKeyForTenant(tenantId, () -> readTenantKey(configService, tenantId));
    }

    /** 读指定租户的 key（失败返回空串；租户为空不读）。 */
    public static String readTenantKey(ConfigService configService, String tenantId) {
        if (configService == null || tenantId == null || tenantId.isBlank()) {
            return "";
        }
        // 租户开关的判定与取 key 分开 try：纯单测没有 Spring 上下文，isEnable 会抛异常，
        // 此时按“租户功能未启用”直接读配置（生产环境恒启用，行为不受影响）
        boolean tenantEnabled = false;
        try {
            tenantEnabled = org.dromara.common.tenant.helper.TenantHelper.isEnable();
        } catch (Exception ignored) {
            // 无 Spring 上下文
        }
        try {
            // 2026-11-11 STEP02：同 resolveSearchKey，切租户读 key 必须把「切换单位」态还回去
            String key = tenantEnabled
                ? com.smartdock.assistant.engine.core.AssistantTenantScope.call(
                    tenantId, () -> configService.getConfigValue(CONFIG_KEY))
                : configService.getConfigValue(CONFIG_KEY);
            return key == null ? "" : key.trim();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 注册闸纯函数：开关开着、租户明确、且该租户 key 可用才注册。
     * key 读取由调用方延迟提供（开关关/租户空时不碰数据库）。
     *
     * <p>2026-12-19：三参重载保持只读系统参数口径（兼容既有调用方）；需要同时看钥匙池的
     * 注册面走四参重载。</p>
     */
    public static boolean shouldRegisterWebSearch(boolean switchOn, String tenantId,
                                                  Supplier<String> keyReader) {
        return shouldRegisterWebSearch(switchOn, tenantId, keyReader, null);
    }

    /**
     * 注册闸（含钥匙池，2026-12-19）：开关开着、租户明确，且「系统参数 key 可用」或
     * 「钥匙池（ai_search_service）有启用的可用 BOCHA 钥匙」任一成立即注册。判断失败
     * 一律不注册（fail-closed）。
     *
     * <p>为什么钥匙池探测不用 {@link IAiSearchService#pickKey}：pickKey 走
     * {@code SearchKeyPool.pick} 轮询——会推进轮询序号并改写 lastPickedId，属于选路副作用，
     * 不能拿来当"有没有 key"的探测；这里改用无副作用的 {@link IAiSearchService#list(String)}
     * 只读行（VO 出参带 hasKey/enabled/provider）。</p>
     */
    public static boolean shouldRegisterWebSearch(boolean switchOn, String tenantId,
                                                  java.util.function.Supplier<String> keyReader,
                                                  IAiSearchService searchService) {
        if (!switchOn) {
            return false;
        }
        return hasUsableKeyForTenant(tenantId, keyReader)
            || hasUsablePoolKey(searchService, tenantId);
    }

    /**
     * 钥匙池是否有可用 BOCHA 钥匙（只读探测，fail-closed：null/空白/异常/无匹配行均 false）。
     * 只认 provider=BOCHA、enabled=1、hasKey=true 的行；密钥前缀等可用性校验留在执行期
     * {@link #normalizePickedKey}，这里不取明文、不碰轮询状态。
     */
    static boolean hasUsablePoolKey(IAiSearchService searchService, String tenantId) {
        if (searchService == null || tenantId == null || tenantId.isBlank()) {
            return false;
        }
        try {
            List<AiSearchServiceVo> rows = searchService.list(tenantId);
            if (rows == null || rows.isEmpty()) {
                return false;
            }
            for (AiSearchServiceVo row : rows) {
                if (row == null) {
                    continue;
                }
                if (!BOCHA_PROVIDER.equalsIgnoreCase(row.getProvider())) {
                    continue;
                }
                if (!"1".equals(row.getEnabled())) {
                    continue;
                }
                if (Boolean.TRUE.equals(row.getHasKey())) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean hasUsableKeyForTenant(String tenantId,
                                                 java.util.function.Supplier<String> keyReader) {
        if (tenantId == null || tenantId.isBlank()) {
            return false;
        }
        try {
            String key = keyReader.get();
            return isUsableKey(key == null ? "" : key.trim());
        } catch (Exception e) {
            return false;
        }
    }

    private static final String ENDPOINT = "https://api.bocha.cn/v1/web-search";
    /** Q7 案1：默认 10 条、上限 20 条（count 夹在 1–20） */
    static final int MAX_COUNT = 20;
    static final int DEFAULT_COUNT = 10;
    /** 站点范围列表域名数上限（Q8A 定稿 100） */
    private static final int MAX_SITES = 100;
    /** 时间范围取值（博查 freshness）；未知/空一律回落 noLimit */
    static final String FRESHNESS_NO_LIMIT = "noLimit";
    static final Set<String> FRESHNESS_VALUES =
        Set.of("oneDay", "oneWeek", "oneMonth", "oneYear", FRESHNESS_NO_LIMIT);
    private static final String BOCHA_PROVIDER = "BOCHA";

    private final ToolIdentity identity;
    /** 搜索账本归属租户（= 会话所在租户，动态优先；null 回落 identity 登录租户）。
     *  配额/钥匙/缓存仍按 identity 登录租户口径；账本行按会话租户落库，个人清除/租户注销才删得到。 */
    private String ledgerTenantId;
    private final ConfigService configService;
    private final AssistantPiiFilter piiFilter;
    /** 测试可注入短超时；生产走 ToolContracts.DEFAULT_TIMEOUT_MS */
    private final long timeoutMs;
    /** 联网配额 + 缓存 + 账本（三键原子闸 / 缓存读写 / 搜索账本行） */
    private final AssistantWebSearchQuota webSearchQuota;
    /** 限额源（单人覆盖>租户默认，批③三层合成唯一出口） */
    private final AssistantUserQuotaService quotaService;

    /**
     * 额度三级管控批（Q16=1）：搜索服务表——成功搜一次给资源包估算 +1，
     * 并优先从这里读 key（新表填了就用新表的，没填仍走系统参数，存量租户零影响）。
     * null = 不接（单测/未注入，行为与老版本一致）。
     */
    private IAiSearchService searchService;

    /** Q16=1：链式注入（构造器签名不动，单测与侧车零改动） */
    public WebSearchTools searchService(IAiSearchService svc) {
        this.searchService = svc;
        return this;
    }

    /** 账本归属租户（会话所在租户，动态优先）：只影响账本行 tenant_id，不改配额/钥匙/缓存租户口径 */
    public WebSearchTools ledgerTenantId(String tenantId) {
        this.ledgerTenantId = tenantId == null || tenantId.isBlank() ? null : tenantId;
        return this;
    }

    /** 上游调用结果（status + body；测试桩用） */
    record UpstreamResponse(int status, String body) {
    }

    /** 上游送信器（测试可替换；生产默认走 Hutool 同步 POST） */
    @FunctionalInterface
    interface UpstreamCaller {
        UpstreamResponse call(String apiKey, byte[] requestBody) throws Exception;
    }

    private UpstreamCaller upstreamCaller = this::callUpstream;

    /** 测试链式注入（构造器签名不变）：默认走博查 HTTP，单测可换内存桩验证请求体/失败退款口径 */
    WebSearchTools upstreamCaller(UpstreamCaller caller) {
        if (caller != null) {
            this.upstreamCaller = caller;
        }
        return this;
    }

    private UpstreamResponse callUpstream(String apiKey, byte[] requestBody) throws Exception {
        try (HttpResponse hr = HttpRequest.post(ENDPOINT)
            .header("Authorization", "Bearer " + apiKey)
            .header("Content-Type", "application/json")
            .body(requestBody)
            .timeout((int) timeoutMs)
            .execute()) {
            return new UpstreamResponse(hr.getStatus(), hr.body());
        }
    }

    /**
     * 多把钥匙 Q3=1：本次搜索成功 → 清掉这把的冷却（显式带本次实际使用的 keyId）。
     * 回报失败绝不影响搜索结果的返回（钥匙池只是调度优化）。
     */
    private void reportPoolSuccess(String tenantId, Long keyId) {
        if (searchService == null) {
            return;
        }
        try {
            searchService.reportSearchResult(tenantId, BOCHA_PROVIDER, null, keyId);
        } catch (Exception e) {
            log.debug("[smartdock-assistant] 搜索钥匙池成功回报失败(忽略): {}", e.getMessage());
        }
    }

    /**
     * 多把钥匙 Q3=1：本次搜索因上游状态码失败 → 让钥匙池按码冷却这把（显式 keyId）。
     * 只把 HTTP 状态码包成异常传过去，由 SearchKeyPool.classify 统一判定
     * （429→10 分钟、401/402/403→30 分钟、其它不冷却）。
     */
    private void reportPoolFailure(String tenantId, Long keyId, int httpStatus) {
        if (searchService == null) {
            return;
        }
        try {
            searchService.reportSearchResult(tenantId, BOCHA_PROVIDER,
                new java.io.IOException("web_search upstream HTTP " + httpStatus), keyId);
        } catch (Exception e) {
            log.debug("[smartdock-assistant] 搜索钥匙池失败回报失败(忽略): {}", e.getMessage());
        }
    }

    public WebSearchTools(ToolIdentity identity, ConfigService configService, AssistantPiiFilter piiFilter,
                          AssistantWebSearchQuota webSearchQuota, AssistantUserQuotaService quotaService) {
        this(identity, configService, piiFilter, webSearchQuota, quotaService, ToolContracts.DEFAULT_TIMEOUT_MS);
    }

    public WebSearchTools(ToolIdentity identity, ConfigService configService, AssistantPiiFilter piiFilter,
                          AssistantWebSearchQuota webSearchQuota, AssistantUserQuotaService quotaService,
                          long timeoutMs) {
        this.identity = identity;
        this.configService = configService;
        this.piiFilter = piiFilter;
        this.webSearchQuota = webSearchQuota;
        this.quotaService = quotaService;
        this.timeoutMs = timeoutMs;
    }

    /**
     * 无 emitter / 无 RuntimeContext 的兼容入口（单测直入 / 旧调用）：行为与带 ctx 版本完全一致，
     * 只是拿不到会话/回合锚（threadId/runId 记为空串）。
     */
    public String webSearch(String query, Integer count, String freshness, String include, String exclude) {
        return webSearch(null, null, query, count, freshness, include, exclude);
    }

    /** 带 emitter、无 ctx 的兼容入口（测试同款） */
    public String webSearch(ToolEmitter emitter, String query, Integer count, String freshness,
                            String include, String exclude) {
        return webSearch(null, emitter, query, count, freshness, include, exclude);
    }

    @Tool(name = "web_search",
        description = "联网搜索公开网络信息（博查搜索引擎）。适用于系统内没有的实时或外部知识："
            + "新闻、天气、政策、公开资料、常识等。返回网页列表（标题/来源/日期/摘要/链接）。"
            + "任务/待办/催办等系统内数据禁止用本工具，请用对应查询工具。",
        readOnly = true)
    public String webSearch(
        RuntimeContext ctx,
        ToolEmitter emitter,
        @ToolParam(name = "query", description = "搜索关键词，1~100 字")
        String query,
        @ToolParam(name = "count", required = false, description = "返回条数 1-" + MAX_COUNT + "，缺省 " + DEFAULT_COUNT)
        Integer count,
        @ToolParam(name = "freshness", required = false,
            description = "结果时间范围：oneDay/oneWeek/oneMonth/oneYear/noLimit，缺省 noLimit")
        String freshness,
        @ToolParam(name = "include", required = false,
            description = "只保留这些站点的结果，管道分隔域名，如 a.com|b.com，最多 " + MAX_SITES + " 个；可与 exclude 同时使用（先剔除再只留）")
        String include,
        @ToolParam(name = "exclude", required = false,
            description = "剔除这些站点的结果，管道分隔域名，如 a.com|b.com，最多 " + MAX_SITES + " 个；可与 include 同时使用（先剔除再只留）")
        String exclude) {

        long startNanos = System.nanoTime();
        ObjectNode out = MAPPER.createObjectNode();
        // 二站② AU-48：时间锚——搜索结果是「取数时点」的快照，模型后续引用须知口径
        out.put("asOf", ToolSupport.nowIso());
        String tenantId = identity.getTenantId();
        String ledgerTenant = ledgerTenantId == null || ledgerTenantId.isBlank() ? tenantId : ledgerTenantId;
        Long userId = identity.getUserId();
        // 会话/回合锚（子体上下文用父会话锚，防止子体各开一套计数键）
        String threadId = anchorThreadId(ctx);
        String runId = anchorRunId(ctx);
        int countRequested = normalizeCount(count);
        String freshnessNormalized = normalizeFreshness(freshness);
        String rawQuery = query == null ? "" : query.trim();
        // 脱敏后的搜索词：既做出网词/缓存键，也进账本（≤200 字，不落明文 PII）。
        // 2026-12-19 fail-closed：脱敏校验通过后才赋值，无法脱敏时保持空串并提前返回。
        String maskedQuery = "";

        String includeJson = null;
        String excludeJson = null;
        boolean logCacheHit = false;
        int logResultCount = 0;
        String logStatus = "ERROR";
        String logErrorCode = null;
        boolean logRefunded = false;
        Long keyId = null;
        String keySource = null;
        // 补偿锚：只有过完三键闸（已计数）后的失败才退款——前置环节异常误退会错扣既有计数。
        // quotaKeys 必须是计数当时生成的那组键（跨午夜退款仍落在原来那一天）。
        boolean counted = false;
        AssistantWebSearchQuota.SearchKeys quotaKeys = null;

        try {
            // 1) 解析本次钥匙：表钥匙池优先，系统参数兜底；只记 id/source，不记明文 key
            IAiSearchService.PickedKey picked = resolveSearchKey(tenantId);
            String keyTrim = picked.apiKey();
            keyId = picked.keyId();
            keySource = picked.source();
            if (!isUsableKey(keyTrim)) {
                out.put("status", "DISABLED");
                out.put("message", "联网搜索未启用：本租户还没有配置可用的搜索服务密钥（系统参数 "
                    + CONFIG_KEY + "，博查 key 以 sk- 开头；填 off 可随时关停）。请转告用户该功能暂不可用，不要重试。");
                logStatus = "DISABLED";
                return ToolSupport.secureJson(out, identity);
            }
            // 2) 搜索词校验（≤100 字，超长/空直接 BAD_REQUEST，不打无效请求出网）
            if (rawQuery.isEmpty() || rawQuery.length() > 100) {
                out.put("status", "BAD_REQUEST");
                out.put("message", "搜索词须为 1~100 字");
                logStatus = "BAD_REQUEST";
                return ToolSupport.secureJson(out, identity);
            }
            // 2b) 出网前 PII 脱敏（fail-closed）：piiFilter 未装配 / 抛异常 / 返回 null 时不得把
            // 原始查询词发往上游或写入缓存/账本——直接返回错误，不扣额度不出网
            String maskedRaw = safeMaskOrNull(truncate(rawQuery, 200), tenantId);
            if (maskedRaw == null) {
                out.put("status", "ERROR");
                out.put("message", "脱敏服务暂不可用，为保护隐私本次搜索已中止，请稍后再试");
                logStatus = "ERROR";
                logErrorCode = "pii_mask_unavailable";
                return ToolSupport.secureJson(out, identity);
            }
            maskedQuery = truncate(maskedRaw, 200);
            // 3) 站点范围参数校验（Q8A）：语法非法/超量直接 BAD_REQUEST
            List<String> includeSites = parseSites(include);
            includeJson = siteListJson(include, includeSites);
            if (include != null && includeSites == null) {
                out.put("status", "BAD_REQUEST");
                out.put("message", "include 域名列表格式不对：管道分隔的纯域名（如 a.com|b.com），最多 " + MAX_SITES + " 个");
                logStatus = "BAD_REQUEST";
                return ToolSupport.secureJson(out, identity);
            }
            List<String> excludeSites = parseSites(exclude);
            excludeJson = siteListJson(exclude, excludeSites);
            if (exclude != null && excludeSites == null) {
                out.put("status", "BAD_REQUEST");
                out.put("message", "exclude 域名列表格式不对：管道分隔的纯域名（如 a.com|b.com），最多 " + MAX_SITES + " 个");
                logStatus = "BAD_REQUEST";
                return ToolSupport.secureJson(out, identity);
            }

            String effective = maskedQuery;

            // 4) 缓存（先于限额判定）：命中返回完整结果 JSON + cached:true（保留原 asOf），不扣次
            String cacheKey = cacheKey(tenantId, effective, countRequested, freshnessNormalized,
                includeSites, excludeSites);
            String cachedJson = readCacheSafe(cacheKey);
            if (cachedJson != null) {
                try {
                    JsonNode cached = MAPPER.readTree(cachedJson);
                    if (cached != null && cached.isObject()) {
                        ObjectNode cachedObj = (ObjectNode) cached;
                        cachedObj.put("cached", true);
                        out = cachedObj;
                        logCacheHit = true;
                        logStatus = "CACHED";
                        logResultCount = cachedObj.path("rows").isArray()
                            ? cachedObj.path("rows").size() : cachedObj.path("total").asInt(0);
                        return ToolSupport.secureJson(out, identity);
                    }
                } catch (Exception ignore) {
                    // 缓存内容损坏按未命中处理（随后走限额 + 上游）
                }
            }

            // 5) 计费配额闸：0/-1/正数语义同前（0=未开放，-1=不限仍计数）
            int limit = quotaService.billingAwareLimits(tenantId, userId).websearchLimit();
            if (limit <= 0 && limit != AssistantWebSearchQuota.UNLIMITED_WEBSEARCH) {
                out.put("status", "DISABLED");
                out.put("message", "联网搜索当前未开放（额度为 0），请联系管理员在「管理 → 规则与预算」调整后再试。请转告用户。");
                logStatus = "DISABLED";
                return ToolSupport.secureJson(out, identity);
            }
            AssistantWebSearchQuota.SearchDecision decision = webSearchQuota == null
                ? null
                : webSearchQuota.trySearchReserve(tenantId, userId, threadId, runId, limit);
            AssistantWebSearchQuota.Gate gate =
                decision == null ? AssistantWebSearchQuota.Gate.DENIED_REDIS : decision.gate();
            if (gate == null) {
                gate = AssistantWebSearchQuota.Gate.DENIED_REDIS;
            }
            if (gate == AssistantWebSearchQuota.Gate.DENIED_DAILY || gate == AssistantWebSearchQuota.Gate.DENIED) {
                out.put("status", "LIMIT");
                out.put("message", "今日联网搜索次数已用完（每人每天 " + limit
                    + " 次），明日 0 点自动恢复；如需提前恢复请联系管理员在「管理 → 规则与预算 → 每人每天额度」重置。请转告用户，不要重试。");
                logStatus = "LIMIT";
                return ToolSupport.secureJson(out, identity);
            }
            if (gate == AssistantWebSearchQuota.Gate.DENIED_TURN) {
                out.put("status", "LIMIT");
                out.put("message", "本轮联网搜索次数已达上限（每回合最多 " + AssistantWebSearchQuota.TURN_LIMIT
                    + " 次），请基于已有搜索结果继续回答，或在下一轮再试；不要在本轮重试。");
                logStatus = "LIMIT";
                return ToolSupport.secureJson(out, identity);
            }
            if (gate == AssistantWebSearchQuota.Gate.DENIED_SESSION) {
                out.put("status", "LIMIT");
                out.put("message", "本会话联网搜索次数已达上限（每会话最多 " + AssistantWebSearchQuota.SESSION_LIMIT
                    + " 次），请转告用户新开一个会话，或联系管理员调整额度；不要重试。");
                logStatus = "LIMIT";
                return ToolSupport.secureJson(out, identity);
            }
            if (gate != AssistantWebSearchQuota.Gate.COUNTED) {
                // DENIED_REDIS / 已停用的 PASSED_UNCOUNTED / 未知值：fail-closed 明确拒绝
                out.put("status", "DENIED");
                out.put("message", "计数服务暂不可用，请稍后再试");
                logStatus = "ERROR";
                logErrorCode = "redis_down";
                return ToolSupport.secureJson(out, identity);
            }
            counted = true;
            quotaKeys = decision.keys();

            ObjectNode body = buildRequestBody(effective, countRequested, freshnessNormalized,
                includeSites, excludeSites);

            // D6 Q3：同步请求最长 10 秒，先告诉用户“在搜什么”；结果出来再报条数。
            // 只发开始/结束两帧，不是周期刷屏，无需额外节流；帧失败不影响搜索。
            emitProgress(emitter, "正在搜索「" + abbreviate(maskedQuery, 40) + "」");

            UpstreamResponse resp = upstreamCaller.call(keyTrim, MAPPER.writeValueAsBytes(body));
            if (resp == null || resp.status() != 200) {
                int statusCode = resp == null ? 0 : resp.status();
                // 失败不占用户额度：上游没给结果就按本次原三键回退（用户不为「没搜到」买单）
                if (counted) {
                    counted = false;
                    logRefunded = refundOnce(quotaKeys);
                }
                // 多把钥匙 Q3=1：让钥匙池按状态码冷却这把（429 歇 10 分钟 / 401 歇 30 分钟）
                reportPoolFailure(tenantId, keyId, statusCode);
                out.put("status", "UPSTREAM_ERROR");
                out.put("message", describeHttpFailure(statusCode));
                logStatus = "UPSTREAM_ERROR";
                logErrorCode = String.valueOf(statusCode);
                // 日志只记状态码/阶段，不记响应体（可能含上游 PII/敏感内容）
                log.warn("[smartdock-assistant] web_search 上游非 200(已补偿额度): status={}", statusCode);
                return ToolSupport.secureJson(out, identity);
            }

            String respBody = resp.body() == null ? "" : resp.body();
            JsonNode root = MAPPER.readTree(respBody);
            JsonNode pages = root == null ? null : root.path("data").path("webPages").path("value");
            // 200 但结构异常（网关改写/上游业务错误体）：按上游失败补偿口径退款，
            // 不当「成功 0 条」静默扣次（dspro P2-3——用户不为「没搜到」买单的口径要盖到空结构）
            if (pages == null || !pages.isArray()) {
                if (counted) {
                    counted = false;
                    logRefunded = refundOnce(quotaKeys);
                }
                // 上游 HTTP 200 但内容异常：不算钥匙的错（钥匙是好的），不冷却——报成功清掉历史冷却
                reportPoolSuccess(tenantId, keyId);
                out.put("status", "UPSTREAM_ERROR");
                out.put("message", "搜索服务返回了无法解析的响应（HTTP 200 但内容异常），本次不消耗联网次数，请稍后再试。");
                logStatus = "UPSTREAM_ERROR";
                // 日志只记阶段，不记响应体（可能含上游 PII/敏感内容）
                log.warn("[smartdock-assistant] web_search 上游 200 空结构(已补偿额度)");
                return ToolSupport.secureJson(out, identity);
            }
            out.put("status", "OK");
            // 多把钥匙 Q3=1：这次调用成功，清掉这把钥匙的冷却（健康钥匙提前回池）
            reportPoolSuccess(tenantId, keyId);
            // 额度三级管控批（Q16=1）：资源包估算计数——只在**成功**这一次加（上游失败上面已 refund，
            // 不该让企业为一个没搜到的结果扣包次数）。失败不影响本次搜索（估算以厂商后台为准）
            if (searchService != null) {
                searchService.countSearch(tenantId, BOCHA_PROVIDER, keyId);
            }
            out.put("query", effective);
            ArrayNode rows = out.putArray("rows");
            int added = 0;
            int filteredOut = 0;
            for (JsonNode p : pages) {
                if (added >= countRequested) {
                    break;
                }
                String url = p.path("url").asText("");
                if (!siteAllowed(url, includeSites, excludeSites)) {
                    filteredOut++;
                    continue;
                }
                ObjectNode row = rows.addObject();
                row.put("name", p.path("name").asText(""));
                row.put("siteName", p.path("siteName").asText(""));
                row.put("datePublished", p.path("datePublished").asText(""));
                String summary = p.path("summary").asText("");
                row.put("summary", summary.isBlank() ? p.path("snippet").asText("") : summary);
                row.put("url", url);
                added++;
            }
            out.put("total", added);
            out.put("filteredOut", filteredOut);
            out.put("truncated", pages.size() > added + filteredOut);
            logStatus = "OK";
            logResultCount = added;
            emitProgress(emitter, "已找到 " + added + " 条结果");
            // 成功结果写缓存（10 分钟复用；含 asOf 原值）；写失败不影响返回
            writeCacheSafe(cacheKey, out.toString());
            return ToolSupport.secureJson(out, identity);
        } catch (Exception e) {
            // 批I 零技术词：异常类名只进日志（排错），喂模型/用户的 message 换人话；
            // 已过配额闸（counted）的出网异常才补偿——前置环节异常未计数不退（防错退上一次）
            if (counted) {
                counted = false;
                logRefunded = refundOnce(quotaKeys);
            }
            boolean timeout = isTimeout(e);
            if (timeout) {
                out.put("status", "ERROR");
                out.put("message", "搜索超时，请稍后再试");
                logErrorCode = "timeout";
            } else {
                out.put("status", "ERROR");
                out.put("message", "搜索服务暂时不可用，请稍后再试；也可以先把问题改成问我系统内的数据");
            }
            logStatus = "ERROR";
            // 只记异常类型与超时阶段：异常 message 可能带上游响应片段（如 Jackson 解析异常），不得落日志
            log.warn("[smartdock-assistant] web_search 调用失败(不炸会话,已补偿额度): type={} timeout={}",
                e.getClass().getSimpleName(), timeout);
            return ToolSupport.secureJson(out, identity);
        } finally {
            writeLogQuietly(ledgerTenant, userId, threadId, runId, maskedQuery, countRequested,
                freshnessNormalized, includeJson, excludeJson, logCacheHit, logResultCount,
                logStatus, logErrorCode, logRefunded, elapsedMs(startNanos), keyId, keySource);
        }
    }

    /** 补偿本次计数（按计数时那组三键）：返回是否成功执行回退；异常不抛、不影响返回 */
    private boolean refundOnce(AssistantWebSearchQuota.SearchKeys keys) {
        if (keys == null || webSearchQuota == null) {
            return false;
        }
        try {
            return webSearchQuota.refundSearch(keys);
        } catch (Exception e) {
            log.warn("[smartdock-assistant] web_search 额度补偿失败(可容忍): {}", e.getMessage());
            return false;
        }
    }

    private String readCacheSafe(String cacheKey) {
        if (webSearchQuota == null) {
            return null;
        }
        try {
            return webSearchQuota.getCache(cacheKey);
        } catch (Exception e) {
            log.debug("[smartdock-assistant] web_search 缓存读取失败(按未命中): {}", e.getMessage());
            return null;
        }
    }

    private void writeCacheSafe(String cacheKey, String json) {
        if (webSearchQuota == null || json == null) {
            return;
        }
        try {
            webSearchQuota.putCache(cacheKey, json);
        } catch (Exception e) {
            log.debug("[smartdock-assistant] web_search 缓存写入失败(忽略): {}", e.getMessage());
        }
    }

    /** 账本落库：失败绝不影响搜索返回（异常吞在 debug） */
    private void writeLogQuietly(String tenantId, Long userId, String threadId, String runId,
                                 String queryMasked, int countRequested, String freshness,
                                 String includeJson, String excludeJson, boolean cacheHit,
                                 int resultCount, String status, String errorCode,
                                 boolean refunded, long latencyMs, Long keyId, String keySource) {
        try {
            if (webSearchQuota == null) {
                return;
            }
            String masked = queryMasked == null ? "" : queryMasked;
            webSearchQuota.log(new AssistantWebSearchQuota.WebSearchLogData(
                tenantId, userId, threadId == null ? "" : threadId, runId == null ? "" : runId,
                sha256Hex(masked), masked, countRequested, freshness,
                includeJson, excludeJson, cacheHit, resultCount,
                status == null ? "ERROR" : status, errorCode, refunded, latencyMs,
                keyId, keySource));
        } catch (Exception e) {
            log.debug("[smartdock-assistant] web_search 账本写入失败(忽略): {}", e.getMessage());
        }
    }

    /**
     * PII 脱敏（fail-closed）：piiFilter 未装配、抛异常或返回 null 时返回 null，调用方必须
     * 拒绝本次搜索——绝不把未脱敏原文继续发往上游、缓存或账本。
     */
    private String safeMaskOrNull(String text, String tenantId) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (piiFilter == null) {
            return null;
        }
        try {
            return piiFilter.mask(text, tenantId);
        } catch (Exception e) {
            log.warn("[smartdock-assistant] web_search 脱敏失败(fail-closed, 不出网): {}",
                e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 上游人话化（业务批3-④ S2 + 2026-12-19 Q7）：401/403/410/429/其它映射成模型可直接念给
     * 用户的文案，与 AiProviderProbeClient.describeHttpFailure 同风格（零技术词）。
     * 403 = 博查余额不足（板上纠偏：旧文案「密钥权限不足」与官方语义不符）。
     */
    static String describeHttpFailure(int status) {
        return switch (status) {
            case 401 -> "搜索服务密钥无效（管理员配置问题），请转告用户该功能暂不可用，不要重试";
            case 403 -> "搜索服务余额不足（余额或套餐额度已用尽），请联系管理员充值或调整套餐，不要重试";
            case 410 -> "该搜索接口已下线，不支持继续调用，请转告用户该功能暂不可用";
            case 429 -> "搜索太频繁了，请稍等片刻再试";
            default -> "搜索服务异常（HTTP " + status + "），请稍后再试或换个关键词";
        };
    }

    /** 超时识别（纯函数）：SocketTimeoutException / HttpTimeoutException / TimeoutException /
     *  类名或消息含 timeout（Hutool HttpException 包装的 "Read timed out" 等） */
    static boolean isTimeout(Throwable error) {
        Throwable t = error;
        int depth = 0;
        while (t != null && depth++ < 8) {
            if (t instanceof SocketTimeoutException
                || t instanceof HttpTimeoutException
                || t instanceof TimeoutException) {
                return true;
            }
            String simple = t.getClass().getSimpleName();
            if (simple.toLowerCase(Locale.ROOT).contains("timeout")) {
                return true;
            }
            String msg = t.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("timeout") || lower.contains("timed out")) {
                    return true;
                }
            }
            t = t.getCause();
        }
        return false;
    }

    /** 条数归一（Q7 案1）：null→默认 10，越界夹到 1–20 */
    static int normalizeCount(Integer count) {
        if (count == null) {
            return DEFAULT_COUNT;
        }
        return Math.max(1, Math.min(MAX_COUNT, count));
    }

    /** 时间范围归一：只认 oneDay/oneWeek/oneMonth/oneYear/noLimit，未知或空回落 noLimit */
    static String normalizeFreshness(String raw) {
        if (raw == null) {
            return FRESHNESS_NO_LIMIT;
        }
        String t = raw.trim();
        return FRESHNESS_VALUES.contains(t) ? t : FRESHNESS_NO_LIMIT;
    }

    /**
     * 会话/回合锚（2026-12-19 实测修正 → Q9）：优先父会话锚（子体）→ ctx 显式 threadId →
     * ctx.sessionId（AGUI 把 AGUI 的 threadId 放进 sessionId；RuntimeContext.Builder 在未显式给
     * threadId 时会填默认 {@code "main"}，该主线程占位值必须忽略，不能当会话键）→ ""。
     * 子体会话键（parentThreadId#sub:runId）剥回父会话 threadId；支持三种父锚来源：
     * {@code smartdock.parentThreadId/parentRunId} 扩展键、裸 {@code parentThreadId/parentRunId}
     * 扩展键、以及 AgentScope 子体上下文自带 {@code agentscope.journal.parent} 映射。
     * 计数键必须落父锚，防止子体各开一套会话/回合限额。
     */
    static String anchorThreadId(RuntimeContext ctx) {
        if (ctx == null) {
            return "";
        }
        String t = firstNonBlank(
            sanitizeThread(ctx.get("smartdock.parentThreadId", String.class)),
            sanitizeThread(ctx.get("parentThreadId", String.class)),
            sanitizeThread(journalParent(ctx, "parentThreadId")),
            sanitizeThread(ctx.getThreadId()),
            sanitizeThread(ctx.getSessionId()));
        return t == null ? "" : t;
    }

    /** 回合锚：优先父会话 runId（子体）→ 裸 parentRunId 扩展 → agentscope.journal.parent →
     *  ctx.runId（框架在 buildAgentStream 按 RunControl 写入本轮 runId）→ "" */
    static String anchorRunId(RuntimeContext ctx) {
        if (ctx == null) {
            return "";
        }
        String r = firstNonBlank(
            ctx.get("smartdock.parentRunId", String.class),
            ctx.get("parentRunId", String.class),
            journalParent(ctx, "parentRunId"),
            ctx.getRunId());
        return r == null ? "" : r;
    }

    /** AgentScope 子体上下文标准父锚映射（agentscope.journal.parent）里取一项（字符串值） */
    private static String journalParent(RuntimeContext ctx, String key) {
        Object raw = ctx.get("agentscope.journal.parent");
        if (raw instanceof Map<?, ?> map) {
            Object v = map.get(key);
            if (v != null) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        }
        return null;
    }

    /** 会话键归一：去空白；忽略框架默认主线程占位值 {@code RuntimeContext.PRIMARY_THREAD_ID}
     *  （builder 未显式给 threadId 时自动填 "main"，不是真实会话）；子体会话键剥回父会话 */
    private static String sanitizeThread(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        if (t.isEmpty() || RuntimeContext.PRIMARY_THREAD_ID.equals(t)) {
            return null;
        }
        int idx = t.indexOf("#sub:");
        return idx > 0 ? t.substring(0, idx) : t;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    /** 博查请求体组装（纯函数）：include/exclude 管道分隔域名转发上游，空不发 */
    static ObjectNode buildRequestBody(String maskedQuery, int count, String freshness,
                                       List<String> includeSites, List<String> excludeSites) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("query", maskedQuery == null ? "" : maskedQuery);
        body.put("count", count);
        body.put("freshness", freshness);
        body.put("summary", true);
        if (includeSites != null && !includeSites.isEmpty()) {
            body.put("include", String.join("|", includeSites));
        }
        if (excludeSites != null && !excludeSites.isEmpty()) {
            body.put("exclude", String.join("|", excludeSites));
        }
        return body;
    }

    /**
     * 缓存键（纯函数）：t:{tenant}:assistant:websearch:cache:{sha256(tenant|maskedQuery|count|freshness|
     * sortedInclude|sortedExclude)}——站点列表排序后再进哈希（管道顺序不同算同一条件），
     * 租户与全部参数任一不同 → 不同键（防串数据）。
     */
    static String cacheKey(String tenantId, String maskedQuery, int count, String freshness,
                           List<String> includeSites, List<String> excludeSites) {
        String tenant = tenantId == null ? "" : tenantId;
        String raw = tenant + "|" + (maskedQuery == null ? "" : maskedQuery) + "|" + count + "|"
            + (freshness == null ? FRESHNESS_NO_LIMIT : freshness) + "|"
            + sortedJoin(includeSites) + "|" + sortedJoin(excludeSites);
        return "t:" + tenant + ":assistant:websearch:cache:" + sha256Hex(raw);
    }

    private static String sortedJoin(List<String> sites) {
        if (sites == null || sites.isEmpty()) {
            return "";
        }
        List<String> copy = new ArrayList<>(sites);
        Collections.sort(copy);
        return String.join("|", copy);
    }

    /** SHA-256 十六进制（UTF-8） */
    static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** 账本里的站点列：合法列表写 JSON 数组；非法原串截断留证；空=null */
    static String siteListJson(String raw, List<String> sites) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (sites == null) {
            return truncate(raw.trim(), 500);
        }
        if (sites.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(sites);
        } catch (Exception e) {
            return truncate(String.join("|", sites), 500);
        }
    }

    static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    /**
     * 进度帧统一出口：emitter 可空（单测兼容）；断连/回放后下游 sink 已关时
     * 进度失败绝不影响搜索本身。
     */
    static void emitProgress(ToolEmitter emitter, String text) {
        if (emitter == null || text == null || text.isBlank()) {
            return;
        }
        try {
            emitter.emit(ToolResultBlock.text(text));
        } catch (Exception ignored) {
            // 进度只是锦上添花，不能把工具执行带崩
        }
    }

    private static String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /**
     * 站点列表解析：管道分隔纯域名，忽略空段；返回 null=格式非法（非域名 token/
     * 超 100 个）。域名允许子域（a.b.com），不允许 scheme/路径/通配/IP 简化处理（保持
     * 校验严格——非法输入宁可拒绝也不带病出网）。
     */
    static List<String> parseSites(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] parts = raw.split("\\|", -1);
        List<String> sites = new ArrayList<>();
        for (String part : parts) {
            String d = part.trim().toLowerCase(Locale.ROOT);
            if (d.isEmpty()) {
                continue;
            }
            if (!isDomain(d)) {
                return null;
            }
            sites.add(d);
        }
        if (sites.size() > MAX_SITES) {
            return null;
        }
        return sites;
    }

    /** RFC1036 宽松域名判定：标量段字母数字连字符，尾段 ≥2 字母，总长 ≤253 */
    private static boolean isDomain(String d) {
        if (d.length() > 253 || d.startsWith("-") || d.endsWith("-") || d.contains("..")) {
            return false;
        }
        String[] labels = d.split("\\.", -1);
        if (labels.length < 2) {
            return false;
        }
        String last = labels[labels.length - 1];
        if (last.length() < 2 || !last.matches("[a-z]{2,}")) {
            return false;
        }
        for (String label : labels) {
            if (label.isEmpty() || !label.matches("[a-z0-9-]+") || label.startsWith("-") || label.endsWith("-")) {
                return false;
            }
        }
        return true;
    }

    /** url 主机名后缀匹配：include 非空=必须命中其一；exclude 命中即剔除（子域同算） */
    static boolean siteAllowed(String url, List<String> includeSites, List<String> excludeSites) {
        if (includeSites.isEmpty() && excludeSites.isEmpty()) {
            return true;
        }
        String host = hostOf(url);
        if (host == null) {
            // 解析不出主机：include 需要正向证明才保留（证不了=剔）；exclude 无证据证明命中=保留（宁多不少）
            return includeSites.isEmpty();
        }
        for (String ex : excludeSites) {
            if (host.equals(ex) || host.endsWith("." + ex)) {
                return false;
            }
        }
        if (!includeSites.isEmpty()) {
            for (String in : includeSites) {
                if (host.equals(in) || host.endsWith("." + in)) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    /** 取 url 主机名（小写）；非 http(s)/解析失败返回 null */
    static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                return null;
            }
            String host = uri.getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return null;
        }
    }
}
