package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 被挡能力登记统计（三张板并行 Q2，2026-12-17）：管理台计数只给管理员看。
 *
 * <p>字段与契约固定：{@code todayCount / tenantTodayCount / total / byDay / byTenant}。</p>
 * <ul>
 *   <li>平台超管（跨租户）：{@code todayCount}=全租户今日条数，{@code tenantTodayCount}=当前租户今日条数，
 *       {@code total}=时间窗内全租户条数，{@code byDay}/{@code byTenant} 也是全租户聚合；</li>
 *   <li>租户管理员（非平台超管）：只统计本租户，{@code todayCount} 与 {@code tenantTodayCount} 都等于本租户今日条数，
 *       {@code total}/{@code byDay}/{@code byTenant} 也只含本租户（不泄露其它租户）。</li>
 * </ul>
 */
@Data
public class BlockedCapabilityStatsVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 今日条数（平台超管=全租户；租户管理员=本租户；今日按 GMT+8） */
    private long todayCount;

    /** 本租户今日条数（当前登录租户） */
    private long tenantTodayCount;

    /** 时间窗内（最近 days 天，含今天）总条数 */
    private long total;

    /** 按天聚合（固定按日期升序） */
    private List<DayCount> byDay = new ArrayList<>();

    /** 按租户聚合（平台超管=全部租户；租户管理员=本租户一行） */
    private List<TenantCount> byTenant = new ArrayList<>();

    /** 按天一行 */
    @Data
    public static class DayCount implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /** 日期 yyyy-MM-dd（GMT+8） */
        private String day;

        /** 当天条数 */
        private long count;

        public DayCount() {
        }

        public DayCount(String day, long count) {
            this.day = day;
            this.count = count;
        }
    }

    /** 按租户一行 */
    @Data
    public static class TenantCount implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /** 租户编号 */
        private String tenantId;

        /** 租户名（取不到回 tenantId，不报错） */
        private String tenantName;

        /** 条数 */
        private long count;

        public TenantCount() {
        }

        public TenantCount(String tenantId, String tenantName, long count) {
            this.tenantId = tenantId;
            this.tenantName = tenantName;
            this.count = count;
        }
    }
}
