package com.smartdock.shared.security.web;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import com.smartdock.shared.deployment.domain.bo.TransferOwnerBo;
import com.smartdock.shared.deployment.domain.vo.TransferOwnerVo;
import com.smartdock.shared.invite.domain.vo.InviteCreateVo;
import com.smartdock.shared.invite.domain.vo.InviteInfoVo;
import com.smartdock.shared.invite.domain.vo.InviteListItemVo;
import org.dromara.common.core.domain.model.RegisterBody;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.ratelimiter.annotation.RateLimiter;
import org.dromara.common.ratelimiter.enums.LimitType;
import org.dromara.system.controller.system.SysUserController;
import org.dromara.web.controller.AuthController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Q5-1 接口契约：权限串、@OwnerOnly 覆盖、@Log 不落明文 token、匿名入口 IP 限流、
 * 以及前后端约定的字段面（列表/匿名查看不带 token/hash）。
 *
 * @author smartdock
 */
@Tag("local")
class InviteAndTransferContractTest {

    private static Method method(Class<?> type, String name, Class<?>... params) throws NoSuchMethodException {
        return type.getDeclaredMethod(name, params);
    }

    private static List<String> mappingValues(Method m) {
        PostMapping post = m.getAnnotation(PostMapping.class);
        if (post != null) return Arrays.asList(post.value());
        GetMapping get = m.getAnnotation(GetMapping.class);
        if (get != null) return Arrays.asList(get.value());
        DeleteMapping delete = m.getAnnotation(DeleteMapping.class);
        if (delete != null) return Arrays.asList(delete.value());
        return List.of();
    }

    @Test
    void 管理端邀请与转交接口_权限与门卫与审计注解齐全() throws Exception {
        Method create = method(SysUserController.class, "createInvite");
        assertNotNull(create.getAnnotation(OwnerOnly.class));
        assertEquals("system:user:add", create.getAnnotation(SaCheckPermission.class).value()[0]);
        assertTrue(mappingValues(create).contains("/invite"));
        Log createLog = create.getAnnotation(Log.class);
        assertNotNull(createLog);
        assertFalse(createLog.isSaveRequestData(), "创建邀请审计不能保存请求体");
        assertFalse(createLog.isSaveResponseData(), "创建邀请审计不能保存明文 token 响应");
        assertNotNull(create.getAnnotation(RepeatSubmit.class));

        Method list = method(SysUserController.class, "inviteList", PageQuery.class);
        assertNull(list.getAnnotation(OwnerOnly.class), "GET 列表不能挂 @OwnerOnly（门禁禁止 GET）");
        assertEquals("system:user:list", list.getAnnotation(SaCheckPermission.class).value()[0]);
        assertTrue(mappingValues(list).contains("/invite/list"));

        Method revoke = method(SysUserController.class, "revokeInvite", Long.class);
        assertNotNull(revoke.getAnnotation(OwnerOnly.class));
        assertEquals("system:user:remove", revoke.getAnnotation(SaCheckPermission.class).value()[0]);
        assertNotNull(revoke.getAnnotation(Log.class));
        assertTrue(mappingValues(revoke).contains("/invite/{id}"));

        Method transfer = method(SysUserController.class, "transferOwner", TransferOwnerBo.class);
        assertNotNull(transfer.getAnnotation(OwnerOnly.class));
        assertEquals("system:user:edit", transfer.getAnnotation(SaCheckPermission.class).value()[0]);
        Log transferLog = transfer.getAnnotation(Log.class);
        assertNotNull(transferLog);
        assertEquals("转交负责人", transferLog.title());
        assertEquals(BusinessType.GRANT, transferLog.businessType());
        assertNotNull(transfer.getAnnotation(RepeatSubmit.class));
        assertTrue(mappingValues(transfer).contains("/transferOwner"));
    }

    @Test
    void 匿名邀请查看与注册_IP限流注解与路径() throws Exception {
        Method info = method(AuthController.class, "inviteInfo", String.class);
        RateLimiter infoLimit = info.getAnnotation(RateLimiter.class);
        assertNotNull(infoLimit, "匿名查看邀请必须 IP 限流");
        assertEquals(LimitType.IP, infoLimit.limitType());
        assertTrue(infoLimit.count() > 0 && infoLimit.time() > 0);
        assertTrue(mappingValues(info).contains("/invite/info"));
        assertNotNull(info.getAnnotation(GetMapping.class));

        Method register = method(AuthController.class, "register", RegisterBody.class);
        RateLimiter registerLimit = register.getAnnotation(RateLimiter.class);
        assertNotNull(registerLimit, "匿名注册必须 IP 限流");
        assertEquals(LimitType.IP, registerLimit.limitType());
        assertTrue(mappingValues(register).contains("/register"));
    }

    @Test
    void 注册入参与响应字段契约_列表与匿名查看不带token() throws Exception {
        Set<String> registerFields = Arrays.stream(RegisterBody.class.getDeclaredFields())
            .map(Field::getName).collect(Collectors.toSet());
        assertTrue(registerFields.containsAll(List.of("inviteCode", "nickName", "phonenumber", "email")));

        Set<String> createFields = Arrays.stream(InviteCreateVo.class.getDeclaredFields())
            .map(Field::getName).collect(Collectors.toSet());
        assertTrue(createFields.containsAll(List.of("id", "token", "expireAt", "invitePath")));

        Set<String> listFields = Arrays.stream(InviteListItemVo.class.getDeclaredFields())
            .map(Field::getName).collect(Collectors.toSet());
        assertTrue(listFields.containsAll(List.of("id", "inviterName", "roleName", "status", "expireAt", "usedAt", "createdAt")));
        assertFalse(listFields.stream().anyMatch(f -> f.toLowerCase().contains("token") || f.toLowerCase().contains("hash")),
            "列表响应字段绝不能有 token/hash：" + listFields);

        Set<String> infoFields = Arrays.stream(InviteInfoVo.class.getDeclaredFields())
            .map(Field::getName).collect(Collectors.toSet());
        assertTrue(infoFields.containsAll(List.of("valid", "tenantName", "roleName", "expireAt")));
        assertFalse(infoFields.stream().anyMatch(f -> f.toLowerCase().contains("token") || f.toLowerCase().contains("hash")));

        Set<String> transferFields = Arrays.stream(TransferOwnerVo.class.getDeclaredFields())
            .map(Field::getName).collect(Collectors.toSet());
        assertTrue(transferFields.containsAll(List.of("oldOwnerUserId", "newOwnerUserId", "oldOwnerUserName",
            "newOwnerUserName", "mode", "version")));
    }
}
