package com.smartdock.shared.demo.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.domain.vo.SysConfigVo;
import org.dromara.system.service.ISysConfigService;
import com.smartdock.shared.demo.service.DemoAccountService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 「系统设置」页里的演示模式开关（简化板 v2.0 Q1 用户回执微调：开关放系统设置里，2026-12-25）。
 *
 * <p>底层只改默认租户（000000）下 {@code sys_config} 的 {@code demo.enabled} 一行（与
 * {@link DemoAccountService#isEnabled()} 读的是同一行，避免超管切租户后读写别的租户造成假成功）：
 * 改完走 {@code ISysConfigService} 缓存刷新立即生效，不重启后端。
 * 开关本身受 {@code system:config:edit} 权限保护（普通演示成员调必 403）。</p>
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/demo/mode")
public class DemoSwitchController {

    private final ISysConfigService configService;

    public record SwitchVo(boolean enabled) {
    }

    @Data
    public static class SwitchBo {
        @NotNull(message = "开关值不能为空")
        private Boolean enabled;
    }

    @SaCheckPermission("system:config:edit")
    @GetMapping("/switch")
    public R<SwitchVo> read() {
        return R.ok(new SwitchVo(isConfigEnabled()));
    }

    @SaCheckPermission("system:config:edit")
    @Log(title = "演示模式开关", businessType = BusinessType.UPDATE)
    @PutMapping("/switch")
    public R<SwitchVo> update(@Validated @RequestBody SwitchBo body) {
        boolean on = Boolean.TRUE.equals(body.getEnabled());
        DemoAccountService.callInTenantPreserving(TenantConstants.DEFAULT_TENANT_ID, () -> {
            SysConfigBo query = new SysConfigBo();
            query.setConfigKey(DemoAccountService.CONFIG_KEY_ENABLED);
            List<SysConfigVo> rows = configService.selectConfigList(query).stream()
                .filter(r -> DemoAccountService.CONFIG_KEY_ENABLED.equals(r.getConfigKey()))
                .toList();

            SysConfigBo bo = new SysConfigBo();
            bo.setConfigName("演示模式开关");
            bo.setConfigKey(DemoAccountService.CONFIG_KEY_ENABLED);
            bo.setConfigValue(on ? "true" : "false");
            bo.setConfigType("N");
            bo.setRemark("演示模式总开关：true 开（登录页显示进入演示横条），false 关（隐藏入口、拒绝演示登录）");
            if (rows.isEmpty()) {
                configService.insertConfig(bo);
            } else {
                bo.setConfigId(rows.get(0).getConfigId());
                configService.updateConfig(bo);
            }
            return null;
        });
        return R.ok(on ? "演示模式已开启" : "演示模式已关闭", new SwitchVo(on));
    }

    private boolean isConfigEnabled() {
        String raw = DemoAccountService.callInTenantPreserving(TenantConstants.DEFAULT_TENANT_ID,
            () -> configService.selectConfigByKey(DemoAccountService.CONFIG_KEY_ENABLED));
        return DemoAccountService.parseSwitchValue(raw);
    }
}
