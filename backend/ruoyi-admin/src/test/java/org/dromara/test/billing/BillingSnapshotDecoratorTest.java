package org.dromara.test.billing;

import com.smartdock.assistant.engine.core.AssistantRunContext;
import com.smartdock.assistant.infrastructure.BillingModelDecorator;
import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.domain.AiConfig;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.TenantWalletService;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §3.4.4 / 工单 B3 §7-3：装饰器的「起点快照」语义。
 *
 * <p>钉三件事：① 创建时计费已关 → 钱包前置检查被跳过、落账开关传 false（PAUSED）；
 * ② 创建时计费开、run 中途关 → 本 run 仍按 true（BILLED）落账；③ 计费开且余额不足 →
 * 前置拦截照旧（旁路只针对「计费关」，不是把余额闸整个拆掉）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class BillingSnapshotDecoratorTest {

    private static final String TENANT = "000000";
    private static final long USER = 9100000001L;

    private final AiBillingService billingService = mock(AiBillingService.class);
    private final TenantWalletService walletService = mock(TenantWalletService.class);
    private final IAiModelPriceService priceService = mock(IAiModelPriceService.class);
    private final AssistantCostLedger costLedger = mock(AssistantCostLedger.class);
    private final Model delegate = mock(Model.class);

    @BeforeAll
    static void seedTenantHelperContext() throws Exception {
        // 落账在 TenantHelper.dynamic 内执行，无 Spring 环境时动态租户读开关会炸；给最小环境
        org.springframework.context.ConfigurableApplicationContext ctx =
            org.mockito.Mockito.mock(org.springframework.context.ConfigurableApplicationContext.class);
        org.springframework.core.env.ConfigurableEnvironment env =
            org.mockito.Mockito.mock(org.springframework.core.env.ConfigurableEnvironment.class);
        org.mockito.Mockito.when(env.getProperty("tenant.enable")).thenReturn("true");
        org.mockito.Mockito.when(ctx.getEnvironment()).thenReturn(env);
        org.mockito.Mockito.when(ctx.getBean(org.springframework.core.env.Environment.class)).thenReturn(env);
        new SpringUtils().setApplicationContext(ctx);
        // 同一个 JVM 里先跑过 @SpringBootTest（没连上库、容器起了一半）时，hutool 的静态 Bean 工厂还指着那个残缺容器，
        // 而且它比上面这份 applicationContext 优先：RedisUtils 静态初始化去里面拿 RedissonClient 会抛
        // ExceptionInInitializerError——是 Error，生产代码里的 catch (Exception) 接不住。
        // 本类单独跑绿、跟着红队测试跑就红（2026-12-14 主审全量门禁实测）。测试期间把它清掉，走完再还回去
        factoryBefore = FACTORY_FIELD.get(null);
        FACTORY_FIELD.set(null, null);
        Class.forName("org.dromara.common.redis.utils.RedisUtils");
    }

    @AfterAll
    static void restoreBeanFactory() throws Exception {
        FACTORY_FIELD.set(null, factoryBefore);
    }

    /** hutool SpringUtil 里那个静态 Bean 工厂：测试前来的是什么、走的时候还回去（同一个 JVM 里别的测试可能正用着） */
    private static final java.lang.reflect.Field FACTORY_FIELD = factoryField();

    private static Object factoryBefore;

    static {
        if (FACTORY_FIELD == null) {
            throw new IllegalStateException("找不到 hutool SpringUtil.beanFactory：升级 hutool 后要跟着改这个测试");
        }
    }

    private static java.lang.reflect.Field factoryField() {
        try {
            java.lang.reflect.Field f = cn.hutool.extra.spring.SpringUtil.class.getDeclaredField("beanFactory");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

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

    private BillingModelDecorator decorator() {
        return new BillingModelDecorator(delegate, config(), USER, billingService, walletService,
            priceService, costLedger);
    }

    @Test
    void 无用量回传_按字符估算并标记估算_不更新上下文占用() {
        streamReply("estimate", null);

        verify(costLedger).accumulate("estimate", 4L, 256L, 260L, new BigDecimal("0.02"), true);
        verify(costLedger, never()).recordLastUsage(anyString(), anyLong());
    }

    @Test
    void 有用量回传_传入真实拆分且不重复计入缓存() {
        streamReply("actual", new ChatUsage(120, 15, 80, 0.0));

        verify(costLedger).accumulate("actual", 120L, 15L, 135L, new BigDecimal("0.02"), false);
        verify(costLedger).recordLastUsage("actual", 135L);
    }

    private void streamReply(String runId, ChatUsage usage) {
        Msg prompt = Msg.builderForRole(MsgRole.USER).textContent("请写周报").build();
        ChatResponse response = new ChatResponse("reply", List.of(TextBlock.builder().text("收到").build()),
            usage, Map.of(), "stop");
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.just(response));
        AssistantRunContext.refresh(runId, "thread");
        try {
            decorator().stream(List.of(prompt), List.of(), null).blockLast();
        } finally {
            AssistantRunContext.clear();
        }
    }

    @Test
    void 创建时计费已关_跳过余额检查并记PAUSED() {
        when(billingService.isBillingOpen(TENANT)).thenReturn(false);
        // 余额 0：若前置检查没被旁路，这里必然 Flux.error
        when(walletService.availableBalanceOf(TENANT)).thenReturn(BigDecimal.ZERO);
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.empty());

        decorator().stream(null, null, null).blockLast();

        verify(billingService).recordTransactionalUnifiedDetail(any(AiConfig.class), eq("ASSISTANT_CHAT"),
            anyString(), any(), anyLong(), eq(true), isNull(), eq(USER), anyString(), any(),
            eq(false), isNull(), isNull(), isNull(), eq(false));
        verifyNoInteractions(walletService, priceService);
    }

    @Test
    void 创建时计费开中途关闭_本run仍按BILLED落账() {
        when(billingService.isBillingOpen(TENANT)).thenReturn(true);
        when(walletService.availableBalanceOf(TENANT)).thenReturn(new BigDecimal("10.00"));
        when(walletService.deductedBizIdByIdempotency(anyString())).thenReturn(null);
        when(delegate.stream(any(), any(), any())).thenReturn(Flux.empty());
        BillingModelDecorator decorator = decorator();
        // 构造之后模块被关：起点快照已固定，本 run 语义不变
        when(billingService.isBillingOpen(TENANT)).thenReturn(false);

        decorator.stream(null, null, null).blockLast();

        verify(billingService).recordTransactionalUnifiedDetail(any(AiConfig.class), eq("ASSISTANT_CHAT"),
            anyString(), any(), anyLong(), eq(true), isNull(), eq(USER), anyString(), any(),
            eq(false), isNull(), isNull(), isNull(), eq(true));
    }

    @Test
    void 创建时计费开且余额不足_前置检查照旧拦截() {
        when(billingService.isBillingOpen(TENANT)).thenReturn(true);
        when(walletService.availableBalanceOf(TENANT)).thenReturn(BigDecimal.ZERO);

        assertThatThrownBy(() -> decorator().stream(null, null, null).blockLast())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("额度不足");
        verify(billingService, never()).recordTransactionalUnifiedDetail(any(), anyString(), anyString(), any(),
            anyLong(), anyBoolean(), any(), any(), anyString(), any(), anyBoolean(), any(), any(), any(),
            anyBoolean());
    }

    @Test
    void 计费关闭且每日调用上限已满_前置拦截且不调用模型不落账() {
        when(billingService.isBillingOpen(TENANT)).thenReturn(false);
        org.mockito.Mockito.doThrow(new ServiceException("本单位今日 AI 调用次数已达每日兜底上限（1 次），请明日再试", 429))
            .when(billingService).assertClosedBillingCallAllowed(TENANT);

        assertThatThrownBy(() -> decorator().stream(null, null, null).blockLast())
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("每日兜底上限")
            .satisfies(e -> org.assertj.core.api.Assertions.assertThat(((ServiceException) e).getCode()).isEqualTo(429));

        verifyNoInteractions(delegate);
        verify(billingService, never()).recordTransactionalUnifiedDetail(any(), anyString(), anyString(), any(),
            anyLong(), anyBoolean(), any(), any(), anyString(), any(), anyBoolean(), any(), any(), any(),
            anyBoolean());
    }
}
