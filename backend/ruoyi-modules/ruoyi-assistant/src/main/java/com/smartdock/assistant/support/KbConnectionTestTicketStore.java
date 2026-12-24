package com.smartdock.assistant.support;

import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 知识库连接「已测过」短期凭据（2026-12-23 知识库页重构 Q4）。
 *
 * <p>测试连接成功后发一张 5 分钟有效的随机凭据，Redis 里按「租户 + 用户」存
 * {@code 凭据|参数指纹}；保存连接时只有凭据与当前参数指纹同时匹配才保留「连接正常」。
 * 不信任前端自报测试结果，也不把明文 API Key 放进 Redis（指纹里只放密钥摘要）。</p>
 */
@Slf4j
@Component
public class KbConnectionTestTicketStore {

    /** 凭据有效期：5 分钟，够用户「测试通过 → 保存」一步操作 */
    public static final Duration TTL = Duration.ofMinutes(5);
    private static final String KEY_PREFIX = "smartdock:assistant:kb:test-ticket:";

    private final RedissonClient client;

    public KbConnectionTestTicketStore(RedissonClient client) {
        this.client = client;
    }

    /** 发凭据；Redis 不可用时返回 null（测试本身仍成功，只是保存时按未测试处理） */
    public String issue(String tenantId, Long userId, String fingerprint) {
        if (tenantId == null || userId == null || fingerprint == null || fingerprint.isBlank()) {
            return null;
        }
        String ticket = UUID.randomUUID().toString().replace("-", "");
        try {
            bucket(tenantId, userId).set(ticket + "|" + fingerprint, TTL);
            return ticket;
        } catch (RuntimeException e) {
            log.warn("[KB-AUDIT] 测试凭据写入失败（保存时按未测试处理）：{}", e.getMessage());
            return null;
        }
    }

    /** 校验凭据：必须同一租户 + 用户 + 参数指纹；过期 / 伪造 / 换参数一律 false */
    public boolean matches(String tenantId, Long userId, String fingerprint, String ticket) {
        if (tenantId == null || userId == null || fingerprint == null || fingerprint.isBlank()
            || ticket == null || ticket.isBlank()) {
            return false;
        }
        try {
            String stored = bucket(tenantId, userId).get();
            if (stored == null || stored.isBlank()) {
                return false;
            }
            byte[] expected = (ticket.trim() + "|" + fingerprint).getBytes(StandardCharsets.UTF_8);
            byte[] actual = stored.getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            log.warn("[KB-AUDIT] 测试凭据读取失败（按未测试处理）：{}", e.getMessage());
            return false;
        }
    }

    static String key(String tenantId, Long userId) {
        return KEY_PREFIX + tenantId + ":" + userId;
    }

    private RBucket<String> bucket(String tenantId, Long userId) {
        return client.getBucket(key(tenantId, userId), StringCodec.INSTANCE);
    }

    /** 参数指纹里的密钥只保留 SHA-256 摘要，避免明文进缓存键 / 值 */
    public static String digestKey(String plainKey) {
        return sha256(plainKey == null ? "" : plainKey);
    }

    public static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
