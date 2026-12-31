package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.aibilling.domain.bo.PricingChangeBo;
import com.smartdock.aibilling.domain.vo.AffectedModelVo;
import com.smartdock.aibilling.domain.vo.CostVo;
import com.smartdock.aibilling.domain.vo.ModelPricingVo;
import com.smartdock.aibilling.domain.vo.PendingChangeVo;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.domain.vo.PricingCenterOverviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangePreviewVo;
import com.smartdock.aibilling.domain.vo.ProviderPricingVo;
import com.smartdock.aibilling.domain.vo.TenantPriceDiffVo;
import com.smartdock.aibilling.support.PricingCenterMath;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.mapper.SysConfigMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * 定价中心配置存储与计算单测（纯 mock mapper，不启 Spring）。
 *
 * @author smartdock
 */
@Tag("local")
class PricingConfigStoreTest {

    private SysConfigMapper sysConfigMapper;
    private AiConfigMapper aiConfigMapper;
    private AiCreditPlanMapper planMapper;
    private AiCreditSubscriptionMapper subscriptionMapper;
    private Map<String, SysConfig> configTable;
    private List<AiConfig> tenantConfigs;
    private List<AiCreditPlan> plans;
    private List<AiCreditSubscription> subscriptions;
    private PricingConfigStore store;
    private MockedStatic<TenantHelper> tenantStatic;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "pricing-store-test");
        TableInfoHelper.initTableInfo(assistant, SysConfig.class);
        TableInfoHelper.initTableInfo(assistant, AiConfig.class);
        TableInfoHelper.initTableInfo(assistant, AiCreditPlan.class);
        TableInfoHelper.initTableInfo(assistant, AiCreditSubscription.class);
    }

    @BeforeEach
    void setUp() {
        sysConfigMapper = mock(SysConfigMapper.class);
        aiConfigMapper = mock(AiConfigMapper.class);
        planMapper = mock(AiCreditPlanMapper.class);
        subscriptionMapper = mock(AiCreditSubscriptionMapper.class);
        configTable = new LinkedHashMap<>();
        tenantConfigs = new ArrayList<>();
        plans = new ArrayList<>();
        subscriptions = new ArrayList<>();
        store = new PricingConfigStore(sysConfigMapper, aiConfigMapper, planMapper, subscriptionMapper);

        when(sysConfigMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(configTable.values()));
        when(sysConfigMapper.selectOne(any())).thenAnswer(inv -> {
            String key = paramStarting(inv.getArgument(0), "ai.credit.");
            return key == null ? null : configTable.get(key);
        });
        when(aiConfigMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(tenantConfigs));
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

        tenantStatic = mockStatic(TenantHelper.class);
        tenantStatic.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        tenantStatic.when(TenantHelper::getTenantId).thenReturn("t1");
    }

    @AfterEach
    void tearDown() {
        tenantStatic.close();
    }

    private static String paramStarting(Wrapper<?> wrapper, String prefix) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
            aw.getSqlSegment();
            aw.getSqlSet();
            for (Object v : aw.getParamNameValuePairs().values()) {
                if (v instanceof String s && s.startsWith(prefix)) {
                    return s;
                }
            }
        }
        return null;
    }

    private static boolean paramsContain(Wrapper<?> wrapper, Object expected) {
        if (wrapper instanceof AbstractWrapper<?, ?, ?> aw) {
            aw.getSqlSegment();
            aw.getSqlSet();
            for (Object v : aw.getParamNameValuePairs().values()) {
                if (v != null && v.equals(expected)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void putConfig(String key, String value) {
        SysConfig row = new SysConfig();
        row.setConfigId((long) (configTable.size() + 1));
        row.setTenantId(PricingConfigStore.PLATFORM_TENANT_ID);
        row.setConfigKey(key);
        row.setConfigValue(value);
        configTable.put(key, row);
    }

    private static AiConfig config(Long id, String tenantId, String provider, String modelName,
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
                                          String multiplier, CostVo cost, String effectiveAt, String reason) {
        PricingChangeBo bo = new PricingChangeBo();
        bo.setScope(scope);
        bo.setProvider(provider);
        bo.setModelName(model);
        if (multiplier != null) {
            bo.setNewMultiplier(new BigDecimal(multiplier));
        }
        bo.setNewCost(cost);
        bo.setEffectiveAt(effectiveAt);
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

    /* ===== 键与保护判定 ===== */

    @Test
    void 定价键判定_覆盖四类键与预约_拒绝无关键() {
        assertThat(PricingConfigStore.isPricingKey("ai.credit.standard-multiplier")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.standard-multiplier.pending")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.provider-multiplier.ZHIPU")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.provider-multiplier.ZHIPU.pending")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.model-multiplier.ZHIPU.glm-5.3")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.model-multiplier.ZHIPU.glm-5.3.pending")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.cost.DEEPSEEK.deepseek-v4-flash")).isTrue();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.cost.DEEPSEEK.deepseek-v4-flash.pending")).isTrue();

        assertThat(PricingConfigStore.isPricingKey(null)).isFalse();
        assertThat(PricingConfigStore.isPricingKey("")).isFalse();
        assertThat(PricingConfigStore.isPricingKey("ai.credit.platform-factor")).isFalse();
        assertThat(PricingConfigStore.isPricingKey("ai.rate.standard-round-cost")).isFalse();
        assertThat(PricingConfigStore.isPricingKey("sys.account.captchaEnabled")).isFalse();
    }

    @Test
    void 键构造与解析_模型名含点与横线仍可还原() {
        assertThat(PricingConfigStore.keyFor("MODEL", "zhipu", "glm-5.3-pro"))
            .isEqualTo("ai.credit.model-multiplier.ZHIPU.glm-5.3-pro");
        PricingConfigStore.KeyTarget model = PricingConfigStore.resolveBaseKey(
            "ai.credit.model-multiplier.ZHIPU.glm-5.3-pro");
        assertThat(model.scope()).isEqualTo("MODEL");
        assertThat(model.provider()).isEqualTo("ZHIPU");
        assertThat(model.modelName()).isEqualTo("glm-5.3-pro");

        PricingConfigStore.KeyTarget cost = PricingConfigStore.resolveBaseKey(
            PricingConfigStore.costKey("deepseek", "kimi-k2.6"));
        assertThat(cost.scope()).isEqualTo("COST");
        assertThat(cost.provider()).isEqualTo("DEEPSEEK");
        assertThat(cost.modelName()).isEqualTo("kimi-k2.6");

        assertThat(PricingConfigStore.pendingKeyFor("DEFAULT", null, null))
            .isEqualTo("ai.credit.standard-multiplier.pending");
        assertThat(PricingConfigStore.resolveBaseKey("ai.credit.provider-multiplier.ZHIPU"))
            .isEqualTo(new PricingConfigStore.KeyTarget("PROVIDER", "ZHIPU", null,
                "ai.credit.provider-multiplier.ZHIPU"));
        assertThat(PricingConfigStore.keyFor("UNKNOWN", "ZHIPU", "x")).isNull();
        assertThat(PricingConfigStore.keyFor("MODEL", "ZHIPU", null)).isNull();
    }

    /* ===== 配置读写 ===== */

    @Test
    void 默认倍率_缺省回落1666667_显式值生效_坏值回落_查询带平台租户() {
        assertThat(store.defaultMultiplier()).isEqualByComparingTo("1.666667");

        putConfig(PricingConfigStore.STANDARD_KEY, "1.8");
        assertThat(store.defaultMultiplier()).isEqualByComparingTo("1.8");

        putConfig(PricingConfigStore.STANDARD_KEY, "0.5");
        assertThat(store.defaultMultiplier()).isEqualByComparingTo("1.666667");
    }

    @Test
    void 配置读取显式带tenant000000与configKey() {
        putConfig(PricingConfigStore.STANDARD_KEY, "1.75");
        List<Wrapper<SysConfig>> captured = new ArrayList<>();
        when(sysConfigMapper.selectOne(any())).thenAnswer(inv -> {
            Wrapper<SysConfig> w = inv.getArgument(0);
            captured.add(w);
            return configTable.get(paramStarting(w, "ai.credit."));
        });
        store.getConfigValue(PricingConfigStore.STANDARD_KEY);
        assertThat(captured).hasSize(1);
        assertThat(paramsContain(captured.get(0), "000000")).isTrue();
        assertThat(paramsContain(captured.get(0), PricingConfigStore.STANDARD_KEY)).isTrue();
    }

    @Test
    void 厂商与模型倍率_未配置继承返回null_配置返回数值_非法值回落null() {
        assertThat(store.providerMultiplier("ZHIPU")).isNull();
        assertThat(store.modelMultiplier("ZHIPU", "glm-5.3")).isNull();

        putConfig(PricingConfigStore.providerKey("ZHIPU"), "1.30");
        putConfig(PricingConfigStore.modelKey("ZHIPU", "glm-5.3"), "1.50");
        assertThat(store.providerMultiplier("zhipu")).isEqualByComparingTo("1.3");
        assertThat(store.modelMultiplier("ZHIPU", "glm-5.3")).isEqualByComparingTo("1.5");

        putConfig(PricingConfigStore.providerKey("QWEN"), "0.8");
        assertThat(store.providerMultiplier("QWEN")).isNull();
        putConfig(PricingConfigStore.modelKey("QWEN", "qwen-max"), "abc");
        assertThat(store.modelMultiplier("QWEN", "qwen-max")).isNull();
    }

    @Test
    void 成本读取_自定义优先参考价兜底_缺失返回null() {
        PricingCenterMath.CostValue reference = store.cost("ZHIPU", "glm-5.3");
        assertThat(reference).isNotNull();
        assertThat(reference.input()).isEqualByComparingTo("8.485636");
        assertThat(reference.cachedInput()).isEqualByComparingTo("2.121409");
        assertThat(reference.output()).isEqualByComparingTo("29.699726");

        putConfig(PricingConfigStore.costKey("ZHIPU", "glm-5.3"), "CNY|2|0.5|8");
        PricingCenterMath.CostValue custom = store.cost("ZHIPU", "glm-5.3");
        assertThat(custom.input()).isEqualByComparingTo("2");
        assertThat(custom.cachedInput()).isEqualByComparingTo("0.5");
        assertThat(custom.output()).isEqualByComparingTo("8");

        assertThat(store.cost("CUSTOM", "no-such-model")).isNull();
    }

    @Test
    void 参考价目录_13家278模型与样例值() {
        PricingConfigStore.PricingCatalog catalog = store.loadCatalog();
        assertThat(catalog.snapshotDate()).isEqualTo("2026-12-29");
        assertThat(catalog.currency()).isEqualTo("CNY");
        assertThat(catalog.providers()).hasSize(13);
        assertThat(catalog.modelCount()).isEqualTo(278);
        assertThat(catalog.provider("ZHIPU").label()).isEqualTo("智谱");
        PricingConfigStore.ModelEntry deepseek = catalog.model("DEEPSEEK", "deepseek-v4-flash");
        assertThat(deepseek.input()).isEqualByComparingTo("2.0");
        assertThat(deepseek.cachedInput()).isEqualByComparingTo("0.04");
        assertThat(deepseek.output()).isEqualByComparingTo("8.0");
        // 同一实例缓存
        assertThat(store.loadCatalog()).isSameAs(catalog);
    }

    /* ===== 总览 ===== */

    @Test
    void 总览_三层倍率与积分价_配置模型合并_套餐双利润与订阅人数_待生效预约() {
        putConfig(PricingConfigStore.providerKey("ZHIPU"), "1.3");
        putConfig(PricingConfigStore.modelKey("ZHIPU", "glm-5.3"), "1.5");
        putConfig(PricingConfigStore.costKey("CUSTOM", "my-model"), "CNY|4|1|10");
        putConfig(PricingConfigStore.pendingKeyFor("MODEL", "ZHIPU", "glm-5.2"),
            "1.4|2030-01-01T10:00:00+08:00|活动调价");

        tenantConfigs.add(config(1L, "t1", "ZHIPU", "glm-5.3", null, null, null, null));
        tenantConfigs.add(config(2L, "t1", "CUSTOM", "my-model", null, null, null, null));

        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("200"), 5000, 4, 20000L, "1"));
        plans.add(plan(2L, "LITE", "旧轻量版", new BigDecimal("40"), 1000, 12, null, "0"));
        Date future = new Date(System.currentTimeMillis() + 86_400_000L);
        subscriptions.add(sub("t1", "PRO", "1", future));
        subscriptions.add(sub("t2", "PRO", "1", future));
        subscriptions.add(sub("t3", "PRO", "1", new Date(System.currentTimeMillis() - 86_400_000L)));
        subscriptions.add(sub("t4", "PRO", "0", future));

        PricingCenterOverviewVo vo = store.overview("t1", true);

        assertThat(vo.getSnapshotDate()).isEqualTo("2026-12-29");
        assertThat(vo.getReferenceModelCount()).isEqualTo(278);
        assertThat(vo.getDefaultMultiplier()).isEqualByComparingTo("1.666667");
        assertThat(vo.getGrossMargin()).isEqualByComparingTo("0.4");
        assertThat(vo.getMinEffectiveMultiplier()).isEqualByComparingTo("1.3");
        assertThat(vo.getMinMultiplierFallback()).isFalse();
        assertThat(vo.getMinMultiplierHint()).contains("ZHIPU");

        ProviderPricingVo zhipu = vo.getProviders().stream()
            .filter(p -> "ZHIPU".equals(p.getProvider())).findFirst().orElseThrow();
        assertThat(zhipu.getLabel()).isEqualTo("智谱");
        assertThat(zhipu.getProviderMultiplier()).isEqualByComparingTo("1.3");
        assertThat(zhipu.getEffectiveProviderMultiplier()).isEqualByComparingTo("1.3");
        ModelPricingVo glm53 = zhipu.getModels().stream()
            .filter(m -> "glm-5.3".equals(m.getModelName())).findFirst().orElseThrow();
        assertThat(glm53.getConfigured()).isTrue();
        assertThat(glm53.getCostSource()).isEqualTo("REFERENCE");
        assertThat(glm53.getModelMultiplier()).isEqualByComparingTo("1.5");
        assertThat(glm53.getEffectiveMultiplier()).isEqualByComparingTo("1.5");
        assertThat(glm53.getEffectiveFrom()).isEqualTo("MODEL");
        long expectedIn = PricingCenterMath.creditRate(new BigDecimal("8.485636"), new BigDecimal("1.5"));
        long expectedOut = PricingCenterMath.creditRate(new BigDecimal("29.699726"), new BigDecimal("1.5"));
        assertThat(glm53.getCreditPrice().getInput()).isEqualTo(expectedIn);
        assertThat(glm53.getCreditPrice().getOutput()).isEqualTo(expectedOut);
        assertThat(glm53.getCreditPrice().getRoundCredits()).isGreaterThan(0L);

        ModelPricingVo glm52 = zhipu.getModels().stream()
            .filter(m -> "glm-5.2".equals(m.getModelName())).findFirst().orElseThrow();
        assertThat(glm52.getConfigured()).isFalse();
        assertThat(glm52.getModelMultiplier()).isNull();
        assertThat(glm52.getEffectiveMultiplier()).isEqualByComparingTo("1.3");
        assertThat(glm52.getEffectiveFrom()).isEqualTo("PROVIDER");

        ProviderPricingVo custom = vo.getProviders().stream()
            .filter(p -> "CUSTOM".equals(p.getProvider())).findFirst().orElseThrow();
        assertThat(custom.getModels()).hasSize(1);
        ModelPricingVo myModel = custom.getModels().get(0);
        assertThat(myModel.getConfigured()).isTrue();
        assertThat(myModel.getCostSource()).isEqualTo("CUSTOM");
        assertThat(myModel.getCost().getInput()).isEqualByComparingTo("4");
        assertThat(myModel.getEffectiveMultiplier()).isEqualByComparingTo("1.666667");

        PlanProfitVo pro = vo.getPlans().stream().filter(p -> "PRO".equals(p.getPlanCode())).findFirst().orElseThrow();
        PricingCenterMath.PackageMetrics expected = PricingCenterMath.packageMetrics(
            new BigDecimal("200"), 20000L, new BigDecimal("1.666667"), new BigDecimal("1.3"));
        assertThat(pro.getDiscount()).isEqualByComparingTo(expected.discount());
        assertThat(pro.getReferenceProfit()).isEqualByComparingTo(expected.referenceProfit());
        assertThat(pro.getFloorProfit()).isEqualByComparingTo(expected.floorProfit());
        assertThat(pro.getProfitLevel()).isEqualTo(expected.profitLevel());
        assertThat(pro.getBlocking()).isFalse();
        assertThat(pro.getActiveSubscribers()).isEqualTo(2L);
        PlanProfitVo lite = vo.getPlans().stream().filter(p -> "LITE".equals(p.getPlanCode())).findFirst().orElseThrow();
        assertThat(lite.getTotalCredits()).isEqualTo(12000L);
        assertThat(lite.getActiveSubscribers()).isEqualTo(0L);
        assertThat(lite.getBlocking()).isFalse();

        assertThat(vo.getPendingChanges()).hasSize(1);
        PendingChangeVo pending = vo.getPendingChanges().get(0);
        assertThat(pending.getScope()).isEqualTo("MODEL");
        assertThat(pending.getProvider()).isEqualTo("ZHIPU");
        assertThat(pending.getModelName()).isEqualTo("glm-5.2");
        assertThat(pending.getNewMultiplier()).isEqualByComparingTo("1.4");
        assertThat(pending.getEffectiveAt()).isEqualTo("2030-01-01T10:00:00+08:00");
        assertThat(pending.getReason()).isEqualTo("活动调价");
    }

    @Test
    void minM_免费成本不参与_全免费回退默认K并标记fallback() {
        ProviderPricingVo provider = new ProviderPricingVo();
        provider.setProvider("ZHIPU");
        ModelPricingVo free = new ModelPricingVo();
        free.setProvider("ZHIPU");
        free.setModelName("free-model");
        free.setEffectiveMultiplier(new BigDecimal("1.2"));
        CostVo zeroCost = new CostVo();
        zeroCost.setInput(BigDecimal.ZERO);
        zeroCost.setCachedInput(BigDecimal.ZERO);
        zeroCost.setOutput(BigDecimal.ZERO);
        free.setCost(zeroCost);
        provider.getModels().add(free);

        PricingConfigStore.MinResult min = store.computeMin(List.of(provider), new BigDecimal("1.666667"));
        assertThat(min.fallback()).isTrue();
        assertThat(min.minMultiplier()).isEqualByComparingTo("1.666667");
        assertThat(min.maxMultiplier()).isEqualByComparingTo("1.666667");
        assertThat(min.hint()).contains("无正成本模型");

        ModelPricingVo paid = new ModelPricingVo();
        paid.setProvider("ZHIPU");
        paid.setModelName("glm-5.3");
        paid.setEffectiveMultiplier(new BigDecimal("1.5"));
        CostVo paidCost = new CostVo();
        paidCost.setInput(new BigDecimal("8.48"));
        paidCost.setCachedInput(new BigDecimal("2.12"));
        paidCost.setOutput(new BigDecimal("29.69"));
        paid.setCost(paidCost);
        provider.getModels().add(paid);
        PricingConfigStore.MinResult min2 = store.computeMin(List.of(provider), new BigDecimal("1.666667"));
        assertThat(min2.fallback()).isFalse();
        assertThat(min2.minMultiplier()).isEqualByComparingTo("1.5");
        assertThat(min2.maxMultiplier()).isEqualByComparingTo("1.5");
        assertThat(min2.hint()).contains("glm-5.3");
    }

    /* ===== 预览 ===== */

    @Test
    void 预览_默认倍率下调_受影响模型与套餐旧新利润_minM变化与当前租户价差() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        tenantConfigs.add(config(11L, "t1", "DEEPSEEK", "deepseek-v4-flash", "TOKEN",
            new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100")));

        PricingChangePreviewVo preview = store.preview(
            change("DEFAULT", null, null, "1.5", null, null, "活动降价"), "t1");

        assertThat(preview.getBlocked()).isFalse();
        assertThat(preview.getRequiresLowMarginConfirm()).isTrue();
        assertThat(preview.getMinMultiplierOld()).isEqualByComparingTo("1.666667");
        assertThat(preview.getMinMultiplierNew()).isEqualByComparingTo("1.5");
        assertThat(preview.getAffectedModels()).isNotEmpty();
        AffectedModelVo deepseek = preview.getAffectedModels().stream()
            .filter(m -> "deepseek-v4-flash".equals(m.getModelName())).findFirst().orElseThrow();
        assertThat(deepseek.getOldEffectiveMultiplier()).isEqualByComparingTo("1.666667");
        assertThat(deepseek.getNewEffectiveMultiplier()).isEqualByComparingTo("1.5");
        assertThat(deepseek.getNewCreditPrice().getInput())
            .isEqualTo(PricingCenterMath.creditRate(new BigDecimal("2.0"), new BigDecimal("1.5")));

        assertThat(preview.getPlanImpacts()).hasSize(1);
        assertThat(preview.getPlanImpacts().get(0).getPlanCode()).isEqualTo("PRO");
        assertThat(preview.getPlanImpacts().get(0).getOldProfitLevel()).isEqualTo("GREEN");
        assertThat(preview.getPlanImpacts().get(0).getNewProfitLevel()).isEqualTo("YELLOW");
        assertThat(preview.getPlanImpacts().get(0).getNewBlocking()).isFalse();

        assertThat(preview.getCurrentTenantPriceDiff()).hasSize(1);
        TenantPriceDiffVo diff = preview.getCurrentTenantPriceDiff().get(0);
        assertThat(diff.getConfigId()).isEqualTo(11L);
        assertThat(diff.getChanged()).isTrue();
        assertThat(diff.getNewMode()).isEqualTo("TOKEN");
        assertThat(diff.getNewInput()).isEqualTo(BigDecimal.valueOf(
            PricingCenterMath.creditRate(new BigDecimal("2.0"), new BigDecimal("1.5"))));
    }

    @Test
    void 预览_默认倍率下调过量_在售套餐保底为负_拦截并列套餐名() {
        plans.add(plan(1L, "PRO", "标准版", new BigDecimal("150"), 5000, 4, 20000L, "1"));
        PricingChangePreviewVo preview = store.preview(
            change("DEFAULT", null, null, "1.2", null, null, "降价"), "t1");
        assertThat(preview.getBlocked()).isTrue();
        assertThat(preview.getRequiresLowMarginConfirm()).isFalse();
        assertThat(preview.getBlockedReasons()).anyMatch(r -> r.contains("标准版") && r.contains("低于 0"));
        assertThat(preview.getPlanImpacts().get(0).getNewBlocking()).isTrue();
        assertThat(preview.getPlanImpacts().get(0).getNewProfitLevel()).isEqualTo("RED");
    }

    @Test
    void 预览_模型倍率只影响该模型_厂商覆盖不波及模型覆盖() {
        putConfig(PricingConfigStore.providerKey("ZHIPU"), "1.3");
        putConfig(PricingConfigStore.modelKey("ZHIPU", "glm-5.3"), "1.5");

        PricingChangePreviewVo modelPreview = store.preview(
            change("MODEL", "ZHIPU", "glm-5.3", "1.6", null, null, "单模型调价"), "t1");
        assertThat(modelPreview.getAffectedModels()).hasSize(1);
        assertThat(modelPreview.getAffectedModels().get(0).getModelName()).isEqualTo("glm-5.3");
        assertThat(modelPreview.getAffectedModels().get(0).getOldEffectiveMultiplier())
            .isEqualByComparingTo("1.5");
        assertThat(modelPreview.getAffectedModels().get(0).getNewEffectiveMultiplier())
            .isEqualByComparingTo("1.6");
        assertThat(modelPreview.getMinMultiplierOld()).isEqualByComparingTo("1.3");
        assertThat(modelPreview.getMinMultiplierNew()).isEqualByComparingTo("1.3");

        PricingChangePreviewVo providerPreview = store.preview(
            change("PROVIDER", "ZHIPU", null, "1.4", null, null, "厂商调价"), "t1");
        assertThat(providerPreview.getAffectedModels())
            .isNotEmpty()
            .noneMatch(m -> "glm-5.3".equals(m.getModelName()));
        assertThat(providerPreview.getMinMultiplierOld()).isEqualByComparingTo("1.3");
        assertThat(providerPreview.getMinMultiplierNew()).isEqualByComparingTo("1.4");
    }

    @Test
    void 预览_改成本价_积分价变化与当前租户价差() {
        tenantConfigs.add(config(11L, "t1", "ZHIPU", "glm-5.3", "TOKEN",
            new BigDecimal("1103"), new BigDecimal("276"), new BigDecimal("3861")));
        PricingChangePreviewVo preview = store.preview(
            change("COST", "ZHIPU", "glm-5.3", null, cost("4", "1", "8"), null, "成本下调"), "t1");
        assertThat(preview.getBlocked()).isFalse();
        assertThat(preview.getAffectedModels()).hasSize(1);
        assertThat(preview.getAffectedModels().get(0).getNewCreditPrice().getInput())
            .isEqualTo(PricingCenterMath.creditRate(new BigDecimal("4"), new BigDecimal("1.666667")));
        assertThat(preview.getAffectedModels().get(0).getNewCreditPrice().getOutput())
            .isEqualTo(PricingCenterMath.creditRate(new BigDecimal("8"), new BigDecimal("1.666667")));
        assertThat(preview.getCurrentTenantPriceDiff()).hasSize(1);
        TenantPriceDiffVo diff = preview.getCurrentTenantPriceDiff().get(0);
        assertThat(diff.getOldInput()).isEqualByComparingTo("1103");
        assertThat(diff.getNewInput()).isEqualByComparingTo(BigDecimal.valueOf(
            PricingCenterMath.creditRate(new BigDecimal("4"), new BigDecimal("1.666667"))));
        assertThat(diff.getChanged()).isTrue();
    }

    @Test
    void 预览_预约冲突提示_同范围已有pending() {
        putConfig(PricingConfigStore.pendingKeyFor("DEFAULT", null, null),
            "1.8|2030-01-01T10:00:00+08:00|旧预约");
        PricingChangePreviewVo preview = store.preview(
            change("DEFAULT", null, null, "1.9", null, null, "新预约"), "t1");
        assertThat(preview.getPendingConflict()).contains("已有预约变更").contains("2030-01-01T10:00:00+08:00");
    }

    @Test
    void 校验_倍率小于1_成本负数_原因空_生效时间非法或过去() {
        PricingConfigStore.ValidationResult r1 = store.validate(
            change("DEFAULT", null, null, "0.9", null, null, "原因"), true);
        assertThat(r1.valid()).isFalse();
        assertThat(r1.errors()).anyMatch(e -> e.contains("倍率必须大于等于 1"));

        PricingConfigStore.ValidationResult r2 = store.validate(
            change("COST", "ZHIPU", "glm-5.3", null, cost("-1", null, "8"), null, "原因"), true);
        assertThat(r2.valid()).isFalse();
        assertThat(r2.errors()).anyMatch(e -> e.contains("成本价不能为负数"));

        PricingConfigStore.ValidationResult r3 = store.validate(
            change("DEFAULT", null, null, "1.5", null, null, "  "), true);
        assertThat(r3.valid()).isFalse();
        assertThat(r3.errors()).anyMatch(e -> e.contains("变更原因不能为空"));

        PricingConfigStore.ValidationResult r4 = store.validate(
            change("DEFAULT", null, null, "1.5", null, "2026/12/31 10:00", "原因"), true);
        assertThat(r4.valid()).isFalse();
        assertThat(r4.errors()).anyMatch(e -> e.contains("生效时间格式非法"));

        PricingConfigStore.ValidationResult r5 = store.validate(
            change("DEFAULT", null, null, "1.5", null, "2020-01-01T10:00:00+08:00", "原因"), true);
        assertThat(r5.valid()).isFalse();
        assertThat(r5.errors()).anyMatch(e -> e.contains("必须晚于当前时间"));

        String future = PricingConfigStore.formatEffectiveAt(
            Instant.now().plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.MINUTES));
        PricingConfigStore.ValidationResult ok = store.validate(
            change("DEFAULT", null, null, "1.5", null, future, "原因"), true);
        assertThat(ok.valid()).isTrue();
        assertThat(ok.change().effectiveAtIso()).endsWith("+08:00");
    }

    @Test
    void 新显式积分价_成本全0为FREE_缺成本missing_正常TOKEN整数积分率() {
        putConfig(PricingConfigStore.costKey("ZHIPU", "free-model"), "CNY|0|0|0");
        PricingConfigStore.Snapshot snap = store.snapshot();

        PricingConfigStore.NewPrice free = store.computeNewPrice(snap, "ZHIPU", "free-model");
        assertThat(free.missing()).isFalse();
        assertThat(free.mode()).isEqualTo("FREE");
        assertThat(free.input()).isEqualByComparingTo("0");
        assertThat(free.output()).isEqualByComparingTo("0");

        PricingConfigStore.NewPrice missing = store.computeNewPrice(snap, "CUSTOM", "no-such-model");
        assertThat(missing.missing()).isTrue();

        PricingConfigStore.NewPrice normal = store.computeNewPrice(snap, "ZHIPU", "glm-5.3");
        assertThat(normal.missing()).isFalse();
        assertThat(normal.mode()).isEqualTo("TOKEN");
        long expectedIn = PricingCenterMath.creditRate(new BigDecimal("8.485636"), new BigDecimal("1.666667"));
        assertThat(normal.input()).isEqualByComparingTo(BigDecimal.valueOf(expectedIn));
    }

    @Test
    void 违规输入null不影响健壮性() {
        // validate(null) 返回校验失败结果而非抛异常
        PricingConfigStore.ValidationResult nullResult = store.validate(null, true);
        assertThat(nullResult).isNotNull();
        assertThat(nullResult.valid()).isFalse();
        PricingChangePreviewVo preview = store.preview(null, "t1");
        assertThat(preview.getBlocked()).isTrue();
        assertThat(preview.getBlockedReasons()).isNotEmpty();
    }

    @Test
    void 清空继承_厂商与模型传null有效_默认倍率不可清空_预览回退上一层并解析预约展示() {
        putConfig("ai.credit.provider-multiplier.ZHIPU", "1.3");
        putConfig("ai.credit.model-multiplier.ZHIPU.glm-5.3", "1.5");

        PricingConfigStore.ValidationResult vrModel = store.validate(
            change("MODEL", "ZHIPU", "glm-5.3", null, null, null, "恢复继承"), true);
        assertThat(vrModel.valid()).isTrue();
        assertThat(vrModel.change().clear()).isTrue();
        PricingConfigStore.ValidationResult vrProvider = store.validate(
            change("PROVIDER", "ZHIPU", null, null, null, null, "恢复继承"), true);
        assertThat(vrProvider.valid()).isTrue();
        assertThat(vrProvider.change().clear()).isTrue();
        PricingConfigStore.ValidationResult vrDefault = store.validate(
            change("DEFAULT", null, null, null, null, null, "清空"), true);
        assertThat(vrDefault.valid()).isFalse();
        assertThat(vrDefault.errors()).anyMatch(e -> e.contains("默认倍率不能为空"));

        // 清空模型倍率 → 回到厂商 1.3
        PricingChangePreviewVo p1 = store.preview(
            change("MODEL", "ZHIPU", "glm-5.3", null, null, null, "恢复继承"), "t1");
        assertThat(p1.getBlocked()).isFalse();
        assertThat(p1.getAffectedModels()).anyMatch(m -> "glm-5.3".equals(m.getModelName())
            && m.getNewEffectiveMultiplier().compareTo(new BigDecimal("1.3")) == 0);
        // 清空厂商倍率 → 未覆盖的 ZHIPU 模型回到默认 1.666667，glm-5.3 仍由模型层 1.5 覆盖
        PricingChangePreviewVo p2 = store.preview(
            change("PROVIDER", "ZHIPU", null, null, null, null, "恢复继承"), "t1");
        assertThat(p2.getBlocked()).isFalse();
        // 最低生效倍率仍取模型层 1.5；其余继承模型回到默认 1.666667
        assertThat(p2.getMinMultiplierNew()).isEqualByComparingTo("1.5");
        // glm-5.3 仍由模型层 1.5 覆盖，生效倍率没变不进入受影响列表；其余模型回默认值
        assertThat(p2.getAffectedModels()).noneMatch(m -> "glm-5.3".equals(m.getModelName()));
        assertThat(p2.getAffectedModels()).anyMatch(m -> !"glm-5.3".equals(m.getModelName())
            && m.getNewEffectiveMultiplier().compareTo(new BigDecimal("1.666667")) == 0);

        // 预约串 CLEAR 展示为「恢复继承」，newMultiplier 为 null（继承）
        putConfig(PricingConfigStore.pendingKeyFor("PROVIDER", "ZHIPU", null),
            PricingCenterMath.formatPending(PricingConfigStore.CLEAR_VALUE, "2030-01-01T10:00:00+08:00", "清空"));
        List<PendingChangeVo> pending = store.listPending(store.snapshot());
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).getNewValue()).isEqualTo("恢复继承");
        assertThat(pending.get(0).getNewMultiplier()).isNull();
    }

    /* ===== D06 预览与发布共用跳过判定 ===== */

    @Test
    void D06_预览当前租户价差跳过手工按次与正成本显式免费() {
        tenantConfigs.add(config(21L, "t1", "ZHIPU", "glm-5.3", "PER_CALL", new BigDecimal("12"), null, null));
        tenantConfigs.add(config(22L, "t1", "DEEPSEEK", "deepseek-v4-flash", "FREE",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        tenantConfigs.add(config(23L, "t1", "ZHIPU", "glm-5.2", "TOKEN",
            new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("100")));

        PricingChangePreviewVo preview = store.preview(
            change("DEFAULT", null, null, "1.5", null, null, "降价"), "t1");

        assertThat(preview.getBlocked()).isFalse();
        assertThat(preview.getCurrentTenantPriceDiff()).hasSize(1);
        TenantPriceDiffVo diff = preview.getCurrentTenantPriceDiff().get(0);
        assertThat(diff.getModelName()).isEqualTo("glm-5.2");
        assertThat(diff.getChanged()).isTrue();

        PricingConfigStore.Snapshot snap = store.snapshot();
        assertThat(PricingConfigStore.isManualPricingOverride(
            tenantConfigs.get(0), snap, "ZHIPU", "glm-5.3")).isTrue();
        assertThat(PricingConfigStore.isManualPricingOverride(
            tenantConfigs.get(1), snap, "DEEPSEEK", "deepseek-v4-flash")).isTrue();
        assertThat(PricingConfigStore.isManualPricingOverride(
            tenantConfigs.get(2), snap, "ZHIPU", "glm-5.2")).isFalse();
    }

    /* ===== D10 / D11 边界校验 ===== */

    @Test
    void D10_校验_成本上界与积分价溢出与超长键_均拒绝() {
        PricingConfigStore.ValidationResult over = store.validate(
            change("COST", "ZHIPU", "glm-5.3", null, cost("1000001", null, "8"), null, "原因"), true);
        assertThat(over.valid()).isFalse();
        assertThat(over.errors()).anyMatch(e -> e.contains("1000000"));

        PricingConfigStore.ValidationResult edge = store.validate(
            change("COST", "ZHIPU", "glm-5.3", null, cost("1000000", null, "1000000"), null, "原因"), true);
        assertThat(edge.valid()).isTrue();

        String overlongModel = "m".repeat(81); // ai.credit.cost.(15) + ZHIPU(5) + .(1) + 81 = 102
        PricingConfigStore.ValidationResult longKey = store.validate(
            change("COST", "ZHIPU", overlongModel, null, cost("1", null, "1"), null, "原因"), true);
        assertThat(longKey.valid()).isFalse();
        assertThat(longKey.errors()).anyMatch(e -> e.contains("配置键长度不能超过 100"));

        String exactModel = "m".repeat(79); // 15 + 5 + 1 + 79 = 100
        PricingConfigStore.ValidationResult exactKey = store.validate(
            change("COST", "ZHIPU", exactModel, null, cost("1", null, "1"), null, "原因"), true);
        assertThat(exactKey.valid()).isTrue();

        // 预约保存实际写入 baseKey + ".pending"（+8）：基础键 93-100 时立即保存合法，预约保存必须在校验阶段就被拒
        String future = Instant.now().plus(1, ChronoUnit.DAYS).toString();
        String schedTooLongModel = "m".repeat(74); // 21 + 74 = 95；+8 = 103 > 100
        PricingConfigStore.ValidationResult schedTooLong = store.validate(
            change("COST", "ZHIPU", schedTooLongModel, null, cost("1", null, "1"), future, "原因"), true);
        assertThat(schedTooLong.valid()).isFalse();
        assertThat(schedTooLong.errors()).anyMatch(e -> e.contains("预约配置键"));
        PricingConfigStore.ValidationResult immediateSameKey = store.validate(
            change("COST", "ZHIPU", schedTooLongModel, null, cost("1", null, "1"), null, "原因"), true);
        assertThat(immediateSameKey.valid()).isTrue();
        String schedOkModel = "m".repeat(71); // 21 + 71 = 92；+8 = 100
        PricingConfigStore.ValidationResult schedOk = store.validate(
            change("COST", "ZHIPU", schedOkModel, null, cost("1", null, "1"), future, "原因"), true);
        assertThat(schedOk.valid()).isTrue();

        // 积分价溢出前置判定：乘法结果超 long 或为负即视为溢出
        assertThat(PricingConfigStore.creditRateOverflows(
            new BigDecimal("9000000000000000000"), new BigDecimal("1.666667"))).isTrue();
        assertThat(PricingConfigStore.creditRateOverflows(
            new BigDecimal("4"), new BigDecimal("1.666667"))).isFalse();
        assertThat(PricingConfigStore.creditRateOverflows(
            new BigDecimal("-1"), new BigDecimal("1"))).isTrue();
    }

    @Test
    void D10_存量异常极大成本_计算积分价抛可读异常不静默回绕() {
        putConfig(PricingConfigStore.costKey("ZHIPU", "huge-model"),
            "CNY|9000000000000000000|9000000000000000000|9000000000000000000");
        PricingConfigStore.Snapshot snap = store.snapshot();
        assertThatThrownBy(() -> store.computeNewPrice(snap, "ZHIPU", "huge-model"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("积分价溢出");
    }

    @Test
    void D10_存量异常极大成本_读视图buildModelVo不500且积分价置空() {
        putConfig(PricingConfigStore.costKey("ZHIPU", "huge-model"),
            "CNY|9000000000000000000|9000000000000000000|9000000000000000000");
        PricingConfigStore.Snapshot snap = store.snapshot();
        ModelPricingVo vo = store.buildModelVo(snap, "ZHIPU", "huge-model", null, true);
        assertThat(vo.getCost()).isNotNull();
        assertThat(vo.getCreditPrice()).isNull();
    }

    @Test
    void D10_配置写入_键超长抛可读400不落库() {
        String key = PricingConfigStore.costKey("ZHIPU", "m".repeat(81));
        assertThatThrownBy(() -> store.upsertConfig(key, "CNY|1|1|1", "name", "r"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThat(configTable).isEmpty();
    }

    @Test
    void D11_校验_模型名与厂商名以pending结尾_明确拒绝() {
        PricingConfigStore.ValidationResult pendingModel = store.validate(
            change("COST", "ZHIPU", "glm-5.3.pending", null, cost("1", null, "1"), null, "原因"), true);
        assertThat(pendingModel.valid()).isFalse();
        assertThat(pendingModel.errors()).anyMatch(e -> e.contains(".pending"));

        PricingConfigStore.ValidationResult pendingProvider = store.validate(
            change("PROVIDER", "ZHIPU.pending", null, "1.5", null, null, "原因"), true);
        assertThat(pendingProvider.valid()).isFalse();
        assertThat(pendingProvider.errors()).anyMatch(e -> e.contains(".pending"));
    }
}
