package com.smartdock.shared.bootstrap.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import com.smartdock.shared.bootstrap.domain.BootstrapResult;
import com.smartdock.shared.bootstrap.domain.bo.BootstrapBo;
import com.smartdock.shared.bootstrap.domain.vo.BootstrapStatusVo;
import com.smartdock.shared.bootstrap.service.BootstrapService;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.ratelimiter.annotation.RateLimiter;
import org.dromara.common.ratelimiter.enums.LimitType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 首启建 owner 的匿名入口（B5 §3）：空库第一个账号。
 *
 * <p>匿名可达由 {@link SaIgnore} 放行；真正的门是环境变量里的初始化口令（长度 ≥ 16，常量时间比对）。
 * 业务失败也是 HTTP 200，前端按 body.code 分流：401 口令不对 / 409 已经有负责人 / 503 没配口令。</p>
 *
 * @author smartdock
 */
@SaIgnore
@RequiredArgsConstructor
@RestController
@RequestMapping("/auth/bootstrap")
public class BootstrapController {

    private final BootstrapService bootstrapService;

    /** 首启状态：needed / configured；没配口令不是错误 */
    @RateLimiter(time = 60, count = 20, limitType = LimitType.IP)
    @GetMapping("/status")
    public R<BootstrapStatusVo> status() {
        return R.ok(bootstrapService.status());
    }

    /** 创建第一个负责人 */
    @RateLimiter(time = 60, count = 10, limitType = LimitType.IP)
    @PostMapping
    public R<Void> bootstrap(@RequestBody BootstrapBo bo) {
        BootstrapResult result = bootstrapService.bootstrap(bo);
        return result.ok() ? R.ok(result.message()) : R.fail(result.code(), result.message());
    }
}
