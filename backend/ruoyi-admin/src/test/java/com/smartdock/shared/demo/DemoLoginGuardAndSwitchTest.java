package com.smartdock.shared.demo;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.shared.demo.controller.DemoSwitchController;
import com.smartdock.shared.demo.service.DemoAccountService;
import com.smartdock.shared.demo.service.DemoLoginGuard;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.domain.vo.SysConfigVo;
import org.dromara.system.service.ISysConfigService;
import org.dromara.system.service.ISysRoleService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 多审回修 F4 / F6 / F7（2026-12-25）：
 * F4 找回密码/第三方绑定统一 Guard 只认真实角色集合，不误伤同名普通账号、不跨租户、角色库异常不裸 500；
 * F7 演示开关接口只读写默认租户 000000 的 demo.enabled，且切换租户现场先存后还、不清 Redis 持久切换值。
 */
@Tag("local")
class DemoLoginGuardAndSwitchTest {

    private static final String REFUSAL = "演示账号不能修改登录方式";

    // ---------- F4：DemoLoginGuard 真角色判定 ----------

    @Test
    void 叫demo但只有普通角色的用户_不拒绝_也不误报() {
        DemoAccountService svc = new DemoAccountService(true, "demo");
        ISysRoleService roles = mock(ISysRoleService.class);
        when(roles.selectRolePermissionByUserId(555L)).thenReturn(Set.of("common", "member"));
        DemoLoginGuard guard = new DemoLoginGuard(svc, roles);

        assertDoesNotThrow(() -> guard.requireNotDemoUser("000000", "demo", 555L));
        verify(roles, times(1)).selectRolePermissionByUserId(555L);
    }

    @Test
    void 叫demo且带demo_member角色_拒绝且文案精确() {
        DemoAccountService svc = new DemoAccountService(true, "demo");
        ISysRoleService roles = mock(ISysRoleService.class);
        when(roles.selectRolePermissionByUserId(9100000004L)).thenReturn(Set.of("common", "demo_member"));
        DemoLoginGuard guard = new DemoLoginGuard(svc, roles);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> guard.requireNotDemoUser("000000", "demo", 9100000004L));
        assertEquals(REFUSAL, ex.getMessage());
    }

    @Test
    void 别的租户有同名demo_member角色也不拦_超管id也不拦_且不为非候选查角色库() {
        DemoAccountService svc = new DemoAccountService(true, "demo");
        ISysRoleService roles = mock(ISysRoleService.class);
        when(roles.selectRolePermissionByUserId(anyLong())).thenReturn(Set.of("demo_member"));
        DemoLoginGuard guard = new DemoLoginGuard(svc, roles);

        assertDoesNotThrow(() -> guard.requireNotDemoUser("900001", "demo", 888L));
        assertDoesNotThrow(() -> guard.requireNotDemoUser("000000", "demo", 1L));
        assertDoesNotThrow(() -> guard.requireNotDemoUserInTargetTenant("900001", "demo", 9100000004L));
        verify(roles, never()).selectRolePermissionByUserId(anyLong());
    }

    @Test
    void 角色查询抛异常时不放行也不冒泡RuntimeException_统一抛中性拒绝() {
        DemoAccountService svc = new DemoAccountService(true, "demo");
        ISysRoleService roles = mock(ISysRoleService.class);
        when(roles.selectRolePermissionByUserId(9100000004L)).thenThrow(new RuntimeException("DB connection refused"));
        DemoLoginGuard guard = new DemoLoginGuard(svc, roles);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> guard.requireNotDemoUser("000000", "demo", 9100000004L));
        assertEquals(REFUSAL, ex.getMessage(), "不能给匿名接口漏出数据库异常文案");
    }

    // ---------- F6 + F7：先存后还 + 开关钉默认租户 ----------

    @Test
    void callInTenantPreserving_执行期间是目标租户_结束后还回原先线程租户_从不调clearDynamic() {
        List<String> inside = new ArrayList<>();
        try (MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class, CALLS_REAL_METHODS)) {
            th.when(TenantHelper::isEnable).thenReturn(true);
            // 模拟线程内本来就有另一个动态租户现场
            TenantHelper.setLocalDynamic("000002");

            String result = DemoAccountService.callInTenantPreserving("000000", () -> {
                inside.add(TenantHelper.getLocalDynamic());
                return "ok";
            });

            assertEquals("ok", result);
            assertEquals(List.of("000000"), inside);
            assertEquals("000002", TenantHelper.getLocalDynamic(), "退出后必须还回原先的现场");
            th.verify(TenantHelper::clearDynamic, never());
            th.verify(() -> TenantHelper.setDynamic(anyString(), anyBoolean()), never());
            assertEquals("000002", TenantHelper.getLocalDynamic());
            TenantHelper.setLocalDynamic(null);
        }

        // 进入前没有现场：退出后线程变量被清干净，不残留到池化线程的下一次请求
        try (MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class, CALLS_REAL_METHODS)) {
            th.when(TenantHelper::isEnable).thenReturn(true);
            assertThrows(IllegalStateException.class, () ->
                DemoAccountService.callInTenantPreserving("000000", () -> {
                    throw new IllegalStateException("biz error");
                }));
            assertNull(TenantHelper.getLocalDynamic(), "异常路径也必须清掉线程内临时租户");
            th.verify(TenantHelper::clearDynamic, never());
        }
    }

    @Test
    void 开关接口读写都在000000下执行_更新已有行不重复插入_权限注解正确() throws Exception {
        ISysConfigService config = mock(ISysConfigService.class);
        List<String> tenantSeen = new ArrayList<>();
        SysConfigVo row = new SysConfigVo();
        row.setConfigId(2125500000000000001L);
        row.setConfigKey("demo.enabled");
        row.setConfigValue("false");
        when(config.selectConfigList(any())).thenAnswer(inv -> {
            tenantSeen.add(TenantHelper.getLocalDynamic());
            return List.of(row);
        });
        when(config.selectConfigByKey("demo.enabled")).thenAnswer(inv -> {
            tenantSeen.add(TenantHelper.getLocalDynamic());
            return "true";
        });

        DemoSwitchController ctrl = new DemoSwitchController(config);
        try (MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class, CALLS_REAL_METHODS)) {
            th.when(TenantHelper::isEnable).thenReturn(true);
            TenantHelper.setLocalDynamic("000099"); // 模拟超管当前切到了别的租户

            R<DemoSwitchController.SwitchVo> readRes = ctrl.read();
            assertTrue(readRes.getData().enabled());
            assertEquals("000099", TenantHelper.getLocalDynamic(), "read 完必须恢复超管原切换租户");

            DemoSwitchController.SwitchBo bo = new DemoSwitchController.SwitchBo();
            bo.setEnabled(false);
            R<DemoSwitchController.SwitchVo> updRes = ctrl.update(bo);
            assertFalse(updRes.getData().enabled());
            assertEquals("000099", TenantHelper.getLocalDynamic(), "update 完必须恢复超管原切换租户");
            th.verify(TenantHelper::clearDynamic, never());

            assertTrue(tenantSeen.size() >= 2);
            assertEquals(List.of("000000"), tenantSeen.stream().distinct().toList(), "开关读写只能在默认租户下");
            ArgumentCaptor<SysConfigBo> cap = ArgumentCaptor.forClass(SysConfigBo.class);
            verify(config, times(1)).updateConfig(cap.capture());
            verify(config, never()).insertConfig(any());
            assertEquals(2125500000000000001L, cap.getValue().getConfigId());
            assertEquals("false", cap.getValue().getConfigValue());
            TenantHelper.setLocalDynamic(null);
        }

        for (String name : List.of("read", "update")) {
            Method m = name.equals("read") ? DemoSwitchController.class.getMethod("read")
                : DemoSwitchController.class.getMethod("update", DemoSwitchController.SwitchBo.class);
            SaCheckPermission perm = m.getAnnotation(SaCheckPermission.class);
            assertNotNull(perm);
            assertArrayEquals(new String[]{"system:config:edit"}, perm.value());
        }
        assertEquals(1, DemoSwitchController.SwitchVo.class.getRecordComponents().length,
            "SwitchVo 只保留 enabled，去掉写死的 demoAccountExists");
    }
}
