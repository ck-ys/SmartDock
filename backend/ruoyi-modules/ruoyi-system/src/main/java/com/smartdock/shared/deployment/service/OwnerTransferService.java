package com.smartdock.shared.deployment.service;

import com.smartdock.shared.deployment.domain.DeploymentModes;
import com.smartdock.shared.deployment.domain.SysDeployment;
import com.smartdock.shared.deployment.domain.bo.TransferOwnerBo;
import com.smartdock.shared.deployment.domain.vo.TransferOwnerVo;
import com.smartdock.shared.deployment.mapper.SysDeploymentMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.domain.SysUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 负责人转交（Q5-1）：锁部署行 + 版本 CAS 防并发双转，同步角色与会话失效。
 *
 * <p>角色口径：新 owner（非账号 1）确保有全局 {@code platform_admin} 角色绑定；旧 owner（非账号 1）
 * 移除 {@code platform_admin} / {@code superadmin} 绑定并补保底 {@code member}；账号 1 是系统保护超管
 * （平台管理员判据只认用户 ID=1），既不降权也不给它重复绑角色，统一跳过角色变更。</p>
 *
 * <p>锁顺序与 {@link DeploymentService#changeMode} 一致：先拿形态锁，再 {@code selectRowForUpdate}
 * 锁住 sys_deployment 单行，随后按版本 CAS 更新 owner_user_id 与 version。</p>
 *
 * @author smartdock
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class OwnerTransferService {

    private static final String DEFAULT_USER_TYPE = "sys_user";

    private final DeploymentService deploymentService;
    private final SysDeploymentMapper deploymentMapper;
    private final OwnerSessionKicker sessionKicker;

    /**
     * 执行负责人转交。
     *
     * @param bo          转交入参（目标账号、期望版本、确认账号名）
     * @param operatorId  当前登录人 ID
     * @param operatorTenantId 当前登录租户（目标账号必须同租户）
     * @return 转交结果（含旧/新 owner 与部署形态，供审计）
     */
    @Transactional(rollbackFor = Exception.class)
    public TransferOwnerVo transferOwner(TransferOwnerBo bo, Long operatorId, String operatorTenantId) {
        if (operatorId == null) {
            throw new ServiceException("请先登录后再转交负责人");
        }
        if (bo == null || bo.getTargetUserId() == null) {
            throw new ServiceException("请选择要转交的目标账号");
        }
        if (StringUtils.isBlank(operatorTenantId)) {
            throw new ServiceException("无法确定当前单位，请重新登录后重试");
        }
        if (StringUtils.isBlank(bo.getConfirmUserName())) {
            throw new ServiceException("请输入目标登录账号以确认转交");
        }

        // 与 changeMode 同序：先拿形态锁，再锁 sys_deployment 单行
        deploymentService.lockMode();
        SysDeployment row = deploymentMapper.selectRowForUpdate();
        if (row == null) {
            throw new ServiceException("部署形态还没初始化，请先完成首次设置");
        }
        Long currentVersion = row.getVersion() == null ? 0L : row.getVersion();
        assertOperatorAllowed(operatorId, row);
        if (bo.getExpectedVersion() != null && !bo.getExpectedVersion().equals(currentVersion)) {
            throw new ServiceException("部署配置刚被别人改过，请刷新页面后重试");
        }

        Long targetUserId = bo.getTargetUserId();
        Long oldOwnerUserId = row.getOwnerUserId();
        if (targetUserId.equals(operatorId)) {
            throw new ServiceException("不能把负责人转交给自己");
        }
        if (targetUserId.equals(oldOwnerUserId)) {
            throw new ServiceException("该账号已经是当前负责人");
        }

        SysUser target = deploymentMapper.selectUserForTransfer(targetUserId);
        if (target == null || !"0".equals(target.getDelFlag())
            || !operatorTenantId.equals(target.getTenantId())) {
            // 不存在 / 已删除 / 跨租户统一同一句话，不泄露它租户账号是否存在
            throw new ServiceException("目标账号不存在或不属于当前单位");
        }
        if (!"0".equals(target.getStatus())) {
            throw new ServiceException("目标账号已停用，不能转交负责人");
        }
        if (!bo.getConfirmUserName().trim().equals(target.getUserName())) {
            throw new ServiceException("确认的账号与目标账号不一致，请输入目标登录账号后重试");
        }

        SysUser oldOwner = oldOwnerUserId == null ? null : deploymentMapper.selectUserForTransfer(oldOwnerUserId);

        int updated = deploymentMapper.transferOwner(targetUserId, currentVersion, operatorId);
        if (updated != 1) {
            throw new ServiceException("负责人刚被别人转交，请刷新页面后重试");
        }

        // 旧 owner 不再保留平台管理能力：移除 platform_admin / superadmin，并补 member 防止无角色
        if (oldOwnerUserId != null && !SystemConstants.SUPER_ADMIN_ID.equals(oldOwnerUserId)) {
            deploymentMapper.deletePlatformAdminBindings(oldOwnerUserId);
            String oldTenantId = oldOwner != null && StringUtils.isNotBlank(oldOwner.getTenantId())
                ? oldOwner.getTenantId() : operatorTenantId;
            ensureMemberBinding(oldOwnerUserId, oldTenantId);
        }
        // 新 owner（非账号 1）显式绑定平台管理员角色，按角色路径也能拿到平台能力
        if (!SystemConstants.SUPER_ADMIN_ID.equals(targetUserId)) {
            grantPlatformAdminRole(targetUserId);
        }

        TransferOwnerVo vo = new TransferOwnerVo();
        vo.setOldOwnerUserId(oldOwnerUserId);
        vo.setNewOwnerUserId(targetUserId);
        vo.setOldOwnerUserName(oldOwner == null ? null : oldOwner.getUserName());
        vo.setNewOwnerUserName(target.getUserName());
        vo.setMode(row.getMode());
        vo.setVersion(currentVersion + 1);

        // 事务提交后踢掉旧 / 新负责人会话，重新登录按新 owner 与角色重新下发权限
        List<String> loginIds = new ArrayList<>(2);
        if (oldOwnerUserId != null) {
            loginIds.add(loginIdOf(oldOwnerUserId, oldOwner));
        }
        loginIds.add(loginIdOf(targetUserId, target));
        sessionKicker.scheduleKickout(loginIds);
        return vo;
    }

    /** 当前负责人、平台超管或 Org 形态的 platform_admin 角色持有人才能转交 */
    private void assertOperatorAllowed(Long operatorId, SysDeployment row) {
        if (LoginHelper.isSuperAdmin(operatorId)) {
            return;
        }
        if (operatorId.equals(row.getOwnerUserId())) {
            return;
        }
        if (DeploymentModes.ORG.equals(row.getMode())) {
            List<String> roleKeys = deploymentMapper.selectRoleKeys(operatorId);
            if (roleKeys != null && roleKeys.contains(DeploymentModes.PLATFORM_ADMIN_ROLE)) {
                return;
            }
        }
        throw new ServiceException("只有当前负责人、平台超管或平台管理员能转交负责人");
    }

    private void grantPlatformAdminRole(Long userId) {
        Long roleId = deploymentMapper.selectRoleIdByKeyAndTenant(
            TenantConstants.DEFAULT_TENANT_ID, DeploymentModes.PLATFORM_ADMIN_ROLE);
        if (roleId == null) {
            throw new ServiceException("缺少平台管理员角色配置，无法转交负责人");
        }
        deploymentMapper.grantRoleIfAbsent(userId, roleId);
    }

    private void ensureMemberBinding(Long userId, String tenantId) {
        Long roleId = deploymentMapper.selectRoleIdByKeyAndTenant(tenantId, DeploymentModes.MEMBER_ROLE);
        if (roleId == null && !TenantConstants.DEFAULT_TENANT_ID.equals(tenantId)) {
            roleId = deploymentMapper.selectRoleIdByKeyAndTenant(
                TenantConstants.DEFAULT_TENANT_ID, DeploymentModes.MEMBER_ROLE);
        }
        if (roleId == null) {
            log.warn("[OwnerTransfer] member role not found for tenant={}, old owner {} left without member binding",
                tenantId, userId);
            return;
        }
        deploymentMapper.grantRoleIfAbsent(userId, roleId);
    }

    private static String loginIdOf(Long userId, SysUser user) {
        String userType = user == null || StringUtils.isBlank(user.getUserType())
            ? DEFAULT_USER_TYPE : user.getUserType();
        return userType + ":" + userId;
    }
}
