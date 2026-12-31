package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.aibilling.domain.bo.PricingChangeBo;
import com.smartdock.aibilling.domain.bo.PricingPendingCancelBo;
import com.smartdock.aibilling.domain.bo.PricingPlanStatusBo;
import com.smartdock.aibilling.domain.bo.PricingPublishBo;
import com.smartdock.aibilling.domain.vo.ChangeLogVo;
import com.smartdock.aibilling.domain.vo.CostVo;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.domain.vo.PriceNoteVo;
import com.smartdock.aibilling.domain.vo.PricingCenterOverviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangePreviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangeSaveVo;
import com.smartdock.aibilling.domain.vo.PricingPublishDiffVo;
import com.smartdock.aibilling.domain.vo.RecomputeResultVo;
import com.smartdock.aibilling.domain.vo.TenantPriceDiffVo;
import com.smartdock.aibilling.support.PricingCenterMath;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import com.smartdock.service.IAiCreditService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.domain.SysNotice;
import org.dromara.system.domain.SysOperLog;
import org.dromara.system.mapper.SysConfigMapper;
import org.dromara.system.mapper.SysNoticeMapper;
import org.dromara.system.mapper.SysOperLogMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 定价中心服务单测（真实 Store + mock mapper，不启 Spring）。
 *
 * @author smartdock
 */
@Tag("local")
class PricingCenterServiceTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final String TENANT_C = "t-c";
    private static final String TENANT_D = "t-d";
    private static final Long ADMIN_ID = 9001L;
    private static final String PLATFORM = "000000";

    private SysConfigMapper sysConfigMapper;
    private AiConfigMapper aiConfigMapper;
    private AiCreditPlanMapper planMapper;
    private AiCreditSubscriptionMapper subscriptionMapper;
    private SysOperLogMapper operLogMapper;
    private SysNoticeMapper noticeMapper;
    private IAiCreditService creditService;
    private PermissionService permissionService;

    private Map<String, SysConfig> configTable;
    private List<AiConfig> aiConfigs;
    private List<Wrapper<AiConfig>> updateWrappers;
    private List<SysOperLog> operLogs;
    private List<SysNotice> notices;
    private List<AiCreditPlan> plans;
    private List<AiCreditSubscription> subscriptions;
    /** 配置写操作顺序记录（D08 原子性/顺序断言用） */
    private List<String> configOps;

    private PricingConfigStore store;
    private PricingCenterService service;
    private FakeTxManager txManager;
    private MockedStatic<TenantHelper> tenantStatic;
    private MockedStatic<LoginHelper> loginStatic;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "pricing-service-test");
        TableInfoHelper.initTableInfo(assistant, SysConfig.class);
        TableInfoHelper.initTableInfo(assistant, AiConfig.class);
        TableInfoHelper.initTableInfo(assistant, AiCreditPlan.class);
        TableInfoHelper.initTableInfo(assistant, AiCreditSubscription.class);
    }

    /**
     * 假事务管理器：进入时给配置表/操作日志/套餐表拍快照，回滚时还原并计数——
     * 用来证明「操作日志失败 → 配置键 / 套餐 / 预约键确实回滚」，而不只是「抛了 500」。
     */
    private class FakeTxManager implements PlatformTransactionManager {
        int begun;
        int committed;
        int rolledBack;
        private final java.util.Deque<Map<String, SysConfig>> configSnapshots = new java.util.ArrayDeque<>();
        private final java.util.Deque<List<SysOperLog>> logSnapshots = new java.util.ArrayDeque<>();
        private final java.util.Deque<List<AiCreditPlan>> planSnapshots = new java.util.ArrayDeque<>();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            begun++;
            Map<String, SysConfig> configSnap = new LinkedHashMap<>();
            for (Map.Entry<String, SysConfig> e : configTable.entrySet()) {
                SysConfig copy = new SysConfig();
                copy.setConfigId(e.getValue().getConfigId());
                copy.setTenantId(e.getValue().getTenantId());
                copy.setConfigKey(e.getValue().getConfigKey());
                copy.setConfigValue(e.getValue().getConfigValue());
                configSnap.put(e.getKey(), copy);
            }
            configSnapshots.push(configSnap);
            logSnapshots.push(new ArrayList<>(operLogs));
            List<AiCreditPlan> planSnap = new ArrayList<>();
            for (AiCreditPlan p : plans) {
                AiCreditPlan copy = plan(p.getId(), p.getPlanCode(), p.getPlanName(), p.getPriceYuan(),
                    p.getWeeklyCredits(), p.getDurationWeeks(), p.getTotalCredits(), p.getEnabled());
                copy.setKind(p.getKind());
                planSnap.add(copy);
            }
            planSnapshots.push(planSnap);
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            committed++;
            configSnapshots.pop();
            logSnapshots.pop();
            planSnapshots.pop();
        }

        @Override
        public void rollback(TransactionStatus status) {
            rolledBack++;
            configTable.clear();
            configTable.putAll(configSnapshots.pop());
            operLogs.clear();
            operLogs.addAll(logSnapshots.pop());
            plans.clear();
            plans.addAll(planSnapshots.pop());
        }
    }

    @BeforeEach
    void setUp() {
        sysConfigMapper = mock(SysConfigMapper.class);
        aiConfigMapper = mock(AiConfigMapper.class);
        planMapper = mock(AiCreditPlanMapper.class);
        subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
        operLogMapper = mock(SysOperLogMapper.class);
        noticeMapper = mock(SysNoticeMapper.class);
        creditService = mock(IAiCreditService.class);
        permissionService = mock(PermissionService.class);
        configTable = new LinkedHashMap<>();
        aiConfigs = new ArrayList<>();
        updateWrappers = new ArrayList<>();
        operLogs = new ArrayList<>();
        notices = new ArrayList<>();
        plans = new ArrayList<>();
        subscriptions = new ArrayList<>();
        configOps = new ArrayList<>();

        store = new PricingConfigStore(sysConfigMapper, aiConfigMapper, planMapper, subscriptionMapper);
        txManager = new FakeTxManager();
        service = new PricingCenterService(store, creditService, permissionService, aiConfigMapper,
            operLogMapper, noticeMapper, txManager);

        when(permissionService.isPlatformAdmin(ADMIN_ID)).thenReturn(true);

        when(sysConfigMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(configTable.values()));
        when(sysConfigMapper.selectOne(any())).thenAnswer(inv ->
            configTable.get(extractKey(inv.getArgument(0))));
        when(sysConfigMapper.insert(any(SysConfig.class))).thenAnswer(inv -> {
            SysConfig row = inv.getArgument(0);
            if (row.getConfigId() == null) {
                row.setConfigId(IdWorker.getId());
            }
            configTable.put(row.getConfigKey(), row);
            configOps.add("insert:" + row.getConfigKey());
            return 1;
        });
        when(sysConfigMapper.updateById(any(SysConfig.class))).thenAnswer(inv -> {
            SysConfig patch = inv.getArgument(0);
            for (SysConfig row : configTable.values()) {
                if (Objects.equals(row.getConfigId(), patch.getConfigId())) {
                    row.setConfigValue(patch.getConfigValue());
                    configOps.add("update:" + row.getConfigKey());
                }
            }
            return 1;
        });
        when(sysConfigMapper.delete(any())).thenAnswer(inv -> {
            String key = extractKey(inv.getArgument(0));
            configOps.add("delete:" + key);
            return key != null && configTable.remove(key) != null ? 1 : 0;
        });

        when(aiConfigMapper.selectList(any())).thenAnswer(inv -> {
            Wrapper<AiConfig> wrapper = inv.getArgument(0);
            String tenantFilter = null;
            if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
                aw.getSqlSegment();
                aw.getSqlSet();
                for (Object v : aw.getParamNameValuePairs().values()) {
                    if (v instanceof String s && List.of(TENANT_A, TENANT_B, TENANT_C, TENANT_D).contains(s)) {
                        tenantFilter = s;
                    }
                }
            }
            String tf = tenantFilter;
            return aiConfigs.stream().filter(r -> tf == null || tf.equals(r.getTenantId())).toList();
        });
        when(aiConfigMapper.update(isNull(), any())).thenAnswer(inv -> {
            updateWrappers.add(inv.getArgument(1));
            return 1;
        });

        when(planMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(plans));
        when(planMapper.selectById(any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            return plans.stream().filter(p -> id != null && id.equals(p.getId())).findFirst().orElse(null);
        });

        when(subscriptionMapper.selectList(any())).thenAnswer(inv -> {
            List<AiCreditSubscription> out = new ArrayList<>();
            Date now = new Date();
            for (AiCreditSubscription sub : subscriptions) {
                if ("1".equals(sub.getStatus()) && sub.getEndTime() != null && sub.getEndTime().after(now)) {
                    out.add(sub);
                }
            }
            return out;
        });

        when(operLogMapper.insert(any(SysOperLog.class))).thenAnswer(inv -> {
            operLogs.add(inv.getArgument(0));
            return 1;
        });
        when(operLogMapper.selectList(any())).thenAnswer(inv -> {
            List<SysOperLog> copy = new ArrayList<>(operLogs);
            Collections.reverse(copy);
            return copy;
        });
        when(noticeMapper.insert(any(SysNotice.class))).thenAnswer(inv -> {
            notices.add(inv.getArgument(0));
            return 1;
        });

        tenantStatic = mockStatic(TenantHelper.class);
        tenantStatic.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        tenantStatic.when(TenantHelper::getTenantId).thenReturn(TENANT_A);
        loginStatic = mockStatic(LoginHelper.class);
        loginStatic.when(LoginHelper::getUserId).thenReturn(ADMIN_ID);
        loginStatic.when(LoginHelper::getUsername).thenReturn("admin");
        loginStatic.when(LoginHelper::getTenantId).thenReturn(PLATFORM);
    }

    @AfterEach
    void tearDown() {
        tenantStatic.close();
        loginStatic.close();
    }

    /* ===== 辅助 ===== */

    private static String extractKey(Wrapper<?> wrapper) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
            aw.getSqlSegment();
            aw.getSqlSet();
            for (Object v : aw.getParamNameValuePairs().values()) {
                if (v instanceof String s && s.startsWith("ai.credit.")) {
                    return s;
                }
            }
        }
        return null;
    }

    private static Map<String, Object> params(Wrapper<?> wrapper) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
            aw.getSqlSegment();
            aw.getSqlSet();
            return aw.getParamNameValuePairs();
        }
        return Map.of();
    }

    private static String sqlSegment(Wrapper<?> wrapper) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
            String segment = aw.getSqlSegment();
            aw.getSqlSet();
            return segment == null ? "" : segment;
        }
        return "";
    }

    private static String sqlSet(Wrapper<?> wrapper) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
            aw.getSqlSegment();
            String set = aw.getSqlSet();
            return set == null ? "" : set;
        }
        return "";
    }

    private static boolean hasParam(Wrapper<?> wrapper, Object expected) {
        for (Object v : params(wrapper).values()) {
            if (v == null || expected == null) {
                continue;
            }
            if (expected instanceof BigDecimal bd) {
                if (v instanceof BigDecimal actual && actual.compareTo(bd) == 0) {
                    return true;
                }
            } else if (v.equals(expected)) {
                return true;
            }
        }
        return false;
    }

    private void putConfig(String key, String value) {
        SysConfig row = new SysConfig();
        row.setConfigId(IdWorker.getId());
        row.setTenantId(PLATFORM);
        row.setConfigKey(key);
        row.setConfigValue(value);
        configTable.put(key, row);
    }

    private static AiConfig aiConfig(Long id, String tenantId, String provider, String modelName,
                                     String mode, BigDecimal input, BigDecimal cachedInput, BigDecimal output) {
        AiConfig c = new AiConfig();
        c.setConfigId(id);
        c.setTenantId(tenantId);
        c.setProvider(provider);
        c.setModelName(modelName);
        c.setCreditPricingMode(mode);
        c.setCreditInputPerMillion(input);
        c.setCreditCachedInputPerMillion(cachedInput);
        c.setCreditOutputPerMillion(output);
        c.setDelFlag("0");
        return c;
    }

    private static AiCreditPlan plan(Long id, String code, String name, BigDecimal priceYuan,
                                     Integer weekly, Integer weeks, Long total, String enabled) {
        AiCreditPlan p = new AiCreditPlan();
        p.setId(id);
        p.setPlanCode(code);
        p.setPlanName(name);
        p.setKind("SUBSCRIBE");
        p.setPriceYuan(priceYuan);
        p.setWeeklyCredits(weekly);
        p.setDurationWeeks(weeks);
        p.setTotalCredits(total);
        p.setEnabled(enabled);
        return p;
    }

    private static AiCreditSubscription sub(String tenantId, String planCode, String status, Date endTime) {
        AiCreditSubscription s = new AiCreditSubscription();
        s.setTenantId(tenantId);
        s.setPlanCode(planCode);
        s.setStatus(status);
        s.setEndTime(endTime);
        return s;
    }

    private static PricingChangeBo change(String scope, String provider, String model,
                                          String multiplier, CostVo cost, String reason) {
        PricingChangeBo bo = new PricingChangeBo();
        bo.setScope(scope);
        bo.setProvider(provider);
        bo.setModelName(model);
        if (multiplier != null) {
            bo.setNewMultiplier(new BigDecimal(multiplier));
        }
        bo.setNewCost(cost);
        bo.setReason(reason);
        return bo;
    }

    private static CostVo cost(String input, String cached, String output) {
        CostVo vo = new CostVo();
        vo.setInput(new BigDecimal(input));
        vo.setCachedInput(cached == null ? null : new BigDecimal(cached));
        vo.setOutput(new BigDecimal(output));
        return vo;
    }

    private static String futureIso() {
        return PricingConfigStore.formatEffectiveAt(Instant.now().plus(1, ChronoUnit.DAYS));
    }

    private static String pastIso() {
        return PricingConfigStore.formatEffectiveAt(Instant.now().minus(1, ChronoUnit.HOURS));
    }

    private static String jsonValue(String json, String key) {
        try {
            return new ObjectMapper().readTree(json).path(key).asText(null);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /* ===== 权限硬闸 ===== */

    @Test
    void 非平台管理员_总览与保存均403() {
        when(permissionService.isPlatformAdmin(ADMIN_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.overview())
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThatThrownBy(() -> service.save(change("DEFAULT", null, null, "1.8", null, "原因")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThatThrownBy(() -> service.changeLogs(10))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThat(configTable).isEmpty();
        assertThat(operLogs).isEmpty();
    }

    /* ===== 校验 ===== */

    @Test
    void 校验_倍率小于1_成本负数_原因空_生效时间非法或过去_均400() {
        assertBadRequest(change("DEFAULT", null, null, "0.9", null, "原因"), "倍率必须大于等于 1");
        // 2026-12-30 深审 P2-6：倍率上界防 long 溢出 / 写坏配置
        assertBadRequest(change("DEFAULT", null, null, "2000", null, "原因"), "倍率不能超过 1000");

        assertBadRequest(change("COST", "ZHIPU", "glm-5.3", null, cost("-1", null, "8"), "原因"), "成本价不能为负数");

        assertBadRequest(change("DEFAULT", null, null, "1.5", null, "  "), "变更原因不能为空");

        PricingChangeBo badTime = change("DEFAULT", null, null, "1.5", null, "原因");
        badTime.setEffectiveAt("2026/12/31 10:00");
        assertBadRequest(badTime, "生效时间格式非法");

        PricingChangeBo past = change("DEFAULT", null, null, "1.5", null, "原因");
        past.setEffectiveAt("2020-01-01T10:00:00+08:00");
        assertBadRequest(past, "必须晚于当前时间");

        assertThat(configTable).isEmpty();
        assertThat(updateWrappers).isEmpty();
        assertThat(operLogs).isEmpty();
    }

    private void assertBadRequest(PricingChangeBo bo, String messagePart) {
        assertThatThrownBy(() -> service.save(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(400);
                assertThat(se.getMessage()).contains(messagePart);
            });
    }

    /* ===== 保底拦截 / 黄条确认 ===== */

    @Test
    void 改倍率导致在售套餐保底为负_409并列套餐名_不写配置不重算() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));

        assertThatThrownBy(() -> service.save(change("DEFAULT", null, null, "1.2", null, "降价")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(409);
                assertThat(se.getMessage()).contains("标准版").contains("低于 0");
            });
        assertThat(configTable).isEmpty();
        assertThat(updateWrappers).isEmpty();
        assertThat(operLogs).isEmpty();
    }

    @Test
    void 保底0到20_未确认409_确认后立即保存成功() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        subscriptions.add(sub(TENANT_B, "PRO", "1", new Date(System.currentTimeMillis() + 86_400_000L)));

        PricingChangeBo bo = change("DEFAULT", null, null, "1.5", null, "活动调价");
        PricingChangePreviewVo preview = service.preview(bo);
        assertThat(preview.getBlocked()).isFalse();
        assertThat(preview.getRequiresLowMarginConfirm()).isTrue();

        assertThatThrownBy(() -> service.save(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(409);
                assertThat(se.getMessage()).contains("20%");
            });
        assertThat(configTable).isEmpty();

        bo.setConfirmLowMargin(true);
        PricingChangeSaveVo saved = service.save(bo);
        assertThat(saved.getApplied()).isTrue();
        assertThat(saved.getScheduled()).isFalse();
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.5");
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "status")).isEqualTo("APPLIED");
        assertThat(notices).anyMatch(n -> TENANT_B.equals(n.getTenantId()));
    }

    /* ===== 立即保存：逐租户重算 / 留痕 / 通知 ===== */

    @Test
    void 立即保存_逐租户重算显式带tenant_写操作日志_给配置与订阅租户发通知() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        aiConfigs.add(aiConfig(2L, TENANT_B, "DEEPSEEK", "deepseek-v4-flash", null, null, null, null));
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("200"), 5000, 4, 20000L, "1"));
        Date future = new Date(System.currentTimeMillis() + 86_400_000L);
        subscriptions.add(sub(TENANT_B, "PRO", "1", future));
        subscriptions.add(sub(TENANT_C, "PRO", "1", future));
        subscriptions.add(sub(TENANT_D, "PRO", "1", new Date(System.currentTimeMillis() - 86_400_000L)));
        subscriptions.add(sub(TENANT_D, "PRO", "0", future));

        PricingChangeBo bo = change("DEFAULT", null, null, "1.8", null, "默认倍率上调");
        PricingChangeSaveVo saved = service.save(bo);

        assertThat(saved.getApplied()).isTrue();
        assertThat(saved.getScheduled()).isFalse();
        RecomputeResultVo recompute = saved.getRecompute();
        assertThat(recompute.getTenants()).isEqualTo(2);
        assertThat(recompute.getUpdated()).isEqualTo(2);
        assertThat(recompute.getSkipped()).isEqualTo(0);
        assertThat(recompute.getWarnings()).isEmpty();
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.8");

        assertThat(updateWrappers).hasSize(2);
        // 每个 update wrapper 必须显式带 tenant_id 条件，且只含本租户
        for (Wrapper<AiConfig> wrapper : updateWrappers) {
            assertThat(sqlSegment(wrapper)).contains("tenant_id").contains("config_id");
            assertThat(sqlSet(wrapper)).contains("credit_pricing_mode")
                .contains("credit_input_per_million")
                .contains("credit_cached_input_per_million")
                .contains("credit_output_per_million");
        }
        Wrapper<AiConfig> tenantAWrapper = updateWrappers.stream()
            .filter(w -> hasParam(w, TENANT_A)).findFirst().orElseThrow();
        assertThat(hasParam(tenantAWrapper, TENANT_B)).isFalse();
        // glm-5.3 8.485636/2.121409/29.699726 × 1.8
        long zhipuIn = PricingCenterMath.creditRate(new BigDecimal("8.485636"), new BigDecimal("1.8"));
        long zhipuCached = PricingCenterMath.creditRate(new BigDecimal("2.121409"), new BigDecimal("1.8"));
        long zhipuOut = PricingCenterMath.creditRate(new BigDecimal("29.699726"), new BigDecimal("1.8"));
        assertThat(hasParam(tenantAWrapper, BigDecimal.valueOf(zhipuIn))).isTrue();
        assertThat(hasParam(tenantAWrapper, BigDecimal.valueOf(zhipuCached))).isTrue();
        assertThat(hasParam(tenantAWrapper, BigDecimal.valueOf(zhipuOut))).isTrue();
        assertThat(hasParam(tenantAWrapper, "TOKEN")).isTrue();

        Wrapper<AiConfig> tenantBWrapper = updateWrappers.stream()
            .filter(w -> hasParam(w, TENANT_B)).findFirst().orElseThrow();
        // deepseek-v4-flash 2.0/0.04/8.0 × 1.8
        assertThat(hasParam(tenantBWrapper, BigDecimal.valueOf(360))).isTrue();
        assertThat(hasParam(tenantBWrapper, BigDecimal.valueOf(7))).isTrue();
        assertThat(hasParam(tenantBWrapper, BigDecimal.valueOf(1440))).isTrue();

        assertThat(operLogs).hasSize(1);
        SysOperLog log = operLogs.get(0);
        assertThat(log.getTitle()).isEqualTo("定价中心");
        assertThat(log.getTenantId()).isEqualTo(PLATFORM);
        assertThat(log.getOperName()).isEqualTo("admin");
        assertThat(log.getOperUrl()).isEqualTo("/pricing-center/save");
        assertThat(log.getStatus()).isEqualTo(0);
        assertThat(log.getOperTime()).isNotNull();
        assertThat(jsonValue(log.getOperParam(), "scope")).isEqualTo("DEFAULT");
        assertThat(jsonValue(log.getOperParam(), "oldValue")).isEqualTo("1.666667");
        assertThat(jsonValue(log.getOperParam(), "newValue")).isEqualTo("1.8");
        assertThat(jsonValue(log.getOperParam(), "reason")).isEqualTo("默认倍率上调");
        assertThat(jsonValue(log.getOperParam(), "status")).isEqualTo("APPLIED");

        // 通知租户 = 有 ai_config {A,B} ∪ 生效订阅 {B,C} = {A,B,C}，不带过期/停用租户 D
        assertThat(notices).extracting(SysNotice::getTenantId)
            .containsExactlyInAnyOrder(TENANT_A, TENANT_B, TENANT_C);
        for (SysNotice notice : notices) {
            assertThat(notice.getNoticeId()).isNotNull();
            assertThat(notice.getNoticeTitle()).isNotBlank();
            assertThat(notice.getNoticeTitle().length()).isLessThanOrEqualTo(50);
            assertThat(notice.getNoticeType()).isEqualTo("1");
            assertThat(notice.getStatus()).isEqualTo("0");
            assertThat(notice.getNoticeContent()).contains("当前生效倍率 1.80").contains("价格说明");
            assertThat(notice.getPublishTime()).isNotNull();
        }
    }

    @Test
    void 重算_成本缺失跳过并warning_成本全0置FREE_正常写TOKEN() {
        aiConfigs.add(aiConfig(10L, TENANT_A, "CUSTOM", "no-such-model", null, null, null, null));
        aiConfigs.add(aiConfig(11L, TENANT_B, "DEEPSEEK", "deepseek-v4-flash", null, null, null, null));
        aiConfigs.add(aiConfig(12L, TENANT_C, "ZHIPU", "glm-5.2", null, null, null, null));
        putConfig(PricingConfigStore.costKey("DEEPSEEK", "deepseek-v4-flash"), "CNY|0|0|0");

        PricingChangeSaveVo saved = service.save(change("DEFAULT", null, null, "1.8", null, "倍率调整"));
        RecomputeResultVo recompute = saved.getRecompute();
        assertThat(recompute.getTenants()).isEqualTo(3);
        assertThat(recompute.getUpdated()).isEqualTo(2);
        assertThat(recompute.getSkipped()).isEqualTo(1);
        assertThat(recompute.getWarnings()).anyMatch(w -> w.contains("no-such-model") && w.contains("缺少成本价"));

        assertThat(updateWrappers).hasSize(2);
        Wrapper<AiConfig> freeWrapper = updateWrappers.stream()
            .filter(w -> hasParam(w, "FREE")).findFirst().orElseThrow();
        assertThat(hasParam(freeWrapper, TENANT_B)).isTrue();
        assertThat(sqlSegment(freeWrapper)).contains("tenant_id");
        assertThat(hasParam(freeWrapper, BigDecimal.ZERO)).isTrue();

        Wrapper<AiConfig> tokenWrapper = updateWrappers.stream()
            .filter(w -> hasParam(w, "TOKEN")).findFirst().orElseThrow();
        assertThat(hasParam(tokenWrapper, TENANT_C)).isTrue();
        long expectedIn = PricingCenterMath.creditRate(new BigDecimal("8.485636"), new BigDecimal("1.8"));
        assertThat(hasParam(tokenWrapper, BigDecimal.valueOf(expectedIn))).isTrue();
    }

    @Test
    void 深审P1_重算保留租户按次计费与正成本显式免费_只改按量行() {
        aiConfigs.add(aiConfig(20L, TENANT_A, "ZHIPU", "glm-5.3", "PER_CALL",
            new BigDecimal("12"), null, null));
        aiConfigs.add(aiConfig(21L, TENANT_B, "DEEPSEEK", "deepseek-v4-flash", "FREE",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        aiConfigs.add(aiConfig(22L, TENANT_C, "ZHIPU", "glm-5.2", null, null, null, null));

        PricingChangeSaveVo saved = service.save(change("DEFAULT", null, null, "1.8", null, "倍率调整"));
        RecomputeResultVo recompute = saved.getRecompute();

        assertThat(recompute.getTenants()).isEqualTo(3);
        assertThat(recompute.getUpdated()).isEqualTo(1);
        assertThat(recompute.getSkipped()).isEqualTo(2);
        assertThat(updateWrappers).hasSize(1);
        assertThat(hasParam(updateWrappers.get(0), TENANT_C)).isTrue();
        assertThat(hasParam(updateWrappers.get(0), TENANT_A)).isFalse();
        assertThat(hasParam(updateWrappers.get(0), TENANT_B)).isFalse();
        assertThat(hasParam(updateWrappers.get(0), "TOKEN")).isTrue();
    }

    @Test
    void 深审P2_COST调价通知用中性文案_不带当前生效倍率() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));

        service.save(change("COST", "ZHIPU", "glm-5.3", null, cost("4", null, "8"), "调成本"));

        assertThat(notices).isNotEmpty();
        for (SysNotice notice : notices) {
            assertThat(notice.getNoticeContent()).contains("AI 模型积分价格").contains("价格说明");
            assertThat(notice.getNoticeContent()).doesNotContain("当前生效倍率");
        }
    }

    @Test
    void D09_立即保存部分租户重算失败_applied为false_日志记failed租户() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        when(aiConfigMapper.update(isNull(), any())).thenThrow(new RuntimeException("db down"));

        PricingChangeSaveVo saved = service.save(change("DEFAULT", null, null, "1.8", null, "失败验证"));

        assertThat(saved.getApplied()).isFalse();
        assertThat(saved.getRecompute().getFailed()).isEqualTo(1);
        assertThat(saved.getRecompute().getFailedTenants()).containsExactly(TENANT_A);
        assertThat(saved.getRecompute().getWarnings()).anyMatch(w -> w.contains("重算失败"));
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.8");
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "status")).isEqualTo("PARTIAL");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "result"))
            .contains("失败 1 个租户").contains(TENANT_A);
    }

    /* ===== 预约保存 / 取消 ===== */

    @Test
    void 预约保存_写pending不重算_取消预约删除pending并留痕() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        PricingChangeBo bo = change("DEFAULT", null, null, "1.9", null, "预约调价");
        bo.setEffectiveAt(futureIso());

        PricingChangeSaveVo saved = service.save(bo);
        assertThat(saved.getApplied()).isFalse();
        assertThat(saved.getScheduled()).isTrue();
        assertThat(saved.getEffectiveAt()).isNotNull().endsWith("+08:00");
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable).doesNotContainKey(PricingConfigStore.STANDARD_KEY);
        String pendingRaw = configTable.get(pendingKey).getConfigValue();
        PricingCenterMath.PendingValue pv = PricingCenterMath.parsePending(pendingRaw);
        assertThat(pv.newValue()).isEqualTo("1.9");
        assertThat(pv.effectiveAt()).isEqualTo(saved.getEffectiveAt());
        assertThat(pv.reason()).isEqualTo("预约调价");
        assertThat(updateWrappers).isEmpty();
        assertThat(notices).isEmpty();
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "status")).isEqualTo("SCHEDULED");

        PricingCenterOverviewVo overview = service.overview();
        assertThat(overview.getPendingChanges()).hasSize(1);
        assertThat(overview.getPendingChanges().get(0).getScope()).isEqualTo("DEFAULT");
        assertThat(overview.getPendingChanges().get(0).getNewMultiplier()).isEqualByComparingTo("1.9");
        assertThat(overview.getLastChange()).isNotNull();

        PricingPendingCancelBo cancel = new PricingPendingCancelBo();
        cancel.setScope("DEFAULT");
        service.cancelPending(cancel);
        assertThat(configTable).doesNotContainKey(pendingKey);
        assertThat(operLogs).hasSize(2);
        assertThat(jsonValue(operLogs.get(1).getOperParam(), "status")).isEqualTo("CANCELED");
        assertThat(operLogs.get(1).getOperUrl()).isEqualTo("/pricing-center/pending/cancel");

        assertThatThrownBy(() -> service.cancelPending(cancel))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    /* ===== 预约到点应用 ===== */

    @Test
    void applyPending_未到点跳过_到点应用清pending并重算通知留痕() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.7", futureIso(), "未到点"));
        assertThat(service.applyPending()).isEqualTo(0);
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable).doesNotContainKey(PricingConfigStore.STANDARD_KEY);

        putConfig(pendingKey, PricingCenterMath.formatPending("1.7", pastIso(), "到点调价"));
        assertThat(service.applyPending()).isEqualTo(1);
        assertThat(configTable).containsKey(PricingConfigStore.STANDARD_KEY);
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.7");
        assertThat(configTable).doesNotContainKey(pendingKey);
        assertThat(updateWrappers).hasSize(1);
        assertThat(hasParam(updateWrappers.get(0), TENANT_A)).isTrue();
        assertThat(updateWrappers.get(0).toString()).isNotNull();
        assertThat(notices).hasSize(1);
        assertThat(notices.get(0).getTenantId()).isEqualTo(TENANT_A);
        assertThat(operLogs).hasSize(1);
        assertThat(operLogs.get(0).getOperName()).isEqualTo("system");
        assertThat(operLogs.get(0).getOperUrl()).isEqualTo("/pricing-center/apply-pending");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "status")).isEqualTo("APPLIED");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "newValue")).isEqualTo("1.7");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "oldValue")).isEqualTo("1.666667");
    }

    @Test
    void applyPending_到点但被保底拦截_保留pending不写配置但留可见拦截痕() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.2", pastIso(), "降价"));

        assertThat(service.applyPending()).isEqualTo(0);
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable).doesNotContainKey(PricingConfigStore.STANDARD_KEY);
        assertThat(updateWrappers).isEmpty();
        // 不再静默：写一条不可计为已生效的拦截留痕（BLOCKED / PENDING_CONFIRM），等待人工处理
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "status")).isIn("BLOCKED", "PENDING_CONFIRM");
    }

    @Test
    void applyPending_成本预约到点应用_写成本键并重算() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("COST", "ZHIPU", "glm-5.3");
        putConfig(pendingKey, PricingCenterMath.formatCostPending(
            new PricingCenterMath.CostValue(new BigDecimal("9"), new BigDecimal("1"), new BigDecimal("9")),
            pastIso(), "成本预约"));
        assertThat(service.applyPending()).isEqualTo(1);
        String costKey = PricingConfigStore.costKey("ZHIPU", "glm-5.3");
        assertThat(configTable.get(costKey).getConfigValue()).isEqualTo("CNY|9|1|9");
        assertThat(configTable).doesNotContainKey(pendingKey);
        assertThat(updateWrappers).hasSize(1);
        long expectedIn = PricingCenterMath.creditRate(new BigDecimal("9"), new BigDecimal("1.666667"));
        assertThat(expectedIn).isGreaterThan(0);
        assertThat(hasParam(updateWrappers.get(0), BigDecimal.valueOf(expectedIn))).isTrue();
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "scope")).isEqualTo("COST");
    }

    /* ===== 发布当前租户 ===== */

    @Test
    void publish_confirmFalse只看差异_confirmTrue仅更新当前租户并留痕() {
        putConfig(PricingConfigStore.providerKey("ZHIPU"), "1.3");
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", "TOKEN",
            new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100")));
        aiConfigs.add(aiConfig(2L, TENANT_A, "DEEPSEEK", "deepseek-v4-flash", null, null, null, null));
        aiConfigs.add(aiConfig(3L, TENANT_B, "ZHIPU", "glm-5.2", null, null, null, null));

        PricingPublishBo previewBo = new PricingPublishBo();
        previewBo.setConfirm(false);
        PricingPublishDiffVo preview = service.publish(previewBo);
        assertThat(preview.getTenantId()).isEqualTo(TENANT_A);
        assertThat(preview.getApplied()).isFalse();
        assertThat(preview.getUpdated()).isEqualTo(0);
        assertThat(preview.getDiffs()).hasSize(2).noneMatch(d -> TENANT_B.equals(d.getProvider()));
        assertThat(updateWrappers).isEmpty();
        assertThat(operLogs).isEmpty();
        TenantPriceDiffVo glm53 = preview.getDiffs().get(0);
        assertThat(glm53.getModelName()).isEqualTo("glm-5.3");
        assertThat(glm53.getChanged()).isTrue();
        assertThat(glm53.getNewMode()).isEqualTo("TOKEN");
        assertThat(glm53.getNewInput()).isEqualTo(BigDecimal.valueOf(1103));
        assertThat(glm53.getNewCachedInput()).isEqualTo(BigDecimal.valueOf(276));
        assertThat(glm53.getNewOutput()).isEqualTo(BigDecimal.valueOf(3861));
        TenantPriceDiffVo deepseek = preview.getDiffs().get(1);
        assertThat(deepseek.getOldMode()).isNull();
        assertThat(deepseek.getNewInput()).isEqualTo(BigDecimal.valueOf(333));
        assertThat(deepseek.getNewCachedInput()).isEqualTo(BigDecimal.valueOf(7));
        assertThat(deepseek.getNewOutput()).isEqualTo(BigDecimal.valueOf(1333));

        PricingPublishBo confirmBo = new PricingPublishBo();
        confirmBo.setConfirm(true);
        PricingPublishDiffVo applied = service.publish(confirmBo);
        assertThat(applied.getApplied()).isTrue();
        assertThat(applied.getUpdated()).isEqualTo(2);
        assertThat(updateWrappers).hasSize(2);
        for (Wrapper<AiConfig> wrapper : updateWrappers) {
            assertThat(sqlSegment(wrapper)).contains("tenant_id").contains("config_id");
            assertThat(hasParam(wrapper, TENANT_A)).isTrue();
            assertThat(hasParam(wrapper, TENANT_B)).isFalse();
            assertThat(sqlSet(wrapper)).contains("credit_pricing_mode");
        }
        Wrapper<AiConfig> glmWrapper = updateWrappers.stream()
            .filter(w -> hasParam(w, BigDecimal.valueOf(1103))).findFirst().orElseThrow();
        assertThat(hasParam(glmWrapper, "TOKEN")).isTrue();
        assertThat(operLogs).hasSize(1);
        assertThat(operLogs.get(0).getOperUrl()).isEqualTo("/pricing-center/publish");
        assertThat(operLogs.get(0).getTargetTenantId()).isEqualTo(TENANT_A);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "scope")).isEqualTo("PUBLISH");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "result")).contains("更新 2 行");
    }

    @Test
    void 深审DB01_发布写操作日志失败_抛500不静默返回applied() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        when(operLogMapper.insert(any(SysOperLog.class))).thenThrow(new RuntimeException("oper_log insert failed"));
        PricingPublishBo confirmBo = new PricingPublishBo();
        confirmBo.setConfirm(true);

        assertThatThrownBy(() -> service.publish(confirmBo))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("写入操作日志异常")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
    }

    /* ===== 变更记录 ===== */

    @Test
    void changeLogs_按title与url过滤_解析oper_param为强类型() {
        SysOperLog row = new SysOperLog();
        row.setOperId(88L);
        row.setTenantId(PLATFORM);
        row.setTitle("定价中心");
        row.setOperName("admin");
        row.setOperTime(new Date());
        row.setOperUrl("/pricing-center/save");
        row.setStatus(0);
        row.setOperParam("{\"scope\":\"MODEL\",\"provider\":\"ZHIPU\",\"modelName\":\"glm-5.3\","
            + "\"oldValue\":\"1.3\",\"newValue\":\"1.5\",\"reason\":\"活动\",\"effectiveAt\":null,"
            + "\"status\":\"APPLIED\",\"result\":\"立即生效\"}");
        operLogs.add(row);

        List<ChangeLogVo> logs = service.changeLogs(10);
        assertThat(logs).hasSize(1);
        ChangeLogVo log = logs.get(0);
        assertThat(log.getOperId()).isEqualTo(88L);
        assertThat(log.getOperName()).isEqualTo("admin");
        assertThat(log.getScope()).isEqualTo("MODEL");
        assertThat(log.getProvider()).isEqualTo("ZHIPU");
        assertThat(log.getModelName()).isEqualTo("glm-5.3");
        assertThat(log.getOldValue()).isEqualTo("1.3");
        assertThat(log.getNewValue()).isEqualTo("1.5");
        assertThat(log.getReason()).isEqualTo("活动");
        assertThat(log.getStatus()).isEqualTo("APPLIED");
        assertThat(log.getSummary()).contains("模型 ZHIPU/glm-5.3 倍率 1.3 → 1.5");
    }

    /* ===== 价格说明（租户侧，不含成本/利润/订阅人数） ===== */

    @Test
    void priceNote_返回倍率与最近调整_绝不返回成本利润订阅人数() throws Exception {
        putConfig(PricingConfigStore.providerKey("ZHIPU"), "1.3");
        putConfig(PricingConfigStore.modelKey("ZHIPU", "glm-5.3"), "1.5");
        putConfig(PricingConfigStore.costKey("ZHIPU", "glm-5.3"), "CNY|9|1|9");
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));

        SysOperLog older = new SysOperLog();
        older.setOperId(1L);
        older.setOperName("admin");
        older.setOperUrl("/pricing-center/save");
        older.setOperTime(new Date(1000L));
        older.setOperParam("{\"scope\":\"DEFAULT\",\"oldValue\":\"1.666667\",\"newValue\":\"1.8\","
            + "\"reason\":\"默认调价\",\"status\":\"APPLIED\",\"result\":\"立即生效\"}");
        operLogs.add(older);
        SysOperLog scheduled = new SysOperLog();
        scheduled.setOperId(2L);
        scheduled.setOperName("admin");
        scheduled.setOperUrl("/pricing-center/save");
        scheduled.setOperTime(new Date(2000L));
        scheduled.setOperParam("{\"scope\":\"DEFAULT\",\"oldValue\":\"1.8\",\"newValue\":\"1.9\","
            + "\"reason\":\"预约中\",\"status\":\"SCHEDULED\",\"result\":\"已预约\"}");
        operLogs.add(scheduled);
        SysOperLog latest = new SysOperLog();
        latest.setOperId(3L);
        latest.setOperName("admin");
        latest.setOperUrl("/pricing-center/save");
        latest.setOperTime(new Date(3000L));
        latest.setOperParam("{\"scope\":\"COST\",\"provider\":\"ZHIPU\",\"modelName\":\"glm-5.3\","
            + "\"oldValue\":\"CNY|4|1|8\",\"newValue\":\"CNY|9|1|9\",\"reason\":\"成本调整\","
            + "\"status\":\"APPLIED\",\"result\":\"立即生效\"}");
        operLogs.add(latest);
        // 2026-12-30 深审 P2-4 / 一致性 F-04：套餐保存与发布日志不算调价，不得混进价格说明
        SysOperLog planSaved = new SysOperLog();
        planSaved.setOperId(4L);
        planSaved.setOperName("admin");
        planSaved.setOperUrl("/pricing-center/plan/save");
        planSaved.setOperTime(new Date(4000L));
        planSaved.setOperParam("{\"scope\":\"PLAN\",\"reason\":\"保存套餐 PRO4\",\"status\":\"APPLIED\"}");
        operLogs.add(planSaved);
        SysOperLog published = new SysOperLog();
        published.setOperId(5L);
        published.setOperName("admin");
        published.setOperUrl("/pricing-center/publish");
        published.setOperTime(new Date(5000L));
        published.setOperParam("{\"scope\":\"PUBLISH\",\"reason\":\"发布租户价格\",\"status\":\"APPLIED\"}");
        operLogs.add(published);

        // 租户管理员不是平台管理员也可以读
        when(permissionService.isPlatformAdmin(ADMIN_ID)).thenReturn(false);
        PriceNoteVo note = service.priceNote();

        assertThat(note.getDefaultMultiplier()).isEqualByComparingTo("1.666667");
        assertThat(note.getMinEffectiveMultiplier()).isEqualByComparingTo("1.3");
        assertThat(note.getMaxEffectiveMultiplier()).isEqualByComparingTo("1.666667");
        assertThat(note.getLastAdjustedAt()).isEqualTo(new Date(3000L));
        // F-01：最近变更原因不再原样下发（可能含内部调价口径，客户侧不需要）
        assertThat(note.getLastReason()).isNull();
        assertThat(note.getRecentChanges()).hasSize(2);
        assertThat(note.getRecentChanges().get(0).getSummary()).isEqualTo("模型 ZHIPU/glm-5.3 价格调整");
        assertThat(note.getRecentChanges().get(1).getSummary()).contains("默认倍率 1.666667 → 1.8");
        assertThat(note.getProviderMultipliers()).hasSize(1);
        assertThat(note.getProviderMultipliers().get(0).getProvider()).isEqualTo("ZHIPU");
        assertThat(note.getProviderMultipliers().get(0).getLabel()).isEqualTo("智谱");
        assertThat(note.getProviderMultipliers().get(0).getMultiplier()).isEqualByComparingTo("1.3");
        assertThat(note.getModelOverrides()).hasSize(1);
        assertThat(note.getModelOverrides().get(0).getModelName()).isEqualTo("glm-5.3");
        assertThat(note.getModelOverrides().get(0).getMultiplier()).isEqualByComparingTo("1.5");
        assertThat(note.getRules()).isNotEmpty();

        String json = new ObjectMapper().writeValueAsString(note).toLowerCase();
        assertThat(json).doesNotContain("cost").doesNotContain("profit")
            .doesNotContain("subscriber").doesNotContain("margin").doesNotContain("active");
        // 成本数值绝不外泄到摘要
        assertThat(note.getRecentChanges().get(0).getSummary()).doesNotContain("9").doesNotContain("CNY");
    }

    /* ===== 套餐包装 ===== */

    @Test
    void 套餐上下架_保底为负409_黄条未确认409_确认后调用服务并留痕() {
        AiCreditPlan red = plan(1L, "BAD", "亏本版", new BigDecimal("100"), 5000, 4, 20000L, "0");
        plans.add(red);
        PricingPlanStatusBo bo = new PricingPlanStatusBo();
        bo.setId(1L);
        bo.setEnabled(true);
        assertThatThrownBy(() -> service.changePlanStatus(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(409);
                assertThat(se.getMessage()).contains("亏本版").contains("低于 0");
            });
        verify(creditService, never()).changePlanStatus(any(), any(), any(), any());

        plans.clear();
        AiCreditPlan yellow = plan(2L, "PRO", "标准版", new BigDecimal("145"), 5000, 4, 20000L, "0");
        plans.add(yellow);
        bo.setId(2L);
        assertThatThrownBy(() -> service.changePlanStatus(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        verify(creditService, never()).changePlanStatus(any(), any(), any(), any());

        bo.setConfirmLowMargin(true);
        PlanProfitVo result = service.changePlanStatus(bo);
        verify(creditService).changePlanStatus(2L, "1", ADMIN_ID, true);
        assertThat(result.getEnabled()).isEqualTo("1");
        assertThat(result.getProfitLevel()).isEqualTo("YELLOW");
        assertThat(operLogs).hasSize(1);
        assertThat(operLogs.get(0).getOperUrl()).isEqualTo("/pricing-center/plan/change-status");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "scope")).isEqualTo("PLAN");
    }

    @Test
    void 保存套餐_平台管理员硬闸_返回补算双利润() {
        AiCreditPlan savedPlan = plan(9L, "PRO4", "标准版", new BigDecimal("200"), 5000, 4, 20000L, "1");
        when(creditService.savePlan(any(AiCreditPlanBo.class), any())).thenReturn(savedPlan);
        AiCreditPlanBo bo = new AiCreditPlanBo();
        bo.setPlanCode("PRO4");
        bo.setKind("SUBSCRIBE");
        bo.setPlanName("标准版");
        bo.setPriceYuan(new BigDecimal("200"));
        bo.setTotalCredits(20000L);

        PlanProfitVo result = service.savePlan(bo);
        verify(creditService).savePlan(bo, ADMIN_ID);
        PricingCenterMath.PackageMetrics expected = PricingCenterMath.packageMetrics(
            new BigDecimal("200"), 20000L, new BigDecimal("1.666667"), new BigDecimal("1.666667"));
        assertThat(result.getReferenceProfit()).isEqualByComparingTo(expected.referenceProfit());
        assertThat(result.getFloorProfit()).isEqualByComparingTo(expected.floorProfit());
        assertThat(result.getDiscount()).isEqualByComparingTo(expected.discount());
        assertThat(operLogs).hasSize(1);
        assertThat(operLogs.get(0).getOperUrl()).isEqualTo("/pricing-center/plan/save");

        when(permissionService.isPlatformAdmin(ADMIN_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.savePlan(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(creditService).savePlan(bo, ADMIN_ID);
    }

    @Test
    void recomputeAllTenants_返回租户更新跳过摘要() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        aiConfigs.add(aiConfig(2L, TENANT_B, "DEEPSEEK", "deepseek-v4-flash", null, null, null, null));
        RecomputeResultVo result = service.recomputeAllTenants();
        assertThat(result.getTenants()).isEqualTo(2);
        assertThat(result.getUpdated()).isEqualTo(2);
        assertThat(result.getSkipped()).isEqualTo(0);
        assertThat(updateWrappers).hasSize(2);
        assertThat(updateWrappers).allSatisfy(w -> assertThat(sqlSegment(w)).contains("tenant_id"));
    }

    @Test
    void 清空继承_立即保存删键并记恢复继承_预约到点也删键() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        putConfig("ai.credit.provider-multiplier.ZHIPU", "1.3");
        putConfig("ai.credit.model-multiplier.ZHIPU.glm-5.3", "1.5");
        putConfig(PricingConfigStore.pendingKeyFor("PROVIDER", "ZHIPU", null),
            PricingCenterMath.formatPending("1.2", futureIso(), "旧预约"));

        PricingChangeSaveVo saved = service.save(change("PROVIDER", "ZHIPU", null, null, null, "恢复继承"));
        assertThat(saved.getApplied()).isTrue();
        assertThat(configTable).doesNotContainKey("ai.credit.provider-multiplier.ZHIPU");
        assertThat(configTable).doesNotContainKey(PricingConfigStore.pendingKeyFor("PROVIDER", "ZHIPU", null));
        assertThat(configTable).containsKey("ai.credit.model-multiplier.ZHIPU.glm-5.3");
        assertThat(updateWrappers).hasSize(1);
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "oldValue")).isEqualTo("1.3");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "newValue")).isEqualTo("恢复继承");

        // 预约清空：pending 写 CLEAR 占位；到点后删除模型键、清 pending、重算并留痕
        PricingChangeBo sched = change("MODEL", "ZHIPU", "glm-5.3", null, null, "预约清空");
        sched.setEffectiveAt(futureIso());
        PricingChangeSaveVo scheduled = service.save(sched);
        assertThat(scheduled.getScheduled()).isTrue();
        String pendingKey = PricingConfigStore.pendingKeyFor("MODEL", "ZHIPU", "glm-5.3");
        assertThat(configTable.get(pendingKey).getConfigValue()).startsWith("CLEAR|");

        putConfig(pendingKey, PricingCenterMath.formatPending(
            PricingConfigStore.CLEAR_VALUE, pastIso(), "到点清空"));
        assertThat(service.applyPending()).isEqualTo(1);
        assertThat(configTable).doesNotContainKey("ai.credit.model-multiplier.ZHIPU.glm-5.3");
        assertThat(configTable).doesNotContainKey(pendingKey);
        SysOperLog appliedLog = operLogs.get(operLogs.size() - 1);
        assertThat(appliedLog.getOperUrl()).isEqualTo("/pricing-center/apply-pending");
        assertThat(jsonValue(appliedLog.getOperParam(), "oldValue")).isEqualTo("1.5");
        assertThat(jsonValue(appliedLog.getOperParam(), "newValue")).isEqualTo("恢复继承");
    }

    @Test
    void applyPending_重算租户失败_保留pending待下轮重试_记PARTIAL且不计applied() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.7", pastIso(), "到点调价"));
        when(aiConfigMapper.update(isNull(), any())).thenThrow(new RuntimeException("db down"));

        PricingCenterService.ApplyPendingResult result = service.applyPendingResult();

        assertThat(result.applied()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        // 重算失败不能把预约删掉：基础键已写、pending 保留，下轮调度自动重试
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.7");
        assertThat(operLogs).hasSize(1);
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "status")).isEqualTo("PARTIAL");
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "result"))
            .contains("失败 1 个租户").contains(TENANT_A);

        // 库恢复后下一轮重试：重算成功 → 删 pending + APPLIED 留痕，且只通知一次
        updateWrappers.clear();
        org.mockito.Mockito.doAnswer(inv -> {
            updateWrappers.add(inv.getArgument(1));
            return 1;
        }).when(aiConfigMapper).update(isNull(), any());
        PricingCenterService.ApplyPendingResult retry = service.applyPendingResult();
        assertThat(retry.applied()).isEqualTo(1);
        assertThat(retry.failed()).isZero();
        assertThat(configTable).doesNotContainKey(pendingKey);
        assertThat(updateWrappers).hasSize(1);
        assertThat(notices).hasSize(1);
        assertThat(operLogs).hasSize(2);
        assertThat(jsonValue(operLogs.get(1).getOperParam(), "status")).isEqualTo("APPLIED");
    }

    /* ===== Q3-1 发布阻断 / D06 预览与发布一致 ===== */

    @Test
    void Q3_发布缺成本未标免费_confirmFalse返回阻断清单_confirmTrue抛409拒绝() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "MAGPIE", "auto/deepseek-v4.1-flash", null, null, null, null));
        aiConfigs.add(aiConfig(2L, TENANT_A, "ZHIPU", "glm-5.3", "TOKEN",
            new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100")));
        aiConfigs.add(aiConfig(3L, TENANT_A, "DEEPSEEK", "deepseek-v4-flash", "FREE",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        aiConfigs.add(aiConfig(4L, TENANT_A, "ZHIPU", "glm-5.2", "PER_CALL",
            new BigDecimal("12"), null, null));

        PricingPublishBo previewBo = new PricingPublishBo();
        previewBo.setConfirm(false);
        PricingPublishDiffVo preview = service.publish(previewBo);

        assertThat(preview.getBlocked()).isTrue();
        assertThat(preview.getMissingCosts()).hasSize(1);
        assertThat(preview.getMissingCosts().get(0).getProvider()).isEqualTo("MAGPIE");
        assertThat(preview.getMissingCosts().get(0).getModelName()).isEqualTo("auto/deepseek-v4.1-flash");
        assertThat(preview.getBlockedReasons()).anyMatch(r -> r.contains("MAGPIE/auto/deepseek-v4.1-flash"));
        assertThat(preview.getWarnings()).anyMatch(w -> w.contains("MAGPIE/auto/deepseek-v4.1-flash"));
        assertThat(preview.getApplied()).isFalse();
        assertThat(preview.getUpdated()).isZero();
        // D06：手工按次（PER_CALL）与正成本显式 FREE 在预览与发布里都被跳过
        assertThat(preview.getDiffs()).extracting(TenantPriceDiffVo::getModelName)
            .containsExactly("glm-5.3");
        assertThat(updateWrappers).isEmpty();
        assertThat(operLogs).isEmpty();

        PricingPublishBo confirmBo = new PricingPublishBo();
        confirmBo.setConfirm(true);
        assertThatThrownBy(() -> service.publish(confirmBo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(409);
                assertThat(se.getMessage())
                    .contains("发布被阻断")
                    .contains("共 1 个")
                    .contains("MAGPIE/auto/deepseek-v4.1-flash");
            });
        assertThat(updateWrappers).isEmpty();
        assertThat(operLogs).isEmpty();

        // 显式写 0 成本标免费后解除阻断，可正常发布
        putConfig(PricingConfigStore.costKey("MAGPIE", "auto/deepseek-v4.1-flash"), "CNY|0|0|0");
        PricingPublishDiffVo unblocked = service.publish(previewBo);
        assertThat(unblocked.getBlocked()).isFalse();
        assertThat(unblocked.getMissingCosts()).isEmpty();
        assertThat(unblocked.getBlockedReasons()).isEmpty();
        assertThat(unblocked.getDiffs()).hasSize(2);
        TenantPriceDiffVo freeDiff = unblocked.getDiffs().stream()
            .filter(d -> "auto/deepseek-v4.1-flash".equals(d.getModelName())).findFirst().orElseThrow();
        assertThat(freeDiff.getNewMode()).isEqualTo("FREE");

        PricingPublishDiffVo applied = service.publish(confirmBo);
        assertThat(applied.getBlocked()).isFalse();
        assertThat(applied.getApplied()).isTrue();
        assertThat(applied.getUpdated()).isEqualTo(2);
        assertThat(operLogs).hasSize(1);
    }

    /* ===== D07 预约黄档 / 阻断不静默 ===== */

    @Test
    void D07_预约到点黄档_保留pending并写可见拦截留痕不静默应用() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.5", pastIso(), "预约降价"));

        PricingCenterService.ApplyPendingResult result = service.applyPendingResult();

        assertThat(result.applied()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        assertThat(service.applyPending()).isZero();
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable).doesNotContainKey(PricingConfigStore.STANDARD_KEY);
        assertThat(configTable.get(pendingKey).getConfigValue()).contains("1.5");
        assertThat(updateWrappers).isEmpty();
        assertThat(notices).isEmpty();
        // D07 不静默：黄档也落一条可核对的留痕（不计入已生效调价）；同一预约同一状态重复扫描不重复写（避免每分钟刷屏）
        assertThat(operLogs).hasSize(1);
        assertThat(operLogs).allSatisfy(o ->
            assertThat(jsonValue(o.getOperParam(), "status")).isEqualTo("PENDING_CONFIRM"));
        assertThat(jsonValue(operLogs.get(0).getOperParam(), "result")).contains("黄档");
        assertThat(service.applyPendingResult().failed()).isEqualTo(1);
        assertThat(operLogs).hasSize(1);
    }

    @Test
    void D07_预约到点被阻断_保留pending并留拦截痕且不打断其他预约() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String blockedKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(blockedKey, PricingCenterMath.formatPending("1.2", pastIso(), "预约大降价"));
        String costPendingKey = PricingConfigStore.pendingKeyFor("COST", "ZHIPU", "glm-5.3");
        putConfig(costPendingKey, PricingCenterMath.formatCostPending(
            new PricingCenterMath.CostValue(new BigDecimal("9"), new BigDecimal("1"), new BigDecimal("9")),
            pastIso(), "成本预约"));

        PricingCenterService.ApplyPendingResult result = service.applyPendingResult();

        assertThat(result.applied()).isEqualTo(1);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(configTable).containsKey(blockedKey);
        assertThat(configTable).doesNotContainKey(PricingConfigStore.STANDARD_KEY);
        assertThat(configTable).doesNotContainKey(costPendingKey);
        assertThat(configTable.get(PricingConfigStore.costKey("ZHIPU", "glm-5.3")).getConfigValue())
            .isEqualTo("CNY|9|1|9");
        assertThat(updateWrappers).hasSize(1);
        assertThat(notices).hasSize(1);
        assertThat(operLogs).hasSize(2);
        assertThat(operLogs).extracting(o -> jsonValue(o.getOperParam(), "status"))
            .containsExactly("BLOCKED", "APPLIED");
    }

    /* ===== D08 原子性顺序 ===== */

    @Test
    void D08_立即保存先删pending再写基础键_旧预约不复活覆盖新值() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.9", futureIso(), "旧预约"));

        PricingChangeSaveVo saved = service.save(change("DEFAULT", null, null, "1.7", null, "立即调价"));

        assertThat(saved.getApplied()).isTrue();
        assertThat(configTable).doesNotContainKey(pendingKey);
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.7");
        int deleteIdx = configOps.indexOf("delete:" + pendingKey);
        int writeIdx = Math.max(configOps.indexOf("insert:" + PricingConfigStore.STANDARD_KEY),
            configOps.indexOf("update:" + PricingConfigStore.STANDARD_KEY));
        assertThat(deleteIdx).isGreaterThanOrEqualTo(0);
        assertThat(writeIdx).isGreaterThan(deleteIdx);
        assertThat(txManager.committed).isGreaterThanOrEqualTo(1);
    }

    @Test
    void D08_预约套用先写基础键再删pending_pending保到留痕成功才删() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.7", pastIso(), "到点调价"));

        PricingCenterService.ApplyPendingResult result = service.applyPendingResult();

        assertThat(result.applied()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        assertThat(configTable).doesNotContainKey(pendingKey);
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.7");
        int deleteIdx = configOps.indexOf("delete:" + pendingKey);
        int writeIdx = Math.max(configOps.indexOf("insert:" + PricingConfigStore.STANDARD_KEY),
            configOps.indexOf("update:" + PricingConfigStore.STANDARD_KEY));
        assertThat(deleteIdx).isGreaterThanOrEqualTo(0);
        assertThat(writeIdx).isGreaterThanOrEqualTo(0);
        assertThat(writeIdx).isLessThan(deleteIdx);
    }

    @Test
    void D08_预约套用写基础键失败_pending回滚保留不丢预约() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.7", pastIso(), "到点调价"));
        when(sysConfigMapper.insert(any(SysConfig.class)))
            .thenThrow(new RuntimeException("config insert down"));

        PricingCenterService.ApplyPendingResult result = service.applyPendingResult();

        assertThat(result.applied()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable).doesNotContainKey(PricingConfigStore.STANDARD_KEY);
        assertThat(operLogs).isEmpty();
        assertThat(txManager.rolledBack).isGreaterThanOrEqualTo(1);
    }

    /* ===== D10 / D11 边界校验 ===== */

    @Test
    void D10_D11_保存_成本超上界_超长键_pending结尾模型名_均400() {
        assertBadRequest(change("COST", "ZHIPU", "glm-5.3", null, cost("1000001", null, "8"), "原因"),
            "成本价不能超过 1000000");
        assertBadRequest(change("COST", "ZHIPU", "m".repeat(81), null, cost("1", null, "1"), "原因"),
            "配置键长度不能超过 100");
        assertBadRequest(change("COST", "ZHIPU", "glm-5.3.pending", null, cost("1", null, "1"), "原因"),
            ".pending");
        assertThat(configTable).isEmpty();
        assertThat(operLogs).isEmpty();
    }

    /* ===== D16 操作日志严格写 + 事务边界 ===== */

    @Test
    void D16_立即保存写操作日志失败_500如实说明配置已生效不误导重试() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        when(operLogMapper.insert(any(SysOperLog.class))).thenThrow(new RuntimeException("oper_log down"));
        assertThatThrownBy(() -> service.save(change("DEFAULT", null, null, "1.8", null, "改倍率")))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(500);
                // 配置在重算前已提交，不能一边 500 一边说「未生效」让用户重复提交
                assertThat(se.getMessage()).contains("已保存并生效").contains("请勿重复提交");
            });
        assertThat(configTable.get(PricingConfigStore.STANDARD_KEY).getConfigValue()).isEqualTo("1.8");
    }

    @Test
    void D16_预约保存写操作日志失败_预约键随事务回滚不留下无留痕预约() {
        when(operLogMapper.insert(any(SysOperLog.class))).thenThrow(new RuntimeException("oper_log down"));
        PricingChangeBo bo = change("DEFAULT", null, null, "1.9", null, "预约调价");
        bo.setEffectiveAt(futureIso());
        assertThatThrownBy(() -> service.save(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(500);
                assertThat(se.getMessage()).contains("已回滚未生效");
            });
        assertThat(configTable).doesNotContainKey(PricingConfigStore.pendingKeyFor("DEFAULT", null, null));
        assertThat(txManager.rolledBack).isGreaterThanOrEqualTo(1);
    }

    @Test
    void D16_预约套用写操作日志失败_删pending随事务回滚_下轮可重试() {
        aiConfigs.add(aiConfig(1L, TENANT_A, "ZHIPU", "glm-5.3", null, null, null, null));
        String pendingKey = PricingConfigStore.pendingKeyFor("DEFAULT", null, null);
        putConfig(pendingKey, PricingCenterMath.formatPending("1.7", pastIso(), "到点调价"));
        when(operLogMapper.insert(any(SysOperLog.class))).thenThrow(new RuntimeException("oper_log down"));

        PricingCenterService.ApplyPendingResult result = service.applyPendingResult();

        assertThat(result.applied()).isZero();
        assertThat(result.failed()).isEqualTo(1);
        // 基础键已写入（幂等），但删 pending 与留痕同事务回滚 → pending 保留，下轮重试补留痕
        assertThat(configTable).containsKey(pendingKey);
        assertThat(configTable).containsKey(PricingConfigStore.STANDARD_KEY);
        assertThat(operLogs).isEmpty();
        assertThat(txManager.rolledBack).isGreaterThanOrEqualTo(1);
    }

    @Test
    void D16_套餐保存与上下架写操作日志失败_整笔事务回滚不生效() {
        AiCreditPlan savedPlan = plan(9L, "PRO4", "标准版", new BigDecimal("200"), 5000, 4, 20000L, "1");
        when(creditService.savePlan(any(AiCreditPlanBo.class), any())).thenAnswer(inv -> {
            plans.add(savedPlan);
            return savedPlan;
        });
        when(operLogMapper.insert(any(SysOperLog.class))).thenThrow(new RuntimeException("oper_log down"));
        AiCreditPlanBo bo = new AiCreditPlanBo();
        bo.setPlanCode("PRO4");
        bo.setKind("SUBSCRIBE");
        bo.setPlanName("标准版");
        bo.setPriceYuan(new BigDecimal("200"));
        bo.setTotalCredits(20000L);
        assertThatThrownBy(() -> service.savePlan(bo))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        assertThat(plans).isEmpty();
        assertThat(txManager.rolledBack).isGreaterThanOrEqualTo(1);

        plans.add(plan(3L, "PRO", "标准版", new BigDecimal("200"), 5000, 4, 20000L, "0"));
        doAnswer(inv -> {
            plans.get(0).setEnabled(inv.getArgument(1));
            return null;
        }).when(creditService).changePlanStatus(anyLong(), anyString(), anyLong(), any());
        PricingPlanStatusBo status = new PricingPlanStatusBo();
        status.setId(3L);
        status.setEnabled(true);
        assertThatThrownBy(() -> service.changePlanStatus(status))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(500));
        assertThat(plans).hasSize(1);
        assertThat(plans.get(0).getEnabled()).isEqualTo("0");
    }

    @Test
    void 预览计算溢出_转可读400不冒500() {
        PricingConfigStore failingStore = mock(PricingConfigStore.class);
        when(failingStore.preview(any(), any())).thenThrow(new IllegalArgumentException("积分价溢出：测试"));
        PricingCenterService failingService = new PricingCenterService(failingStore, creditService,
            permissionService, aiConfigMapper, operLogMapper, noticeMapper, txManager);
        assertThatThrownBy(() -> failingService.preview(new PricingChangeBo()))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(400);
                assertThat(se.getMessage()).contains("积分价溢出：测试");
            });
    }
}
