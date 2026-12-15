package org.dromara.common.core.service;

import java.util.Set;

/**
 * 用户权限处理
 *
 * @author Lion Li
 */
public interface PermissionService {

    /**
     * 获取角色数据权限
     *
     * @param userId  用户id
     * @return 角色权限信息
     */
    Set<String> getRolePermission(Long userId);

    /**
     * 获取菜单数据权限
     *
     * @param userId  用户id
     * @return 菜单权限信息
     */
    Set<String> getMenuPermission(Long userId);

    /**
     * 是否为平台管理员（账号 1 或部署 owner）。
     *
     * <p>与菜单 / 角色下发使用同一判据：部署 owner 在 Solo / Shared 下自动按平台管理员处理，
     * 后端各业务模块的「平台级写权限」都应问这一句，不要各自只查 {@code LoginHelper.isSuperAdmin()}。</p>
     *
     * @param userId 用户id
     * @return 平台管理员为 true
     */
    boolean isPlatformAdmin(Long userId);

}
