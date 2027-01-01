package com.smartdock.controller;

import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.aibilling.service.PricingCenterService;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import jakarta.validation.constraints.NotEmpty;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.web.core.BaseController;
import com.smartdock.aibilling.domain.bo.AiProviderRateBo;
import com.smartdock.aibilling.domain.vo.AiProviderRateVo;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.domain.AiModelHealth;
import com.smartdock.domain.bo.AiConfigBo;
import com.smartdock.domain.bo.AiProbeBo;
import com.smartdock.domain.bo.AiProviderAccessBo;
import com.smartdock.domain.bo.DetectPriceBo;
import com.smartdock.domain.vo.AiBalanceVo;
import com.smartdock.domain.vo.AiConfigAvailableVo;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.domain.vo.AiModelVo;
import com.smartdock.domain.vo.AiProviderAccessVo;
import com.smartdock.domain.vo.AiProviderDeleteVo;
import com.smartdock.domain.vo.AiProviderPresetVo;
import com.smartdock.domain.vo.AiProviderTemplateVo;
import com.smartdock.domain.vo.AiTestResultVo;
import com.smartdock.enums.AiApiFormat;
import com.smartdock.enums.AiProviderTemplates;
import com.smartdock.mapper.AiModelHealthMapper;
import com.smartdock.service.IAiConfigService;
import com.smartdock.service.IAiProviderAccessService;
import com.smartdock.service.support.AiPriceAutoDetectService;
import com.smartdock.domain.vo.AiPriceDetectResult;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import com.smartdock.shared.module.web.ModuleEndpoint;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.system.domain.bo.SysDictDataBo;
import org.dromara.system.domain.vo.SysDictDataVo;
import org.dromara.system.service.ISysDictDataService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 模型配置 Controller。
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/ai-config")
@ModuleEndpoint("core")
public class AiConfigController extends BaseController {

    private final IAiConfigService aiConfigService;
    private final ISysDictDataService dictDataService;
    private final AiPriceAutoDetectService priceAutoDetectService;
    /** 厂商接入（批B：钥匙单一真源） */
    private final IAiProviderAccessService providerAccessService;

    /** AI 缺口批 Q9：巡检健康只读（模型列表徽标） */
    private final AiModelHealthMapper modelHealthMapper;

    /** Q22-1：统一租户上下文（平台管理员动态租户优先、非平台强制登录租户） */
    private final TenantContext tenantContext;

    /** 模型倍率展示（2026-12-17 模型倍率板）：厂商倍率读写 */
    private final IAiModelRateService modelRateService;

    /**
     * 分页查询。
     *
     * @param bo         AI 配置查询条件
     * @param pageQuery 分页参数
     * @return 分页的 AI 配置列表
     */
    /** Q4-1（2026-12-26）：普通成员只走 /available 窄接口；管理端 /list 不再向仅有 ai-config:query 的成员开放。
     *  写/测试/探针仍 @OwnerOnly + ai:edit/add/remove。非超管租户行由 queryPageList 强制收窄到本租户。 */
    @SaCheckPermission("smartdock:ai:list")
    @GetMapping("/list")
    public TableDataInfo<AiConfigVo> list(AiConfigBo bo, PageQuery pageQuery) {
        return aiConfigService.queryPageList(bo, pageQuery);
    }

    /**
     * 工作台「模型设置」普通成员只读可用模型（2026-12-26 拍板 Q4-1）：
     * 仅当前登录租户可用行白名单出参（无钥匙/地址/价格/接入状态），成员凭 agentws:workspace:use 可读。
     */
    @SaCheckPermission(value = {"smartdock:ai:list", "smartdock:ai-config:query", "agentws:workspace:use"}, mode = SaMode.OR)
    @GetMapping("/available")
    public R<List<AiConfigAvailableVo>> available() {
        return R.ok(aiConfigService.listAvailableModels(tenantContext.resolveTenantId()));
    }

    /**
     * 详情。
     *
     * @param configId AI 配置ID
     * @return AI 配置详情数据
     */
    @SaCheckPermission("smartdock:ai:query")
    @GetMapping("/{configId:\\d+}")
    public R<AiConfigVo> getInfo(@PathVariable Long configId) {
        return R.ok(aiConfigService.queryById(configId));
    }

    /**
     * 取内置厂商预设(含 baseUrl/默认参数, 供新增配置时下拉选择)。
     * 只读目录数据, 积分套餐页(租户管理员, 持 smartdock:ai-config:query)也要拉取——
     * 2026-10-16 P0 修复: 原来只认 smartdock:ai:list, 租户管理员打开积分套餐厂商卡静默降级成英文代码。
     */
    @SaCheckPermission(value = {"smartdock:ai:list", "smartdock:ai-config:query"}, mode = SaMode.OR)
    @GetMapping("/presets")
    public R<List<AiProviderPresetVo>> presets() {
        return R.ok(aiConfigService.presets());
    }

    /**
     * Q5-A（2026-10-23 拍板）：厂商模板库（2026-12-09 加 Magpie 后共 21 条）——选厂商自动预填地址/格式/模型清单。
     */
    @SaCheckPermission(value = {"smartdock:ai:list", "smartdock:ai-config:query"}, mode = SaMode.OR)
    @GetMapping("/templates")
    public R<List<AiProviderTemplateVo>> templates() {
        return R.ok(AiProviderTemplates.list());
    }

    /**
     * Q5-A：三种接口格式（value/label/path），前端下拉与请求体预览共用一份口径。
     */
    @SaCheckPermission(value = {"smartdock:ai:list", "smartdock:ai-config:query"}, mode = SaMode.OR)
    @GetMapping("/api-formats")
    public R<List<Map<String, String>>> apiFormats() {
        return R.ok(Arrays.stream(AiApiFormat.values())
            .map(f -> Map.of("value", f.name(), "label", f.getLabel(), "path", f.getPath()))
            .toList());
    }

    /**
     * AI 模型厂商字典(从 sys_dict_data ai_provider 加载, 供前端下拉)。
     *
     * @return 厂商字典数据列表
     */
    @SaCheckPermission("smartdock:ai:list")
    @GetMapping("/provider-dicts")
    public R<List<SysDictDataVo>> providerDicts() {
        SysDictDataBo query = new SysDictDataBo();
        query.setDictType("ai_provider");
        return R.ok(dictDataService.selectDictDataList(query));
    }

    /**
     * 智能识别计费参数(从官方文档 URL 抓取 + 正则/AI 提取)。
     *
     * @param bo 计费参数识别请求(厂商/模型名/文档地址)
     * @return 计费参数识别结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-识别计费", businessType = BusinessType.OTHER)
    @PostMapping("/detect-price")
    public R<AiPriceDetectResult> detectPrice(@RequestBody DetectPriceBo bo) {
        return R.ok(priceAutoDetectService.detect(bo.getProvider(), bo.getModelName(), bo.getSourceUrl()));
    }

    /**
     * 新增。
     *
     * @param bo AI 配置业务对象
     * @return 新建记录的ID
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:add")
    @Log(title = "SmartDock AI配置", businessType = BusinessType.INSERT, excludeParamNames = "apiKey")
    @RepeatSubmit
    @PostMapping
    @Lock4j(name = PricingCenterService.WRITE_LOCK)
    public R<Long> add(@Validated(AddGroup.class) @RequestBody AiConfigBo bo) {
        return R.ok(aiConfigService.insertByBo(bo));
    }

    /**
     * 修改。
     *
     * @param bo AI 配置业务对象
     * @return 操作结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置", businessType = BusinessType.UPDATE, excludeParamNames = "apiKey")
    @RepeatSubmit
    // 2026-10-16 PUT/DELETE→POST（铁律#21：WAF 只放行 GET/POST）
    @PostMapping("/edit")
    @Lock4j(name = PricingCenterService.WRITE_LOCK)
    public R<Void> edit(@Validated(EditGroup.class) @RequestBody AiConfigBo bo) {
        return toAjax(aiConfigService.updateByBo(bo));
    }

    /**
     * 测试已存配置连通性(实际调用一次模型, 返回延迟/成功标志)。
     *
     * @param configId AI 配置ID
     * @return 连通性测试结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-连接测试", businessType = BusinessType.OTHER)
    @PostMapping("/{configId:\\d+}/test")
    public R<AiTestResultVo> test(@PathVariable Long configId) {
        return R.ok(aiConfigService.testConnection(configId));
    }

    /**
     * 按临时参数探测可用模型列表(未保存前自测, 调用厂商 /models 接口)。
     *
     * @param bo AI 探测临时参数
     * @return 可用模型列表
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-探测模型", businessType = BusinessType.OTHER, excludeParamNames = "apiKey")
    @PostMapping("/probe/models")
    public R<List<AiModelVo>> probeModels(@Validated @RequestBody AiProbeBo bo) {
        return R.ok(aiConfigService.probeModels(bo));
    }

    /**
     * 按临时参数探测账户余额(未保存前自测)。
     *
     * @param bo AI 探测临时参数
     * @return 账户余额探测结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-探测余额", businessType = BusinessType.OTHER, excludeParamNames = "apiKey")
    @PostMapping("/probe/balance")
    public R<AiBalanceVo> probeBalance(@Validated @RequestBody AiProbeBo bo) {
        return R.ok(aiConfigService.probeBalance(bo));
    }

    /**
     * 按临时参数探测响应速度(TPS/首字延迟, 未保存前自测)。
     *
     * @param bo AI 探测临时参数
     * @return 响应速度探测结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-探测速度", businessType = BusinessType.OTHER, excludeParamNames = "apiKey")
    @PostMapping("/probe/speed")
    public R<AiTestResultVo> probeSpeed(@Validated @RequestBody AiProbeBo bo) {
        return R.ok(aiConfigService.probeSpeed(bo));
    }

    /**
     * 用已存配置(apiKey 走密文)探测可用模型列表。
     *
     * @param configId AI 配置ID
     * @param bo       可选的探测覆盖参数
     * @return 可用模型列表
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-探测模型(已存)", businessType = BusinessType.OTHER, excludeParamNames = "apiKey")
    @PostMapping("/{configId:\\d+}/probe/models")
    public R<List<AiModelVo>> probeSavedModels(@PathVariable Long configId, @RequestBody(required = false) AiProbeBo bo) {
        return R.ok(aiConfigService.probeSavedModels(configId, bo));
    }

    /**
     * 用已存配置探测账户余额。
     *
     * @param configId AI 配置ID
     * @param bo       可选的探测覆盖参数
     * @return 账户余额探测结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-探测余额(已存)", businessType = BusinessType.OTHER, excludeParamNames = "apiKey")
    @PostMapping("/{configId:\\d+}/probe/balance")
    public R<AiBalanceVo> probeSavedBalance(@PathVariable Long configId, @RequestBody(required = false) AiProbeBo bo) {
        return R.ok(aiConfigService.probeSavedBalance(configId, bo));
    }

    /**
     * 用已存配置探测响应速度(TPS/首字延迟)。
     *
     * @param configId AI 配置ID
     * @param bo       可选的探测覆盖参数
     * @return 响应速度探测结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-探测速度(已存)", businessType = BusinessType.OTHER, excludeParamNames = "apiKey")
    @PostMapping("/{configId:\\d+}/probe/speed")
    public R<AiTestResultVo> probeSavedSpeed(@PathVariable Long configId, @RequestBody(required = false) AiProbeBo bo) {
        return R.ok(aiConfigService.probeSavedSpeed(configId, bo));
    }

    /**
     * 批量查询已存配置的余额(列表页展示用, 按 configId 映射)。
     *
     * @param configIds AI 配置ID列表
     * @return 配置ID到余额信息的映射
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:list")
    @PostMapping("/balances")
    public R<Map<Long, AiBalanceVo>> balances(@RequestBody List<Long> configIds) {
        return R.ok(aiConfigService.batchSavedBalances(configIds));
    }

    /**
     * 一键切换活跃配置(CC Switch 核心功能)。
     * 同租户仅一条 enabled='1', 其余自动停用。
     *
     * @param configId AI 配置ID
     * @return 操作结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-切换活跃", businessType = BusinessType.UPDATE)
    @PostMapping("/{configId:\\d+}/activate")
    public R<Void> activate(@PathVariable Long configId) {
        // 七审 m3 P1-7：去 TenantHelper 传参匹配（超管动态租户下 getTenantId 与行租户错位
        // =OpenCode 铺开实锤 409 死按钮），服务层按行租户 ensureCanAccessAiConfig 校验
        return toAjax(aiConfigService.activate(configId));
    }

    /**
     * 批量健康检查(对当前租户配置逐个 testConnection)。
     * 业务批4 Q17-A（2026-10-13 拍板）：body 可带 configIds 子集（null/空数组=全部）。
     *
     * @param configIds 可选的配置ID数组
     * @return 健康检查结果列表
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:list")
    @PostMapping("/health-check")
    public R<List<AiTestResultVo>> healthCheck(@RequestBody(required = false) List<Long> configIds) {
        return R.ok(aiConfigService.batchHealthCheck(null, configIds));
    }

    /**
     * AI 缺口批 Q9（2026-10-14）：本租户各配置最新巡检健康行（模型列表徽标数据源）。
     * 04:00 巡检落库，此处只读——无行=从未巡检（徽标显示未知）。
     */
    @SaCheckPermission("smartdock:ai:list")
    @GetMapping("/health/latest")
    public R<Map<Long, AiModelHealth>> latestHealth() {
        String tenantId = tenantContext.resolveTenantId();
        Map<Long, AiModelHealth> byConfig = new LinkedHashMap<>();
        for (AiModelHealth row : modelHealthMapper.selectList(
            new LambdaQueryWrapper<AiModelHealth>()
                .eq(AiModelHealth::getTenantId, tenantId)
                .orderByDesc(AiModelHealth::getCheckTime))) {
            byConfig.putIfAbsent(row.getConfigId(), row);
        }
        return R.ok(byConfig);
    }

    /**
     * 厂商接入查询（批B 多模型改造）：某租户某厂商的钥匙/接口地址状态。
     * 返回 null=该厂商从未配置接入（前端切「首次配置需填 Key」形态）。
     *
     * @param tenantId 租户编号
     * @param provider 模型厂商
     * @return 接入信息（掩码出参）
     */
    @SaCheckPermission("smartdock:ai:query")
    @GetMapping("/access")
    public R<AiProviderAccessVo> getAccess(@RequestParam String tenantId, @RequestParam String provider) {
        return R.ok(providerAccessService.getAccess(tenantContext.resolveTenantId(tenantId), provider));
    }

    /**
     * 厂商接入新增/编辑（批B）：钥匙单一真源，一处改全厂生效。
     * apiKey 留空/****=沿用原密钥；返回 affectedModelCount=本次变更已覆盖的模型行数。
     *
     * @param bo 接入业务对象
     * @return 更新后的接入（掩码出参）
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-厂商接入", businessType = BusinessType.UPDATE, excludeParamNames = "apiKey")
    @RepeatSubmit
    @PostMapping("/access")  // 2026-10-16 PUT→POST（铁律#21）：客户校园网 WAF 只放行 GET/POST，PUT 一发即被拦"后端接口连接异常"
    public R<AiProviderAccessVo> updateAccess(@Validated(EditGroup.class) @RequestBody AiProviderAccessBo bo) {
        String resolved = tenantContext.resolveTenantId(bo.getTenantId());
        bo.setTenantId(resolved);
        return R.ok(providerAccessService.updateAccess(bo));
    }

    /**
     * AI 缺口批 Q8（2026-10-14）：某租户某厂商的钥匙列表（掩码+启停+主钥匙标记+余额快照）。
     */
    /** Q4-1（2026-12-26）：钥匙掩码/余额快照仅管理端可读（ai:query 或 9060 页面权限 ai:list）；
     *  普通成员只走 /available，不再凭 ai-config:query 读取。 */
    @SaCheckPermission(value = {"smartdock:ai:query", "smartdock:ai:list"}, mode = SaMode.OR)
    @GetMapping("/access/list")
    public R<List<AiProviderAccessVo>> listAccessKeys(@RequestParam String tenantId,
                                                         @RequestParam String provider) {
        return R.ok(providerAccessService.listKeys(tenantContext.resolveTenantId(tenantId), provider));
    }

    /**
     * Q3 厂商并集（2026-12-26）：当前租户全部厂商全部未删钥匙行（掩码出参，按 provider/id 升序）。
     * 权限与 /access/list 同口径并纳入 9060 页面只读权限 smartdock:ai:list；
     * tenantId 可选，统一走 TenantContext（非平台成员传别家租户 403）。
     */
    @SaCheckPermission(value = {"smartdock:ai:list", "smartdock:ai:query"}, mode = SaMode.OR)
    @GetMapping("/access/list-all")
    public R<List<AiProviderAccessVo>> listAllAccessKeys(@RequestParam(required = false) String tenantId) {
        return R.ok(providerAccessService.listAllKeys(tenantContext.resolveTenantId(tenantId)));
    }

    /**
     * Q8 补遗（2026-10-15）：显式新增一把钥匙。PUT /access 的「无 id=编辑主钥匙」批B 兼容
     * 语义让 UI「添加新钥匙」永远编辑首行插不进第二把——新增语义独立成端（POST，铁律#21）。
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-钥匙新增", businessType = BusinessType.INSERT, excludeParamNames = "apiKey")
    @RepeatSubmit
    @PostMapping("/access/add")
    public R<AiProviderAccessVo> addAccessKey(@RequestBody AiProviderAccessBo bo) {
        String resolved = tenantContext.resolveTenantId(bo.getTenantId());
        bo.setTenantId(resolved);
        return R.ok(providerAccessService.addKey(bo));
    }

    /** Q8：钥匙启停（不能停最后一把启用中的钥匙）。 */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-钥匙启停", businessType = BusinessType.UPDATE)
    @PostMapping("/access/change-status")
    public R<Void> changeKeyStatus(@RequestParam Long id, @RequestParam String enabled) {
        providerAccessService.changeKeyStatus(id, enabled);
        return R.ok();
    }

    /** Q8：删除钥匙（软删，不能删最后一把启用中的钥匙）。 */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:remove")
    @Log(title = "SmartDock AI配置-钥匙删除", businessType = BusinessType.DELETE)
    @PostMapping("/access/delete")
    public R<Void> deleteKey(@RequestParam Long id) {
        providerAccessService.deleteKey(id);
        return R.ok();
    }

    /**
     * 2026-12-09 Q3-1：整厂删除（模型 + 钥匙，软删）。
     * dryRun=true 只回影响面与拦阻原因（助手/后台默认模型指向待删模型时拦阻）。
     * 2026-12-09 审查回修：默认 dryRun=true（漏传参数不会真删）；@RepeatSubmit 防双击双删。
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:remove")
    @Log(title = "SmartDock AI配置-厂商删除", businessType = BusinessType.DELETE)
    @RepeatSubmit
    @PostMapping("/access/provider-delete")
    public R<AiProviderDeleteVo> deleteProvider(@RequestParam String tenantId,
                                                @RequestParam String provider,
                                                @RequestParam(defaultValue = "true") boolean dryRun) {
        return R.ok(providerAccessService.deleteProviderAccess(
            tenantContext.resolveTenantId(tenantId), provider, dryRun));
    }

    /**
     * Q8：单钥匙余额刷新（实查厂商端点，快照落钥匙行；UNSUPPORTED/FAILED 状态语义见服务层）。
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:query")
    @PostMapping("/access/{id:\\d+}/balance")
    public R<AiProviderAccessVo> refreshKeyBalance(@PathVariable Long id) {
        return R.ok(providerAccessService.refreshBalance(tenantContext.resolveTenantId(), id));
    }

    /** Q8：整厂钥匙余额批量刷新（手动「全部刷新」，UNSUPPORTED 跳过零外呼）。 */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:query")
    @PostMapping("/access/balance-all")
    public R<List<AiProviderAccessVo>> refreshAllKeyBalances(@RequestParam String tenantId,
                                                                @RequestParam String provider) {
        return R.ok(providerAccessService.refreshAllBalances(
            tenantContext.resolveTenantId(tenantId), provider));
    }

    /**
     * 厂商倍率查询（2026-12-17 模型倍率板 Q2-1）：未配置回 1.00，供厂商详情头部展示。
     */
    @SaCheckPermission(value = {"smartdock:ai:list", "smartdock:ai:query"}, mode = SaMode.OR)
    @GetMapping("/provider-rate")
    public R<AiProviderRateVo> getProviderRate(@RequestParam String tenantId, @RequestParam String provider) {
        return R.ok(modelRateService.getProviderRate(tenantContext.resolveTenantId(tenantId), provider));
    }

    /**
     * 厂商倍率保存（2026-12-17 模型倍率板 Q2-1）：每租户每厂商一个值，多把钥匙共用；
     * 保存写审计；本批只展示，不改钱包/积分实际扣费。
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:edit")
    @Log(title = "SmartDock AI配置-厂商倍率", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/provider-rate")
    public R<AiProviderRateVo> saveProviderRate(@Validated @RequestBody AiProviderRateBo bo) {
        String resolved = tenantContext.resolveTenantId(bo.getTenantId());
        return R.ok(modelRateService.saveProviderRate(resolved, bo.getProvider(), bo.getProviderMultiplier()));
    }

    /**
     * 删除。
     *
     * @param configIds AI 配置ID数组
     * @return 操作结果
     */
    @OwnerOnly
    @SaCheckPermission("smartdock:ai:remove")
    @Log(title = "SmartDock AI配置", businessType = BusinessType.DELETE)
    // 2026-10-16 PUT/DELETE→POST（铁律#21：WAF 只放行 GET/POST）
    @PostMapping("/{configIds}")
    public R<Void> remove(@NotEmpty @PathVariable Long[] configIds) {
        return toAjax(aiConfigService.deleteByIds(List.of(configIds)));
    }
}
