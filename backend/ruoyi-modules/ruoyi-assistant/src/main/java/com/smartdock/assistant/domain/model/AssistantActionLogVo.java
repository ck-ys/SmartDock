package com.smartdock.assistant.domain.model;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 助手运行记录行 VO（二站① AU-52，2026-10-08）：管理端「运行记录」只读页签——
 * 动作账本按租户倒序分页 + 操作人昵称（sys_user 左连，雪花 ID 全局唯一无跨租户碰撞）。
 */
@Data
public class AssistantActionLogVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 动作ID */
    private Long id;

    /** 工具名（如 act_remind；前端用 ACT 词典转中文动词） */
    private String toolName;

    /** PENDING/EXECUTING/DONE/FAILED/REJECTED */
    private String status;

    /** 结果摘要（如「催办已发送（N 人）」） */
    private String resultSummary;

    /** 触发会话（排错锚点，前端截短展示） */
    private String threadId;

    /** 操作人昵称（左连缺行=空串） */
    private String userName;

    /**
     * 放行方式（三批③）：confirm/once/auto/allow；REJECTED 行与历史行为空（前端显示「—」）。
     * 旧 /action/log 消费方多出的字段自动忽略。
     */
    private String releaseMode;

    /** 操作人 userId（三批③审计页出参；雪花全局唯一） */
    private Long userId;

    /** Q22-1⑤：真实操作人（跨租户写操作留痕；前端优先展示 operatorName） */
    private String operatorName;

    /** Q22-1⑤：操作人登录租户 ID */
    private String loginTenantId;

    /** Q22-1⑤：操作人登录租户名称（sys_tenant.company_name） */
    private String loginTenantName;

    /** Q22-1⑤：被操作的目标租户 ID */
    private String targetTenantId;

    /** Q22-1⑤：被操作的目标租户名称（sys_tenant.company_name） */
    private String targetTenantName;

    /** Q22-1⑤：操作人是否平台管理员（前端显示「平台管理员」徽标） */
    private Boolean platformAdmin;

    /** 时间 */
    private Date createTime;
}
