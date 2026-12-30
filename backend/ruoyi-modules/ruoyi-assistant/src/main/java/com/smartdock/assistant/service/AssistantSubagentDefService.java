package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantSubagentDefBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentOverrideBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentToggleBo;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefListVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentOptionsVo;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.SubagentLimits;
import com.smartdock.assistant.support.SubagentToolCatalog;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * 子智能体定义服务（WP-A，执行计划 §4.1/§4.2，2026-12-19）。
 *
 * <p>租户级定义：{@link #ensureBuiltins(String)} 兜底新租户的两个内置定义
 * （general-purpose 通用执行 / explore 只读探索）；管理员可增改停删自定义定义。
 * 内置定义只允许改 {@code modelConfigId / thinkTier / enabled}，改其它字段一律 400
 * 「内置子智能体只能改模型、推理档和启用状态」；自定义定义逻辑删（{@code del_flag='1'}）。</p>
 *
 * <p>校验口径（§4.2）：名称 1–40 字；slug 正则 {@code ^[a-z0-9][a-z0-9_-]{0,47}$} 且
 * 租户内未删行唯一（撞名 409）；内置标识 {@code general-purpose / explore} 保留，自定义
 * 新建或改 slug 一律拒绝（409），按名称自动推导撞内置时回落随机 {@code agent-xxxxxx}；
 * {@code modelConfigId} 必须是本租户可用 CHAT 行；
 * {@code thinkTier ∈ {fast,balanced,deep}} 或 null；{@code allowedTools} ⊆ 子体安全带工具；
 * {@code systemPrompt} ≤8000 字。tenantId/userId 由控制器传入，服务内不读登录态。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantSubagentDefService {

    public static final String BUILTIN_GENERAL_PURPOSE = "general-purpose";
    public static final String BUILTIN_EXPLORE = "explore";
    public static final String TOOLS_MODE_ALL = "all";
    public static final String TOOLS_MODE_CUSTOM = "custom";
    public static final String THINK_FAST = "fast";
    public static final String THINK_BALANCED = "balanced";
    public static final String THINK_DEEP = "deep";
    public static final String BUILTIN_EDIT_DENIED = "内置子智能体只能改模型、推理档和启用状态";

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,47}$");
    private static final List<String> THINK_TIERS = List.of(THINK_FAST, THINK_BALANCED, THINK_DEEP);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantSubagentDefMapper defMapper;
    private final AiConfigMapper aiConfigMapper;

    // ------------------------------------------------------------------
    // 读
    // ------------------------------------------------------------------

    /**
     * 本租户兜底：缺哪个内置定义补哪个（幂等；UNIQUE 部分索引冲突静默跳过）。
     * 迁移已为存量租户种子；新租户（或只跑过基线、没打开过设置页的环境）在两处补齐：
     * 设置页列表（{@link #list}）与运行期派活目录（{@code JdbcSubagentDefCatalog.listEnabled}）。
     * 只用显式 tenantId，不读请求线程登录态——异步派活线程只有租户号、没有 Sa-Token 上下文。
     */
    public void ensureBuiltins(String tenantId) {
        requireTenant(tenantId);
        for (AssistantSubagentDef builtin : builtinDefs(tenantId)) {
            if (defMapper.selectBySlug(tenantId, builtin.getSlug()) != null) {
                continue;
            }
            defMapper.insertBuiltinIfAbsent(builtin);
        }
    }

    /**
     * GET /defs：只回 {@code publish_status IS NULL} 的纯派活定义（自定义 + 内置两组），
     * 专家行（任何非 NULL 发布态）不在设置页子智能体列表出现；无编辑权时 systemPrompt 不下发正文。
     */
    public AssistantSubagentDefListVo list(String tenantId, boolean canEdit) {
        requireTenant(tenantId);
        ensureBuiltins(tenantId);
        List<AssistantSubagentDef> rows = defMapper.selectByTenant(tenantId);
        Map<Long, String> modelNames = modelNameMap(tenantId);
        List<AssistantSubagentDefVo> custom = new ArrayList<>();
        List<AssistantSubagentDefVo> builtin = new ArrayList<>();
        if (rows != null) {
            for (AssistantSubagentDef row : rows) {
                if (row == null || row.getPublishStatus() != null) {
                    continue;
                }
                AssistantSubagentDefVo vo = toVo(row, canEdit, modelNames);
                if (vo.builtin()) {
                    builtin.add(vo);
                } else {
                    custom.add(vo);
                }
            }
        }
        return new AssistantSubagentDefListVo(custom, builtin);
    }

    /** GET /defs/options：本租户可用 CHAT 模型 + 子体安全带内工具清单 */
    public AssistantSubagentOptionsVo options(String tenantId) {
        requireTenant(tenantId);
        List<AssistantSubagentOptionsVo.ModelOption> models = new ArrayList<>();
        for (AiConfig cfg : usableChatConfigs(tenantId)) {
            models.add(new AssistantSubagentOptionsVo.ModelOption(cfg.getConfigId(), cfg.getModelName(),
                cfg.getProvider(), modelLabel(cfg)));
        }
        List<AssistantSubagentOptionsVo.ToolOption> tools = new ArrayList<>();
        for (SubagentToolCatalog.ToolDef def : SubagentToolCatalog.SAFE_TOOLS) {
            tools.add(new AssistantSubagentOptionsVo.ToolOption(def.name(), def.label(), def.group()));
        }
        // 专家表单用 expertTools（多一个 doc_toolbox）；子体表单仍用 tools（安全带清单不变）
        List<AssistantSubagentOptionsVo.ToolOption> expertTools = new ArrayList<>();
        for (SubagentToolCatalog.ToolDef def : SubagentToolCatalog.EXPERT_TOOLS) {
            expertTools.add(new AssistantSubagentOptionsVo.ToolOption(def.name(), def.label(), def.group()));
        }
        return new AssistantSubagentOptionsVo(models, tools, expertTools);
    }

    // ------------------------------------------------------------------
    // 写
    // ------------------------------------------------------------------

    /** POST /defs：新建自定义定义；返回完整 DefVo */
    public AssistantSubagentDefVo create(String tenantId, Long userId, AssistantSubagentDefBo bo) {
        requireTenant(tenantId);
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        String name = requireName(bo.name());
        String slug = resolveNewSlug(tenantId, name, bo.slug());
        String color = normalizeColor(bo.color(), SubagentLimits.DEFAULT_COLOR);
        validateModelConfig(tenantId, bo.modelConfigId());
        String thinkTier = normalizeThinkTier(bo.thinkTier());
        String description = normalizeDescription(bo.description());
        String toolsMode = normalizeToolsMode(bo.toolsMode(), TOOLS_MODE_ALL);
        String allowedToolsJson = writeAllowedTools(normalizeAllowedTools(bo.allowedTools()));
        String systemPrompt = normalizePrompt(bo.systemPrompt());
        String inject = flagOf(bo.injectConventions(), false);
        String enabled = flagOf(bo.enabled(), true);

        AssistantSubagentDef def = new AssistantSubagentDef();
        def.setId(IdWorker.getId());
        def.setTenantId(tenantId);
        def.setSlug(slug);
        def.setName(name);
        def.setColor(color);
        def.setModelConfigId(bo.modelConfigId());
        def.setThinkTier(thinkTier);
        def.setDescription(description);
        def.setToolsMode(toolsMode);
        def.setAllowedTools(allowedToolsJson);
        def.setSystemPrompt(systemPrompt);
        def.setInjectConventions(inject);
        def.setEnabled(enabled);
        def.setBuiltin("0");
        def.setSort(0);
        def.setDelFlag("0");
        def.setCreateBy(userId);
        def.setUpdateBy(userId);
        int rows;
        try {
            rows = defMapper.insertDef(def);
        } catch (DuplicateKeyException dup) {
            throw new ServiceException("标识已存在，请换一个", 409);
        }
        if (rows == 0) {
            throw new ServiceException("标识已存在，请换一个", 409);
        }
        log.info("[Subagent] 新建定义 tenant={} user={} id={} slug={}", tenantId, userId, def.getId(), slug);
        return toVo(def, true, modelNameMap(tenantId));
    }

    /** PUT /defs/{id}：更新定义（内置仅允许 modelConfigId / thinkTier / enabled） */
    public AssistantSubagentDefVo update(String tenantId, Long userId, Long id, AssistantSubagentDefBo bo) {
        requireTenant(tenantId);
        if (id == null) {
            throw new ServiceException("子智能体 id 不能为空", 400);
        }
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        AssistantSubagentDef existing = requireDef(tenantId, id);
        if ("1".equals(existing.getBuiltin())) {
            return updateBuiltin(tenantId, userId, existing, bo);
        }
        return updateCustom(tenantId, userId, existing, bo);
    }

    private AssistantSubagentDefVo updateBuiltin(String tenantId, Long userId, AssistantSubagentDef existing,
                                                 AssistantSubagentDefBo bo) {
        // 非允许字段：传了且与现值不同 → 400（说明文字为计划 §4.2 原话）
        if (bo.slug() != null && !bo.slug().isBlank()
            && !bo.slug().trim().equals(existing.getSlug())) {
            throw builtinDenied();
        }
        if (bo.name() != null && !bo.name().trim().equals(existing.getName())) {
            throw builtinDenied();
        }
        if (bo.color() != null && !bo.color().isBlank()
            && !bo.color().trim().equals(existing.getColor())) {
            throw builtinDenied();
        }
        if (bo.description() != null && !bo.description().trim().equals(existing.getDescription())) {
            throw builtinDenied();
        }
        if (bo.toolsMode() != null && !bo.toolsMode().isBlank()
            && !bo.toolsMode().trim().equals(existing.getToolsMode())) {
            throw builtinDenied();
        }
        if (bo.allowedTools() != null) {
            List<String> incoming = normalizeAllowedTools(bo.allowedTools());
            if (!new HashSet<>(incoming).equals(new HashSet<>(parseAllowedTools(existing.getAllowedTools())))) {
                throw builtinDenied();
            }
        }
        if (bo.systemPrompt() != null && !bo.systemPrompt().equals(existing.getSystemPrompt())) {
            throw builtinDenied();
        }
        if (bo.injectConventions() != null
            && !flagOf(bo.injectConventions(), false).equals(existing.getInjectConventions())) {
            throw builtinDenied();
        }
        // 允许字段：模型（null=继承）、推理档（null=继承）、启用（null=不变）
        validateModelConfig(tenantId, bo.modelConfigId());
        existing.setModelConfigId(bo.modelConfigId());
        existing.setThinkTier(normalizeThinkTier(bo.thinkTier()));
        if (bo.enabled() != null) {
            existing.setEnabled(flagOf(bo.enabled(), true));
        }
        existing.setUpdateBy(userId);
        persistUpdate(existing);
        log.info("[Subagent] 内置定义覆盖 tenant={} user={} id={} slug={} modelConfigId={} thinkTier={} enabled={}",
            tenantId, userId, existing.getId(), existing.getSlug(), existing.getModelConfigId(),
            existing.getThinkTier(), existing.getEnabled());
        return toVo(existing, true, modelNameMap(tenantId));
    }

    private AssistantSubagentDefVo updateCustom(String tenantId, Long userId, AssistantSubagentDef existing,
                                                AssistantSubagentDefBo bo) {
        String slug = existing.getSlug();
        if (bo.slug() != null && !bo.slug().isBlank()) {
            String candidate = validateSlug(bo.slug().trim());
            rejectBuiltinSlug(candidate);
            if (!candidate.equals(existing.getSlug())) {
                AssistantSubagentDef clash = defMapper.selectBySlug(tenantId, candidate);
                if (clash != null && !clash.getId().equals(existing.getId())) {
                    throw new ServiceException("标识已存在，请换一个", 409);
                }
                slug = candidate;
            }
        }
        String name = bo.name() == null ? existing.getName() : requireName(bo.name());
        String color = bo.color() == null || bo.color().isBlank()
            ? existing.getColor() : normalizeColor(bo.color(), existing.getColor());
        validateModelConfig(tenantId, bo.modelConfigId());
        String thinkTier = normalizeThinkTier(bo.thinkTier());
        String description = bo.description() == null
            ? existing.getDescription() : normalizeDescription(bo.description());
        String toolsMode = normalizeToolsMode(bo.toolsMode(), existing.getToolsMode());
        String allowedToolsJson = bo.allowedTools() == null
            ? writeAllowedTools(parseAllowedTools(existing.getAllowedTools()))
            : writeAllowedTools(normalizeAllowedTools(bo.allowedTools()));
        String systemPrompt = bo.systemPrompt() == null
            ? existing.getSystemPrompt() : normalizePrompt(bo.systemPrompt());
        String inject = bo.injectConventions() == null
            ? existing.getInjectConventions() : flagOf(bo.injectConventions(), false);
        String enabled = bo.enabled() == null
            ? existing.getEnabled() : flagOf(bo.enabled(), true);

        existing.setSlug(slug);
        existing.setName(name);
        existing.setColor(color);
        existing.setModelConfigId(bo.modelConfigId());
        existing.setThinkTier(thinkTier);
        existing.setDescription(description);
        existing.setToolsMode(toolsMode);
        existing.setAllowedTools(allowedToolsJson);
        existing.setSystemPrompt(systemPrompt);
        existing.setInjectConventions(inject);
        existing.setEnabled(enabled);
        existing.setUpdateBy(userId);
        persistUpdate(existing);
        log.info("[Subagent] 更新定义 tenant={} user={} id={} slug={}", tenantId, userId, existing.getId(), slug);
        return toVo(existing, true, modelNameMap(tenantId));
    }

    /** POST /defs/{id}/toggle：行内启停（自定义与内置都允许） */
    public AssistantSubagentDefVo toggle(String tenantId, Long userId, Long id, AssistantSubagentToggleBo bo) {
        requireTenant(tenantId);
        if (id == null) {
            throw new ServiceException("子智能体 id 不能为空", 400);
        }
        if (bo == null || bo.enabled() == null) {
            throw new ServiceException("enabled 不能为空", 400);
        }
        AssistantSubagentDef existing = requireDef(tenantId, id);
        String enabled = bo.enabled() ? "1" : "0";
        int rows = defMapper.updateEnabled(tenantId, id, enabled, userId);
        if (rows == 0) {
            throw new ServiceException("子智能体不存在", 404);
        }
        existing.setEnabled(enabled);
        existing.setUpdateBy(userId);
        return toVo(existing, true, modelNameMap(tenantId));
    }

    /** PUT /defs/{id}/override：行内模型/推理档覆盖（null=回继承父会话） */
    public AssistantSubagentDefVo override(String tenantId, Long userId, Long id, AssistantSubagentOverrideBo bo) {
        requireTenant(tenantId);
        if (id == null) {
            throw new ServiceException("子智能体 id 不能为空", 400);
        }
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        AssistantSubagentDef existing = requireDef(tenantId, id);
        validateModelConfig(tenantId, bo.modelConfigId());
        String thinkTier = normalizeThinkTier(bo.thinkTier());
        int rows = defMapper.updateOverride(tenantId, id, bo.modelConfigId(), thinkTier, userId);
        if (rows == 0) {
            throw new ServiceException("子智能体不存在", 404);
        }
        existing.setModelConfigId(bo.modelConfigId());
        existing.setThinkTier(thinkTier);
        existing.setUpdateBy(userId);
        return toVo(existing, true, modelNameMap(tenantId));
    }

    /** DELETE /defs/{id}：逻辑删；内置禁删 400 */
    public void delete(String tenantId, Long userId, Long id) {
        requireTenant(tenantId);
        if (id == null) {
            throw new ServiceException("子智能体 id 不能为空", 400);
        }
        AssistantSubagentDef existing = requireDef(tenantId, id);
        if ("1".equals(existing.getBuiltin())) {
            throw new ServiceException("内置子智能体不能删除", 400);
        }
        int rows = defMapper.softDelete(tenantId, id, userId);
        if (rows == 0) {
            throw new ServiceException("子智能体不存在", 404);
        }
        log.info("[Subagent] 删除定义 tenant={} user={} id={} slug={}", tenantId, userId, id, existing.getSlug());
    }

    // ------------------------------------------------------------------
    // 校验纯函数（package-private/static 供单测直调）
    // ------------------------------------------------------------------

    public static boolean isValidSlug(String slug) {
        return slug != null && SLUG_PATTERN.matcher(slug).matches();
    }

    /** 由显示名推导 slug；推不出（如纯中文）返回 null，由调用方走随机 agent-xxxxxx */
    public static String suggestSlug(String name) {
        if (name == null) {
            return null;
        }
        String base = name.trim().toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9_-]+", "-")
            .replaceAll("-{2,}", "-")
            .replaceAll("^[-_]+|[-_]+$", "");
        if (base.isEmpty()) {
            return null;
        }
        if (base.length() > SubagentLimits.SLUG_MAX_LEN) {
            base = base.substring(0, SubagentLimits.SLUG_MAX_LEN);
            base = base.replaceAll("[-_]+$", "");
        }
        if (base.isEmpty() || !isValidSlug(base)) {
            return null;
        }
        return base;
    }

    /** 随机 slug：agent- + 6 位小写 hex（符合 ^[a-z0-9][a-z0-9_-]{0,47}$） */
    public static String randomSlug() {
        String hex = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "agent-" + hex;
    }

    static String validateSlug(String raw) {
        String slug = raw == null ? "" : raw.trim();
        if (!isValidSlug(slug)) {
            throw new ServiceException("标识只能是小写字母、数字、下划线和中划线，且以字母或数字开头（≤48 位）", 400);
        }
        return slug;
    }

    static List<String> normalizeAllowedTools(List<String> raw) {
        return normalizeTools(raw, SubagentToolCatalog::isSafe);
    }

    /** 专家根会话工具白名单校验：比子体多一个 doc_toolbox（2026-12-22 复核，与预置专家白名单同口径） */
    static List<String> normalizeExpertAllowedTools(List<String> raw) {
        return normalizeTools(raw, SubagentToolCatalog::isExpertTool);
    }

    private static List<String> normalizeTools(List<String> raw, Predicate<String> allowed) {
        if (raw == null) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String tool : raw) {
            if (tool == null) {
                continue;
            }
            String name = tool.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (!allowed.test(name)) {
                throw new ServiceException("工具清单含子智能体不支持的工具：" + name, 400);
            }
            out.add(name);
        }
        return new ArrayList<>(out);
    }

    static List<String> parseAllowedTools(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = JSON.readValue(json, new TypeReference<List<String>>() {
            });
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            log.warn("[Subagent] allowed_tools JSON 解析失败，按空清单处理: {}", e.getMessage());
            return List.of();
        }
    }

    private static String writeAllowedTools(List<String> tools) {
        try {
            return JSON.writeValueAsString(tools == null ? List.of() : tools);
        } catch (JsonProcessingException e) {
            throw new ServiceException("工具清单序列化失败，请重试", 500);
        }
    }

    static String normalizeThinkTier(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String tier = raw.trim();
        if (!THINK_TIERS.contains(tier)) {
            throw new ServiceException("推理档只能是 fast / balanced / deep", 400);
        }
        return tier;
    }

    static String normalizeToolsMode(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String mode = raw.trim();
        if (!TOOLS_MODE_ALL.equals(mode) && !TOOLS_MODE_CUSTOM.equals(mode)) {
            throw new ServiceException("可用工具模式只能是 all 或 custom", 400);
        }
        return mode;
    }

    static String normalizeColor(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String color = raw.trim();
        if (color.length() > SubagentLimits.COLOR_MAX_LEN) {
            throw new ServiceException("颜色值最多 " + SubagentLimits.COLOR_MAX_LEN + " 个字符", 400);
        }
        return color;
    }

    static String normalizeDescription(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.length() > SubagentLimits.DESCRIPTION_MAX_LEN) {
            throw new ServiceException("描述最多 " + SubagentLimits.DESCRIPTION_MAX_LEN + " 个字", 400);
        }
        return text;
    }

    static String normalizePrompt(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.length() > SubagentLimits.SYSTEM_PROMPT_MAX_LEN) {
            throw new ServiceException("系统提示词最多 " + SubagentLimits.SYSTEM_PROMPT_MAX_LEN + " 个字", 400);
        }
        return raw;
    }

    private static String requireName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty() || name.length() > SubagentLimits.NAME_MAX_LEN) {
            throw new ServiceException("名称须为 1–" + SubagentLimits.NAME_MAX_LEN + " 个字", 400);
        }
        return name;
    }

    private static String flagOf(Boolean value, boolean fallback) {
        if (value == null) {
            return fallback ? "1" : "0";
        }
        return value ? "1" : "0";
    }

    private static ServiceException builtinDenied() {
        return new ServiceException(BUILTIN_EDIT_DENIED, 400);
    }

    /** 内置标识保留给 ensureBuiltins 种下的内置行，自定义定义不许抢占（含按名称自动推导） */
    private static boolean isBuiltinSlug(String slug) {
        return BUILTIN_GENERAL_PURPOSE.equals(slug) || BUILTIN_EXPLORE.equals(slug);
    }

    private static void rejectBuiltinSlug(String slug) {
        if (isBuiltinSlug(slug)) {
            throw new ServiceException("标识「" + slug + "」是内置子智能体专用标识，请换一个", 409);
        }
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
    }

    // ------------------------------------------------------------------
    // 内部辅助
    // ------------------------------------------------------------------

    private String resolveNewSlug(String tenantId, String name, String rawSlug) {
        if (rawSlug != null && !rawSlug.isBlank()) {
            String slug = validateSlug(rawSlug);
            rejectBuiltinSlug(slug);
            if (defMapper.selectBySlug(tenantId, slug) != null) {
                throw new ServiceException("标识已存在，请换一个", 409);
            }
            return slug;
        }
        String candidate = suggestSlug(name);
        if (candidate != null && !isBuiltinSlug(candidate)
            && defMapper.selectBySlug(tenantId, candidate) == null) {
            return candidate;
        }
        for (int i = 0; i < 5; i++) {
            String random = randomSlug();
            if (defMapper.selectBySlug(tenantId, random) == null) {
                return random;
            }
        }
        throw new ServiceException("自动生成标识失败，请手动填写标识", 409);
    }

    private AssistantSubagentDef requireDef(String tenantId, Long id) {
        AssistantSubagentDef existing = defMapper.selectByIdTenant(tenantId, id);
        // 专家模式一期：专家行（publish_status 非 NULL）只走专家独立接口，旧写入口按不存在处理，
        // 防止绕过「编辑已共享须回审」；纯派活定义（publish_status IS NULL）照旧。
        if (existing == null || existing.getPublishStatus() != null) {
            throw new ServiceException("子智能体不存在", 404);
        }
        return existing;
    }

    private void validateModelConfig(String tenantId, Long modelConfigId) {
        if (modelConfigId == null) {
            return;
        }
        Long count = aiConfigMapper.selectCount(new LambdaQueryWrapper<AiConfig>()
            .eq(AiConfig::getConfigId, modelConfigId)
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getEnabled, "1")
            .eq(AiConfig::getUseType, "CHAT"));
        if (count == null || count == 0) {
            throw new ServiceException("所选模型不是本租户可用的 AI 调用模型，请重新选择", 400);
        }
    }

    private void persistUpdate(AssistantSubagentDef def) {
        int rows;
        try {
            rows = defMapper.updateDef(def);
        } catch (DuplicateKeyException dup) {
            throw new ServiceException("标识已存在，请换一个", 409);
        }
        if (rows == 0) {
            throw new ServiceException("子智能体不存在", 404);
        }
    }

    private List<AiConfig> usableChatConfigs(String tenantId) {
        List<AiConfig> rows = aiConfigMapper.selectList(new LambdaQueryWrapper<AiConfig>()
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getEnabled, "1")
            .eq(AiConfig::getUseType, "CHAT")
            .orderByAsc(AiConfig::getModelName)
            .orderByAsc(AiConfig::getConfigId));
        return rows == null ? List.of() : rows;
    }

    private Map<Long, String> modelNameMap(String tenantId) {
        Map<Long, String> map = new LinkedHashMap<>();
        for (AiConfig cfg : usableChatConfigs(tenantId)) {
            if (cfg != null && cfg.getConfigId() != null) {
                map.put(cfg.getConfigId(), cfg.getModelName());
            }
        }
        return map;
    }

    private static String modelLabel(AiConfig cfg) {
        String model = cfg.getModelName() == null ? "" : cfg.getModelName();
        String provider = cfg.getProvider() == null ? "" : cfg.getProvider();
        if (model.isEmpty()) {
            return provider;
        }
        return provider.isEmpty() ? model : model + " · " + provider;
    }

    private AssistantSubagentDefVo toVo(AssistantSubagentDef row, boolean canEdit, Map<Long, String> modelNames) {
        String modelName = row.getModelConfigId() == null
            ? null : modelNames.get(row.getModelConfigId());
        return new AssistantSubagentDefVo(
            row.getId(),
            row.getSlug(),
            row.getName(),
            row.getColor() == null ? SubagentLimits.DEFAULT_COLOR : row.getColor(),
            row.getModelConfigId(),
            modelName,
            row.getThinkTier(),
            row.getDescription() == null ? "" : row.getDescription(),
            row.getToolsMode() == null ? TOOLS_MODE_ALL : row.getToolsMode(),
            parseAllowedTools(row.getAllowedTools()),
            canEdit ? row.getSystemPrompt() : null,
            "1".equals(row.getInjectConventions()),
            "1".equals(row.getEnabled()),
            "1".equals(row.getBuiltin()),
            row.getSort() == null ? 0 : row.getSort(),
            canEdit);
    }

    private static List<AssistantSubagentDef> builtinDefs(String tenantId) {
        List<AssistantSubagentDef> out = new ArrayList<>(2);
        AssistantSubagentDef general = new AssistantSubagentDef();
        general.setId(IdWorker.getId());
        general.setTenantId(tenantId);
        general.setSlug(BUILTIN_GENERAL_PURPOSE);
        general.setName("通用执行");
        general.setColor(SubagentLimits.DEFAULT_COLOR);
        general.setDescription("通用执行子智能体：按父会话工具与权限完成交给你的任务");
        general.setToolsMode(TOOLS_MODE_ALL);
        general.setAllowedTools("[]");
        general.setSystemPrompt("你是子智能体，只完成交给你的任务");
        general.setInjectConventions("0");
        general.setEnabled("1");
        general.setBuiltin("1");
        general.setSourceKind("builtin");
        general.setSort(0);
        general.setDelFlag("0");
        out.add(general);

        AssistantSubagentDef explore = new AssistantSubagentDef();
        explore.setId(IdWorker.getId());
        explore.setTenantId(tenantId);
        explore.setSlug(BUILTIN_EXPLORE);
        explore.setName("只读探索");
        explore.setColor(SubagentLimits.DEFAULT_COLOR);
        explore.setDescription("只读探索子智能体：检索与阅读会话文件，不写不改");
        explore.setToolsMode(TOOLS_MODE_CUSTOM);
        explore.setAllowedTools(writeAllowedTools(List.of("read_file", "grep_files", "glob_files",
            "list_files", "read_attachment")));
        explore.setSystemPrompt("只读检索，不写文件");
        explore.setInjectConventions("0");
        explore.setEnabled("1");
        explore.setBuiltin("1");
        explore.setSourceKind("builtin");
        explore.setSort(1);
        explore.setDelFlag("0");
        out.add(explore);
        return out;
    }
}
