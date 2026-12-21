package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.model.AssistantUserQuota;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.mapper.AssistantUserQuotaMapper;
import com.smartdock.assistant.service.AssistantConfigService.EffectiveConfig;
import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.support.AiBillingResolver;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q21（2026-12-16）：额度「无限」显式例外、急停/禁用/计费关闭安全底线、留痕与可撤销。
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssistantUserQuotaUnlimitedTest {

    private static final String TENANT = "000000";
    private static final long USER = 9100000001L;

    @Mock
    private AssistantUserQuotaMapper quotaMapper;
    @Mock
    private AssistantConfigService configService;
    @Mock
    private AssistantDailyQuota dailyQuota;
    @Mock
    private AssistantWebSearchQuota webSearchQuota;
    @Mock
    private IAiCreditService creditService;
    @Mock
    private AiBillingResolver billingResolver;

    @InjectMocks
    private AssistantUserQuotaService service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AssistantUserQuota.class);
    }

    private static EffectiveConfig cfg(int rounds, int websearch, Integer dailyCredit) {
        return new EffectiveConfig(true, true, rounds, new BigDecimal("20"), "1", 60000, websearch, "0",
            "助手", Map.of(), dailyCredit, Map.of());
    }

    private static AssistantUserQuota row(Integer unlimited, String disabled) {
        AssistantUserQuota q = new AssistantUserQuota();
        q.setTenantId(TENANT);
        q.setUserId(USER);
        q.setUnlimited(unlimited);
        q.setDisabled(disabled);
        return q;
    }

    @Test
    void 无限只免按人每日回合与积分上限_联网与禁用仍保留() {
        when(configService.effective(TENANT)).thenReturn(cfg(50, 20, 100));
        when(quotaMapper.selectOne(any())).thenReturn(row(1, "0"));
        AssistantUserQuotaService.UserLimits limits = service.effectiveLimits(TENANT, USER);
        assertThat(limits.roundLimit()).isEqualTo(AssistantUserQuotaService.UNLIMITED_ROUNDS);
        assertThat(limits.websearchLimit()).isEqualTo(20);
        assertThat(limits.disabled()).isFalse();
        AssistantUserQuotaService.CreditLimit cl = service.creditLimit(TENANT, USER);
        assertThat(cl.value()).isEqualTo(AssistantUserQuotaService.UNLIMITED_CREDIT);
        assertThat(cl.source()).isEqualTo("unlimited");
        assertThat(cl.unlimited()).isTrue();
    }

    @Test
    void 租户急停503优先于无限_个人禁用429仍拦() {
        when(configService.effective(TENANT)).thenReturn(cfg(0, 20, 100));
        when(quotaMapper.selectOne(any())).thenReturn(row(1, "0"));
        assertThat(service.effectiveLimits(TENANT, USER).roundLimit()).isEqualTo(0);
        AssistantDailyQuota quota = new AssistantDailyQuota(null, mock(BillingGate.class));
        assertThatThrownBy(() -> quota.tryTurn(TENANT, USER, 0))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);

        when(configService.effective(TENANT)).thenReturn(cfg(50, 20, 100));
        when(quotaMapper.selectOne(any())).thenReturn(row(1, "1"));
        assertThatThrownBy(() -> service.assertEnabled(TENANT, USER))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(429);
    }

    @Test
    void 计费关闭只免按人上限_急停与其它安全闸仍生效() {
        BillingGate gate = mock(BillingGate.class);
        when(gate.isOpen(TENANT)).thenReturn(false);
        AssistantDailyQuota quota = new AssistantDailyQuota(null, gate);
        // 计费关闭 + 无限回合（UNLIMITED_ROUNDS）放行，不触碰 Redis
        quota.tryTurn(TENANT, USER, AssistantUserQuotaService.UNLIMITED_ROUNDS);
        // 计费关闭时个人积分按人上限旁路
        quota.checkPersonalCredits(TENANT, USER, 5, "测试");
        // 急停 limit<=0 仍 503（在 billingGate 判断之前）
        assertThatThrownBy(() -> quota.tryTurn(TENANT, USER, 0))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(503);
        // 无限额度仍保留联网默认上限（安全底线）
        when(configService.effective(TENANT)).thenReturn(cfg(50, 20, 100));
        when(quotaMapper.selectOne(any())).thenReturn(row(1, "0"));
        assertThat(service.effectiveLimits(TENANT, USER).websearchLimit()).isEqualTo(20);
    }

    @Test
    void 无限开启留痕并可按同一口撤销() {
        service.setUnlimited(TENANT, USER, true, 66L);
        ArgumentCaptor<AssistantUserQuota> cap = ArgumentCaptor.forClass(AssistantUserQuota.class);
        verify(quotaMapper).upsertUnlimited(cap.capture());
        AssistantUserQuota on = cap.getValue();
        // 首插必须有雪花主键（upsertUnlimited 是自定义 INSERT，不经过 BaseMapper 自动填 ID）
        assertThat(on.getId()).isNotNull();
        assertThat(on.getUnlimited()).isEqualTo(1);
        assertThat(on.getUnlimitedBy()).isEqualTo(66L);
        assertThat(on.getUnlimitedAt()).isNotNull();

        service.setUnlimited(TENANT, USER, false, 66L);
        verify(quotaMapper, org.mockito.Mockito.times(2)).upsertUnlimited(cap.capture());
        AssistantUserQuota off = cap.getValue();
        assertThat(off.getUnlimited()).isEqualTo(0);
        assertThat(off.getUnlimitedBy()).isNull();
        assertThat(off.getUnlimitedAt()).isNull();

        assertThatThrownBy(() -> service.setUnlimited(TENANT, null, true, 66L))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> service.setUnlimited(TENANT, USER, true, null))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void 存量个人覆盖行降级跟随租户默认_不删除旧数据() {
        AssistantUserQuota old = row(0, "0");
        old.setRoundLimitOverride(30);
        old.setWebsearchLimitOverride(99);
        old.setCreditLimitOverride(5);
        when(configService.effective(TENANT)).thenReturn(cfg(50, 20, 100));
        when(quotaMapper.selectOne(any())).thenReturn(old);
        AssistantUserQuotaService.UserLimits limits = service.effectiveLimits(TENANT, USER);
        assertThat(limits.roundLimit()).isEqualTo(50);
        assertThat(limits.websearchLimit()).isEqualTo(20);
        AssistantUserQuotaService.CreditLimit cl = service.creditLimit(TENANT, USER);
        assertThat(cl.value()).isEqualTo(100);
        assertThat(cl.source()).isEqualTo("tenant");
        assertThat(old.getRoundLimitOverride()).isEqualTo(30);
        assertThat(old.getCreditLimitOverride()).isEqualTo(5);
    }

    @Test
    @SuppressWarnings("unchecked")
    void 额度页返回无限与留痕字段及生效上限() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("userid", USER);
        raw.put("nickname", "成员甲");
        raw.put("username", "member");
        raw.put("deptname", "团队");
        raw.put("roundoverride", null);
        raw.put("websearchoverride", null);
        raw.put("disabled", "0");
        raw.put("creditoverride", 5);
        raw.put("unlimited", 1);
        raw.put("unlimitedby", 66L);
        raw.put("unlimitedat", "2026-12-16 10:00:00");
        when(quotaMapper.selectQuotaPage(anyString(), any(), any(), anyInt(), anyInt())).thenReturn(List.of(raw));
        when(quotaMapper.countQuotaPage(anyString(), any(), any())).thenReturn(1L);
        when(quotaMapper.selectMonthCostByUsers(anyString(), anyList())).thenReturn(List.of());
        when(quotaMapper.selectTodayCreditsByUsers(anyString(), anyList())).thenReturn(List.of());
        when(dailyQuota.turnsUsed(anyString(), any())).thenReturn(3L);
        when(configService.effective(TENANT)).thenReturn(cfg(50, 20, 100));
        when(creditService.subscriberSuggestedDailyCredit(TENANT)).thenReturn(Optional.empty());

        Map<String, Object> page = service.pageList(TENANT, null, null, 1, 20);
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("rows");
        assertThat(rows).hasSize(1);
        Map<String, Object> r = rows.get(0);
        assertThat(r.get("unlimited")).isEqualTo(true);
        assertThat(r.get("unlimitedBy")).isEqualTo(66L);
        assertThat(r.get("unlimitedAt")).isEqualTo("2026-12-16 10:00:00");
        assertThat(r.get("effectiveRoundLimit")).isEqualTo(AssistantUserQuotaService.UNLIMITED_ROUNDS);
        assertThat(r.get("effectiveCreditLimit")).isEqualTo(-1);
        assertThat(r.get("creditLimitSource")).isEqualTo("unlimited");
        assertThat(r.get("creditLimitOverride")).isEqualTo(5);
    }
}
