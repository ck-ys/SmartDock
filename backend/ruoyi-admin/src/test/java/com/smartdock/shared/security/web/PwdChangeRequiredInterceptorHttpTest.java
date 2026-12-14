package com.smartdock.shared.security.web;

import com.smartdock.shared.security.service.PwdChangeFlagService;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 强制改密硬闸在 HTTP 上的契约（B5 §2.3）：真的走一遍 Spring MVC（拦截器 → 异常渲染 → JSON）。
 *
 * <p>已登录且 {@code pwd_change_required='1'} 时，除登录 / 登出 / 租户选择 / 验证码 / 忘记密码 /
 * 首启 / getInfo / updatePwd 外一律回「HTTP 200 + body.code=403 + data.errorCode=PWD_CHANGE_REQUIRED」。
 * 标记为 '0' 全放行；没登录不在这里拦（交给 Sa-Token 回 401）。</p>
 *
 * <p>变异验证（2026-12-14）：把拦截器里的 {@code !LoginHelper.isLogin()} 分支去掉 → 未登录用例变红；
 * 把放行清单判定的返回值反过来 → 清单内路径用例变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class PwdChangeRequiredInterceptorHttpTest {

    private final PwdChangeFlagService flagService = mock(PwdChangeFlagService.class);
    private final MockMvc mvc = build();

    @Test
    void 标记为1时_放行清单内的路径() throws Exception {
        when(flagService.isRequired(7L)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(7L);

            for (RequestBuilder request : exemptRequests()) {
                mvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
            }
            verifyNoInteractions(flagService);
        }
    }

    @Test
    void 标记为1时_其余接口一律拒绝并返回约定形状() throws Exception {
        when(flagService.isRequired(7L)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(7L);

            mvc.perform(get("/fixture/business"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请先修改密码后再继续"))
                .andExpect(jsonPath("$.data.errorCode").value("PWD_CHANGE_REQUIRED"));
        }
        verify(flagService).isRequired(7L);
    }

    @Test
    void 标记为0时_全放行() throws Exception {
        when(flagService.isRequired(7L)).thenReturn(false);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(7L);

            mvc.perform(get("/fixture/business"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        }
        verify(flagService).isRequired(7L);
    }

    @Test
    void 没登录时_不在这里拦_交给登录校验回401() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(false);

            mvc.perform(get("/fixture/business"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        }
        verifyNoInteractions(flagService);
    }

    @Test
    void 放行清单按路径与方法配对_同路径换动词仍被拦() throws Exception {
        when(flagService.isRequired(7L)).thenReturn(true);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);
            login.when(LoginHelper::getUserId).thenReturn(7L);

            // /auth/login 只放 POST；同一个路径换成 GET 不能借道
            mvc.perform(get("/auth/login"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.data.errorCode").value("PWD_CHANGE_REQUIRED"));
        }
        verify(flagService).isRequired(7L);
    }

    @Test
    void 非接口处理器直接放行() {
        PwdChangeRequiredInterceptor interceptor = new PwdChangeRequiredInterceptor(flagService);
        boolean pass = interceptor.preHandle(
            new org.springframework.mock.web.MockHttpServletRequest(),
            new org.springframework.mock.web.MockHttpServletResponse(),
            new Object());
        assertTrue(pass);
        verifyNoInteractions(flagService);
    }

    private static List<RequestBuilder> exemptRequests() {
        return List.of(
            post("/auth/login"),
            post("/auth/logout"),
            get("/auth/tenant/list"),
            get("/auth/tenant/listByLoginId"),
            get("/auth/code"),
            get("/resource/sms/code"),
            get("/resource/email/code"),
            get("/auth/pwd-reset/code"),
            post("/auth/pwd-reset/commit"),
            get("/auth/bootstrap/status"),
            post("/auth/bootstrap"),
            get("/system/user/getInfo"),
            put("/system/user/profile/updatePwd"));
    }

    private MockMvc build() {
        return MockMvcBuilders.standaloneSetup(new FixtureController())
            .setControllerAdvice(new PwdChangeRequiredExceptionHandler())
            .addInterceptors(new PwdChangeRequiredInterceptor(flagService))
            .build();
    }

    /** 只用来提供真实路径的样本；每个方法都回 200，断言只看拦截器有没有放行。 */
    @RestController
    static class FixtureController {

        @PostMapping("/auth/login")
        public R<Void> login() {
            return R.ok();
        }

        /** 同一路径的 GET 样本：用来证明放行清单按「路径 + 方法」配对，换动词不能借道。 */
        @GetMapping("/auth/login")
        public R<Void> loginGet() {
            return R.ok();
        }

        @PostMapping("/auth/logout")
        public R<Void> logout() {
            return R.ok();
        }

        @GetMapping("/auth/tenant/list")
        public R<Void> tenantList() {
            return R.ok();
        }

        @GetMapping("/auth/tenant/listByLoginId")
        public R<Void> tenantListByLoginId() {
            return R.ok();
        }

        @GetMapping("/auth/code")
        public R<Void> captcha() {
            return R.ok();
        }

        @GetMapping("/resource/sms/code")
        public R<Void> smsCode() {
            return R.ok();
        }

        @GetMapping("/resource/email/code")
        public R<Void> emailCode() {
            return R.ok();
        }

        @GetMapping("/auth/pwd-reset/code")
        public R<Void> pwdResetCode() {
            return R.ok();
        }

        @PostMapping("/auth/pwd-reset/commit")
        public R<Void> pwdResetCommit() {
            return R.ok();
        }

        @GetMapping("/auth/bootstrap/status")
        public R<Void> bootstrapStatus() {
            return R.ok();
        }

        @PostMapping("/auth/bootstrap")
        public R<Void> bootstrap() {
            return R.ok();
        }

        @GetMapping("/system/user/getInfo")
        public R<Void> getInfo() {
            return R.ok();
        }

        @PutMapping("/system/user/profile/updatePwd")
        public R<Void> updatePwd() {
            return R.ok();
        }

        @GetMapping("/fixture/business")
        public R<Void> business() {
            return R.ok();
        }
    }
}
