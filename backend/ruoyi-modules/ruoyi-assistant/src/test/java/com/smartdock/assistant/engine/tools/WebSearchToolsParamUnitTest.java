package com.smartdock.assistant.engine.tools;

import cn.hutool.extra.spring.SpringUtil;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota.Gate;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota.SearchDecision;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota.SearchKeys;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota.WebSearchLogData;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.domain.vo.AiSearchServiceVo;
import com.smartdock.service.IAiSearchService;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolEmitter;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * web_search 工具单测（业务批3-④ #17；2026-12-19 WP-C 搜索增强）。
 *
 * <p>覆盖：站点参数解析/匹配、上游人话映射（403 改为余额不足）、三键闸四态
 * （COUNTED / DENIED_DAILY / DENIED_TURN / DENIED_SESSION / DENIED_REDIS fail-closed）、
 * 缓存先于限额且命中不扣次、成功路径请求体（count 夹 1–20 / freshness / include / exclude）、
 * 本地站点兜底过滤、0 条仍计费不退款、上游失败按原三键退款、超时单独文案、key 来源与账本字段、
 * 脱敏后出网、日志/缓存失败不影响返回、进度帧。HTTP 出网用内存桩 {@code upstreamCaller}，
 * 不碰网络也不碰 Redis。</p>
 */
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class WebSearchToolsParamUnitTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9100000002L;
    private static final SearchKeys KEYS = new SearchKeys(
        "t:000000:quota:websearch:9100000002:20261219",
        "t:000000:quota:websearch:turn:9100000002:run-1",
        "t:000000:quota:websearch:sess:9100000002:th-1");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Mock
    private ConfigService configService;
    @Mock
    private AssistantPiiFilter piiFilter;
    @Mock
    private AssistantWebSearchQuota webSearchQuota;
    @Mock
    private AssistantUserQuotaService quotaService;
    @Mock
    private ToolIdentity identity;
    @Mock
    private IAiSearchService searchService;

    private WebSearchTools tools;
    /** 存量红根因（2026-10-14 XML 报告实证）：webSearch 读 key 走 TenantHelper.dynamic →
     * isEnable() → SpringUtils.getProperty——getProperty 是 hutool SpringUtil 的继承静态
     * （子类不重写），无 Spring 上下文时 NPE 被兜底 catch 吞成「搜索服务暂时不可用」。
     * 桩必须打在声明类 SpringUtil 上（子类静态不可拦截）；默认回落 null →
     * tenant.enable=false → dynamic 的 set/clear 双双短路走纯本地分支 */
    private MockedStatic<SpringUtil> springMock;
    private final AtomicReference<String> seenKey = new AtomicReference<>();
    private final AtomicReference<byte[]> seenBody = new AtomicReference<>();

    @BeforeEach
    void stubCommon() {
        springMock = mockStatic(SpringUtil.class);
        tools = new WebSearchTools(identity, configService, piiFilter, webSearchQuota, quotaService)
            .searchService(searchService);
        // 工具身份（隔离锚点）+ 有效博查 key（sk- 前缀过 DISABLED 检查）；脱敏原样返回；限额=单人覆盖 20
        lenient().when(identity.getTenantId()).thenReturn(TENANT);
        lenient().when(identity.getUserId()).thenReturn(USER);
        lenient().when(configService.getConfigValue(anyString())).thenReturn("sk-test-key");
        lenient().when(piiFilter.mask(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        // 业务批7 Q1：限额源切计费感知视图（订阅租户联网=套餐档位）
        lenient().when(quotaService.billingAwareLimits(anyString(), anyLong()))
            .thenReturn(new AssistantUserQuotaService.BillingAwareLimits(50, 20, false, false, null, false));
        // 2026-12-19：钥匙池默认无行 → 回落系统参数；缓存默认未命中；三键闸默认 COUNTED；
        // 退款默认成功（各用例按需覆盖）
        lenient().when(searchService.pickKey(anyString(), anyString())).thenReturn(null);
        lenient().when(webSearchQuota.getCache(anyString())).thenReturn(null);
        lenient().when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn(new SearchDecision(Gate.COUNTED, KEYS));
        lenient().when(webSearchQuota.refundSearch(any(SearchKeys.class))).thenReturn(true);
    }

    @AfterEach
    void closeSpringMock() {
        springMock.close();
    }

    private String call(String query, String include, String exclude) {
        return tools.webSearch(query, 5, null, include, exclude);
    }

    /** 内存桩上游：固定状态码与响应体（不触网） */
    private void upstreamReturns(int status, String body) {
        tools.upstreamCaller((apiKey, requestBody) -> {
            seenKey.set(apiKey);
            seenBody.set(requestBody);
            return new WebSearchTools.UpstreamResponse(status, body);
        });
    }

    private void upstreamThrows(Exception error) {
        tools.upstreamCaller((apiKey, requestBody) -> {
            seenKey.set(apiKey);
            throw error;
        });
    }

    private void forbidUpstream() {
        tools.upstreamCaller((apiKey, requestBody) -> {
            throw new AssertionError("前置短路不应请求上游");
        });
    }

    /** 博查 200 正常响应体（data.webPages.value 数组） */
    private static String okBody(String... urls) {
        StringBuilder sb = new StringBuilder("{\"code\":200,\"data\":{\"webPages\":{\"value\":[");
        for (int i = 0; i < urls.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":\"标题").append(i)
                .append("\",\"siteName\":\"站点").append(i)
                .append("\",\"datePublished\":\"2026-12-18\",\"summary\":\"摘要").append(i)
                .append("\",\"url\":\"").append(urls[i]).append("\"}");
        }
        return sb.append("]}}}").toString();
    }

    private WebSearchLogData captureLog() {
        ArgumentCaptor<WebSearchLogData> cap = ArgumentCaptor.forClass(WebSearchLogData.class);
        verify(webSearchQuota).log(cap.capture());
        return cap.getValue();
    }

    private static JsonNode readTree(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("返回不是合法 JSON: " + json, e);
        }
    }

    @Test
    void 站点列表解析_合法管道域名_忽略大小写与空段() {
        List<String> sites = WebSearchTools.parseSites(" A.com | b.com || c.d.cn ");
        assertThat(sites).containsExactly("a.com", "b.com", "c.d.cn");
        assertThat(WebSearchTools.parseSites(null)).isEmpty();
        assertThat(WebSearchTools.parseSites("  ")).isEmpty();
    }

    @Test
    void 站点列表解析_非法形态全拒() {
        assertThat(WebSearchTools.parseSites("a")).isNull(); // 无点分尾段
        assertThat(WebSearchTools.parseSites("https://a.com")).isNull(); // 带 scheme
        assertThat(WebSearchTools.parseSites("a.com/path")).isNull(); // 带路径
        assertThat(WebSearchTools.parseSites("a.com|bad name")).isNull(); // 含空格 token
        assertThat(WebSearchTools.parseSites("a..com")).isNull();
        assertThat(WebSearchTools.parseSites("-a.com")).isNull();
        assertThat(WebSearchTools.parseSites("a.1x")).isNull(); // 尾段须纯字母≥2
        // 超 100 个域名拒绝
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= 100; i++) {
            if (i > 0) {
                many.append('|');
            }
            many.append("s").append(i).append(".com");
        }
        assertThat(WebSearchTools.parseSites(many.toString())).isNull();
    }

    @Test
    void 站点匹配_include子域同算_exclude优先剔除() {
        List<String> inc = List.of("edu.cn");
        List<String> exc = List.of("spam.com");
        assertThat(WebSearchTools.siteAllowed("https://www.ncst.edu.cn/a", inc, List.of())).isTrue();
        assertThat(WebSearchTools.siteAllowed("https://edu.cn/", inc, List.of())).isTrue();
        assertThat(WebSearchTools.siteAllowed("https://notedu.cn/", inc, List.of())).isFalse(); // 非子域后缀
        assertThat(WebSearchTools.siteAllowed("https://x.fakedu.cn/", inc, List.of())).isFalse();
        assertThat(WebSearchTools.siteAllowed("https://a.spam.com/x", List.of(), exc)).isFalse();
        assertThat(WebSearchTools.siteAllowed("https://ok.com/x", List.of(), exc)).isTrue();
        // 坏 url：无 include 约束时保留（宁多不少），有 include 时无法证明即剔除
        assertThat(WebSearchTools.siteAllowed("not-a-url", List.of(), exc)).isTrue();
        assertThat(WebSearchTools.siteAllowed("not-a-url", inc, List.of())).isFalse();
    }

    @Test
    void 上游人话映射_401_403_410_429_默认() {
        assertThat(WebSearchTools.describeHttpFailure(401)).contains("密钥无效").contains("不要重试");
        assertThat(WebSearchTools.describeHttpFailure(403))
            .contains("搜索服务余额不足").contains("套餐").doesNotContain("权限不足");
        assertThat(WebSearchTools.describeHttpFailure(410)).contains("已下线");
        assertThat(WebSearchTools.describeHttpFailure(429)).contains("稍等");
        assertThat(WebSearchTools.describeHttpFailure(503)).contains("HTTP 503");
    }

    @Test
    void 配额超限_返回LIMIT人话_含恢复时点与管理端指引() {
        when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn(new SearchDecision(Gate.DENIED_DAILY, KEYS));
        forbidUpstream();
        String json = call("今天北京天气", null, null);
        assertThat(json).contains("\"status\":\"LIMIT\"");
        assertThat(json).contains("今日联网搜索次数已用完");
        assertThat(json).contains("每人每天 20 次");
        assertThat(json).contains("明日 0 点自动恢复");
        // 文案在 e14efc19 跟着导航改名：管理端入口现在是「管理 → 规则与预算 → 每人每天额度」
        assertThat(json).contains("每人每天额度");
        verify(webSearchQuota).trySearchReserve(eq(TENANT), eq(USER), eq(""), eq(""), eq(20));
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("LIMIT");
        assertThat(log.refunded()).isFalse();
        assertThat(log.resultCount()).isZero();
    }

    @Test
    void 每回合超限_返回LIMIT人话_不退款不出网() {
        when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn(new SearchDecision(Gate.DENIED_TURN, KEYS));
        forbidUpstream();
        String json = call("天气", null, null);
        assertThat(json).contains("\"status\":\"LIMIT\"");
        assertThat(json).contains("本轮联网搜索次数已达上限");
        assertThat(json).contains("每回合最多 8 次");
        assertThat(json).contains("下一轮再试");
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        assertThat(captureLog().status()).isEqualTo("LIMIT");
    }

    @Test
    void 账本归属租户_按会话租户落库_配额与钥匙仍按登录租户() {
        when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn(new SearchDecision(Gate.COUNTED, KEYS));
        tools.ledgerTenantId("t-dynamic-b");
        upstreamReturns(200, okBody("https://example.com/a"));
        String json = call("今天天气", null, null);
        assertThat(json).contains("\"status\":\"OK\"");
        WebSearchLogData log = captureLog();
        assertThat(log.tenantId()).isEqualTo("t-dynamic-b");
        verify(webSearchQuota).trySearchReserve(eq(TENANT), eq(USER), eq(""), eq(""), eq(20));
        verify(searchService).pickKey(eq(TENANT), eq("BOCHA"));
    }

    @Test
    void 会话超限_返回LIMIT人话_提示新开会话() {
        when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn(new SearchDecision(Gate.DENIED_SESSION, KEYS));
        forbidUpstream();
        String json = call("天气", null, null);
        assertThat(json).contains("\"status\":\"LIMIT\"");
        assertThat(json).contains("本会话联网搜索次数已达上限");
        assertThat(json).contains("每会话最多 40 次");
        assertThat(json).contains("新开一个会话");
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        assertThat(captureLog().status()).isEqualTo("LIMIT");
    }

    @Test
    void Redis故障_failClosed_明确拒绝且不退款不出网() {
        when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn(new SearchDecision(Gate.DENIED_REDIS, KEYS));
        forbidUpstream();
        String json = call("天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("DENIED");
        assertThat(out.path("message").asText()).isEqualTo("计数服务暂不可用，请稍后再试");
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(webSearchQuota, never()).putCache(anyString(), anyString());
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("ERROR");
        assertThat(log.errorCode()).isEqualTo("redis_down");
        assertThat(log.refunded()).isFalse();
    }

    @Test
    void 闸返回null_同样按Redis故障failClosed() {
        when(webSearchQuota.trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt()))
            .thenReturn((SearchDecision) null);
        forbidUpstream();
        String json = call("天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("DENIED");
        assertThat(out.path("message").asText()).isEqualTo("计数服务暂不可用，请稍后再试");
        assertThat(captureLog().errorCode()).isEqualTo("redis_down");
    }

    @Test
    void 缓存命中_先于限额判定_返回fullJson与cached真_不扣次() {
        String cacheKey = WebSearchTools.cacheKey(TENANT, "北京天气", 5, "noLimit",
            List.of(), List.of());
        String cachedJson = "{\"asOf\":\"2026-12-18T10:00:00+08:00\",\"query\":\"北京天气\","
            + "\"rows\":[{\"name\":\"旧结果\",\"url\":\"https://x.com\"}],"
            + "\"total\":1,\"filteredOut\":0,\"truncated\":false,\"status\":\"OK\"}";
        when(webSearchQuota.getCache(eq(cacheKey))).thenReturn(cachedJson);
        forbidUpstream();
        String json = call("北京天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(out.path("cached").asBoolean()).isTrue();
        assertThat(out.path("asOf").asText()).isEqualTo("2026-12-18T10:00:00+08:00");
        assertThat(out.path("total").asInt()).isEqualTo(1);
        assertThat(out.path("rows").size()).isEqualTo(1);
        verify(webSearchQuota).getCache(eq(cacheKey));
        // 缓存先于限额判定：连额度源都不查、更不触三键闸
        verify(quotaService, never()).billingAwareLimits(anyString(), anyLong());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        verify(webSearchQuota, never()).putCache(anyString(), anyString());
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("CACHED");
        assertThat(log.cacheHit()).isTrue();
        assertThat(log.resultCount()).isEqualTo(1);
        assertThat(log.refunded()).isFalse();
        assertThat(log.countRequested()).isEqualTo(5);
        assertThat(log.freshness()).isEqualTo("noLimit");
        assertThat(log.keySource()).isEqualTo("SYS_CONFIG");
        assertThat(log.keyId()).isNull();
    }

    @Test
    void 缓存内容损坏_按未命中继续走限额与上游() {
        when(webSearchQuota.getCache(anyString())).thenReturn("not-json");
        upstreamReturns(200, okBody("https://a.com/x"));
        String json = call("天气", null, null);
        assertThat(readTree(json).path("status").asText()).isEqualTo("OK");
        verify(webSearchQuota).trySearchReserve(eq(TENANT), eq(USER), eq(""), eq(""), eq(20));
        verify(webSearchQuota).putCache(anyString(), anyString());
        assertThat(captureLog().status()).isEqualTo("OK");
    }

    @Test
    void 成功搜索_请求体含参数_池钥匙显式带keyId_本地过滤_写缓存_记来源() throws Exception {
        when(searchService.pickKey(TENANT, "BOCHA")).thenReturn(new IAiSearchService.PickedKey(
            "sk-pool-9", 88L, IAiSearchService.PickedKey.SOURCE_POOL));
        upstreamReturns(200, okBody("https://ok.edu.cn/a", "https://sub.edu.cn/b",
            "https://bad.edu.cn/c", "https://other.com/d"));

        String json = tools.webSearch("北京天气", 25, "oneWeek", "edu.cn", "bad.edu.cn");
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(out.path("query").asText()).isEqualTo("北京天气");
        assertThat(out.path("total").asInt()).isEqualTo(2);
        assertThat(out.path("filteredOut").asInt()).isEqualTo(2);
        assertThat(out.path("truncated").asBoolean()).isFalse();
        assertThat(out.path("rows").size()).isEqualTo(2);
        assertThat(out.path("rows").get(0).path("url").asText()).isEqualTo("https://ok.edu.cn/a");
        assertThat(out.path("rows").get(0).path("name").asText()).isEqualTo("标题0");
        assertThat(out.path("rows").get(1).path("url").asText()).isEqualTo("https://sub.edu.cn/b");
        assertThat(json).doesNotContain("sk-pool-9");

        // 请求体：count 25 夹到 20、freshness 原样、include/exclude 管道转发上游
        assertThat(seenKey.get()).isEqualTo("sk-pool-9");
        JsonNode body = MAPPER.readTree(seenBody.get());
        assertThat(body.path("query").asText()).isEqualTo("北京天气");
        assertThat(body.path("count").asInt()).isEqualTo(20);
        assertThat(body.path("freshness").asText()).isEqualTo("oneWeek");
        assertThat(body.path("summary").asBoolean()).isTrue();
        assertThat(body.path("include").asText()).isEqualTo("edu.cn");
        assertThat(body.path("exclude").asText()).isEqualTo("bad.edu.cn");

        verify(webSearchQuota).trySearchReserve(eq(TENANT), eq(USER), eq(""), eq(""), eq(20));
        verify(searchService).countSearch(eq(TENANT), eq("BOCHA"), eq(88L));
        verify(searchService).reportSearchResult(eq(TENANT), eq("BOCHA"),
            nullable(Throwable.class), eq(88L));
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));

        String expectedCacheKey = WebSearchTools.cacheKey(TENANT, "北京天气", 20, "oneWeek",
            List.of("edu.cn"), List.of("bad.edu.cn"));
        ArgumentCaptor<String> cacheCap = ArgumentCaptor.forClass(String.class);
        verify(webSearchQuota).putCache(eq(expectedCacheKey), cacheCap.capture());
        assertThat(cacheCap.getValue()).contains("\"status\":\"OK\"").contains("\"asOf\"")
            .doesNotContain("sk-pool-9").doesNotContain("\"cached\"");

        WebSearchLogData log = captureLog();
        assertThat(log.tenantId()).isEqualTo(TENANT);
        assertThat(log.userId()).isEqualTo(USER);
        assertThat(log.threadId()).isEmpty();
        assertThat(log.runId()).isEmpty();
        assertThat(log.queryMasked()).isEqualTo("北京天气");
        assertThat(log.queryHash()).hasSize(64).isEqualTo(WebSearchTools.sha256Hex("北京天气"));
        assertThat(log.countRequested()).isEqualTo(20);
        assertThat(log.freshness()).isEqualTo("oneWeek");
        assertThat(log.includeJson()).isEqualTo("[\"edu.cn\"]");
        assertThat(log.excludeJson()).isEqualTo("[\"bad.edu.cn\"]");
        assertThat(log.cacheHit()).isFalse();
        assertThat(log.resultCount()).isEqualTo(2);
        assertThat(log.status()).isEqualTo("OK");
        assertThat(log.errorCode()).isNull();
        assertThat(log.refunded()).isFalse();
        assertThat(log.latencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(log.keyId()).isEqualTo(88L);
        assertThat(log.keySource()).isEqualTo("POOL");
        assertThat(log.toString()).doesNotContain("sk-pool-9");
    }

    @Test
    void 上游200正常但本地过滤后0条_仍算已消耗不退款() throws Exception {
        upstreamReturns(200, okBody("https://other.com/x"));
        String json = tools.webSearch("天气", 5, null, "edu.cn", null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(out.path("total").asInt()).isZero();
        assertThat(out.path("filteredOut").asInt()).isEqualTo(1);
        assertThat(out.path("rows").size()).isZero();
        assertThat(out.path("truncated").asBoolean()).isFalse();
        // 闸已计数 + 上游 200 正常：不退款（板上明确口径）
        verify(webSearchQuota).trySearchReserve(eq(TENANT), eq(USER), eq(""), eq(""), eq(20));
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(searchService).countSearch(eq(TENANT), eq("BOCHA"), isNull());
        verify(webSearchQuota).putCache(anyString(), anyString());
        JsonNode body = MAPPER.readTree(seenBody.get());
        assertThat(body.path("include").asText()).isEqualTo("edu.cn");
        assertThat(body.has("exclude")).isFalse();
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("OK");
        assertThat(log.resultCount()).isZero();
        assertThat(log.refunded()).isFalse();
        assertThat(log.includeJson()).isEqualTo("[\"edu.cn\"]");
    }

    @Test
    void 上游403_余额不足人话_按原三键退款_账本refunded与errorCode() {
        upstreamReturns(403, "{\"code\":403,\"message\":\"quota exceeded\"}");
        String json = call("北京天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("UPSTREAM_ERROR");
        assertThat(out.path("message").asText())
            .contains("搜索服务余额不足").contains("余额或套餐额度已用尽").contains("不要重试")
            .doesNotContain("权限不足");
        assertThat(seenKey.get()).isEqualTo("sk-test-key");

        ArgumentCaptor<SearchKeys> keysCap = ArgumentCaptor.forClass(SearchKeys.class);
        verify(webSearchQuota).refundSearch(keysCap.capture());
        assertThat(keysCap.getValue()).isEqualTo(KEYS);
        verify(searchService, never()).countSearch(anyString(), anyString(), any());

        ArgumentCaptor<Throwable> errCap = ArgumentCaptor.forClass(Throwable.class);
        verify(searchService).reportSearchResult(eq(TENANT), eq("BOCHA"), errCap.capture(), isNull());
        assertThat(errCap.getValue()).isNotNull();
        assertThat(errCap.getValue().getMessage()).contains("403");

        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("UPSTREAM_ERROR");
        assertThat(log.errorCode()).isEqualTo("403");
        assertThat(log.refunded()).isTrue();
        assertThat(log.resultCount()).isZero();
        assertThat(log.keyId()).isNull();
        assertThat(log.keySource()).isEqualTo("SYS_CONFIG");
        assertThat(log.toString()).doesNotContain("sk-test-key");
    }

    @Test
    void 上游200但结构非数组_退款_钥匙不冷却() {
        when(searchService.pickKey(TENANT, "BOCHA")).thenReturn(new IAiSearchService.PickedKey(
            "sk-pool-9", 88L, IAiSearchService.PickedKey.SOURCE_POOL));
        upstreamReturns(200, "{\"code\":500,\"data\":{\"webPages\":{}}}");
        String json = call("天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("UPSTREAM_ERROR");
        assertThat(out.path("message").asText()).contains("无法解析的响应").contains("不消耗联网次数");
        verify(webSearchQuota).refundSearch(eq(KEYS));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        verify(searchService).reportSearchResult(eq(TENANT), eq("BOCHA"),
            nullable(Throwable.class), eq(88L));
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("UPSTREAM_ERROR");
        assertThat(log.errorCode()).isNull();
        assertThat(log.refunded()).isTrue();
        assertThat(log.keyId()).isEqualTo(88L);
        assertThat(log.keySource()).isEqualTo("POOL");
    }

    @Test
    void 上游超时_单独文案_退款_账本timeout() {
        upstreamThrows(new RuntimeException(new SocketTimeoutException("Read timed out")));
        String json = call("天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("ERROR");
        assertThat(out.path("message").asText()).isEqualTo("搜索超时，请稍后再试");
        assertThat(json).doesNotContain("暂时不可用");
        verify(webSearchQuota).refundSearch(eq(KEYS));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("ERROR");
        assertThat(log.errorCode()).isEqualTo("timeout");
        assertThat(log.refunded()).isTrue();
        assertThat(log.resultCount()).isZero();
    }

    @Test
    void 上游异常_人话不含技术词_退款_账本无技术词() {
        upstreamThrows(new IllegalStateException("boom-xyz-123"));
        String json = call("天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("ERROR");
        assertThat(out.path("message").asText())
            .contains("搜索服务暂时不可用").contains("问我系统内的数据");
        assertThat(json).doesNotContain("boom-xyz-123").doesNotContain("IllegalStateException");
        verify(webSearchQuota).refundSearch(eq(KEYS));
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("ERROR");
        assertThat(log.errorCode()).isNull();
        assertThat(log.refunded()).isTrue();
    }

    @Test
    void 系统参数兜底_默认count10与noLimit_keySource为SYS_CONFIG() throws Exception {
        when(configService.getConfigValue(anyString())).thenReturn("  sk-sys-1  ");
        upstreamReturns(200, okBody("https://a.com/x", "https://b.com/y"));
        String json = tools.webSearch("新闻", null, null, null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(out.path("total").asInt()).isEqualTo(2);
        assertThat(seenKey.get()).isEqualTo("sk-sys-1");
        JsonNode body = MAPPER.readTree(seenBody.get());
        assertThat(body.path("count").asInt()).isEqualTo(10);
        assertThat(body.path("freshness").asText()).isEqualTo("noLimit");
        assertThat(body.has("include")).isFalse();
        assertThat(body.has("exclude")).isFalse();
        verify(searchService).countSearch(eq(TENANT), eq("BOCHA"), isNull());
        verify(searchService).reportSearchResult(eq(TENANT), eq("BOCHA"),
            nullable(Throwable.class), isNull());
        WebSearchLogData log = captureLog();
        assertThat(log.keyId()).isNull();
        assertThat(log.keySource()).isEqualTo("SYS_CONFIG");
        assertThat(log.countRequested()).isEqualTo(10);
        assertThat(log.freshness()).isEqualTo("noLimit");
        assertThat(log.includeJson()).isNull();
        assertThat(log.excludeJson()).isNull();
        assertThat(log.status()).isEqualTo("OK");
    }

    @Test
    void 带ctx搜索_子体会话锚用父threadId与runId_账本同锚() {
        upstreamReturns(200, okBody("https://a.com/x"));
        RuntimeContext ctx = RuntimeContext.builder()
            .sessionId("child#sub:x").runId("child-run")
            .put("smartdock.parentThreadId", "p-th")
            .put("smartdock.parentRunId", "p-run")
            .build();
        String json = tools.webSearch(ctx, null, "天气", null, null, null, null);
        assertThat(readTree(json).path("status").asText()).isEqualTo("OK");
        verify(webSearchQuota).trySearchReserve(eq(TENANT), eq(USER), eq("p-th"), eq("p-run"), eq(20));
        WebSearchLogData log = captureLog();
        assertThat(log.threadId()).isEqualTo("p-th");
        assertThat(log.runId()).isEqualTo("p-run");
    }

    @Test
    void 脱敏后出网_缓存键与账本均用脱敏词_不落原手机号() throws Exception {
        when(piiFilter.mask("联系 13800001111", TENANT)).thenReturn("联系 ***");
        upstreamReturns(200, okBody("https://a.com/x"));
        String json = tools.webSearch("联系 13800001111", 5, null, null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(json).doesNotContain("13800001111");
        assertThat(out.path("query").asText()).isEqualTo("联系 ***");
        assertThat(new String(seenBody.get(), StandardCharsets.UTF_8)).doesNotContain("13800001111");
        assertThat(MAPPER.readTree(seenBody.get()).path("query").asText()).isEqualTo("联系 ***");

        String expectedKey = WebSearchTools.cacheKey(TENANT, "联系 ***", 5, "noLimit",
            List.of(), List.of());
        verify(webSearchQuota).getCache(eq(expectedKey));
        verify(webSearchQuota).putCache(eq(expectedKey), anyString());

        WebSearchLogData log = captureLog();
        assertThat(log.queryMasked()).isEqualTo("联系 ***");
        assertThat(log.queryHash()).isEqualTo(WebSearchTools.sha256Hex("联系 ***"));
        assertThat(log.toString()).doesNotContain("13800001111");
    }

    @Test
    void 账本与缓存写入抛异常_不影响搜索返回() {
        doThrow(new RuntimeException("ledger down"))
            .when(webSearchQuota).log(any(WebSearchLogData.class));
        doThrow(new RuntimeException("cache down"))
            .when(webSearchQuota).putCache(anyString(), anyString());
        upstreamReturns(200, okBody("https://a.com/x"));
        String json = call("天气", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(out.path("total").asInt()).isEqualTo(1);
        verify(webSearchQuota).log(any(WebSearchLogData.class));
        verify(webSearchQuota).putCache(anyString(), anyString());
    }

    @Test
    void 额度为零_返回DISABLED_先读缓存_不触计数也不承诺明日恢复() {
        // dspro P2-2：0 的语义=「未开放」而非「当日用完」——须区别于 LIMIT 文案
        when(quotaService.billingAwareLimits(anyString(), anyLong()))
            .thenReturn(new AssistantUserQuotaService.BillingAwareLimits(50, 0, false, false, null, false));
        forbidUpstream();
        String json = call("今天北京天气", null, null);
        assertThat(json).contains("\"status\":\"DISABLED\"");
        assertThat(json).contains("未开放");
        assertThat(json).doesNotContain("明日 0 点自动恢复");
        // 缓存先读、零额度在闸前短路——不触 Redis 计数也不出网
        verify(webSearchQuota).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        assertThat(captureLog().status()).isEqualTo("DISABLED");
    }

    @Test
    void include非法_不过配额闸直接BAD_REQUEST() {
        // 语法非法在 trySearchReserve 之前短路——不消耗额度也不出网
        forbidUpstream();
        String json = call("天气", "https://bad.com", null);
        assertThat(json).contains("\"status\":\"BAD_REQUEST\"");
        assertThat(json).contains("include 域名列表格式不对");
        verify(webSearchQuota, never()).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        assertThat(captureLog().status()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void exclude非法_直接BAD_REQUEST() {
        forbidUpstream();
        String json = call("天气", null, "a.com/path");
        assertThat(json).contains("\"status\":\"BAD_REQUEST\"");
        assertThat(json).contains("exclude 域名列表格式不对");
        verify(webSearchQuota, never()).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        assertThat(captureLog().status()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void 搜索词超长_BAD_REQUEST不过闸() {
        forbidUpstream();
        String json = call("长".repeat(101), null, null);
        assertThat(json).contains("\"status\":\"BAD_REQUEST\"");
        verify(webSearchQuota, never()).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        assertThat(captureLog().status()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void 注册闸_系统参数无key时看钥匙池_有可用BOCHA钥匙即注册_探测不调用pickKey() {
        AiSearchServiceVo bocha = new AiSearchServiceVo();
        bocha.setProvider("BOCHA");
        bocha.setEnabled("1");
        bocha.setHasKey(true);
        when(searchService.list(TENANT)).thenReturn(List.of(bocha));

        assertThat(WebSearchTools.shouldRegisterWebSearch(true, TENANT, () -> "", searchService)).isTrue();
        // 探测必须是只读的：不调用有选路副作用的 pickKey（推进轮询序号 / 改写 lastPickedId）
        verify(searchService, never()).pickKey(anyString(), anyString());
        verify(searchService, times(1)).list(TENANT);
        // 开关关着时连探测都不该发生（不碰数据库）
        assertThat(WebSearchTools.shouldRegisterWebSearch(false, TENANT, () -> "", searchService)).isFalse();
        verify(searchService, times(1)).list(TENANT);
    }

    @Test
    void 注册闸_钥匙池只认启用BOCHA且有key_池探测异常failClosed() {
        AiSearchServiceVo disabled = new AiSearchServiceVo();
        disabled.setProvider("BOCHA");
        disabled.setEnabled("0");
        disabled.setHasKey(true);
        AiSearchServiceVo keyless = new AiSearchServiceVo();
        keyless.setProvider("BOCHA");
        keyless.setEnabled("1");
        keyless.setHasKey(false);
        AiSearchServiceVo otherProvider = new AiSearchServiceVo();
        otherProvider.setProvider("OTHER");
        otherProvider.setEnabled("1");
        otherProvider.setHasKey(true);
        when(searchService.list(TENANT)).thenReturn(List.of(disabled, keyless, otherProvider));
        assertThat(WebSearchTools.shouldRegisterWebSearch(true, TENANT, () -> "", searchService)).isFalse();

        when(searchService.list(TENANT)).thenThrow(new IllegalStateException("db down"));
        assertThat(WebSearchTools.shouldRegisterWebSearch(true, TENANT, () -> "", searchService)).isFalse();
        // 系统参数可用时短路，不再读钥匙池
        assertThat(WebSearchTools.shouldRegisterWebSearch(true, TENANT, () -> "sk-sys", searchService)).isTrue();
    }

    @Test
    void 进度帧_用脱敏词_不泄露原始搜索词() {
        when(piiFilter.mask("联系 13800001111", TENANT)).thenReturn("联系 ***");
        upstreamReturns(200, okBody("https://a.com/x"));
        List<String> frames = new ArrayList<>();
        ToolEmitter emitter = chunk ->
            frames.add(((TextBlock) chunk.getOutput().get(0)).getText());
        String json = tools.webSearch(null, emitter, "联系 13800001111", 5, null, null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("OK");
        assertThat(frames).isNotEmpty();
        assertThat(frames).anyMatch(f -> f.contains("正在搜索「联系 ***」"));
        assertThat(frames).noneMatch(f -> f.contains("13800001111"));
        assertThat(json).doesNotContain("13800001111");

        // 同类另一类 PII（邮箱）：进度帧同样只用脱敏词，不泄露原始邮箱
        when(piiFilter.mask("邮箱 a@b.com", TENANT)).thenReturn("邮箱 a**@b.com");
        frames.clear();
        String json2 = tools.webSearch(null, emitter, "邮箱 a@b.com", 5, null, null, null);
        assertThat(readTree(json2).path("status").asText()).isEqualTo("OK");
        assertThat(frames).anyMatch(f -> f.contains("正在搜索「邮箱 a**@b.com」"));
        assertThat(frames).noneMatch(f -> f.contains("a@b.com"));
        assertThat(json2).doesNotContain("a@b.com");
    }

    /** 抓取 WebSearchTools 自身 logger 的输出（用于断言日志不落上游响应体/异常消息片段）。 */
    private static List<String> captureLogs(Supplier<String> action) {
        Logger logger = (Logger) LoggerFactory.getLogger(WebSearchTools.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.get();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void 上游失败与异常日志_不记录响应体和异常消息片段() {
        // 1) 上游非 200：响应体不得进日志
        upstreamReturns(403, "{\"message\":\"SECRET-UPSTREAM-BODY-403\"}");
        List<String> logs403 = captureLogs(() -> call("天气", null, null));
        assertThat(logs403).isNotEmpty();
        assertThat(logs403).noneMatch(l -> l.contains("SECRET-UPSTREAM-BODY-403"));
        assertThat(logs403).noneMatch(l -> l.contains("body="));

        // 2) 上游 200 但结构非数组：响应体不得进日志
        upstreamReturns(200,
            "{\"code\":500,\"data\":{\"webPages\":{}},\"debug\":\"SECRET-UPSTREAM-BODY-200\"}");
        List<String> logs200 = captureLogs(() -> call("天气", null, null));
        assertThat(logs200).noneMatch(l -> l.contains("SECRET-UPSTREAM-BODY-200"));
        assertThat(logs200).noneMatch(l -> l.contains("body="));

        // 3) 上游 200 但响应体不是 JSON：Jackson 解析异常消息本身带源片段，日志仍不得出现
        upstreamReturns(200, "SECRET-UPSTREAM-BODY-PARSE not-json");
        List<String> logsParse = captureLogs(() -> call("天气", null, null));
        assertThat(logsParse).noneMatch(l -> l.contains("SECRET-UPSTREAM-BODY-PARSE"));

        // 4) 调用抛异常：异常 message 可能携带响应片段，日志只记类型不记消息
        upstreamThrows(new IllegalStateException("SECRET-UPSTREAM-BODY-EXC"));
        List<String> logsExc = captureLogs(() -> call("天气", null, null));
        assertThat(logsExc).noneMatch(l -> l.contains("SECRET-UPSTREAM-BODY-EXC"));
    }

    @Test
    void 脱敏抛异常_failClosed_返回ERROR_不缓存不扣额度不出网_账本不落原文() {
        when(piiFilter.mask(anyString(), anyString())).thenThrow(new IllegalStateException("mask down"));
        forbidUpstream();
        String json = call("联系 13800001111", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("ERROR");
        assertThat(out.path("message").asText()).contains("脱敏服务暂不可用");
        assertThat(json).doesNotContain("13800001111");
        verify(webSearchQuota, never()).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        verify(webSearchQuota, never()).refundSearch(any(SearchKeys.class));
        verify(webSearchQuota, never()).putCache(anyString(), anyString());
        verify(searchService, never()).countSearch(anyString(), anyString(), any());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("ERROR");
        assertThat(log.errorCode()).isEqualTo("pii_mask_unavailable");
        assertThat(log.queryMasked()).isEmpty();
        assertThat(log.queryHash()).isEqualTo(WebSearchTools.sha256Hex(""));
        assertThat(log.toString()).doesNotContain("13800001111");
    }

    @Test
    void 脱敏返回null_failClosed_返回ERROR且不出网() {
        when(piiFilter.mask(anyString(), anyString())).thenReturn(null);
        forbidUpstream();
        String json = call("联系 13800001111", null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("ERROR");
        assertThat(out.path("message").asText()).contains("脱敏服务暂不可用");
        assertThat(json).doesNotContain("13800001111");
        verify(webSearchQuota, never()).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("ERROR");
        assertThat(log.errorCode()).isEqualTo("pii_mask_unavailable");
        assertThat(log.queryMasked()).isEmpty();
    }

    @Test
    void 脱敏器未装配_failClosed_返回ERROR且不出网() {
        WebSearchTools noFilterTools =
            new WebSearchTools(identity, configService, null, webSearchQuota, quotaService)
                .searchService(searchService);
        noFilterTools.upstreamCaller((apiKey, requestBody) -> {
            throw new AssertionError("前置短路不应请求上游");
        });
        String json = noFilterTools.webSearch("联系 13800001111", 5, null, null, null);
        JsonNode out = readTree(json);
        assertThat(out.path("status").asText()).isEqualTo("ERROR");
        assertThat(out.path("message").asText()).contains("脱敏服务暂不可用");
        assertThat(json).doesNotContain("13800001111");
        verify(webSearchQuota, never()).getCache(anyString());
        verify(webSearchQuota, never()).trySearchReserve(anyString(), anyLong(), anyString(), anyString(), anyInt());
        WebSearchLogData log = captureLog();
        assertThat(log.status()).isEqualTo("ERROR");
        assertThat(log.errorCode()).isEqualTo("pii_mask_unavailable");
        assertThat(log.queryMasked()).isEmpty();
    }

    @Test
    void 进度帧_按开始到结束顺序发出_且帧失败不影响执行() {
        List<String> frames = new ArrayList<>();
        ToolEmitter emitter = new ToolEmitter() {
            @Override
            public void emit(ToolResultBlock chunk) {
                frames.add(((TextBlock) chunk.getOutput().get(0)).getText());
            }
        };
        WebSearchTools.emitProgress(emitter, "正在搜索「北京天气」");
        WebSearchTools.emitProgress(emitter, "已找到 3 条结果");
        assertThat(frames).containsExactly("正在搜索「北京天气」", "已找到 3 条结果");

        ToolEmitter broken = chunk -> {
            throw new IllegalStateException("sink closed");
        };
        WebSearchTools.emitProgress(broken, "不会把调用带崩");
    }
}
