package com.smartdock.assistant.support;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysUserService;
import org.springframework.stereotype.Component;

/**
 * 额度管理目标成员校验：Manages 操作的目标 userId 必须属于当前生效租户，
 * 防跨租户 userId 越权改额度/无限档。Controller 经本适配器调用，避免直接依赖底座 Service（LayeringTest）。
 */
@Component
@RequiredArgsConstructor
public class AssistantTenantMemberGuard {

    private final ISysUserService userService;

    public void requireTenantMember(String tenantId, Long userId) {
        if (userId == null) {
            throw new ServiceException("请指定成员", 400);
        }
        SysUserVo member = userService.selectUserById(userId);
        if (member == null || !tenantId.equals(member.getTenantId())) {
            throw new ServiceException("成员不存在或不属于当前单位", 400);
        }
    }
}
