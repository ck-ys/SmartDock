package com.smartdock.assistant.support;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.redis.utils.RedisUtils;
import org.redisson.api.RateType;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 公开分享接口限流（Q8-S，2026-12-27 契约 §5）。
 *
 * <p>不使用通用 {@code @RateLimiter}：其切面按请求 URI 组装 key 并以 INFO 打印 key，
 * 而 URI 里带分享 token，会违反「日志里不打 token」。这里只以 SHA-256 指纹后的客户端 IP
 * 组 key，日志不输出 token 与原始 IP；限流组件异常时放行（fail-open），不把缓存故障放大成公开页不可用。</p>
 */
@Slf4j
@Component
public class PublicShareRateLimiter {

    private static final String GET_KEY_PREFIX = "rate_limit:assistant:public_share:get:";
    private static final String IMPORT_KEY_PREFIX = "rate_limit:assistant:public_share:import:";
    private static final int GET_LIMIT_PER_MINUTE = 60;
    private static final int IMPORT_LIMIT_PER_MINUTE = 20;
    private static final int WINDOW_SECONDS = 60;

    public void checkGet(String clientIp) {
        check(GET_KEY_PREFIX + fingerprint(clientIp), GET_LIMIT_PER_MINUTE);
    }

    public void checkImport(String clientIp) {
        check(IMPORT_KEY_PREFIX + fingerprint(clientIp), IMPORT_LIMIT_PER_MINUTE);
    }

    private void check(String key, int limitPerMinute) {
        long remaining;
        try {
            remaining = RedisUtils.rateLimiter(key, RateType.OVERALL, limitPerMinute, WINDOW_SECONDS, 0);
        } catch (Exception e) {
            log.warn("[PublicShareRateLimiter] 限流组件不可用，放行本次请求: {}", e.getClass().getSimpleName());
            return;
        }
        if (remaining == -1L) {
            throw new ServiceException("访问过于频繁，请稍后再试", 429);
        }
    }

    /** 客户端 IP → 固定长度十六进制指纹；原始 IP 与 token 都不进入 key。 */
    static String fingerprint(String clientIp) {
        String source = clientIp == null ? "" : clientIp.trim();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(source.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xF, 16));
                out.append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (Exception e) {
            // SHA-256 必然存在；兜底仍不落原始 IP
            return "unknown";
        }
    }
}
