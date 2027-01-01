package com.smartdock.assistant.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.domain.model.AssistantModelSetting;
import com.smartdock.assistant.mapper.AssistantModelSettingMapper;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.enums.AiApiFormat;
import com.smartdock.enums.AiProvider;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.service.IAiConfigService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 助手模型设置服务（批3，2026-10-09，Q5/Q11）：助手默认槽的读写 + resolver 链供值。
 *
 * <p>每租户一行 upsert（AssistantConfigService 同款部分提交语义：null=保持原值）。
 * 保存默认指向时校验目标=ai_config 本租户可用 CHAT 行（enabled='1'），防「默认指向
 * 调不动的模型」；后续行被停用/删除由 AssistantModelFactory 解析时静默回退接口默认，
 * 此处不做级联。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantModelSettingService {

    private final AssistantModelSettingMapper settingMapper;
    private final AiConfigMapper aiConfigMapper;
    private final IAiConfigService aiConfigService;
    private final CapabilityService capabilityService;
    /** 开放范围 JSON 解析/序列化（自备 Jackson 单例，不依赖 Spring 托管的 JsonUtils，纯单测可跑） */
    private static final ObjectMapper SCOPE_JSON = new ObjectMapper();

    /** 管理端读视图（无行=null 字段取默认；批1015c Q1 增后台默认槽；Q6-A 增后台调用参数） */
    public record SettingView(Long assistantDefaultConfigId, Long backendDefaultConfigId,
                              String allowUserSwitch, String switchScope,
                              String backendThinkingTier, Integer backendMaxTokens) {
    }

    /** 读租户设置行（每租户一行；无行返回默认视图而非 null——前端直接渲染）。
     *  2026-12-31 拍板 Q1-1：allowUserSwitch 默认开放——无行或列为 null（视同没设置）返回 "1"；
     *  存量显式 "0" 原样返回（不把关闭中的租户改成开）。 */
    public SettingView view(String tenantId) {
        AssistantModelSetting row = raw(tenantId);
        if (row == null) {
            return new SettingView(null, null, "1", null, null, null);
        }
        return new SettingView(row.getAssistantDefaultConfigId(), row.getBackendDefaultConfigId(),
            row.getAllowUserSwitch() == null ? "1" : row.getAllowUserSwitch(),
            normalizeStoredSwitchScope(row.getSwitchScope()),
            row.getBackendThinkingTier(), row.getBackendMaxTokens());
    }

    /** 历史行里 19 位雪花 id 可能以 JSON 数字数组落库（前端 JSON.parse 会截断精度）：
     *  读取时若能严格解析，统一规范化为字符串数组；坏 JSON 保留原文，交给读取侧 fail-open 并告警。 */
    private static String normalizeStoredSwitchScope(String raw) {
        if (StrUtil.isBlank(raw)) {
            return raw;
        }
        try {
            return toScopeJson(parseScopeIdsStrict(raw));
        } catch (Exception e) {
            return raw;
        }
    }

    /** 行原文（无行=null） */
    public AssistantModelSetting raw(String tenantId) {
        return TenantHelper.ignore(() -> settingMapper.selectOne(
            new LambdaQueryWrapper<AssistantModelSetting>()
                .eq(AssistantModelSetting::getTenantId, tenantId)
                .last("limit 1")));
    }

    /**
     * 助手默认 config_id（resolver 优先级链第二段供值）：无行/空槽=null，
     * 调用方据此回退接口默认。行指向失效（被停用/删除）不在此处过滤——
     * AssistantModelFactory 统一按「行存在且可用」裁决后回退，口径单点。
     */
    public Long findAssistantDefaultConfigId(String tenantId) {
        AssistantModelSetting row = raw(tenantId);
        return row == null ? null : row.getAssistantDefaultConfigId();
    }

    /** 允许用户自选开关（Q5 成本闸门；2026-12-31 拍板 Q1-1 起缺省开：无行/列为 null=1，显式 0 仍关） */
    public boolean allowUserSwitch(String tenantId) {
        return "1".equals(view(tenantId).allowUserSwitch());
    }

    /**
     * 业务批5 回修（glm53 P2-2/dspro P2-2）：一次 raw() 同取白名单+默认指向——AGUI 热路径
     * 建侧（AgentFactory）与比侧（Resolver）原来各查两次同表 selectOne，且两次独立读间改值
     * 会产生"半新半旧指纹"（至多多一次重建，自愈但可消除）；组合读天然同帧一致。
     * G2 三审回修（dspro P1-2）：usableSignature=可用 CHAT 行 (configId,星标) 签名——星标切换/
     * 行停用/新增/删除/价格目录变化都会改签名，拼进指纹后缓存 agent 不再"看 A 跑 B"60 分钟。
     */
    public record ScopeAndDefault(java.util.Set<Long> scopeIds, Long defaultConfigId, String usableSignature) {
    }

    public ScopeAndDefault scopeAndDefault(String tenantId) {
        SettingView v = view(tenantId);
        return new ScopeAndDefault(parseScopeIds(tenantId, v.switchScope()), v.assistantDefaultConfigId(),
            usableChatSignature(tenantId));
    }

    /** 可用 CHAT 行签名：稳定排序后 (configId:星标) 拼接。查询失败兜底空串（比侧失配至多
     * 多一次重建，自愈；不阻塞会话链路） */
    private String usableChatSignature(String tenantId) {
        try {
            return aiConfigService.listAssistantSelectableWithPrice(tenantId, "CHAT").stream()
                .map(vo -> vo.getConfigId() + ":" + (vo.getIsDefault() == null ? "" : vo.getIsDefault()))
                .sorted()
                .collect(java.util.stream.Collectors.joining(";"));
        } catch (Exception e) {
            log.warn("[ModelSetting] 可用模型签名查询失败（指纹兜底空串，至多多一次重建）：{}", e.getMessage());
            return "";
        }
    }

    /** 白名单集合便捷读（既有 API 保持；内部走组合读不重复查库） */
    public java.util.Set<Long> switchScopeIds(String tenantId) {
        return scopeAndDefault(tenantId).scopeIds();
    }

    /** switch_scope JSON 串 → 白名单集合（空/坏=空集=不限；坏数据告警 fail-open，批4 Q12-A 口径） */
    private java.util.Set<Long> parseScopeIds(String tenantId, String scope) {
        if (scope == null || scope.isBlank()) {
            return java.util.Set.of();
        }
        try {
            java.util.List<Long> ids = org.dromara.common.json.utils.JsonUtils.parseArray(scope, Long.class);
            return ids == null ? java.util.Set.of() : new java.util.HashSet<>(ids);
        } catch (Exception e) {
            // 业务批4 Q12-A（2026-10-13 拍板）：fail-open 行为维持（用户不被锁死），但告警升 error 级
            // 并带租户号——管理员配坏 JSON 时限制静默失效，巡检 sys-error 能抓到失效时刻
            log.error("[ModelSetting] switch_scope 解析失败按不限处理(管理员配坏白名单, 限制已静默失效!) tenant={} scope={}",
                tenantId, scope, e);
            return java.util.Set.of();
        }
    }

    /**
     * 管理端保存（部分提交：null=保持原值；首插 allowUserSwitch 缺省 '1'，2026-12-31 拍板 Q1-1 默认开放）。
     * switchScope=null=保持原值不校验；空串=显式清空（库里存 ''，读取侧 isBlank 判不限）；
     * 非空=必须每个 id 都是本租户可选的对话模型（2026-12-31 拍板 Q2-1：本租户 + enabled='1' +
     * use_type=CHAT + Chat Completions + 价格闸 selectable），否则拒并报模型名与原因。
     * 批1015c Q1：backendDefaultConfigId 同款部分提交——null=保持原值，0=显式清空
     * （回跟随接口默认）；>0 时与助手默认同闸校验（可用 CHAT 行 + CNY 可跑）。
     * 业务反馈 #14 追加 Q6-A（2026-10-16）：backendThinkingTier（语义键 FAST/BALANCED/DEEP；
     * null=保持，空串=显式清空）+ backendMaxTokens（null=保持，0=显式不限制，>0 校验
     * ≤模型能力上限）。槽有效指向模型时按 capability 校验档位合法性；换模型后旧档位
     * 由保存方（画像设置）重选，非法组合在此拒绝。
     */
    public SettingView update(String tenantId, Long assistantDefaultConfigId, String allowUserSwitch,
                              String switchScope, Long backendDefaultConfigId,
                              String backendThinkingTier, Integer backendMaxTokens) {
        if (assistantDefaultConfigId == null) {
            throw new ServiceException("assistantDefaultConfigId 不能为空（助手默认模型必须指定）");
        }
        validateChatConfig(tenantId, assistantDefaultConfigId, "助手默认");
        if (backendDefaultConfigId != null && backendDefaultConfigId > 0) {
            validateChatConfig(tenantId, backendDefaultConfigId, "后台 AI 默认");
        }
        AssistantModelSetting existing = raw(tenantId);
        // 生效后台槽（本次传值优先，其次存量），参数校验与档位翻译都以它为准
        Long effectiveBackendId = backendDefaultConfigId != null ? backendDefaultConfigId
            : (existing == null ? null : existing.getBackendDefaultConfigId());
        String effectiveTier = backendThinkingTier != null ? backendThinkingTier
            : (existing == null ? null : existing.getBackendThinkingTier());
        Integer effectiveMaxTokens = backendMaxTokens != null ? backendMaxTokens
            : (existing == null ? null : existing.getBackendMaxTokens());
        if (StrUtil.isNotBlank(effectiveTier)) {
            validateBackendTier(tenantId, effectiveBackendId, effectiveTier);
        }
        if (effectiveMaxTokens != null && effectiveMaxTokens < 0) {
            throw new ServiceException("最大输出不能为负数（0=不限制）");
        }
        if (effectiveMaxTokens != null && effectiveMaxTokens > 0) {
            validateBackendMaxTokens(tenantId, effectiveBackendId, effectiveMaxTokens);
        }
        // 2026-12-31 拍板 Q2-1：显式开放范围（非空白）保存前校验并规范化成字符串数组；
        // 空白串=显式清空合法，null=保持原值不校验（不回溯拒绝存量数据）。
        // 2027-01-01 审查回修：只校验「本次新加」的 id——存量白名单里已勾但改价/停用后的旧 id
        // 允许留在名单里，让管理员能逐条取消清理；新加不可选 id 仍严格拒绝。
        String normalizedSwitchScope = switchScope;
        if (switchScope != null && !switchScope.isBlank()) {
            List<Long> scopeIds = parseScopeIdsStrict(switchScope);
            validateSwitchScope(tenantId, scopeIds, existingScopeIds(existing));
            normalizedSwitchScope = toScopeJson(scopeIds);
        }
        AssistantModelSetting merge = new AssistantModelSetting();
        merge.setId(existing == null ? IdWorker.getId() : existing.getId());
        merge.setTenantId(tenantId);
        merge.setAssistantDefaultConfigId(assistantDefaultConfigId);
        // 0=显式清空（存 0，解析侧 <=0 视为跟随接口默认）；null=保持原值
        merge.setBackendDefaultConfigId(backendDefaultConfigId != null ? backendDefaultConfigId
            : (existing == null ? null : existing.getBackendDefaultConfigId()));
        // 2026-12-31 拍板 Q1-1：未传开关一律交 null 给 mapper——首插由 VALUES COALESCE 落 '1'，
        // 冲突分支保留库中当前值（含并发窗口内别人刚写入的显式 '0'；存量 null 在冲突分支补 '1'）。
        // 2027-01-01 审查回修：不再在 Java 侧先读后写缺省值，避免覆盖并发开关变更。
        merge.setAllowUserSwitch(allowUserSwitch);
        // 批8-3 回修（dsflash P1-2）：null=保持原值（部分提交语义，与类注释对齐）——只改默认指向的
        // 保存不得抹掉已配 scope；显式清空传空串。业务批4 dsflash P2 核验后不改值：mapper 的
        // COALESCE 把 null 当"保持原值"，空串是唯一能显式清空的载体（存 '' 后 switchScopeIds
        // 的 isBlank 判不限）——文档口径以本注释为准，勿改成存 NULL（会弄坏清空）。
        // 2026-12-31：已有行未传时直接传 null（不回填旧读值）——自动追加在独立事务写 switch_scope，
        // 回填会把并发窗口内刚追加的新模型 id 覆盖掉
        merge.setSwitchScope(normalizedSwitchScope);
        // Q6-A 同款口径：tier null=保持 / 空串=显式清空；maxTokens null=保持 / 0=显式不限制
        // dspro 三审 P2 回修: 不回填存量快照, null 直接交 mapper COALESCE 保持——
        // 回填会把本线程读到的旧值写回, 并发窗口内别人的清空/改值被"复活"
        merge.setBackendThinkingTier(backendThinkingTier);
        merge.setBackendMaxTokens(backendMaxTokens);
        stampAudit(merge, existing == null);
        TenantHelper.ignore(() -> settingMapper.upsert(merge));
        return view(tenantId);
    }

    /**
     * 2026-12-31 拍板 Q1-1：新启用/新增的可选模型自动追加进显式开放白名单（switch_scope）。
     *
     * <p>只在已有行且 switch_scope 非空白（显式白名单）时追加；空范围（空白或空数组）=
     * 全部模型，不写。锁行（limit 1 for update）+ 事务防并发丢追加；<b>只更新 switch_scope 列</b>，
     * 绝不走 upsert（upsert SQL 的 assistant_default_config_id = EXCLUDED... 没有 COALESCE，
     * 传部分实体会把默认槽写成 null）。存量坏 JSON 不覆盖原值（fail-open 语义，告警留痕）。
     * 独立事务（REQUIRES_NEW）：由模型保存提交后的监听器调用，追加失败只回滚本次追加。</p>
     */
    @Transactional(rollbackFor = Exception.class, propagation = Propagation.REQUIRES_NEW)
    public void appendToExplicitScope(String tenantId, Long configId) {
        if (StrUtil.isBlank(tenantId) || configId == null) {
            return;
        }
        AssistantModelSetting row = TenantHelper.ignore(() -> settingMapper.selectOne(
            new LambdaQueryWrapper<AssistantModelSetting>()
                .eq(AssistantModelSetting::getTenantId, tenantId)
                .last("limit 1 for update")));
        if (row == null || StrUtil.isBlank(row.getSwitchScope())) {
            return;
        }
        List<Long> ids;
        try {
            ids = parseScopeIdsStrict(row.getSwitchScope());
        } catch (Exception e) {
            log.warn("[ModelSetting] switch_scope 不是合法 JSON 数组，跳过自动追加（不覆盖原值） tenant={} configId={}",
                tenantId, configId);
            return;
        }
        // 空数组与空白同口径 = 不限（读取侧 parseScopeIds 空集=不过滤）；不能把 [] 改写成只含新模型的名单
        if (ids.isEmpty() || ids.contains(configId)) {
            return;
        }
        List<Long> appended = new ArrayList<>(ids);
        appended.add(configId);
        String json = toScopeJson(appended);
        TenantHelper.ignore(() -> {
            settingMapper.update(null, new LambdaUpdateWrapper<AssistantModelSetting>()
                .set(AssistantModelSetting::getSwitchScope, json)
                .set(AssistantModelSetting::getUpdateTime, new Date())
                .eq(AssistantModelSetting::getId, row.getId())
                .eq(AssistantModelSetting::getTenantId, tenantId));
        });
    }

    /**
     * 2026-12-31 拍板 Q2-1：显式开放范围新增 id 逐条校验。每个新 id 必须：本租户、enabled='1'、
     * use_type='CHAT'、apiFormat 为空或 CHAT_COMPLETIONS、价格闸 selectable=true。
     * 可用列表走 {@link IAiConfigService#listUsableWithPrice(String, String)}（与选择器同源，
     * 带 selectable / blockReasonText）；不在列表里的按行原文给出原因（不存在/别租户/非 CHAT/停用）。
     *
     * <p>2027-01-01 审查回修：存量名单里已存在的 id 不再重复校验——它们可能是模型改价/停用前
     * 勾进去的旧脏数据，必须允许管理员逐条取消；只拦本次新加入的不可选模型。</p>
     */
    private void validateSwitchScope(String tenantId, List<Long> ids, Set<Long> existingIds) {
        if (ids.isEmpty()) {
            return;
        }
        List<Long> toValidate = new ArrayList<>();
        for (Long id : ids) {
            if (id != null && !existingIds.contains(id)) {
                toValidate.add(id);
            }
        }
        if (toValidate.isEmpty()) {
            return;
        }
        List<AiConfigVo> usable = aiConfigService.listUsableWithPrice(tenantId, "CHAT");
        Map<Long, AiConfigVo> usableById = new LinkedHashMap<>();
        if (usable != null) {
            for (AiConfigVo vo : usable) {
                if (vo != null && vo.getConfigId() != null) {
                    usableById.put(vo.getConfigId(), vo);
                }
            }
        }
        List<String> blocked = new ArrayList<>();
        for (Long id : toValidate) {
            AiConfigVo vo = usableById.get(id);
            if (vo != null && Boolean.TRUE.equals(vo.getSelectable())) {
                continue;
            }
            String label;
            String reason;
            if (vo != null) {
                label = modelLabel(vo.getProvider(), vo.getModelName());
                reason = StrUtil.blankToDefault(vo.getBlockReasonText(), "当前不可选");
            } else {
                AiConfig raw = backendConfigById(tenantId, id);
                if (raw == null) {
                    label = "模型#" + id;
                    reason = "不是本租户的可用模型";
                } else {
                    label = modelLabel(raw.getProvider(), raw.getModelName());
                    reason = unselectableReason(raw);
                }
            }
            blocked.add(label + "（" + reason + "）");
        }
        if (blocked.isEmpty()) {
            return;
        }
        String shown = String.join("；", blocked.subList(0, Math.min(3, blocked.size())));
        if (blocked.size() > 3) {
            shown += "等 " + blocked.size() + " 个";
        }
        throw new ServiceException("开放范围里有不可选的模型：" + shown);
    }

    /** 存量白名单 id（用于放行旧脏数据的保留/清理）；无行、空白或坏 JSON 视为空集。 */
    private static Set<Long> existingScopeIds(AssistantModelSetting existing) {
        if (existing == null || StrUtil.isBlank(existing.getSwitchScope())) {
            return Set.of();
        }
        try {
            return new LinkedHashSet<>(parseScopeIdsStrict(existing.getSwitchScope()));
        } catch (Exception e) {
            return Set.of();
        }
    }

    /** 不在可用列表里的行原文 → 人话原因（按 非 CHAT / 停用 / 非对话格式 / 兜底 顺序判定） */
    private static String unselectableReason(AiConfig raw) {
        if (StrUtil.isNotBlank(raw.getUseType()) && !"CHAT".equals(raw.getUseType())) {
            return "不是对话模型";
        }
        if (!"1".equals(raw.getEnabled())) {
            return "已停用";
        }
        if (StrUtil.isNotBlank(raw.getApiFormat())
            && !AiApiFormat.CHAT_COMPLETIONS.name().equals(raw.getApiFormat())) {
            return "不是对话接口格式（仅支持 Chat Completions）";
        }
        return "当前不可选";
    }

    /** 模型展示名：厂商枚举中文名/模型名（未知厂商原样）；用于错误文案「MiniMax/M3」 */
    private static String modelLabel(String provider, String modelName) {
        String name = StrUtil.blankToDefault(modelName, "未命名模型");
        if (StrUtil.isBlank(provider)) {
            return name;
        }
        String providerLabel = provider;
        try {
            providerLabel = AiProvider.valueOf(provider).getLabel();
        } catch (IllegalArgumentException ignored) {
            // 未知厂商（自定义/历史值）原样展示
        }
        return providerLabel + "/" + name;
    }

    /** 严格解析开放范围 JSON（数组；元素为整数或整数字符串——前端当前发 ["10","20"] 形态）：
     *  坏结构抛人话 ServiceException，不做 fail-open */
    private static List<Long> parseScopeIdsStrict(String scope) {
        JsonNode root;
        try {
            root = SCOPE_JSON.readTree(scope);
        } catch (Exception e) {
            throw new ServiceException("开放范围格式不对：需要是模型编号的 JSON 数组，例如 [12,34]");
        }
        if (root == null || !root.isArray()) {
            throw new ServiceException("开放范围格式不对：需要是模型编号的 JSON 数组，例如 [12,34]");
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (JsonNode node : root) {
            if (node == null) {
                throw new ServiceException("开放范围格式不对：需要是模型编号的 JSON 数组，例如 [\"12\",\"34\"]");
            }
            if (node.isIntegralNumber() && node.canConvertToLong()) {
                ids.add(node.longValue());
                continue;
            }
            if (node.isTextual()) {
                try {
                    ids.add(Long.parseLong(node.asText().trim()));
                    continue;
                } catch (NumberFormatException ignored) {
                    // 落到下面统一报格式错
                }
            }
            throw new ServiceException("开放范围格式不对：需要是模型编号的 JSON 数组，例如 [\"12\",\"34\"]");
        }
        return new ArrayList<>(ids);
    }

    /** 写回字符串数组（与前端 saveScope 同形态）：19 位雪花编号当 JSON 数字会被前端双精度浮点截断精度 */
    private static String toScopeJson(List<Long> ids) {
        try {
            return SCOPE_JSON.writeValueAsString(ids.stream().map(String::valueOf).toList());
        } catch (Exception e) {
            throw new ServiceException("开放范围格式保存失败，请稍后重试");
        }
    }

    /** Q6-A：后台思考档合法性——语义键枚举 + 按槽模型能力目录（NONE 拒绝；SWITCH 允许存但后台链暂不注入）。 */
    private void validateBackendTier(String tenantId, Long backendConfigId, String tier) {
        if (!List.of("FAST", "BALANCED", "DEEP").contains(tier)) {
            throw new ServiceException("思考档只允许 FAST/BALANCED/DEEP（收到：" + tier + "）");
        }
        AiConfig cfg = backendConfigById(tenantId, backendConfigId);
        if (cfg == null) {
            // 槽未指模型（跟随接口默认）：档位可存，解析侧对实际模型按能力目录翻译，非法组合不注入
            return;
        }
        CapabilityService.CapabilityVo cap = capabilityService.matchCapability(
            tenantId, cfg.getProvider(), cfg.getModelName());
        if ("NONE".equals(cap.getTierKind())) {
            throw new ServiceException("当前后台模型（" + cfg.getModelName() + "）不支持思考参数，请清空思考档位");
        }
    }

    /** Q6-A：最大输出上限——已知模型能力上限时校验不越界（未核实=目录带出，跳过校验）。 */
    private void validateBackendMaxTokens(String tenantId, Long backendConfigId, Integer maxTokens) {
        AiConfig cfg = backendConfigById(tenantId, backendConfigId);
        if (cfg == null) {
            return;
        }
        CapabilityService.CapabilityVo cap = capabilityService.matchCapability(
            tenantId, cfg.getProvider(), cfg.getModelName());
        if (cap.getMaxOutputTokens() != null && maxTokens > cap.getMaxOutputTokens()) {
            throw new ServiceException("最大输出不能超过该模型上限（" + cap.getMaxOutputTokens() + " token/次）");
        }
    }

    /** 取槽指向的配置行（槽空/失效返回 null——校验侧按"跟随接口默认"宽松处理）。 */
    private AiConfig backendConfigById(String tenantId, Long backendConfigId) {
        if (backendConfigId == null || backendConfigId <= 0) {
            return null;
        }
        return TenantHelper.ignore(() -> aiConfigMapper.selectOne(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getConfigId, backendConfigId)
                .eq(AiConfig::getTenantId, tenantId)
                .last("limit 1")));
    }

    /**
     * 槽指向校验（助手默认/后台 AI 默认共用，批1015c Q1 抽取）：①本租户+可用+CHAT 行
     * （防指向停用行/别租户行/嵌入行）；②「真的能跑」闸——listAssistantSelectableWithPrice
     * 同口径（FIXED_PER_CALL 单价 0 豁免，其余须价格目录 CNY 行）。业务批5 Q3-A ② 引入。
     */
    private void validateChatConfig(String tenantId, Long configId, String slotName) {
        Long n = TenantHelper.ignore(() -> aiConfigMapper.selectCount(
            new LambdaQueryWrapper<AiConfig>()
                .eq(AiConfig::getConfigId, configId)
                .eq(AiConfig::getTenantId, tenantId)
                .eq(AiConfig::getEnabled, "1")
                .eq(AiConfig::getUseType, "CHAT")));
        if (n == null || n == 0) {
            throw new ServiceException("所选模型不是本租户可用的 AI 调用模型，请重新选择");
        }
        boolean runnable = aiConfigService.listAssistantSelectableWithPrice(tenantId, "CHAT").stream()
            .anyMatch(vo -> configId.equals(vo.getConfigId()));
        if (!runnable) {
            throw new ServiceException(slotName + "所选模型还没有人民币价格，调不动——请先到「AI 配置 → 价格目录」"
                + "为它配一条人民币价格（免费模型可配 0 元），或换个已配价的模型（若刚配过价格，请稍等几秒重试）");
        }
    }

    /**
     * P2 修复（2026-10-09 Q3）：审计盖章——首插记 create_by/create_dept，更新记 update_by。
     * 管理端保存必在登录态；测试/后台线程无登录上下文时静默落 null（勿让审计反噬主流程）。
     */
    private void stampAudit(AssistantModelSetting merge, boolean firstInsert) {
        try {
            Long userId = LoginHelper.getUserId();
            if (userId == null) {
                return;
            }
            if (firstInsert) {
                merge.setCreateBy(userId);
                org.dromara.common.core.domain.model.LoginUser lu = LoginHelper.getLoginUser();
                if (lu != null && lu.getDeptId() != null) {
                    merge.setCreateDept(lu.getDeptId());
                }
            }
            merge.setUpdateBy(userId);
        } catch (Exception e) {
            log.debug("setting 审计盖章跳过（无登录上下文）：{}", e.getMessage());
        }
    }
}
