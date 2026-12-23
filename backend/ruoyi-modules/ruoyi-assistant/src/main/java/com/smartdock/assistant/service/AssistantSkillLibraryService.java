package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSkillAudit;
import com.smartdock.assistant.domain.model.AssistantSkillInstallRequest;
import com.smartdock.assistant.domain.model.AssistantSkillLibraryItem;
import com.smartdock.assistant.domain.model.AssistantSkillLibrarySource;
import com.smartdock.assistant.domain.model.AssistantSkillSelfInstallPolicy;
import com.smartdock.assistant.domain.vo.AssistantSkillLibraryVo;
import com.smartdock.assistant.engine.core.DatabaseSkillRepository;
import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.SkillAssets;
import com.smartdock.assistant.engine.tools.SkillLibrarySearchTool;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.mapper.AssistantSkillAuditMapper;
import com.smartdock.assistant.mapper.AssistantSkillInstallRequestMapper;
import com.smartdock.assistant.mapper.AssistantSkillLibraryItemMapper;
import com.smartdock.assistant.mapper.AssistantSkillLibrarySourceMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSkillSelfInstallPolicyMapper;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.mapper.SysTenantMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantSkillLibraryService {

    public static final String OFFICIAL_SOURCE_ID = "official";
    /** Q16：前端外部粘贴导入的固定来源标识（只受 allowImport 管，不受目录来源白名单约束） */
    public static final String EXTERNAL_SOURCE_ID = "external";
    /** Q16 与前端导入表单契约一致：整份 SKILL.md / 清单 ≤200KB（按 UTF-8 字节，不看字符数） */
    static final int BODY_MAX_BYTES = 200 * 1024;
    static final int DESC_MAX = 1024;
    static final int NAME_MAX = 64;
    static final Pattern SKILL_ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    static final Pattern SOURCE_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    static final String REQUEST_PENDING = "PENDING";
    static final String REQUEST_APPROVED = "APPROVED";
    static final String REQUEST_REJECTED = "REJECTED";

    /** Q9（2026-12-17）：search_skill_library 最多返回 20 条提示（防一次性塞爆模型上下文） */
    static final int SEARCH_MAX_ITEMS = 20;
    /** Q9 installMode 三值 */
    public static final String INSTALL_MODE_SELF = "self_install";
    public static final String INSTALL_MODE_APPROVAL = "approval_required";
    public static final String INSTALL_MODE_REJECT = "reject_direct";

    private final AssistantSkillMapper skillMapper;
    private final AssistantSkillLibrarySourceMapper sourceMapper;
    private final AssistantSkillLibraryItemMapper itemMapper;
    private final AssistantSkillSelfInstallPolicyMapper policyMapper;
    private final AssistantSkillInstallRequestMapper requestMapper;
    private final AssistantSkillAuditMapper auditMapper;

    /**
     * Q9（2026-12-17）：把只读查询入口绑给 engine 层的 {@code search_skill_library} 工具
     * （照 AssistantConversionHolder 写法，不给 ToolDeps 加字段）。只绑读，不绑任何安装动作——
     * 模型没有安装权限，安装必须由用户确认后调用本服务的现有 Q16 端点。
     */
    @jakarta.annotation.PostConstruct
    void bindSearchToolBridge() {
        SkillLibrarySearchTool.bind(this::searchLibrary);
    }

    record EffectivePolicy(boolean enabled, boolean allowImport, List<String> allowedSourceIds,
                           Long updateBy, Date updateTime) {
    }

    EffectivePolicy policyOf(String tenantId) {
        AssistantSkillSelfInstallPolicy row;
        try {
            row = policyMapper.selectByTenant(tenantId);
        } catch (Exception e) {
            log.error("[SkillLibrary] policy read failed tenant={}", tenantId, e);
            throw new ServiceException("自助安装策略读取失败，请稍后重试", 503);
        }
        if (row == null) {
            return new EffectivePolicy(true, true, List.of(), null, null);
        }
        boolean enabled = row.getEnabled() == null || row.getEnabled() != 0;
        boolean allowImport = row.getAllowImport() == null || row.getAllowImport() != 0;
        return new EffectivePolicy(enabled, allowImport, parseSources(row.getAllowedSourceIds()),
            row.getUpdateBy(), row.getUpdateTime());
    }

    static List<String> parseSources(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String v = part.trim();
            if (!v.isEmpty() && !out.contains(v)) {
                out.add(v);
            }
        }
        return List.copyOf(out);
    }

    static String sourcesToString(List<String> sources) {
        if (sources == null || sources.isEmpty()) {
            return "";
        }
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String s : sources) {
            if (s != null && !s.isBlank()) {
                set.add(s.trim());
            }
        }
        return String.join(",", set);
    }

    static boolean sourceAllowed(EffectivePolicy policy, String sourceId) {
        return policy.allowedSourceIds().isEmpty() || policy.allowedSourceIds().contains(sourceId);
    }

    boolean sourceEnabled(String tenantId, String sourceId) {
        if (OFFICIAL_SOURCE_ID.equals(sourceId)) {
            AssistantSkillLibrarySource row = sourceMapper.selectBySourceId(tenantId, sourceId);
            return row == null || row.getEnabled() == null || row.getEnabled() != 0;
        }
        AssistantSkillLibrarySource row = sourceMapper.selectBySourceId(tenantId, sourceId);
        return row != null && (row.getEnabled() == null || row.getEnabled() != 0);
    }

    Map<String, String> sourceNames(String tenantId) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put(OFFICIAL_SOURCE_ID, "平台官方技能");
        List<AssistantSkillLibrarySource> rows = sourceMapper.selectByTenant(tenantId);
        if (rows != null) {
            for (AssistantSkillLibrarySource r : rows) {
                if (r != null && r.getSourceId() != null) {
                    out.put(r.getSourceId(),
                        r.getName() == null || r.getName().isBlank() ? r.getSourceId() : r.getName());
                }
            }
        }
        return out;
    }

    Map<String, AssistantSkill> localSkills(String tenantId) {
        Map<String, AssistantSkill> out = new LinkedHashMap<>();
        List<AssistantSkill> rows = skillMapper.selectLocalByTenant(tenantId);
        if (rows != null) {
            for (AssistantSkill r : rows) {
                if (r != null && r.getSkillId() != null) {
                    out.put(r.getSkillId(), r);
                }
            }
        }
        return out;
    }

    static boolean intFlag(Integer v) {
        return v != null && v == 1;
    }

    /** M1：普通成员只能重新启用自己安装、不含脚本且未被管理员改动过的纯提示词技能。 */
    static boolean memberCanReenable(AssistantSkill row, Long operatorId) {
        if (intFlag(row.getHasScripts())) {
            return false;
        }
        if (row.getInstalledBy() == null || !row.getInstalledBy().equals(operatorId)) {
            return false;
        }
        return row.getUpdateBy() == null || row.getUpdateBy().equals(operatorId);
    }

    /** M2：内置技能或合并目录里已有同名项时，成员不得导入/安装占坑覆盖。 */
    static boolean reservedSkillId(String tenantId, String skillId) {
        if (BuiltinSkillCatalog.isBuiltin(skillId)) {
            return true;
        }
        for (SkillAssets.LoadedSkill catalog : SkillAssets.skillsForCatalog(tenantId)) {
            if (skillId.equals(catalog.id())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 可见条目 = 平台默认（000000）∪ 本租户条目；同 sourceId+skillId 时本租户行覆盖平台行。
     * Mapper 已把平台行排在前面、本租户行排在后面，这里按顺序覆盖去重。
     */
    private List<AssistantSkillLibraryItem> visibleItems(String tenantId) {
        List<AssistantSkillLibraryItem> rows = itemMapper.selectByTenant(tenantId);
        Map<String, AssistantSkillLibraryItem> merged = new LinkedHashMap<>();
        if (rows != null) {
            for (AssistantSkillLibraryItem item : rows) {
                if (item != null && item.getSourceId() != null && item.getSkillId() != null) {
                    merged.put(item.getSourceId() + "\u0000" + item.getSkillId(), item);
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    public List<AssistantSkillLibraryVo.SourceVo> listSources(String tenantId) {
        EffectivePolicy policy = policyOf(tenantId);
        Map<String, AssistantSkillLibrarySource> byId = new LinkedHashMap<>();
        List<AssistantSkillLibrarySource> rows = sourceMapper.selectByTenant(tenantId);
        if (rows != null) {
            for (AssistantSkillLibrarySource r : rows) {
                if (r != null && r.getSourceId() != null && !r.getSourceId().isBlank()) {
                    byId.put(r.getSourceId(), r);
                }
            }
        }
        if (!byId.containsKey(OFFICIAL_SOURCE_ID)) {
            AssistantSkillLibrarySource official = new AssistantSkillLibrarySource();
            official.setSourceId(OFFICIAL_SOURCE_ID);
            official.setName("平台官方技能");
            official.setDescription("平台内置技能库");
            official.setKind("official");
            official.setEnabled(1);
            byId.put(OFFICIAL_SOURCE_ID, official);
        }
        List<AssistantSkillLibraryItem> items = visibleItems(tenantId);
        List<AssistantSkillLibraryVo.SourceVo> out = new ArrayList<>();
        for (AssistantSkillLibrarySource s : byId.values()) {
            boolean enabled = s.getEnabled() == null || s.getEnabled() != 0;
            if (!enabled) {
                continue;
            }
            boolean allowed = sourceAllowed(policy, s.getSourceId());
            int count = 0;
            if (items != null) {
                for (AssistantSkillLibraryItem item : items) {
                    if (item != null && s.getSourceId().equals(item.getSourceId())
                        && (item.getEnabled() == null || item.getEnabled() != 0)) {
                        count++;
                    }
                }
            }
            out.add(new AssistantSkillLibraryVo.SourceVo(
                s.getSourceId(), s.getName() == null ? s.getSourceId() : s.getName(),
                s.getDescription() == null ? "" : s.getDescription(),
                s.getKind() == null ? "tenant" : s.getKind(),
                policy.enabled() && allowed, OFFICIAL_SOURCE_ID.equals(s.getSourceId()), allowed, count));
        }
        return out;
    }

    public List<AssistantSkillLibraryVo.AvailableVo> listAvailable(String tenantId) {
        EffectivePolicy policy = policyOf(tenantId);
        if (!policy.enabled()) {
            return List.of();
        }
        Map<String, String> names = sourceNames(tenantId);
        Map<String, AssistantSkill> installed = localSkills(tenantId);
        List<AssistantSkillLibraryItem> items = visibleItems(tenantId);
        String tenantName = tenantNameOf(tenantId);
        List<AssistantSkillLibraryVo.AvailableVo> out = new ArrayList<>();
        if (items == null) {
            return out;
        }
        for (AssistantSkillLibraryItem item : items) {
            if (item == null || item.getSkillId() == null || !SKILL_ID.matcher(item.getSkillId()).matches()
                || (item.getEnabled() != null && item.getEnabled() == 0)) {
                continue;
            }
            String sourceId = item.getSourceId() == null ? "" : item.getSourceId();
            if (!sourceAllowed(policy, sourceId) || !sourceEnabled(tenantId, sourceId)) {
                continue;
            }
            AssistantSkill row = installed.get(item.getSkillId());
            boolean isInstalled = row != null;
            boolean rowEnabled = isInstalled && (row.getDisabled() == null || row.getDisabled() != 1);
            boolean hasScripts = intFlag(item.getHasScripts());
            boolean requiresMcp = intFlag(item.getRequiresMcp());
            out.add(new AssistantSkillLibraryVo.AvailableVo(
                item.getId(), item.getSkillId(),
                item.getDisplayName() == null || item.getDisplayName().isBlank()
                    ? item.getSkillId() : item.getDisplayName(),
                item.getDescription() == null ? "" : item.getDescription(),
                sourceId, names.getOrDefault(sourceId, sourceId),
                item.getVersion() == null ? "" : item.getVersion(),
                item.getSha256() == null ? "" : item.getSha256(),
                hasScripts, requiresMcp, isInstalled, rowEnabled, hasScripts || requiresMcp,
                isInstalled ? (rowEnabled ? "enabled" : "disabled") : "available",
                tenantId == null ? "" : tenantId, tenantName));
        }
        return out;
    }

    /**
     * Q9（2026-12-17）：聊天里模型只读查询技能库（不写库、不安装）。
     *
     * <p>可见范围与本租户可安装清单一致：平台默认（000000）∪ 本租户条目、来源已启用且在自助策略
     * 白名单内、自助安装开关开启；按 skillId / 名称 / 描述做不区分大小写的包含过滤；最多 20 条。
     * 每条带 installMode 三态——MCP / 连接器类一律 reject_direct（不在聊天框直装），含脚本 /
     * 资源类 approval_required（只生成申请交平台管理员审批），纯提示词且策略允许 self_install。</p>
     */
    public AssistantSkillLibraryVo.SearchSnapshotVo searchLibrary(String tenantId, String query) {
        String tenantKey = tenantId == null || tenantId.isBlank()
            ? DatabaseSkillRepository.GLOBAL_TENANT : tenantId;
        String tenantName = tenantNameOf(tenantKey);
        EffectivePolicy policy = policyOf(tenantKey);
        List<AssistantSkillLibraryItem> items = visibleItems(tenantKey);
        List<AssistantSkillLibraryVo.SearchItemVo> out = new ArrayList<>();
        if (items == null || !policy.enabled()) {
            return new AssistantSkillLibraryVo.SearchSnapshotVo(tenantKey, tenantName, out);
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (AssistantSkillLibraryItem item : items) {
            if (item == null || item.getSkillId() == null || !SKILL_ID.matcher(item.getSkillId()).matches()
                || (item.getEnabled() != null && item.getEnabled() == 0)) {
                continue;
            }
            String sourceId = item.getSourceId() == null ? "" : item.getSourceId();
            if (!sourceAllowed(policy, sourceId) || !sourceEnabled(tenantKey, sourceId)) {
                continue;
            }
            String skillId = item.getSkillId();
            String name = item.getDisplayName() == null || item.getDisplayName().isBlank()
                ? skillId : item.getDisplayName();
            String description = item.getDescription() == null ? "" : item.getDescription();
            if (!q.isEmpty() && !matchesSkillQuery(q, skillId, name, description)) {
                continue;
            }
            boolean hasScripts = intFlag(item.getHasScripts());
            boolean requiresMcp = intFlag(item.getRequiresMcp());
            boolean needsApproval = hasScripts || requiresMcp;
            out.add(new AssistantSkillLibraryVo.SearchItemVo(
                skillId, name, description, sourceId,
                item.getVersion() == null ? "" : item.getVersion(),
                item.getSha256() == null ? "" : item.getSha256(),
                hasScripts, requiresMcp, needsApproval,
                tenantKey, tenantName,
                installModeFor(hasScripts, requiresMcp, true)));
            if (out.size() >= SEARCH_MAX_ITEMS) {
                break;
            }
        }
        return new AssistantSkillLibraryVo.SearchSnapshotVo(tenantKey, tenantName, out);
    }

    /** Q9 installMode 判定（纯函数）：MCP 拒绝直装；含脚本 / 资源 / 策略不允许走审批；其余可自助安装。 */
    public static String installModeFor(boolean hasScripts, boolean requiresMcp, boolean selfInstallAllowed) {
        if (requiresMcp) {
            return INSTALL_MODE_REJECT;
        }
        if (hasScripts || !selfInstallAllowed) {
            return INSTALL_MODE_APPROVAL;
        }
        return INSTALL_MODE_SELF;
    }

    /** Q9 查询过滤（纯函数）：按 skillId / 名称 / 描述做不区分大小写的包含匹配。 */
    static boolean matchesSkillQuery(String lowerQuery, String skillId, String name, String description) {
        if (lowerQuery == null || lowerQuery.isEmpty()) {
            return true;
        }
        return (skillId != null && skillId.toLowerCase(Locale.ROOT).contains(lowerQuery))
            || (name != null && name.toLowerCase(Locale.ROOT).contains(lowerQuery))
            || (description != null && description.toLowerCase(Locale.ROOT).contains(lowerQuery));
    }

    /**
     * Q9：租户名（sys_tenant.company_name）；取不到（纯单测无 Spring / 库无此行）回 tenantId，不报错。
     * 用 SpringUtils 惰性取 mapper——不给构造函数加字段，老单测（@InjectMocks）零改动。
     */
    static String tenantNameOf(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return "";
        }
        try {
            SysTenantMapper mapper = SpringUtils.getBean(SysTenantMapper.class);
            if (mapper != null) {
                SysTenantVo vo = mapper.selectVoByTenantIdIgnoreTenant(tenantId);
                if (vo != null && vo.getCompanyName() != null && !vo.getCompanyName().isBlank()) {
                    return vo.getCompanyName();
                }
            }
        } catch (Exception e) {
            // 取不到租户名按口径回 tenantId，不报错
        }
        return tenantId;
    }

    /**
     * Q16 可安装清单响应（与前端 SkillInstallPanel 契约一致）：available 技能数组 +
     * 本租户 PENDING 审批单 + 审计记录（仅治理权限可见，由控制器传入 includeAudit）。
     */
    public AssistantSkillLibraryVo.AvailableListVo listAvailableEnvelope(String tenantId, boolean includeAudit) {
        List<AssistantSkillLibraryVo.AvailableVo> available = listAvailable(tenantId);
        List<AssistantSkillInstallRequest> requests = requestMapper.selectPendingByTenant(tenantId);
        List<AssistantSkillLibraryVo.PendingRequestVo> pending = new ArrayList<>();
        if (requests != null) {
            for (AssistantSkillInstallRequest r : requests) {
                if (r == null) {
                    continue;
                }
                pending.add(new AssistantSkillLibraryVo.PendingRequestVo(
                    r.getRequestId(), r.getSkillId(),
                    r.getDisplayName() == null || r.getDisplayName().isBlank()
                        ? r.getSkillId() : r.getDisplayName(),
                    r.getDescription() == null ? "" : r.getDescription(),
                    r.getSource() == null || r.getSource().isBlank() ? r.getSourceId() : r.getSource(),
                    r.getVersion() == null ? "" : r.getVersion(),
                    r.getSha256() == null ? "" : r.getSha256(),
                    r.getRequestedBy(), r.getRequestedAt(),
                    intFlag(r.getHasScripts()) || intFlag(r.getRequiresMcp())
                        ? "含脚本/资源或 MCP，需管理员审批" : ""));
            }
        }
        List<AssistantSkillLibraryVo.AuditRecordVo> audit = new ArrayList<>();
        if (includeAudit) {
            List<AssistantSkillAudit> rows = auditMapper.selectRecentByTenant(tenantId);
            if (rows != null) {
                for (AssistantSkillAudit a : rows) {
                    if (a == null) {
                        continue;
                    }
                    audit.add(new AssistantSkillLibraryVo.AuditRecordVo(
                        a.getId(), a.getAction(), a.getSkillId(), a.getSkillId(),
                        a.getOperatorId() == null ? "" : String.valueOf(a.getOperatorId()),
                        a.getSource() == null ? "" : a.getSource(),
                        a.getVersion() == null ? "" : a.getVersion(),
                        a.getSha256() == null ? "" : a.getSha256(), a.getCreateTime()));
                }
            }
        }
        return new AssistantSkillLibraryVo.AvailableListVo(available, pending, audit);
    }

    static String validateSkillId(String skillId) {
        String sid = skillId == null ? "" : skillId.trim();
        if (!SKILL_ID.matcher(sid).matches()) {
            throw new ServiceException("技能标识只能是小写字母/数字/中划线（<=64 位）", 400);
        }
        return sid;
    }

    static void requireInstallAllowed(EffectivePolicy policy) {
        if (!policy.enabled()) {
            throw new ServiceException("管理员已关闭成员自助安装技能", 403);
        }
    }

    /** 正文上限：按 UTF-8 字节与前端 200KB 口径一致（中文一个字 3 字节，不能用字符数放行） */
    static void requireContentWithinLimit(String content) {
        int bytes = content.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > BODY_MAX_BYTES) {
            throw new ServiceException("技能正文超长（<=200KB）", 400);
        }
    }

    static boolean detectHasScripts(String content) {
        if (content == null) {
            return false;
        }
        String s = content.toLowerCase(Locale.ROOT);
        return s.contains("scripts/") || s.contains("references/") || s.contains("assets/")
            || s.contains("#!/") || s.contains(".py") || s.contains(".sh") || s.contains(".js")
            || s.contains("python ") || s.contains("bash ") || s.contains("node ")
            || s.contains("```python") || s.contains("```bash");
    }

    static boolean detectRequiresMcp(String content) {
        if (content == null) {
            return false;
        }
        String s = content.toLowerCase(Locale.ROOT);
        return s.contains("mcp") || s.contains("stdio") || s.contains("server command")
            || s.contains("连接外部服务");
    }

    static String sha256(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new ServiceException("技能内容指纹计算失败", 500);
        }
    }

    AssistantSkillLibraryItem resolveItem(String tenantId, String sourceId, String skillId) {
        AssistantSkillLibraryItem item = itemMapper.selectByKey(tenantId, sourceId, skillId);
        if (item != null) {
            if (item.getEnabled() != null && item.getEnabled() == 0) {
                throw new ServiceException("技能已停用，无法安装", 404);
            }
            return item;
        }
        if (OFFICIAL_SOURCE_ID.equals(sourceId)) {
            for (SkillAssets.LoadedSkill sk : SkillAssets.skillsForCatalog(tenantId)) {
                if (!sk.id().equals(skillId)) {
                    continue;
                }
                AssistantSkillLibraryItem built = new AssistantSkillLibraryItem();
                built.setId(IdWorker.getId());
                built.setTenantId(tenantId);
                built.setSourceId(sourceId);
                built.setSkillId(skillId);
                built.setDisplayName(sk.name());
                built.setDescription(sk.description() == null ? "" : sk.description());
                built.setContent(sk.body());
                built.setVersion(DocumentSkillCatalog.find(skillId)
                    .map(DocumentSkillCatalog.DocSkill::sourceVersion).orElse("builtin"));
                built.setSha256(sha256(sk.body()));
                built.setHasScripts(DocumentSkillCatalog.isDocSkill(skillId) ? 1 : 0);
                built.setRequiresMcp(0);
                built.setEnabled(1);
                return built;
            }
        }
        throw new ServiceException("技能不存在或来源不可用", 404);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo install(String tenantId, Long operatorId,
                                                          String skillId, String sourceId) {
        return install(tenantId, operatorId, skillId, sourceId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo install(String tenantId, Long operatorId,
                                                          String skillId, String sourceId, boolean manager) {
        String sid = validateSkillId(skillId);
        String src = sourceId == null ? "" : sourceId.trim();
        if (src.isEmpty() || !SOURCE_ID.matcher(src).matches()) {
            throw new ServiceException("请指定合法的安装来源", 400);
        }
        EffectivePolicy policy = policyOf(tenantId);
        requireInstallAllowed(policy);
        if (!sourceAllowed(policy, src)) {
            throw new ServiceException("该来源不在允许的来源白名单中", 403);
        }
        if (!sourceEnabled(tenantId, src)) {
            throw new ServiceException("来源已停用或不存在", 403);
        }
        AssistantSkillLibraryItem item = resolveItem(tenantId, src, sid);
        return installOrRequest(tenantId, operatorId, item, src, src, "install", "install_pending", manager);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo importSkill(String tenantId, Long operatorId,
                                                                String skillId, String name, String description,
                                                                String content, String source) {
        return importSkill(tenantId, operatorId, skillId, name, description, content, source, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo importSkill(String tenantId, Long operatorId,
                                                                String skillId, String name, String description,
                                                                String content, String source, boolean manager) {
        EffectivePolicy policy = policyOf(tenantId);
        requireInstallAllowed(policy);
        if (!policy.allowImport()) {
            throw new ServiceException("管理员已关闭成员导入自定义技能", 403);
        }
        String sid = validateSkillId(skillId);
        String src = source == null || source.isBlank() ? "member" : source.trim();
        if (!SOURCE_ID.matcher(src).matches()) {
            throw new ServiceException("来源标识只能包含小写字母/数字/中划线/下划线（<=64 位）", 400);
        }
        if (OFFICIAL_SOURCE_ID.equals(src)) {
            throw new ServiceException("不能通过导入伪造官方来源，仅平台内置技能目录可使用 official", 403);
        }
        if (!manager && reservedSkillId(tenantId, sid)
            && skillMapper.selectLocalOne(tenantId, sid) == null) {
            throw new ServiceException("内置或技能目录中已存在同名技能，仅管理员可导入覆盖", 403);
        }
        // 前端外部粘贴固定 external，来源白名单下拉里不包含它；只受 allowImport 开关约束
        if (!EXTERNAL_SOURCE_ID.equals(src) && !sourceAllowed(policy, src)) {
            throw new ServiceException("该来源不在允许的来源白名单中", 403);
        }
        // legacy 默认 member 仍视为内部导入（只受 allowImport 管）；其它目录来源必须已配置且启用
        if (!EXTERNAL_SOURCE_ID.equals(src) && !"member".equals(src) && !sourceEnabled(tenantId, src)) {
            throw new ServiceException("来源已停用或不存在", 403);
        }
        if (name == null || name.isBlank()) {
            throw new ServiceException("技能名称不能为空", 400);
        }
        String displayName = name.trim();
        if (displayName.length() > NAME_MAX) {
            throw new ServiceException("技能名称超长（<=64 字）", 400);
        }
        if (description == null || description.isBlank()) {
            throw new ServiceException("技能说明不能为空", 400);
        }
        if (description.length() > DESC_MAX) {
            throw new ServiceException("技能说明超长（<=1024 字）", 400);
        }
        if (content == null || content.isBlank()) {
            throw new ServiceException("技能正文不能为空", 400);
        }
        requireContentWithinLimit(content);
        AssistantSkillLibraryItem item = new AssistantSkillLibraryItem();
        item.setId(IdWorker.getId());
        item.setTenantId(tenantId);
        item.setSourceId(src);
        item.setSkillId(sid);
        item.setDisplayName(displayName);
        item.setDescription(description.trim());
        item.setContent(content);
        item.setVersion("member-import");
        item.setSha256(sha256(content));
        item.setHasScripts(detectHasScripts(content) ? 1 : 0);
        item.setRequiresMcp(detectRequiresMcp(content) ? 1 : 0);
        item.setEnabled(1);
        return installOrRequest(tenantId, operatorId, item, src, src, "import", "import_pending", manager);
    }

    AssistantSkillLibraryVo.ActionResultVo installOrRequest(String tenantId, Long operatorId,
                                                             AssistantSkillLibraryItem item,
                                                             String sourceId, String source,
                                                             String action, String pendingAction,
                                                             boolean manager) {
        String content = item.getContent();
        if (content == null || content.isBlank()) {
            throw new ServiceException("技能正文不能为空", 400);
        }
        requireContentWithinLimit(content);
        boolean hasScripts = intFlag(item.getHasScripts()) || detectHasScripts(content);
        boolean requiresMcp = intFlag(item.getRequiresMcp()) || detectRequiresMcp(content);
        String sha = item.getSha256() == null || item.getSha256().isBlank()
            ? sha256(content) : item.getSha256();
        String skillId = item.getSkillId();
        if (hasScripts || requiresMcp) {
            String requestId = "skreq-" + UUID.randomUUID().toString().replace("-", "");
            AssistantSkillInstallRequest req = new AssistantSkillInstallRequest();
            req.setId(IdWorker.getId());
            req.setRequestId(requestId);
            req.setTenantId(tenantId);
            req.setSkillId(skillId);
            req.setDisplayName(item.getDisplayName() == null || item.getDisplayName().isBlank()
                ? skillId : item.getDisplayName());
            req.setDescription(item.getDescription() == null ? "" : item.getDescription());
            req.setContent(content);
            req.setSourceId(sourceId);
            req.setSource(source);
            req.setVersion(item.getVersion() == null ? "" : item.getVersion());
            req.setSha256(sha);
            req.setHasScripts(hasScripts ? 1 : 0);
            req.setRequiresMcp(requiresMcp ? 1 : 0);
            req.setStatus(REQUEST_PENDING);
            req.setRequestedBy(operatorId);
            req.setRequestedAt(new Date());
            requestMapper.insert(req);
            audit(tenantId, skillId, pendingAction, source, item.getVersion(), sha, operatorId,
                "脚本/资源/MCP 包需管理员审批");
            return new AssistantSkillLibraryVo.ActionResultVo(skillId, sourceId, source,
                "pending_approval", requestId, false, false, "已生成申请，等平台管理员审批（尚未启用）");
        }
        AssistantSkill row = writeInstalledSkill(tenantId, operatorId, item, sha, false, manager);
        audit(tenantId, skillId, action, row.getSource(), row.getVersion(), sha, operatorId,
            "纯提示词技能已安装并默认启用");
        return new AssistantSkillLibraryVo.ActionResultVo(skillId, sourceId, source,
            "installed", null, true, true, "已安装并启用");
    }

    /** 内置技能的最低可见档位（classpath 内置 + 文档技能均按各自档；未知技能按 member） */
    static int builtinMinRole(String skillId) {
        Integer role = BuiltinSkillCatalog.minRoleOf(skillId);
        return role == null ? ToolIdentity.LEVEL_MEMBER : role;
    }

    AssistantSkill writeInstalledSkill(String tenantId, Long operatorId,
                                       AssistantSkillLibraryItem item, String sha, boolean scripts,
                                       boolean manager) {
        // R13 共享校验：16 个通用内置技能随应用升级，技能库导入/安装/审批同样只读，不能绕开管理台保存
        if (BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(item.getSkillId())
            && !AssistantSkillAdminService.matchesBuiltinBaseline(tenantId, item.getSkillId(),
                item.getContent(), item.getDisplayName(), item.getDescription(), skillMapper)) {
            throw new ServiceException("内置通用技能随应用升级，正文只读；只能停用或调整「谁能用」", 403);
        }
        AssistantSkill existing = skillMapper.selectLocalOne(tenantId, item.getSkillId());
        boolean isNew = existing == null;
        if (!isNew && !manager) {
            throw new ServiceException("该技能已由管理员安装，覆盖需管理员操作", 409);
        }
        if (isNew && !manager && !OFFICIAL_SOURCE_ID.equals(item.getSourceId())
            && reservedSkillId(tenantId, item.getSkillId())) {
            throw new ServiceException("内置或技能目录中已存在同名技能，仅管理员可安装覆盖", 403);
        }
        int builtinMin = builtinMinRole(item.getSkillId());
        AssistantSkill row;
        if (isNew) {
            if (!manager && builtinMin > ToolIdentity.LEVEL_MEMBER) {
                throw new ServiceException("该技能仅管理员可安装", 403);
            }
            row = new AssistantSkill();
            row.setMinRole(DatabaseSkillRepository.minRoleName(
                Math.max(ToolIdentity.LEVEL_MEMBER, builtinMin)));
        } else {
            row = existing;
            row.setMinRole(DatabaseSkillRepository.minRoleName(
                Math.max(DatabaseSkillRepository.minRoleOf(existing.getMinRole()), builtinMin)));
        }
        row.setTenantId(tenantId);
        row.setSkillId(item.getSkillId());
        row.setDisplayName(item.getDisplayName() == null || item.getDisplayName().isBlank()
            ? item.getSkillId() : item.getDisplayName());
        row.setDescription(item.getDescription() == null ? "" : item.getDescription());
        row.setBody(item.getContent());
        row.setDisabled(0);
        row.setModuleKey("core");
        row.setSource(item.getSourceId());
        row.setVersion(item.getVersion() == null ? "" : item.getVersion());
        row.setSha256(sha);
        row.setInstalledBy(operatorId);
        row.setInstalledAt(new Date());
        row.setHasScripts(scripts || intFlag(item.getHasScripts()) ? 1 : 0);
        row.setUpdateBy(operatorId);
        row.setUpdateTime(new Date());
        if (isNew) {
            row.setCreateBy(operatorId);
            row.setCreateTime(new Date());
            skillMapper.insert(row);
        } else {
            skillMapper.updateById(row);
        }
        broadcastReload(tenantId);
        return row;
    }

    void audit(String tenantId, String skillId, String action, String source, String version,
               String sha256, Long operatorId, String detail) {
        AssistantSkillAudit a = new AssistantSkillAudit();
        a.setId(IdWorker.getId());
        a.setTenantId(tenantId);
        a.setSkillId(skillId);
        a.setAction(action);
        a.setSource(source);
        a.setVersion(version);
        a.setSha256(sha256);
        a.setOperatorId(operatorId);
        a.setDetail(detail);
        a.setCreateTime(new Date());
        auditMapper.insert(a);
    }

    void broadcastReload(String tenantId) {
        try {
            SkillCacheBroadcaster.publishReload(tenantId);
        } catch (Throwable t) {
            log.warn("[SkillLibrary] skill cache reload broadcast failed tenant={}", tenantId, t);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo approve(String tenantId, Long operatorId,
                                                           String requestId, Boolean approve) {
        String rid = requestId == null ? "" : requestId.trim();
        if (rid.isEmpty() || approve == null) {
            throw new ServiceException("请指定审批单并明确批准或驳回", 400);
        }
        AssistantSkillInstallRequest req = requestMapper.selectByRequestId(tenantId, rid);
        if (req == null) {
            throw new ServiceException("审批申请不存在", 404);
        }
        if (!REQUEST_PENDING.equals(req.getStatus())) {
            throw new ServiceException("该审批申请已处理", 409);
        }
        Date now = new Date();
        String status = approve ? REQUEST_APPROVED : REQUEST_REJECTED;
        int updated = requestMapper.review(tenantId, rid, status, operatorId, now,
            approve ? null : "管理员未批准");
        if (updated == 0) {
            throw new ServiceException("该审批申请已被其他人处理，请刷新", 409);
        }
        if (!approve) {
            audit(tenantId, req.getSkillId(), "reject", req.getSource(), req.getVersion(),
                req.getSha256(), operatorId, "管理员驳回安装申请");
            return new AssistantSkillLibraryVo.ActionResultVo(req.getSkillId(), req.getSourceId(),
                req.getSource(), "rejected", rid, false, false, "已驳回");
        }
        AssistantSkillLibraryItem item = new AssistantSkillLibraryItem();
        item.setId(req.getId());
        item.setTenantId(tenantId);
        item.setSourceId(req.getSourceId() == null || req.getSourceId().isBlank()
            ? req.getSource() : req.getSourceId());
        item.setSkillId(req.getSkillId());
        item.setDisplayName(req.getDisplayName());
        item.setDescription(req.getDescription());
        item.setContent(req.getContent());
        item.setVersion(req.getVersion());
        item.setSha256(req.getSha256());
        item.setHasScripts(req.getHasScripts());
        item.setRequiresMcp(req.getRequiresMcp());
        item.setEnabled(1);
        boolean scripts = intFlag(req.getHasScripts()) || intFlag(req.getRequiresMcp());
        AssistantSkill row = writeInstalledSkill(tenantId, operatorId, item, req.getSha256(), scripts, true);
        audit(tenantId, req.getSkillId(), "approve", row.getSource(), row.getVersion(),
            req.getSha256(), operatorId, "管理员批准安装申请");
        return new AssistantSkillLibraryVo.ActionResultVo(req.getSkillId(), item.getSourceId(),
            req.getSource(), "approved", rid, true, true, "已批准并启用");
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo uninstall(String tenantId, Long operatorId, String skillId,
                                                             boolean manager) {
        // Q16 拍板：成员可停用，删除/回滚由管理员执行；策略关闭后管理员仍可清理，不能被策略开关反锁
        if (!manager) {
            throw new ServiceException("仅管理员可卸载或回滚技能", 403);
        }
        String sid = validateSkillId(skillId);
        AssistantSkill row = skillMapper.selectLocalOne(tenantId, sid);
        if (row == null) {
            throw new ServiceException("本租户没有安装该技能，无法卸载", 404);
        }
        skillMapper.deleteLocal(tenantId, sid);
        audit(tenantId, sid, "uninstall", row.getSource(), row.getVersion(), row.getSha256(),
            operatorId, "卸载本租户安装行（自动回滚到下层内置/目录）");
        broadcastReload(tenantId);
        return new AssistantSkillLibraryVo.ActionResultVo(sid, row.getSource(), row.getSource(),
            "uninstalled", null, false, false, "已卸载并回滚");
    }

    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.ActionResultVo toggle(String tenantId, Long operatorId,
                                                           String skillId, Boolean enabled, boolean manager) {
        // 成员自助面在策略关闭后一律拒绝；管理员治理动作不受策略开关限制
        if (!manager) {
            requireInstallAllowed(policyOf(tenantId));
        }
        String sid = validateSkillId(skillId);
        if (enabled == null) {
            throw new ServiceException("请明确启用或停用", 400);
        }
        AssistantSkill row = skillMapper.selectLocalOne(tenantId, sid);
        if (row == null) {
            throw new ServiceException("本租户没有安装该技能", 404);
        }
        if (!manager && enabled && !memberCanReenable(row, operatorId)) {
            throw new ServiceException("该技能为管理员安装或含脚本/审批来源，仅管理员可重新启用", 403);
        }
        row.setDisabled(enabled ? 0 : 1);
        row.setUpdateBy(operatorId);
        row.setUpdateTime(new Date());
        skillMapper.updateById(row);
        audit(tenantId, sid, enabled ? "enable" : "disable", row.getSource(), row.getVersion(),
            row.getSha256(), operatorId, enabled ? "启用技能" : "停用技能");
        broadcastReload(tenantId);
        return new AssistantSkillLibraryVo.ActionResultVo(sid, row.getSource(), row.getSource(),
            enabled ? "enabled" : "disabled", null, true, enabled, enabled ? "已启用" : "已停用");
    }

    public AssistantSkillLibraryVo.PolicyVo getPolicy(String tenantId) {
        EffectivePolicy p = policyOf(tenantId);
        return new AssistantSkillLibraryVo.PolicyVo(p.enabled(), p.allowImport(),
            List.copyOf(p.allowedSourceIds()), p.updateBy(), p.updateTime());
    }

    /**
     * 保存自助安装策略（Q16）：enabled=允许成员自助安装（FE: allowSelfInstall），
     * allowImport=允许成员外部导入（FE: !disableExternalImport），allowedSourceIds=来源白名单
     * （空数组=所有启用来源；非空只允许列出的来源）；来源 id 必须合法，不合法的 400。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantSkillLibraryVo.PolicyVo updatePolicy(String tenantId, Long operatorId,
                                                           Boolean enabled, Boolean allowImport,
                                                           List<String> allowedSourceIds) {
        EffectivePolicy cur = policyOf(tenantId);
        boolean en = enabled == null ? cur.enabled() : enabled;
        boolean allow = allowImport == null ? cur.allowImport() : allowImport;
        List<String> normalized = new ArrayList<>();
        if (allowedSourceIds != null) {
            for (String id : allowedSourceIds) {
                String v = id == null ? "" : id.trim();
                if (v.isEmpty()) {
                    continue;
                }
                if (!SOURCE_ID.matcher(v).matches()) {
                    throw new ServiceException("来源标识不合法：" + v, 400);
                }
                if (!normalized.contains(v)) {
                    normalized.add(v);
                }
            }
        } else {
            normalized.addAll(cur.allowedSourceIds());
        }
        AssistantSkillSelfInstallPolicy row = policyMapper.selectByTenant(tenantId);
        if (row == null) {
            row = new AssistantSkillSelfInstallPolicy();
            row.setTenantId(tenantId);
        }
        row.setEnabled(en ? 1 : 0);
        row.setAllowImport(allow ? 1 : 0);
        row.setAllowedSourceIds(sourcesToString(normalized));
        row.setUpdateBy(operatorId);
        row.setUpdateTime(new Date());
        // 并发首次保存/已有行统一走 ON CONFLICT 原子 upsert，避免 select-then-insert 撞主键
        policyMapper.upsertPolicy(row);
        audit(tenantId, "*", "policy_update", "platform", null, null, operatorId,
            "自助安装策略 enabled=" + en + " allowImport=" + allow + " sources=" + normalized);
        return new AssistantSkillLibraryVo.PolicyVo(en, allow, List.copyOf(normalized),
            operatorId, row.getUpdateTime());
    }

}
