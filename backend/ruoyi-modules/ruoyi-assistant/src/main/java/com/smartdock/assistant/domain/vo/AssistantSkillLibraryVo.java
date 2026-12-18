package com.smartdock.assistant.domain.vo;

import java.util.Date;
import java.util.List;

/**
 * Q16 成员自助安装技能库强类型出参（固定 API 契约，禁止 R&lt;Map&lt;String,Object&gt;&gt;）。
 */
public final class AssistantSkillLibraryVo {

    private AssistantSkillLibraryVo() {
    }

    /** 来源条目（GET /assistant/skill/library/sources） */
    public record SourceVo(String sourceId, String name, String description, String kind,
                           boolean enabled, boolean official, boolean allowed, int skillCount) {
    }

    /** 可安装条目（GET /assistant/skill/library/available）；Q9 起追加 tenantId / tenantName（向后兼容） */
    public record AvailableVo(Long id, String skillId, String displayName, String description,
                              String sourceId, String sourceName, String version, String sha256,
                              boolean hasScripts, boolean requiresMcp, boolean installed, boolean enabled,
                              boolean approvalRequired, String status,
                              String tenantId, String tenantName) {
    }

    /**
     * Q9（2026-12-17）：聊天里只读查询技能库的单条建议（search_skill_library 出参 items[]）。
     * installMode 三值：self_install（纯提示词且自助策略允许）/ approval_required（含脚本 / 资源 /
     * 需要审批）/ reject_direct（MCP / 连接器类，只能走申请/审批，不在聊天框直装）。
     */
    public record SearchItemVo(String skillId, String name, String description, String source,
                               String version, String sha256, boolean hasScripts, boolean requiresMcp,
                               boolean needsApproval, String tenantId, String tenantName,
                               String installMode) {
    }

    /** Q9（2026-12-17）：search_skill_library 只读查询快照（不写库、不安装） */
    public record SearchSnapshotVo(String tenantId, String tenantName, List<SearchItemVo> items) {
        public SearchSnapshotVo {
            tenantId = tenantId == null ? "" : tenantId;
            tenantName = tenantName == null ? "" : tenantName;
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    /** 安装/导入/审批/卸载/启停结果（POST /assistant/skill/library/*） */
    public record ActionResultVo(String skillId, String sourceId, String source, String status,
                                 String requestId, boolean installed, boolean enabled, String message) {
    }

    /** 待审批请求展示（GET /assistant/skill/library/available 的 pendingRequests 节，不含正文） */
    public record PendingRequestVo(String requestId, String skillId, String name, String description,
                                   String source, String version, String sha256, Long requestedBy,
                                   Date requestedAt, String riskNote) {
    }

    /** 审计展示（GET /assistant/skill/library/available 的 audit 节，仅治理权限可见） */
    public record AuditRecordVo(Long id, String action, String skillId, String name, String operator,
                                String source, String version, String sha256, Date time) {
    }

    /** 可安装清单响应：技能数组挂在 available 键，待审批/审计兼容前端 extractLibraryMeta 包装 */
    public record AvailableListVo(List<AvailableVo> available, List<PendingRequestVo> pendingRequests,
                                  List<AuditRecordVo> audit) {
    }

    /** 自助安装策略（GET/POST /assistant/skill/library/self-install-policy）；兼容 FE 契约字段 */
    public record PolicyVo(boolean allowSelfInstall, List<String> allowedSourceIds,
                           boolean disableExternalImport, boolean enabled, boolean allowImport,
                           Long updatedBy, Date updatedAt) {
        public PolicyVo(boolean enabled, boolean allowImport, List<String> allowedSourceIds,
                        Long updatedBy, Date updatedAt) {
            this(enabled, allowedSourceIds == null ? List.of() : allowedSourceIds, !allowImport,
                enabled, allowImport, updatedBy, updatedAt);
        }
    }
}
