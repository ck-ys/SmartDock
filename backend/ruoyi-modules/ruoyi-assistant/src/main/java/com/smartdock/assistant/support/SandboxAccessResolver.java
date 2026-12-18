package com.smartdock.assistant.support;

import com.smartdock.shared.deployment.service.DeploymentService;
import lombok.RequiredArgsConstructor;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.stereotype.Component;

/**
 * Q17 沙箱运维接口角色×部署形态门卫（后端强制，不依赖前端隐藏按钮）：
 * <ul>
 *   <li>平台超管（账号 1）：可读可写；</li>
 *   <li>Org 形态平台管理员：可读可写；</li>
 *   <li>Solo / Shared 形态部署 owner：只读（状态与实时指标），不可改平台级参数；</li>
 *   <li>租户管理员（非 owner）与普通成员：不可见不可操作（403）。</li>
 * </ul>
 * 部署形态读取异常按拒绝（fail-closed）处理。
 */
@Component
@RequiredArgsConstructor
public class SandboxAccessResolver {

    private final PlatformAdminResolver platformAdminResolver;
    private final DeploymentService deploymentService;

    public record Access(boolean canRead, boolean canWrite, String reason) {
    }

    public Access resolve(Long userId) {
        if (userId == null) {
            return new Access(false, false, "未登录");
        }
        if (LoginHelper.isSuperAdmin(userId)) {
            return new Access(true, true, "平台超管");
        }
        try {
            boolean ownerOnlyMode = deploymentService.isOwnerOnlyMode();
            if (ownerOnlyMode) {
                if (deploymentService.isOwner(userId)) {
                    return new Access(true, false, "部署 owner 只读");
                }
                return new Access(false, false, "仅部署 owner 可查看沙箱状态与指标");
            }
            if (platformAdminResolver.isPlatformAdmin(userId)) {
                return new Access(true, true, "平台管理员");
            }
            return new Access(false, false, "仅平台管理员或部署 owner 可访问");
        } catch (Exception e) {
            return new Access(false, false, "部署形态读取失败，暂不可访问");
        }
    }

    public boolean canRead(Long userId) {
        return resolve(userId).canRead();
    }

    public boolean canWrite(Long userId) {
        return resolve(userId).canWrite();
    }
}
