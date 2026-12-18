package com.smartdock.aibilling.service;

import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiUsage;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingResolver;
import com.smartdock.service.support.TenantWalletService;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
 * 商业化 P0-2：只有「真正的余额不足」才能留痕为有意免扣；
 * 冻结 / 停用 / DB 异常不得写成 walletDeducted:false，必须上抛或留待对账计入异常。
 */
@Tag("local")
class UsageRecorderFailureUnitTest {

    private static final String TENANT = "t1";
    private static final String IDEM = "idem-1";
    private static final String REQ = "req-1";

    private final AiUsageMapper usageMapper = mock(AiUsageMapper.class);
    private final IAiModelPriceService priceService = mock(IAiModelPriceService.class);
    private final TenantWalletService walletService = mock(TenantWalletService.class);
    private final AiCreditLedgerMapper creditLedgerMapper = mock(AiCreditLedgerMapper.class);
    private final IAiCreditService creditService = mock(IAiCreditService.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final AiBillingResolver billingResolver = mock(AiBillingResolver.class);

    private UsageRecorder recorder() {
        when(billingGate.isOpen(TENANT)).thenReturn(true);
        when(walletService.deductedBizIdByIdempotency(anyString())).thenReturn(null);
        return new UsageRecorder(usageMapper, priceService, walletService, creditLedgerMapper,
            creditService, billingGate, billingResolver);
    }

    private static AiConfig config() {
        AiConfig c = new AiConfig();
        c.setConfigId(7L);
        c.setTenantId(TENANT);
        c.setProvider("provider-a");
        c.setModelName("model-a");
        c.setBillingMode("FIXED_PER_CALL");
        c.setUnitPricePerCall(new BigDecimal("0.02"));
        return c;
    }

    private void stubWalletDeductThrow(RuntimeException ex) {
        when(walletService.deductForAiUsageJoinTx(anyString(), any(), anyString(), anyLong(),
            anyString(), anyString(), nullable(Long.class))).thenThrow(ex);
    }

    @Test
    void 扣款命中冻结钱包_不得记为免扣_事务路径必须上抛且不落usage() {
        UsageRecorder recorder = recorder();
        stubWalletDeductThrow(new ServiceException("钱包已冻结，无法扣费", 423));

        assertThatThrownBy(() -> recorder.recordTransactionalUnifiedDetail(config(), "ASSISTANT_CHAT",
            "assist:chat", null, 120L, true, null, 1L, IDEM, BigDecimal.ONE, false, REQ,
            BigDecimal.ONE, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("冻结");

        verify(usageMapper, never()).insert(any(AiUsage.class));
    }

    @Test
    void 扣款命中停用钱包_不得记为免扣() {
        UsageRecorder recorder = recorder();
        stubWalletDeductThrow(new ServiceException("钱包已停用，无法扣费", 423));

        assertThatThrownBy(() -> recorder.recordTransactionalUnifiedDetail(config(), "ASSISTANT_CHAT",
            "assist:chat", null, 120L, true, null, 1L, IDEM, BigDecimal.ONE, false, REQ,
            BigDecimal.ONE, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("停用");

        verify(usageMapper, never()).insert(any(AiUsage.class));
    }

    @Test
    void 真正余额不足_仍保留既有insufficient免扣标记() {
        UsageRecorder recorder = recorder();
        stubWalletDeductThrow(new ServiceException("AI 助手额度不足，当前可用余额 0.0000 元", 402));

        recorder.recordTransactionalUnifiedDetail(config(), "ASSISTANT_CHAT", "assist:chat",
            null, 120L, true, null, 1L, IDEM, BigDecimal.ONE, false, REQ,
            BigDecimal.ONE, null);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        AiUsage usage = captor.getValue();
        assertThat(usage.getWalletLedgerId()).isNull();
        assertThat(usage.getPricingSnapshot())
            .contains("\"walletDeducted\":false")
            .contains("\"reason\":\"insufficient\"");
    }

    @Test
    void 非事务路径扣款DB异常_不得写免扣更新() {
        UsageRecorder recorder = recorder();
        stubWalletDeductThrow(new RuntimeException("db down"));

        recorder.record(config(), "ASSISTANT_CHAT", "assist:chat", null, 120L, true, null);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        assertThat(captor.getValue().getPricingSnapshot()).doesNotContain("\"walletDeducted\":false");
        verify(usageMapper, never()).update(any(), any());
    }

    @Test
    void 非事务路径扣款命中冻结钱包_不得留下免扣更新() {
        UsageRecorder recorder = recorder();
        stubWalletDeductThrow(new ServiceException("钱包已冻结，无法扣费", 423));

        recorder.record(config(), "ASSISTANT_CHAT", "assist:chat", null, 120L, true, null);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        assertThat(captor.getValue().getPricingSnapshot()).doesNotContain("\"walletDeducted\":false");
        verify(usageMapper, never()).update(any(), any());
    }

    @Test
    void 缺模型价格行_快照标记priceMissing供成本看板显示未知() {
        when(priceService.findEffectivePrice(eq(TENANT), anyString(), anyString())).thenReturn(null);
        when(billingGate.isOpen(TENANT)).thenReturn(true);
        when(walletService.deductedBizIdByIdempotency(anyString())).thenReturn(null);
        when(walletService.deductForAiUsageJoinTx(anyString(), any(), anyString(), anyLong(),
            anyString(), anyString(), nullable(Long.class))).thenReturn(999L);
        AiConfig c = config();
        c.setBillingMode("OFFICIAL_TOKEN");
        UsageRecorder recorder = new UsageRecorder(usageMapper, priceService, walletService,
            creditLedgerMapper, creditService, billingGate, billingResolver);

        recorder.recordTransactionalUnifiedDetail(c, "ASSISTANT_CHAT", "assist:chat",
            null, 120L, true, null, 1L, IDEM, BigDecimal.ONE, false, REQ,
            BigDecimal.ONE, null);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        assertThat(captor.getValue().getPricingSnapshot()).contains("\"priceMissing\":true");
    }
}
