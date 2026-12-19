package com.smartdock.shared.bootstrap.domain.bo;

import lombok.Data;

/**
 * 首启建 owner 的入参（B5 §3）：初始化口令 + 第一个负责人的账号 / 密码。
 *
 * <p>参数校验放在 Service：口令没配 / 不对要先于参数错误返回 503 / 401，
 * 用 Bean Validation 会在进 Service 之前就被全局处理器拦掉，顺序不对。</p>
 *
 * @author smartdock
 */
@Data
public class BootstrapBo {

    /** 运维在 smartdock.bootstrap.token（或环境变量 SMARTDOCK_BOOTSTRAP_TOKEN）里配的初始化口令 */
    private String token;

    /** 负责人账号（2–30 位） */
    private String username;

    /** 负责人初始密码（8–30 位，首次登录会被强制改掉） */
    private String password;
}
