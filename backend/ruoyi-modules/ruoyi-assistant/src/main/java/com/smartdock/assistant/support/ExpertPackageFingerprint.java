package com.smartdock.assistant.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 专家包内容指纹纯函数（二期之三 · WP2，板 Q4-1）。
 *
 * <p>规则：遍历包内普通文件，相对路径统一为 {@code /} 分隔并按 UTF-8 字节序排序；忽略隐藏文件
 * （任一路径段以 {@code .} 开头）、{@code __pycache__} 目录与 {@code *.pyc}；对每个文件依次
 * 更新 {@code SHA-256(relpath + 0x00 + bytes + 0x00)}。不把安装时间 / 租户 / 操作人算进去，
 * Windows 与 Linux 同内容得到同一值；改 1 字节必变。</p>
 */
public final class ExpertPackageFingerprint {

    private ExpertPackageFingerprint() {
    }

    /** 路径是否不参与指纹与投影（隐藏文件 / __pycache__ / *.pyc）。 */
    public static boolean isIgnored(String rawPath) {
        String path = normalizePath(rawPath);
        if (path.isEmpty()) {
            return true;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pyc")) {
            return true;
        }
        for (String segment : path.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (segment.startsWith(".")) {
                return true;
            }
            if ("__pycache__".equalsIgnoreCase(segment)) {
                return true;
            }
        }
        return false;
    }

    /** 路径统一成正斜杠、去掉开头 {@code ./}（不做 {@code ..} 归一：安全校验在 zip guard）。 */
    public static String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String path = rawPath.replace('\\', '/').trim();
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        return path;
    }

    /** 按 UTF-8 字节序排序路径（与平台默认编码无关）。 */
    public static Comparator<String> utf8PathComparator() {
        return (a, b) -> {
            byte[] left = normalizePath(a).getBytes(StandardCharsets.UTF_8);
            byte[] right = normalizePath(b).getBytes(StandardCharsets.UTF_8);
            int n = Math.min(left.length, right.length);
            for (int i = 0; i < n; i++) {
                int diff = (left[i] & 0xFF) - (right[i] & 0xFF);
                if (diff != 0) {
                    return diff;
                }
            }
            return Integer.compare(left.length, right.length);
        };
    }

    /** 计算内容指纹（SHA-256 小写 hex）。空集合返回空串摘要。 */
    public static String fingerprint(Map<String, byte[]> files) {
        MessageDigest digest = newDigest();
        List<String> paths = new ArrayList<>();
        if (files != null) {
            for (String raw : files.keySet()) {
                String path = normalizePath(raw);
                if (!path.isEmpty() && !isIgnored(path)) {
                    paths.add(path);
                }
            }
        }
        paths.sort(utf8PathComparator());
        for (String path : paths) {
            byte[] bytes = findBytes(files, path);
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(bytes == null ? new byte[0] : bytes);
            digest.update((byte) 0);
        }
        return hex(digest.digest());
    }

    /** 按规范化路径取原始字节（兼容调用方 key 带反斜杠 / ./）。 */
    private static byte[] findBytes(Map<String, byte[]> files, String normalizedPath) {
        if (files.containsKey(normalizedPath)) {
            byte[] direct = files.get(normalizedPath);
            return direct == null ? new byte[0] : direct;
        }
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            if (normalizedPath.equals(normalizePath(entry.getKey()))) {
                byte[] value = entry.getValue();
                return value == null ? new byte[0] : value;
            }
        }
        return new byte[0];
    }

    /** 文本 UTF-8 的 SHA-256（与列表 / 技能正文哈希同口径）。 */
    public static String sha256Hex(String text) {
        return sha256Hex((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] bytes) {
        MessageDigest digest = newDigest();
        digest.update(bytes == null ? new byte[0] : bytes);
        return hex(digest.digest());
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 实现", e);
        }
    }

    private static String hex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
