package com.smartdock.market.support;

/**
 * 扩展市场版本工具（平台转向 B6，2026-12-14）：semver 比较 + 兼容判定 + 人话原因。
 *
 * <p>口径写死：三段数字版本（major.minor.patch），缺段按 0 补；非数字段按 0 处理，
 * 不抛异常——清单里写坏版本号不能把整个目录页搞挂。比较逐段比大小，段数不足补 0，
 * 所以 1.12.0 &gt; 1.9.9、1.0 &lt;&gt; 1.0.0 相等。</p>
 *
 * <p>纯函数无状态，单测见 MarketVersionsTest。</p>
 *
 * @author smartdock
 */
public final class MarketVersions {

    private MarketVersions() {
    }

    /**
     * 比较两个版本：a &gt; b 返回正数，相等返回 0，a &lt; b 返回负数。
     * 解析不出的版本按 0.0.0 处理（两边都解析不出 = 相等）。
     */
    public static int compare(String a, String b) {
        long[] pa = parse(a);
        long[] pb = parse(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) {
                return pa[i] < pb[i] ? -1 : 1;
            }
        }
        return 0;
    }

    /** 当前应用版本是否满足扩展的最低版本要求 */
    public static boolean isCompatible(String appVersion, String minAppVersion) {
        if (minAppVersion == null || minAppVersion.isBlank()) {
            return true;
        }
        return compare(appVersion, minAppVersion) >= 0;
    }

    /** 不兼容时的人话原因；兼容时返回 null */
    public static String incompatibleReason(String appVersion, String minAppVersion) {
        if (isCompatible(appVersion, minAppVersion)) {
            return null;
        }
        String min = minAppVersion == null || minAppVersion.isBlank() ? "?" : minAppVersion;
        return "需要 SmartDock " + min + " 及以上，当前 " + (appVersion == null || appVersion.isBlank() ? "未知" : appVersion);
    }

    /** 「1.12.0」→ [1,12,0]；解析不出任何数字段 = [0,0,0] */
    private static long[] parse(String version) {
        long[] out = {0L, 0L, 0L};
        if (version == null) {
            return out;
        }
        String v = version.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1);
        }
        String[] parts = v.split("\\.");
        for (int i = 0; i < Math.min(parts.length, 3); i++) {
            String p = parts[i];
            StringBuilder digits = new StringBuilder();
            for (int k = 0; k < p.length() && Character.isDigit(p.charAt(k)); k++) {
                digits.append(p.charAt(k));
            }
            if (digits.isEmpty()) {
                continue;
            }
            try {
                out[i] = Long.parseLong(digits.toString());
            } catch (NumberFormatException tooLong) {
                out[i] = Long.MAX_VALUE;
            }
        }
        return out;
    }
}
