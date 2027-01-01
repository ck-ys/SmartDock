package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.model.AssistantModelSetting;
import com.smartdock.assistant.mapper.AssistantModelSettingMapper;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.service.IAiConfigService;
import com.smartdock.service.impl.AiConfigServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新模型自动追加开放范围（2026-12-31 拍板 Q1-1）监听器与事件发布判据单测。
 *
 * <p>覆盖：监听 {@code AiConfigEnabledEvent} 时——模型当前可选才走到
 * appendToExplicitScope（真服务 + mock mapper，落库体现为 update switch_scope）；
 * 不可选（缺价/停用等）不追加；查询或追加抛异常只留痕不外抛（不能把模型保存拖下水）；
 * 事件缺租户/缺模型编号直接跳过。另测 AiConfigServiceImpl 的事件发布纯函数判据
 * （新增/更新后是否变成「启用的对话行」）。</p>
 *
 * <p>新建类/新方法用反射或真服务调用：改前代码上测试必须能编译、靠断言失败变红
 * （不是编译失败）。</p>
 */
@Tag("local")
class AssistantModelScopeAutoAppendListenerTest {

    private static final String TENANT = "t-scope-append";
    private static final Long NEW_CONFIG_ID = 20L;
    private static final String LISTENER_CLASS =
        "com.smartdock.assistant.service.AssistantModelScopeAutoAppendListener";
    private static final String EVENT_CLASS = "com.smartdock.aibilling.support.AiConfigEnabledEvent";

    private final AssistantModelSettingMapper settingMapper = mock(AssistantModelSettingMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final IAiConfigService aiConfigService = mock(IAiConfigService.class);
    private final CapabilityService capabilityService = mock(CapabilityService.class);
    private final AssistantModelSettingService settingService = new AssistantModelSettingService(
        settingMapper, aiConfigMapper, aiConfigService, capabilityService);

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "listener-model-setting-test"),
            AssistantModelSetting.class);
        TableInfoHelper.initTableInfo(
            new MapperBuilderAssistant(new MybatisConfiguration(), "listener-ai-config-test"),
            AiConfig.class);
    }

    // ------------------------------------------------------------------ 监听器行为

    @Test
    void 不可选模型不追加开放范围() {
        Object listener = newListener();
        Object event = newEvent(TENANT, NEW_CONFIG_ID);
        when(aiConfigService.listAssistantSelectableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(selectableVo(10L)));

        fire(listener, event);

        verify(aiConfigService).listAssistantSelectableWithPrice(TENANT, "CHAT");
        verify(settingMapper, never()).selectOne(any());
        verify(settingMapper, never()).update(any(), any());
    }

    @Test
    void 可选模型自动追加到显式白名单() {
        Object listener = newListener();
        Object event = newEvent(TENANT, NEW_CONFIG_ID);
        when(aiConfigService.listAssistantSelectableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(selectableVo(10L), selectableVo(NEW_CONFIG_ID)));
        when(settingMapper.selectOne(any())).thenReturn(setting("1", "[10]"));

        fire(listener, event);

        verify(settingMapper).selectOne(any());
        verify(settingMapper).update(isNull(), any());
    }

    @Test
    void 查询可选模型异常只留痕不把保存拖下水() {
        Object listener = newListener();
        Object event = newEvent(TENANT, NEW_CONFIG_ID);
        when(aiConfigService.listAssistantSelectableWithPrice(TENANT, "CHAT"))
            .thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> fire(listener, event)).doesNotThrowAnyException();

        verify(settingMapper, never()).selectOne(any());
        verify(settingMapper, never()).update(any(), any());
    }

    @Test
    void 追加失败异常不外抛() {
        Object listener = newListener();
        Object event = newEvent(TENANT, NEW_CONFIG_ID);
        when(aiConfigService.listAssistantSelectableWithPrice(TENANT, "CHAT"))
            .thenReturn(List.of(selectableVo(NEW_CONFIG_ID)));
        when(settingMapper.selectOne(any())).thenThrow(new IllegalStateException("boom"));

        assertThatCode(() -> fire(listener, event)).doesNotThrowAnyException();

        verify(settingMapper).selectOne(any());
        verify(settingMapper, never()).update(any(), any());
    }

    @Test
    void 事件缺租户或模型编号不查询不追加() {
        Object listener = newListener();

        fire(listener, newEvent(" ", NEW_CONFIG_ID));
        fire(listener, newEvent(TENANT, null));

        verify(aiConfigService, never()).listAssistantSelectableWithPrice(anyString(), anyString());
        verify(settingMapper, never()).selectOne(any());
        verify(settingMapper, never()).update(any(), any());
    }

    // ------------------------------------------------------------------ AiConfigServiceImpl 事件发布判据

    @Test
    void 新增即用的对话行才触发自动追加() {
        assertThat(invokeChatReadyRow("1", null, null)).isTrue();
        assertThat(invokeChatReadyRow("1", "CHAT", "CHAT_COMPLETIONS")).isTrue();
        assertThat(invokeChatReadyRow("0", "CHAT", null)).isFalse();
        assertThat(invokeChatReadyRow("1", "EMBEDDING", null)).isFalse();
        assertThat(invokeChatReadyRow("1", "CHAT", "ANTHROPIC_MESSAGES")).isFalse();
    }

    @Test
    void 更新后由不可用变成启用的对话行才触发自动追加() {
        assertThat(invokeBecameEnabledChat(
            rawConfig("0", "CHAT", null), patch("1", null, null))).isTrue();
        assertThat(invokeBecameEnabledChat(
            rawConfig("1", "CHAT", null), patch("1", null, null))).isFalse();
        assertThat(invokeBecameEnabledChat(
            rawConfig("1", "EMBEDDING", "CHAT_COMPLETIONS"), patch(null, "CHAT", null))).isTrue();
        assertThat(invokeBecameEnabledChat(
            rawConfig("1", "CHAT", "ANTHROPIC_MESSAGES"), patch(null, null, "CHAT_COMPLETIONS"))).isTrue();
        assertThat(invokeBecameEnabledChat(
            rawConfig("1", "EMBEDDING", null), patch("0", "CHAT", null))).isFalse();
    }

    @Test
    void 监听在保存事务提交后执行且无事务时也触发() throws Exception {
        Class<?> clazz = Class.forName(LISTENER_CLASS);
        Method listenerMethod = null;
        for (Method candidate : clazz.getDeclaredMethods()) {
            if (candidate.isAnnotationPresent(TransactionalEventListener.class)) {
                listenerMethod = candidate;
                break;
            }
        }
        assertThat(listenerMethod).as("监听方法必须带 @TransactionalEventListener").isNotNull();
        TransactionalEventListener ann = listenerMethod.getAnnotation(TransactionalEventListener.class);
        assertThat(ann.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        assertThat(ann.fallbackExecution()).isTrue();
        assertThat(listenerMethod.isAnnotationPresent(EventListener.class)).isFalse();
    }

    // ------------------------------------------------------------------ helpers

    private static AssistantModelSetting setting(String allowUserSwitch, String switchScope) {
        AssistantModelSetting row = new AssistantModelSetting();
        row.setId(1L);
        row.setTenantId(TENANT);
        row.setAssistantDefaultConfigId(10L);
        row.setAllowUserSwitch(allowUserSwitch);
        row.setSwitchScope(switchScope);
        return row;
    }

    private static AiConfigVo selectableVo(long configId) {
        AiConfigVo vo = new AiConfigVo();
        vo.setConfigId(configId);
        vo.setTenantId(TENANT);
        vo.setProvider("MINIMAX");
        vo.setModelName("M" + configId);
        vo.setUseType("CHAT");
        vo.setEnabled("1");
        vo.setSelectable(true);
        return vo;
    }

    private static AiConfig rawConfig(String enabled, String useType, String apiFormat) {
        AiConfig config = new AiConfig();
        config.setConfigId(1L);
        config.setTenantId(TENANT);
        config.setEnabled(enabled);
        config.setUseType(useType);
        config.setApiFormat(apiFormat);
        return config;
    }

    private static AiConfig patch(String enabled, String useType, String apiFormat) {
        AiConfig config = new AiConfig();
        config.setEnabled(enabled);
        config.setUseType(useType);
        config.setApiFormat(apiFormat);
        return config;
    }

    private Object newListener() {
        Class<?> clazz;
        try {
            clazz = Class.forName(LISTENER_CLASS);
        } catch (ClassNotFoundException e) {
            fail("AssistantModelScopeAutoAppendListener 尚未实现");
            return null;
        }
        for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
            Class<?>[] types = ctor.getParameterTypes();
            if (types.length != 2) {
                continue;
            }
            Object[] args = new Object[2];
            boolean matched = true;
            for (int i = 0; i < 2; i++) {
                if (types[i].isAssignableFrom(IAiConfigService.class)) {
                    args[i] = aiConfigService;
                } else if (types[i].isAssignableFrom(AssistantModelSettingService.class)) {
                    args[i] = settingService;
                } else {
                    matched = false;
                    break;
                }
            }
            if (!matched) {
                continue;
            }
            ctor.setAccessible(true);
            try {
                return ctor.newInstance(args);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
        fail("AssistantModelScopeAutoAppendListener 缺少 (IAiConfigService, AssistantModelSettingService) 构造器");
        return null;
    }

    private static Object newEvent(String tenantId, Long configId) {
        Class<?> clazz;
        try {
            clazz = Class.forName(EVENT_CLASS);
        } catch (ClassNotFoundException e) {
            fail("AiConfigEnabledEvent 尚未实现");
            return null;
        }
        try {
            return clazz.getConstructor(String.class, Long.class).newInstance(tenantId, configId);
        } catch (ReflectiveOperationException e) {
            fail("AiConfigEnabledEvent 缺少 (String, Long) 构造器：" + e);
            return null;
        }
    }

    private static void fire(Object listener, Object event) {
        Method listenerMethod = null;
        for (Method candidate : listener.getClass().getDeclaredMethods()) {
            if (candidate.isAnnotationPresent(TransactionalEventListener.class)
                || candidate.isAnnotationPresent(EventListener.class)) {
                listenerMethod = candidate;
                break;
            }
        }
        if (listenerMethod == null) {
            fail("监听方法缺少 @TransactionalEventListener");
            return;
        }
        listenerMethod.setAccessible(true);
        try {
            listenerMethod.invoke(listener, event);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static boolean invokeChatReadyRow(String enabled, String useType, String apiFormat) {
        Method method;
        try {
            method = AiConfigServiceImpl.class.getDeclaredMethod(
                "chatReadyRow", String.class, String.class, String.class);
        } catch (NoSuchMethodException e) {
            fail("AiConfigServiceImpl.chatReadyRow 尚未实现");
            return false;
        }
        method.setAccessible(true);
        try {
            return (Boolean) method.invoke(null, enabled, useType, apiFormat);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static boolean invokeBecameEnabledChat(AiConfig origin, AiConfig patch) {
        Method method;
        try {
            method = AiConfigServiceImpl.class.getDeclaredMethod(
                "becameEnabledChat", AiConfig.class, AiConfig.class);
        } catch (NoSuchMethodException e) {
            fail("AiConfigServiceImpl.becameEnabledChat 尚未实现");
            return false;
        }
        method.setAccessible(true);
        try {
            return (Boolean) method.invoke(null, origin, patch);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
