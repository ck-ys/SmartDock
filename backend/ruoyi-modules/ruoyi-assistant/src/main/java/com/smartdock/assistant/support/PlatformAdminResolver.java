package com.smartdock.assistant.support;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.service.PermissionService;
import org.springframework.stereotype.Component;

/**
 * 平台管理员判据（账号 1 或部署 owner），助手模块的统一入口。
 *
 * <p>控制器只依赖本模块组件，不直接注入 common 的 {@link PermissionService}——
 * 后者会被分层门禁记为「Controller 借别的模块的 Service」。</p>
 */
@Component
@RequiredArgsConstructor
public class PlatformAdminResolver {

    private final PermissionService permissionService;

    public boolean isPlatformAdmin(Long userId) {
        return permissionService.isPlatformAdmin(userId);
    }
}
