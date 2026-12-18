package com.smartdock.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * AI 消耗台账查询 BO。
 *
 * @author smartdock
 */
@Data
public class AiUsageQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 调用方筛选 */
    private String caller;

    /** 场景筛选（包含匹配，2026-10-31 题6） */
    private String scene;

    /** 配置 ID 筛选 */
    private Long configId;

    /** 调用结果筛选：1 成功 / 0 失败（2026-10-30 题15） */
    private String success;

    /** 调用时间起（含），格式 yyyy-MM-dd HH:mm:ss（2026-10-30 题15） */
    private String beginTime;

    /** 调用时间止（含），格式 yyyy-MM-dd HH:mm:ss（2026-10-30 题15） */
    private String endTime;

    /**
     * Q22-1 平台管理员选中租户（仅随前端查询/表单提交传入，后端必须以 TenantContext
     * 解析结果为准，本字段仅作绑定载体，不直接参与过滤）。
     */
    private String tenantId;
}
