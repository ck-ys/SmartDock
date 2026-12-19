package com.smartdock.assistant.engine.tools;

import cn.hutool.http.HttpException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.service.IAiSearchService;
import io.agentscope.core.agent.RuntimeContext;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 联网搜索增强纯函数单测（2026-12-19 WP-C，@Tag("local")）。
 *
 * <p>只测不碰 Redis / 不碰网络的纯函数：上游人话映射（403 余额不足）、超时识别、站点解析与匹配、
 * 条数/时间范围归一、include/exclude 请求体组装、缓存键稳定性与隔离、会话回合锚、keySource 归一。
 * 走闸/退款/账本落的流程用 {@code WebSearchToolsParamUnitTest}（dev 组，内存桩上游）。</p>
 */
@Tag("local")
class WebSearchEnhancementLocalTest {

    @Test
    void 上游人话映射_403改为余额不足_其余保持人话() {
        assertThat(WebSearchTools.describeHttpFailure(401)).contains("密钥无效").contains("不要重试");
        assertThat(WebSearchTools.describeHttpFailure(403))
            .contains("搜索服务余额不足").contains("套餐").contains("不要重试")
            .doesNotContain("权限不足");
        assertThat(WebSearchTools.describeHttpFailure(410)).contains("已下线");
        assertThat(WebSearchTools.describeHttpFailure(429)).contains("太频繁").contains("稍等");
        assertThat(WebSearchTools.describeHttpFailure(503)).contains("HTTP 503");
    }

    @Test
    void 超时识别_直接包装与类名消息都算_其它异常不算() {
        assertThat(WebSearchTools.isTimeout(new SocketTimeoutException("Read timed out"))).isTrue();
        assertThat(WebSearchTools.isTimeout(
            new RuntimeException(new SocketTimeoutException("connect timed out")))).isTrue();
        assertThat(WebSearchTools.isTimeout(new HttpTimeoutException("request timed out"))).isTrue();
        assertThat(WebSearchTools.isTimeout(new TimeoutException("timed out"))).isTrue();
        // Hutool HttpException 包住的超时（类名不带 timeout，消息带 "Read timed out"）
        assertThat(WebSearchTools.isTimeout(new HttpException("Read timed out"))).isTrue();
        assertThat(WebSearchTools.isTimeout(new IllegalStateException("boom"))).isFalse();
        assertThat(WebSearchTools.isTimeout(new IOException("Connection reset"))).isFalse();
    }

    @Test
    void 站点列表解析与兜底过滤_口径不变() {
        assertThat(WebSearchTools.parseSites(" A.com | b.com || c.d.cn "))
            .containsExactly("a.com", "b.com", "c.d.cn");
        assertThat(WebSearchTools.parseSites(null)).isEmpty();
        assertThat(WebSearchTools.parseSites("  ")).isEmpty();
        assertThat(WebSearchTools.parseSites("a")).isNull();
        assertThat(WebSearchTools.parseSites("https://a.com")).isNull();
        assertThat(WebSearchTools.parseSites("a.com/path")).isNull();
        assertThat(WebSearchTools.parseSites("a.com|bad name")).isNull();

        List<String> inc = List.of("edu.cn");
        List<String> exc = List.of("spam.com");
        assertThat(WebSearchTools.siteAllowed("https://www.ncst.edu.cn/a", inc, List.of())).isTrue();
        assertThat(WebSearchTools.siteAllowed("https://x.fakedu.cn/", inc, List.of())).isFalse();
        assertThat(WebSearchTools.siteAllowed("https://a.spam.com/x", List.of(), exc)).isFalse();
        assertThat(WebSearchTools.siteAllowed("https://ok.com/x", List.of(), exc)).isTrue();
        // 先剔除再只留：同时命中 exclude 与 include 的站点剔除
        assertThat(WebSearchTools.siteAllowed("https://sub.edu.cn/x", List.of("edu.cn"), List.of("sub.edu.cn"))).isFalse();
        assertThat(WebSearchTools.siteAllowed("not-a-url", List.of(), exc)).isTrue();
        assertThat(WebSearchTools.siteAllowed("not-a-url", inc, List.of())).isFalse();
    }

    @Test
    void 条数夹到1到20_默认10_时间范围非法回noLimit() {
        assertThat(WebSearchTools.normalizeCount(null)).isEqualTo(10);
        assertThat(WebSearchTools.normalizeCount(-5)).isEqualTo(1);
        assertThat(WebSearchTools.normalizeCount(0)).isEqualTo(1);
        assertThat(WebSearchTools.normalizeCount(1)).isEqualTo(1);
        assertThat(WebSearchTools.normalizeCount(10)).isEqualTo(10);
        assertThat(WebSearchTools.normalizeCount(20)).isEqualTo(20);
        assertThat(WebSearchTools.normalizeCount(21)).isEqualTo(20);
        assertThat(WebSearchTools.normalizeCount(999)).isEqualTo(20);

        for (String ok : List.of("oneDay", "oneWeek", "oneMonth", "oneYear", "noLimit")) {
            assertThat(WebSearchTools.normalizeFreshness(ok)).isEqualTo(ok);
        }
        assertThat(WebSearchTools.normalizeFreshness(null)).isEqualTo("noLimit");
        assertThat(WebSearchTools.normalizeFreshness("   ")).isEqualTo("noLimit");
        assertThat(WebSearchTools.normalizeFreshness("lastYear")).isEqualTo("noLimit");
        assertThat(WebSearchTools.normalizeFreshness("ONEDAY")).isEqualTo("noLimit");
        assertThat(WebSearchTools.normalizeFreshness(" oneWeek ")).isEqualTo("oneWeek");
    }

    @Test
    void 请求体组装_include与exclude转发上游_空不发() {
        ObjectNode withInclude = WebSearchTools.buildRequestBody(
            "天气", 10, "oneWeek", List.of("a.com", "b.com"), List.of());
        assertThat(withInclude.path("query").asText()).isEqualTo("天气");
        assertThat(withInclude.path("count").asInt()).isEqualTo(10);
        assertThat(withInclude.path("freshness").asText()).isEqualTo("oneWeek");
        assertThat(withInclude.path("summary").asBoolean()).isTrue();
        assertThat(withInclude.path("include").asText()).isEqualTo("a.com|b.com");
        assertThat(withInclude.has("exclude")).isFalse();

        ObjectNode withExclude = WebSearchTools.buildRequestBody(
            "天气", 20, "noLimit", List.of(), List.of("bad.com", "evil.com"));
        assertThat(withExclude.has("include")).isFalse();
        assertThat(withExclude.path("exclude").asText()).isEqualTo("bad.com|evil.com");

        ObjectNode noSites = WebSearchTools.buildRequestBody("天气", 1, "noLimit", null, null);
        assertThat(noSites.has("include")).isFalse();
        assertThat(noSites.has("exclude")).isFalse();
    }

    @Test
    void 缓存键_稳定且按租户与每个参数隔离() {
        String base = WebSearchTools.cacheKey("000000", "天气", 10, "noLimit",
            List.of("a.com", "b.com"), List.of("c.com"));
        assertThat(base).startsWith("t:000000:assistant:websearch:cache:");
        String hash = base.substring("t:000000:assistant:websearch:cache:".length());
        assertThat(hash).hasSize(64).matches("[0-9a-f]{64}");
        // 同参数再算一次稳定
        assertThat(WebSearchTools.cacheKey("000000", "天气", 10, "noLimit",
            List.of("a.com", "b.com"), List.of("c.com"))).isEqualTo(base);
        // include/exclude 站点集合顺序不影响（排序后进哈希）
        assertThat(WebSearchTools.cacheKey("000000", "天气", 10, "noLimit",
            List.of("b.com", "a.com"), List.of("c.com"))).isEqualTo(base);

        // 租户隔离
        assertThat(WebSearchTools.cacheKey("000001", "天气", 10, "noLimit",
            List.of("a.com", "b.com"), List.of("c.com"))).isNotEqualTo(base);
        // 参数隔离：脱敏词 / 条数 / 时间范围 / include / exclude 任一不同都不同键
        assertThat(WebSearchTools.cacheKey("000000", "天气2", 10, "noLimit",
            List.of("a.com", "b.com"), List.of("c.com"))).isNotEqualTo(base);
        assertThat(WebSearchTools.cacheKey("000000", "天气", 11, "noLimit",
            List.of("a.com", "b.com"), List.of("c.com"))).isNotEqualTo(base);
        assertThat(WebSearchTools.cacheKey("000000", "天气", 10, "oneWeek",
            List.of("a.com", "b.com"), List.of("c.com"))).isNotEqualTo(base);
        assertThat(WebSearchTools.cacheKey("000000", "天气", 10, "noLimit",
            List.of("a.com"), List.of("c.com"))).isNotEqualTo(base);
        assertThat(WebSearchTools.cacheKey("000000", "天气", 10, "noLimit",
            List.of("a.com", "b.com"), List.of("d.com"))).isNotEqualTo(base);
        assertThat(WebSearchTools.cacheKey("000000", "天气", 10, "noLimit",
            List.of("a.com", "b.com"), List.of())).isNotEqualTo(base);
    }

    @Test
    void 会话回合锚_优先threadId再sessionId_子体键剥回父会话() {
        RuntimeContext withSession = RuntimeContext.builder().sessionId("th-1").runId("run-1").build();
        assertThat(WebSearchTools.anchorThreadId(withSession)).isEqualTo("th-1");
        assertThat(WebSearchTools.anchorRunId(withSession)).isEqualTo("run-1");

        RuntimeContext withThread = RuntimeContext.builder().threadId("th-2").sessionId("th-3").build();
        assertThat(WebSearchTools.anchorThreadId(withThread)).isEqualTo("th-2");

        // 子体会话键 parent#sub:run 剥回父会话 threadId（子体计数必须落父锚）
        RuntimeContext childKey = RuntimeContext.builder().sessionId("parent-th#sub:child-run").build();
        assertThat(WebSearchTools.anchorThreadId(childKey)).isEqualTo("parent-th");

        // 显式扩展键优先（子体可显式传父会话锚）
        RuntimeContext parentExtra = RuntimeContext.builder().sessionId("child")
            .put("smartdock.parentThreadId", "p-th").put("smartdock.parentRunId", "p-run").build();
        assertThat(WebSearchTools.anchorThreadId(parentExtra)).isEqualTo("p-th");
        assertThat(WebSearchTools.anchorRunId(parentExtra)).isEqualTo("p-run");

        // 裸 parentThreadId/parentRunId 扩展也认
        RuntimeContext bareParent = RuntimeContext.builder().sessionId("child")
            .put("parentThreadId", "bare-th").put("parentRunId", "bare-run").build();
        assertThat(WebSearchTools.anchorThreadId(bareParent)).isEqualTo("bare-th");
        assertThat(WebSearchTools.anchorRunId(bareParent)).isEqualTo("bare-run");

        // AgentScope 子体上下文标准父锚映射（agentscope.journal.parent）兜底
        RuntimeContext journalChild = RuntimeContext.builder().sessionId("parent#sub:run-9")
            .runId("child-run")
            .put("agentscope.journal.parent",
                java.util.Map.of("parentThreadId", "journal-th", "parentRunId", "journal-run"))
            .build();
        assertThat(WebSearchTools.anchorThreadId(journalChild)).isEqualTo("journal-th");
        assertThat(WebSearchTools.anchorRunId(journalChild)).isEqualTo("journal-run");

        // 框架默认主线程占位值 "main" 必须忽略（Builder 未显式给 threadId 时自动填）
        RuntimeContext defaultMain = RuntimeContext.builder().sessionId("agui-thread").build();
        assertThat(defaultMain.getThreadId()).isEqualTo("main");
        assertThat(WebSearchTools.anchorThreadId(defaultMain)).isEqualTo("agui-thread");

        assertThat(WebSearchTools.anchorThreadId(null)).isEmpty();
        assertThat(WebSearchTools.anchorRunId(null)).isEmpty();
        assertThat(WebSearchTools.anchorThreadId(RuntimeContext.empty())).isEmpty();
        assertThat(WebSearchTools.anchorRunId(RuntimeContext.empty())).isEmpty();
    }

    @Test
    void keySource判定_系统参数兜底与池来源归一() {
        IAiSearchService.PickedKey sys = WebSearchTools.sysConfigPickedKey("  sk-abc123  ");
        assertThat(sys.apiKey()).isEqualTo("sk-abc123");
        assertThat(sys.keyId()).isNull();
        assertThat(sys.source()).isEqualTo(IAiSearchService.PickedKey.SOURCE_SYS_CONFIG);

        IAiSearchService.PickedKey disabled = WebSearchTools.sysConfigPickedKey("off");
        assertThat(disabled.apiKey()).isEmpty();
        assertThat(disabled.keyId()).isNull();
        assertThat(disabled.source()).isEqualTo("SYS_CONFIG");

        IAiSearchService.PickedKey pool = WebSearchTools.normalizePickedKey(
            new IAiSearchService.PickedKey(" sk-xyz789 ", 77L, IAiSearchService.PickedKey.SOURCE_POOL));
        assertThat(pool).isNotNull();
        assertThat(pool.apiKey()).isEqualTo("sk-xyz789");
        assertThat(pool.keyId()).isEqualTo(77L);
        assertThat(pool.source()).isEqualTo("POOL");

        // source 空归一为 POOL；非法 key 归一为 null（回落系统参数）
        IAiSearchService.PickedKey noSource = WebSearchTools.normalizePickedKey(
            new IAiSearchService.PickedKey("sk-q", 5L, null));
        assertThat(noSource).isNotNull();
        assertThat(noSource.source()).isEqualTo("POOL");
        assertThat(WebSearchTools.normalizePickedKey(
            new IAiSearchService.PickedKey("not-sk", 1L, "POOL"))).isNull();
        assertThat(WebSearchTools.normalizePickedKey(null)).isNull();
    }

    @Test
    void 账本站点列_合法JSON数组_非法留原串_空为null() {
        assertThat(WebSearchTools.siteListJson(null, List.of())).isNull();
        assertThat(WebSearchTools.siteListJson("  ", List.of())).isNull();
        assertThat(WebSearchTools.siteListJson("a.com|b.com", List.of("a.com", "b.com")))
            .isEqualTo("[\"a.com\",\"b.com\"]");
        assertThat(WebSearchTools.siteListJson("https://bad.com", null)).isEqualTo("https://bad.com");
    }
}
