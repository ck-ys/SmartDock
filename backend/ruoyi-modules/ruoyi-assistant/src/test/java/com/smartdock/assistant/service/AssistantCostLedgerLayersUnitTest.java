package com.smartdock.assistant.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 计费批 Q5 回归（dsflash P1 回修）：纯积分回合的钱包层必须是 null（不是 0 元），
 * 否则 enricher 会把「没扣钱包」判成「套餐 + 钱包都扣了」。
 */
class AssistantCostLedgerLayersUnitTest {

    @Test
    @Tag("local")
    void purePrepaidTurnHasNullWalletLayer() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulateLayers("run-prepaid-only", 12, null);

        AssistantCostLedger.Layer layer = ledger.takeLayers("run-prepaid-only");
        assertThat(layer.credits()).isEqualTo(12);
        assertThat(layer.walletYuan()).isNull();
    }

    @Test
    @Tag("local")
    void walletLayerAccumulatesWhenFallbackActuallyCharged() {
        AssistantCostLedger ledger = new AssistantCostLedger();
        ledger.accumulateLayers("run-two-layer", 3, new BigDecimal("0.02"));
        ledger.accumulateLayers("run-two-layer", 0, new BigDecimal("0.01"));

        AssistantCostLedger.Layer layer = ledger.takeLayers("run-two-layer");
        assertThat(layer.credits()).isEqualTo(3);
        assertThat(layer.walletYuan()).isEqualByComparingTo("0.03");
    }
}
