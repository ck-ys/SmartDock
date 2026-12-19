package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 联网搜索账本（执行计划 §3.4，2026-12-19）。
 *
 * <p>不论成功 / 失败 / 拒绝 / 缓存都写一行，供「用量、缓存命中率、限额拒绝、每轮最多次数」量法取数；
 * 保留 90 天由 {@code PurgeService} 分批清理。{@code include_json/exclude_json} 是 text 列，
 * 可直接走 MP 标准 insert（无 jsonb 列）。</p>
 */
@Data
@TableName("assistant_web_search_log")
public class AssistantWebSearchLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 用户编号 */
    private Long userId;

    /** 会话 threadId */
    private String threadId;

    /** 所属助手 runId */
    private String runId;

    /** 回合键（runId，按轮计限） */
    private String turnKey;

    /** 脱敏查询的 SHA-256 */
    private String queryHash;

    /** 脱敏后查询文本（≤200 字） */
    private String queryMasked;

    /** 请求条数 */
    private Integer countRequested;

    /** 时间范围：oneDay|oneWeek|oneMonth|oneYear|noLimit */
    private String freshness;

    /** 允许站点 JSON 串 */
    private String includeJson;

    /** 排除站点 JSON 串 */
    private String excludeJson;

    /** 1=缓存命中（不扣次） */
    private String cacheHit;

    /** 返回条数 */
    private Integer resultCount;

    /** OK|CACHED|UPSTREAM_ERROR|LIMIT|BAD_REQUEST|DISABLED|ERROR */
    private String status;

    /** HTTP 状态码（如 403/401/429/410/0…）|timeout|redis_down|pii_mask_unavailable|null */
    private String errorCode;

    /** 1=已退款（撤销三键计数） */
    private String refunded;

    /** 上游耗时毫秒 */
    private Integer latencyMs;

    /** 本次使用的搜索 key id（系统参数兜底=null） */
    private Long keyId;

    /** POOL|SYS_CONFIG */
    private String keySource;

    private LocalDateTime createTime;
}
