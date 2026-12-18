package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * AI 助手动作账本（批G G3，2026-10-06，spec §8）。
 * HITL 确认后的写操作全生命周期留痕：用户拒绝也落 REJECTED（审计闭环）；
 * 幂等键 {@code assistant:{tenantId}:{runId}:{seq}} 唯一索引防双发（@RepeatSubmit 的
 * Reactor 替代件，S-14）。
 */
@Data
@TableName("assistant_action")
public class AssistantAction implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 动作ID（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 归属用户 */
    private Long userId;

    /** 触发 run */
    private String runId;

    /** 触发 thread */
    private String threadId;

    /** 工具名（如 act_remind） */
    private String toolName;

    /** 结构化参数 JSON（确认卡同源；text 列，查询侧可 ::jsonb 后转——DDL 偏差登记） */
    private String argsJson;

    /** PENDING/EXECUTING/DONE/FAILED/REJECTED */
    private String status;

    /** 结果摘要（回执口径，如「催办已发送（N 人）」） */
    private String resultSummary;

    /** 幂等键（唯一索引） */
    private String idempotencyKey;

    /**
     * 放行方式（三批③，2026-11-01）：confirm=确认卡放行 / once=同类已确认 / auto=全自动 /
     * allow=平台放行（如 save_memory）；REJECTED 行与历史行为空。
     */
    private String releaseMode;

    /** Q22-1⑤：真实操作人显示名（跨租户写操作留痕；旧行空，查询侧回退 sys_user 昵称） */
    private String operatorName;

    /** Q22-1⑤：操作人登录租户（跨租户写操作留痕；旧行空，查询侧回退 sys_user 租户） */
    private String loginTenantId;

    /** Q22-1⑤：被操作的目标租户（跨租户写操作行与 tenant_id 同值） */
    private String targetTenantId;

    /** Q22-1⑤：平台管理员标记（1=是/0=否；列 char(1) 默认 '0'） */
    private String platformAdmin;

    /**
     * 撤回人（三批④，2026-11-01）：status=REVOKED 时非空，与行 user_id 同源（本人撤自己的）。
     */
    private Long revokedBy;

    /** 撤回时刻（三批④）：status=REVOKED 时非空 */
    private Date revokedAt;

    /** 创建时间 */
    private Date createTime;

    /** 更新时间 */
    private Date updateTime;
}
