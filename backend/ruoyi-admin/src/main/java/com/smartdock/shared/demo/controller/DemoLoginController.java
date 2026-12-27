package com.smartdock.shared.demo.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import com.smartdock.shared.demo.domain.bo.DemoLoginBo;
import com.smartdock.shared.demo.domain.vo.DemoConfigVo;
import com.smartdock.shared.demo.service.DemoLoginService;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.ratelimiter.annotation.RateLimiter;
import org.dromara.common.ratelimiter.enums.LimitType;
import org.dromara.web.domain.vo.LoginVo;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 演示模式（演示模式板 Q1-1 / Q8-1，2026-12-24 回执）：登录页的一键进演示账号。
 *
 * <p>匿名可达由 {@link SaIgnore} 放行；真正的门在 {@code DemoLoginService}（按配置认账号 + 五道校验）
 * 与两个方法上的按 IP 限流。业务失败也是 HTTP 200 + body.code，前端按 code 分流。</p>
 *
 * @author smartdock
 */
@SaIgnore
@RequiredArgsConstructor
@RestController
@RequestMapping("/auth/demo")
public class DemoLoginController {

    private final DemoLoginService demoLoginService;

    /**
     * 登录页用：演示模式开没开、演示账号登录名（开关关着时只有 enabled=false，永不下发密码）。
     * 每次打开登录页都会调一次，同一出口 IP（会议 / 办公室网络）一分钟里几十上百人打开是正常的——
     * 上限给到 300：只挡脚本刷，不挡真人（2026-12-25 真机取证：60 次时连开三十来次登录页就报「访问过于频繁」）
     */
    @RateLimiter(time = 60, count = 300, limitType = LimitType.IP)
    @GetMapping("/config")
    public R<DemoConfigVo> config() {
        return R.ok(demoLoginService.config());
    }

    /** 一键进演示账号：入参只有客户端 id，账号由服务端按配置认 */
    @RateLimiter(time = 60, count = 10, limitType = LimitType.IP)
    @PostMapping("/login")
    public R<LoginVo> login(@Validated @RequestBody DemoLoginBo bo) {
        return R.ok(demoLoginService.login(bo));
    }
}
