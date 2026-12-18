package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.vo.AssistantFullAccessTicketVo;
import com.smartdock.assistant.engine.core.AssistantSharedState;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 完全访问风险确认回执服务（业务走向板 Q7 D3，2026-12-16）。
 *
 * <p>解决「{@code autoLevel=full} 由客户端 forwardedProps 单字段决定、服务端无策略校验」：
 * 普通登录用户通过认证接口显式确认风险后，服务端用 {@link SecureRandom} 签发不可预测的
 * 随机回执（32 字节 Base64URL），绑定当前 {@code tenantId + userId}，默认 30 分钟过期。
 * resolver 只认服务端校验通过且在有效期内的回执，客户端自己传的任何布尔字段一概不采信。</p>
 *
 * <p>存储沿用助手共享状态底座（{@link AssistantSharedState}，local/dual/redis 三模式）：
 * 本机 Map 兜底，redis 模式跨实例读共享；键和值都只存 SHA-256 哈希键 + 属主/过期信息，
 * 不落回执明文。共享状态读失败或 redis 模式签发写失败一律 fail-closed。</p>
 */
@Slf4j
@Service
public class AssistantFullAccessTicketService {

    /** 回执默认有效期：30 分钟（足够一轮连续操作，泄露窗口尽量短） */
    public static final long TICKET_TTL_MS = 30 * 60 * 1000L;

    private static final int MAX_LOCAL_ENTRIES = 50_000;
    private static final int MAX_TICKET_LENGTH = 512;
    private static final int TICKET_BYTES = 32;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private final AssistantSharedState shared;
    private final Map<String, TicketRecord> local = new ConcurrentHashMap<>();

    /**
     * 回执存储记录（共享 Redis 里也只存这份，不含回执明文）。
     * public 供 Jackson 反序列化。
     */
    public record TicketRecord(String tenantId, Long userId, long expiresAtMillis) {
    }

    /** 校验结果（fail-closed 细分原因，供 resolver 打 warn 日志与单测断言） */
    public enum TicketStatus {
        /** 有效：存在、未过期、属于当前用户与租户 */
        VALID,
        /** 没带或空白回执 */
        MISSING,
        /** 伪造/不存在/超长等非法回执 */
        INVALID,
        /** 已过期 */
        EXPIRED,
        /** 回执存在但属于别的用户或租户 */
        OWNER_MISMATCH,
        /** 共享状态不可读（redis/dual 故障），按无效处理 */
        UNAVAILABLE
    }

    /** 纯单测/无 Spring 场景：全部走本机 Map */
    public AssistantFullAccessTicketService() {
        this(null);
    }

    @Autowired
    public AssistantFullAccessTicketService(AssistantSharedState shared) {
        this.shared = shared;
    }

    /**
     * 为当前登录用户签发回执（绑定租户与用户）。
     */
    public AssistantFullAccessTicketVo issue(String tenantId, Long userId) {
        return issue(tenantId, userId, TICKET_TTL_MS);
    }

    /**
     * ttlMillis 可注入版（单测传 0 构造已过期回执）；正常路径一律走缺省重载。
     */
    public AssistantFullAccessTicketVo issue(String tenantId, Long userId, long ttlMillis) {
        if (tenantId == null || tenantId.isBlank() || userId == null) {
            throw new ServiceException("当前登录身份无效，无法确认完全访问风险", 401);
        }
        long ttl = Math.max(0L, ttlMillis);
        byte[] raw = new byte[TICKET_BYTES];
        RANDOM.nextBytes(raw);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        long expiresAt = System.currentTimeMillis() + ttl;
        String hash = hashTicket(ticket);
        TicketRecord record = new TicketRecord(tenantId, userId, expiresAt);

        evictIfCrowded();
        local.put(hash, record);
        if (ttl > 0 && sharedWrites()) {
            try {
                shared.set(ticketKey(hash), toJson(record), Duration.ofMillis(ttl));
            } catch (Exception e) {
                if (sharedReads()) {
                    local.remove(hash);
                    throw new ServiceException("共享状态暂不可用，无法签发完全访问回执，请稍后重试", 503);
                }
                log.warn("[autonomy-ticket] 共享回执写入失败（dual 本机仍可用）tenant={} userId={}: {}",
                    tenantId, userId, e.getMessage());
            }
        }

        AssistantFullAccessTicketVo vo = new AssistantFullAccessTicketVo();
        vo.setTicket(ticket);
        vo.setExpiresAt(expiresAt);
        vo.setTtlSeconds(ttl / 1000L);
        return vo;
    }

    /** 回执是否有效（绑定当前租户+用户且未过期） */
    public boolean verify(Object rawTicket, String tenantId, Long userId) {
        return check(rawTicket, tenantId, userId) == TicketStatus.VALID;
    }

    /** 带回执状态细分的校验（供 resolver 打 warn 与单测断言用） */
    public TicketStatus check(Object rawTicket, String tenantId, Long userId) {
        if (tenantId == null || tenantId.isBlank() || userId == null) {
            return TicketStatus.INVALID;
        }
        String ticket = rawTicket == null ? null : String.valueOf(rawTicket).trim();
        if (ticket == null || ticket.isEmpty()) {
            return TicketStatus.MISSING;
        }
        if (ticket.length() > MAX_TICKET_LENGTH) {
            return TicketStatus.INVALID;
        }
        String hash = hashTicket(ticket);
        long now = System.currentTimeMillis();

        if (sharedReads()) {
            return checkRemote(hash, tenantId, userId, now);
        }
        TicketRecord record = local.get(hash);
        if (record != null) {
            if (!ownerMatches(record, tenantId, userId)) {
                return TicketStatus.OWNER_MISMATCH;
            }
            if (now >= record.expiresAtMillis()) {
                local.remove(hash, record);
                return TicketStatus.EXPIRED;
            }
            return TicketStatus.VALID;
        }
        if (sharedWrites()) {
            return checkRemote(hash, tenantId, userId, now);
        }
        return TicketStatus.INVALID;
    }

    private TicketStatus checkRemote(String hash, String tenantId, Long userId, long now) {
        String json;
        try {
            json = shared.get(ticketKey(hash));
        } catch (Exception e) {
            log.warn("[autonomy-ticket] 共享回执读取失败，按无效处理 tenant={} userId={}: {}",
                tenantId, userId, e.getMessage());
            return TicketStatus.UNAVAILABLE;
        }
        if (json == null) {
            return TicketStatus.INVALID;
        }
        TicketRecord record = fromJson(json);
        if (record == null) {
            return TicketStatus.INVALID;
        }
        if (!ownerMatches(record, tenantId, userId)) {
            return TicketStatus.OWNER_MISMATCH;
        }
        if (now >= record.expiresAtMillis()) {
            return TicketStatus.EXPIRED;
        }
        return TicketStatus.VALID;
    }

    private static boolean ownerMatches(TicketRecord record, String tenantId, Long userId) {
        return Objects.equals(record.tenantId(), tenantId) && Objects.equals(record.userId(), userId);
    }

    private boolean sharedWrites() {
        return shared != null && shared.redisEnabled();
    }

    private boolean sharedReads() {
        return shared != null && shared.redisReadPreferred();
    }

    private static String ticketKey(String hash) {
        return AssistantSharedState.key("autonomy:full-ticket:" + hash);
    }

    private static String hashTicket(String ticket) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(ticket.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String toJson(TicketRecord record) {
        try {
            return MAPPER.writeValueAsString(record);
        } catch (Exception e) {
            throw new IllegalStateException("完全访问回执序列化失败", e);
        }
    }

    private static TicketRecord fromJson(String json) {
        try {
            return MAPPER.readValue(json, TicketRecord.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void evictIfCrowded() {
        if (local.size() >= MAX_LOCAL_ENTRIES) {
            long now = System.currentTimeMillis();
            local.entrySet().removeIf(entry -> entry.getValue() == null
                || entry.getValue().expiresAtMillis() <= now);
            if (local.size() >= MAX_LOCAL_ENTRIES) {
                local.clear();
            }
        }
    }
}
