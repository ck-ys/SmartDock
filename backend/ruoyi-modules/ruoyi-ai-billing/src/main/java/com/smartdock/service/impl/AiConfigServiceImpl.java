package com.smartdock.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiModelHealth;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.domain.bo.AiConfigBo;
import org.springframework.dao.DuplicateKeyException;
import com.smartdock.domain.bo.AiProbeBo;
import com.smartdock.domain.vo.AiBalanceVo;
import com.smartdock.domain.vo.AiConfigAvailableVo;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.domain.vo.AiModelVo;
import com.smartdock.domain.vo.AiProviderPresetVo;
import com.smartdock.domain.vo.AiTestResultVo;
import com.smartdock.enums.AiApiFormat;
import com.smartdock.enums.AiProvider;
import com.smartdock.mapper.AssistantBackendDefaultMapper;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiModelHealthMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.aibilling.service.PricingConfigStore;
import com.smartdock.aibilling.support.AiConfigEnabledEvent;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.aibilling.support.AiModelRateMath;
import com.smartdock.aibilling.support.AiPricingGate;
import com.smartdock.service.IAiConfigService;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.service.support.AiChatClientFactory;
import com.smartdock.service.support.AiProviderProbeClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.Objects;

/**
 * AI 模型配置 Service 实现。
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiConfigServiceImpl implements IAiConfigService {

    private static final String ENABLED = "1";
    private static final String DISABLED = "0";
    private static final String MASKED_KEY = "****";
    private static final String BILLING_MODE_OFFICIAL_TOKEN = "OFFICIAL_TOKEN";
    private static final String BILLING_MODE_FIXED_PER_CALL = "FIXED_PER_CALL";
    /** 业务批4 Q4：官方价＋每次服务费（与 AiBillingCalculator.BILLING_MODE_OFFICIAL_PLUS_FEE 同值，
     *  本类沿用本地常量风格不跨包引 static import） */
    private static final String BILLING_MODE_OFFICIAL_PLUS_FEE = "OFFICIAL_PLUS_FEE";

    /** AI 配置表 Mapper(模型/厂商/Key 管理) */
    private final AiConfigMapper aiConfigMapper;
    /** 厂商接入表 Mapper(批B 钥匙单一真源, hydrate 两跳第一跳) */
    private final AiProviderAccessMapper accessMapper;
    /** AI 聊天客户端工厂(测试连接/余额探测) */
    private final AiChatClientFactory chatClientFactory;
    /** 厂商探测客户端(测速/可用性探测) */
    private final AiProviderProbeClient providerProbeClient;
    /** 模型价格查询(单点解析器 CNY 闸用, J 批一期) */
    private final IAiModelPriceService modelPriceService;
    /** 厂商钥匙池(AI 缺口批 Q8：hydrate 运行时取钥改轮询选路) */
    private final com.smartdock.service.support.ProviderKeyPool keyPool;

    /** 后台默认槽只读（assistant_model_setting 跨模块直查表，批1015c Q1） */
    private final AssistantBackendDefaultMapper backendDefaultMapper;
    /** 模型巡检表（Q2-A：手动体检与 04:00 定时巡检同源落库） */
    private final AiModelHealthMapper healthMapper;
    /** 用量台账（Q3-A：解析「上次使用」的模型，供默认缺失时兜底） */
    private final AiUsageMapper usageMapper;
    /** 平台管理员统一判据（账号 1 / 部署 owner / Org platform_admin） */
    private final PermissionService permissionService;
    /** 模型倍率展示（2026-12-17 模型倍率板）：标准轮成本 + 厂商倍率 + 最终倍率 */
    private final IAiModelRateService modelRateService;
    /** 订阅态只读（2026-12-29 积分优先：有生效订阅的租户看积分价 / 免费 / 旧人民币价换算） */
    private final IAiCreditService creditService;
    /** 领域事件发布（2026-12-31 拍板 Q1-1：模型新增/启用时通知助手自动追加开放范围；事务提交后触发） */
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 分页查询 AI 配置(忽略租户隔离, 列表自动 mask API Key)。
     *
     * <p><b>额度三级管控批（2026-11-26 / Q19 前置①）</b>：此查询在 {@code TenantHelper.ignore}
     * 里跑，只在调用方传了 {@code bo.tenantId} 时才过滤租户——本批把 9060（AI 模型与钥匙）
     * 授给内置「租户管理员」后，他会<b>跨租户看到别家的模型配置</b>（API Key 仍打码，但
     * 接口地址、模型名、用量全都露）。故非超管强制收窄到本租户：传了别人的 tenantId 也
     * 按自己的查，不报错（列表页本来就没传，行为不变）。</p>
     */
    @Override
    public TableDataInfo<AiConfigVo> queryPageList(AiConfigBo bo, PageQuery pageQuery) {
        if (!permissionService.isPlatformAdmin(LoginHelper.getUserId())) {
            // 非超管一律按自己的租户查；覆盖调用方传进来的任何 tenantId（防枚举别家）
            bo.setTenantId(LoginHelper.getTenantId());
        }
        Page<AiConfigVo> page = TenantHelper.ignore(() ->
            aiConfigMapper.selectVoPage(pageQuery.build(), buildWrapper(bo)));
        enrichWithPrice(page.getRecords());
        hydrateVo(page.getRecords());
        page.getRecords().forEach(this::mask);
        return TableDataInfo.build(page);
    }

    /** 查询单条配置(校验跨租户访问权 + mask API Key) */
    @Override
    public AiConfigVo queryById(Long configId) {
        AiConfigVo vo = TenantHelper.ignore(() -> aiConfigMapper.selectVoById(configId));
        if (vo == null) {
            throw new ServiceException("AI配置不存在");
        }
        // F9: 校验当前用户能否访问该 config(防跨租户枚举读)
        ensureCanAccessAiConfig(LoginHelper.getTenantId(), vo.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
        enrichWithPrice(java.util.List.of(vo));
        hydrateVo(java.util.List.of(vo));
        mask(vo);
        return vo;
    }

    /**
     * 可用行+单价列表（批4 Q5/Q6）：助手管理页模型选择卡与用户选择器的数据源。
     * 批3 起可用行可多条共存；价格字段透出供选择器显示单价（token 模式查价格目录，
     * 按次模式用本行 unitPricePerCall）。管理页低频读取, 逐行 findEffectivePrice 即可。
     */
    @Override
    public List<AiConfigVo> listUsableWithPrice(String tenantId, String useType) {
        List<AiConfigVo> rows = listUsableRows(tenantId, useType);
        enrichWithPrice(rows);
        hydrateVo(rows);
        rows.forEach(this::mask);
        return rows;
    }

    /**
     * 可用行本身（只查表）：管理端列表在它的基础上再补价格 / 接入信息；
     * 成员只读接口只要六个展示字段，直接用它——不走逐行查价格、取钥匙（会解密 API Key）的那套补全。
     */
    private List<AiConfigVo> listUsableRows(String tenantId, String useType) {
        return TenantHelper.ignore(() -> aiConfigMapper.selectVoList(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getEnabled, ENABLED)
                .eq(AiConfig::getUseType, useType)
                // Q5：对话主链只认 Chat Completions；Anthropic/Responses 行仅做连通测试，不进可选项
                .and(w -> w.isNull(AiConfig::getApiFormat)
                    .or().eq(AiConfig::getApiFormat, com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS.name()))
                // 批8-3 回修（glm53 P1-2）：PG 的 ORDER BY col DESC 默认 NULLS FIRST，而普通行
                // is_default=NULL——orderByDesc 会把★沉底，与「默认行排最前」语义相反；普通行不进
                // 索引取 NULL，须显式 NULLS LAST（常量串无注入面）
                .last("ORDER BY is_default DESC NULLS LAST, update_time DESC")));
    }

    /**
     * 助手用户侧可选行（超级 E2E 2026-10-10 修复）：再过 CNY 闸（与 enforceCnyGate 同语义）——
     * FIXED_PER_CALL 单价 0 豁免；其余行价格目录查不到/非 CNY 一律不进选项。
     * 价格目录闪断按「查不到」处理（与闸的降级拒绝口径一致），下轮请求自愈。
     */
    @Override
    public List<AiConfigVo> listAssistantSelectableWithPrice(String tenantId, String useType) {
        List<AiConfigVo> rows = listUsableWithPrice(tenantId, useType);
        // 可选判定已在 enrichWithPrice 里按租户双轨算好（selectable + 人话原因），这里只过滤
        return rows.stream()
            .filter(vo -> Boolean.TRUE.equals(vo.getSelectable()))
            .collect(Collectors.toList());
    }

    @Override
    public List<AiConfigAvailableVo> listAvailableModels(String tenantId) {
        if (StrUtil.isBlank(tenantId)) {
            return List.of();
        }
        // 复用管理端可用口径的查询（enabled='1' + CHAT + Chat Completions，★默认行在前/update_time 倒序），
        // 但只查行本身、不补价格 / 不取钥匙；出参只做展示白名单映射，apiKey/baseUrl/价格/接入状态都不出这条链路。
        List<AiConfigVo> rows = listUsableRows(tenantId, "CHAT");
        List<AiConfigAvailableVo> out = new ArrayList<>(rows.size());
        for (AiConfigVo vo : rows) {
            // SQL 已固定 enabled='1'，这里只防查询被替换 / mock 数据夹带停用行
            if (vo == null || !ENABLED.equals(vo.getEnabled())) {
                continue;
            }
            AiConfigAvailableVo available = new AiConfigAvailableVo();
            available.setConfigId(vo.getConfigId());
            available.setProvider(vo.getProvider());
            available.setProviderName(resolveProviderName(vo));
            available.setModelName(vo.getModelName());
            Boolean free = vo.getFree();
            if (free == null) {
                free = AiModelRateMath.isFreeTier(vo.getBillingMode(), vo.getUnitPricePerCall());
            }
            available.setFree(free);
            available.setDefaultModel("1".equals(vo.getIsDefault()));
            out.add(available);
        }
        return out;
    }

    /** 厂商显示名：这条链路只查行本身、不走 mask 补全，行里没有显示名，直接按 AiProvider 枚举解析；库里存了枚举外的值就原样返回 */
    private static String resolveProviderName(AiConfigVo vo) {
        if (vo.getProvider() == null) {
            return null;
        }
        try {
            return AiProvider.valueOf(vo.getProvider()).getLabel();
        } catch (IllegalArgumentException e) {
            return vo.getProvider();
        }
    }

    /** 价格目录透出（批4）：token 计费行补 input/output 单价与币种；免 key 展示安全。
     *  业务批4 Q3：去掉 OFFICIAL_TOKEN 门槛——FIXED_PER_CALL 行查到价格目录 CNY 行也回填
     *  （OPENCODE 订阅 0 元行：不回填时用户选择器显示「价格未配置」误导，实际 0 元可换）；
     *  目录无行（真按次计费商户）price=null 不动，unitPricePerCall 展示链照旧 */
    private void enrichWithPrice(List<AiConfigVo> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        BigDecimal standardRoundCost = AiModelRateMath.DEFAULT_STANDARD_ROUND_COST;
        try {
            BigDecimal loaded = modelRateService.standardRoundCost();
            if (loaded != null) {
                standardRoundCost = loaded;
            }
        } catch (Exception e) {
            // 标准轮成本读失败按默认值兜底（倍率是展示增强，不阻断列表）
            log.warn("[AiModelRate] 标准轮成本读取失败，按默认值 {} 兜底", standardRoundCost, e);
        }
        Map<String, Map<String, BigDecimal>> providerRatesByTenant = new LinkedHashMap<>();
        Map<String, Boolean> creditTenantByTenant = new LinkedHashMap<>();
        for (AiConfigVo vo : rows) {
            if (vo == null) {
                continue;
            }
            AiModelPrice price = null;
            try {
                price = TenantHelper.ignore(() -> modelPriceService.findEffectivePrice(
                    vo.getTenantId(), vo.getProvider(), vo.getModelName()));
                if (price != null) {
                    vo.setInputPricePerMillion(price.getInputPricePerMillion());
                    vo.setOutputPricePerMillion(price.getOutputPricePerMillion());
                    vo.setCurrency(price.getCurrency());
                }
            } catch (Exception e) {
                // 价格目录读失败不阻断列表(单价是展示增强, 非可用性判据)
            }
            BigDecimal providerRate = AiModelRateMath.DEFAULT_PROVIDER_MULTIPLIER;
            if (vo.getTenantId() != null) {
                try {
                    Map<String, BigDecimal> rates = providerRatesByTenant.get(vo.getTenantId());
                    if (rates == null) {
                        rates = modelRateService.providerMultipliers(vo.getTenantId());
                        if (rates == null) {
                            rates = Map.of();
                        }
                        providerRatesByTenant.put(vo.getTenantId(), rates);
                    }
                    String providerKey = AiModelRateMath.normalizeProviderKey(vo.getProvider());
                    BigDecimal configured = providerKey == null ? null : rates.get(providerKey);
                    if (configured != null) {
                        providerRate = configured;
                    }
                } catch (Exception e) {
                    // 厂商倍率读失败按 1.00 兜底，仍按价格目录算模型倍率
                    log.warn("[AiModelRate] 厂商倍率补全失败 tenant={} provider={}，按 1.00 兜底",
                        vo.getTenantId(), vo.getProvider(), e);
                }
            }
            try {
                modelRateService.fillRate(vo, price, standardRoundCost, providerRate);
            } catch (Exception e) {
                // 倍率展示读失败不阻断列表：厂商倍率按 1.00、价格按缺价兜底
                log.warn("[AiModelRate] 模型倍率计算失败 configId={} tenant={} provider={}，按缺价显示",
                    vo.getConfigId(), vo.getTenantId(), vo.getProvider(), e);
                vo.setProviderMultiplier(AiModelRateMath.DEFAULT_PROVIDER_MULTIPLIER);
                vo.setFree(AiCreditPricing.isFree(vo.getCreditPricingMode(),
                    vo.getBillingMode(), vo.getUnitPricePerCall()));
                vo.setCostKnown(false);
                vo.setModelMultiplier(null);
                vo.setFinalMultiplier(null);
                vo.setRateUnderflow(false);
            }
            boolean creditTenant = creditTenantCached(creditTenantByTenant, vo.getTenantId());
            AiPricingGate.Decision decision = AiPricingGate.evaluate(vo, creditTenant, price);
            vo.setSelectable(decision.selectable());
            vo.setBlockReasonCode(decision.blockReasonCode());
            vo.setBlockReasonText(decision.blockReasonText());
            vo.setPricingSource(decision.source());
        }
    }

    /** 租户是否有生效订阅（积分模式）；按租户缓存，查询失败按钱包口径兜底并留痕 */
    private boolean creditTenantCached(Map<String, Boolean> cache, String tenantId) {
        if (tenantId == null) {
            return false;
        }
        return cache.computeIfAbsent(tenantId, this::isCreditTenant);
    }

    /** 租户当前是否积分模式（active subscription present）；查询异常按钱包口径处理 */
    private boolean isCreditTenant(String tenantId) {
        if (creditService == null || StrUtil.isBlank(tenantId)) {
            return false;
        }
        try {
            return creditService.activeSubscription(tenantId).isPresent();
        } catch (Exception e) {
            log.warn("[AiPricingGate] 订阅状态查询失败，按钱包口径处理 tenant={}: {}", tenantId, e.getMessage());
            return false;
        }
    }

    /** 新增 AI 配置(批B 多模型解禁: 唯一键=同厂同模型; 钥匙写入接入层, 模型行不再存钥匙) */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long insertByBo(AiConfigBo bo) {
        // 新增未选格式时继承该厂商接入行的格式（钥匙抽屉一处设定，同厂新模型默认跟随）
        boolean apiFormatAbsent = StrUtil.isBlank(bo.getApiFormat());
        normalize(bo, true, true);
        if (apiFormatAbsent) {
            AiProviderAccess access = TenantHelper.ignore(() -> accessMapper.selectOne(
                new LambdaQueryWrapper<AiProviderAccess>()
                    .eq(AiProviderAccess::getTenantId, bo.getTenantId())
                    .eq(AiProviderAccess::getProvider, bo.getProvider())
                    .orderByAsc(AiProviderAccess::getId)
                    .last("limit 1")));
            if (access != null && com.smartdock.enums.AiApiFormat.supported(access.getApiFormat())) {
                bo.setApiFormat(com.smartdock.enums.AiApiFormat.of(access.getApiFormat()).name());
            }
        }
        // 批B 三审 P0：新增入口补租户守卫（同 updateByBo 口径），防非超管携带他人 tenantId 建行
        ensureCanAccessAiConfig(LoginHelper.getTenantId(), bo.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
        TenantHelper.ignore(() -> {
            // 同厂多模型已解禁(uk 换 (tenant,provider,model_name)); 钥匙路由到接入层:
            // 填了新钥匙→upsert 接入行; 没填→该厂商必须已有接入(首次配置由「管理钥匙」或本表单给钥匙)
            upsertAccessFromConfigBo(bo, true);
            checkTenantProviderModelUnique(null, bo.getTenantId(), bo.getProvider(), bo.getModelName());
        });
        AiConfig entity = MapstructUtils.convert(bo, AiConfig.class);
        entity.setCreditPriceVersion(1L);
        entity.setCreditAutoFreeVersion(null);
        // 显式积分价即最终价：不再保留旧手工系数，切回旧口径时从 ×1 起步（v3.0 Q4-1）
        if (AiCreditPricing.hasExplicitPricing(bo.getCreditPricingMode(), bo.getCreditInputPerMillion(),
            bo.getCreditOutputPerMillion(), bo.getCreditPerCall())) {
            entity.setCreditMultiplier(BigDecimal.ONE);
        }
        // 批3(Q4:A): enabled 语义=status 可用性,不再有「唯一启用」索引——配好即可用直接插入;
        // 默认星标与可用性解耦:新增行永不带星(is_default=NULL),换星走 activate 一步摘旧置新
        entity.setIsDefault(null);
        // 批B(Q5:A): 旧钥匙列停写——新模型行 inline 写 NULL, 钥匙/地址由接入层 hydrate
        entity.setApiKey(null);
        entity.setBaseUrl(null);
        try {
            TenantHelper.ignore(() -> aiConfigMapper.insert(entity));
        } catch (DuplicateKeyException e) {
            throw onConfigDuplicateKey(e);
        }
        // 2026-12-31 拍板 Q1-1：新增即可用的对话模型 → 通知助手模块自动追加开放范围
        // （监听器 @TransactionalEventListener(AFTER_COMMIT)：本事务提交成功后才执行）
        // （useType 空按默认 CHAT 口径；apiFormat 空按 Chat Completions 兼容口径）
        if (chatReadyRow(entity.getEnabled(), entity.getUseType(), entity.getApiFormat())) {
            eventPublisher.publishEvent(new AiConfigEnabledEvent(entity.getTenantId(), entity.getConfigId()));
        }
        return entity.getConfigId();
    }

    /** 更新 AI 配置(批B: 钥匙变更路由到接入层一处生效, 模型行旧列不再写) */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean updateByBo(AiConfigBo bo) {
        boolean creditFieldsProvided = bo.getCreditPricingMode() != null
            || bo.getCreditInputPerMillion() != null || bo.getCreditCachedInputPerMillion() != null
            || bo.getCreditOutputPerMillion() != null || bo.getCreditPerCall() != null;
        // normalize 会填入默认计费模式和费率，先区分手动提交价格与仅修改启用状态等操作。
        boolean priceProvided = creditFieldsProvided || bo.getCreditMultiplier() != null
            || bo.getUnitPricePerCall() != null || bo.getBillingMode() != null || bo.getServiceFeeRate() != null;
        normalize(bo, false, creditFieldsProvided);
        return TenantHelper.ignore(() -> {
            AiConfig origin = aiConfigMapper.selectById(bo.getConfigId());
            if (origin == null) {
                throw new ServiceException("AI配置不存在");
            }
            // glm53 七审 P2-2：编辑入口补租户访问校验（同 queryById/testConnection 的 F9 口径，
            // 防越权编辑叠加守卫停用别租户的活跃行）
            ensureCanAccessAiConfig(LoginHelper.getTenantId(), origin.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
            // 批B 三审 P0：tenantId 不可改——表单租户与行租户不一致直接拒，且 patch 剥离租户列防行被搬走
            if (StrUtil.isNotBlank(bo.getTenantId()) && !StrUtil.equals(bo.getTenantId(), origin.getTenantId())) {
                throw new ServiceException("不允许修改配置所属租户");
            }
            checkTenantProviderModelUnique(bo.getConfigId(), bo.getTenantId(), bo.getProvider(), bo.getModelName());
            // 批B: 表单带了真钥匙(非空非****)→写接入层(整厂生效); 模型行 inline 列一律不动
            // （requireAccess=false：编辑存量行不强制厂接入已配——停启用/改名等无关钥匙的编辑不误伤）
            upsertAccessFromConfigBo(bo, false);
            AiConfig patch = MapstructUtils.convert(bo, AiConfig.class);
            patch.setTenantId(null);
            // 批3: 换星只走 activate(先摘旧星再置新星),通用编辑一律剥离 is_default——
            // 防并发编辑撞「唯一默认」部分索引(与 J 批同教训,星标语义下复用)
            patch.setIsDefault(null);
            patch.setApiKey(null);
            patch.setBaseUrl(null);
            if (!priceProvided) {
                // 局部编辑不能把原有的按次 0 元改成默认按量计费。
                patch.setBillingMode(null);
                patch.setServiceFeeRate(null);
            }
            boolean modelChanged = !Objects.equals(origin.getProvider(), patch.getProvider())
                || patch.getModelName() != null && !Objects.equals(origin.getModelName(), patch.getModelName());
            boolean updated;
            try {
                if (priceProvided || modelChanged) {
                    writeManualPrice(origin, patch, creditFieldsProvided);
                    updated = true;
                } else {
                    updated = aiConfigMapper.updateById(patch) > 0;
                }
            } catch (DuplicateKeyException e) {
                throw onConfigDuplicateKey(e);
            }
            // 批C 回修（glm53 P1-3 + dsflash P2-2）：「清空=回模型默认」落地——updateById 忽略
            // null，须显式置 NULL 才写得进去；判据用 clearMaxTokens 显式信号而非「BO 没带值」，
            // 免得未来的部分提交调用方（只传 enabled 之类）把存量值静默清掉
            if (updated && Boolean.TRUE.equals(bo.getClearMaxTokens()) && origin.getMaxTokens() != null) {
                aiConfigMapper.update(null, new LambdaUpdateWrapper<AiConfig>()
                    .set(AiConfig::getMaxTokens, null)
                    .eq(AiConfig::getConfigId, bo.getConfigId()));
            }
            // 2026-12-31 拍板 Q1-1：本次保存后变成「启用的可用对话行」且保存前不是（原停用/原非 CHAT/原非对话格式）
            // → 通知助手模块自动追加开放范围（监听器 AFTER_COMMIT：本事务提交成功后才执行）
            if (updated && becameEnabledChat(origin, patch)) {
                eventPublisher.publishEvent(new AiConfigEnabledEvent(origin.getTenantId(), bo.getConfigId()));
            }
            return updated;
        });
    }

    /** 单条 UPDATE 同时修改价格、版本和来源，避免同值免费被误认为从未手改。 */
    private void writeManualPrice(AiConfig origin, AiConfig patch, boolean creditFieldsProvided) {
        String mode = creditFieldsProvided ? patch.getCreditPricingMode() : origin.getCreditPricingMode();
        LambdaUpdateWrapper<AiConfig> write = PricingConfigStore.manualPriceWrite(origin, mode);
        if (creditFieldsProvided) {
            if (AiCreditPricing.hasExplicitPricing(patch)) {
                patch.setCreditMultiplier(BigDecimal.ONE);
            }
            // 模式切换要显式清空旧值。这五列交给 wrapper，避免实体的非空字段重复赋值。
            write.set(AiConfig::getCreditPricingMode, patch.getCreditPricingMode())
                .set(AiConfig::getCreditInputPerMillion, patch.getCreditInputPerMillion())
                .set(AiConfig::getCreditCachedInputPerMillion, patch.getCreditCachedInputPerMillion())
                .set(AiConfig::getCreditOutputPerMillion, patch.getCreditOutputPerMillion())
                .set(AiConfig::getCreditPerCall, patch.getCreditPerCall());
            patch.setCreditPricingMode(null);
            patch.setCreditInputPerMillion(null);
            patch.setCreditCachedInputPerMillion(null);
            patch.setCreditOutputPerMillion(null);
            patch.setCreditPerCall(null);
        }
        if (aiConfigMapper.update(patch, write) != 1) {
            throw new ServiceException("模型价格已发生冲突，请刷新后重试", 409);
        }
    }

    /** 配置行唯一键冲突转人话（批B 起 DuplicateKey 可能来自两个部分唯一索引，按索引名分流） */
    private ServiceException onConfigDuplicateKey(DuplicateKeyException e) {
        String msg = String.valueOf(e.getMessage());
        if (msg.contains("uk_ai_config_tenant_model")) {
            return new ServiceException("该厂商下已存在同名模型，请直接编辑那一行或换个模型名");
        }
        if (msg.contains("uk_ai_config_tenant_default")) {
            // 批8-3 回修（dspro P2-2）：带★行被编辑改 use_type 到已有★的用途时撞部分唯一索引
            return new ServiceException("该用途已有默认模型，请先把原用途的默认星标切换走再改用途");
        }
        return new ServiceException("并发操作冲突，请刷新后重试");
    }

    /**
     * 批B 钥匙路由：配置表单带了真钥匙(非空非****)→upsert 接入层一行(整厂生效)；
     * 没带钥匙时按 requireAccess 决定是否强制厂接入已配——新增行必须配(strict=true，没接入=调不动)；
     * 编辑存量行不强制(false，停启用/改名等无关钥匙的编辑不误伤，无接入则维持行内旧列回退)。
     */
    private void upsertAccessFromConfigBo(AiConfigBo bo, boolean requireAccess) {
        AiProviderAccess access = accessMapper.selectOne(new LambdaQueryWrapper<AiProviderAccess>()
            .eq(AiProviderAccess::getTenantId, bo.getTenantId())
            .eq(AiProviderAccess::getProvider, bo.getProvider())
            .orderByAsc(AiProviderAccess::getId)
            .last("limit 1"));
        boolean realKey = StrUtil.isNotBlank(bo.getApiKey()) && !MASKED_KEY.equals(bo.getApiKey());
        if (access == null) {
            if (!realKey) {
                if (requireAccess) {
                    throw new ServiceException("该厂商首次配置，必须填写 API Key（保存后同厂加模型不用再填）");
                }
                return;
            }
            if (StrUtil.isBlank(bo.getBaseUrl())) {
                // 批1：标准厂商空地址=按官方默认接入（模型表单首配路径同口径）；无预置地址的厂商须手填
                String preset = AiProvider.defaultBaseUrl(bo.getProvider());
                if (preset == null) {
                    throw new ServiceException("该厂商没有预置接口地址，必须填写接口地址");
                }
                bo.setBaseUrl(preset);
            }
            AiProviderAccess entity = new AiProviderAccess();
            entity.setTenantId(bo.getTenantId());
            entity.setProvider(bo.getProvider());
            entity.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(bo.getBaseUrl()), "/"));
            entity.setApiKey(StrUtil.trim(bo.getApiKey()));
            try {
                accessMapper.insert(entity);
            } catch (DuplicateKeyException e) {
                throw new ServiceException("并发冲突：该厂商接入刚被其他人创建，请刷新后重试");
            }
            return;
        }
        if (realKey) {
            AiProviderAccess patch = new AiProviderAccess();
            patch.setId(access.getId());
            patch.setApiKey(StrUtil.trim(bo.getApiKey()));
            if (StrUtil.isNotBlank(bo.getBaseUrl())) {
                patch.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(bo.getBaseUrl()), "/"));
            }
            accessMapper.updateById(patch);
        }
    }

    /**
     * 批B hydrate（两跳取钥第一跳）：接入表优先覆盖行内值，无接入行时保留旧行内列回退
     * （Q5:A 存量兜底——迁移前每厂必有回填接入行，此分支只护「接入行被误删」的极端态）。
     * ChatClientFactory/AssistantModelFactory 等下游继续读 cfg.getApiKey()，零改动。
     */
    private void hydrate(AiConfig config) {
        if (config == null) {
            return;
        }
        // AI 缺口批 Q8(2026-10-14)：接入表取钥改走钥匙池——同厂多把钥匙轮询+冷却+
        // 零余额跳过；池不可用(查询失败/无 enabled 行)回退 id 最小行(与批B 单钥行为
        // 等价，升级零断档)。批B 三审 P1 的 ignore 口径保留(超管跨租户解析场景)。
        AiProviderAccess access = TenantHelper.ignore(() -> {
            AiProviderAccess picked = keyPool.pick(config.getTenantId(), config.getProvider());
            return picked != null ? picked : accessMapper.selectOne(
                new LambdaQueryWrapper<AiProviderAccess>()
                    .eq(AiProviderAccess::getTenantId, config.getTenantId())
                    .eq(AiProviderAccess::getProvider, config.getProvider())
                    .and(w -> w.isNull(AiProviderAccess::getEnabled).or().eq(AiProviderAccess::getEnabled, "1"))
                    .orderByAsc(AiProviderAccess::getId)
                    .last("limit 1"));
        });
        if (access != null) {
            config.setApiKey(access.getApiKey());
            config.setBaseUrl(access.getBaseUrl());
        }
    }

    /** Vo 路径 hydrate（批B）：baseUrl/掩码按接入层覆盖 + accessConfigured 标记（列表✓展示用） */
    private void hydrateVo(List<AiConfigVo> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Map<String, AiProviderAccess> byKey = new LinkedHashMap<>();
        for (AiConfigVo vo : rows) {
            if (vo == null || vo.getTenantId() == null || vo.getProvider() == null) {
                continue;
            }
            String key = vo.getTenantId() + '|' + vo.getProvider();
            if (!byKey.containsKey(key)) {
                // 2026-12-16（Q2 附 K-1）：展示用钥匙与「主钥匙」同口径——启用中 id 最小那把
                // （旧写法 selectOne limit 1 未排序，多钥匙时会取到任意一把，掩码/地址漂移）
                byKey.put(key, keyPool.primaryKey(vo.getTenantId(), vo.getProvider()));
            }
            AiProviderAccess access = byKey.get(key);
            if (access != null) {
                vo.setApiKey(access.getApiKey());
                vo.setBaseUrl(access.getBaseUrl());
                vo.setAccessConfigured(true);
            } else {
                vo.setAccessConfigured(false);
            }
        }
    }

    /** 批量删除 AI 配置。P2 修复（2026-10-09 Q4）：删除集含★默认行时 log.warn 留痕——
     * 此后解析链静默回退「任意可用行」，无此日志则事后无痕迹；不阻断删除
     * （与批3「停用星标行警告不阻断」同口径；前端删除确认框对★行另有前置提示）。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Boolean deleteByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return false;
        }
        TenantHelper.ignore(() -> {
            List<AiConfig> stars = aiConfigMapper.selectList(
                new LambdaQueryWrapper<AiConfig>()
                    .in(AiConfig::getConfigId, ids)
                    .eq(AiConfig::getIsDefault, "1"));
            if (stars != null && !stars.isEmpty()) {
                String names = stars.stream()
                    .map(r -> r.getProvider() + "/" + r.getModelName() + "(" + r.getUseType() + ")")
                    .collect(Collectors.joining("、"));
                log.warn("[AI配置] 删除了默认星标行，接口默认将静默回退到其它可用行：{}（操作人={}）",
                    names, LoginHelper.getUserId());
            }
        });
        return TenantHelper.ignore(() -> aiConfigMapper.deleteByIds(ids) > 0);
    }

    /** 列出支持的厂商预设清单 */
    @Override
    public List<AiProviderPresetVo> presets() {
        return AiProvider.presets();
    }

    /** 测试已保存配置的连通性(短问题探测, 返回成功标志+耗时) */
    @Override
    public AiTestResultVo testConnection(Long configId) {
        AiConfig config = TenantHelper.ignore(() -> aiConfigMapper.selectById(configId));
        if (config == null) {
            throw new ServiceException("AI配置不存在");
        }
        // F9: 校验当前用户能否访问该 config(testConnection 会消耗他人 quota)
        ensureCanAccessAiConfig(LoginHelper.getTenantId(), config.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
        hydrate(config);
        AiTestResultVo result;
        try {
            if (isNonChatFormat(config)) {
                result = probeByFormat(config);
            } else {
                long begin = System.nanoTime();
                String content = chatClientFactory.call(config, "请只回复 JSON: {\"ok\":true}", true, "TEST_CONNECTION");
                long latencyMs = (System.nanoTime() - begin) / 1_000_000;
                result = new AiTestResultVo(true, StrUtil.blankToDefault(content, "连接成功"), latencyMs);
            }
        } catch (Exception e) {
            result = new AiTestResultVo(false, StrUtil.blankToDefault(e.getMessage(), "连接失败"));
        }
        result.setConfigId(configId);
        // Q2-A：单条「测试」与批量体检一样落巡检表（原来只有批量落，单测后徽标不翻新）
        persistHealthRow(config, result);
        return result;
    }

    /**
     * 巡检专用探活（AI 缺口批 Q9，2026-10-14）：与 {@link #testConnection} 同芯（hydrate +
     * 极小调用），差异两点——系统上下文无登录态故跳过 F9 访问校验；配置停用/不存在返回
     * null 由调用方跳过（巡检探停用行只会白花钱且误导徽标）。
     */
    @Override
    public AiTestResultVo patrolProbe(Long configId) {
        AiConfig config = TenantHelper.ignore(() -> aiConfigMapper.selectById(configId));
        if (config == null || !ENABLED.equals(config.getEnabled())) {
            return null;
        }
        hydrate(config);
        try {
            if (isNonChatFormat(config)) {
                return probeByFormat(config);
            }
            long begin = System.nanoTime();
            String content = chatClientFactory.call(config, "请只回复 JSON: {\"ok\":true}", true, "PATROL");
            long latencyMs = (System.nanoTime() - begin) / 1_000_000;
            return new AiTestResultVo(true, StrUtil.blankToDefault(content, "连接成功"), latencyMs);
        } catch (Exception e) {
            return new AiTestResultVo(false, StrUtil.blankToDefault(e.getMessage(), "连接失败"));
        }
    }

    /** Q5-A：非 Chat Completions 格式走专用 1-token 探测（对话主链暂不接入这两种协议）。 */
    private boolean isNonChatFormat(AiConfig config) {
        return com.smartdock.enums.AiApiFormat.of(config.getApiFormat())
            != com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS;
    }

    private AiTestResultVo probeByFormat(AiConfig config) {
        AiProbeBo bo = new AiProbeBo();
        bo.setTenantId(config.getTenantId());
        bo.setProvider(config.getProvider());
        bo.setBaseUrl(config.getBaseUrl());
        bo.setApiKey(config.getApiKey());
        bo.setModelName(config.getModelName());
        bo.setTimeoutSeconds(config.getTimeoutSeconds());
        return providerProbeClient.probeFormat(bo, config.getApiFormat());
    }

    /** 用临时输入探测可用模型清单(SSRF 白名单校验; 批B: 钥匙留空可由接入行补齐) */
    @Override
    public List<AiModelVo> probeModels(AiProbeBo bo) {
        normalizeProbe(bo);
        fillProbeKeyFromAccess(bo);
        assertBaseUrlAllowed(bo);
        return providerProbeClient.listModels(bo);
    }

    /** 用临时输入探测账户余额 */
    @Override
    public AiBalanceVo probeBalance(AiProbeBo bo) {
        normalizeProbe(bo);
        fillProbeKeyFromAccess(bo);
        assertBaseUrlAllowed(bo);
        return providerProbeClient.balance(bo);
    }

    /** 用临时输入探测响应速度 */
    @Override
    public AiTestResultVo probeSpeed(AiProbeBo bo) {
        normalizeProbe(bo);
        fillProbeKeyFromAccess(bo);
        assertBaseUrlAllowed(bo);
        return providerProbeClient.speed(bo);
    }

    /**
     * 批B 探测补钥：apiKey 留空且带 tenantId → 从厂商接入行取钥（同厂加模型不重填钥匙）。
     * 无接入行时保持空钥（探测端自然报鉴权失败，不静默串到别厂）。
     *
     * <p>2026-12-09 数据面审查 P1：只在本探测地址与已保存接入行地址一致时补钥，
     * 否则库里的明文钥会被 Bearer 发往调用者给的任意主机（密钥外送）。</p>
     */
    private void fillProbeKeyFromAccess(AiProbeBo bo) {
        if (StrUtil.isNotBlank(bo.getApiKey()) || StrUtil.isBlank(bo.getTenantId())) {
            return;
        }
        // 批B 三审 P0：补钥前校验当前用户对该租户的访问权（防携带他人 tenantId 免钥读余额/模型清单）
        ensureCanAccessAiConfig(LoginHelper.getTenantId(), bo.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
        // Q8：探测类端点固定主钥匙（enabled 按 id 升序第一行）——语义稳定可解释
        AiProviderAccess access = TenantHelper.ignore(() ->
            keyPool.primaryKey(bo.getTenantId(), bo.getProvider()));
        if (access != null && probeKeyReusable(bo.getBaseUrl(), access.getBaseUrl())) {
            bo.setApiKey(access.getApiKey());
        }
    }

    /** 探测地址与接入行地址是否同一个网关（忽略首尾空白与末尾斜杠，大小写不敏感）。 */
    static boolean probeKeyReusable(String probeBaseUrl, String savedBaseUrl) {
        if (StrUtil.isBlank(probeBaseUrl) || StrUtil.isBlank(savedBaseUrl)) {
            return false;
        }
        return StrUtil.removeSuffix(probeBaseUrl.trim(), "/")
            .equalsIgnoreCase(StrUtil.removeSuffix(savedBaseUrl.trim(), "/"));
    }

    /** 基于已保存配置探测模型(可被 overrideBo 覆盖部分字段) */
    @Override
    public List<AiModelVo> probeSavedModels(Long configId, AiProbeBo overrideBo) {
        AiProbeBo bo = toProbeBoForSavedConfig(loadAccessibleConfig(configId), overrideBo);
        normalizeProbe(bo);
        assertBaseUrlAllowed(bo);
        return providerProbeClient.listModels(bo);
    }

    /** 基于已保存配置探测余额(配置关闭余额查询时返回不可用) */
    @Override
    public AiBalanceVo probeSavedBalance(Long configId, AiProbeBo overrideBo) {
        AiConfig config = loadAccessibleConfig(configId);
        if (!ENABLED.equals(config.getBalanceQueryEnabled())) {
            return new AiBalanceVo(false, "该配置已关闭余额查询", List.of());
        }
        AiProbeBo bo = toProbeBoForSavedConfig(config, overrideBo);
        normalizeProbe(bo);
        assertBaseUrlAllowed(bo);
        return providerProbeClient.balance(bo);
    }

    /** 基于已保存配置探测响应速度 */
    @Override
    public AiTestResultVo probeSavedSpeed(Long configId, AiProbeBo overrideBo) {
        AiProbeBo bo = toProbeBoForSavedConfig(loadAccessibleConfig(configId), overrideBo);
        normalizeProbe(bo);
        assertBaseUrlAllowed(bo);
        return providerProbeClient.speed(bo);
    }

    /**
     * 批量查询多个配置的余额(单条失败仅记录不中断)。
     * 业务批3-②(#13)：每 configId 结果 Redis 缓存 30s（轮询防抖，厂商限流保护）——
     * 前端轮询从 5s 放宽到 30s 后，多个管理员同时开着页面仍会叠加外呼，缓存兜底把
     * 同一 configId 的真实厂商外呼压到 ≥30s 一次；失败结果同样缓存（30s 内不重试，
     * 防失败风暴）。键不带租户前缀（configId 全局雪花唯一，TenantHelper.ignore 裸键）。
     */
    @Override
    public Map<Long, AiBalanceVo> batchSavedBalances(Collection<Long> configIds) {
        Map<Long, AiBalanceVo> result = new LinkedHashMap<>();
        if (configIds == null || configIds.isEmpty()) {
            return result;
        }
        for (Long configId : configIds) {
            // 四席终审 P1 回修(2026-10-12)：F9 校验须在缓存读写之前（防越权命中缓存+失败投毒），
            // 但校验失败改为单条失败 VO + continue——不改成异常上抛（一条已删/无权的 configId
            // 会穿透整批，前端把全部卡片误标"查询失败"；实测轮询载荷混有跨租户 id，非超管每轮必撞）。
            // 失败不写缓存（continue 在缓存写之前），保持 javadoc「单条失败仅记录不中断」语义。
            try {
                loadAccessibleConfig(configId);
            } catch (Exception e) {
                result.put(configId, new AiBalanceVo(false,
                    StrUtil.blankToDefault(e.getMessage(), "无权访问或配置不存在"), List.of()));
                continue;
            }
            String cacheKey = "smartdock:ai:balance:" + configId;
            AiBalanceVo cached = null;
            // 缓存读/写异常不冲整批（终审 P2）：Redis 抖动降级为直查厂商
            try {
                AiBalanceVo hit = TenantHelper.ignore(() ->
                    org.dromara.common.redis.utils.RedisUtils.getCacheObject(cacheKey));
                cached = hit;
            } catch (Exception cacheEx) {
                log.warn("[batchSavedBalances] 余额缓存读失败, 直查厂商: configId={}", configId, cacheEx);
            }
            if (cached != null) {
                result.put(configId, cached);
                continue;
            }
            AiBalanceVo vo;
            try {
                vo = probeSavedBalance(configId, null);
            } catch (Exception e) {
                vo = new AiBalanceVo(false, StrUtil.blankToDefault(e.getMessage(), "余额查询失败"), List.of());
            }
            final AiBalanceVo toCache = vo;
            try {
                TenantHelper.ignore(() -> {
                    org.dromara.common.redis.utils.RedisUtils.setCacheObject(
                        cacheKey, toCache, java.time.Duration.ofSeconds(30));
                    return null;
                });
            } catch (Exception cacheEx) {
                log.warn("[batchSavedBalances] 余额缓存写失败(忽略): configId={}", configId, cacheEx);
            }
            result.put(configId, vo);
        }
        return result;
    }

    /** 取当前租户启用的 AI 配置(任意用途, 缺省行为) */
    @Override
    public AiConfig currentTenantEnabledConfig() {
        return currentTenantEnabledConfig(null);
    }

    /** 取当前租户指定用途启用的 AI 配置(CHAT/EMBEDDING 隔离), 不存在抛业务异常 */
    @Override
    public AiConfig currentTenantEnabledConfig(String useType) {
        // J 批一期(2026-10-08)：委托单点解析器——此前助手路按 configId 升序、单发路按
        // updateTime 倒序各查各的，同租户多条启用时两路选不同行（dev 000000 实锤 6 条启用）。
        // HTTP 路沿袭原语义抛 ServiceException（调用方 catch 该类型降级）
        return resolveEnabledConfig(LoginHelper.getTenantId(), useType);
    }

    /**
     * 单点解析器（J 批一期，2026-10-08；批3 星标化改造；小修包件4 健康闸）：全系统唯一的
     * 「租户当前生效 AI 配置」口径。
     *
     * <p>批3(Q4:A) 起选择序=①★默认行（is_default='1' 且可用）→②回退任意可用行
     * （update_time DESC, config_id DESC——星空缺时管理员最近动过的可用行生效，兼容
     * 「从未点星」的存量租户）。enabled 已是纯状态位（可用性），不再是选择器。
     * 小修包件4 起先在①/②之前剔除「巡检 FAIL 且连败>=2」的死钥匙；全部行都不健康时
     * 放开健康闸按原序取（巡检可能滞后，拒绝服务比 401 更糟）。
     * 含 CNY 闸（拍板 A 上收）：钱包仅支持人民币计费，非 CNY 价格行的模型全系统统一拒
     * （助手路/单发路/嵌入路同闸）；唯一豁免=FIXED_PER_CALL 且按次单价显式为 0
     * （真免费模型，「免费」由单价 0 表达）。</p>
     *
     * <p>异常口径：ServiceException（HTTP 单发路调用方按该类型降级捕获）。助手路/
     * MQ 路由调用方自行转译为各自的专用异常。</p>
     */
    @Override
    public AiConfig resolveEnabledConfig(String tenantId, String useType) {
        // 健康闸(小修包件4): 巡检 FAIL 且连败>=2 的死钥匙先排除——演示库曾出现死钥匙排第一,
        // 追问侧车每轮 401。全排除时回退原序(全部不健康也返回一行, 报错语义不劣化于改动前)。
        java.util.Set<Long> unhealthy = unhealthyConfigIds(tenantId);
        // ① ★默认行优先(partial 索引保证每租户每用途至多一颗星; del_flag 由 MP 逻辑删除自动追加)
        AiConfig config = selectEnabledRow(tenantId, useType, unhealthy, true);
        if (config == null) {
            // ② 星空缺回退: 任意可用行按最近动过排序(Q11 优先级链的接口默认兜底段)
            config = selectEnabledRow(tenantId, useType, unhealthy, false);
        }
        if (config == null && !unhealthy.isEmpty()) {
            // ③ 全部行都不健康: 放开健康闸按原序取(巡检可能滞后, 拒绝服务比 401 更糟)
            config = selectEnabledRow(tenantId, useType, null, true);
            if (config == null) {
                config = selectEnabledRow(tenantId, useType, null, false);
            }
        }
        if (config == null) {
            throw new ServiceException(useType == null
                ? "租户 " + tenantId + " 未启用的 AI 模型配置"
                : "租户 " + tenantId + " 未启用该用途(" + useType + ")的 AI 模型配置");
        }
        enforcePricingGate(config);
        hydrate(config);
        return config;
    }

    /** 启用行查询(件4 抽取): defaultOnly=★默认段, 否则按最近动过兜底; excludeIds=健康闸排除集 */
    private AiConfig selectEnabledRow(String tenantId, String useType,
                                         Collection<Long> excludeIds, boolean defaultOnly) {
        return TenantHelper.ignore(() -> aiConfigMapper.selectOne(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getEnabled, ENABLED)
                .eq(defaultOnly, AiConfig::getIsDefault, "1")
                // useType null=兼容旧 no-arg 语义（任意用途取一条）
                .eq(useType != null, AiConfig::getUseType, useType)
                // Q5：非 Chat Completions 行只做连通测试，不能当对话默认
                .and(w -> w.isNull(AiConfig::getApiFormat)
                    .or().eq(AiConfig::getApiFormat, com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS.name()))
                .notIn(excludeIds != null && !excludeIds.isEmpty(), AiConfig::getConfigId, excludeIds)
                .orderByDesc(AiConfig::getUpdateTime)
                .orderByDesc(AiConfig::getConfigId)
                .last("limit 1")));
    }

    /** 健康闸(件4): 最近一次巡检 FAIL 且连败>=2 的配置——单次抖动不排除, 连败才算死钥匙 */
    private java.util.Set<Long> unhealthyConfigIds(String tenantId) {
        try {
            List<AiModelHealth> rows = TenantHelper.ignore(() ->
                healthMapper.selectList(new LambdaQueryWrapper<AiModelHealth>()
                    .select(AiModelHealth::getConfigId)
                    .eq(AiModelHealth::getTenantId, tenantId)
                    .eq(AiModelHealth::getStatus, "FAIL")
                    .ge(AiModelHealth::getFailStreak, 2)
                    // 三席审查(dspro P2-2): 配置删除后巡检行仍留着, 排除集会无界增长且把
                    // NOT IN 撑大——只认还活着的配置行(逻辑删除口径与查询侧一致)
                    .exists("SELECT 1 FROM ai_config c WHERE c.config_id = ai_model_health.config_id"
                        + " AND c.del_flag = '0'")));
            if (rows == null || rows.isEmpty()) {
                return java.util.Collections.emptySet();
            }
            return rows.stream().map(AiModelHealth::getConfigId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        } catch (Exception ex) {
            // 三席审查(dsflash P2-4): 健康闸是"锦上添花"——巡检表查询失败时退化为无排除,
            // 保住改动前的选路行为, 不让一个附属查询把整条 AI 链路打成不可用
            log.warn("[AI] health gate skipped tenant={} err={}", tenantId, ex.getMessage());
            return java.util.Collections.emptySet();
        }
    }

    /**
     * 后台链配置解析（业务反馈批1015c Q1 拍板A）：后台默认槽（assistant_model_setting.
     * backend_default_config_id，助手管理页「后台 AI 默认」下拉）→ resolveConfigById
     * （行存在/租户匹配/可用 + CNY 闸）；槽未设（null/0）或指向失效（停用/删行/价格缺失）
     * 静默回退 {@link #resolveEnabledConfig}（★默认→最近可用）——后台功能可用性优先于
     * 槽指向，坏槽不炸功能（warn 留痕可排查，三审 P2：debug 在生产日志级别下不可见）。
     * 存量租户槽空=行为与改造前完全一致。
     */
    @Override
    public AiConfig resolveBackendConfig(String tenantId) {
        try {
            Long backendDefault = backendDefaultMapper.findBackendDefault(tenantId);
            if (backendDefault != null && backendDefault > 0) {
                return resolveConfigById(tenantId, backendDefault);
            }
        } catch (Exception e) {
            log.warn("[AiConfig] 后台默认槽失效, 回退接口默认 tenant={}: {}", tenantId, e.getMessage());
        }
        return resolveEnabledConfig(tenantId, "CHAT");
    }

    /** 同 {@link #resolveBackendConfig(String)}，当前登录租户（AiGateway HTTP 路用；TenantHelper 与 Q10 同日口径对齐） */
    @Override
    public AiConfig resolveBackendConfig() {
        return resolveBackendConfig(TenantHelper.getTenantId());
    }

    /** 业务反馈批1015b Q2：最便宜启用行（追问侧车轻快模型）。null=无可用（调用方回退默认链），闸不过也返回 null 不抛 */
    @Override
    public AiConfig resolveCheapestEnabledConfig(String tenantId, String useType) {
        // 健康闸(件4): 死钥匙(FAIL 且连败>=2)先排除; 全排除回退原序
        java.util.Set<Long> unhealthy = unhealthyConfigIds(tenantId);
        AiConfig config = selectCheapestRow(tenantId, useType, unhealthy);
        if (config == null && !unhealthy.isEmpty()) {
            config = selectCheapestRow(tenantId, useType, null);
        }
        if (config == null) {
            return null;
        }
        try {
            enforcePricingGate(config);
        } catch (ServiceException e) {
            return null;
        }
        hydrate(config);
        return config;
    }

    /** 最便宜可用行(件4 抽取): 倍率是项目自己的档位信号（免费×1/flash×2/旗舰×4~6）：倍率低=又轻又省，
     *  NULL 视同 1 且 PG ASC 默认 NULLS LAST 天然排后；同倍率比按次单价，再比最近动过 */
    private AiConfig selectCheapestRow(String tenantId, String useType, Collection<Long> excludeIds) {
        return TenantHelper.ignore(() -> aiConfigMapper.selectOne(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getEnabled, ENABLED)
                .eq(useType != null, AiConfig::getUseType, useType)
                .and(w -> w.isNull(AiConfig::getApiFormat)
                    .or().eq(AiConfig::getApiFormat, com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS.name()))
                .notIn(excludeIds != null && !excludeIds.isEmpty(), AiConfig::getConfigId, excludeIds)
                .orderByAsc(AiConfig::getCreditMultiplier)
                .orderByAsc(AiConfig::getUnitPricePerCall)
                .orderByDesc(AiConfig::getUpdateTime)
                .orderByDesc(AiConfig::getConfigId)
                .last("limit 1")));
    }

    /** 按主键解析指定配置行（批3 Q11 助手默认槽供值）：存在/租户/可用校验 + 同一 CNY 闸 */
    @Override
    public AiConfig resolveConfigById(String tenantId, Long configId) {
        AiConfig config = TenantHelper.ignore(() -> aiConfigMapper.selectById(configId));
        if (config == null || !config.getTenantId().equals(tenantId)) {
            throw new ServiceException("指定的 AI 模型配置不存在");
        }
        if (!ENABLED.equals(config.getEnabled())) {
            throw new ServiceException("指定的 AI 模型配置已停用");
        }
        // G2 三审回修（dspro P2-4）：用途闸——当前调用方（助手对话/后台任务）全按 CHAT 槽
        // 消费；管理员把默认行 useType 改成 EMBEDDING 后若仍放行，对话会跑嵌入模型且徽标不自洽
        if (!"CHAT".equals(config.getUseType())) {
            throw new ServiceException("指定的 AI 模型配置不是对话模型");
        }
        // Q5：Anthropic/Responses 格式尚未接入对话主链，给明确人话而不是 404
        if (com.smartdock.enums.AiApiFormat.of(config.getApiFormat())
            != com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS) {
            throw new ServiceException("该配置使用「"
                + com.smartdock.enums.AiApiFormat.of(config.getApiFormat()).getLabel()
                + "」格式，仅支持连通测试；对话请改用 Chat Completions 兼容端点");
        }
        enforcePricingGate(config);
        hydrate(config);
        return config;
    }

    /**
     * 价格闸（2026-12-29 拍板方案 A 双轨）：有生效订阅的租户看积分价 / 免费 / 旧人民币价可换算；
     * 纯钱包租户仍看人民币价。免费（显式 FREE 或按次单价 0）不查价格表。
     */
    private void enforcePricingGate(AiConfig config) {
        boolean creditTenant = isCreditTenant(config.getTenantId());
        // 先无价目判一次：免费与「积分租户+独立积分价」无需查价格表
        AiPricingGate.Decision quick = AiPricingGate.evaluate(config, creditTenant, null);
        if (quick.selectable()) {
            return;
        }
        AiModelPrice price;
        try {
            price = TenantHelper.ignore(() -> modelPriceService.findEffectivePrice(
                config.getTenantId(), config.getProvider(), config.getModelName()));
        } catch (Exception e) {
            // 批8-3 回修（m3 P1-3）：价格目录 PG 闪断时降级为人话拒绝（与 enrichWithPrice 的
            // 容忍口径不同——这是 AGUI 每请求必经的闸，裸 DataAccessException 会变 500）
            log.warn("[AiPricingGate] 价格查询失败, 降级拒绝 tenant={} model={}: {}",
                config.getTenantId(), config.getModelName(), e.getMessage());
            throw new ServiceException("模型 " + config.getModelName() + " 价格暂时查不到，请稍后重试");
        }
        AiPricingGate.Decision decision = AiPricingGate.evaluate(config, creditTenant, price);
        if (!decision.selectable()) {
            throw new ServiceException("模型 " + config.getModelName() + " " + decision.blockReasonText());
        }
    }

    /** 设为默认(批3 换星语义): 同租户同 use_type 旧默认摘星, 目标行置星——不动 enabled(状态与默认正交) */
    @Override
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public Boolean activate(Long configId) {
        try {
            return TenantHelper.ignore(() -> {
                AiConfig target = aiConfigMapper.selectById(configId);
                if (target == null) {
                    throw new ServiceException("AI配置不存在");
                }
                // m3 七审 P1-7：去 TenantHelper 匹配（超管动态租户下 getTenantId 与行租户错位
                // =「配置不存在或租户不匹配」409 死按钮），改按行租户访问校验
                // （同 testConnection/updateByBo 的 ensureCanAccessAiConfig 口径：本租户或超管放行）
                ensureCanAccessAiConfig(LoginHelper.getTenantId(), target.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
                // 星标只指可用行（Review Focus ⑤）：停用行点星=「默认指向一个调不动的模型」，
                // 语义矛盾；resolver 虽有回退兜底，入口直接拒绝防呆
                if (!ENABLED.equals(target.getEnabled())) {
                    throw new ServiceException("该配置当前已停用，请先恢复可用再设为默认");
                }
                // Q5：非 Chat 格式只用于连通测试，设为默认会让助手全程 404
                if (com.smartdock.enums.AiApiFormat.of(target.getApiFormat())
                    != com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS) {
                    throw new ServiceException("该配置使用「"
                        + com.smartdock.enums.AiApiFormat.of(target.getApiFormat()).getLabel()
                        + "」格式，仅支持连通测试，不能设为默认模型");
                }
                // 1. 同租户同 use_type 的其他配置全部摘星(按用途分组隔离, CHAT/EMBEDDING 互不影响)
                enforceUniqueDefault(target.getTenantId(), target.getUseType(), configId);
                // 2. 目标配置置星
                AiConfig starPatch = new AiConfig();
                starPatch.setConfigId(configId);
                starPatch.setIsDefault("1");
                aiConfigMapper.updateById(starPatch);
                return true;
            });
        } catch (DuplicateKeyException e) {
            // 并发换星撞 uk_ai_config_tenant_default 部分唯一索引（摘星与置星非原子窗），
            // 转人话让重试
            throw new ServiceException("并发操作冲突：另一管理员刚切换了同租户同用途的默认模型，请刷新列表后重试");
        }
    }

    /**
     * 唯一默认守卫（批3 星标化）：同租户同 use_type 除 keepConfigId 外全部摘星。
     * 置 NULL 必须走 LambdaUpdateWrapper.set——MP 对 update 实体 null 字段默认不进 SET。
     */
    private void enforceUniqueDefault(String tenantId, String useType, Long keepConfigId) {
        String effectiveUseType = useType != null ? useType : "CHAT";
        aiConfigMapper.update(null, new LambdaUpdateWrapper<AiConfig>()
            .set(AiConfig::getIsDefault, null)
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getUseType, effectiveUseType)
            .eq(AiConfig::getIsDefault, "1")
            .ne(AiConfig::getConfigId, keepConfigId));
    }

    /** 批量健康检查某租户 AI 配置(单条失败仅记录不中断；业务批4 Q17-A：可选 configIds 子集，空=全部) */
    @Override
    public List<AiTestResultVo> batchHealthCheck(String tenantId, List<Long> configIds) {
        if (StrUtil.isBlank(tenantId)) tenantId = LoginHelper.getTenantId();
        List<AiConfig> configs = aiConfigMapper.selectList(new LambdaQueryWrapper<AiConfig>()
            .eq(AiConfig::getTenantId, tenantId)
            // 业务批4 Q17-A（2026-10-13 拍板）：按 configIds 子集体检（null/空集合=全部，兼容旧调用）
            .in(configIds != null && !configIds.isEmpty(), AiConfig::getConfigId, configIds));
        List<AiTestResultVo> results = new java.util.ArrayList<>();
        for (AiConfig c : configs) {
            try {
                // testConnection 内部已落巡检表（单条/批量同口径），这里只收集结果
                results.add(testConnection(c.getConfigId()));
            } catch (Exception e) {
                AiTestResultVo fail = new AiTestResultVo();
                fail.setConfigId(c.getConfigId());
                fail.setSuccess(false);
                fail.setMessage(c.getModelName() + ": " + e.getMessage());
                persistHealthRow(c, fail);
                results.add(fail);
            }
        }
        return results;
    }

    /**
     * Q2-A（2026-10-23 拍板）：手动体检结果与 04:00 定时巡检写同一张表，
     * 徽标读库即时翻绿——原来只写页面内存，点完体检徽标仍显示上个周期。
     * 成功归零连败、失败累加，与 {@code ModelHealthScheduler.nextStreak} 同口径。
     */
    private void persistHealthRow(AiConfig config, AiTestResultVo result) {
        String tenantId = StrUtil.blankToDefault(config.getTenantId(), LoginHelper.getTenantId());
        if (StrUtil.isBlank(tenantId) || config.getConfigId() == null) {
            return;
        }
        // 巡检落库是探测的副作用，失败只留痕不连带把体检结果打成 500
        try {
            boolean ok = Boolean.TRUE.equals(result.getSuccess());
            AiModelHealth prev = firstHealthRow(tenantId, config.getConfigId());
            java.util.Date now = new java.util.Date();
            String detail = StrUtil.maxLength(StrUtil.blankToDefault(result.getMessage(), ok ? "连接成功" : "连接失败"), 500);
            Integer latency = result.getLatencyMs() == null ? null : result.getLatencyMs().intValue();
            if (prev == null) {
                try {
                    healthMapper.insert(newHealthRow(config, tenantId, ok, latency, detail, healthStreak(ok, null), now));
                } catch (org.springframework.dao.DuplicateKeyException e) {
                    // 与 04:00 巡检并发首插：对方已建行 → 改为更新那一行，别让重复键冒成探测失败
                    AiModelHealth raced = firstHealthRow(tenantId, config.getConfigId());
                    if (raced == null) {
                        throw e;
                    }
                    updateHealthRow(raced, config, ok, latency, detail, healthStreak(ok, raced.getFailStreak()), now);
                }
            } else {
                updateHealthRow(prev, config, ok, latency, detail, healthStreak(ok, prev.getFailStreak()), now);
            }
        } catch (Exception e) {
            log.warn("[AiConfig] 巡检结果落库失败, 不影响体检结果 configId={}: {}", config.getConfigId(), e.getMessage());
        }
    }

    /** 取该配置唯一健康行（并发下可能短暂多行，取 id 最小的一行而不是让 selectOne 抛异常） */
    private AiModelHealth firstHealthRow(String tenantId, Long configId) {
        List<AiModelHealth> rows = healthMapper.selectList(new LambdaQueryWrapper<AiModelHealth>()
            .eq(AiModelHealth::getTenantId, tenantId)
            .eq(AiModelHealth::getConfigId, configId)
            .orderByAsc(AiModelHealth::getId)
            .last("LIMIT 1"));
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    private AiModelHealth newHealthRow(AiConfig config, String tenantId, boolean ok,
                                         Integer latency, String detail, int streak, java.util.Date now) {
        AiModelHealth row = new AiModelHealth();
        row.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        row.setTenantId(tenantId);
        row.setConfigId(config.getConfigId());
        row.setProvider(config.getProvider());
        row.setModelName(config.getModelName());
        row.setStatus(ok ? "OK" : "FAIL");
        row.setLatencyMs(latency);
        row.setDetail(detail);
        row.setFailStreak(streak);
        row.setCheckTime(now);
        row.setCreateTime(now);
        return row;
    }

    private void updateHealthRow(AiModelHealth row, AiConfig config, boolean ok,
                                 Integer latency, String detail, int streak, java.util.Date now) {
        row.setProvider(config.getProvider());
        row.setModelName(config.getModelName());
        row.setStatus(ok ? "OK" : "FAIL");
        row.setLatencyMs(latency);
        row.setDetail(detail);
        row.setFailStreak(streak);
        row.setCheckTime(now);
        healthMapper.updateById(row);
    }

    /** Q2-A 纯函数：探活结果 × 上次连败数 → 新连败数（与 ModelHealthScheduler.nextStreak 同口径） */
    static int healthStreak(boolean ok, Integer prevStreak) {
        if (ok) {
            return 0;
        }
        return prevStreak == null ? 1 : prevStreak + 1;
    }

    /** Q3-A：最近一次成功调用过的模型（默认缺失时用户侧沿用上次选择） */
    @Override
    public Long latestUsedConfigId(String tenantId) {
        String tid = StrUtil.isBlank(tenantId) ? LoginHelper.getTenantId() : tenantId;
        if (StrUtil.isBlank(tid)) {
            return null;
        }
        return usageMapper.latestUsedConfigId(tid);
    }

    /** 构造分页查询条件(按租户/厂商/启用/模型名过滤) */
    private LambdaQueryWrapper<AiConfig> buildWrapper(AiConfigBo bo) {
        LambdaQueryWrapper<AiConfig> w = new LambdaQueryWrapper<>();
        w.eq(StrUtil.isNotBlank(bo.getTenantId()), AiConfig::getTenantId, bo.getTenantId());
        w.eq(StrUtil.isNotBlank(bo.getProvider()), AiConfig::getProvider, bo.getProvider());
        w.eq(StrUtil.isNotBlank(bo.getEnabled()), AiConfig::getEnabled, bo.getEnabled());
        w.like(StrUtil.isNotBlank(bo.getModelName()), AiConfig::getModelName, bo.getModelName());
        w.orderByAsc(AiConfig::getTenantId).orderByAsc(AiConfig::getProvider);
        return w;
    }

    /** 规范化配置 BO 并校验合法性(厂商/temperature/超时/上下文窗口/计费模式/积分定价/API Key) */
    private void normalize(AiConfigBo bo, boolean add, boolean creditFieldsProvided) {
        if (!AiProvider.supported(bo.getProvider())) {
            throw new ServiceException("暂不支持该模型厂商");
        }
        // Q5-A：接口格式三选一，非法值直接拒；新增缺省 Chat Completions，
        // 编辑未带该字段时保持 null（updateById 忽略 null=部分更新语义，
        // 防只改 enabled 的部分提交把 Anthropic 配置静默改回默认格式）
        if (StrUtil.isNotBlank(bo.getApiFormat())) {
            if (!com.smartdock.enums.AiApiFormat.supported(bo.getApiFormat())) {
                throw new ServiceException("不支持的接口格式，请选择 Chat Completions / Anthropic Messages / Responses");
            }
            bo.setApiFormat(com.smartdock.enums.AiApiFormat.of(bo.getApiFormat()).name());
        } else if (add) {
            bo.setApiFormat(com.smartdock.enums.AiApiFormat.CHAT_COMPLETIONS.name());
        }
        bo.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(bo.getBaseUrl()), "/"));
        bo.setModelName(StrUtil.trim(bo.getModelName()));
        // 批3(Q4:A): 新增缺省=可用（配好即用，不再有「唯一启用」约束）；默认星标与可用性解耦，
        // 新增行不带星（自动路径仍解析到既有★或最近可用行），换星走 activate。
        // 编辑未传 enabled 时保持原值（updateById 忽略 null）。
        bo.setEnabled(StrUtil.blankToDefault(bo.getEnabled(), add ? ENABLED : bo.getEnabled()));
        if (bo.getTemperature() == null) {
            bo.setTemperature(0.2D);
        }
        if (bo.getTimeoutSeconds() == null) {
            bo.setTimeoutSeconds(60);
        }
        if (bo.getContextWindow() == null) {
            bo.setContextWindow(128000);
        }
        if (bo.getTemperature() < 0 || bo.getTemperature() > 2) {
            throw new ServiceException("temperature 必须在 0 到 2 之间");
        }
        if (bo.getTimeoutSeconds() < 5 || bo.getTimeoutSeconds() > 300) {
            throw new ServiceException("超时时间必须在 5 到 300 秒之间");
        }
        if (bo.getContextWindow() < 1024 || bo.getContextWindow() > 2_000_000) {
            throw new ServiceException("上下文窗口必须在 1024 到 2000000 token 之间");
        }
        // 批C 回修（glm53 P1-1 双保险）：maxTokens 范围与 BO 注解同限——注解只盖
        // @Validated(Add/Edit) 端点，内部调用/历史调用方绕过控制器时这道兜底
        if (bo.getMaxTokens() != null && (bo.getMaxTokens() < 256 || bo.getMaxTokens() > 131072)) {
            throw new ServiceException("最大输出必须在 256 到 131072 token 之间");
        }
        bo.setBalanceQueryEnabled(StrUtil.blankToDefault(bo.getBalanceQueryEnabled(), ENABLED));
        bo.setBillingMode(StrUtil.blankToDefault(bo.getBillingMode(), BILLING_MODE_OFFICIAL_TOKEN));
        // 业务批4 Q4：白名单放行第三种收法 OFFICIAL_PLUS_FEE（官方 token 价＋每次固定服务费）
        if (!BILLING_MODE_OFFICIAL_TOKEN.equals(bo.getBillingMode())
            && !BILLING_MODE_FIXED_PER_CALL.equals(bo.getBillingMode())
            && !BILLING_MODE_OFFICIAL_PLUS_FEE.equals(bo.getBillingMode())) {
            // 批I 零技术词：旧文案英文枚举直出，业务人员看不懂该填什么
            throw new ServiceException("计费模式无效：只能选「按用量计费」「按次计费」或「官方价＋每次服务费」");
        }
        if (bo.getServiceFeeRate() == null) {
            bo.setServiceFeeRate(BigDecimal.ZERO);
        }
        if (bo.getServiceFeeRate().compareTo(BigDecimal.ZERO) < 0 || bo.getServiceFeeRate().compareTo(new BigDecimal("1000")) > 0) {
            throw new ServiceException("服务技术费率必须在 0 到 1000 之间");
        }
        if (add || creditFieldsProvided) {
            normalizeCreditPricing(bo);
        }
        // 批B: API Key 是否必填改由 upsertAccessFromConfigBo 判定——该厂商已有接入行则加模型免填,
        // 首次配置必须填(引导语指向「同厂加模型不用再填」)
    }

    /** 积分定价校验：模式三选一或未填；非负；按量必须有输入/输出，按次必须有每次积分，免费不带数值 */
    private void normalizeCreditPricing(AiConfigBo bo) {
        String mode = AiCreditPricing.normalizeMode(bo.getCreditPricingMode());
        if (mode != null && !AiCreditPricing.isKnownMode(mode)) {
            throw new ServiceException("积分定价方式无效：只能选「按量」「按次」「免费」或留空（按人民币价换算）");
        }
        requireNonNegative(bo.getCreditInputPerMillion(), "输入积分价");
        requireNonNegative(bo.getCreditCachedInputPerMillion(), "缓存输入积分价");
        requireNonNegative(bo.getCreditOutputPerMillion(), "输出积分价");
        requireNonNegative(bo.getCreditPerCall(), "按次积分价");
        if (AiCreditPricing.MODE_TOKEN.equals(mode)) {
            if (bo.getCreditInputPerMillion() == null || bo.getCreditOutputPerMillion() == null) {
                throw new ServiceException("按量积分价必须填写「输入」和「输出」两个积分（每百万 token）");
            }
            bo.setCreditPerCall(null);
        } else if (AiCreditPricing.MODE_PER_CALL.equals(mode)) {
            if (bo.getCreditPerCall() == null) {
                throw new ServiceException("按次积分价必须填写「每次扣多少积分」");
            }
            bo.setCreditInputPerMillion(null);
            bo.setCreditCachedInputPerMillion(null);
            bo.setCreditOutputPerMillion(null);
        } else {
            // FREE 或未填：不带数值，避免切换模式后旧数字残留
            bo.setCreditInputPerMillion(null);
            bo.setCreditCachedInputPerMillion(null);
            bo.setCreditOutputPerMillion(null);
            bo.setCreditPerCall(null);
        }
        bo.setCreditPricingMode(mode);
    }

    private static void requireNonNegative(BigDecimal value, String label) {
        if (value != null && value.signum() < 0) {
            throw new ServiceException(label + "不能为负数");
        }
    }

    /** 规范化临时探测 BO 字段并校验温度/超时合法性 */
    private void normalizeProbe(AiProbeBo bo) {
        if (!AiProvider.supported(bo.getProvider())) {
            throw new ServiceException("暂不支持该模型厂商");
        }
        bo.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(bo.getBaseUrl()), "/"));
        bo.setApiKey(StrUtil.trim(bo.getApiKey()));
        bo.setModelName(StrUtil.trim(bo.getModelName()));
        if (bo.getTimeoutSeconds() == null) {
            bo.setTimeoutSeconds(60);
        }
        if (bo.getTemperature() == null) {
            bo.setTemperature(0.2D);
        }
        if (bo.getTimeoutSeconds() < 5 || bo.getTimeoutSeconds() > 300) {
            throw new ServiceException("超时时间必须在 5 到 300 秒之间");
        }
        if (bo.getTemperature() < 0 || bo.getTemperature() > 2) {
            throw new ServiceException("temperature 必须在 0 到 2 之间");
        }
    }

    /**
     * SSRF 防御: probe 请求的 baseUrl 必须命中指定 provider 的预置域名白名单 (B1, 见
     * 内部审计 DCS_AUDIT_2026_06_22 的 B1 条)。拒绝内网/环回/链路本地/非 https, 防止探测内网或
     * 通过 bearerAuth 投递 API Key 到攻击者服务器。
     */
    private void assertBaseUrlAllowed(AiProbeBo bo) {
        AiProvider provider;
        try {
            provider = AiProvider.valueOf(bo.getProvider().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ServiceException("暂不支持该模型厂商");
        }
        if (!AiProviderProbeClient.isBaseUrlAllowed(provider, bo.getBaseUrl())) {
            // 批I 零技术词：旧文案 baseUrl 技术词直出
            throw new ServiceException("接口地址不在该厂商允许的范围内（或指向内网地址），已拒绝自动探测");
        }
    }

    /** 校验同租户+厂商+模型名唯一(排除自身)。批B 多模型解禁: 同厂多行合法, 同厂同模型防重 */
    private void checkTenantProviderModelUnique(Long configId, String tenantId, String provider, String modelName) {
        AiConfig exists = aiConfigMapper.selectOne(new LambdaQueryWrapper<AiConfig>()
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getProvider, provider)
            .eq(AiConfig::getModelName, modelName), false);
        if (exists != null && !Objects.equals(exists.getConfigId(), configId)) {
            throw new ServiceException("该厂商下已存在同名模型 " + provider + "/" + modelName + "，请直接编辑那一行或换个模型名");
        }
    }

    /** mask 配置 VO 的 API Key 并补全 providerName */
    private void mask(AiConfigVo vo) {
        vo.setApiKeyMask(maskApiKeyForDisplay(vo.getApiKey()));
        vo.setApiKey(MASKED_KEY);
        // Q7: 顺便填充 providerName, 前端免字典映射
        if (vo.getProvider() != null) {
            try {
                AiProvider p = AiProvider.valueOf(vo.getProvider());
                vo.setProviderName(p.getLabel());
            } catch (IllegalArgumentException e) {
                // 未知 provider(自定义/历史数据), 保留原 provider 字符串作为 name
                vo.setProviderName(vo.getProvider());
            }
        }
    }

    /** 加载并校验当前用户可访问的配置实体(跨租户拒绝; 批B 起出参已 hydrate 接入层钥匙) */
    private AiConfig loadAccessibleConfig(Long configId) {
        AiConfig config = TenantHelper.ignore(() -> aiConfigMapper.selectById(configId));
        if (config == null) {
            throw new ServiceException("AI配置不存在");
        }
        ensureCanAccessAiConfig(LoginHelper.getTenantId(), config.getTenantId(), permissionService.isPlatformAdmin(LoginHelper.getUserId()));
        hydrate(config);
        return config;
    }

    /** 把 API Key 脱敏为前 7 位 + **** + 后 3 位的形式(短 key 直接返回 ****) */
    public static String maskApiKeyForDisplay(String apiKey) {
        if (StrUtil.isBlank(apiKey)) {
            return MASKED_KEY;
        }
        String trimmed = StrUtil.trim(apiKey);
        if (trimmed.length() <= 10) {
            return MASKED_KEY;
        }
        return trimmed.substring(0, 7) + MASKED_KEY + trimmed.substring(trimmed.length() - 3);
    }

    /** 把已保存配置转换为探测 BO(无 override) */
    public static AiProbeBo toProbeBoForSavedConfig(AiConfig config) {
        return toProbeBoForSavedConfig(config, null);
    }

    /** 把已保存配置转换为探测 BO, 并用 overrideBo 覆盖非空字段 */
    public static AiProbeBo toProbeBoForSavedConfig(AiConfig config, AiProbeBo overrideBo) {
        AiProbeBo bo = new AiProbeBo();
        bo.setProvider(config.getProvider());
        bo.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(config.getBaseUrl()), "/"));
        bo.setApiKey(StrUtil.trim(config.getApiKey()));
        bo.setModelName(StrUtil.trim(config.getModelName()));
        bo.setTemperature(config.getTemperature() == null ? 0.2D : config.getTemperature());
        bo.setTimeoutSeconds(config.getTimeoutSeconds() == null ? 60 : config.getTimeoutSeconds());
        if (overrideBo != null) {
            if (StrUtil.isNotBlank(overrideBo.getProvider())) {
                bo.setProvider(StrUtil.trim(overrideBo.getProvider()));
            }
            if (StrUtil.isNotBlank(overrideBo.getBaseUrl())) {
                bo.setBaseUrl(StrUtil.removeSuffix(StrUtil.trim(overrideBo.getBaseUrl()), "/"));
            }
            if (StrUtil.isNotBlank(overrideBo.getModelName())) {
                bo.setModelName(StrUtil.trim(overrideBo.getModelName()));
            }
            if (overrideBo.getTemperature() != null) {
                bo.setTemperature(overrideBo.getTemperature());
            }
            if (overrideBo.getTimeoutSeconds() != null) {
                bo.setTimeoutSeconds(overrideBo.getTimeoutSeconds());
            }
        }
        return bo;
    }

    /**
     * 2026-12-31 拍板 Q1-1 纯函数：这一行算不算「即可用的对话行」（能进助手开放白名单）——
     * enabled='1' + useType 空按默认 CHAT + apiFormat 空按 Chat Completions 兼容口径。
     */
    static boolean chatReadyRow(String enabled, String useType, String apiFormat) {
        if (!ENABLED.equals(enabled)) {
            return false;
        }
        if (StrUtil.isNotBlank(useType) && !"CHAT".equals(useType)) {
            return false;
        }
        return StrUtil.isBlank(apiFormat) || AiApiFormat.CHAT_COMPLETIONS.name().equals(apiFormat);
    }

    /**
     * 2026-12-31 拍板 Q1-1 纯函数：updateByBo 保存后要不要发「模型已可用」事件——
     * 生效值（origin 与 patch 合并，patch 空字段保持原值）是启用的对话行，且原行不是
     * 可用对话行（原停用/原非 CHAT/原非 Chat Completions 格式）才发，避免每次普通编辑都重复通知。
     */
    static boolean becameEnabledChat(AiConfig origin, AiConfig patch) {
        if (origin == null || patch == null) {
            return false;
        }
        String effectiveEnabled = StrUtil.isNotBlank(patch.getEnabled()) ? patch.getEnabled() : origin.getEnabled();
        String effectiveUseType = StrUtil.isNotBlank(patch.getUseType()) ? patch.getUseType() : origin.getUseType();
        String effectiveApiFormat = StrUtil.isNotBlank(patch.getApiFormat()) ? patch.getApiFormat() : origin.getApiFormat();
        if (!chatReadyRow(effectiveEnabled, effectiveUseType, effectiveApiFormat)) {
            return false;
        }
        return !chatReadyRow(origin.getEnabled(), origin.getUseType(), origin.getApiFormat());
    }

    /**
     * 校验当前用户能否访问指定 AI 配置 (内部审计 DCS_AUDIT_2026_06_22 的 F9 条)。
     *
     * <p>背景: queryById/testConnection 用 TenantHelper.ignore 跨租户读, 普通租户管理员
     * 可枚举 configId 读他人配置。修复: 抽纯函数, 在 service 入口校验。</p>
     *
     * <p>语义: 超管(superadmin) 可跨租户维护; 普通用户只能访问 tenantId 匹配自己的 config;
     * 当前用户无 tenantId 上下文 → 一律拒绝(防绕过)。</p>
     */
    public static void ensureCanAccessAiConfig(String myTenantId, String configTenantId, boolean isSuperAdmin) {
        if (isSuperAdmin) {
            return;
        }
        if (myTenantId == null) {
            throw new ServiceException("无租户上下文, 禁止访问 AI 配置");
        }
        if (configTenantId == null || !myTenantId.equals(configTenantId)) {
            throw new ServiceException("无权访问其他租户的 AI 配置");
        }
    }
}
