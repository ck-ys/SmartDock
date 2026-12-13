package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleDisabledException;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import jakarta.servlet.DispatcherType;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 模块闸在 HTTP 上的契约（真的走一遍 Spring MVC：拦截器 → 异常渲染 → JSON）：
 * 模块没打开回「HTTP 200 + body.code=403 + MODULE_DISABLED」，状态读不出来回 503，没登录的不在这里拦。
 *
 * <p>前端按 {@code data.errorCode} 分流：MODULE_DISABLED 不弹通用报错、显示「功能未开启」的内联空态。</p>
 *
 * <p>接口样本是 {@link #build()} 里的局部类：独立 MVC 环境只认带 {@code @Controller} 的类，
 * 而局部类不会被 {@code @SpringBootTest} 的组件扫描捡到（嵌套类会）。</p>
 *
 * <p>变异验证（2026-12-14）：把拦截器里「没登录就放过去给 Sa-Token」的判断去掉 → 「没登录不查模块」变红；
 * 把异常渲染的 403 改成 500 → 「模块没打开的响应形状」变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleGateHttpTest {

    private final ModuleGate gate = mock(ModuleGate.class);
    private final MockMvc mvc = build();

    @Test
    void 模块没打开_回200_body里code403和错误码() throws Exception {
        doThrow(new ModuleDisabledException(ModuleKeys.BILLING, "000000")).when(gate).requireEnabled(ModuleKeys.BILLING);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);

            mvc.perform(get("/fixture/billing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("「计费」模块未开启，请联系 owner 或平台管理员在「业务模块」里打开"))
                .andExpect(jsonPath("$.data.errorCode").value("MODULE_DISABLED"))
                .andExpect(jsonPath("$.data.moduleKey").value("billing"));
        }
        verify(gate).requireEnabled(ModuleKeys.BILLING);
    }

    @Test
    void 模块开着_正常放行() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);

            mvc.perform(get("/fixture/billing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        }
        verify(gate).requireEnabled(ModuleKeys.BILLING);
    }

    @Test
    void 状态读不出来_回503_明确拒绝不静默放行() throws Exception {
        doThrow(new ModuleGateException("读取业务模块状态失败：billing", new IllegalStateException("down")))
            .when(gate).requireEnabled(ModuleKeys.BILLING);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);

            mvc.perform(get("/fixture/billing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(503))
                .andExpect(jsonPath("$.data.errorCode").value("MODULE_STATE_UNAVAILABLE"))
                .andExpect(jsonPath("$.data.moduleKey").doesNotExist());
        }
    }

    @Test
    void 核心接口_五个模块全关也不受影响() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);

            mvc.perform(get("/fixture/billing/core"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        }
        verifyNoInteractions(gate);
    }

    @Test
    void 没登录_不在这里拦_交给登录校验回401() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(false);

            mvc.perform(get("/fixture/billing")).andExpect(status().isOk());
        }
        // 没登录的请求不查模块——否则未登录的人能靠响应差异探测哪个模块开着
        verifyNoInteractions(gate);
    }

    @Test
    void 异步二次分发_直接放行_同步段已经判过() throws Exception {
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::isLogin).thenReturn(true);

            mvc.perform(get("/fixture/billing").with(asyncDispatch())).andExpect(status().isOk());
        }
        verifyNoInteractions(gate);
    }

    @Test
    void 静态资源这类非接口处理器_直接放行() {
        ModuleGateInterceptor interceptor = new ModuleGateInterceptor(mock(ModuleEndpointRegistry.class), gate);

        boolean pass = interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(),
            new ResourceHttpRequestHandler());

        assertTrue(pass);
        verifyNoInteractions(gate);
    }

    /** 把这次请求标成「异步二次分发」（SSE 的第二段） */
    private static RequestPostProcessor asyncDispatch() {
        return request -> {
            ((MockHttpServletRequest) request).setDispatcherType(DispatcherType.ASYNC);
            return request;
        };
    }

    private MockMvc build() {
        @RestController
        @ModuleEndpoint("billing")
        @RequestMapping("/fixture/billing")
        class BillingController {

            @GetMapping
            public R<Void> handle() {
                return R.ok();
            }

            @ModuleEndpoint("core")
            @GetMapping("/core")
            public R<Void> coreOnly() {
                return R.ok();
            }
        }
        BillingController billing = new BillingController();

        RequestMappingHandlerMapping mapping = mock(RequestMappingHandlerMapping.class);
        Map<RequestMappingInfo, HandlerMethod> methods = new LinkedHashMap<>();
        for (Method method : BillingController.class.getDeclaredMethods()) {
            methods.put(mock(RequestMappingInfo.class), new HandlerMethod(billing, method));
        }
        when(mapping.getHandlerMethods()).thenReturn(methods);
        @SuppressWarnings("unchecked")
        ObjectProvider<RequestMappingHandlerMapping> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenReturn(Stream.of(mapping));
        ModuleEndpointRegistry registry = new ModuleEndpointRegistry(provider);
        registry.afterSingletonsInstantiated();
        return MockMvcBuilders.standaloneSetup(billing)
            .setControllerAdvice(new ModuleGateExceptionHandler())
            .addInterceptors(new ModuleGateInterceptor(registry, gate))
            .build();
    }
}
