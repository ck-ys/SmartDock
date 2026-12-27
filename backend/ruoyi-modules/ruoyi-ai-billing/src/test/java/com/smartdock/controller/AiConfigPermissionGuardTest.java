package com.smartdock.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.smartdock.domain.bo.AiConfigBo;
import com.smartdock.domain.vo.AiConfigAvailableVo;
import com.smartdock.domain.vo.AiProviderAccessVo;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import org.dromara.common.core.domain.R;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工作台只读接口权限与写接口不放宽守卫（2026-12-26 拍板 Q4-1 / Q3 厂商并集）。
 */
@Tag("local")
class AiConfigPermissionGuardTest {

    @Test
    void availableEndpointAllowsMemberWorkspaceUseOrAdminReadPermissions() throws Exception {
        Method method = AiConfigController.class.getMethod("available");

        SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
        assertThat(permission).isNotNull();
        assertThat(permission.mode()).isEqualTo(SaMode.OR);
        assertThat(permission.value()).contains(
            "smartdock:ai:list", "smartdock:ai-config:query", "agentws:workspace:use");
        assertThat(method.getAnnotation(GetMapping.class).value()).containsExactly("/available");
        assertThat(method.getParameterCount()).isZero();
        assertThat(method.getGenericReturnType().getTypeName())
            .isEqualTo("org.dromara.common.core.domain.R<java.util.List<"
                + AiConfigAvailableVo.class.getName() + ">>");
    }

    @Test
    void providerRateReadEndpointDoesNotAcceptMemberQueryPermission() throws Exception {
        Method method = AiConfigController.class.getMethod("getProviderRate", String.class, String.class);
        SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
        assertThat(permission).isNotNull();
        assertThat(permission.mode()).isEqualTo(SaMode.OR);
        assertThat(permission.value()).containsExactlyInAnyOrder("smartdock:ai:list", "smartdock:ai:query");
        assertThat(permission.value()).doesNotContain("smartdock:ai-config:query", "agentws:workspace:use");
        assertThat(method.getAnnotation(GetMapping.class).value()).containsExactly("/provider-rate");
    }

    @Test
    void listAllAccessKeysEndpointAllowsManagerReadPermissionsWithOptionalTenant() throws Exception {
        Method method = AiConfigController.class.getMethod("listAllAccessKeys", String.class);

        SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
        assertThat(permission).isNotNull();
        assertThat(permission.mode()).isEqualTo(SaMode.OR);
        assertThat(permission.value()).containsExactlyInAnyOrder(
            "smartdock:ai:list", "smartdock:ai:query");
        assertThat(method.getAnnotation(GetMapping.class).value()).containsExactly("/access/list-all");
        RequestParam requestParam = method.getParameters()[0].getAnnotation(RequestParam.class);
        assertThat(requestParam).isNotNull();
        assertThat(requestParam.required()).isFalse();
        assertThat(method.getParameters()[0].getName()).isEqualTo("tenantId");
        assertThat(method.getGenericReturnType().getTypeName())
            .isEqualTo("org.dromara.common.core.domain.R<java.util.List<"
                + AiProviderAccessVo.class.getName() + ">>");
    }

    @Test
    void memberAiConfigQueryDoesNotUnlockAdminModelOrKeyEndpoints() throws Exception {
        for (String[] spec : new String[][]{
            {"list", "smartdock:ai:list"},
        }) {
            Method method = AiConfigController.class.getMethod(spec[0], AiConfigBo.class, org.dromara.common.mybatis.core.page.PageQuery.class);

            SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
            assertThat(permission).as("%s 带权限注解", spec[0]).isNotNull();
            assertThat(permission.value()).as("%s 不放行仅持成员查询权限的令牌", spec[0])
                .containsExactly(spec[1]);
            assertThat(permission.mode()).as("%s 单权限默认 AND", spec[0]).isEqualTo(SaMode.AND);
            assertThat(permission.value()).doesNotContain("smartdock:ai-config:query", "agentws:workspace:use");
        }
        Method listAccess = null;
        for (Method m : AiConfigController.class.getDeclaredMethods()) {
            if ("listAccessKeys".equals(m.getName())) {
                listAccess = m;
                break;
            }
        }
        assertThat(listAccess).as("listAccessKeys 存在").isNotNull();
        SaCheckPermission accessPerm = listAccess.getAnnotation(SaCheckPermission.class);
        assertThat(accessPerm).isNotNull();
        assertThat(accessPerm.mode()).isEqualTo(SaMode.OR);
        assertThat(accessPerm.value()).containsExactlyInAnyOrder("smartdock:ai:query", "smartdock:ai:list");
        assertThat(accessPerm.value()).doesNotContain("smartdock:ai-config:query", "agentws:workspace:use");
        Method listAll = AiConfigController.class.getMethod("listAllAccessKeys", String.class);
        SaCheckPermission listAllPerm = listAll.getAnnotation(SaCheckPermission.class);
        assertThat(listAllPerm.value()).containsExactlyInAnyOrder("smartdock:ai:list", "smartdock:ai:query");
        assertThat(listAllPerm.mode()).isEqualTo(SaMode.OR);
        assertThat(listAllPerm.value()).doesNotContain("smartdock:ai-config:query", "agentws:workspace:use");
    }

    @Test
    void writeEndpointsStayOwnerOnlyAndKeepWritePermissions() throws Exception {
        assertWriteEndpoint("add", "smartdock:ai:add", AiConfigBo.class);
        assertWriteEndpoint("edit", "smartdock:ai:edit", AiConfigBo.class);
        assertWriteEndpoint("remove", "smartdock:ai:remove", Long[].class);

        for (Method method : AiConfigController.class.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(PostMapping.class)) {
                continue;
            }
            assertThat(method.getAnnotation(OwnerOnly.class))
                .as("%s 必须保留 @OwnerOnly", method.getName()).isNotNull();
            SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
            assertThat(permission).as("%s 必须保留 @SaCheckPermission", method.getName()).isNotNull();
            assertThat(permission.mode()).as("%s 写接口不得改成 OR 放宽", method.getName())
                .isEqualTo(SaMode.AND);
            assertThat(permission.value()).as("%s 不得授成员工作台权限", method.getName())
                .doesNotContain("agentws:workspace:use");
        }
    }

    private static void assertWriteEndpoint(String name, String expectedPermission, Class<?>... params)
        throws Exception {
        Method method = AiConfigController.class.getMethod(name, params);
        assertThat(method.getAnnotation(OwnerOnly.class)).as("%s @OwnerOnly", name).isNotNull();
        SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
        assertThat(permission).as("%s @SaCheckPermission", name).isNotNull();
        assertThat(permission.mode()).as("%s mode", name).isEqualTo(SaMode.AND);
        assertThat(List.of(permission.value())).containsExactly(expectedPermission);
    }
}
