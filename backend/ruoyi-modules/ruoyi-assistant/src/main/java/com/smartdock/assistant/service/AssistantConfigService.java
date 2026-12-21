package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.assistant.support.ToolGateTiers;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 助手租户配置服务（批G G1，2026-10-06）：开关三态源头 + 平台默认常量。
 *
 * <p>三态口径（spec §15.5 / §18 status 端点）：
 * 关闭=无配置行或 enabled=0；开启=enabled=1 且该租户有启用的 CHAT 模型行；
 * 灰球=enabled=1 但未配模型（前端悬浮球显示灰色引导，不加载对话面板）。
 * 灰球是派生态不落库——单一事实源 enabled，避免两处开关打架。</p>
 *
 * <p>降级纪律（§6.1 边车不拖主车）：PG 读配置异常→503 话术拒绝，绝不放行无闸通过；
 * degraded 标志由准入闸 Redis 探针派生（Redis 挂=只读降级态）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantConfigService {

    /** 平台默认：每用户每日回合上限（Q5） */
    public static final int PLATFORM_DAILY_ROUNDS = 50;
    /** 平台默认：租户日预算（元， Q16；上线压测后再校准种子） */
    public static final BigDecimal PLATFORM_DAILY_BUDGET = new BigDecimal("50.0000");
    /** 平台默认：长期记忆关（拍板⑥，P1 恒关） */
    public static final String PLATFORM_MEMORY_ENABLED = "0";
    /** 平台默认：压缩触发阈值（60K 档） */
    public static final int PLATFORM_COMPACTION_TOKENS = 60000;
    /** 平台默认：每人每日联网搜索次数上限（业务批3-④ #17，grill Q7A=20 次免费额度） */
    public static final int PLATFORM_WEBSEARCH_LIMIT = 20;
    /** 平台默认：每日摘要关（五需求批 R4b / Q7-C；租户在管理页开） */
    public static final String PLATFORM_DIGEST_ENABLED = "0";
    /** 平台默认：助手对外称呼（快刀批 Q6，2026-10-20；租户可改，前端 8 处硬编码收敛于此） */
    public static final String PLATFORM_ASSISTANT_NAME = "SmartDock 小助手";
    /** 平台默认：子智能体派活总在后台（2026-12-19；1=总在后台，0=可前台同步等待） */
    public static final String PLATFORM_SUBAGENT_ALWAYS_BACKGROUND = "1";

    /** 记忆小开关（D15，2026-12-20）：assistant_config.memory_options JSON 对象键名 */
    public static final String MEMORY_OPTION_AUTO = "auto";
    public static final String MEMORY_OPTION_RECALL = "recall";
    public static final String MEMORY_OPTION_CONSOLIDATE = "consolidate";
    /** 自动记开关取值 */
    public static final String MEMORY_AUTO_ON = "1";
    public static final String MEMORY_AUTO_OFF = "0";
    /** 取用方式取值 */
    public static final String MEMORY_RECALL_CATALOG = "catalog";
    public static final String MEMORY_RECALL_DIGEST = "digest";
    /** 整理模式取值 */
    public static final String MEMORY_CONSOLIDATE_PREVIEW = "preview";
    public static final String MEMORY_CONSOLIDATE_AUTO = "auto";

    private final AssistantConfigMapper configMapper;
    private final AiConfigMapper aiConfigMapper;
    private final AssistantAdmissionGate admissionGate;

    /** 生效配置视图（行存在与否 + 两级默认合并结果；websearchLimitPerUser 批④起联网配额租户默认；
     *  digestEnabled 五需求批 R4b 起每日摘要开关；assistantName 快刀批 Q6 起助手称呼；
     *  dailyCreditLimitPerUser 额度三级管控批（2026-11-26）起企业默认积分上限，
     *  <b>可空是语义</b>：null=没设（算上限时落到套餐建议值），不能拿平台默认填平）。
     *  {@code subagentAlwaysBackground}（2026-12-19 子智能体批）默认 true（'1'=派活总在后台）。 */
    public record EffectiveConfig(boolean rowPresent, boolean enabled, int dailyRoundLimitPerUser,
                                  BigDecimal dailyBudgetAmount, String memoryEnabled, int compactionTriggerTokens,
                                  int websearchLimitPerUser, String digestEnabled, String assistantName,
                                  Map<String, String> toolGate, Integer dailyCreditLimitPerUser,
                                  Map<String, String> memoryOptions, boolean subagentAlwaysBackground) {

        /** 旧 11 参构造兼容：记忆按空表、子智能体默认「总在后台」 */
        public EffectiveConfig(boolean rowPresent, boolean enabled, int dailyRoundLimitPerUser,
                               BigDecimal dailyBudgetAmount, String memoryEnabled, int compactionTriggerTokens,
                               int websearchLimitPerUser, String digestEnabled, String assistantName,
                               Map<String, String> toolGate, Integer dailyCreditLimitPerUser) {
            this(rowPresent, enabled, dailyRoundLimitPerUser, dailyBudgetAmount, memoryEnabled,
                compactionTriggerTokens, websearchLimitPerUser, digestEnabled, assistantName, toolGate,
                dailyCreditLimitPerUser, Map.of(), true);
        }

        /** 旧 12 参构造兼容（记忆批）：子智能体默认「总在后台」 */
        public EffectiveConfig(boolean rowPresent, boolean enabled, int dailyRoundLimitPerUser,
                               BigDecimal dailyBudgetAmount, String memoryEnabled, int compactionTriggerTokens,
                               int websearchLimitPerUser, String digestEnabled, String assistantName,
                               Map<String, String> toolGate, Integer dailyCreditLimitPerUser,
                               Map<String, String> memoryOptions) {
            this(rowPresent, enabled, dailyRoundLimitPerUser, dailyBudgetAmount, memoryEnabled,
                compactionTriggerTokens, websearchLimitPerUser, digestEnabled, assistantName, toolGate,
                dailyCreditLimitPerUser, memoryOptions, true);
        }

        /** 旧 12 参构造兼容（子智能体批）：记忆按空表 */
        public EffectiveConfig(boolean rowPresent, boolean enabled, int dailyRoundLimitPerUser,
                               BigDecimal dailyBudgetAmount, String memoryEnabled, int compactionTriggerTokens,
                               int websearchLimitPerUser, String digestEnabled, String assistantName,
                               Map<String, String> toolGate, Integer dailyCreditLimitPerUser,
                               boolean subagentAlwaysBackground) {
            this(rowPresent, enabled, dailyRoundLimitPerUser, dailyBudgetAmount, memoryEnabled,
                compactionTriggerTokens, websearchLimitPerUser, digestEnabled, assistantName, toolGate,
                dailyCreditLimitPerUser, Map.of(), subagentAlwaysBackground);
        }

        /** 自动记开关：只有显式 "0" 是关，缺键/其它（含缺省）都算开 */
        public boolean memoryAutoEnabled() {
            String value = memoryOptions == null ? null : memoryOptions.get(MEMORY_OPTION_AUTO);
            return !MEMORY_AUTO_OFF.equals(value);
        }

        /** 取用方式：只认 catalog / digest，别的（含缺键）一律回落 catalog */
        public String memoryRecallMode() {
            String value = memoryOptions == null ? null : memoryOptions.get(MEMORY_OPTION_RECALL);
            return MEMORY_RECALL_DIGEST.equals(value) ? MEMORY_RECALL_DIGEST : MEMORY_RECALL_CATALOG;
        }

        /** 整理模式：只认 preview / auto，别的（含缺键）一律回落 preview */
        public String memoryConsolidateMode() {
            String value = memoryOptions == null ? null : memoryOptions.get(MEMORY_OPTION_CONSOLIDATE);
            return MEMORY_CONSOLIDATE_AUTO.equals(value) ? MEMORY_CONSOLIDATE_AUTO : MEMORY_CONSOLIDATE_PREVIEW;
        }
    }

    private static final List<String> MEMORY_OPTION_ORDER =
        List.of(MEMORY_OPTION_AUTO, MEMORY_OPTION_RECALL, MEMORY_OPTION_CONSOLIDATE);
    private static final Set<String> MEMORY_OPTION_KEYS = Set.copyOf(MEMORY_OPTION_ORDER);

    /** 宽松读 memory_options JSON 对象为键值表（坏 JSON/非对象→空表；非字符串值转字符串） */
    public static Map<String, String> parseMemoryOptions(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode root = GATE_MAPPER.readTree(raw);
            if (root == null || !root.isObject()) {
                return Map.of();
            }
            Map<String, String> out = new LinkedHashMap<>();
            root.fields().forEachRemaining(entry -> {
                JsonNode value = entry.getValue();
                if (entry.getKey() == null || value == null || value.isNull()) {
                    return;
                }
                out.put(entry.getKey(), value.isContainerNode() ? value.toString() : value.asText());
            });
            return out;
        } catch (Exception e) {
            log.warn("[AssistantConfig] memory_options JSON 非法，按空表处理 raw={}", raw);
            return Map.of();
        }
    }

    /** 写侧解析：必须是 JSON 对象；认不出的键静默丢弃，认得的键值不合法报 400 人话 */
    private static Map<String, String> parseIncomingMemoryOptions(String raw) {
        JsonNode root;
        try {
            root = GATE_MAPPER.readTree(raw);
        } catch (Exception e) {
            throw new ServiceException("memoryOptions 必须是 JSON 对象", 400);
        }
        if (root == null || !root.isObject()) {
            throw new ServiceException("memoryOptions 必须是 JSON 对象", 400);
        }
        Map<String, String> recognized = new LinkedHashMap<>();
        root.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            if (!MEMORY_OPTION_KEYS.contains(key)) {
                return;
            }
            recognized.put(key, validateMemoryOptionValue(key, entry.getValue()));
        });
        return recognized;
    }

    private static String validateMemoryOptionValue(String key, JsonNode node) {
        String text = node == null || node.isNull() || node.isContainerNode() ? null : node.asText();
        boolean valid = switch (key) {
            case MEMORY_OPTION_AUTO -> MEMORY_AUTO_ON.equals(text) || MEMORY_AUTO_OFF.equals(text);
            case MEMORY_OPTION_RECALL -> MEMORY_RECALL_CATALOG.equals(text) || MEMORY_RECALL_DIGEST.equals(text);
            case MEMORY_OPTION_CONSOLIDATE -> MEMORY_CONSOLIDATE_PREVIEW.equals(text)
                || MEMORY_CONSOLIDATE_AUTO.equals(text);
            default -> false;
        };
        if (!valid) {
            String allowed = switch (key) {
                case MEMORY_OPTION_AUTO -> "0 / 1";
                case MEMORY_OPTION_RECALL -> "catalog / digest";
                default -> "preview / auto";
            };
            throw new ServiceException("memoryOptions 里 " + key + " 的取值不合法（只认 " + allowed + "）", 400);
        }
        return text;
    }

    /** 合并原有选项 + 本次提交（没提到的键保持原值）；结果为空返回 null */
    private static String mergeMemoryOptions(String existingRaw, String incomingRaw) {
        Map<String, String> existing = parseMemoryOptions(existingRaw);
        Map<String, String> merged = new LinkedHashMap<>();
        for (String key : MEMORY_OPTION_ORDER) {
            if (existing.containsKey(key)) {
                merged.put(key, existing.get(key));
            }
        }
        merged.putAll(parseIncomingMemoryOptions(incomingRaw));
        Map<String, String> canonical = new LinkedHashMap<>();
        for (String key : MEMORY_OPTION_ORDER) {
            if (merged.containsKey(key)) {
                canonical.put(key, merged.get(key));
            }
        }
        if (canonical.isEmpty()) {
            return null;
        }
        try {
            return GATE_MAPPER.writeValueAsString(canonical);
        } catch (Exception e) {
            throw new ServiceException("记忆选项序列化失败，请重试");
        }
    }

    /** 读租户生效配置：无行=平台默认（默认关闭） */
    public EffectiveConfig effective(String tenantId) {
        AssistantConfig row = TenantHelper.ignore(() -> configMapper.selectById(tenantId));
        if (row == null) {
            return new EffectiveConfig(false, false, PLATFORM_DAILY_ROUNDS,
                PLATFORM_DAILY_BUDGET, PLATFORM_MEMORY_ENABLED, PLATFORM_COMPACTION_TOKENS,
                PLATFORM_WEBSEARCH_LIMIT, PLATFORM_DIGEST_ENABLED, PLATFORM_ASSISTANT_NAME,
                Map.of(), null, Map.of(), "1".equals(PLATFORM_SUBAGENT_ALWAYS_BACKGROUND));
        }
        return new EffectiveConfig(true, "1".equals(row.getEnabled()),
            row.getDailyRoundLimitPerUser() == null ? PLATFORM_DAILY_ROUNDS : row.getDailyRoundLimitPerUser(),
            row.getDailyBudgetAmount() == null ? PLATFORM_DAILY_BUDGET : row.getDailyBudgetAmount(),
            row.getMemoryEnabled() == null ? PLATFORM_MEMORY_ENABLED : row.getMemoryEnabled(),
            row.getCompactionTriggerTokens() == null ? PLATFORM_COMPACTION_TOKENS : row.getCompactionTriggerTokens(),
            row.getWebsearchLimitPerUser() == null ? PLATFORM_WEBSEARCH_LIMIT : row.getWebsearchLimitPerUser(),
            row.getDigestEnabled() == null ? PLATFORM_DIGEST_ENABLED : row.getDigestEnabled(),
            normalizeName(row.getAssistantName()),
            parseToolGate(row.getToolGate()),
            // 额度三级管控批：-2 与 NULL 同义（写入侧已归一，这里兜历史脏值）
            normalizeCreditLimit(row.getDailyCreditLimitPerUser()),
            parseMemoryOptions(row.getMemoryOptions()),
            // 2026-12-19 子智能体：null/脏值按平台默认 true（仅显式 '0' 才关）
            !"0".equals(row.getSubagentAlwaysBackground()));
    }

    /** 企业默认积分上限归一（读侧）：-2 = 显式「跟随套餐」，与 NULL 同义；其余原样（含 -1 = 不限） */
    public static Integer normalizeCreditLimit(Integer raw) {
        return raw == null || raw == -2 ? null : raw;
    }

    /**
     * 批1 Q1=B：tool_gate JSON 解析（工具名→off/member/admin）；空=空表不覆盖。
     * 三审回修（dspro P1-2）：坏 JSON/非法值 fail-closed——解析失败按「全部关闭」
     * 处理并留 ERROR 日志，管理员已关的工具不会因配置被污染而静默复活（PUT 侧
     * 有值域校验，脏值只可能来自手工改库，全关+日志=立刻可见可修，比放行安全）。
     * public static 纯函数：跨模块单测（ToolRegistryGateTest）直调。
     */
    /** 独立 mapper（批1-C 回修）：JsonUtils 静态块依赖 Spring 容器，纯函数单测调不动（批1 旧坑） */
    private static final com.fasterxml.jackson.databind.ObjectMapper GATE_MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    public static java.util.Map<String, String> parseToolGate(String raw) {
        if (raw == null || raw.isBlank()) {
            return java.util.Map.of();
        }
        try {
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> parsed = GATE_MAPPER.readValue(raw, java.util.Map.class);
            java.util.Map<String, String> gate = new LinkedHashMap<>();
            parsed.forEach((k, v) -> {
                if (k != null && v != null) {
                    // 值域归一（fail-closed 同口径）：支持存量 off/member/admin 与新三档
                    // 中文标签「停用 / 成员可用 / 仅管理员」，非法值（手工改库产物）一律按 off
                    String val = ToolGateTiers.normalize(String.valueOf(v));
                    gate.put(k, val == null ? "off" : val);
                }
            });
            return gate;
        } catch (Exception e) {
            log.error("[AssistantConfig] tool_gate JSON 非法，按全关闭处理（tenant 配置被污染，请管理员重新保存开关矩阵）raw={}", raw, e);
            return allOffGate();
        }
    }

    /** 序列化单点（D-1#6 测试锚点）：空/null → "" 哨兵（=清空覆盖），非空 → JSON */
    public static String serializeGate(java.util.Map<String, String> gate) {
        if (gate == null || gate.isEmpty()) {
            return "";
        }
        try {
            return GATE_MAPPER.writeValueAsString(gate);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            // Map<String,String> 结构固定，序列化失败理论不可达；兜底让调用方人话感知
            throw new ServiceException("工具开关序列化失败，请重试");
        }
    }

    /** 坏配置兜底：全工具 off（与 ToolRegistry.allToolNames 单点同源，防解析失败时 fail-open）。
     *  G4 三审回修（dsflash P2-4）：加 __poisoned__ 哨兵——MCP 挂载侧（McpPilotService）
     *  看到哨兵即跳过全部外部服务挂载，否则坏 JSON 下 mcp: 键不在本表，已关闭的
     *  外部服务会静默复活（fail-open）；平台工具读不到键=默认档不受影响 */
    private static java.util.Map<String, String> allOffGate() {
        java.util.Map<String, String> closed = new java.util.LinkedHashMap<>();
        for (String name : com.smartdock.assistant.engine.core.ToolRegistry.allToolNames()) {
            closed.put(name, "off");
        }
        // B 批三审回修 P2-1：技能行一并 off——污染态下技能侧同样 fail-closed，
        // 否则管理员已关的技能会借坏 JSON 静默复活（与工具行同族漏洞）
        for (com.smartdock.assistant.engine.core.SkillAssets.LoadedSkill sk
            : com.smartdock.assistant.engine.core.SkillAssets.skills()) {
            closed.put("skill:" + sk.id(), "off");
        }
        closed.put(POISONED_GATE_SENTINEL, "off");
        return closed;
    }

    /** 坏 tool_gate JSON 的哨兵键（不进管理面保存校验白名单，仅作挂载侧 fail-closed 信号） */
    public static final String POISONED_GATE_SENTINEL = "__poisoned__";

    /** 称呼归一（读侧）：空白一律=平台默认，非空 trim 后直出（写侧已限长） */
    private static String normalizeName(String raw) {
        if (raw == null || raw.isBlank()) {
            return PLATFORM_ASSISTANT_NAME;
        }
        return raw.trim();
    }

    /**
     * 租户开关闸（resolver 链第二环）：关闭→403 人话；PG 异常→503 降级拒绝。
     */
    public void assertOpen(String tenantId) {
        EffectiveConfig c;
        try {
            c = effective(tenantId);
        } catch (Exception e) {
            log.error("[AssistantConfig] 配置表不可读, 助手降级拒绝 tenant={}", tenantId, e);
            throw new ServiceException("AI 助手暂不可用，请稍后再试", 503);
        }
        if (!c.enabled()) {
            throw new ServiceException("AI 助手未开通，请联系管理员开通后再使用", 403);
        }
    }

    /**
     * 该租户是否已配启用 CHAT 模型行（灰球判定；与 AssistantModelFactory 同口径但轻量不建模型）。
     *
     * @return true=有；false=确实没有；null=探测失败（不知道）——查询故障不能冒充「没模型」，
     *         状态端点据此把前端归到 unknown，而不是收起输入框说「还没接入模型」
     */
    public Boolean modelConfigured(String tenantId) {
        try {
            Long n = TenantHelper.ignore(() -> aiConfigMapper.selectCount(
                new LambdaQueryWrapper<AiConfig>()
                    .eq(AiConfig::getTenantId, tenantId)
                    .eq(AiConfig::getEnabled, "1")
                    .eq(AiConfig::getUseType, "CHAT")));
            return n != null && n > 0;
        } catch (Exception e) {
            log.warn("[AssistantConfig] 模型配置探测失败 tenant={}: {}", tenantId, e.getMessage());
            return null;
        }
    }

    /** 基础设施降级标志（status 端点）：Redis 探针，挂=true（前端展示降级标识） */
    public boolean degraded() {
        return !admissionGate.healthy();
    }

    /** 覆盖行原文（config 读端点回显用） */
    public AssistantConfig raw(String tenantId) {
        return TenantHelper.ignore(() -> configMapper.selectById(tenantId));
    }

    /**
     * 批1 Q1=B（2026-10-21）：工具开关矩阵整列写入（POST /assistant/toolgate）。
     * 只动 tool_gate 列——不走 update() 整行合并，避免与联网/称呼校验互相牵连。
     * 三审回修（三席共识 P2）：单条 upsertToolGate 替代 select-then-insert/update——
     * 首插撞主键竞态消掉（并发首插后到者不再 500），在位行只 patch tool_gate。
     */
    public void updateToolGate(String tenantId, java.util.Map<String, String> gate) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("tenantId 不能为空");
        }
        // 清空用 "" 哨兵（upsertToolGate SQL 直写 EXCLUDED 不 COALESCE，不依赖全局
        // updateStrategy=NOT_NULL——D-1#6 加固：即使全局策略改 NOT_EMPTY 清空也不失效）
        java.util.Map<String, String> canonical = null;
        if (gate != null && !gate.isEmpty()) {
            canonical = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<String, String> e : gate.entrySet()) {
                String normalized = ToolGateTiers.normalize(e.getValue());
                canonical.put(e.getKey(), normalized == null ? e.getValue() : normalized);
            }
        }
        String json = serializeGate(canonical);
        AssistantConfig patch = new AssistantConfig();
        patch.setTenantId(tenantId);
        patch.setToolGate(json);
        TenantHelper.ignore(() -> configMapper.upsertToolGate(patch));
    }

    /**
     * 2026-12-19 子智能体行为开关（PUT /assistant/subagent/behavior）：
     * 只动 {@code subagent_always_background} 列，单条 upsert 消并发首插撞主键；
     * 无租户行时按平台默认建行（enabled='0' 保持「未配置=助手关闭」语义）。
     */
    public void updateSubagentAlwaysBackground(String tenantId, boolean alwaysBackground) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("tenantId 不能为空");
        }
        AssistantConfig patch = new AssistantConfig();
        patch.setTenantId(tenantId);
        patch.setSubagentAlwaysBackground(alwaysBackground ? "1" : "0");
        TenantHelper.ignore(() -> configMapper.upsertSubagentAlwaysBackground(patch));
    }

    /**
     * 管理端写租户覆盖行（upsert）。部分提交语义（dsflash P2-5 修）：null 字段
     * =保持原值（首插则落 DB 默认）——SQL 侧 EXCLUDED 已被 INSERT COALESCE 污染
     * 分不出"传的默认"与"没传"，故 service 层先读在位行合并非空字段再整行 upsert。
     */
    public void update(AssistantConfig config) {
        if (config.getTenantId() == null || config.getTenantId().isBlank()) {
            throw new ServiceException("tenantId 不能为空");
        }
        // 记忆小开关：先留本次是否提交的标记（existing 合并可能回填原值，不能拿它当"传了"）
        String incomingMemoryOptions = config.getMemoryOptions();
        // 业务批3-④（dspro P2-2）：联网租户默认列范围校验——0=全租户未开放（DISABLED 语义，
        // 单人覆盖侧 validateLimit 下限是 1，只有租户列能整体关停），负数/超界拒绝
        // 额度三级管控批（Q12=1 / Q20=1）：放开 -1 = 不限（可越过套餐档）；其余负数仍拒
        if (config.getWebsearchLimitPerUser() != null
            && config.getWebsearchLimitPerUser() != -1
            && (config.getWebsearchLimitPerUser() < 0 || config.getWebsearchLimitPerUser() > 10000)) {
            throw new ServiceException("每人每日联网次数须在 0~10000 之间（0=关闭联网搜索，-1=不限）", 400);
        }
        // 快刀批 Q6：助手称呼——提交了才动：trim、超长拒绝；空白=显式清除回落平台默认
        // （空串哨兵直通合并，upsert 前归一为 NULL；null=未提交保持原值）
        if (config.getAssistantName() != null) {
            String n = config.getAssistantName().trim();
            if (n.length() > 50) {
                throw new ServiceException("助手称呼最多 50 个字", 400);
            }
            config.setAssistantName(n);
        }
        // 额度三级管控批（Q4=3 / Q20=1）：企业默认积分上限值域——正数=上限（1..10000），
        // -1=不限（越过套餐建议值），-2=显式「跟随套餐」（落库归一为 NULL）；不给 0（0 在
        // 回合/联网上是急停语义，积分列不沿用，避免一个 0 出现两种解释）
        Integer creditLimit = config.getDailyCreditLimitPerUser();
        if (creditLimit != null && creditLimit != -1 && creditLimit != -2
            && (creditLimit < 1 || creditLimit > 10000)) {
            throw new ServiceException("每人每天积分上限须在 1~10000 之间，或选「不限」/「跟随套餐」", 400);
        }
        // 2026-12-19 子智能体：开关键值域 0/1（null=未提交保持原值）
        if (config.getSubagentAlwaysBackground() != null
            && !"0".equals(config.getSubagentAlwaysBackground())
            && !"1".equals(config.getSubagentAlwaysBackground())) {
            throw new ServiceException("子智能体后台开关只接受 0/1", 400);
        }
        AssistantConfig existing = raw(config.getTenantId());
        if (existing != null) {
            if (config.getEnabled() == null) {
                config.setEnabled(existing.getEnabled());
            }
            if (config.getDailyRoundLimitPerUser() == null) {
                config.setDailyRoundLimitPerUser(existing.getDailyRoundLimitPerUser());
            }
            if (config.getDailyBudgetAmount() == null) {
                config.setDailyBudgetAmount(existing.getDailyBudgetAmount());
            }
            if (config.getMemoryEnabled() == null) {
                config.setMemoryEnabled(existing.getMemoryEnabled());
            }
            if (config.getCompactionTriggerTokens() == null) {
                config.setCompactionTriggerTokens(existing.getCompactionTriggerTokens());
            }
            // 业务批3-④：租户联网默认列同步合并——漏并则部分提交会把该列回落 DDL 默认 20
            if (config.getWebsearchLimitPerUser() == null) {
                config.setWebsearchLimitPerUser(existing.getWebsearchLimitPerUser());
            }
            // 五需求批 R4b：每日摘要开关同口径合并（漏并=静默关掉租户已开的摘要）
            if (config.getDigestEnabled() == null) {
                config.setDigestEnabled(existing.getDigestEnabled());
            }
            // 快刀批 Q6：称呼合并——null=未提交保持原值（"" 已是显式清除哨兵，不进这支）
            if (config.getAssistantName() == null) {
                config.setAssistantName(existing.getAssistantName());
            }
            // 额度三级管控批：null=未提交保持原值；-2=显式清除（直通到 mapper 归一成 NULL，
            // 不进这支）。这一列不能靠 SQL 侧 COALESCE 兜——那只能保持原值、清不回「跟随套餐」
            if (config.getDailyCreditLimitPerUser() == null) {
                config.setDailyCreditLimitPerUser(existing.getDailyCreditLimitPerUser());
            }
            // 记忆小开关：null=未提交保持原值（传了才在下面校验合并）
            if (config.getMemoryOptions() == null) {
                config.setMemoryOptions(existing.getMemoryOptions());
            }
            // 2026-12-19 子智能体：null=未提交保持原值（漏并=部分保存静默把租户开关打回默认在后台）
            if (config.getSubagentAlwaysBackground() == null) {
                config.setSubagentAlwaysBackground(existing.getSubagentAlwaysBackground());
            }
        }
        if (incomingMemoryOptions != null) {
            config.setMemoryOptions(mergeMemoryOptions(
                existing == null ? null : existing.getMemoryOptions(), incomingMemoryOptions));
        }
        if (config.getDigestEnabled() != null && !"0".equals(config.getDigestEnabled())
            && !"1".equals(config.getDigestEnabled())) {
            throw new ServiceException("每日摘要开关只接受 0/1", 400);
        }
        // 快刀批 Q6：空串哨兵归一为 NULL（读侧见 NULL/空白=平台默认；顺带自愈历史脏 "" 行）
        if (config.getAssistantName() != null && config.getAssistantName().isEmpty()) {
            config.setAssistantName(null);
        }
        TenantHelper.ignore(() -> configMapper.upsert(config));
    }

    /**
     * 每日摘要已开启的租户行（五需求批 R4b / Q7-C，08:00 job 扫描用）：
     * enabled=1（总闸关=摘要也不发）且 digest_enabled=1。类级 @InterceptorIgnore，
     * 全表扫不串租户。
     */
    public java.util.List<AssistantConfig> digestEnabledTenants() {
        return TenantHelper.ignore(() -> configMapper.selectList(
            new LambdaQueryWrapper<AssistantConfig>()
                .eq(AssistantConfig::getEnabled, "1")
                .eq(AssistantConfig::getDigestEnabled, "1")));
    }

    /**
     * 管理页统计头（ZCode 对齐 Q4 批C）：全租户四计数 + 本月费用。
     * 只读聚合，读失败不拖垮管理页（前端各数显示 —）。
     */
    public com.smartdock.assistant.domain.vo.AssistantAdminStatsVo adminStats(String tenantId) {
        return TenantHelper.ignore(() -> configMapper.selectAdminStats(tenantId));
    }
}
