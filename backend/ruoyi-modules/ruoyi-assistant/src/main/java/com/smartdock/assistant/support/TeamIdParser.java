package com.smartdock.assistant.support;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * forwardedProps.teamId 严格解析（专家团，2026-12-24）：照 {@link ExpertIdParser} 口径——
 * 只认正整数（正数字符串 / 整数类型 / 整数值浮点），空白串视同未携带；
 * 带了却解析不出由调用方判 400，不能静默按普通会话跑。
 */
public final class TeamIdParser {

    private static final Pattern POSITIVE_DIGITS = Pattern.compile("^[1-9]\\d{0,18}$");

    private TeamIdParser() {
    }

    /** 非空但解析不出正当 Long → true（调用方报 400）。 */
    public static boolean isInvalid(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof String s && s.trim().isEmpty()) {
            return false;
        }
        return parse(raw) == null;
    }

    /** null/空白/非法 → null；合法正整数 → Long。 */
    public static Long parse(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            String trimmed = s.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            if (!POSITIVE_DIGITS.matcher(trimmed).matches()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            long value = ((Number) raw).longValue();
            return value > 0 ? value : null;
        }
        if (raw instanceof Number n) {
            try {
                long value = new BigDecimal(n.toString()).longValueExact();
                return value > 0 ? value : null;
            } catch (NumberFormatException | ArithmeticException e) {
                return null;
            }
        }
        return null;
    }
}
