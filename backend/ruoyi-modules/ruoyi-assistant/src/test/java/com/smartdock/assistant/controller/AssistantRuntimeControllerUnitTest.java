package com.smartdock.assistant.controller;

import com.smartdock.assistant.service.AssistantRuntimeService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 「运行环境」三个口只认超级管理员（第三轮多审 B4，2026-12-06）。
 *
 * <p>和文档转换管理页同一个毛病：权限 {@code smartdock:assistant:runtime} 现在只授给超管那一个角色，
 * 但接口层原来只看权限串。这个开关管的是「后端能不能指挥宿主机的 Docker 去起小房间」，授给租户管理员
 * 等于把整台机器的最高权限交出去——所以方法体自己也认一次是不是超管。</p>
 *
 * <p>这里不装门卫（{@code @SaCheckPermission} 是注解，不起容器不生效），直接验方法体：
 * 不是超管，三个口一口都调不通、service 一眼不看；是超管，照常放行。</p>
 */
@Tag("local")
class AssistantRuntimeControllerUnitTest {

    private static final long USER_ID = 7L;
    private final AssistantRuntimeService service = mock(AssistantRuntimeService.class);
    private final PlatformAdminResolver platformAdminResolver = mock(PlatformAdminResolver.class);

    /** 三个口各调一次（名字 → 怎么调） */
    private static Map<String, Runnable> calls(AssistantRuntimeController controller) {
        Map<String, Runnable> calls = new LinkedHashMap<>();
        calls.put("看页面", controller::view);
        calls.put("拨开关", () -> controller.toggle(new AssistantRuntimeController.ToggleBo(true)));
        calls.put("重新检测", controller::check);
        return calls;
    }

    @Test
    void theRuntimeEndpointsOnlyAnswerThePlatformAdmin() {
        AssistantRuntimeController controller = new AssistantRuntimeController(service, platformAdminResolver);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER_ID);
            org.mockito.Mockito.when(platformAdminResolver.isPlatformAdmin(USER_ID)).thenReturn(false);
            for (Map.Entry<String, Runnable> call : calls(controller).entrySet()) {
                ServiceException refused = assertThrows(ServiceException.class, call.getValue()::run,
                    "不是平台管理员就得拒：" + call.getKey());
                assertEquals(403, refused.getCode(), "回 403（越权），不是 500：" + call.getKey());
            }
            verifyNoInteractions(service);

            org.mockito.Mockito.when(platformAdminResolver.isPlatformAdmin(USER_ID)).thenReturn(true);
            controller.view();

            verify(service).view();
        }
    }
}
