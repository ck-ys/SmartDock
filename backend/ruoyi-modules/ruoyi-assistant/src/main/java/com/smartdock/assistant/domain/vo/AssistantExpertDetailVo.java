package com.smartdock.assistant.domain.vo;

import com.smartdock.assistant.domain.model.KbBinding;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 专家详情（专家模式一期）：列表公开字段 + 编辑字段 + 审核字段。
 *
 * <p>可见性：成员只见 {@code shared}（其余按不存在），且 {@code systemPrompt} / {@code modelConfigId} /
 * {@code thinkTier} / {@code allowedTools} / {@code injectConventions} 一律 null，也不回
 * {@code ownerId} / {@code ownerName} / {@code lockVersion} / {@code publishedAt} / {@code lastRejectReason}；
 * 作者与管理员见全量。{@code toolsMode} 与 {@code toolCount}（custom 时为白名单个数，其余 null）
 * 是人人可见的公开字段（详情弹窗「N 项 · 能力」用，不泄露白名单明细）。</p>
 *
 * <p>{@code cautious} / {@code disclaimer} / {@code prohibited} 来自推荐目录（手工 / ZIP 来源为
 * false / 空）；{@code kbEnforced} 为库内 {@code kb_enforced=1}。</p>
 */
public record AssistantExpertDetailVo(
    Long id,
    String slug,
    String name,
    String color,
    String icon,
    String category,
    List<String> tags,
    List<String> quickPrompts,
    String description,
    String publishStatus,
    String sourceKind,
    boolean builtin,
    boolean enabled,
    boolean canEdit,
    Long ownerId,
    String ownerName,
    Integer lockVersion,
    LocalDateTime publishedAt,
    String lastRejectReason,
    String toolsMode,
    Integer toolCount,
    String systemPrompt,
    Long modelConfigId,
    String thinkTier,
    List<String> allowedTools,
    Boolean injectConventions,
    /** 知识来源绑定（null=无知识来源；编辑表单回显用；不含地址/密钥） */
    KbBinding kbBinding,
    /** 专家包来源标识（null=非专家包） */
    String packageId,
    /** 专家包来源版本 */
    String packageVersion,
    /** 专家包来源显示名（列表/详情回填；写路径或无来源时为 null） */
    String packageDisplayName,
    /** 是否审慎专家（来自推荐目录；手工 / ZIP 来源 false） */
    boolean cautious,
    /** 是否强制审慎边界（kb_enforced=1；发布/会话绑定须绑定知识库且 BLOCK） */
    boolean kbEnforced,
    /** 免责声明（推荐目录元数据；非审慎或未知来源为空串） */
    String disclaimer,
    /** 禁止项（推荐目录元数据；非审慎或未知来源为空列表） */
    List<String> prohibited
) {
    public AssistantExpertDetailVo {
        prohibited = prohibited == null ? List.of() : List.copyOf(prohibited);
    }
}
