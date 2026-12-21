package com.smartdock.assistant.engine.subagent;

import java.util.List;

/**
 * 子智能体定义只读端口（生产走 WP-A 的 {@code assistant_subagent_def} 表；异步线程无租户插件上下文，
 * 实现必须自带 tenant_id 条件）。
 */
public interface SubagentDefCatalog {

    /** 本租户已启用、未删除的定义（按 sort、id 排序；派活查找与"可用名单"共用这一条查询） */
    List<SubagentDefSnapshot> listEnabled(String tenantId);
}
