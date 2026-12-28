package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.engine.core.DatabaseSkillRepository;
import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.engine.core.SkillAssets;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.vo.AssistantSkillLibraryVo;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.service.AssistantSkillAdminService;
import com.smartdock.assistant.service.AssistantSkillLibraryService;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 技能在线层管理端点（5b 批，题4 乙/题5 甲）：列表/详情/保存/删除（=恢复内置）。
 *
 * <p>写权限独立串 {@code smartdock:assistant:skill:edit}（超管默认有，租户管理员按需勾——
 * 敏感级与「改租户预算」不同权）。保存四防呆：①对内置覆写最低角色只升不降；②同租户
 * 名称唯一（覆写同名内置=允许）；③正文 ≤2 万字＋一句话说明 ≤1024；④写后即时失效缓存
 * ＋Redis 广播（题3=乙）。删除在线行=下层（内置/目录）自动露出，恢复出厂无损。</p>
 */
@Tag(name = "助手技能管理", description = "技能在线层：列表/详情/保存/删除")
@RestController
@RequestMapping("/assistant/skill")
@RequiredArgsConstructor
public class AssistantSkillAdminController extends BaseController {

    private final AssistantSkillMapper skillMapper;
    /** 题2 案3（2026-10-31）：技能使用统计（用次 + 最近一次），管理列表只读展示 */
    private final com.smartdock.assistant.service.AssistantSkillUsageService skillUsageService;
    /** 平台转向 B6（2026-12-14）：保存用例抽到服务（市场技能包处理器与管理台同走一套防呆） */
    private final AssistantSkillAdminService skillAdminService;
    /** Q16（2026-12-16）：成员自助安装技能库（来源白名单/审批/审计/租户隔离） */
    private final AssistantSkillLibraryService skillLibraryService;

    public record InstallBo(String skillId, String sourceId) {
    }

    public record ImportBo(String skillId, String name, String description, String content, String source) {
    }

    public record ApproveBo(String requestId, Boolean approve) {
    }

    public record SkillBo(String skillId) {
    }

    public record ToggleBo(String skillId, Boolean enabled) {
    }

    public record PolicyBo(Boolean allowSelfInstall, Boolean enabled, Boolean allowImport,
                           Boolean disableExternalImport, List<String> allowedSourceIds) {
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/library/sources")
    public R<List<AssistantSkillLibraryVo.SourceVo>> librarySources() {
        return R.ok(skillLibraryService.listSources(currentTenant()));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/library/available")
    public R<AssistantSkillLibraryVo.AvailableListVo> libraryAvailable() {
        return R.ok(skillLibraryService.listAvailableEnvelope(currentTenant(), canManageLibrary()));
    }

    private static boolean canManageLibrary() {
        try {
            // Q16：治理区（审批/策略/卸载/启停管理）统一按 skill:edit 权限，与批准/策略端点一致
            return StpUtil.hasPermission("smartdock:assistant:skill:edit");
        } catch (Throwable t) {
            return false;
        }
    }

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "助手技能库-安装", businessType = BusinessType.INSERT)
    @PostMapping("/library/install")
    public R<AssistantSkillLibraryVo.ActionResultVo> libraryInstall(
        @RequestBody InstallBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(skillLibraryService.install(currentTenant(), LoginHelper.getUserId(),
            bo.skillId(), bo.sourceId(), canManageLibrary()));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "助手技能库-导入", businessType = BusinessType.INSERT)
    @PostMapping("/library/import")
    public R<AssistantSkillLibraryVo.ActionResultVo> libraryImport(
        @RequestBody ImportBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(skillLibraryService.importSkill(currentTenant(), LoginHelper.getUserId(),
            bo.skillId(), bo.name(), bo.description(), bo.content(), bo.source(), canManageLibrary()));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "助手技能库-审批", businessType = BusinessType.UPDATE)
    @PostMapping("/library/approve")
    public R<AssistantSkillLibraryVo.ActionResultVo> libraryApprove(
        @RequestBody ApproveBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(skillLibraryService.approve(currentTenant(), LoginHelper.getUserId(),
            bo.requestId(), bo.approve()));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "助手技能库-卸载", businessType = BusinessType.DELETE)
    @PostMapping("/library/uninstall")
    public R<AssistantSkillLibraryVo.ActionResultVo> libraryUninstall(
        @RequestBody SkillBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(skillLibraryService.uninstall(currentTenant(), LoginHelper.getUserId(), bo.skillId(),
            canManageLibrary()));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @Log(title = "助手技能库-启停", businessType = BusinessType.UPDATE)
    @PostMapping("/library/toggle")
    public R<AssistantSkillLibraryVo.ActionResultVo> libraryToggle(
        @RequestBody ToggleBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        return R.ok(skillLibraryService.toggle(currentTenant(), LoginHelper.getUserId(),
            bo.skillId(), bo.enabled(), canManageLibrary()));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/library/self-install-policy")
    public R<AssistantSkillLibraryVo.PolicyVo> libraryGetPolicy() {
        return R.ok(skillLibraryService.getPolicy(currentTenant()));
    }

    @SaCheckPermission("smartdock:assistant:skill:edit")
    @Log(title = "助手技能库-自助安装策略", businessType = BusinessType.UPDATE)
    @PostMapping("/library/self-install-policy")
    public R<AssistantSkillLibraryVo.PolicyVo> librarySavePolicy(
        @RequestBody PolicyBo bo) {
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        Boolean allowSelfInstall = bo.allowSelfInstall() != null ? bo.allowSelfInstall() : bo.enabled();
        Boolean allowImport = bo.disableExternalImport() != null
            ? !bo.disableExternalImport() : bo.allowImport();
        return R.ok(skillLibraryService.updatePolicy(currentTenant(), LoginHelper.getUserId(),
            allowSelfInstall, allowImport, bo.allowedSourceIds()));
    }

    /**
     * 当前租户口径（三审 dspro P1-5）：动态租户优先（超管切单位看/改谁家就是谁家），
     * 兜底登录租户/全局——避免超管切到 A 单位时把改动写进 000000 全局基线波及全平台。
     */
    private static String currentTenant() {
        String t;
        try {
            t = org.dromara.common.tenant.helper.TenantHelper.getTenantId();
        } catch (Exception noTenantModule) {
            t = null;
        }
        if (t == null || t.isBlank()) {
            t = LoginHelper.getTenantId();
        }
        return (t == null || t.isBlank()) ? DatabaseSkillRepository.GLOBAL_TENANT : t;
    }

    /** 管理列表：生效技能（三层叠加后）∪ 停用行（管理台要看得见停用的），带来源徽章与内置档 */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/list")
    public R<List<Map<String, Object>>> list() {
        String tenantId = currentTenant();
        Map<String, AssistantSkill> dbRows = indexBySkillId(skillMapper.selectAllForTenant(tenantId));
        // 题2 案3：一次取全租户统计，逐行补 useCount/lastUsedAt（没有统计=0/null）
        Map<String, Map<String, Object>> usage = skillUsageService.usageOf(tenantId);
        List<Map<String, Object>> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (SkillAssets.LoadedSkill s : SkillAssets.skillsForCatalog(tenantId)) {
            Map<String, Object> row = baseRow(s);
            row.put("generalBuiltin", BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(s.id()));
            AssistantSkill mine = rowFor(dbRows, tenantId, s.id());
            row.put("version", resolveVersion(s.id(), mine == null ? null : mine.getVersion()));
            AssistantSkill global = rowFor(dbRows, DatabaseSkillRepository.GLOBAL_TENANT, s.id());
            boolean hasBuiltin = !builtinMinRoleName(s.id()).isEmpty();
            String source;
            if (mine != null) {
                source = hasBuiltin ? "online-overwrite" : "online-new";
            } else if (global != null && (global.getDisabled() == null || global.getDisabled() == 0)) {
                source = "online-overwrite";
            } else {
                source = "builtin";
            }
            row.put("source", source);
            row.put("builtinMinRole", builtinMinRoleName(s.id()));
            applyUsage(row, usage, s.id());
            out.add(row);
            seen.add(s.id());
        }
        // 停用行：不在生效视图里（disabled=1 把技能整体藏了），管理台单独补出
        for (String key : dbRows.keySet()) {
            AssistantSkill r = dbRows.get(key);
            if (r.getDisabled() == null || r.getDisabled() == 0 || !key.startsWith(tenantId + ":")
                || seen.contains(r.getSkillId())) {
                continue;
            }
            Map<String, Object> row = baseRow(new SkillAssets.LoadedSkill(r.getSkillId(),
                r.getDisplayName() == null || r.getDisplayName().isBlank() ? r.getSkillId() : r.getDisplayName(),
                r.getDescription(), DatabaseSkillRepository.minRoleOf(r.getMinRole()), r.getBody(),
                r.getVersion()));
            row.put("generalBuiltin", BuiltinSkillCatalog.GENERAL_SKILL_IDS.contains(r.getSkillId()));
            row.put("source", builtinMinRoleName(r.getSkillId()).isEmpty()
                ? "online-disabled" : "builtin-disabled");
            row.put("builtinMinRole", builtinMinRoleName(r.getSkillId()));
            applyUsage(row, usage, r.getSkillId());
            out.add(row);
            seen.add(r.getSkillId());
        }
        // Q14/Q8（2026-12-17）：Claude 官方四技能无桌面查看器，原「未移植（缺宿主）」查看器条目已下线；
        // 文档技能自身的运行环境标灰由 baseRow 里的 applyDocAvailability 统一处理。
        return R.ok(out);
    }

    /** 详情：生效内容（merged）+ 本租户在线行（编辑回填用）+ 内置基线（恢复预览用） */
    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/{skillId}")
    public R<Map<String, Object>> detail(@PathVariable String skillId) {
        String tenantId = currentTenant();
        SkillAssets.LoadedSkill eff = findEffective(skillId, tenantId);
        if (eff == null) {
            // 停用行不在生效视图（遮罩语义），管理台编辑停用技能时仍要给回填
            for (AssistantSkill r : skillMapper.selectAllForTenant(tenantId)) {
                if (r.getSkillId() != null && r.getSkillId().equals(skillId)
                    && r.getDisabled() != null && r.getDisabled() == 1) {
                    eff = new SkillAssets.LoadedSkill(r.getSkillId(),
                        r.getDisplayName() == null || r.getDisplayName().isBlank()
                            ? r.getSkillId() : r.getDisplayName(),
                        r.getDescription() == null ? "" : r.getDescription(),
                        DatabaseSkillRepository.minRoleOf(r.getMinRole()),
                        r.getBody() == null ? "" : r.getBody(), r.getVersion());
                    break;
                }
            }
        }
        if (eff == null) {
            return R.fail("没有这个技能，或当前租户不可见");
        }
        Map<String, Object> out = baseRow(eff);
        out.put("source", "builtin");
        out.put("builtinMinRole", builtinMinRoleName(skillId));
        AssistantSkill mine = skillMapper.selectOne(new LambdaQueryWrapper<AssistantSkill>()
            .eq(AssistantSkill::getTenantId, tenantId).eq(AssistantSkill::getSkillId, skillId));
        if (mine != null) {
            out.put("version", resolveVersion(skillId, mine.getVersion()));
            out.put("online", mine);
            boolean hasBuiltin = !builtinMinRoleName(skillId).isEmpty();
            if (mine.getDisabled() != null && mine.getDisabled() == 1) {
                out.put("source", hasBuiltin ? "builtin-disabled" : "online-disabled");
            } else {
                out.put("source", hasBuiltin ? "online-overwrite" : "online-new");
            }
        }
        return R.ok(out);
    }

    /**
     * 保存（新增/覆写/停用一体）：校验 + upsert + 失效广播在 {@link AssistantSkillAdminService}
     * （平台转向 B6 抽出——扩展市场技能包处理器与管理台同走一套防呆，对外行为一字不变）。
     */
    @Log(title = "助手技能", businessType = BusinessType.UPDATE)
    @PostMapping("/save")
    @SaCheckPermission("smartdock:assistant:skill:edit")
    public R<Void> save(@RequestBody AssistantSkill body) {
        return skillAdminService.save(currentTenant(), LoginHelper.getUserId(), body);
    }

    /** 删除在线行：内置技能=恢复出厂原文；在线新增技能=彻底删除（铁律#21：DELETE→POST） */
    @Log(title = "助手技能", businessType = BusinessType.DELETE)
    @PostMapping("/{skillId}")
    @SaCheckPermission("smartdock:assistant:skill:edit")
    public R<Void> delete(@PathVariable String skillId) {
        String tenantId = currentTenant();
        int deleted = skillMapper.delete(new LambdaQueryWrapper<AssistantSkill>()
            .eq(AssistantSkill::getTenantId, tenantId).eq(AssistantSkill::getSkillId, skillId));
        if (deleted > 0) {
            SkillCacheBroadcaster.publishReload(tenantId);
            // 三审回修（dsflash P2-12）：文案按有没有内置基线分流（纯在线技能删除后无内置可恢复）
            boolean hasBuiltin = !builtinMinRoleName(skillId).isEmpty();
            return R.ok(hasBuiltin ? "已删除在线版本（内置原文自动恢复）" : "已彻底删除该在线技能");
        }
        return R.fail("没有本租户的在线版本可删");
    }

    private SkillAssets.LoadedSkill findEffective(String skillId, String tenantId) {
        for (SkillAssets.LoadedSkill s : SkillAssets.skillsForCatalog(tenantId)) {
            if (s.id().equals(skillId)) {
                return s;
            }
        }
        return null;
    }

    private Map<String, Object> baseRow(SkillAssets.LoadedSkill s) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("skillId", s.id());
        row.put("displayName", s.name());
        row.put("description", s.description());
        row.put("summary", DocumentSkillCatalog.resolveSummary(s.id(), s.summary()));
        row.put("minRole", DatabaseSkillRepository.minRoleName(s.minRole()));
        row.put("version", resolveVersion(s.id(), s.version()));
        row.put("body", s.body());
        applyDocAvailability(row, s.id());
        return row;
    }

    /** 补充工单 C1：在线行版本非空优先，否则 classpath 内置版本，都没有给 null（不编造）。 */
    private static String resolveVersion(String skillId, String onlineVersion) {
        if (onlineVersion != null && !onlineVersion.isBlank()) {
            return onlineVersion.trim();
        }
        return BuiltinSkillCatalog.readClasspathSkill(
                AssistantSkillAdminController.class.getClassLoader(), skillId)
            .map(BuiltinSkillCatalog.BuiltinSkillMeta::version)
            .orElse(null);
    }

    /**
     * Q8（2026-12-17）：文档技能可用性——运行环境未就绪标灰「需要运行环境」，
     * 就绪后按逐类冒烟结果（当前 4/4 通过）决定可用；非文档技能不加这两个字段（保持旧契约）。
     */
    private static void applyDocAvailability(Map<String, Object> row, String skillId) {
        if (!DocumentSkillCatalog.isDocSkill(skillId)) {
            return;
        }
        DocumentSkillCatalog.Availability a = DocumentSkillCatalog.availability(skillId,
            AssistantRuntimeGate.ready());
        row.put("docSkill", true);
        row.put("available", a.available());
        row.put("disabledReason", a.disabledReason());
        row.put("requiresRuntime", a.requiresRuntime());
        row.put("smokeStatus", a.smokeStatus());
    }

    /**
     * 题2 案3：把使用统计补进行（无统计=0 次 / 从未用过）。
     * MyBatis 返回的 map 键是 SQL 别名小写（usecount/lastusedat）。
     */
    private static void applyUsage(Map<String, Object> row,
                                   Map<String, Map<String, Object>> usage, String skillId) {
        Map<String, Object> u = usage.get(skillId);
        row.put("useCount", u == null || u.get("usecount") == null ? 0L : u.get("usecount"));
        row.put("lastUsedAt", u == null ? null : u.get("lastusedat"));
    }

    /** 内置档名（无内置=空串，纯在线技能）；二期之三起覆盖 classpath 全部内置技能 */
    private String builtinMinRoleName(String skillId) {
        Integer minRole = BuiltinSkillCatalog.minRoleOf(skillId);
        return minRole == null ? "" : DatabaseSkillRepository.minRoleName(minRole);
    }

    private Map<String, AssistantSkill> indexBySkillId(List<AssistantSkill> rows) {
        Map<String, AssistantSkill> out = new LinkedHashMap<>();
        for (AssistantSkill r : rows) {
            out.put(r.getTenantId() + ":" + r.getSkillId(), r);
        }
        return out;
    }

    private AssistantSkill rowFor(Map<String, AssistantSkill> idx, String tenantId, String skillId) {
        return idx.get(tenantId + ":" + skillId);
    }
}
