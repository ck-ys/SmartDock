package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.service.AssistantSkillVisibilityService;
import com.smartdock.assistant.engine.core.DocumentSkillCatalog;
import com.smartdock.assistant.engine.core.SkillAssets;
import com.smartdock.assistant.engine.runtime.AssistantRuntimeGate;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工作台设置页·技能详情只读端点（2026-11-05 拍板 A3 / 题2 丙）。
 *
 * <p>为什么不复用 {@code /assistant/skill/{skillId}}：那是管理端点（perm=config），
 * 成员 403。工作台设置页按 A′ 让成员也能看技能，所以这里与 {@code /assistant/skills}
 * 同权限（{@code smartdock:assistant:use}）、同角色＋工具开关门禁——看得见目录才看得见详情。</p>
 *
 * <p>只读：不写库、不改缓存；正文只回给「当前角色本来就能用」的技能，不会因为猜 id
 * 看到提权技能的内容。返回体不含任何密钥/配置，正文=随应用打包的技能说明书原文。</p>
 */
@Tag(name = "助手技能详情", description = "工作台设置页只读技能详情（成员可读）")
@RestController
@RequestMapping("/assistant/skills")
@RequiredArgsConstructor
public class AssistantSkillViewerController extends BaseController {

    private final AssistantConfigService configService;
    /** 批 4 题 2 案 1：技能可见性判定统一入口 */
    private final AssistantSkillVisibilityService skillVisibility;

    /** 详情：目录里能看见的技能才回正文；看不见与不存在同一句话（不泄露存在性） */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/{skillId}")
    public R<Map<String, Object>> detail(@PathVariable String skillId) {
        if (skillId == null || !skillId.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            return R.fail("没有这个技能，或当前角色用不了");
        }
        ToolIdentity identity = ToolIdentity.from(LoginHelper.getLoginUser());
        int level = identity.getRoleLevel();
        Map<String, String> gate = configService.effective(identity.getTenantId()).toolGate();
        for (SkillAssets.CatalogSkill s : SkillAssets.catalogSkills()) {
            if (!s.id().equals(skillId)) {
                continue;
            }
            // 批 4 题 2 案 1：与目录端点同一判据（off / 提档到当前角色之上 = 不可见）
            if (!skillVisibility.visible(s.id(), s.minRole(), level, gate)) {
                return R.fail("没有这个技能，或当前角色用不了");
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", s.id());
            out.put("name", s.name());
            out.put("desc", s.description());
            out.put("summary", DocumentSkillCatalog.resolveSummary(s.id(), s.summary()));
            out.put("minRole", s.minRole() == 0 ? "member" : s.minRole() == 2 ? "admin" : "publisher");
            out.put("body", s.body());
            // 平台转向 Q6-1（2026-12-15）：标灰技能的详情同样可读，带可用性与原因
            // Q8（2026-12-17）：文档技能按运行环境与逐类冒烟结果标灰/启用
            boolean docSkill = DocumentSkillCatalog.isDocSkill(s.id());
            DocumentSkillCatalog.Availability docAvail = docSkill
                ? DocumentSkillCatalog.availability(s.id(),
                    AssistantRuntimeGate.ready())
                : null;
            boolean available = s.available() && (docAvail == null || docAvail.available());
            String disabledReason = available ? ""
                : (s.disabledReason() != null && !s.disabledReason().isBlank()
                    ? s.disabledReason()
                    : (docAvail == null ? "" : docAvail.disabledReason()));
            out.put("moduleKey", s.moduleKey());
            out.put("available", available);
            out.put("disabledReason", disabledReason);
            if (docSkill) {
                out.put("docSkill", true);
                out.put("requiresRuntime", docAvail.requiresRuntime());
                out.put("smokeStatus", docAvail.smokeStatus());
            }
            return R.ok(out);
        }
        return R.fail("没有这个技能，或当前角色用不了");
    }
}
