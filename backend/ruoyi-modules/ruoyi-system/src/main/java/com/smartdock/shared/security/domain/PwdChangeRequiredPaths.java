package com.smartdock.shared.security.domain;

import java.util.List;
import java.util.Set;

/**
 * 强制改密期间的放行清单（B5 §2.3）。
 *
 * <p>已登录但 {@code pwd_change_required='1'} 的用户，只能访问「离开系统 / 选择单位 / 认出自己 /
 * 改掉密码」这几类接口；其它一律拒绝。清单按「方法 + 路径」两条一起判，防止换个动词借道。</p>
 *
 * <p>静态资源与非 Controller 处理器不在这里判——拦截器先看 handler 类型，非接口请求直接放行。</p>
 *
 * @author smartdock
 */
public final class PwdChangeRequiredPaths {

    /** 只放 GET 的精确路径 */
    private static final Set<String> GET_EXEMPT = Set.of(
        "/auth/tenant/list",
        "/auth/tenant/listByLoginId",
        "/auth/code",
        "/resource/sms/code",
        "/resource/email/code",
        "/system/user/getInfo");

    /** 只放 POST 的精确路径 */
    private static final Set<String> POST_EXEMPT = Set.of(
        "/auth/login",
        "/auth/logout");

    /** 只放 PUT 的精确路径（改密本身） */
    private static final Set<String> PUT_EXEMPT = Set.of(
        "/system/user/profile/updatePwd");

    /** 整段放行的前缀（忘记密码 / 首启建号），不挑方法 */
    private static final List<String> ANY_METHOD_PREFIXES = List.of(
        "/auth/pwd-reset/",
        "/auth/bootstrap/");

    /** 前缀放行的精确根路径（上面两个前缀各自再放行无尾斜杠的形态） */
    private static final Set<String> ANY_METHOD_ROOTS = Set.of(
        "/auth/pwd-reset",
        "/auth/bootstrap");

    private PwdChangeRequiredPaths() {
    }

    /**
     * 这个请求是不是放行清单里的。
     *
     * @param method HTTP 方法（GET / POST / PUT ...）
     * @param path   去掉 contextPath 后的请求路径
     */
    public static boolean isExempt(String method, String path) {
        if (method == null || path == null) {
            return false;
        }
        if (ANY_METHOD_ROOTS.contains(path)) {
            return true;
        }
        for (String prefix : ANY_METHOD_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return switch (method) {
            case "GET" -> GET_EXEMPT.contains(path);
            case "POST" -> POST_EXEMPT.contains(path);
            case "PUT" -> PUT_EXEMPT.contains(path);
            default -> false;
        };
    }
}
