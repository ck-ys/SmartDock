package com.smartdock.assistant.engine.conversion;

import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RStream;
import org.redisson.api.RedissonClient;
import org.redisson.api.StreamMessageId;
import org.redisson.api.stream.StreamAddArgs;
import org.redisson.api.stream.StreamCreateGroupArgs;
import org.redisson.api.stream.StreamReadGroupArgs;
import org.redisson.api.stream.StreamTrimArgs;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Redis Stream 门铃（Docker 转换运行时设计页 §06，2026-12-06）。
 *
 * <p>生产者：下单后 {@link #publish} 一条「任务号」。消费者：后端的长轮询认领接口在
 * {@link #await} 上等最多 1 秒，被叫醒就查库认领；没被叫醒也会 1 秒后自己查库（数据库是真相）。
 * 所以消息丢了、重复了、被别的实例消费了，都不会丢任务——最坏只是多等一会儿。</p>
 *
 * <p>门铃只带任务号，不带文件名 / 用户数据（设计页）。Stream 只保留最近 2000 条（XTRIM），
 * 已确认的消息不会无限堆积。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "assistant.conversion.queue.provider", havingValue = "redis", matchIfMissing = true)
public class RedisConversionQueue implements ConversionQueuePort {

    private static final int MAX_STREAM_LEN = 2000;
    private static final String FIELD_TASK = "taskId";
    private static final String FIELD_TENANT = "tenantId";

    private final RStream<String, String> stream;
    private final String group;
    private final String consumer = "backend-" + UUID.randomUUID().toString().substring(0, 8);
    private volatile boolean groupReady;
    private volatile boolean redisHealthy = true;

    public RedisConversionQueue(RedissonClient client,
                                @Value("${assistant.conversion.queue.redis.stream-key:smartdock:conversion:tasks}")
                                String streamKey,
                                @Value("${assistant.conversion.queue.redis.group:smartdock-converter}") String group) {
        this.stream = client.getStream(streamKey, StringCodec.INSTANCE);
        this.group = group;
    }

    @Override
    public void publish(ConversionTaskNotify notify) {
        try {
            ensureGroup();
            stream.add(StreamAddArgs.entries(Map.of(FIELD_TASK, String.valueOf(notify.taskId()),
                FIELD_TENANT, notify.tenantId())));
            stream.trim(StreamTrimArgs.maxLen(MAX_STREAM_LEN).limit(MAX_STREAM_LEN));
            redisHealthy = true;
        } catch (RuntimeException e) {
            // 门铃坏了不影响正确性：任务在库里，5 秒补扫会捡起来（设计页 §06 兜底）
            redisHealthy = false;
            log.warn("转换门铃发送失败（任务仍在数据库，补扫会处理）：{}", e.getMessage());
        }
    }

    @Override
    public boolean await(Duration timeout) {
        long ms = Math.max(1L, timeout.toMillis());
        try {
            ensureGroup();
            Map<StreamMessageId, Map<String, String>> messages = stream.readGroup(group, consumer,
                StreamReadGroupArgs.neverDelivered().count(10).timeout(Duration.ofMillis(ms)));
            redisHealthy = true;
            if (messages == null || messages.isEmpty()) {
                return false;
            }
            // 看一眼就确认：门铃只是「醒一下」，真正的认领在数据库里做
            messages.keySet().forEach(id -> stream.ack(group, id));
            return true;
        } catch (RuntimeException e) {
            redisHealthy = false;
            log.warn("转换门铃等待失败，降级为数据库轮询：{}", e.getMessage());
            return false;
        }
    }

    @Override
    public String providerName() {
        return "Redis Stream";
    }

    @Override
    public boolean healthy() {
        return redisHealthy;
    }

    private void ensureGroup() {
        if (groupReady) {
            return;
        }
        synchronized (this) {
            if (groupReady) {
                return;
            }
            try {
                stream.createGroup(StreamCreateGroupArgs.name(group).makeStream());
            } catch (RuntimeException e) {
                String msg = String.valueOf(e.getMessage());
                if (!msg.contains("BUSYGROUP")) {
                    throw e;
                }
            }
            groupReady = true;
        }
    }
}
