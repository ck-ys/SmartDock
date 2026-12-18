package com.smartdock.assistant.engine.tools;

import com.smartdock.assistant.domain.vo.AssistantSkillLibraryVo;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 技能库只读查询工具（三张板并行 Q9，2026-12-17）。
 *
 * <p><b>权限边界</b>：模型没有安装权限。本工具<b>只查询</b>（只读：不写库、不安装），返回结构化
 * 建议（skillId / 摘要 description / 来源 / 版本 / sha256 / hasScripts / requiresMcp /
 * needsApproval / tenantId 与租户名 / installMode）。用户点前端确认卡后，由前端以当前用户身份
 * 调用现有 Q16 服务端安装接口；纯提示词技能按自助策略可自助安装（self_install），含脚本 / 资源
 * 只生成申请（approval_required），MCP / 连接器类不在聊天框直装、只能走申请/审批（reject_direct）。</p>
 *
 * <p>数据来源：{@code AssistantSkillLibraryService} 启动时把 {@link #bind(LibraryQuery)} 绑到本类的
 * 静态桥（照 AssistantConversionHolder 写法，避免给 {@code ToolDeps} 加字段）；没绑（纯单测）时
 * 返回空清单不报错。查询失败/字段缺失一律按空串 / false 兜底，不把内部异常文本塞进上下文。</p>
 */
public class SkillLibrarySearchTool {

    /** 最多返回 20 条（与工单口径一致，防一次塞爆上下文） */
    public static final int MAX_ITEMS = 20;

    /** 技能库只读查询桥（按本租户查，query 为空 = 不过滤） */
    @FunctionalInterface
    public interface LibraryQuery {
        AssistantSkillLibraryVo.SearchSnapshotVo query(String tenantId, String query);
    }

    private static final LibraryQuery EMPTY =
        (tenantId, query) -> new AssistantSkillLibraryVo.SearchSnapshotVo(tenantId, "", List.of());

    private static volatile LibraryQuery source = EMPTY;

    /** 绑定只读查询实现（生产由 AssistantSkillLibraryService 启动时绑定；传 null＝解绑） */
    public static void bind(LibraryQuery query) {
        source = query == null ? EMPTY : query;
    }

    private final ToolIdentity identity;

    public SkillLibrarySearchTool(ToolIdentity identity) {
        this.identity = identity;
    }

    @Tool(name = "search_skill_library",
        description = "只查询，不能安装；安装必须由用户确认后调用服务端接口。"
            + "按关键词查本租户技能库里可装的技能（按 skillId / 名称 / 描述过滤，query 可留空列全部），"
            + "返回结构化建议清单（skillId、摘要、来源、版本、sha256、是否含脚本 / 需要连接 / 需要审批、"
            + "租户、安装方式 installMode：self_install 可确认后自助安装、approval_required 含脚本或资源只生成申请"
            + "等平台管理员审批、reject_direct 属 MCP / 连接器只能走申请审批不在聊天框直装）。"
            + "最多返回 20 条；本工具只读，不写库、不安装、不改任何状态。",
        readOnly = true)
    public String searchSkillLibrary(
        @ToolParam(name = "query", required = false,
            description = "可选关键词：按技能标识 / 名称 / 描述过滤；留空或不传列全部")
        String query) {
        String tenantId = identity == null ? "" : str(identity.getTenantId());
        AssistantSkillLibraryVo.SearchSnapshotVo snapshot;
        try {
            snapshot = source.query(tenantId, query);
        } catch (Exception e) {
            // 只读查询失败不把异常细节暴露给模型：按空清单返回
            snapshot = new AssistantSkillLibraryVo.SearchSnapshotVo(tenantId, "", List.of());
        }
        if (snapshot == null) {
            snapshot = new AssistantSkillLibraryVo.SearchSnapshotVo(tenantId, "", List.of());
        }
        String respTenantId = snapshot.tenantId().isBlank() ? tenantId : snapshot.tenantId();
        String lowerQuery = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Map<String, Object>> items = new ArrayList<>();
        for (AssistantSkillLibraryVo.SearchItemVo item : snapshot.items()) {
            if (item == null) {
                continue;
            }
            if (!lowerQuery.isEmpty() && !matches(lowerQuery, item)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("skillId", str(item.skillId()));
            row.put("name", str(item.name()));
            row.put("description", str(item.description()));
            row.put("source", str(item.source()));
            row.put("version", str(item.version()));
            row.put("sha256", str(item.sha256()));
            row.put("hasScripts", item.hasScripts());
            row.put("requiresMcp", item.requiresMcp());
            row.put("needsApproval", item.needsApproval());
            row.put("tenantId", str(item.tenantId()));
            row.put("tenantName", str(item.tenantName()));
            row.put("installMode", str(item.installMode()));
            items.add(row);
            if (items.size() >= MAX_ITEMS) {
                break;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("tenantId", respTenantId);
        out.put("items", items);
        return ToolSupport.secureJson(out, identity);
    }

    private static boolean matches(String lowerQuery, AssistantSkillLibraryVo.SearchItemVo item) {
        return str(item.skillId()).toLowerCase(Locale.ROOT).contains(lowerQuery)
            || str(item.name()).toLowerCase(Locale.ROOT).contains(lowerQuery)
            || str(item.description()).toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private static String str(String v) {
        return v == null ? "" : v;
    }
}
