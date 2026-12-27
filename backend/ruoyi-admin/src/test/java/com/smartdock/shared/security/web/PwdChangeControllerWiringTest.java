package com.smartdock.shared.security.web;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.crypto.digest.BCrypt;
import com.smartdock.shared.deployment.service.OwnerTransferService;
import com.smartdock.shared.demo.service.DemoAccountService;
import com.smartdock.shared.invite.service.UserInviteService;
import com.smartdock.shared.security.domain.DefaultPasswordDetector;
import com.smartdock.shared.security.service.PwdChangeFlagService;
import com.smartdock.shared.ui.service.ThemePaletteService;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.system.controller.system.SysProfileController;
import org.dromara.system.controller.system.SysUserController;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.domain.bo.SysUserPasswordBo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysDeptService;
import org.dromara.system.service.ISysOssService;
import org.dromara.system.service.ISysPostService;
import org.dromara.system.service.ISysRoleService;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 改密两扇门的接线（B5 §2.2 / §2.4）：自己改密成功清标记、管理员重置成功置标记。
 *
 * <p>只证明「控制器在成功后确实调了标记读写口」；SQL 的写入细节由
 * {@link com.smartdock.shared.security.service.PwdChangeFlagServiceTest} 钉住。</p>
 *
 * @author smartdock
 */
@Tag("local")
class PwdChangeControllerWiringTest {

    private static final long USER_ID = 7L;

    private final ISysUserService userService = mock(ISysUserService.class);
    private final ISysRoleService roleService = mock(ISysRoleService.class);
    private final ISysPostService postService = mock(ISysPostService.class);
    private final ISysDeptService deptService = mock(ISysDeptService.class);
    private final ISysTenantService tenantService = mock(ISysTenantService.class);
    private final ISysOssService ossService = mock(ISysOssService.class);
    private final ThemePaletteService themePaletteService = mock(ThemePaletteService.class);
    private final PwdChangeFlagService flagService = mock(PwdChangeFlagService.class);

    @Test
    void 自己改密成功后清零标记() {
        SysUserVo user = new SysUserVo();
        user.setUserId(USER_ID);
        user.setPassword(BCrypt.hashpw("old-pass-123"));
        when(userService.selectUserById(USER_ID)).thenReturn(user);
        when(userService.resetUserPwd(eq(USER_ID), anyString())).thenReturn(1);

        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(USER_ID);
        loginUser.setUserType("00");

        SysUserPasswordBo bo = new SysUserPasswordBo();
        bo.setOldPassword("old-pass-123");
        bo.setNewPassword("new-pass-123");

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER_ID);
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);

            SysProfileController controller = new SysProfileController(
                userService, ossService, deptService, flagService,
                mock(com.smartdock.shared.demo.service.DemoLoginGuard.class));
            R<Void> response = controller.updatePwd(bo);

            assertEquals(200, response.getCode());
        }
        verify(flagService).clear(USER_ID);
    }

    @Test
    void 管理员重置后置强制改密标记() {
        SysUserBo bo = new SysUserBo();
        bo.setUserId(USER_ID);
        bo.setPassword("reset-pass-123");
        when(userService.resetUserPwd(eq(USER_ID), anyString())).thenReturn(1);

        SysUserVo target = new SysUserVo();
        target.setUserId(USER_ID);
        target.setUserType("00");
        when(userService.selectUserById(USER_ID)).thenReturn(target);

        SysUserController controller = new SysUserController(
            userService, roleService, postService, deptService, tenantService,
            themePaletteService, flagService, new DefaultPasswordDetector(),
            mock(UserInviteService.class), mock(OwnerTransferService.class), mock(DemoAccountService.class));

        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            R<Void> response = controller.resetPwd(bo);

            assertEquals(200, response.getCode());
        }
        verify(flagService).mark(USER_ID);
    }
}
