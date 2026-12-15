package org.dromara.test.billing;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.aibilling.service.UsageRecorder;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiUsage;
import com.smartdock.mapper.AiCreditLedgerMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingResolver;
import com.smartdock.service.support.TenantWalletService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §3.4.4 / 工单 B3 §7-1、§7-2：UsageRecorder 的计费状态语义。
 *
 * <p>钉三件事：① 计费关 → 落一行 PAUSED，钱包 / 积分 / 积分流水零调用（连重放查询都不碰）；
 * ② 计费开 → 落 BILLED，扣款金额与调用方映射与改动前一致（回归红线）；
 * ③ 积分链路在计费关时同样不扣积分。</p>
 *
 * @author smartdock
 */
@Tag("local")
class UsageRecorderBillingStateTest {

    private static final String TENANT = "000000";
    private static final String IDEM = "ai-idem-1";

    private final AiUsageMapper usageMapper = mock(AiUsageMapper.class);
    private final IAiModelPriceService modelPriceService = mock(IAiModelPriceService.class);
    private final TenantWalletService tenantWalletService = mock(TenantWalletService.class);
    private final AiCreditLedgerMapper creditLedgerMapper = mock(AiCreditLedgerMapper.class);
    private final IAiCreditService creditService = mock(IAiCreditService.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final AiBillingResolver billingResolver = mock(AiBillingResolver.class);

    private UsageRecorder recorder() {
        return new UsageRecorder(usageMapper, modelPriceService, tenantWalletService,
            creditLedgerMapper, creditService, billingGate, billingResolver);
    }

    /** 按次计费配置：单价 0.02 元，成功调用。 */
    private static AiConfig config() {
        AiConfig config = new AiConfig();
        config.setConfigId(7L);
        config.setTenantId(TENANT);
        config.setProvider("provider-a");
        config.setModelName("model-a");
        config.setBillingMode("FIXED_PER_CALL");
        config.setUnitPricePerCall(new BigDecimal("0.02"));
        return config;
    }

    @Test
    void 计费关闭_落一行PAUSED且钱包与积分零调用() {
        UsageRecorder recorder = recorder();

        Long usageId = recorder().recordTransactional(config(), "ASSISTANT_CHAT",
            "assist:chat", null, 120L, true, null, 1L, IDEM, false);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        AiUsage usage = captor.getValue();
        assertThat(usageId).isEqualTo(usage.getUsageId());
        assertThat(usage.getBillingState()).isEqualTo(UsageRecorder.PAUSED);
        // 用量照记：金额与快照不因计费关闭而丢
        assertThat(usage.getCostAmount()).isEqualByComparingTo("0.0200");
        assertThat(usage.getPricingSnapshot()).contains("FIXED_PER_CALL");
        assertThat(usage.getTenantId()).isEqualTo(TENANT);
        verifyNoInteractions(tenantWalletService, creditService, creditLedgerMapper);
    }

    @Test
    void 计费开启_落BILLED并按原金额扣钱包() {
        // 三个重放键（纯钱包 / 余额兜底钱包 / 积分）都查——未打桩的 Long 返回 0 会被当成重放单据
        when(tenantWalletService.deductedBizIdByIdempotency(IDEM)).thenReturn(null);
        when(tenantWalletService.deductedBizIdByIdempotency(IDEM + ":wallet")).thenReturn(null);
        // 纯单测无 MyBatis TableInfo 上下文，updateUsageMark 的 LambdaUpdateWrapper 跑不了；
        // 这里返回 null 只验「插入 + 扣款金额」，流水回写由活体/集成验证兜

        Long usageId = recorder().recordTransactional(config(), "ASSISTANT_CHAT", "assist:chat",
            null, 120L, true, null, 1L, IDEM, true);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        AiUsage usage = captor.getValue();
        assertThat(usageId).isEqualTo(usage.getUsageId());
        assertThat(usage.getBillingState()).isEqualTo(UsageRecorder.BILLED);
        assertThat(usage.getCostAmount()).isEqualByComparingTo("0.0200");
        // 扣款金额口径不变：scale-4 后传给钱包（两层账本：同事务重载带请求号 req-<usageId>）
        verify(tenantWalletService).deductForAiUsageJoinTx(eq(TENANT), eq(new BigDecimal("0.0200")),
            eq("AI_ASSISTANT_CHAT"), eq(usage.getUsageId()), eq(IDEM),
            eq("req-" + usage.getUsageId()), isNull());
        assertThat(usageId).isNotNull();
    }

    @Test
    void 计费关闭_积分模式只记单据不扣积分() {
        Long usageId = recorder().recordTransactionalCredits(config(), "ASSISTANT_CHAT", "assist:chat",
            null, 120L, true, null, 1L, IDEM, 100L, "model-a", BigDecimal.ONE,
            new BigDecimal("0.02"), false);

        ArgumentCaptor<AiUsage> captor = ArgumentCaptor.forClass(AiUsage.class);
        verify(usageMapper).insert(captor.capture());
        assertThat(usageId).isEqualTo(captor.getValue().getUsageId());
        assertThat(captor.getValue().getBillingState()).isEqualTo(UsageRecorder.PAUSED);
        verifyNoInteractions(creditService, tenantWalletService, creditLedgerMapper);
    }
}
