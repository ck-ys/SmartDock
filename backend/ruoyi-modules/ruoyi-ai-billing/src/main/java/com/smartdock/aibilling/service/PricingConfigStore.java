package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.aibilling.domain.bo.PricingChangeBo;
import com.smartdock.aibilling.domain.vo.AffectedModelVo;
import com.smartdock.aibilling.domain.vo.CostVo;
import com.smartdock.aibilling.domain.vo.CreditPriceVo;
import com.smartdock.aibilling.domain.vo.ModelPricingVo;
import com.smartdock.aibilling.domain.vo.PendingChangeVo;
import com.smartdock.aibilling.domain.vo.PlanImpactVo;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.domain.vo.PriceNoteVo;
import com.smartdock.aibilling.domain.vo.PricingCenterOverviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangePreviewVo;
import com.smartdock.aibilling.domain.vo.ProviderPricingVo;
import com.smartdock.aibilling.domain.vo.TenantPriceDiffVo;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.aibilling.support.PricingCenterMath;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.enums.AiProvider;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiCreditPlanMapper;
import com.smartdock.mapper.AiCreditSubscriptionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.mapper.SysConfigMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 定价中心配置存储与计算（2026-12-30 定价中心计划 §3.1 / §4.2 / §4.3 / §4.5）。
 *
 * <p>所有平台定价键落在 sys_config 的平台行（tenant_id='000000'），读写一律
 * {@link TenantHelper#ignore} + 显式 tenant_id/config_key，绝不走 selectConfigByKey 缓存
 * （ignore 上下文会跨租户串读）。三层倍率只取一层（模型 &gt; 厂商 &gt; 默认，绝不相乘），
 * 纯算术全部委托 {@link PricingCenterMath}。</p>
 *
 * <p>本类不依赖 {@code IAiCreditService}，避免与 AiCreditServiceImpl 循环依赖。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PricingConfigStore {

    /** 平台默认租户编号（平台级 sys_config 行所在租户） */
    public static final String PLATFORM_TENANT_ID = "000000";

    /** 默认倍率 K 键 */
    public static final String STANDARD_KEY = "ai.credit.standard-multiplier";
    /** 厂商倍率键前缀：ai.credit.provider-multiplier.{PROVIDER} */
    public static final String PROVIDER_PREFIX = "ai.credit.provider-multiplier.";
    /** 模型倍率键前缀：ai.credit.model-multiplier.{PROVIDER}.{MODEL} */
    public static final String MODEL_PREFIX = "ai.credit.model-multiplier.";
    /** 成本价键前缀：ai.credit.cost.{PROVIDER}.{MODEL} */
    public static final String COST_PREFIX = "ai.credit.cost.";
    /** 预约后缀：...pending */
    public static final String PENDING_SUFFIX = ".pending";

    public static final String SCOPE_DEFAULT = "DEFAULT";
    public static final String SCOPE_PROVIDER = "PROVIDER";
    public static final String SCOPE_MODEL = "MODEL";
    public static final String SCOPE_COST = "COST";
    /** 2026-12-30 深审 P2-6：倍率上界（防极大值导致积分率 long 溢出或写坏配置） */
    public static final BigDecimal MAX_MULTIPLIER = new BigDecimal("1000");
    /** D10：单值成本上界（元/百万 token），超过直接拒绝 */
    public static final BigDecimal MAX_COST = new BigDecimal("1000000");
    /** sys_config.config_key / config_name 上限均 varchar(100) */
    public static final int MAX_KEY_LENGTH = 100;
    /** 清空恢复继承在预约串里的占位值（厂商/模型倍率传 null 时使用） */
    public static final String CLEAR_VALUE = "CLEAR";

    public static final String COST_SOURCE_CUSTOM = "CUSTOM";
    public static final String COST_SOURCE_REFERENCE = "REFERENCE";
    public static final String COST_SOURCE_MISSING = "MISSING";

    private static final String AI_CREDIT_PREFIX = "ai.credit.";
    private static final BigDecimal YELLOW_FLOOR = new BigDecimal("0.20");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_CREDIT_RATE = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final String REFERENCE_RESOURCE = "pricing/reference-prices.json";
    private static final DateTimeFormatter GMT8_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final ZoneOffset GMT8 = ZoneOffset.ofHours(8);

    private static final ObjectMapper MAPPER = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final SysConfigMapper sysConfigMapper;
    private final AiConfigMapper aiConfigMapper;
    private final AiCreditPlanMapper planMapper;
    private final AiCreditSubscriptionMapper subscriptionMapper;

    private volatile PricingCatalog catalogCache;

    /* ================= 键名与判定 ================= */

    /** 是否定价中心配置键（默认/厂商/模型倍率、成本价，含 .pending 预约键） */
    public static boolean isPricingKey(String key) {
        if (key == null) {
            return false;
        }
        String k = key.trim();
        if (k.isEmpty()) {
            return false;
        }
        if (k.equals(STANDARD_KEY) || k.startsWith(STANDARD_KEY + ".")) {
            return true;
        }
        return k.startsWith(PROVIDER_PREFIX) || k.startsWith(MODEL_PREFIX) || k.startsWith(COST_PREFIX);
    }

    public static String providerKey(String provider) {
        String p = normalizeProvider(provider);
        return p == null ? null : PROVIDER_PREFIX + p;
    }

    public static String modelKey(String provider, String modelName) {
        String p = normalizeProvider(provider);
        String m = trimToNull(modelName);
        return p == null || m == null ? null : MODEL_PREFIX + p + "." + m;
    }

    public static String costKey(String provider, String modelName) {
        String p = normalizeProvider(provider);
        String m = trimToNull(modelName);
        return p == null || m == null ? null : COST_PREFIX + p + "." + m;
    }

    /** 按范围拼基础键（不含 .pending）；非法范围/缺字段返回 null */
    public static String keyFor(String scope, String provider, String modelName) {
        String s = normalizeScope(scope);
        if (s == null) {
            return null;
        }
        return switch (s) {
            case SCOPE_DEFAULT -> STANDARD_KEY;
            case SCOPE_PROVIDER -> providerKey(provider);
            case SCOPE_MODEL -> modelKey(provider, modelName);
            case SCOPE_COST -> costKey(provider, modelName);
            default -> null;
        };
    }

    public static String pendingKeyFor(String scope, String provider, String modelName) {
        String base = keyFor(scope, provider, modelName);
        return base == null ? null : base + PENDING_SUFFIX;
    }

    public static String normalizeScope(String scope) {
        if (scope == null) {
            return null;
        }
        String s = scope.trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case SCOPE_DEFAULT, SCOPE_PROVIDER, SCOPE_MODEL, SCOPE_COST -> s;
            default -> null;
        };
    }

    public static String normalizeProvider(String provider) {
        String p = trimToNull(provider);
        return p == null ? null : p.toUpperCase(Locale.ROOT);
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 大小写不敏感后缀判断（厂商名经 normalizeProvider 会转大写，.pending 判断不能区分大小写） */
    private static boolean endsWithIgnoreCase(String value, String suffix) {
        return value != null && suffix != null && value.length() >= suffix.length()
            && value.regionMatches(true, value.length() - suffix.length(), suffix, 0, suffix.length());
    }

    /** 默认 K（配置缺省/坏值时的兜底） */
    public static BigDecimal defaultK() {
        return new BigDecimal(PricingCenterMath.DEFAULT_MULTIPLIER);
    }

    /** 倍率存库格式：去尾零、toPlainString */
    public static String formatMultiplierValue(BigDecimal multiplier) {
        return PricingCenterMath.normalizeMultiplier(multiplier).toPlainString();
    }

    /**
     * 解析 config 里的倍率文本：空/非法/&lt;1 一律返回 null（=继承/回退），不抛异常。
     */
    public static BigDecimal parseMultiplierValue(String raw) {
        String v = trimToNull(raw);
        if (v == null) {
            return null;
        }
        try {
            return PricingCenterMath.normalizeMultiplier(new BigDecimal(v));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /* ================= sys_config 读写（平台行，显式 tenant_id） ================= */

    public String getConfigValue(String key) {
        SysConfig row = getConfig(key);
        return row == null ? null : row.getConfigValue();
    }

    SysConfig getConfig(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        return TenantHelper.ignore(() -> sysConfigMapper.selectOne(
            new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getTenantId, PLATFORM_TENANT_ID)
                .eq(SysConfig::getConfigKey, key)
                .last("limit 1")));
    }

    /** 平台租户下全部定价配置行（含 .pending） */
    public List<SysConfig> listPricingConfigs() {
        List<SysConfig> rows = TenantHelper.ignore(() -> sysConfigMapper.selectList(
            new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getTenantId, PLATFORM_TENANT_ID)
                .likeRight(SysConfig::getConfigKey, AI_CREDIT_PREFIX)));
        if (rows == null) {
            return List.of();
        }
        List<SysConfig> out = new ArrayList<>();
        for (SysConfig row : rows) {
            if (row != null && isPricingKey(row.getConfigKey())) {
                out.add(row);
            }
        }
        return out;
    }

    /** 定价配置原始键值表（key → value；同键取第一条） */
    public Map<String, String> loadRawConfigMap() {
        Map<String, String> out = new LinkedHashMap<>();
        for (SysConfig row : listPricingConfigs()) {
            String key = row.getConfigKey();
            if (key != null && !out.containsKey(key)) {
                out.put(key, row.getConfigValue());
            }
        }
        return out;
    }

    /** 同一预约键可重复保存同样内容，每次保存都分配新编号，避免旧扫描结果认错版本。 */
    private static LambdaQueryWrapper<SysConfig> pendingVersion(SysConfig expected) {
        return new LambdaQueryWrapper<SysConfig>()
            .eq(SysConfig::getTenantId, PLATFORM_TENANT_ID)
            .eq(SysConfig::getConfigKey, expected.getConfigKey())
            .eq(SysConfig::getConfigId, expected.getConfigId())
            .eq(SysConfig::getConfigValue, expected.getConfigValue());
    }

    /** 调用方在事务中领取，持有行锁至清理、留痕提交。配置被替换或取消则不能再套用。 */
    boolean lockPending(SysConfig expected) {
        return TenantHelper.ignore(() -> sysConfigMapper.selectOne(pendingVersion(expected).last("FOR UPDATE"))) != null;
    }

    boolean deletePending(SysConfig expected) {
        return TenantHelper.ignore(() -> sysConfigMapper.delete(pendingVersion(expected))) == 1;
    }

    /** 写/改平台配置行，返回是否覆盖已有记录。 */
    public boolean upsertConfig(String key, String value, String configName, String remark) {
        if (key == null || key.isBlank()) {
            throw new ServiceException("配置键不能为空", 400);
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new ServiceException("配置键长度不能超过 " + MAX_KEY_LENGTH + " 字符（当前 " + key.length() + "）", 400);
        }
        if (value != null && value.length() > 500) {
            throw new ServiceException("配置值长度不能超过 500 字符", 400);
        }
        boolean pending = key.endsWith(PENDING_SUFFIX);
        boolean replaced = pending && deleteConfig(key);
        SysConfig existing = pending ? null : getConfig(key);
        if (existing != null) {
            SysConfig patch = new SysConfig();
            patch.setConfigId(existing.getConfigId());
            patch.setConfigValue(value);
            if (TenantHelper.ignore(() -> sysConfigMapper.updateById(patch)) != 1) {
                throw new ServiceException("定价配置写入冲突，请刷新后重试", 409);
            }
            return true;
        }
        SysConfig row = new SysConfig();
        row.setConfigId(IdWorker.getId());
        row.setTenantId(PLATFORM_TENANT_ID);
        row.setConfigKey(key);
        row.setConfigValue(value);
        row.setConfigType("N");
        String name = configName == null || configName.isBlank() ? key : configName;
        row.setConfigName(name.length() > MAX_KEY_LENGTH ? name.substring(0, MAX_KEY_LENGTH) : name);
        row.setRemark(remark);
        if (TenantHelper.ignore(() -> sysConfigMapper.insert(row)) != 1) {
            throw new ServiceException("定价配置写入冲突，请刷新后重试", 409);
        }
        return replaced;
    }

    /** 删除平台配置行（显式 tenant_id='000000'）；返回是否删到行 */
    public boolean deleteConfig(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        Integer rows = TenantHelper.ignore(() -> sysConfigMapper.delete(
            new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getTenantId, PLATFORM_TENANT_ID)
                .eq(SysConfig::getConfigKey, key)));
        return rows != null && rows > 0;
    }

    /* ================= 单键读取 ================= */

    public BigDecimal defaultMultiplier() {
        return snapshot().defaultMultiplier();
    }

    /** 厂商倍率；null=继承默认 K */
    public BigDecimal providerMultiplier(String provider) {
        return snapshot().providerMultiplier(provider);
    }

    /** 模型倍率；null=继承厂商/默认 */
    public BigDecimal modelMultiplier(String provider, String modelName) {
        return snapshot().modelMultiplier(provider, modelName);
    }

    /** 模型成本（自定义优先，否则参考价；null=缺失） */
    public PricingCenterMath.CostValue cost(String provider, String modelName) {
        return snapshot().cost(provider, modelName);
    }

    /** 一次读库得到不可变快照（批量计算用，避免逐模型查库） */
    public Snapshot snapshot() {
        return new Snapshot(loadCatalog(), loadRawConfigMap());
    }

    /* ================= 参考价 JSON（classpath，Jackson 缓存） ================= */

    public PricingCatalog loadCatalog() {
        PricingCatalog cached = catalogCache;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (catalogCache != null) {
                return catalogCache;
            }
            PricingCatalog loaded = readCatalogFromClasspath();
            catalogCache = loaded;
            return loaded;
        }
    }

    private PricingCatalog readCatalogFromClasspath() {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(REFERENCE_RESOURCE)) {
            if (in == null) {
                log.warn("[PricingCenter] 缺少参考价资源 {}，按空目录处理", REFERENCE_RESOURCE);
                return PricingCatalog.empty();
            }
            return parseCatalog(in);
        } catch (Exception e) {
            log.error("[PricingCenter] 参考价资源 {} 解析失败，按空目录处理", REFERENCE_RESOURCE, e);
            return PricingCatalog.empty();
        }
    }

    /** 解析参考价 JSON 输入流（包内可见，便于单测直接喂小样本） */
    static PricingCatalog parseCatalog(InputStream in) throws IOException {
        JsonNode root = MAPPER.readTree(in);
        String snapshotDate = text(root, "snapshotDate");
        String currency = text(root, "currency");
        BigDecimal exchangeRate = decimalOrNull(root.get("exchangeRate"));
        Map<String, ProviderEntry> providers = new LinkedHashMap<>();
        JsonNode providersNode = root.get("providers");
        if (providersNode != null && providersNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> pit = providersNode.fields();
            while (pit.hasNext()) {
                Map.Entry<String, JsonNode> pe = pit.next();
                String providerCode = normalizeProvider(pe.getKey());
                if (providerCode == null) {
                    continue;
                }
                JsonNode pv = pe.getValue();
                Map<String, ModelEntry> models = new LinkedHashMap<>();
                JsonNode modelsNode = pv == null ? null : pv.get("models");
                if (modelsNode != null && modelsNode.isObject()) {
                    Iterator<Map.Entry<String, JsonNode>> mit = modelsNode.fields();
                    while (mit.hasNext()) {
                        Map.Entry<String, JsonNode> me = mit.next();
                        String modelName = trimToNull(me.getKey());
                        if (modelName == null) {
                            continue;
                        }
                        JsonNode mv = me.getValue();
                        if (mv == null) {
                            continue;
                        }
                        BigDecimal input = decimalOrNull(mv.get("input"));
                        BigDecimal output = decimalOrNull(mv.get("output"));
                        if (input == null || output == null) {
                            continue;
                        }
                        BigDecimal cachedInput = decimalOrNull(mv.get("cachedInput"));
                        if (cachedInput == null) {
                            cachedInput = input;
                        }
                        String displayName = text(mv, "name");
                        models.put(modelName, new ModelEntry(
                            displayName == null || displayName.isBlank() ? modelName : displayName,
                            input, cachedInput, output));
                    }
                }
                String label = pv == null ? null : text(pv, "label");
                String source = pv == null ? null : text(pv, "source");
                providers.put(providerCode, new ProviderEntry(source, label, models));
            }
        }
        return new PricingCatalog(snapshotDate, currency, exchangeRate, providers);
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static BigDecimal decimalOrNull(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual()) {
            String s = node.asText().trim();
            if (s.isEmpty()) {
                return null;
            }
            try {
                return new BigDecimal(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /* ================= 租户 ai_config 读取 ================= */

    /** 某租户未删除、model_name 非空的配置行（忽略租户拦截 + 显式 tenant_id） */
    public List<AiConfig> listTenantConfigs(String tenantId) {
        String tid = trimToNull(tenantId);
        if (tid == null) {
            return List.of();
        }
        List<AiConfig> rows = TenantHelper.ignore(() -> aiConfigMapper.selectList(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tid)
                .isNotNull(AiConfig::getModelName)
                .ne(AiConfig::getModelName, "")));
        return rows == null ? List.of() : rows;
    }

    /** 所有租户未删除、model_name 非空的 ai_config 行（重算用；忽略租户拦截） */
    public List<AiConfig> listAllConfigs() {
        List<AiConfig> rows = TenantHelper.ignore(() -> aiConfigMapper.selectList(
            new LambdaQueryWrapper<AiConfig>()
                .isNotNull(AiConfig::getModelName)
                .ne(AiConfig::getModelName, "")));
        return rows == null ? List.of() : rows;
    }

    /** 当前生效订阅（status=1 且 end_time > now；忽略租户拦截） */
    public List<AiCreditSubscription> listActiveSubscriptions() {
        List<AiCreditSubscription> rows = TenantHelper.ignore(() -> subscriptionMapper.selectList(
            new LambdaQueryWrapper<AiCreditSubscription>()
                .eq(AiCreditSubscription::getStatus, "1")
                .gt(AiCreditSubscription::getEndTime, new Date())));
        return rows == null ? List.of() : rows;
    }

    public AiCreditPlan findPlan(Long id) {
        if (id == null) {
            return null;
        }
        return TenantHelper.ignore(() -> planMapper.selectById(id));
    }

    /* ================= 视图组装 ================= */

    /** 合并参考价目录 + 指定租户已配置模型，组装厂商/模型定价视图 */
    public List<ProviderPricingVo> buildProviders(Snapshot snap, List<AiConfig> tenantConfigs) {
        Map<String, Set<String>> configured = new LinkedHashMap<>();
        if (tenantConfigs != null) {
            for (AiConfig c : tenantConfigs) {
                if (c == null) {
                    continue;
                }
                String p = normalizeProvider(c.getProvider());
                String m = trimToNull(c.getModelName());
                if (p == null || m == null) {
                    continue;
                }
                configured.computeIfAbsent(p, k -> new LinkedHashSet<>()).add(m);
            }
        }
        PricingCatalog catalog = snap.catalog();
        Map<String, ProviderPricingVo> out = new LinkedHashMap<>();
        for (Map.Entry<String, ProviderEntry> pe : catalog.providers().entrySet()) {
            String provider = pe.getKey();
            ProviderEntry entry = pe.getValue();
            ProviderPricingVo pvo = newProviderVo(snap, provider, entry.label());
            Set<String> configuredForProvider = configured.getOrDefault(provider, Set.of());
            for (Map.Entry<String, ModelEntry> me : entry.models().entrySet()) {
                String modelName = me.getKey();
                ModelEntry modelEntry = me.getValue();
                pvo.getModels().add(buildModelVo(snap, provider, modelName, modelEntry.name(),
                    configuredForProvider.contains(modelName)));
            }
            for (String modelName : configuredForProvider) {
                if (!entry.models().containsKey(modelName)) {
                    pvo.getModels().add(buildModelVo(snap, provider, modelName, modelName, true));
                }
            }
            out.put(provider, pvo);
        }
        List<String> extraProviders = new ArrayList<>();
        for (String p : configured.keySet()) {
            if (!out.containsKey(p)) {
                extraProviders.add(p);
            }
        }
        extraProviders.sort(String::compareTo);
        for (String provider : extraProviders) {
            ProviderPricingVo pvo = newProviderVo(snap, provider, null);
            List<String> models = new ArrayList<>(configured.getOrDefault(provider, Set.of()));
            models.sort(String::compareTo);
            for (String modelName : models) {
                pvo.getModels().add(buildModelVo(snap, provider, modelName, modelName, true));
            }
            out.put(provider, pvo);
        }
        return new ArrayList<>(out.values());
    }

    private ProviderPricingVo newProviderVo(Snapshot snap, String provider, String catalogLabel) {
        BigDecimal providerM = snap.providerMultiplier(provider);
        BigDecimal defaultK = snap.defaultMultiplier();
        ProviderPricingVo vo = new ProviderPricingVo();
        vo.setProvider(provider);
        vo.setLabel(catalogLabel == null || catalogLabel.isBlank() ? providerLabel(snap, provider) : catalogLabel);
        vo.setProviderMultiplier(providerM);
        vo.setEffectiveProviderMultiplier(providerM != null ? providerM : defaultK);
        return vo;
    }

    /** 组装单个模型定价视图（含成本来源/生效倍率/积分价） */
    public ModelPricingVo buildModelVo(Snapshot snap, String provider, String modelName,
                                       String displayName, boolean configured) {
        String p = normalizeProvider(provider);
        String m = trimToNull(modelName);
        ModelPricingVo vo = new ModelPricingVo();
        vo.setProvider(p);
        vo.setModelName(m);
        vo.setDisplayName(displayName == null || displayName.isBlank() ? m : displayName);
        vo.setConfigured(configured);
        if (p == null || m == null) {
            return vo;
        }
        PricingCenterMath.CostValue reference = snap.referenceCost(p, m);
        PricingCenterMath.CostValue custom = snap.customCost(p, m);
        PricingCenterMath.CostValue cost = custom != null ? custom : reference;
        vo.setReferenceCost(reference == null ? null : toCostVo(reference));
        vo.setCost(cost == null ? null : toCostVo(cost));
        vo.setCostSource(custom != null ? COST_SOURCE_CUSTOM
            : reference != null ? COST_SOURCE_REFERENCE : COST_SOURCE_MISSING);
        BigDecimal providerM = snap.providerMultiplier(p);
        BigDecimal modelM = snap.modelMultiplier(p, m);
        BigDecimal effective = PricingCenterMath.effectiveMultiplier(snap.defaultMultiplier(), providerM, modelM);
        vo.setModelMultiplier(modelM);
        vo.setEffectiveMultiplier(effective);
        vo.setEffectiveFrom(PricingCenterMath.effectiveSource(providerM, modelM));
        // 存量/极端成本 × 倍率超 long 时 safeCreditRate 抛 IllegalArgumentException：
        // 读路径（总览/价格说明/套餐评估）不因此 500，积分价置空并留告警，等待管理员修正成本或标记免费
        try {
            vo.setCreditPrice(cost == null ? null : creditPrice(cost, effective));
        } catch (IllegalArgumentException ex) {
            log.warn("[PricingStore] 模型 {} / {} 积分价计算溢出，读视图置空 err={}", p, m, ex.getMessage());
            vo.setCreditPrice(null);
        }
        return vo;
    }

    /** 积分价（整数积分/百万 token + 标准轮积分 20k/800） */
    public static CreditPriceVo creditPrice(PricingCenterMath.CostValue cost, BigDecimal multiplier) {
        if (cost == null || cost.input() == null || cost.output() == null) {
            return null;
        }
        BigDecimal cached = cost.cachedInput() != null ? cost.cachedInput() : cost.input();
        long in = safeCreditRate(cost.input(), multiplier);
        long cachedRate = safeCreditRate(cached, multiplier);
        long out = safeCreditRate(cost.output(), multiplier);
        CreditPriceVo vo = new CreditPriceVo();
        vo.setInput(in);
        vo.setCachedInput(cachedRate);
        vo.setOutput(out);
        BigDecimal rawRound = AiCreditPricing.rawRoundCredits(AiCreditPricing.MODE_TOKEN,
            BigDecimal.valueOf(in), BigDecimal.valueOf(cachedRate), BigDecimal.valueOf(out), null);
        vo.setRoundCredits(AiCreditPricing.finalCredits(rawRound));
        return vo;
    }

    /**
     * 全局最低/最高生效倍率（P1-5 回修：总览、预览、套餐保存/上下架与重算／套餐守门统一用全租户配置口径，
     * 避免只按当前租户算出的 minM 与守门/定时重算不一致）。
     */
    public MinResult globalMin(Snapshot snap) {
        Snapshot s = snap == null ? snapshot() : snap;
        return computeMin(buildProviders(s, listAllConfigs()), s.defaultMultiplier());
    }

    /** 最低/最高生效倍率（有正成本模型；无正成本回退默认 K） */
    public MinResult computeMin(List<ProviderPricingVo> providers, BigDecimal defaultK) {
        BigDecimal min = null;
        BigDecimal max = null;
        String minProvider = null;
        String minModel = null;
        if (providers != null) {
            for (ProviderPricingVo pvo : providers) {
                if (pvo == null || pvo.getModels() == null) {
                    continue;
                }
                for (ModelPricingVo mvo : pvo.getModels()) {
                    if (mvo == null || mvo.getCost() == null
                        || mvo.getEffectiveMultiplier() == null
                        || !isPositiveCost(mvo.getCost())) {
                        continue;
                    }
                    BigDecimal eff = mvo.getEffectiveMultiplier();
                    if (min == null || eff.compareTo(min) < 0) {
                        min = eff;
                        minProvider = mvo.getProvider();
                        minModel = mvo.getModelName();
                    }
                    if (max == null || eff.compareTo(max) > 0) {
                        max = eff;
                    }
                }
            }
        }
        if (min == null) {
            BigDecimal k = defaultK == null ? defaultK() : defaultK;
            return new MinResult(k, k, true, "无正成本模型，回退默认倍率 " + formatMultiplierValue(k));
        }
        return new MinResult(min, max, false, "来自 " + minProvider + "/" + minModel);
    }

    public static boolean isPositiveCost(CostVo cost) {
        if (cost == null) {
            return false;
        }
        return positive(cost.getInput()) || positive(cost.getOutput()) || positive(cost.getCachedInput());
    }

    private static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }

    public static boolean isZeroCost(PricingCenterMath.CostValue cost) {
        if (cost == null) {
            return false;
        }
        return zero(cost.input()) && zero(cost.output())
            && zero(cost.cachedInput() == null ? cost.input() : cost.cachedInput());
    }

    private static boolean zero(BigDecimal v) {
        return v == null || v.signum() == 0;
    }

    /** 默认倍率毛利 = 1 − 1/defaultK */
    public static BigDecimal grossMargin(BigDecimal defaultK) {
        if (defaultK == null || defaultK.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.ONE.subtract(BigDecimal.ONE.divide(defaultK, 6, RoundingMode.HALF_UP));
    }

    /** 在售/停售 SUBSCRIBE 套餐双利润（含停售行；kind=SUBSCRIBE 全部） */
    public List<PlanProfitVo> buildPlans(BigDecimal defaultK, BigDecimal minM, boolean includeSubscribers) {
        List<AiCreditPlan> plans = TenantHelper.ignore(() -> planMapper.selectList(
            new LambdaQueryWrapper<AiCreditPlan>()
                .eq(AiCreditPlan::getKind, "SUBSCRIBE")
                .orderByAsc(AiCreditPlan::getId)));
        Map<String, Long> subscribers = includeSubscribers ? activeSubscriberCounts() : null;
        List<PlanProfitVo> out = new ArrayList<>();
        if (plans == null) {
            return out;
        }
        for (AiCreditPlan plan : plans) {
            if (plan != null) {
                out.add(toPlanProfitVo(plan, defaultK, minM, subscribers));
            }
        }
        return out;
    }

    /** 按 plan_code 统计 status=1 且 end_time>now 的 distinct tenant_id */
    public Map<String, Long> activeSubscriberCounts() {
        Map<String, Set<String>> sets = new HashMap<>();
        for (AiCreditSubscription sub : listActiveSubscriptions()) {
            if (sub == null) {
                continue;
            }
            String code = trimToNull(sub.getPlanCode());
            String tenant = trimToNull(sub.getTenantId());
            if (code == null || tenant == null) {
                continue;
            }
            sets.computeIfAbsent(code, k -> new HashSet<>()).add(tenant);
        }
        Map<String, Long> out = new HashMap<>();
        for (Map.Entry<String, Set<String>> e : sets.entrySet()) {
            out.put(e.getKey(), (long) e.getValue().size());
        }
        return out;
    }

    public PlanProfitVo toPlanProfitVo(AiCreditPlan plan, BigDecimal defaultK, BigDecimal minM,
                                       Map<String, Long> subscribers) {
        PlanProfitVo vo = new PlanProfitVo();
        vo.setId(plan.getId());
        vo.setPlanCode(plan.getPlanCode());
        vo.setPlanName(plan.getPlanName());
        vo.setKind(plan.getKind());
        vo.setPriceYuan(plan.getPriceYuan());
        vo.setDurationWeeks(plan.getDurationWeeks());
        vo.setWeeklyCredits(plan.getWeeklyCredits());
        vo.setWindowCredits(plan.getWindowCredits());
        vo.setWindowHours(plan.getWindowHours());
        vo.setEnabled(plan.getEnabled());
        long total = resolveTotalCredits(plan);
        vo.setTotalCredits(total);
        PricingCenterMath.PackageMetrics metrics = PricingCenterMath.packageMetrics(
            plan.getPriceYuan(), total, defaultK, minM);
        vo.setDiscount(metrics.discount());
        vo.setKpStd(metrics.kpStd());
        vo.setReferenceProfit(metrics.referenceProfit());
        vo.setKpMin(metrics.kpMin());
        vo.setFloorProfit(metrics.floorProfit());
        vo.setProfitLevel(metrics.profitLevel());
        boolean enabledOn = "1".equals(plan.getEnabled());
        vo.setBlocking(enabledOn && "RED".equals(metrics.profitLevel()));
        if (subscribers != null) {
            vo.setActiveSubscribers(subscribers.getOrDefault(plan.getPlanCode(), 0L));
        }
        return vo;
    }

    /** 一份套餐当前双利润（用于 savePlan / changePlanStatus 返回；可覆盖 enabled 判断拦截） */
    public PlanProfitVo evaluatePlan(AiCreditPlan plan, String enabledOverride, String tenantId,
                                     boolean includeSubscribers) {
        Snapshot snap = snapshot();
        MinResult min = globalMin(snap);
        Map<String, Long> subscribers = includeSubscribers ? activeSubscriberCounts() : null;
        PlanProfitVo vo = toPlanProfitVo(plan, snap.defaultMultiplier(), min.minMultiplier(), subscribers);
        if (enabledOverride != null) {
            vo.setEnabled(enabledOverride);
            vo.setBlocking("1".equals(enabledOverride) && "RED".equals(vo.getProfitLevel()));
        }
        return vo;
    }

    public static long resolveTotalCredits(AiCreditPlan plan) {
        if (plan == null) {
            return 0L;
        }
        if (plan.getTotalCredits() != null && plan.getTotalCredits() > 0) {
            return plan.getTotalCredits();
        }
        long weekly = plan.getWeeklyCredits() == null ? 0L : plan.getWeeklyCredits();
        long weeks = plan.getDurationWeeks() == null || plan.getDurationWeeks() <= 0 ? 1L : plan.getDurationWeeks();
        return weekly * weeks;
    }

    /* ================= 总览 ================= */

    public PricingCenterOverviewVo overview(String tenantId, boolean includeSubscribers) {
        Snapshot snap = snapshot();
        List<AiConfig> tenantConfigs = listTenantConfigs(tenantId);
        List<ProviderPricingVo> providers = buildProviders(snap, tenantConfigs);
        MinResult min = globalMin(snap);
        BigDecimal defaultK = snap.defaultMultiplier();
        PricingCenterOverviewVo vo = new PricingCenterOverviewVo();
        vo.setSnapshotDate(snap.catalog().snapshotDate());
        vo.setReferenceModelCount(snap.catalog().modelCount());
        vo.setDefaultMultiplier(defaultK);
        vo.setGrossMargin(grossMargin(defaultK));
        vo.setMinEffectiveMultiplier(min.minMultiplier());
        vo.setMinMultiplierFallback(min.fallback());
        vo.setMinMultiplierHint(min.hint());
        vo.setCurrentTenantId(tenantId);
        vo.setPlatformAdmin(true);
        vo.setProviders(providers);
        vo.setPlans(buildPlans(defaultK, min.minMultiplier(), includeSubscribers));
        vo.setPendingChanges(listPending(snap));
        return vo;
    }

    /** 解析所有 .pending 键为待生效视图 */
    public List<PendingChangeVo> listPending(Snapshot snap) {
        List<PendingChangeVo> out = new ArrayList<>();
        for (Map.Entry<String, String> e : snap.raw().entrySet()) {
            String key = e.getKey();
            if (key == null || !key.endsWith(PENDING_SUFFIX) || !isPricingKey(key)) {
                continue;
            }
            String baseKey = key.substring(0, key.length() - PENDING_SUFFIX.length());
            KeyTarget target = resolveBaseKey(baseKey);
            String rawValue = e.getValue();
            if (target == null || rawValue == null || rawValue.isBlank()) {
                continue;
            }
            try {
                PendingChangeVo vo = new PendingChangeVo();
                vo.setScope(target.scope());
                vo.setProvider(target.provider());
                vo.setModelName(target.modelName());
                if (SCOPE_COST.equals(target.scope())) {
                    PricingCenterMath.CostPending cp = PricingCenterMath.parseCostPending(rawValue);
                    vo.setNewValue(PricingCenterMath.formatCost(cp.cost()));
                    vo.setNewCost(toCostVo(cp.cost()));
                    vo.setEffectiveAt(cp.effectiveAt());
                    vo.setReason(cp.reason());
                } else {
                    PricingCenterMath.PendingValue pv = PricingCenterMath.parsePending(rawValue);
                    vo.setNewValue(CLEAR_VALUE.equals(trimToNull(pv.newValue())) ? "恢复继承" : pv.newValue());
                    BigDecimal parsed = parseMultiplierValue(pv.newValue());
                    if (parsed != null) {
                        vo.setNewMultiplier(parsed);
                    }
                    vo.setEffectiveAt(pv.effectiveAt());
                    vo.setReason(pv.reason());
                }
                out.add(vo);
            } catch (Exception ex) {
                log.warn("[PricingCenter] 预约键 {} 解析失败，已忽略: {}", key, ex.getMessage());
            }
        }
        out.sort(Comparator.comparing(PendingChangeVo::getEffectiveAt,
            Comparator.nullsLast(String::compareTo)));
        return out;
    }

    /** 解析基础键（不含 .pending）为范围/厂商/模型 */
    public static KeyTarget resolveBaseKey(String baseKey) {
        if (baseKey == null) {
            return null;
        }
        if (baseKey.equals(STANDARD_KEY)) {
            return new KeyTarget(SCOPE_DEFAULT, null, null, baseKey);
        }
        if (baseKey.startsWith(PROVIDER_PREFIX)) {
            String rest = baseKey.substring(PROVIDER_PREFIX.length());
            if (rest.isEmpty() || rest.contains(".")) {
                return null;
            }
            return new KeyTarget(SCOPE_PROVIDER, rest, null, baseKey);
        }
        if (baseKey.startsWith(MODEL_PREFIX)) {
            String rest = baseKey.substring(MODEL_PREFIX.length());
            int i = rest.indexOf('.');
            if (i <= 0 || i >= rest.length() - 1) {
                return null;
            }
            return new KeyTarget(SCOPE_MODEL, rest.substring(0, i), rest.substring(i + 1), baseKey);
        }
        if (baseKey.startsWith(COST_PREFIX)) {
            String rest = baseKey.substring(COST_PREFIX.length());
            int i = rest.indexOf('.');
            if (i <= 0 || i >= rest.length() - 1) {
                return null;
            }
            return new KeyTarget(SCOPE_COST, rest.substring(0, i), rest.substring(i + 1), baseKey);
        }
        return null;
    }

    /* ================= 校验 ================= */

    public ValidationResult validate(PricingChangeBo bo, boolean requireFuture) {
        List<String> errors = new ArrayList<>();
        if (bo == null) {
            errors.add("变更参数不能为空");
            return new ValidationResult(null, errors);
        }
        String scope = normalizeScope(bo.getScope());
        if (scope == null) {
            String rawScope = bo.getScope() == null ? "空" : bo.getScope().trim();
            errors.add("不支持的变更范围：" + rawScope);
        }
        String provider = normalizeProvider(bo.getProvider());
        if ((SCOPE_PROVIDER.equals(scope) || SCOPE_MODEL.equals(scope) || SCOPE_COST.equals(scope))
            && provider == null) {
            errors.add("厂商不能为空");
        }
        String modelName = trimToNull(bo.getModelName());
        if ((SCOPE_MODEL.equals(scope) || SCOPE_COST.equals(scope)) && modelName == null) {
            errors.add("模型名称不能为空");
        }
        // D11：模型名/厂商名以 .pending 结尾会与预约配置键空间冲突，保存直接拒绝
        boolean usesProvider = SCOPE_PROVIDER.equals(scope) || SCOPE_MODEL.equals(scope) || SCOPE_COST.equals(scope);
        boolean usesModel = SCOPE_MODEL.equals(scope) || SCOPE_COST.equals(scope);
        if (usesProvider && provider != null && endsWithIgnoreCase(provider, PENDING_SUFFIX)) {
            errors.add("厂商名称不能以 " + PENDING_SUFFIX + " 结尾");
        }
        if (usesModel && modelName != null && endsWithIgnoreCase(modelName, PENDING_SUFFIX)) {
            errors.add("模型名称不能以 " + PENDING_SUFFIX + " 结尾（会与预约配置键冲突）");
        }
        // D10：配置键长度前置校验（sys_config.config_key varchar(100)）。
        // 预约保存实际写入的是 baseKey + ".pending"，两者都要 ≤100，否则校验通过却在校验后的写入处才 400
        String baseKey = keyFor(scope, provider, modelName);
        if (baseKey != null && baseKey.length() > MAX_KEY_LENGTH) {
            errors.add("配置键长度不能超过 " + MAX_KEY_LENGTH + " 字符（当前 " + baseKey.length() + "）");
        } else if (baseKey != null && trimToNull(bo.getEffectiveAt()) != null
            && baseKey.length() + PENDING_SUFFIX.length() > MAX_KEY_LENGTH) {
            errors.add("预约配置键（含 " + PENDING_SUFFIX + "）长度不能超过 " + MAX_KEY_LENGTH
                + " 字符（当前 " + (baseKey.length() + PENDING_SUFFIX.length()) + "）");
        }
        BigDecimal newMultiplier = null;
        PricingCenterMath.CostValue newCost = null;
        if (SCOPE_DEFAULT.equals(scope) || SCOPE_PROVIDER.equals(scope) || SCOPE_MODEL.equals(scope)) {
            if (bo.getNewMultiplier() == null) {
                // 默认倍率不能清空；厂商/模型倍率传 null 表示清空该键、恢复继承上一层
                if (SCOPE_DEFAULT.equals(scope)) {
                    errors.add("默认倍率不能为空");
                }
            } else {
                try {
                    newMultiplier = PricingCenterMath.normalizeMultiplier(bo.getNewMultiplier());
                    if (newMultiplier != null && newMultiplier.compareTo(MAX_MULTIPLIER) > 0) {
                        errors.add("倍率不能超过 1000");
                        newMultiplier = null;
                    } else if (newMultiplier != null && creditRateOverflows(MAX_COST, newMultiplier)) {
                        // D10：极端组合（最大成本 × 新倍率）乘法后超 long / 为负前置拒绝
                        errors.add("倍率过高导致积分价溢出");
                        newMultiplier = null;
                    }
                } catch (IllegalArgumentException e) {
                    errors.add("倍率必须大于等于 1");
                }
            }
        } else if (SCOPE_COST.equals(scope)) {
            CostVo c = bo.getNewCost();
            if (c == null || c.getInput() == null || c.getOutput() == null) {
                errors.add("成本价必须填写输入与输出价格");
            } else if (c.getInput().signum() < 0 || c.getOutput().signum() < 0
                || (c.getCachedInput() != null && c.getCachedInput().signum() < 0)) {
                errors.add("成本价不能为负数");
            } else if (c.getInput().compareTo(MAX_COST) > 0 || c.getOutput().compareTo(MAX_COST) > 0
                || (c.getCachedInput() != null && c.getCachedInput().compareTo(MAX_COST) > 0)) {
                errors.add("成本价不能超过 " + MAX_COST.toPlainString() + " 元/百万 token");
            } else {
                try {
                    BigDecimal cached = c.getCachedInput() != null ? c.getCachedInput() : c.getInput();
                    PricingCenterMath.CostValue candidate =
                        new PricingCenterMath.CostValue(c.getInput(), cached, c.getOutput());
                    if (creditRateOverflows(candidate.input(), MAX_MULTIPLIER)
                        || creditRateOverflows(candidate.cachedInput(), MAX_MULTIPLIER)
                        || creditRateOverflows(candidate.output(), MAX_MULTIPLIER)) {
                        errors.add("成本价过高导致积分价溢出");
                    } else {
                        String formatted = PricingCenterMath.formatCost(candidate);
                        if (formatted.length() > 200) {
                            errors.add("成本价数值过大");
                        } else {
                            newCost = PricingCenterMath.parseCost(formatted);
                        }
                    }
                } catch (IllegalArgumentException e) {
                    errors.add("成本价格式非法：" + e.getMessage());
                }
            }
        }
        String reason = trimToNull(bo.getReason());
        if (reason == null) {
            errors.add("变更原因不能为空");
        } else if (reason.length() > 200) {
            errors.add("变更原因不超过 200 字");
        }
        String effectiveAtIso = null;
        String effRaw = trimToNull(bo.getEffectiveAt());
        if (effRaw != null) {
            try {
                OffsetDateTime odt = OffsetDateTime.parse(effRaw);
                Instant instant = odt.toInstant();
                if (requireFuture && !instant.isAfter(Instant.now())) {
                    errors.add("生效时间必须晚于当前时间");
                } else {
                    effectiveAtIso = formatEffectiveAt(instant);
                }
            } catch (DateTimeParseException e) {
                errors.add("生效时间格式非法，需为带时区偏移的 ISO 时间（如 2026-12-31T10:00:00+08:00）");
            }
        }
        ValidatedChange change = errors.isEmpty() || scope != null
            ? new ValidatedChange(scope, provider, modelName, newMultiplier, newCost,
                effectiveAtIso, reason, effectiveAtIso != null)
            : null;
        return new ValidationResult(change, errors);
    }

    public static String formatEffectiveAt(Instant instant) {
        return GMT8_ISO.format(instant.atOffset(GMT8));
    }

    /** 解析预约生效时间（ISO 带偏移）；非法返回 null */
    public static Instant parseEffectiveInstant(String iso) {
        String v = trimToNull(iso);
        if (v == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(v).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static String valueFor(PricingChangeBo bo) {
        String scope = normalizeScope(bo.getScope());
        if (SCOPE_COST.equals(scope)) {
            CostVo c = bo.getNewCost();
            BigDecimal cached = c.getCachedInput() != null ? c.getCachedInput() : c.getInput();
            return PricingCenterMath.formatCost(
                new PricingCenterMath.CostValue(c.getInput(), cached, c.getOutput()));
        }
        if (bo.getNewMultiplier() == null) {
            return CLEAR_VALUE;
        }
        return formatMultiplierValue(bo.getNewMultiplier());
    }

    /* ================= 预览 ================= */

    public PricingChangePreviewVo preview(PricingChangeBo bo, String tenantId) {
        ValidationResult vr = validate(bo, true);
        Snapshot original = snapshot();
        List<AiConfig> tenantConfigs = listTenantConfigs(tenantId);
        List<ProviderPricingVo> oldProviders = buildProviders(original, tenantConfigs);
        MinResult oldMin = globalMin(original);
        List<PlanProfitVo> oldPlans = buildPlans(original.defaultMultiplier(), oldMin.minMultiplier(), false);

        PricingChangePreviewVo out = new PricingChangePreviewVo();
        out.setMinMultiplierOld(oldMin.minMultiplier());
        out.setMinMultiplierNew(oldMin.minMultiplier());
        out.setMinMultiplierFallbackOld(oldMin.fallback());
        out.setMinMultiplierFallbackNew(oldMin.fallback());
        out.setRequiresLowMarginConfirm(false);
        ValidatedChange vc = vr.change();
        out.setPendingConflict(pendingConflict(original, vc));
        if (!vr.valid()) {
            out.setBlocked(true);
            out.setBlockedReasons(new ArrayList<>(vr.errors()));
            return out;
        }
        String baseKey = keyFor(vc.scope(), vc.provider(), vc.modelName());
        if (baseKey == null) {
            out.setBlocked(true);
            out.setBlockedReasons(List.of("无法定位变更范围对应的配置键"));
            return out;
        }
        Map<String, String> proposedRaw = new HashMap<>(original.raw());
        if (vc.clear()) {
            proposedRaw.remove(baseKey);
        } else {
            proposedRaw.put(baseKey, valueForValidated(vc));
        }
        Snapshot proposed = new Snapshot(original.catalog(), proposedRaw);

        List<ProviderPricingVo> newProviders = buildProviders(proposed, tenantConfigs);
        MinResult newMin = globalMin(proposed);
        List<PlanProfitVo> newPlans = buildPlans(proposed.defaultMultiplier(), newMin.minMultiplier(), false);
        out.setMinMultiplierNew(newMin.minMultiplier());
        out.setMinMultiplierFallbackNew(newMin.fallback());

        out.setAffectedModels(affectedModels(vc, original, proposed, oldProviders, newProviders));
        List<PlanImpactVo> impacts = new ArrayList<>();
        List<String> blockedReasons = new ArrayList<>();
        boolean lowMargin = false;
        Map<String, PlanProfitVo> oldPlanMap = new HashMap<>();
        for (PlanProfitVo op : oldPlans) {
            if (op.getPlanCode() != null) {
                oldPlanMap.put(op.getPlanCode(), op);
            }
        }
        for (PlanProfitVo np : newPlans) {
            if (!"1".equals(np.getEnabled())) {
                continue;
            }
            PlanProfitVo op = oldPlanMap.get(np.getPlanCode());
            PlanImpactVo imp = new PlanImpactVo();
            imp.setPlanCode(np.getPlanCode());
            imp.setPlanName(np.getPlanName());
            if (op != null) {
                imp.setOldReferenceProfit(op.getReferenceProfit());
                imp.setOldFloorProfit(op.getFloorProfit());
                imp.setOldProfitLevel(op.getProfitLevel());
                imp.setOldBlocking(op.getBlocking());
            }
            imp.setNewReferenceProfit(np.getReferenceProfit());
            imp.setNewFloorProfit(np.getFloorProfit());
            imp.setNewProfitLevel(np.getProfitLevel());
            imp.setNewBlocking(np.getBlocking());
            impacts.add(imp);
            if (Boolean.TRUE.equals(np.getBlocking())) {
                blockedReasons.add("套餐「" + np.getPlanName() + "」调整后保底利润 "
                    + percent(np.getFloorProfit()) + "，低于 0，不能保存");
            } else if (np.getFloorProfit() != null && np.getFloorProfit().signum() >= 0
                && np.getFloorProfit().compareTo(YELLOW_FLOOR) < 0) {
                lowMargin = true;
            }
        }
        out.setPlanImpacts(impacts);
        out.setBlocked(!blockedReasons.isEmpty());
        out.setBlockedReasons(blockedReasons);
        out.setRequiresLowMarginConfirm(lowMargin);
        out.setCurrentTenantPriceDiff(currentTenantPriceDiff(proposed, tenantConfigs));
        return out;
    }

    private static String valueForValidated(ValidatedChange vc) {
        if (SCOPE_COST.equals(vc.scope())) {
            return PricingCenterMath.formatCost(vc.newCost());
        }
        if (vc.clear()) {
            return CLEAR_VALUE;
        }
        return formatMultiplierValue(vc.newMultiplier());
    }

    private static String percent(BigDecimal ratio) {
        if (ratio == null) {
            return "—";
        }
        return ratio.multiply(new BigDecimal("100")).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private List<AffectedModelVo> affectedModels(ValidatedChange vc, Snapshot original, Snapshot proposed,
                                                 List<ProviderPricingVo> oldProviders,
                                                 List<ProviderPricingVo> newProviders) {
        Map<String, ModelPricingVo> oldMap = indexModels(oldProviders);
        Map<String, ModelPricingVo> newMap = indexModels(newProviders);
        List<AffectedModelVo> out = new ArrayList<>();
        String scope = vc.scope();
        if (SCOPE_DEFAULT.equals(scope)) {
            for (Map.Entry<String, ModelPricingVo> e : newMap.entrySet()) {
                addAffected(out, oldMap.get(e.getKey()), e.getValue(), scope);
            }
        } else if (SCOPE_PROVIDER.equals(scope)) {
            for (Map.Entry<String, ModelPricingVo> e : newMap.entrySet()) {
                if (!vc.provider().equals(e.getValue().getProvider())) {
                    continue;
                }
                addAffected(out, oldMap.get(e.getKey()), e.getValue(), scope);
            }
        } else if (SCOPE_MODEL.equals(scope) || SCOPE_COST.equals(scope)) {
            String key = modelIndexKey(vc.provider(), vc.modelName());
            ModelPricingVo oldModel = oldMap.get(key);
            ModelPricingVo newModel = newMap.get(key);
            if (newModel == null) {
                newModel = buildModelVo(proposed, vc.provider(), vc.modelName(), vc.modelName(), false);
            }
            if (oldModel == null) {
                oldModel = buildModelVo(original, vc.provider(), vc.modelName(), vc.modelName(), false);
            }
            addAffected(out, oldModel, newModel, scope);
        }
        return out;
    }

    private void addAffected(List<AffectedModelVo> out, ModelPricingVo oldModel,
                             ModelPricingVo newModel, String scope) {
        if (oldModel == null || newModel == null) {
            return;
        }
        boolean effChanged = !sameNumber(oldModel.getEffectiveMultiplier(), newModel.getEffectiveMultiplier());
        boolean priceChanged = !sameCreditPrice(oldModel.getCreditPrice(), newModel.getCreditPrice());
        boolean include = SCOPE_COST.equals(scope) ? (priceChanged || effChanged) : effChanged;
        if (!include) {
            return;
        }
        AffectedModelVo vo = new AffectedModelVo();
        vo.setProvider(newModel.getProvider());
        vo.setModelName(newModel.getModelName());
        vo.setDisplayName(newModel.getDisplayName());
        vo.setOldEffectiveMultiplier(oldModel.getEffectiveMultiplier());
        vo.setNewEffectiveMultiplier(newModel.getEffectiveMultiplier());
        vo.setOldCreditPrice(oldModel.getCreditPrice());
        vo.setNewCreditPrice(newModel.getCreditPrice());
        out.add(vo);
    }

    private static Map<String, ModelPricingVo> indexModels(List<ProviderPricingVo> providers) {
        Map<String, ModelPricingVo> map = new LinkedHashMap<>();
        if (providers == null) {
            return map;
        }
        for (ProviderPricingVo pvo : providers) {
            if (pvo == null || pvo.getModels() == null) {
                continue;
            }
            for (ModelPricingVo mvo : pvo.getModels()) {
                map.put(modelIndexKey(mvo.getProvider(), mvo.getModelName()), mvo);
            }
        }
        return map;
    }

    private static String modelIndexKey(String provider, String modelName) {
        return provider + "\u0000" + modelName;
    }

    private static boolean sameLong(Long a, Long b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.longValue() == b.longValue();
    }

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private static boolean sameCreditPrice(CreditPriceVo a, CreditPriceVo b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return sameLong(a.getInput(), b.getInput())
            && sameLong(a.getCachedInput(), b.getCachedInput())
            && sameLong(a.getOutput(), b.getOutput())
            && sameLong(a.getRoundCredits(), b.getRoundCredits());
    }

    /** 当前租户已配置模型：旧显式积分价 → 新算出的显式积分价 */
    private List<TenantPriceDiffVo> currentTenantPriceDiff(Snapshot proposed, List<AiConfig> configs) {
        List<TenantPriceDiffVo> out = new ArrayList<>();
        if (configs == null) {
            return out;
        }
        for (AiConfig config : configs) {
            if (config == null) {
                continue;
            }
            String p = normalizeProvider(config.getProvider());
            String m = trimToNull(config.getModelName());
            if (p == null || m == null) {
                continue;
            }
            if (isManualPricingOverride(config, proposed, p, m)) {
                continue;
            }
            NewPrice np = computeNewPrice(proposed, p, m);
            if (np.missing()) {
                continue;
            }
            TenantPriceDiffVo d = new TenantPriceDiffVo();
            d.setConfigId(config.getConfigId());
            d.setProvider(p);
            d.setModelName(m);
            d.setOldMode(AiCreditPricing.normalizeMode(config.getCreditPricingMode()));
            d.setOldInput(config.getCreditInputPerMillion());
            d.setOldCachedInput(config.getCreditCachedInputPerMillion());
            d.setOldOutput(config.getCreditOutputPerMillion());
            d.setNewMode(np.mode());
            d.setNewInput(np.input());
            d.setNewCachedInput(np.cachedInput());
            d.setNewOutput(np.output());
            d.setChanged(priceChanged(d));
            out.add(d);
        }
        return out;
    }

    public static boolean priceChanged(TenantPriceDiffVo d) {
        if (d == null) {
            return false;
        }
        if (!Objects.equals(d.getOldMode(), d.getNewMode())) {
            return true;
        }
        if (!sameNumber(d.getOldInput(), d.getNewInput())) {
            return true;
        }
        BigDecimal oldCached = d.getOldCachedInput() != null ? d.getOldCachedInput() : d.getOldInput();
        if (!sameNumber(oldCached, d.getNewCachedInput())) {
            return true;
        }
        return !sameNumber(d.getOldOutput(), d.getNewOutput());
    }

    private String pendingConflict(Snapshot snap, ValidatedChange vc) {
        if (vc == null || vc.scope() == null) {
            return null;
        }
        String baseKey = keyFor(vc.scope(), vc.provider(), vc.modelName());
        if (baseKey == null) {
            return null;
        }
        String existing = trimToNull(snap.rawValue(baseKey + PENDING_SUFFIX));
        if (existing == null) {
            return null;
        }
        String at = null;
        try {
            if (SCOPE_COST.equals(vc.scope())) {
                at = PricingCenterMath.parseCostPending(existing).effectiveAt();
            } else {
                at = PricingCenterMath.parsePending(existing).effectiveAt();
            }
        } catch (IllegalArgumentException ignored) {
            // 已有预约串损坏时仍提示冲突
        }
        return at == null
            ? "该范围已有预约变更，保存将覆盖原预约"
            : "该范围已有预约变更（" + at + " 生效），保存将覆盖原预约";
    }

    /* ================= 新显式积分价计算 ================= */

    /**
     * 按当前快照（成本 + 生效倍率）算模型的新显式积分价：
     * 缺成本 → missing；成本三项全 0 → FREE(0)；否则 TOKEN 整数积分率。
     */
    public NewPrice computeNewPrice(Snapshot snap, String provider, String modelName) {
        String p = normalizeProvider(provider);
        String m = trimToNull(modelName);
        if (snap == null || p == null || m == null) {
            return NewPrice.missingValue();
        }
        PricingCenterMath.CostValue cost = snap.cost(p, m);
        if (cost == null) {
            return NewPrice.missingValue();
        }
        if (isZeroCost(cost)) {
            return new NewPrice(AiCreditPricing.MODE_FREE, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, false);
        }
        BigDecimal mult = snap.effectiveMultiplier(p, m);
        BigDecimal cached = cost.cachedInput() != null ? cost.cachedInput() : cost.input();
        return new NewPrice(
            AiCreditPricing.MODE_TOKEN,
            BigDecimal.valueOf(safeCreditRate(cost.input(), mult)),
            BigDecimal.valueOf(safeCreditRate(cached, mult)),
            BigDecimal.valueOf(safeCreditRate(cost.output(), mult)),
            false);
    }

    /* ================= 租户价格说明（不含成本/利润/订阅人数） ================= */

    public List<PriceNoteVo.ProviderMultiplier> explicitProviderMultipliers(Snapshot snap) {
        List<PriceNoteVo.ProviderMultiplier> out = new ArrayList<>();
        for (Map.Entry<String, String> e : snap.raw().entrySet()) {
            String key = e.getKey();
            if (key == null || key.endsWith(PENDING_SUFFIX) || !key.startsWith(PROVIDER_PREFIX)) {
                continue;
            }
            String rest = key.substring(PROVIDER_PREFIX.length());
            if (rest.isEmpty() || rest.contains(".")) {
                continue;
            }
            BigDecimal value = parseMultiplierValue(e.getValue());
            if (value == null) {
                continue;
            }
            PriceNoteVo.ProviderMultiplier pm = new PriceNoteVo.ProviderMultiplier();
            pm.setProvider(rest);
            pm.setLabel(providerLabel(snap, rest));
            pm.setMultiplier(value);
            out.add(pm);
        }
        out.sort(Comparator.comparing(PriceNoteVo.ProviderMultiplier::getProvider));
        return out;
    }

    public List<PriceNoteVo.ModelOverride> explicitModelOverrides(Snapshot snap) {
        List<PriceNoteVo.ModelOverride> out = new ArrayList<>();
        for (Map.Entry<String, String> e : snap.raw().entrySet()) {
            String key = e.getKey();
            if (key == null || key.endsWith(PENDING_SUFFIX) || !key.startsWith(MODEL_PREFIX)) {
                continue;
            }
            KeyTarget target = resolveBaseKey(key);
            if (target == null || !SCOPE_MODEL.equals(target.scope())) {
                continue;
            }
            BigDecimal value = parseMultiplierValue(e.getValue());
            if (value == null) {
                continue;
            }
            PriceNoteVo.ModelOverride mo = new PriceNoteVo.ModelOverride();
            mo.setProvider(target.provider());
            mo.setModelName(target.modelName());
            mo.setMultiplier(value);
            out.add(mo);
        }
        out.sort(Comparator.comparing(PriceNoteVo.ModelOverride::getProvider)
            .thenComparing(PriceNoteVo.ModelOverride::getModelName));
        return out;
    }

    public String providerLabel(Snapshot snap, String provider) {
        String p = normalizeProvider(provider);
        if (p == null) {
            return "";
        }
        ProviderEntry entry = snap == null ? null : snap.catalog().provider(p);
        if (entry != null && entry.label() != null && !entry.label().isBlank()) {
            return entry.label();
        }
        try {
            return AiProvider.valueOf(p).getLabel();
        } catch (IllegalArgumentException e) {
            return p;
        }
    }

    /* ================= 值转换 ================= */

    public static CostVo toCostVo(PricingCenterMath.CostValue value) {
        if (value == null) {
            return null;
        }
        CostVo vo = new CostVo();
        vo.setInput(value.input());
        vo.setCachedInput(value.cachedInput());
        vo.setOutput(value.output());
        return vo;
    }

    public static PricingCenterMath.CostValue fromCostVo(CostVo vo) {
        if (vo == null || vo.getInput() == null || vo.getOutput() == null) {
            return null;
        }
        return new PricingCenterMath.CostValue(vo.getInput(),
            vo.getCachedInput() != null ? vo.getCachedInput() : vo.getInput(), vo.getOutput());
    }

    /* ================= 快照与目录模型 ================= */

    /** 基于原始键值与参考价目录的不可变快照（预览/重算/总览共用同一套算法） */
    public static final class Snapshot {
        private final PricingCatalog catalog;
        private final Map<String, String> raw;

        public Snapshot(PricingCatalog catalog, Map<String, String> raw) {
            this.catalog = catalog == null ? PricingCatalog.empty() : catalog;
            this.raw = raw == null ? Map.of() : raw;
        }

        public PricingCatalog catalog() {
            return catalog;
        }

        public Map<String, String> raw() {
            return raw;
        }

        public String rawValue(String key) {
            return key == null ? null : raw.get(key);
        }

        public BigDecimal defaultMultiplier() {
            BigDecimal parsed = parseMultiplierValue(raw.get(STANDARD_KEY));
            return parsed != null ? parsed : defaultK();
        }

        public BigDecimal providerMultiplier(String provider) {
            String key = providerKey(provider);
            return key == null ? null : parseMultiplierValue(raw.get(key));
        }

        public BigDecimal modelMultiplier(String provider, String modelName) {
            String key = modelKey(provider, modelName);
            return key == null ? null : parseMultiplierValue(raw.get(key));
        }

        public PricingCenterMath.CostValue customCost(String provider, String modelName) {
            String key = costKey(provider, modelName);
            if (key == null) {
                return null;
            }
            String value = trimToNull(raw.get(key));
            if (value == null) {
                return null;
            }
            try {
                return PricingCenterMath.parseCost(value);
            } catch (IllegalArgumentException e) {
                log.warn("[PricingCenter] 自定义成本键 {} 解析失败，回退参考价: {}", key, e.getMessage());
                return null;
            }
        }

        public PricingCenterMath.CostValue referenceCost(String provider, String modelName) {
            return catalog.cost(provider, modelName);
        }

        public PricingCenterMath.CostValue cost(String provider, String modelName) {
            PricingCenterMath.CostValue custom = customCost(provider, modelName);
            return custom != null ? custom : referenceCost(provider, modelName);
        }

        public String costSource(String provider, String modelName) {
            if (customCost(provider, modelName) != null) {
                return COST_SOURCE_CUSTOM;
            }
            return referenceCost(provider, modelName) != null ? COST_SOURCE_REFERENCE : COST_SOURCE_MISSING;
        }

        public BigDecimal effectiveMultiplier(String provider, String modelName) {
            return PricingCenterMath.effectiveMultiplier(
                defaultMultiplier(), providerMultiplier(provider), modelMultiplier(provider, modelName));
        }

        public String effectiveSource(String provider, String modelName) {
            return PricingCenterMath.effectiveSource(providerMultiplier(provider), modelMultiplier(provider, modelName));
        }
    }

    /** 参考价 JSON 目录 */
    public static final class PricingCatalog {
        private final String snapshotDate;
        private final String currency;
        private final BigDecimal exchangeRate;
        private final Map<String, ProviderEntry> providers;

        public PricingCatalog(String snapshotDate, String currency, BigDecimal exchangeRate,
                              Map<String, ProviderEntry> providers) {
            this.snapshotDate = snapshotDate;
            this.currency = currency;
            this.exchangeRate = exchangeRate;
            this.providers = providers == null ? Map.of() : providers;
        }

        public static PricingCatalog empty() {
            return new PricingCatalog(null, "CNY", null, Map.of());
        }

        public String snapshotDate() {
            return snapshotDate;
        }

        public String currency() {
            return currency;
        }

        public BigDecimal exchangeRate() {
            return exchangeRate;
        }

        public Map<String, ProviderEntry> providers() {
            return providers;
        }

        public ProviderEntry provider(String code) {
            String p = normalizeProvider(code);
            return p == null ? null : providers.get(p);
        }

        public ModelEntry model(String provider, String modelName) {
            ProviderEntry entry = provider(provider);
            String m = trimToNull(modelName);
            if (entry == null || m == null) {
                return null;
            }
            return entry.models().get(m);
        }

        public int modelCount() {
            int count = 0;
            for (ProviderEntry entry : providers.values()) {
                count += entry.models().size();
            }
            return count;
        }

        public PricingCenterMath.CostValue cost(String provider, String modelName) {
            ModelEntry entry = model(provider, modelName);
            if (entry == null) {
                return null;
            }
            return new PricingCenterMath.CostValue(entry.input(), entry.cachedInput(), entry.output());
        }
    }

    public record ProviderEntry(String source, String label, Map<String, ModelEntry> models) {
    }

    public record ModelEntry(String name, BigDecimal input, BigDecimal cachedInput, BigDecimal output) {
    }

    /** 基础键解析结果 */
    public record KeyTarget(String scope, String provider, String modelName, String baseKey) {
    }

    /** 最低/最高生效倍率结果 */
    public record MinResult(BigDecimal minMultiplier, BigDecimal maxMultiplier,
                            boolean fallback, String hint) {
    }

    /** 校验结果 */
    public record ValidatedChange(String scope, String provider, String modelName,
                                  BigDecimal newMultiplier, PricingCenterMath.CostValue newCost,
                                  String effectiveAtIso, String reason, boolean scheduled) {
        /** 厂商/模型倍率传 null = 清空该键、恢复继承上一层（默认倍率不可清空） */
        public boolean clear() {
            return newMultiplier == null
                && (SCOPE_PROVIDER.equals(scope) || SCOPE_MODEL.equals(scope));
        }
    }

    public record ValidationResult(ValidatedChange change, List<String> errors) {
        public boolean valid() {
            return errors == null || errors.isEmpty();
        }
    }

    /**
     * 预览、发布、重算共用。免费行只有仍保持系统写入的版本和三项零价才可重算，
     * 不用当前成本猜历史来源，尤其不能在零成本重算时把人工免费改标为自动免费。
     */
    public static boolean isManualPricingOverride(AiConfig row, Snapshot snap, String provider, String modelName) {
        if (row == null || snap == null) {
            return false;
        }
        String mode = AiCreditPricing.normalizeMode(row.getCreditPricingMode());
        if (AiCreditPricing.MODE_PER_CALL.equals(mode)) {
            return true;
        }
        // 自动转回按量时会清掉来源。仍带旧免费版本的按量价是管理员接手后写的。
        if (AiCreditPricing.MODE_TOKEN.equals(mode) && row.getCreditAutoFreeVersion() != null) {
            return true;
        }
        if (AiCreditPricing.MODE_FREE.equals(mode)) {
            if (snap.cost(provider, modelName) == null) {
                return false; // 沿用缺成本提示和发布阻断
            }
            Long version = row.getCreditPriceVersion();
            return version == null || version <= 0 || !version.equals(row.getCreditAutoFreeVersion())
                || !sameNumber(row.getCreditInputPerMillion(), BigDecimal.ZERO)
                || !sameNumber(row.getCreditCachedInputPerMillion(), BigDecimal.ZERO)
                || !sameNumber(row.getCreditOutputPerMillion(), BigDecimal.ZERO)
                || row.getCreditPerCall() != null;
        }
        return mode == null && AiCreditPricing.isLegacyFixedFree(row.getBillingMode(), row.getUnitPricePerCall());
    }

    /** 自动免费后手工接管的价格须保留来源。管理员清空积分价后才重新跟随系统。 */
    public static LambdaUpdateWrapper<AiConfig> manualPriceWrite(AiConfig row, String mode) {
        boolean manualRate = AiCreditPricing.MODE_TOKEN.equals(mode) || AiCreditPricing.MODE_PER_CALL.equals(mode);
        return versionedPriceWrite(row.getTenantId(), row)
            .set(AiConfig::getCreditAutoFreeVersion, manualRate ? row.getCreditAutoFreeVersion() : null);
    }

    public static LambdaUpdateWrapper<AiConfig> priceWrite(String tenantId, AiConfig row, boolean automaticFree) {
        Long freeVersion = automaticFree ? Math.incrementExact(Objects.requireNonNullElse(row.getCreditPriceVersion(), 0L)) : null;
        return versionedPriceWrite(tenantId, row).set(AiConfig::getCreditAutoFreeVersion, freeVersion);
    }

    /** 所有积分价写入按租户和已读版本更新，同值手工保存也递增版本。 */
    private static LambdaUpdateWrapper<AiConfig> versionedPriceWrite(String tenantId, AiConfig row) {
        long version = Objects.requireNonNullElse(row.getCreditPriceVersion(), 0L);
        return new LambdaUpdateWrapper<AiConfig>()
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getConfigId, row.getConfigId())
            .eq(AiConfig::getCreditPriceVersion, version)
            .set(AiConfig::getCreditPriceVersion, Math.incrementExact(version));
    }

    /** D10：积分价 = ROUND_HALF_UP(cost × multiplier × 100)，乘法后超 long 或为负即视为溢出 */
    public static boolean creditRateOverflows(BigDecimal cost, BigDecimal multiplier) {
        BigDecimal c = cost == null ? BigDecimal.ZERO : cost;
        BigDecimal m = multiplier == null ? defaultK() : multiplier;
        BigDecimal rate = c.multiply(m).multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP);
        return rate.signum() < 0 || rate.compareTo(MAX_CREDIT_RATE) > 0;
    }

    /**
     * D10：调用 {@link PricingCenterMath#creditRate} 前先挡住 long 溢出 / 负值，
     * 避免其内部 longValue() 静默截断把巨额成本算成 0 积分（存量异常配置兜底）。
     */
    private static long safeCreditRate(BigDecimal cost, BigDecimal multiplier) {
        BigDecimal c = cost == null ? BigDecimal.ZERO : cost;
        BigDecimal m = multiplier == null ? defaultK() : multiplier;
        BigDecimal rate = c.multiply(m).multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP);
        if (rate.signum() < 0) {
            throw new IllegalArgumentException("积分价不能为负：成本 " + c.toPlainString()
                + " × 倍率 " + m.toPlainString());
        }
        if (rate.compareTo(MAX_CREDIT_RATE) > 0) {
            throw new IllegalArgumentException("积分价溢出：成本 " + c.toPlainString()
                + " × 倍率 " + m.toPlainString() + " 超出 long 范围");
        }
        return PricingCenterMath.creditRate(cost, multiplier);
    }

    /** 新显式积分价 */
    public record NewPrice(String mode, BigDecimal input, BigDecimal cachedInput,
                           BigDecimal output, boolean missing) {
        public static NewPrice missingValue() {
            return new NewPrice(null, null, null, null, true);
        }
    }
}
