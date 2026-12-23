package com.smartdock.assistant.service;

import com.smartdock.assistant.support.ExpertPackageScanner;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 扫描令牌与隔离区（二期之三 · WP2）。
 *
 * <p>扫描令牌本身只存内存、不改业务表；扫描服务会另行写入导入流水（{@code SCANNED} / {@code REJECTED}）。
 * 通过扫描的包暂存在进程内隔离区，签发一次性、短时有效（10 分钟）、绑定租户与操作人的
 * {@code scanToken}；确认导入时原子消费，重复使用 / 过期 / 跨租户 / 跨操作人一律拒绝。
 * 每次签发都会清理过期条目并限制总条数，避免内存膨胀。</p>
 */
@Component
public class ExpertPackageScanTokenStore {

    public static final long TTL_MILLIS = TimeUnit.MINUTES.toMillis(10);
    public static final int MAX_PENDING = 32;
    public static final long MAX_PENDING_BYTES = 128L * 1024 * 1024;

    private static final SecureRandom RANDOM = new SecureRandom();

    public record Pending(
        ExpertPackageScanner.Outcome outcome,
        String originalFilename,
        long sizeBytes,
        String tenantId,
        Long operatorId,
        long issuedAtMillis,
        long expiresAtMillis
    ) {
        long estimatedBytes() {
            int files = outcome.filesJson() == null ? 0 : outcome.filesJson().length();
            int scan = outcome.scanJson() == null ? 0 : outcome.scanJson().length();
            return (long) files + scan + 1024L;
        }
    }

    public record Issued(String scanToken, long expiresAtMillis) {
    }

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    public Issued issue(String tenantId, Long operatorId, ExpertPackageScanner.Outcome outcome,
                        String originalFilename, long sizeBytes) {
        return issueAt(tenantId, operatorId, outcome, originalFilename, sizeBytes,
            System.currentTimeMillis());
    }

    /** 测试可注入时间（毫秒）：签发并清理过期 / 超限条目。 */
    public Issued issueAt(String tenantId, Long operatorId, ExpertPackageScanner.Outcome outcome,
                          String originalFilename, long sizeBytes, long nowMillis) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("租户不能为空", 400);
        }
        if (operatorId == null) {
            throw new ServiceException("操作人不能为空", 400);
        }
        if (outcome == null || outcome.rejected()) {
            throw new ServiceException("未通过扫描的专家包不能签发令牌", 400);
        }
        purgeAndTrim(nowMillis, 0);
        String token;
        do {
            byte[] bytes = new byte[32];
            RANDOM.nextBytes(bytes);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } while (pending.containsKey(token));
        long expires = nowMillis + TTL_MILLIS;
        Pending p = new Pending(outcome, sanitizeFilename(originalFilename), Math.max(0, sizeBytes),
            tenantId, operatorId, nowMillis, expires);
        pending.put(token, p);
        trimToLimits(nowMillis);
        return new Issued(token, expires);
    }

    /** 只校验不消费：校验存在、未过期、租户与操作人一致，返回令牌内容但保留令牌。 */
    public Pending peek(String scanToken, String tenantId, Long operatorId) {
        return peekAt(scanToken, tenantId, operatorId, System.currentTimeMillis());
    }

    public Pending peekAt(String scanToken, String tenantId, Long operatorId, long nowMillis) {
        if (scanToken == null || scanToken.isBlank()) {
            throw new ServiceException("缺少扫描令牌 scanToken，请先上传扫描", 400);
        }
        Pending p = pending.get(scanToken);
        if (p == null) {
            throw new ServiceException("扫描令牌无效或已使用，请重新上传扫描", 400);
        }
        if (nowMillis >= p.expiresAtMillis()) {
            pending.remove(scanToken, p);
            throw new ServiceException("扫描结果已过期（10 分钟有效），请重新上传扫描", 400);
        }
        if (tenantId == null || !tenantId.equals(p.tenantId())
            || operatorId == null || !operatorId.equals(p.operatorId())) {
            throw new ServiceException("扫描令牌与当前租户或操作人不匹配", 403);
        }
        return p;
    }

    /** 原子消费一次性令牌：校验存在、未过期、租户与操作人一致；成功即移除。 */
    public Pending consume(String scanToken, String tenantId, Long operatorId) {
        return consumeAt(scanToken, tenantId, operatorId, System.currentTimeMillis());
    }

    public Pending consumeAt(String scanToken, String tenantId, Long operatorId, long nowMillis) {
        if (scanToken == null || scanToken.isBlank()) {
            throw new ServiceException("缺少扫描令牌 scanToken，请先上传扫描", 400);
        }
        Pending p = pending.get(scanToken);
        if (p == null) {
            throw new ServiceException("扫描令牌无效或已使用，请重新上传扫描", 400);
        }
        if (nowMillis >= p.expiresAtMillis()) {
            pending.remove(scanToken, p);
            throw new ServiceException("扫描结果已过期（10 分钟有效），请重新上传扫描", 400);
        }
        if (tenantId == null || !tenantId.equals(p.tenantId())
            || operatorId == null || !operatorId.equals(p.operatorId())) {
            throw new ServiceException("扫描令牌与当前租户或操作人不匹配", 403);
        }
        if (!pending.remove(scanToken, p)) {
            throw new ServiceException("扫描令牌已被使用，请重新上传扫描", 400);
        }
        return p;
    }

    /** 清理过期条目；测试可调用。 */
    public int purgeExpired(long nowMillis) {
        int before = pending.size();
        pending.entrySet().removeIf(e -> nowMillis >= e.getValue().expiresAtMillis());
        return before - pending.size();
    }

    public int sizeForTest() {
        return pending.size();
    }

    public void clearForTest() {
        pending.clear();
    }

    private void purgeAndTrim(long nowMillis, long reserveBytes) {
        purgeExpired(nowMillis);
        trimToLimits(nowMillis, reserveBytes);
    }

    private void trimToLimits(long nowMillis) {
        trimToLimits(nowMillis, 0);
    }

    private void trimToLimits(long nowMillis, long reserveBytes) {
        purgeExpired(nowMillis);
        while (pending.size() > MAX_PENDING) {
            evictOldest();
        }
        long total = reserveBytes;
        for (Pending p : pending.values()) {
            total += p.estimatedBytes();
        }
        while (total > MAX_PENDING_BYTES && !pending.isEmpty()) {
            Map.Entry<String, Pending> oldest = pending.entrySet().stream()
                .min(Comparator.comparingLong(e -> e.getValue().issuedAtMillis()))
                .orElse(null);
            if (oldest == null) {
                break;
            }
            total -= oldest.getValue().estimatedBytes();
            pending.remove(oldest.getKey(), oldest.getValue());
        }
    }

    private void evictOldest() {
        List<Map.Entry<String, Pending>> entries = new ArrayList<>(pending.entrySet());
        entries.sort(Comparator.comparingLong(e -> e.getValue().issuedAtMillis()));
        if (!entries.isEmpty()) {
            pending.remove(entries.get(0).getKey(), entries.get(0).getValue());
        }
    }

    private static String sanitizeFilename(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        return name.length() > 200 ? name.substring(0, 200) : name;
    }
}
