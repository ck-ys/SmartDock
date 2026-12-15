package com.smartdock.shared.module.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.utils.ServletUtils;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import com.smartdock.shared.module.domain.bo.ModulePresetBo;
import com.smartdock.shared.module.domain.bo.ModuleRestoreBo;
import com.smartdock.shared.module.domain.bo.ModuleSwitchBo;
import com.smartdock.shared.module.domain.vo.ModuleCatalogVo;
import com.smartdock.shared.module.domain.vo.ModuleSwitchResultVo;
import com.smartdock.shared.module.service.ModuleCatalogService;
import com.smartdock.shared.module.service.ModuleSwitchService;
import com.smartdock.shared.module.service.ModuleSwitchService.Operator;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 业务模块开关。目录所有登录用户可看；改开关要 smartdock:module:edit 权限点，服务端再判一次 owner / 平台管理员。
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/smartdock/module")
public class ModuleController extends BaseController {

    private final ModuleCatalogService catalogService;
    private final ModuleSwitchService switchService;

    /** 模块目录：五个模块的状态 + 当前登录者能不能改 + 可用的恢复点 */
    @SaCheckLogin
    @GetMapping("/list")
    public R<ModuleCatalogVo> list() {
        return R.ok(catalogService.catalog(LoginHelper.getUserId(), TenantHelper.getTenantId(),
            StpUtil.hasPermission("smartdock:module:edit")));
    }

    /** 单个模块打开 / 关闭；依赖不满足时按 cascade 决定连带处理还是拒绝 */
    @SaCheckPermission("smartdock:module:edit")
    @Log(title = "业务模块开关", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/switch")
    public R<ModuleSwitchResultVo> switchModule(@Validated @RequestBody ModuleSwitchBo bo) {
        return R.ok(switchService.switchModule(bo, operator()));
    }

    /** 套用组合：MINIMAL / CLOSE_ALL */
    @SaCheckPermission("smartdock:module:edit")
    @Log(title = "业务模块开关", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/preset")
    public R<ModuleSwitchResultVo> applyPreset(@Validated @RequestBody ModulePresetBo bo) {
        return R.ok(switchService.applyPreset(bo, operator()));
    }

    /** 恢复到最近一次「全部关闭」之前的那组 */
    @SaCheckPermission("smartdock:module:edit")
    @Log(title = "业务模块开关", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/restore-last")
    public R<ModuleSwitchResultVo> restoreLast(@Validated @RequestBody ModuleRestoreBo bo) {
        return R.ok(switchService.restoreLast(bo, operator()));
    }

    private static Operator operator() {
        return new Operator(LoginHelper.getUserId(), TenantHelper.getTenantId(), ServletUtils.getClientIP());
    }
}
