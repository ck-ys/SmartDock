package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 子智能体定义（租户级，执行计划 §3.1，2026-12-19）。
 *
 * <p>每租户内置 2 个（{@code builtin='1'}：general-purpose / explore，服务层 ensureBuiltins 兜底新租户），
 * 管理员可建/改/停/逻辑删自定义；内置不可删、不可改 slug，只允许改模型配置/推理档/启用状态。
 * {@code allowed_tools} 是 jsonb 列，写路径一律走自制 SQL 的 {@code ::jsonb} 强转（批 1 实证：
 * MP 标准 insert 对 jsonb 报 42804）。</p>
 */
@Data
@TableName("assistant_subagent_def")
public class AssistantSubagentDef implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 目录/图标标识：^[a-z0-9][a-z0-9_-]{0,47}$；租户内未删行唯一 */
    private String slug;

    /** 显示名 1-40 字 */
    private String name;

    /** 头像颜色（默认蓝 #2f5fd0） */
    private String color;

    /** 专家自定义图标（表情或 lucide:<name>）；NULL=无图标；纯派活子智能体行不使用 */
    private String icon;

    /** 专家知识来源绑定（jsonb 列，写走 ::jsonb；NULL=无知识来源；形状 {connectionId,kbIds,topK,scoreThreshold,failurePolicy,enabled}；不含地址/密钥） */
    private String kbBinding;

    /** 覆盖模型配置 id；NULL=继承父会话 */
    private Long modelConfigId;

    /** 推理档：fast|balanced|deep；NULL=继承父会话 */
    private String thinkTier;

    /** 一句话说明 */
    private String description;

    /** 工具模式：all=父会话可用工具 ∩ 子体安全带；custom=再 ∩ allowed_tools */
    private String toolsMode;

    /** 允许工具名 JSON 数组（jsonb 列，写走 ::jsonb） */
    private String allowedTools;

    /** 系统提示词（纯派活子智能体 ≤8000 字；专家行是人设，≤4000 字，见 AssistantExpertWriteService.SYSTEM_PROMPT_MAX） */
    private String systemPrompt;

    /**
     * 1=把父会话文件夹的 AGENTS.md 附到子体提示词末尾。只对派活子体生效；
     * 专家行不看这一列——专家会话的主提示词总会自动读会话文件夹的 AGENTS.md（AssistantAgentFactory.rootSystemPrompt）
     */
    private String injectConventions;

    /** 1=启用 0=停用 */
    private String enabled;

    /** 1=内置 0=自定义 */
    private String builtin;

    /** 列表排序值 */
    private Integer sort;

    /** 逻辑删除：0=正常 1=已删 */
    private String delFlag;

    /** 专家分类（如 法务合规 / 办公效率 / 行政人事）；纯派活定义可空 */
    private String category;

    /** 专家标签 JSON 数组（jsonb 列，写走 ::jsonb） */
    private String tags;

    /** 示例问法 JSON 数组（jsonb 列，写走 ::jsonb） */
    private String quickPrompts;

    /** 发布状态：NULL=纯派活子智能体；draft/pending/shared/rejected/disabled */
    private String publishStatus;

    /** 发布人用户 id；预置专家=0 */
    private Long ownerId;

    /** 来源：manual / builtin / package（专家包导入） */
    private String sourceKind;

    /** 专家包（二期之三）：来源专家包标识；NULL=非专家包专家 */
    private String packageId;

    /** 专家包（二期之三）：来源包版本 */
    private String packageVersion;

    /** 审慎边界强制：1=新装/升级审慎包专家（发布/会话绑定强制绑定知识库且 BLOCK）；0=存量/非审慎不强制 */
    private String kbEnforced;

    /** 专家版本号（发布递增） */
    private Integer version;

    /** 已发布快照规范 JSON（jsonb 列，写走 ::jsonb；根会话只认它） */
    private String publishedSnapshot;

    /** 规范快照 JSON 的 SHA-256（64 位小写 hex） */
    private String snapshotSha256;

    /** 乐观锁版本（发布/编辑并发控制） */
    private Integer lockVersion;

    /** 最近发布时间（timestamp without time zone） */
    private LocalDateTime publishedAt;

    private Long createBy;

    private Long updateBy;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
