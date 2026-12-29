package com.smartdock.service.support;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.aibilling.service.UsageRecorder;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiUsage;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 计费批 Q5 回归（dsflash P1 回修）：回合角标只报预付层「实际扣」的积分。
 *
 * <p>缺口走钱包兜底 / 开关关闭免扣时，不能把请求值报成套餐已扣——
 * 否则「套餐 N 积分 + 钱包补缺口」会把同一笔消费展示两次。</p>
 */
class AiBillingSettlementLayersUnitTest {

    private final AiUsageMapper usageMapper = mock(AiUsageMapper.class);
    private final IAiModelPriceService priceService = mock(IAiModelPriceService.class);
    private final AiCreditLedgerMapper creditLedgerMapper = mock(AiCreditLedgerMapper.class);
    private final BillingGate billingGate = mock(BillingGate.class);

    private AiBillingService service(IAiCreditService creditService, AiBillingResolver resolver,
                                     TenantWalletService walletService) {
        // Mockito 对 Long 的默认返回是 0（不是 null）——不显式置空会被当成「幂等键已落账」短路
        when(walletService.deductedBizIdByIdempotency(anyString())).thenReturn(null);
        when(billingGate.isOpen("t1")).thenReturn(true);
        UsageRecorder recorder = new UsageRecorder(usageMapper, priceService, walletService,
            creditLedgerMapper, creditService, billingGate, resolver);
        return new AiBillingService(usageMapper, recorder, billingGate);
    }

    private AiConfig config() {
        AiConfig config = new AiConfig();
        config.setTenantId("t1");
        config.setConfigId(1L);
        config.setProvider("TEST");
        config.setModelName("fixed-call");
        config.setBillingMode(AiBillingCalculator.BILLING_MODE_OFFICIAL_TOKEN);
        config.setUnitPricePerCall(new BigDecimal("0.05"));
        return config;
    }

    private IAiCreditService creditService(IAiCreditService.CreditDeduction deduction) {
        IAiCreditService creditService = mock(IAiCreditService.class);
        when(creditService.platformFactor()).thenReturn(BigDecimal.ONE);
        when(creditService.deductTwoLayer(anyString(), anyLong(), nullable(String.class), anyString(),
            any(), anyString(), any(), any(), nullable(String.class), any())).thenReturn(deduction);
        return creditService;
    }

    @Test
    @Tag("local")
    void walletFallbackReportsOnlyActuallyDeductedPrepaidCredits() {
        // 请求 5 积分：周池只扣到 3，缺口 2 由钱包兜底 ¥0.02
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(3, 0, 2, false));
        AiBillingResolver resolver = mock(AiBillingResolver.class);
        when(resolver.walletFallbackEnabled("t1")).thenReturn(true);
        TenantWalletService walletService = mock(TenantWalletService.class);
        when(walletService.deductForAiUsageJoinTx(anyString(), any(), anyString(), anyLong(),
            anyString(), nullable(String.class), any())).thenReturn(999L);

        AiBillingService.Settlement settlement = service(creditService, resolver, walletService)
            .recordTransactionalUnifiedDetail(config(), "PROFILE_DIAGNOSE", "scene", null, 10, true, null,
                1L, "idem-fallback", BigDecimal.ONE, true, "req-1", BigDecimal.ONE, null);

        assertThat(settlement.credits()).isEqualTo(3);
        assertThat(settlement.walletYuan()).isEqualByComparingTo("0.02");
        assertThat(settlement.source()).isEqualTo("PREPAID+WALLET");
    }

    @Test
    @Tag("local")
    void fallbackOffDoesNotReportUnpaidGapAsPrepaidCredits() {
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(3, 0, 2, false));
        AiBillingResolver resolver = mock(AiBillingResolver.class);
        when(resolver.walletFallbackEnabled("t1")).thenReturn(false);

        AiBillingService.Settlement settlement = service(creditService, resolver, mock(TenantWalletService.class))
            .recordTransactionalUnifiedDetail(config(), "PROFILE_DIAGNOSE", "scene", null, 10, true, null,
                1L, "idem-off", BigDecimal.ONE, true, "req-2", BigDecimal.ONE, null);

        assertThat(settlement.credits()).isEqualTo(3);
        assertThat(settlement.walletYuan()).isNull();
        assertThat(settlement.source()).isEqualTo("PREPAID");
    }

    @Test
    @Tag("local")
    void blankRequestIdIsDerivedFromTheInsertedUsageId() {
        // 计费运营闭环 Q4：助手链不传请求号时，两层流水必须落「req-<usageId>」，
        // 否则覆盖巡检把预扣行全报成「两边都没扣」（2026-12-13 实证：装饰器原用独立雪花号）。
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(5, 0, 0, false));
        AiBillingService service = service(creditService, mock(AiBillingResolver.class), mock(TenantWalletService.class));

        service.recordTransactionalUnifiedDetail(config(), "ASSISTANT_CHAT", "scene", null, 10, true, null,
            1L, "idem-req", BigDecimal.ONE, true, null, BigDecimal.ONE, null);

        ArgumentCaptor<AiUsage> usageCap = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(usageCap.capture());
        ArgumentCaptor<String> requestCap = ArgumentCaptor.forClass(String.class);
        verify(creditService).deductTwoLayer(eq("t1"), anyLong(), eq("scene"), eq("idem-req:credit"),
            eq(1L), eq("fixed-call"), any(), any(), requestCap.capture(), isNull());
        assertThat(requestCap.getValue()).isEqualTo("req-" + usageCap.getValue().getUsageId());
    }

    @Test
    @Tag("local")
    void fullyPaidPrepaidTurnHasNoWalletLayer() {
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(5, 0, 0, false));
        AiBillingResolver resolver = mock(AiBillingResolver.class);

        AiBillingService.Settlement settlement = service(creditService, resolver, mock(TenantWalletService.class))
            .recordTransactionalUnifiedDetail(config(), "PROFILE_DIAGNOSE", "scene", null, 10, true, null,
                1L, "idem-full", BigDecimal.ONE, true, "req-3", BigDecimal.ONE, null);

        assertThat(settlement.credits()).isEqualTo(5);
        assertThat(settlement.walletYuan()).isNull();
        assertThat(settlement.source()).isEqualTo("PREPAID");
    }

    @Test
    @Tag("local")
    void explicitTokenCreditPriceDeductsByUsageWithoutCnyPrice() {
        AiConfig config = config();
        config.setCreditPricingMode(AiCreditPricing.MODE_TOKEN);
        config.setCreditInputPerMillion(new BigDecimal("100000"));
        config.setCreditOutputPerMillion(new BigDecimal("500000"));
        // 积分价即最终价：手工倍率 2.00、平台系数 1.20、调用方传入 1.5，都不得影响显式价扣分
        config.setCreditMultiplier(new BigDecimal("2"));
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(2400, 0, 0, false));
        when(creditService.platformFactor()).thenReturn(new BigDecimal("1.20"));
        AiBillingService.Settlement settlement = service(creditService, mock(AiBillingResolver.class),
            mock(TenantWalletService.class))
            .recordTransactionalUnifiedDetail(config, "ASSISTANT_CHAT", "scene",
                new AiTokenUsageSnapshot(20000, 0, 800, 20800), 10, true, null, 1L,
                "idem-credit-token", new BigDecimal("1.5"), true, "req-credit-token",
                BigDecimal.ONE, null);

        assertThat(settlement.credits()).isEqualTo(2400);
        assertThat(settlement.walletYuan()).isNull();
        assertThat(settlement.source()).isEqualTo("PREPAID");
        verify(creditService).deductTwoLayer(eq("t1"), eq(2400L), eq("scene"),
            eq("idem-credit-token:credit"), eq(1L), eq("fixed-call"), eq(BigDecimal.ONE), any(),
            eq("req-credit-token"), isNull());
    }

    @Test
    @Tag("local")
    void explicitFreeCreditPriceNeverDeductsCreditsOrWallet() {
        AiConfig config = config();
        config.setCreditPricingMode(AiCreditPricing.MODE_FREE);
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(1, 0, 0, false));
        TenantWalletService walletService = mock(TenantWalletService.class);
        AiBillingService.Settlement settlement = service(creditService, mock(AiBillingResolver.class), walletService)
            .recordTransactionalUnifiedDetail(config, "ASSISTANT_CHAT", "scene",
                new AiTokenUsageSnapshot(20000, 0, 800, 20800), 10, true, null, 1L,
                "idem-credit-free", BigDecimal.ONE, true, "req-credit-free",
                BigDecimal.ONE, null);

        assertThat(settlement.credits()).isZero();
        assertThat(settlement.walletYuan()).isNull();
        verify(creditService, never()).deductTwoLayer(anyString(), anyLong(), nullable(String.class),
            anyString(), any(), anyString(), any(), any(), nullable(String.class), any());
        verify(walletService, never()).deductForAiUsageJoinTx(anyString(), any(), anyString(), anyLong(),
            anyString(), nullable(String.class), any());
    }

    @Test
    @Tag("local")
    void creditPriceOnlyModelDoesNotUseWalletFallbackForGap() {
        AiConfig config = config();
        config.setCreditPricingMode(AiCreditPricing.MODE_TOKEN);
        config.setCreditInputPerMillion(new BigDecimal("100000"));
        config.setCreditOutputPerMillion(new BigDecimal("500000"));
        IAiCreditService creditService = creditService(new IAiCreditService.CreditDeduction(2, 0, 3, false));
        AiBillingResolver resolver = mock(AiBillingResolver.class);
        when(resolver.walletFallbackEnabled("t1")).thenReturn(true);
        TenantWalletService walletService = mock(TenantWalletService.class);

        AiBillingService.Settlement settlement = service(creditService, resolver, walletService)
            .recordTransactionalUnifiedDetail(config, "ASSISTANT_CHAT", "scene",
                new AiTokenUsageSnapshot(20000, 0, 800, 20800), 10, true, null, 1L,
                "idem-credit-only", BigDecimal.ONE, true, "req-credit-only",
                BigDecimal.ONE, null);

        assertThat(settlement.credits()).isEqualTo(2);
        assertThat(settlement.walletYuan()).isNull();
        verify(walletService, never()).deductForAiUsageJoinTx(anyString(), any(), anyString(), anyLong(),
            anyString(), nullable(String.class), any());
    }
}
