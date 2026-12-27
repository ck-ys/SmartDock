package com.smartdock.shared.demo.domain.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 一键进演示账号的入参（演示模式板 Q1-1，2026-12-24 回执）：只有客户端 id。
 *
 * <p>故意不收用户名、密码、验证码——演示账号由服务端按配置自己认（见 {@code DemoLoginService}），
 * 调用方没有任何办法指定别的账号。</p>
 *
 * @author smartdock
 */
@Data
public class DemoLoginBo {

    /** 客户端 id（与普通登录同一个 pc 客户端） */
    @NotBlank(message = "客户端不能为空")
    private String clientId;
}
