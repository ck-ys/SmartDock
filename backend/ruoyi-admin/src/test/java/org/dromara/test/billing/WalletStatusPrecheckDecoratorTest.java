package org.dromara.test.billing;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.infrastructure.BillingModelDecorator;
import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.ServiceChargeRule;
import com.smartdock.domain.TenantWallet;
import com.smartdock.mapper.ServiceChargeRuleMapper;
import com.smartdock.mapper.TenantWalletLedgerMapper;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletAlertStateMapper;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.TenantWalletService;
import io.agentscope.core.model.Model;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 商业化 P0-2：冻结 / 停用钱包在对话预检入口被直接拦截，不调用模型、不产生用量。
 */
@Tag("local")
class WalletStatusPrecheckDecoratorTest {

    private static final String TENANT = "000000";
    private static final long USER = 9100000001L;

    /** currentFloor() 读 RedisUtils，无 Spring 上下文会静态初始化失败；预埋假容器 */
    @BeforeAll
    static void seedSpringContextForRedisUtils() {
        ConfigurableApplicationContext ctx = mock(ConfigurableApplicationContext.class);
        ConfigurableListableBeanFactory bf = mock(ConfigurableListableBeanFactory.class);
        RedissonClient client = mock(RedissonClient.class);
        when(ctx.getBean(RedissonClient.class)).thenReturn(client);
        when(ctx.getBeanFactory()).thenReturn(bf);
        when(bf.getBean(RedissonClient.class)).thenReturn(client);
        new SpringUtils().setApplicationContext(ctx);
    }

    private final TenantWalletMapper walletMapper = mock(TenantWalletMapper.class);
    private final TenantWalletLedgerMapper ledgerMapper = mock(TenantWalletLedgerMapper.class);
    private final ServiceChargeRuleMapper ruleMapper = mock(ServiceChargeRuleMapper.class);
    private final WalletAlertStateMapper alertStateMapper = mock(WalletAlertStateMapper.class);
    private final SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
    private final BillingGate billingGate = mock(BillingGate.class);
    private final AiBillingService billingService = mock(AiBillingService.class);
    private final IAiModelPriceService priceService = mock(IAiModelPriceService.class);
    private final AssistantCostLedger costLedger = mock(AssistantCostLedger.class);
    private final Model delegate = mock(Model.class);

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

    /** 零成本档：按次单价 0（如免费模型），estimateTurnCost 估算为 0 */
    private static AiConfig zeroCostConfig() {
        AiConfig config = config();
        config.setUnitPricePerCall(BigDecimal.ZERO);
        return config;
    }

    private static TenantWallet wallet(String status) {
        TenantWallet w = new TenantWallet();
        w.setWalletId(900000000000004001L);
        w.setTenantId(TENANT);
        w.setWalletType("MAIN");
        w.setStatus(status);
        w.setBalanceAmount(new BigDecimal("100.0000"));
        w.setFrozenAmount(BigDecimal.ZERO);
        w.setNegativeAllowed("0");
        w.setCurrency("CNY");
        w.setVersion(0);
        w.setDelFlag("0");
        return w;
    }

    private BillingModelDecorator decoratorWithWalletStatus(String status) {
        return decoratorWithWalletStatus(status, config());
    }

    private BillingModelDecorator decoratorWithWalletStatus(String status, AiConfig modelConfig) {
        when(walletMapper.selectOne(any())).thenReturn(wallet(status));
        ServiceChargeRule rule = new ServiceChargeRule();
        rule.setRuleId(1L);
        rule.setTenantId(TENANT);
        rule.setServiceCode("AI_ASSISTANT_CHAT");
        rule.setFallbackPolicy("ALLOW_FREE");
        rule.setEnabled("1");
        rule.setDelFlag("0");
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule));
        when(billingService.isBillingOpen(TENANT)).thenReturn(true);
        TenantWalletService walletService = new TenantWalletService(walletMapper, ledgerMapper,
            ruleMapper, alertStateMapper, tenantMapper, billingGate);
        return new BillingModelDecorator(delegate, modelConfig, USER, billingService, walletService,
            priceService, costLedger);
    }

    @Test
    void 冻结钱包_对话预检直接拒绝且不调用模型不落账() {
        BillingModelDecorator decorator = decoratorWithWalletStatus("FROZEN");

        assertThatThrownBy(() -> decorator.stream(null, null, null).blockLast())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("冻结");

        verifyNoInteractions(delegate);
        verify(billingService, never()).recordTransactionalUnifiedDetail(any(), anyString(), anyString(),
            any(), any(Long.class), anyBoolean(), any(), any(), anyString(), any(), anyBoolean(), any(),
            any(), any(), anyBoolean());
    }

    @Test
    void 停用钱包_对话预检直接拒绝且不调用模型不落账() {
        BillingModelDecorator decorator = decoratorWithWalletStatus("DISABLED");

        assertThatThrownBy(() -> decorator.stream(null, null, null).blockLast())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("停用");

        verifyNoInteractions(delegate);
        verify(billingService, never()).recordTransactionalUnifiedDetail(any(), anyString(), anyString(),
            any(), any(Long.class), anyBoolean(), any(), any(), anyString(), any(), anyBoolean(), any(),
            any(), any(), anyBoolean());
    }

    /** 03C P0 #6：零成本档（按次单价 0）同样必须先过钱包状态闸——冻结钱包不能免费跑 */
    @Test
    void 冻结钱包_零成本模型同样直接拒绝且不调用模型不落账() {
        BillingModelDecorator decorator = decoratorWithWalletStatus("FROZEN", zeroCostConfig());

        assertThatThrownBy(() -> decorator.stream(null, null, null).blockLast())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("冻结");

        verifyNoInteractions(delegate);
        verify(billingService, never()).recordTransactionalUnifiedDetail(any(), anyString(), anyString(),
            any(), any(Long.class), anyBoolean(), any(), any(), anyString(), any(), anyBoolean(), any(),
            any(), any(), anyBoolean());
    }

    /** 03C P0 #6：零成本档停用钱包同样拒绝（two states both blocked before zeroCostTier） */
    @Test
    void 停用钱包_零成本模型同样直接拒绝且不调用模型不落账() {
        BillingModelDecorator decorator = decoratorWithWalletStatus("DISABLED", zeroCostConfig());

        assertThatThrownBy(() -> decorator.stream(null, null, null).blockLast())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("停用");

        verifyNoInteractions(delegate);
        verify(billingService, never()).recordTransactionalUnifiedDetail(any(), anyString(), anyString(),
            any(), any(Long.class), anyBoolean(), any(), any(), anyString(), any(), anyBoolean(), any(),
            any(), any(), anyBoolean());
    }
}
