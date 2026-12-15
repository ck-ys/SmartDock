package com.smartdock.shared.module.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.utils.ServletUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import com.smartdock.shared.module.domain.vo.ModuleAuditVo;
import com.smartdock.shared.module.service.ModuleSwitchService;
import com.smartdock.shared.module.service.ModuleSwitchService.Operator;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 业务模块开关的审计流水。
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/smartdock/module")
public class ModuleAuditController extends BaseController {

    private final ModuleSwitchService switchService;

    /** 审计流水，可按模块筛 */
    @SaCheckPermission("smartdock:module:edit")
    @GetMapping("/audit")
    public TableDataInfo<ModuleAuditVo> audit(@RequestParam(required = false) String moduleKey, PageQuery pageQuery) {
        return switchService.audit(
            new Operator(LoginHelper.getUserId(), TenantHelper.getTenantId(), ServletUtils.getClientIP()), moduleKey, pageQuery);
    }
}
