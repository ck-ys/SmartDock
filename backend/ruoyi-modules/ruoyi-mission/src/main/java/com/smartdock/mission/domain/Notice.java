package com.smartdock.mission.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 微核心: 站内通知最小集(发布/提交/审核结果)。
 *
 * @author smartdock
 */
@Data
@TableName("notice")
public class Notice implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String TYPE_TASK_PUBLISHED = "TASK_PUBLISHED";
    public static final String TYPE_SUBMITTED = "SUBMITTED";
    public static final String TYPE_AUDIT_RESULT = "AUDIT_RESULT";
    /** 「问数据」批·题6②: 每日摘要（08:00 给有进行中任务的发布人推未交摘要） */
    public static final String TYPE_TASK_DIGEST = "TASK_DIGEST";
    /** Q5（2026-12-27）：平台通用每日工作摘要（08:00 推给租户管理员：助手使用 + 自动化运行；安静日不推） */
    public static final String TYPE_DAILY_DIGEST = "DAILY_DIGEST";
    /** 2026-11-05 自动化批·题5 甲：自动化跑完/失败的结果通知（ref_url 直达结果会话） */
    public static final String TYPE_AUTOMATION = "AUTOMATION";

    @TableId
    private Long id;

    private String tenantId;

    private Long userId;

    private String noticeType;

    private String title;

    private String content;

    private Long taskId;

    /** 0=未读 1=已读 */
    private String readFlag;

    /** 归档标记：0=正常展示 1=已归档（保留 read_flag 原值，不计入列表与未读数） */
    private String archived;

    /** 点击跳转的前端路由（可空） */
    private String refUrl;

    private Date createTime;

    /**
     * 业务幂等键（批4 回修：钱包/积分告警族的频次闸）。同一 (tenant,user,key) 只落一条，
     * 见 uk_notice_dedup 部分唯一索引；普通通知为 null 不参与判重。
     */
    private String dedupKey;
}
