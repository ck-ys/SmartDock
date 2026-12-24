package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 知识库测试凭据单测：5 分钟有效期、键绑定单位 + 用户、参数指纹 / 伪造 / 过期（取不到）一律拒绝。
 */
@Tag("local")
class KbConnectionTestTicketStoreTest {

    @SuppressWarnings("unchecked")
    @Test
    void issueStoresTicketWithFiveMinuteTtlUnderTenantAndUserKey() {
        RedissonClient client = mock(RedissonClient.class);
        RBucket<String> bucket = mock(RBucket.class);
        doReturn(bucket).when(client).getBucket(eq("smartdock:assistant:kb:test-ticket:t1:7"), eq(StringCodec.INSTANCE));
        KbConnectionTestTicketStore store = new KbConnectionTestTicketStore(client);

        String ticket = store.issue("t1", 7L, "fp-1");

        assertThat(ticket).isNotBlank();
        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(bucket).set(value.capture(), eq(Duration.ofMinutes(5)));
        assertThat(value.getValue()).isEqualTo(ticket + "|fp-1");
        assertThat(KbConnectionTestTicketStore.TTL).isEqualTo(Duration.ofMinutes(5));
    }

    @SuppressWarnings("unchecked")
    @Test
    void matchesRequiresSameTenantUserFingerprintAndTicket() {
        RedissonClient client = mock(RedissonClient.class);
        RBucket<String> bucket = mock(RBucket.class);
        doReturn(bucket).when(client).getBucket(eq("smartdock:assistant:kb:test-ticket:t1:7"), eq(StringCodec.INSTANCE));
        when(bucket.get()).thenReturn("ticket-1|fp-1");
        KbConnectionTestTicketStore store = new KbConnectionTestTicketStore(client);

        assertThat(store.matches("t1", 7L, "fp-1", "ticket-1")).isTrue();
        assertThat(store.matches("t1", 7L, "fp-2", "ticket-1")).isFalse();
        assertThat(store.matches("t1", 7L, "fp-1", "forged")).isFalse();
        assertThat(store.matches("t1", 8L, "fp-1", "ticket-1")).isFalse();
        assertThat(store.matches("t2", 7L, "fp-1", "ticket-1")).isFalse();
        assertThat(store.matches("t1", 7L, "fp-1", null)).isFalse();
    }

    @SuppressWarnings("unchecked")
    @Test
    void expiredOrRedisDownTicketIsRejectedAndIssueDegradesToNull() {
        RedissonClient client = mock(RedissonClient.class);
        RBucket<String> bucket = mock(RBucket.class);
        doReturn(bucket).when(client).getBucket(eq("smartdock:assistant:kb:test-ticket:t1:7"), eq(StringCodec.INSTANCE));
        when(bucket.get()).thenReturn(null);
        KbConnectionTestTicketStore store = new KbConnectionTestTicketStore(client);
        assertThat(store.matches("t1", 7L, "fp-1", "ticket-1")).isFalse();

        when(client.getBucket(eq("smartdock:assistant:kb:test-ticket:t1:8"), eq(StringCodec.INSTANCE)))
            .thenThrow(new RuntimeException("redis down"));
        assertThat(store.issue("t1", 8L, "fp-1")).isNull();
    }
}
