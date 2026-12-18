package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.AssistantFullAccessTicketVo;
import com.smartdock.assistant.engine.core.AssistantSharedState;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 业务走向板 Q7 D3（2026-12-16）：完全访问风险确认回执的服务端签发与校验。
 *
 * <p>钉死：回执不可预测、绑定当前用户与租户、默认 30 分钟过期；缺/伪造/过期/跨用户跨租户
 * 一律拒绝（fail-closed）；共享 Redis 模式下跨实例可用，共享读故障按无效处理；存储里只留
 * 哈希，不留回执明文。</p>
 */
@Tag("local")
class AssistantFullAccessTicketServiceTest {

    private static final String TENANT = "tenant-a";
    private static final Long USER = 7L;
    private static final Long OTHER_USER = 8L;

    @Test
    void issuedTicketIsUnpredictableAndBindsOwnerWithShortTtl() {
        AssistantFullAccessTicketService svc = new AssistantFullAccessTicketService();
        long before = System.currentTimeMillis();
        AssistantFullAccessTicketVo vo = svc.issue(TENANT, USER);
        long after = System.currentTimeMillis();

        assertNotNull(vo.getTicket(), "必须返回随机回执");
        assertTrue(vo.getTicket().length() >= 43, "至少 32 字节随机串的 Base64URL 形态，不可预测");
        assertEquals(1800L, vo.getTtlSeconds(), "默认有效期 30 分钟");
        assertTrue(vo.getExpiresAt() >= before + AssistantFullAccessTicketService.TICKET_TTL_MS,
            "过期时刻应不早于签发时刻+30 分钟");
        assertTrue(vo.getExpiresAt() <= after + AssistantFullAccessTicketService.TICKET_TTL_MS,
            "过期时刻应不晚于签发时刻+30 分钟");

        assertEquals(AssistantFullAccessTicketService.TicketStatus.VALID,
            svc.check(vo.getTicket(), TENANT, USER));
        assertTrue(svc.verify(vo.getTicket(), TENANT, USER));

        AssistantFullAccessTicketVo second = svc.issue(TENANT, USER);
        assertNotEquals(vo.getTicket(), second.getTicket(), "每次签发都是新的随机回执");
    }

    @Test
    void ticketCannotBeReusedByAnotherUserOrTenant() {
        AssistantFullAccessTicketService svc = new AssistantFullAccessTicketService();
        String ticket = svc.issue(TENANT, USER).getTicket();

        assertEquals(AssistantFullAccessTicketService.TicketStatus.OWNER_MISMATCH,
            svc.check(ticket, TENANT, OTHER_USER));
        assertFalse(svc.verify(ticket, TENANT, OTHER_USER), "换用户必须失效");
        assertEquals(AssistantFullAccessTicketService.TicketStatus.OWNER_MISMATCH,
            svc.check(ticket, "tenant-b", USER));
        assertFalse(svc.verify(ticket, "tenant-b", USER), "换租户必须失效");
        assertEquals(AssistantFullAccessTicketService.TicketStatus.VALID,
            svc.check(ticket, TENANT, USER), "别人冒用不能把本人有效回执烧掉");
    }

    @Test
    void missingForgedAndExpiredTicketsAreRejected() {
        AssistantFullAccessTicketService svc = new AssistantFullAccessTicketService();

        assertEquals(AssistantFullAccessTicketService.TicketStatus.MISSING, svc.check(null, TENANT, USER));
        assertEquals(AssistantFullAccessTicketService.TicketStatus.MISSING, svc.check("   ", TENANT, USER));
        assertEquals(AssistantFullAccessTicketService.TicketStatus.INVALID,
            svc.check("forged-ticket", TENANT, USER), "伪造回执不得通过");
        assertFalse(svc.verify("forged-ticket", TENANT, USER));

        String expired = svc.issue(TENANT, USER, 0L).getTicket();
        assertEquals(AssistantFullAccessTicketService.TicketStatus.EXPIRED,
            svc.check(expired, TENANT, USER), "过期回执必须拒绝（TTL 0 即已过期）");
        assertFalse(svc.verify(expired, TENANT, USER));
    }

    @Test
    void redisModeSharesTicketsAcrossInstancesAndStoresOnlyHash() {
        InMemoryShared shared = new InMemoryShared();
        AssistantFullAccessTicketService issuer = new AssistantFullAccessTicketService(shared);
        AssistantFullAccessTicketService verifier = new AssistantFullAccessTicketService(shared);

        AssistantFullAccessTicketVo vo = issuer.issue(TENANT, USER);

        assertEquals(AssistantFullAccessTicketService.TicketStatus.VALID,
            verifier.check(vo.getTicket(), TENANT, USER), "另一实例持同一共享存储应能校验通过");
        assertEquals(AssistantFullAccessTicketService.TicketStatus.OWNER_MISMATCH,
            verifier.check(vo.getTicket(), TENANT, OTHER_USER));
        assertFalse(shared.store().keySet().stream().anyMatch(k -> k.contains(vo.getTicket())),
            "共享存储键里不能存回执明文");
        assertFalse(shared.store().values().stream().anyMatch(v -> v.contains(vo.getTicket())),
            "共享存储值里不能存回执明文");
    }

    @Test
    void sharedReadFailureFailsClosed() {
        InMemoryShared writable = new InMemoryShared();
        String ticket = new AssistantFullAccessTicketService(writable).issue(TENANT, USER).getTicket();

        InMemoryShared brokenRead = new InMemoryShared() {
            @Override
            public String get(String key) {
                throw new IllegalStateException("redis down");
            }
        };
        AssistantFullAccessTicketService verifier = new AssistantFullAccessTicketService(brokenRead);

        assertEquals(AssistantFullAccessTicketService.TicketStatus.UNAVAILABLE,
            verifier.check(ticket, TENANT, USER));
        assertFalse(verifier.verify(ticket, TENANT, USER), "共享状态读失败必须 fail-closed");
    }

    @Test
    void sharedWriteFailureOnIssueFailsClosedInRedisMode() {
        InMemoryShared brokenWrite = new InMemoryShared() {
            @Override
            public void set(String key, String value, Duration ttl) {
                throw new IllegalStateException("redis down");
            }
        };
        AssistantFullAccessTicketService svc = new AssistantFullAccessTicketService(brokenWrite);

        ServiceException ex = assertThrows(ServiceException.class, () -> svc.issue(TENANT, USER));
        assertEquals(503, ex.getCode(), "签发时共享存储不可用要明确失败，不能给一个别处不认的回执");
    }

    /** 内存版共享状态桩：模拟 redis 模式（跨实例共用同一份 store） */
    private static class InMemoryShared extends AssistantSharedState {
        private final Map<String, String> store = new ConcurrentHashMap<>();

        @Override
        public boolean redisEnabled() {
            return true;
        }

        @Override
        public boolean redisReadPreferred() {
            return true;
        }

        @Override
        public void set(String key, String value, Duration ttl) {
            store.put(key, value);
        }

        @Override
        public String get(String key) {
            return store.get(key);
        }

        @Override
        public void delete(String key) {
            store.remove(key);
        }

        Map<String, String> store() {
            return store;
        }
    }
}
