package com.smartdock.assistant.engine.conversion;

import java.time.Duration;

/**
 * 转换队列的「门铃」口子（Docker 转换运行时设计页 §06，2026-12-06）。
 *
 * <p>只做通知，不存业务状态：任务单和租约在数据库里，门铃坏了由 5 秒补扫捡起来。
 * 第一期只实现 {@code redis} / {@code db} 两种；RocketMQ 第二期加适配器，接口不变。</p>
 */
public interface ConversionQueuePort {

    /** 消息体只有任务号（设计页：不带文件名、不带用户数据） */
    record ConversionTaskNotify(long taskId, String tenantId, int attempt, long enqueuedAt) {
    }

    /** 下单后敲一下门；失败只记 WARN，不影响任务（数据库仍是真相）。 */
    void publish(ConversionTaskNotify notify);

    /**
     * 等一条「可能有活了」的敲门，最多 {@code timeout}。
     *
     * @return true = 收到敲门（值得立刻查库）；false = 超时（查库兜底继续）
     */
    boolean await(Duration timeout);

    /** 页面展示的通道名：Redis Stream / 数据库轮询 */
    String providerName();

    /** 门铃还通不通（健康检查用；db 通道恒 true） */
    boolean healthy();
}
