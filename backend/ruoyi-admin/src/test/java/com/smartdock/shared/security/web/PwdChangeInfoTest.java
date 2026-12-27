package com.smartdock.shared.security.web;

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
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.controller.system.SysUserController;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.domain.vo.UserInfoVo;
import org.dromara.system.service.ISysDeptService;
import org.dromara.system.service.ISysPostService;
import org.dromara.system.service.ISysRoleService;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * getInfo 下发的两个布尔（B5 §2.2）：
 * {@code pwdChangeRequired} = 库里的强制改密标记；{@code defaultPwdPrompt} = 密码还是仓里出厂的默认哈希。
 *
 * <p>两者独立：首启 owner 既被强制改密、又还在用初始密码时两个都是 true；
 * 老库升级的演示账号只软提示（pwd=false / prompt=true）；改过密码的普通账号两个都是 false。</p>
 *
 * <p>变异验证（2026-12-14）：把 getInfo 里 setPwdChangeRequired 那行删掉 → 四种组合的对应断言变红；
 * 把 defaultPwdPrompt 改成恒 false → 出厂哈希的两条用例变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class PwdChangeInfoTest {

    private static final long USER_ID = 7L;
    private static final String DEFAULT_HASH = DefaultPasswordDetector.FACTORY_PASSWORD_HASH;
    private static final String CHANGED_HASH = BCrypt.hashpw("changed-password-42");

    private final ISysUserService userService = mock(ISysUserService.class);
    private final ISysRoleService roleService = mock(ISysRoleService.class);
    private final ISysPostService postService = mock(ISysPostService.class);
    private final ISysDeptService deptService = mock(ISysDeptService.class);
    private final ISysTenantService tenantService = mock(ISysTenantService.class);
    private final ThemePaletteService themePaletteService = mock(ThemePaletteService.class);

    private final SysUserController controller = new SysUserController(
        userService, roleService, postService, deptService, tenantService,
        themePaletteService, mock(PwdChangeFlagService.class), new DefaultPasswordDetector(),
        mock(UserInviteService.class), mock(OwnerTransferService.class), mock(DemoAccountService.class));

    @Test
    void getInfo下发两个布尔_四种组合() {
        when(userService.selectUserThemePalette(USER_ID)).thenReturn(null);
        when(themePaletteService.tenantDefault()).thenReturn(null);

        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(USER_ID);
        loginUser.setUserType("00");
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            tenant.when(TenantHelper::isEnable).thenReturn(false);

            assertFlags("1", DEFAULT_HASH, true, true, "首启 owner：既要改密、又是初始密码");
            assertFlags("1", CHANGED_HASH, true, false, "管理员刚重置过：要改密，但密码已不是出厂值");
            assertFlags("0", DEFAULT_HASH, false, true, "老库演示账号：只软提示");
            assertFlags("0", CHANGED_HASH, false, false, "普通已改密账号：两个都不出现");
            assertFlags(null, CHANGED_HASH, false, false, "旧库标记为空：不能当 1 处理，只按放行");
        }
    }

    private void assertFlags(String dbFlag, String passwordHash,
                             boolean expectedRequired, boolean expectedPrompt, String scene) {
        SysUserVo user = new SysUserVo();
        user.setUserId(USER_ID);
        user.setUserName("member");
        user.setPwdChangeRequired(dbFlag);
        user.setPassword(passwordHash);
        when(userService.selectUserById(USER_ID)).thenReturn(user);

        R<UserInfoVo> response = controller.getInfo();

        assertEquals(200, response.getCode(), scene);
        UserInfoVo info = response.getData();
        assertEquals(expectedRequired, info.isPwdChangeRequired(), scene);
        assertEquals(expectedPrompt, info.isDefaultPwdPrompt(), scene);
        if (expectedRequired) {
            assertTrue(info.isPwdChangeRequired(), scene);
        } else {
            assertFalse(info.isPwdChangeRequired(), scene);
        }
    }
}
