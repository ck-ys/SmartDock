package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.domain.model.McpServer;
import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantSkillVisibilityService;
import com.smartdock.assistant.support.McpGateTiers;
import com.smartdock.assistant.support.ToolGateTiers;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 批1 Q1=B（2026-10-21 开关矩阵）：租户级工具档位管理接口。
 * 权限复用 smartdock:assistant:config（助手管理既有编辑权，零菜单 SQL）。
 * GET=合并视图（前端零拼装）；POST=整列覆盖（值域/工具名校验，只升不降由
 * effectiveMinRole 的 max 语义结构性保证）。生效时机=下一轮建会话。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/assistant/toolgate")
public class AssistantToolGateController extends BaseController {

    private final AssistantConfigService configService;
    private final com.smartdock.assistant.service.McpServerConfigService mcpServerConfigService;
    /** 批 4 题 2 案 1：技能行生效档位统一入口（原此处手写复写第 5 份） */
    private final AssistantSkillVisibilityService skillVisibility;
    /** Q22-1：统一租户上下文（平台管理员动态租户优先、校验租户启用） */
    private final TenantContext tenantContext;

    /** 工具行（合并视图）：spec 粒度一行，toolNames 逗连便于前端展示与批量操作。
     *  G4-#4：MCP 服务以 server 粒度并入同一视图（键 mcp:<server>，内置档没配过时按「仅管理员」，见 McpGateTiers；
     *  off=跳过挂载、admin=仅管理员角色；askConfirm=服务含写类工具（read_only='0'）） */
    public record ToolGateRow(List<String> toolNames, String displayName, String category,
                              String gateDesc, int builtinLevel, String override, int effective,
                              boolean locked, boolean askConfirm, String riskLevel, String tierLabel) {
        /** 旧 10 参构造兼容（单测/旧调用方）：档位标签按 override 自动映射。 */
        public ToolGateRow(List<String> toolNames, String displayName, String category,
                           String gateDesc, int builtinLevel, String override, int effective,
                           boolean locked, boolean askConfirm, String riskLevel) {
            this(toolNames, displayName, category, gateDesc, builtinLevel, override, effective,
                locked, askConfirm, riskLevel,
                ToolGateTiers.label(override));
        }
    }

    /**
     * 技能风险档：技能=给模型的行动指引，可能引出写操作，默认按中危。
     * 只有明确不改数据的读法类技能列低危；新增技能不登记即中危（保守优先）。
     */
    private static final Map<String, String> SKILL_RISK = Map.of("data-reading", "low");

    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping
    public R<List<ToolGateRow>> view() {
        String tenantId = tenantContext.resolveTenantId();
        Map<String, String> gate = configService.effective(tenantId).toolGate();
        List<ToolGateRow> rows = new ArrayList<>();
        for (ToolRegistry.ToolSpec spec : ToolRegistry.SPECS_VIEW()) {
            String firstName = spec.toolNames().iterator().next();
            ToolRegistry.ToolMeta meta = ToolRegistry.TOOL_META.get(firstName);
            int effective = ToolRegistry.effectiveMinRole(spec, gate);
            rows.add(new ToolGateRow(
                List.copyOf(spec.toolNames()),
                meta != null ? meta.displayName() : firstName,
                meta != null ? meta.category() : "其他",
                meta != null ? meta.gateDesc() : "",
                spec.minRoleLevel(),
                gate.get(firstName),
                effective,
                spec.minRoleLevel() >= com.smartdock.assistant.engine.tools.ToolIdentity.LEVEL_ADMIN,
                spec.behavior() == io.agentscope.core.permission.PermissionBehavior.ASK,
                meta != null ? meta.riskLevel() : "mid"));
        }
        // G4-#4：MCP 外部服务并入闸矩阵视图（每服务一行；档位口径见 mcpRow）。
        // 平台级表（tenant 恒 000000）——ignore 跨租户读，非 000000 租户管理员同样看得到全名单
        for (com.smartdock.assistant.domain.model.McpServer s :
            org.dromara.common.tenant.helper.TenantHelper.ignore(mcpServerConfigService::listAll)) {
            rows.add(mcpRow(s, gate));
        }
        // B 批题4（2026-10-27）：技能并入同一矩阵（每技能一行，键 skill:<name>）——
        // 行数据经 AssistantSkillSource 官方仓视图；effective 与工具行共用单键档位核心
        for (com.smartdock.assistant.engine.core.SkillAssets.LoadedSkill sk :
            com.smartdock.assistant.engine.core.SkillAssets.skills(tenantId)) {
            // P2-8 回修：行键同源 gateKey()
            String key = com.smartdock.assistant.engine.core.AssistantSkillGateMiddleware.gateKey(sk.id());
            rows.add(new ToolGateRow(
                List.of(key), "技能：" + sk.name(), "技能",
                sk.minRole() <= com.smartdock.assistant.engine.tools.ToolIdentity.LEVEL_MEMBER ? ""
                    : "内置档：仅管理员可用",
                sk.minRole(),
                gate.get(key),
                skillVisibility.effectiveMinRole(sk.id(), sk.minRole(), gate),
                sk.minRole() >= com.smartdock.assistant.engine.tools.ToolIdentity.LEVEL_ADMIN,
                false,
                SKILL_RISK.getOrDefault(sk.id(), "mid"),
                ToolGateTiers.label(gate.get(key))));
        }
        return R.ok(rows);
    }

    @OwnerOnly
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-工具开关", businessType = BusinessType.UPDATE)
    @PostMapping
    public R<Void> save(@RequestBody Map<String, String> gate) {
        String tenant = tenantContext.resolveTenantId();
        Set<String> known = ToolRegistry.allToolNames();
        Set<String> skillIds = com.smartdock.assistant.engine.core.SkillAssets.skills(tenant).stream()
            .map(com.smartdock.assistant.engine.core.SkillAssets.LoadedSkill::id)
            .collect(java.util.stream.Collectors.toSet());
        Set<String> mcpServers;
        try {
            mcpServers = mcpServerConfigService.allServerNames();
        } catch (Exception e) {
            throw new org.dromara.common.core.exception.ServiceException("外部服务名单查询失败，稍后再试");
        }
        Map<String, String> canonical = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : gate.entrySet()) {
            String k = e.getKey();
            boolean isMcp = k != null && k.startsWith("mcp:");
            boolean isSkill = k != null && k.startsWith("skill:");
            if (isMcp ? !mcpServers.contains(k.substring(4))
                : isSkill ? !skillIds.contains(k.substring(6))
                : !known.contains(k)) {
                throw new org.dromara.common.core.exception.ServiceException("未知工具或技能：" + k);
            }
            String v = ToolGateTiers.normalize(e.getValue());
            if (v == null) {
                throw new org.dromara.common.core.exception.ServiceException(
                    "工具「" + k + "」档位只支持 停用/成员可用/仅管理员（off/member/admin）");
            }
            canonical.put(k, v);
        }
        configService.updateToolGate(tenant, preserveHiddenSkillOverrides(
            canonical, configService.effective(tenant).toolGate(),
            com.smartdock.assistant.engine.core.DatabaseSkillRepository.disabledIds(tenant)));
        return R.ok();
    }

    /**
     * MCP 外部服务在矩阵视图里的一行（键 mcp:&lt;server&gt;；askConfirm=服务含写类工具，read_only='0'）。
     *
     * <p>内置档 / 生效档一律走 {@link McpGateTiers}，与挂载处、成员清单同一把尺子（平台转向主审回修，2026-12-14）：
     * 以前这里自己写「没配 = 成员」，B2 把没配收紧成仅管理员后矩阵页没跟——活体实测同一个外部服务，
     * 成员清单写「管理员限定」、矩阵页写「成员及以上」，顶部还提示「高危能力对全员开放」。</p>
     */
    static ToolGateRow mcpRow(McpServer s, Map<String, String> gate) {
        String key = "mcp:" + s.getServerName();
        String override = gate == null ? null : gate.get(key);
        return new ToolGateRow(
            List.of(key),
            s.getDisplayName() != null && !s.getDisplayName().isBlank() ? s.getDisplayName() : s.getServerName(),
            "外部工具",
            "外部服务（" + s.getTransportType() + "）；停用=不挂载，仅管理员=管理员可用，成员可用=成员也能用；"
                + "没单独设过按「仅管理员」",
            McpGateTiers.minRole(null),
            override, McpGateTiers.minRole(override), false, "0".equals(s.getReadOnly()), "high",
            ToolGateTiers.label(override));
    }

    /**
     * 整存合并（5b 清尾·件1）：停用技能在矩阵视图不显示（遮罩语义），其覆盖档
     * 「看不见≠不存在」——POST 里缺失的停用技能键保留原值，防止保存矩阵时被
     * 整列覆盖静默清掉；正常行的缺键仍等于恢复跟随内置档，语义不变。
     */
    static Map<String, String> preserveHiddenSkillOverrides(
            Map<String, String> incoming, Map<String, String> current, Set<String> disabledSkillIds) {
        Map<String, String> merged = new java.util.HashMap<>(incoming);
        for (Map.Entry<String, String> e : current.entrySet()) {
            String k = e.getKey();
            if (k != null && k.startsWith("skill:")
                && disabledSkillIds.contains(k.substring(6))
                && !merged.containsKey(k)) {
                merged.put(k, e.getValue());
            }
        }
        return merged;
    }
}
