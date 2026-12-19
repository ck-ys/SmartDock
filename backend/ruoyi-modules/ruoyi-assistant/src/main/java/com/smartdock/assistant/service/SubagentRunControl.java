package com.smartdock.assistant.service;

/**
 * 子智能体运行器停止控制端口（WP-A 定义，WP-B {@code SubagentRunnerService} 实现）。
 *
 * <p>停止接口只通过本接口判断「该 run 是否在本实例运行」并请求本实例运行器取消；
 * 跨实例（未实现/未持有该 run）时接口返回 409 人话，不伪造 {@code cancelled} 终态。
 * 实现类可选（{@code ObjectProvider<SubagentRunControl>} 注入），没有 Bean 时接口按
 * DB 状态处理：waiting 直接取消、running/blocked 返回 409。</p>
 */
public interface SubagentRunControl {

    /** 本实例是否持有该 run 的运行器（Future/Agent 引用） */
    boolean owns(String runId);

    /**
     * 请求本实例运行器停止该 run：置停止标志、{@code future.cancel(true)}、{@code agent.interrupt()}，
     * 由运行器写 {@code cancelled} 终态与 done 事件。调用方已先把 DB {@code cancel_requested} 置 1。
     */
    void requestStop(String runId);

    /**
     * 父会话停止时级联停止本实例持有的子体（tenant + userId + parentThread 三重归属过滤）。
     * 默认空实现；没有运行器 Bean 时无操作，不阻断父会话停止。
     */
    default void stopChildrenByParentThread(String tenantId, Long userId, String parentThreadId) {
    }

    /**
     * 清人 / 工作区清理前停止本实例持有的该用户全部活跃子体（运行中 + 排队中）。
     * 默认空实现；没有运行器 Bean 时无操作。
     */
    default void stopByOwner(String tenantId, Long userId) {
    }

    /** 租户注销清理前停止本实例持有的该租户全部活跃子体（运行中 + 排队中）。 */
    default void stopByTenant(String tenantId) {
    }
}
