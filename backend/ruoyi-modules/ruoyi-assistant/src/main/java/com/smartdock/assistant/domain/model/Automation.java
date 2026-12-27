package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 用户自建自动化（2026-11-05 拍板 题0 甲/题1 乙/题4 乙）。
 *
 * <p>一条行 = 一句话任务 + 日程 + 开关；执行身份固定为创建人 {@code userId}（审计记本人）。
 * {@code builtin='1'} 是系统内置项（每日摘要，租户级 {@code userId=0}）：只允许开关，
 * 不允许改提示词/删除。</p>
 */
@Data
@TableName("automation")
public class Automation implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    /** 创建人 = 运行身份 */
    private Long userId;

    private String title;

    /** 一句话任务（喂给模型的原文） */
    private String prompt;

    /** DAILY / WEEKLY / BUILTIN；Q5（2026-12-27 对齐 ZCode）间隔类型 MINUTE / HOUR / DAY / WEEK / MONTH / YEAR */
    private String scheduleType;

    /** Q5 间隔（1–200，仅间隔类型有值；每天 / 每周 / 内置为 null） */
    private Integer scheduleInterval;

    /** Q5 天 / 周 / 月 / 年的节奏锚点日（新建 = 当天；改了调度 = 改的那天；内置 / 每天 / 每周 / 分钟 / 小时为 null） */
    private LocalDate scheduleAnchorDate;

    /** HH:mm（GMT+8 墙上时间） */
    private String scheduleTime;

    /** 每周几（ISO 1=周一 … 7=周日，逗号分隔） */
    private String weekdays;

    /** 只读外部服务白名单（旧板题 3 乙 2026-11-06）：逗号分隔的 MCP serverName，空/null=一个都不挂。
     *  只允许 read_only='1' 的服务——可写服务无论怎么勾都不会挂（挂载面二次过滤）。 */
    private String mcpServers;

    /** 实际用过的业务模块（平台转向 B2，2026-12-14）：逗号分隔；NULL=还没用过 */
    private String usedModules;

    /** 因哪个业务模块关闭而暂停（平台转向 B2）：NULL=未暂停；模块重开后扫描器自动清空 */
    private String pausedByModule;

    /** 生命周期暂停原因（Q20-1）：OWNER_DISABLED/OWNER_DELETED/TENANT_DISABLED/TENANT_EXPIRED/TRANSFER_PENDING;
     *  NULL=未暂停。非 NULL 时扫描器不认领，须本人确认恢复（重新启用/toggle）后才清空。 */
    private String pauseReason;

    private String timeZone;

    /** 1=开 0=停 */
    private String enabled;

    /** 1=系统内置（只读卡片） */
    private String builtin;

    private LocalDateTime lastRunAt;

    /** SUCCESS / FAILED / MISSED / RUNNING */
    private String lastStatus;

    private Long lastRunId;

    /** 连续失败次数（达到 3 自动停用，题6 甲） */
    private Integer consecutiveFailures;

    /** 计费批 Q8=1：该自动化每周最多消耗积分；NULL=不限（仍受租户总池约束） */
    private Integer budgetWeeklyCredits;

    /** 计费批 Q8=1：该自动化单次运行最多消耗积分；NULL=不限 */
    private Integer budgetPerRunCredits;

    /** 计费批 Q8=1：超预算时的审批人用户 ID；NULL=不审批，直接按预算拦截 */
    private Long approverUserId;

    /** 下次计划时刻；扫描器认领时先推进此列再执行 */
    private LocalDateTime nextRunAt;

    private Long createBy;

    private LocalDateTime createTime;

    private Long updateBy;

    private LocalDateTime updateTime;

    private String delFlag;
}
