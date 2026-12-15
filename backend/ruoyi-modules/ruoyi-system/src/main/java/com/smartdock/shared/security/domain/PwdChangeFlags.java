package com.smartdock.shared.security.domain;

/**
 * 强制改密标记的库值与入参布尔之间的唯一换算（B5 §2）。
 *
 * <p>库值只有 {@code '1'}（必须先改密码）与 {@code '0'}（正常）。新增用户接口的
 * {@code pwdChangeRequired} 是可选布尔：不传按 {@code '0'}——演示种子脚本会用它建账号后直接登录，
 * 默认要求改密会把它们全挡住。</p>
 *
 * @author smartdock
 */
public final class PwdChangeFlags {

    /** 必须先改密码 */
    public static final String REQUIRED = "1";

    /** 正常（不强制） */
    public static final String NOT_REQUIRED = "0";

    private PwdChangeFlags() {
    }

    /** 入参布尔转库值：只有明确传 true 才置一。 */
    public static String of(Boolean required) {
        return Boolean.TRUE.equals(required) ? REQUIRED : NOT_REQUIRED;
    }

    /** 库值是否表示「必须先改密码」；库值只认字符串 '1'。 */
    public static boolean isRequired(String flag) {
        return REQUIRED.equals(flag);
    }
}
