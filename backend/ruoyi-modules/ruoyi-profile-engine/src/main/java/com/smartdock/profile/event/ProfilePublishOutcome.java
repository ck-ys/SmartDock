package com.smartdock.profile.event;

/**
 * 事件发布结果：把「这次没写」拆成两种原因——幂等重复与模块关闭。
 *
 * <p>调用方拿到 {@link #MODULE_DISABLED} 时应提示「功能未开启」，不能翻译成「重复投递」；
 * {@link ProfileEventPublisher#publish} 只为向后兼容保留 boolean（只有 {@link #ACCEPTED} 为 true）。</p>
 *
 * @author smartdock
 */
public enum ProfilePublishOutcome {

    /** 已写入（非事务上下文）或已受理（外层事务提交后写入）。 */
    ACCEPTED,

    /** 同一 (tenant, source, eventUid) 已存在，幂等跳过。 */
    DUPLICATE,

    /** 画像模块对当前租户关闭：一行都没写，也没注册 afterCommit。 */
    MODULE_DISABLED
}
