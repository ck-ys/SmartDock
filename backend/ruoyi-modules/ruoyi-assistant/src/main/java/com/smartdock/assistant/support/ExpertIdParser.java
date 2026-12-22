package com.smartdock.assistant.support;

import java.math.BigDecimal;

/**
 * forwardedProps / REST body 中 expertId 的解析（专家模式一期）。
 *
 * <p>只认正整数：正整数字符串，或数值上等于整数的数（整数类型，以及 88.0 / 88.00 这类整数值的浮点写法）；
 * null / 空白 = 未携带。带了却解析不出（非数字 / 非正 / 带小数部分的数 / 其它类型）
 * 必须明确 400（{@link #isInvalid}）——界面显示「已选专家」而会话按普通会话跑，是最难被发现的一种错；
 * 2026-12-22 收紧：原先按未携带处理并 warn。</p>
 */
public final class ExpertIdParser {

    private ExpertIdParser() {
    }

    /** 带了 expertId 但解析不出合法正整数（空白串视同未携带，不算非法）。 */
    public static boolean isInvalid(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof String s && s.trim().isEmpty()) {
            return false;
        }
        return parse(raw) == null;
    }

    /** 只认正整数（整数值的浮点写法也算）；空 / 非法 / 非正 / 带小数部分的数一律 null。 */
    public static Long parse(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            String trimmed = s.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                long v = Long.parseLong(trimmed);
                return v > 0 ? v : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            long v = ((Number) raw).longValue();
            return v > 0 ? v : null;
        }
        if (raw instanceof Number n) {
            try {
                long v = new BigDecimal(n.toString()).longValueExact();
                return v > 0 ? v : null;
            } catch (ArithmeticException | NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
