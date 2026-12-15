package com.smartdock.shared.deployment.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import com.smartdock.shared.deployment.domain.bo.DeploymentModeBo;
import com.smartdock.shared.deployment.domain.vo.DeploymentVo;
import com.smartdock.shared.deployment.service.DeploymentService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 部署形态（Solo / Shared / Org）。登录即可读——前端按形态收放导航；改只有平台 owner / 超管可以。
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/smartdock/deployment")
public class DeploymentController extends BaseController {

    private final DeploymentService deploymentService;

    /** 当前部署形态 */
    @SaCheckLogin
    @GetMapping
    public R<DeploymentVo> current() {
        return R.ok(deploymentService.current(LoginHelper.getUserId()));
    }

    /** 修改部署形态（服务端再判一次 owner / 超管，并校验回退条件） */
    @SaCheckLogin
    @Log(title = "部署形态", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/mode")
    public R<DeploymentVo> changeMode(@Validated @RequestBody DeploymentModeBo bo) {
        return R.ok(deploymentService.changeMode(bo, LoginHelper.getUserId()));
    }
}
