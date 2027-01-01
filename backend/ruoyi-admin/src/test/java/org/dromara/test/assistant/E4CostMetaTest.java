package org.dromara.test.assistant;

import io.agentscope.core.agui.event.AguiEvent;
import io.agentscope.core.agui.event.AguiEventType;
import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.assistant.engine.core.AssistantEventEnricher;
import com.smartdock.assistant.engine.core.AssistantReasoningGate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批E E4 单测：cost_meta CUSTOM 帧注入（RUN_FINISHED 前插队首）+ 累加器语义。
 * 纯逻辑直构（不依赖 Spring 上下文），与 A3ReasoningFilterTest 同款注入法。
 */
@Tag("dev")
class E4CostMetaTest {

    @Test
    void ledgerAccumulateAndTake() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("run-1", 100, new BigDecimal("0.001234"));
        ledger.accumulate("run-1", 200, new BigDecimal("0.002"));
        AssistantCostLedger.Cost cost = ledger.take("run-1");
        assertNotNull(cost);
        assertEquals(300, cost.tokens());
        assertFalse(cost.estimated());
        assertNull(cost.inputTokens());
        assertNull(cost.outputTokens());
        assertEquals(0, cost.yuan().compareTo(new BigDecimal("0.003234")), "微元累加无损: " + cost.yuan());
        assertNull(ledger.take("run-1"), "取走即清除（同 run 二次取为空）");
        assertNull(ledger.take("run-never"), "无记录返回 null");
        ledger.accumulate(null, 10, BigDecimal.ONE);
        ledger.accumulate(" ", 10, BigDecimal.ONE);
        assertTrue(ledger.take(null) == null, "空 runId 跳过");
    }

    @Test
    void ledgerSumsCallsAndKeepsAnyEstimateUntilTaken() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("mixed", 12L, 4L, 16, new BigDecimal("0.000001"), false);
        ledger.accumulate("mixed", 20L, 256L, 276, new BigDecimal("0.001234"), true);
        ledger.accumulate("mixed", 8L, 2L, 10, new BigDecimal("0.000005"), false);
        ledger.accumulate("mixed", 5, BigDecimal.ZERO);

        AssistantCostLedger.Cost cost = ledger.take("mixed");
        assertNotNull(cost);
        assertEquals(307L, cost.tokens());
        assertNull(cost.inputTokens(), "混入旧三参调用后不得把部分拆分当完整拆分");
        assertNull(cost.outputTokens(), "混入旧三参调用后不得把部分拆分当完整拆分");
        assertEquals(new BigDecimal("0.001240"), cost.yuan());
        assertTrue(cost.estimated());
        assertNull(ledger.take("mixed"));
    }

    @Test
    void completeBreakdownSumsAcrossCalls() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("full", 10L, 5L, 15, BigDecimal.ZERO, false);
        ledger.accumulate("full", 20L, 0L, 20, BigDecimal.ZERO, false);
        AssistantCostLedger.Cost cost = ledger.take("full");
        assertNotNull(cost);
        assertEquals(35L, cost.tokens());
        assertEquals(30L, cost.inputTokens());
        assertEquals(5L, cost.outputTokens());
    }

    @Test
    void realUsageKeepsReportedZeroAndDistinguishesMissingValues() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("real", 21L, 0L, 21, BigDecimal.ZERO, false);
        ledger.accumulate("real", 9L, null, 12, BigDecimal.ZERO, false);
        AssistantCostLedger.Cost cost = ledger.take("real");
        assertNotNull(cost);
        assertFalse(cost.estimated());
        assertEquals(33L, cost.tokens());
        assertEquals(30L, cost.inputTokens(), "输入侧两次都齐全，保留真实累计");
        assertNull(cost.outputTokens(), "后一次输出缺失，整轮输出不得冒充 0");
    }

    @Test
    void costMetaOmitsOnlyTheMissingSide() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("partial", null, 7L, 19, BigDecimal.ZERO, false);
        Map<?, ?> value = finishAndGetCostMeta(ledger, "partial");
        assertEquals(false, value.get("estimated"));
        assertFalse(value.containsKey("inputTokens"));
        assertEquals(7L, value.get("outputTokens"));

        ledger.accumulate("input-only", 0L, null, 9, BigDecimal.ZERO, false);
        Map<?, ?> inputOnly = finishAndGetCostMeta(ledger, "input-only");
        assertEquals(0L, inputOnly.get("inputTokens"));
        assertFalse(inputOnly.containsKey("outputTokens"));
    }

    @Test
    void ledgerEvictsOnlyTheOldestRunAtCapacity() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        for (int i = 0; i < 512; i++) {
            ledger.accumulate("run-" + i, 1L, 2L, 3, BigDecimal.ZERO, false);
        }
        ledger.accumulate("run-0", 1, BigDecimal.ZERO);
        ledger.accumulate(" ", 1L, 2L, 3, BigDecimal.ZERO, true);
        ledger.accumulate("run-512", 1L, 2L, 3, BigDecimal.ZERO, true);
        assertNull(ledger.take("run-0"));
        assertNotNull(ledger.take("run-1"));
        assertTrue(ledger.take("run-512").estimated());
    }

    @Test
    void ledgerStillRequiresPositiveTokensOrAmount() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("empty", 0L, 0L, 0, BigDecimal.ZERO, true);
        assertNull(ledger.take("empty"));
        ledger.accumulate("fee", null, null, 0, new BigDecimal("0.000001"), false);
        AssistantCostLedger.Cost cost = ledger.take("fee");
        assertNotNull(cost);
        assertEquals(new BigDecimal("0.000001"), cost.yuan());
    }

    @Test
    @SuppressWarnings("unchecked")
    void costMetaInjectedBeforeRunFinished() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("run-9", 456, new BigDecimal("0.0042"));
        // 闸开（gate isEnabled=true 才不进过滤分支）——直构 gate 不行（依赖 Spring 配置），
        // 用 null gate + isEnabled 语义不可控 → 改为验证 enrich 在 recorder/gate 均 null 时仍注入
        AssistantEventEnricher enricher = new AssistantEventEnricher(null, null, ledger, null, null, null, null, null, null, null, null);
        List<AguiEvent> events = new ArrayList<>(List.of(
            new AguiEvent.TextMessageContent("t", "run-9", "m1", "你好"),
            new AguiEvent.RunFinished("t", "run-9")));
        List<AguiEvent> out = enricher.enrich(null, events, ctx("t", "run-9"));
        assertEquals(3, out.size(), "RUN_FINISHED 批次插入 cost_meta 后=3 帧");
        assertEquals(AguiEventType.CUSTOM, out.get(0).getType(), "cost_meta 必须插队首（前端先收金额再收终态）");
        AguiEvent.Custom custom = (AguiEvent.Custom) out.get(0);
        assertEquals("cost_meta", custom.name());
        Map<String, Object> value = (Map<String, Object>) custom.value();
        assertEquals(456L, value.get("tokens"));
        assertEquals(false, value.get("estimated"));
        assertFalse(value.containsKey("inputTokens"));
        assertFalse(value.containsKey("outputTokens"));
        assertEquals(0, new BigDecimal(String.valueOf(value.get("yuan"))).compareTo(new BigDecimal("0.0042")));
        // 无 RUN_FINISHED 的批次不注入
        List<AguiEvent> plain = List.of(new AguiEvent.TextMessageContent("t", "run-9", "m2", "继续"));
        assertEquals(1, enricher.enrich(null, plain, ctx("t", "run-9")).size());
        // 取走后再次 RUN_FINISHED 不再注入（防重复计费观感）
        List<AguiEvent> again = List.of(new AguiEvent.RunFinished("t", "run-9"));
        assertEquals(1, enricher.enrich(null, again, ctx("t", "run-9")).size());
    }

    @Test
    void costMetaReportsEstimatedBreakdown() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("estimate", 14L, 256L, 270, BigDecimal.ZERO, true);

        Map<?, ?> value = finishAndGetCostMeta(ledger, "estimate");
        assertEquals(true, value.get("estimated"));
        assertEquals(14L, value.get("inputTokens"));
        assertEquals(256L, value.get("outputTokens"));
        assertEquals(270L, value.get("tokens"));
        assertEquals("NONE", value.get("source"));
        assertFalse(value.containsKey("walletYuan"));
    }

    @Test
    void combinedRealEstimatedCallsThroughEnricherStayCompleteAndEstimated() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulate("combo", 10L, 2L, 12, new BigDecimal("0.000100"), false);
        ledger.accumulate("combo", 20L, 30L, 50, new BigDecimal("0.000200"), true);
        ledger.accumulate("combo", 5L, 5L, 10, new BigDecimal("0.000300"), false);
        ledger.accumulateLayers("combo", 4, new BigDecimal("0.000123"));

        Map<?, ?> value = finishAndGetCostMeta(ledger, "combo");
        assertEquals(true, value.get("estimated"));
        assertEquals(72L, value.get("tokens"));
        assertEquals(35L, value.get("inputTokens"));
        assertEquals(37L, value.get("outputTokens"));
        assertEquals(4L, value.get("credits"));
        assertEquals(0, new BigDecimal(String.valueOf(value.get("yuan"))).compareTo(new BigDecimal("0.000600")));
        assertNull(ledger.take("combo"), "取走后二次为空");
    }

    @Test
    void layerOnlyCostMetaHasNoTokenBreakdown() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulateLayers("layer-only", 3, new BigDecimal("0.0042"));

        Map<?, ?> value = finishAndGetCostMeta(ledger, "layer-only");
        assertEquals(false, value.get("estimated"));
        assertFalse(value.containsKey("inputTokens"));
        assertFalse(value.containsKey("outputTokens"));
        assertEquals(0L, value.get("tokens"));
        assertEquals(BigDecimal.ZERO, value.get("yuan"));
        assertEquals(3L, value.get("credits"));
        assertEquals(new BigDecimal("0.004200"), value.get("walletYuan"));
        assertEquals("PREPAID+WALLET", value.get("source"));
    }

    private Map<?, ?> finishAndGetCostMeta(AssistantCostLedger ledger, String runId) {
        AssistantEventEnricher enricher = new AssistantEventEnricher(null, null, ledger, null, null, null, null, null, null, null, null);
        List<AguiEvent> out = enricher.enrich(null, List.of(new AguiEvent.RunFinished("t", runId)), ctx("t", runId));
        AguiEvent.Custom custom = assertInstanceOf(AguiEvent.Custom.class, out.getFirst());
        assertEquals("cost_meta", custom.name());
        return assertInstanceOf(Map.class, custom.value());
    }

    /** AguiStreamContext 直构（config 传 null——enricher 只读 threadId/runId） */
    private io.agentscope.core.agui.adapter.strategy.AguiStreamContext ctx(String threadId, String runId) {
        return new io.agentscope.core.agui.adapter.strategy.AguiStreamContext(threadId, runId,
            io.agentscope.core.agui.adapter.AguiAdapterConfig.builder().build());
    }
}
