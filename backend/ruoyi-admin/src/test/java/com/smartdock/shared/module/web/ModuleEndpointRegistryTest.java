package com.smartdock.shared.module.web;

import com.smartdock.analytics.query.AnalyticsController;
import com.smartdock.controller.AiConfigController;
import com.smartdock.controller.FileReviewController;
import com.smartdock.controller.ModuleGateFixtures.BadKey;
import com.smartdock.controller.ModuleGateFixtures.Billing;
import com.smartdock.controller.ModuleGateFixtures.Unannotated;
import com.smartdock.controller.TenantWalletController;
import com.smartdock.controller.TenantWalletLedgerController;
import com.smartdock.mission.controller.SubmissionController;
import com.smartdock.profile.query.ProfileAdminController;
import com.smartdock.risk.controller.RiskEventController;
import org.dromara.web.controller.CaptchaController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.objenesis.ObjenesisStd;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 端点归属：方法上的标注 &gt; 类上的标注 &gt; 按包 &gt; 其余算核心；层优先老包里没标的判为「没标明」。
 *
 * <p>用真实 Controller 当样本（反射取映射方法，对象用 Objenesis 造、不走构造器），所以这里同时钉住了
 * 「画像 / 分析 / 风控 / 任务 / 计费 / 文件安全 各自的接口现在归哪个模块」。</p>
 *
 * <p>变异验证（2026-12-14）：去掉显式必标包那段 throw → 「没标明的接口」两条变红；
 * 把 PACKAGE_PREFIXES 里的 mission 去掉 → 任务的接口会掉成核心（启动自检仍过，靠这条用例抓）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleEndpointRegistryTest {

    @Test
    void 方法上的标注盖过类上的标注() {
        ModuleEndpointRegistry registry = registry();

        assertEquals("file_security", registry.moduleOf(real(FileReviewController.class, "guardStats")),
            "FileReviewController 类上标的是文件安全");
        assertEquals("file_security", registry.moduleOf(real(FileReviewController.class, "saveConfig")));
        for (String inboxEndpoint : List.of("list", "pendingCount", "getInfo", "approve", "reject")) {
            assertEquals("core", registry.moduleOf(real(FileReviewController.class, inboxEndpoint)),
                "收件箱要用的接口单独标成核心，模块关了也能处理存量待审：" + inboxEndpoint);
        }
        assertEquals("billing", registry.moduleOf(handler(new Billing(), "handle")));
        assertEquals("core", registry.moduleOf(handler(new Billing(), "coreOnly")));
    }

    @Test
    void 类上的标注_计费模块与留核心的接口分开() {
        ModuleEndpointRegistry registry = registry();

        assertEquals("billing", registry.moduleOf(real(TenantWalletController.class)));
        assertEquals("billing", registry.moduleOf(real(TenantWalletLedgerController.class)));
        assertEquals("core", registry.moduleOf(real(AiConfigController.class)),
            "模型与钥匙配置是助手的地基，不随计费模块开关");
    }

    @Test
    void 没标注的按包归属() {
        ModuleEndpointRegistry registry = registry();

        assertEquals("profile", registry.moduleOf(real(ProfileAdminController.class)));
        assertEquals("profile", registry.moduleOf(real(AnalyticsController.class)), "行为分析跟着画像模块走");
        assertEquals("risk", registry.moduleOf(real(RiskEventController.class)));
        assertEquals("mission", registry.moduleOf(real(SubmissionController.class)));
    }

    @Test
    void 其余一律算核心() {
        assertEquals("core", registry().moduleOf(real(CaptchaController.class)), "登录、验证码这类接口不随业务模块开关");
    }

    @Test
    void 必须显式标注的包里没标_判为没标明归属() {
        ModuleEndpointRegistry registry = registry();

        assertThrows(ModuleEndpointRegistry.UnresolvedEndpointException.class,
            () -> registry.moduleOf(handler(new Unannotated(), "handle")));
    }

    @Test
    void 启动自检_没标明的接口点名报出来_带上怎么改() {
        ModuleEndpointRegistry registry = registry(handler(new Unannotated(), "handle"));

        IllegalStateException ex = assertThrows(IllegalStateException.class, registry::afterSingletonsInstantiated);

        assertTrue(ex.getMessage().contains("Unannotated#handle"), ex.getMessage());
        assertTrue(ex.getMessage().contains("@ModuleEndpoint"), "报错要告诉开发怎么改：" + ex.getMessage());
    }

    @Test
    void 启动自检_标了未知key也报() {
        ModuleEndpointRegistry registry = registry(handler(new BadKey(), "handle"));

        IllegalStateException ex = assertThrows(IllegalStateException.class, registry::afterSingletonsInstantiated);

        assertTrue(ex.getMessage().contains("未知的模块 key"), ex.getMessage());
        assertTrue(ex.getMessage().contains("nope"), ex.getMessage());
    }

    @Test
    void 启动自检_全部合格_每个接口都登记在册() {
        List<HandlerMethod> handlers = List.of(
            handler(new Billing(), "handle"), handler(new Billing(), "coreOnly"),
            real(AiConfigController.class), real(TenantWalletController.class),
            real(FileReviewController.class, "list"), real(FileReviewController.class, "approve"),
            real(ProfileAdminController.class), real(AnalyticsController.class), real(RiskEventController.class),
            real(SubmissionController.class), real(CaptchaController.class));
        ModuleEndpointRegistry registry = registry(handlers.toArray(HandlerMethod[]::new));

        assertDoesNotThrow(registry::afterSingletonsInstantiated);

        assertEquals(handlers.size(), registry.size());
    }

    // ------------------------------------------------------------------

    private static ModuleEndpointRegistry registry(HandlerMethod... handlers) {
        RequestMappingHandlerMapping mapping = mock(RequestMappingHandlerMapping.class);
        Map<RequestMappingInfo, HandlerMethod> methods = new LinkedHashMap<>();
        List<RequestMappingInfo> infos = new ArrayList<>();
        for (HandlerMethod handler : handlers) {
            infos.add(mock(RequestMappingInfo.class));
        }
        for (int i = 0; i < handlers.length; i++) {
            methods.put(infos.get(i), handlers[i]);
        }
        when(mapping.getHandlerMethods()).thenReturn(methods);
        @SuppressWarnings("unchecked")
        ObjectProvider<RequestMappingHandlerMapping> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenReturn(Stream.of(mapping));
        return new ModuleEndpointRegistry(provider);
    }

    /** 测试样本（包可见的普通类）：直接 new */
    private static HandlerMethod handler(Object bean, String methodName) {
        for (Method method : bean.getClass().getDeclaredMethods()) {
            if (method.getName().equals(methodName)) {
                return new HandlerMethod(bean, method);
            }
        }
        throw new IllegalStateException("样本类里没有方法 " + methodName);
    }

    /** 真实 Controller：对象不走构造器，只取它的第一个映射方法 */
    private static HandlerMethod real(Class<?> controllerType) {
        return real(controllerType, null);
    }

    private static HandlerMethod real(Class<?> controllerType, String methodName) {
        for (Method method : controllerType.getDeclaredMethods()) {
            boolean mapped = AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class);
            if (mapped && (methodName == null || method.getName().equals(methodName))) {
                return new HandlerMethod(new ObjenesisStd().newInstance(controllerType), method);
            }
        }
        throw new IllegalStateException(controllerType.getSimpleName() + " 里没有映射方法" + (methodName == null ? "" : " " + methodName));
    }
}
