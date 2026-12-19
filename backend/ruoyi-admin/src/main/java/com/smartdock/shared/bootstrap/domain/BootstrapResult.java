package com.smartdock.shared.bootstrap.domain;

/**
 * 首启建 owner 的结果（B5 §3）：业务失败也是 HTTP 200，状态在 body 的 code 里。
 *
 * @param code    200 成功 / 401 口令不对 / 409 已经有负责人 / 503 没配口令
 * @param message 给人看的一句话
 * @author smartdock
 */
public record BootstrapResult(int code, String message) {

    public static final int OK = 200;
    public static final int UNAUTHORIZED = 401;
    public static final int CONFLICT = 409;
    public static final int UNAVAILABLE = 503;

    public static BootstrapResult success() {
        return new BootstrapResult(OK, "负责人已创建，请登录");
    }

    public static BootstrapResult unavailable() {
        return new BootstrapResult(UNAVAILABLE, "还没配置初始化口令（smartdock.bootstrap.token / SMARTDOCK_BOOTSTRAP_TOKEN）");
    }

    public static BootstrapResult unauthorized() {
        return new BootstrapResult(UNAUTHORIZED, "初始化口令不对");
    }

    public static BootstrapResult conflict() {
        return new BootstrapResult(CONFLICT, "已经有负责人了，不再需要首启建号");
    }

    public boolean ok() {
        return code == OK;
    }
}
