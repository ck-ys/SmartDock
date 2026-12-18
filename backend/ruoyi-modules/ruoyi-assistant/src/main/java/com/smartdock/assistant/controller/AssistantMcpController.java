package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.domain.model.McpCallLog;
import com.smartdock.assistant.domain.model.McpServer;
import com.smartdock.assistant.mapper.McpCallLogMapper;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.service.McpServerConfigService;
import com.smartdock.assistant.support.McpGateTiers;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 批2 Q2=A（2026-10-21）：管理台「外部工具」页签接口（MCP 试点）。
 * 权限复用 smartdock:assistant:config（与工具开关同页同权限域，零菜单 SQL）；
 * 铁律#21：全部 GET/POST。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/assistant/mcp")
public class AssistantMcpController extends BaseController {

    private final McpServerConfigService mcpServerConfigService;
    private final McpCallLogMapper callLogMapper;
    private final com.smartdock.assistant.service.AssistantConfigService assistantConfigService;
    private final ActiveScopeResolver scopeResolver;


    /** 服务行 VO：headers 只回键名不回值（免密钥试点仍防误回显） */
    public record McpServerRow(Long id, String serverName, String displayName, String transportType,
                               String command, String args, String url, String headerKeys,
                               String enabled, String readOnly, String remark, String updateTime) {
    }

    /**
     * 成员可见行（旧板题 2 乙 2026-11-06）：清单 + 带来的工具 + 现在能不能用（外部服务恒标高危）。
     * tools 来自真实调用账本的去重工具名（最近 90 天），不是注册时猜的。
     */
    public record McpMemberRow(String serverName, String displayName, String transportType, String readOnly,
                               String status, String statusText, String whoCanUse,
                               java.util.List<String> tools) {
    }

    /**
     * 成员只读清单：只回**已启用**的服务（停用的对成员等于不存在）。
     * 状态口径与工具清单（ToolViewerService，2026-11-17 批 0 起从 AssistantToolViewerController 下沉）一致：租户闸 off → 已停用；
     * 闸 admin → 管理员限定；tool_gate 污染 → fail-closed。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/member-list")
    public R<java.util.List<McpMemberRow>> memberList() {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        var cfg = assistantConfigService.effective(tenantId);
        java.util.Map<String, String> gate = cfg.toolGate();
        boolean poisoned = gate != null
            && gate.containsKey(com.smartdock.assistant.service.AssistantConfigService.POISONED_GATE_SENTINEL);
        // 工具名按本租户真实调用去重（排除每次建会话都写的挂载行）——没有账本的服务 tools 为空
        java.util.Map<String, java.util.List<String>> toolsByServer = new java.util.HashMap<>();
        try {
            java.util.List<java.util.Map<String, Object>> maps = callLogMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<McpCallLog>()
                    .select("server_name", "tool_name")
                    .eq("tenant_id", tenantId)
                    // 三审 P2：javadoc 写的「最近 90 天」此前没落进 SQL——账本 append-only，
                    // 不设窗口会让已删服务的历史工具名永久回显，且每次打开页都全量 group by
                    .ge("create_time", java.time.LocalDateTime.now().minusDays(90))
                    .notIn("action", java.util.List.of("MOUNT_OK", "MOUNT_ERROR"))
                    .isNotNull("tool_name")
                    .groupBy("server_name", "tool_name"));
            for (java.util.Map<String, Object> m : maps) {
                Object server = m.get("server_name") != null ? m.get("server_name") : m.get("SERVER_NAME");
                Object tool = m.get("tool_name") != null ? m.get("tool_name") : m.get("TOOL_NAME");
                if (server == null || tool == null) {
                    continue;
                }
                java.util.List<String> list = toolsByServer.computeIfAbsent(
                    String.valueOf(server), k -> new java.util.ArrayList<>());
                if (list.size() < 20) {
                    list.add(String.valueOf(tool));
                }
            }
        } catch (Exception e) {
            // 账本读失败：清单照常返回，工具名留空（不冒充「没有工具」）
            org.slf4j.LoggerFactory.getLogger(AssistantMcpController.class)
                .warn("[MCP] 成员工具名读取失败，本次只回服务清单", e);
        }
        java.util.List<McpMemberRow> rows = new java.util.ArrayList<>();
        boolean platformAdmin = ctx.platformAdmin();
        for (McpServer s : TenantHelper.ignore(mcpServerConfigService::listAll)) {
            if (!"1".equals(s.getEnabled())) {
                continue;
            }
            // 额度三级管控批（2026-11-26 / Q19 前置②）：本批把 11927（管理）授给内置
            // 「租户管理员」，这个端点会跟着对他开放。listAll() 是 TenantHelper.ignore 下的
            // 全平台行，原样返回等于把别家的 MCP 服务名 / 命令 / 参数 / 地址 / 请求头键名全露出去。
            // 写操作本来就有 requireSuperAdmin 挡着，读面在这里收窄：别家租户自己的行不给非超管看。
            // （2026-12-14 主审回修：原先连平台级的行也不给看，与挂载处对不上，口径见 listedFor）
            // 显示 = 挂载（平台转向主审回修，2026-12-14）：挂载处用的是「全平台启用的行」按本租户的档位判
            // （McpPilotService.attachEnabled），清单如果比它窄，就会出现「对话里挂着、清单里没有」。
            // 外部服务恒存在平台租户（000000）名下，所以平台级的行每个租户都要列；别家租户自己的行照旧不露。
            if (!listedFor(s, tenantId, platformAdmin)) {
                continue;
            }
            String override = gate == null ? null : gate.get("mcp:" + s.getServerName());
            // 平台转向 B2（2026-12-14）：未配默认档 = admin（外部服务高风险，owner-only），
            // 与挂载处 / 矩阵页同一函数（McpGateTiers），不许再各写各的字面量；
            // Q8/Q19（2026-12-17）：按当前 activeScope 判定——个人/团队·公司跳过默认角色档，
            // 租户显式 off/admin 三作用域都仍是硬底线。
            int effective = McpGateTiers.minRoleForScope(ctx.scope().wireValue(), override);
            if (poisoned) {
                effective = -1;
            }
            String status;
            String statusText;
            if (effective < 0) {
                status = "off";
                statusText = "已停用";
            } else if (effective >= ToolIdentity.LEVEL_ADMIN) {
                status = "admin";
                statusText = "管理员限定";
            } else {
                status = "ready";
                statusText = "可用";
            }
            String who = effective < 0 ? "—"
                : effective >= ToolIdentity.LEVEL_ADMIN ? "管理员" : "成员";
            rows.add(new McpMemberRow(s.getServerName(),
                s.getDisplayName() == null || s.getDisplayName().isBlank() ? s.getServerName() : s.getDisplayName(),
                s.getTransportType(), s.getReadOnly(), status, statusText, who,
                toolsByServer.getOrDefault(s.getServerName(), java.util.List.of())));
        }
        return R.ok(rows);
    }

    /**
     * 这个服务行要不要出现在成员可见清单里——口径是「挂载处会考虑的行，这里就列」。
     *
     * <ul>
     *   <li>超管：全部行；</li>
     *   <li>其他人：本租户自己的行 + 平台级的行（租户 = 000000，或没写租户的历史行）；别家租户自己的行不露；</li>
     *   <li>拿不到登录租户：除超管外什么都不放行（算不出这个租户的档位）。</li>
     * </ul>
     * 清单行只带服务名 / 显示名 / 传输类型 / 谁能用，不带地址、命令、请求头。
     */
    static boolean listedFor(McpServer s, String tenantId, boolean superAdmin) {
        if (superAdmin) {
            return true;
        }
        if (tenantId == null || tenantId.isBlank()) {
            return false;
        }
        String owner = s.getTenantId();
        return owner == null || owner.isBlank()
            || McpServerConfigService.PLATFORM_TENANT.equals(owner)
            || tenantId.equals(owner);
    }

    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/list")
    public R<List<McpServerRow>> list() {
        // 三审 P2：平台级配置的取数口径与 member-list 统一——save() 恒写 000000 租户，
        // 超管切到别家租户后若不 ignore，管理清单会空而成员清单照旧有行，自相矛盾
        // 2026-12-11 批 3 审查 P1：只有 config 的非超管（如租户管理员）也会调本端点，
        // 全平台行不能给他；与 member-list 同口径，非超管只看本租户的行。
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        String tenantId = ctx.tenantId();
        boolean platformAdmin = ctx.platformAdmin();
        List<McpServerRow> rows = TenantHelper
            .ignore(mcpServerConfigService::listAll).stream()
            .filter(s -> platformAdmin || (tenantId != null && tenantId.equals(s.getTenantId())))
            .map(s -> new McpServerRow(
            s.getId(), s.getServerName(), s.getDisplayName(), s.getTransportType(),
            s.getCommand(), s.getArgs(), s.getUrl(),
            // G4-#1：落库是 ENC_ 密文——先解密再取键名（service 内同款显式解密，与挂载链路一致）
            mcpServerConfigService.headerKeysOf(s), s.getEnabled(), s.getReadOnly(), s.getRemark(),
            s.getUpdateTime() == null ? null : String.valueOf(s.getUpdateTime().getTime()))).toList();
        return R.ok(rows);
    }

    /**
     * 平台级配置仅平台管理员可管理（账号 1 或部署 owner；首启 owner 是雪花 ID，不能只认账号 1）。
     */
    private void requireSuperAdmin(ActiveScopeResolver.Context ctx) {
        if (!ctx.platformAdmin()) {
            throw new org.dromara.common.core.exception.ServiceException("外部工具为平台级配置，仅平台管理员可管理", 403);
        }
    }

    @OwnerOnly
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-外部工具", businessType = BusinessType.INSERT, isSaveRequestData = false)
    @PostMapping("/save")
    public R<Void> save(@RequestBody McpServer row) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        requireSuperAdmin(ctx);
        mcpServerConfigService.save(row);
        return R.ok();
    }

    @OwnerOnly
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-外部工具", businessType = BusinessType.UPDATE)
    @PostMapping("/toggle")
    public R<Void> toggle(@RequestParam Long id, @RequestParam String enabled) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        requireSuperAdmin(ctx);
        mcpServerConfigService.toggle(id, enabled);
        return R.ok();
    }

    @OwnerOnly
    @SaCheckPermission("smartdock:assistant:config")
    @Log(title = "AI助手-外部工具", businessType = BusinessType.DELETE)
    @PostMapping("/delete")
    public R<Void> delete(@RequestParam Long id) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        requireSuperAdmin(ctx);
        mcpServerConfigService.delete(id);
        return R.ok();
    }

    @SaCheckPermission("smartdock:assistant:config")
    @GetMapping("/calllog")
    public R<java.util.Map<String, Object>> callLog(@RequestParam(required = false) String serverName,
                                                    @RequestParam(required = false) Boolean realOnly,
                                                    PageQuery pageQuery) {
        ActiveScopeResolver.Context ctx = scopeResolver.resolve();
        // 三审回修（dspro P1-4）：非超管只看本租户审计（超管全量）；pageSize 兜 cap 防
        // PageQuery 缺省 MAX_VALUE 全表扫（dsflash P2）
        boolean superAdmin = ctx.platformAdmin();
        pageQuery.setPageSize(Math.min(pageQuery.getPageSize() == null || pageQuery.getPageSize() > 200 ? 20 : pageQuery.getPageSize(), 200));
        LambdaQueryWrapper<McpCallLog> q = new LambdaQueryWrapper<McpCallLog>()
            .eq(!superAdmin, McpCallLog::getTenantId, ctx.tenantId())
            .eq(serverName != null && !serverName.isBlank(), McpCallLog::getServerName, serverName)
            // 管理页默认只看真实调用与失败：挂载成功/失败是每次建会话的例行记录，
            // 混在调用里会把真正要看的一屏淹掉。realOnly=true 时排除两条 MOUNT_*。
            .notIn(Boolean.TRUE.equals(realOnly), McpCallLog::getAction, java.util.List.of("MOUNT_OK", "MOUNT_ERROR"))
            .orderByDesc(McpCallLog::getCreateTime);
        var page = callLogMapper.selectPage(pageQuery.build(), q);
        // 摘要三格：全部 / 挂载记录 / 真实调用——同 where 口径计数，前端不必自己猜占比
        long all = callLogMapper.selectCount(new LambdaQueryWrapper<McpCallLog>()
            .eq(!superAdmin, McpCallLog::getTenantId, ctx.tenantId())
            .eq(serverName != null && !serverName.isBlank(), McpCallLog::getServerName, serverName));
        long mounts = callLogMapper.selectCount(new LambdaQueryWrapper<McpCallLog>()
            .eq(!superAdmin, McpCallLog::getTenantId, ctx.tenantId())
            .eq(serverName != null && !serverName.isBlank(), McpCallLog::getServerName, serverName)
            .in(McpCallLog::getAction, java.util.List.of("MOUNT_OK", "MOUNT_ERROR")));
        // R.ok 统一包装（同 /list 口径）——TableDataInfo 顶层 rows 结构与前端 request 层解析不符（老坑）
        return R.ok(java.util.Map.of(
            "rows", page.getRecords(),
            "total", page.getTotal(),
            "stats", java.util.Map.of("all", all, "mounts", mounts, "real", all - mounts)));
    }
}
