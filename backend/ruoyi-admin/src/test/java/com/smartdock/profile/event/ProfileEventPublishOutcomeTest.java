package com.smartdock.profile.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.analytics.engine.AnalyticsRollupTrigger;
import com.smartdock.analytics.mapper.AnalyticsVisitorFirstSeenMapper;
import com.smartdock.profile.engine.ProfileEngineConfigService;
import com.smartdock.profile.engine.ProfileRecalcTrigger;
import com.smartdock.profile.identity.ProfileIdentityService;
import com.smartdock.profile.mapper.ProfileEventMapper;
import com.smartdock.profile.protocol.ProfileSchemaService;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 事件发布门面的模块闸：画像关闭时 publish 返回 false 但**不写任何表**——
 * 「模块关闭」不能被误判成幂等重复。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProfileEventPublishOutcomeTest {

    private static final String A = "000000";

    @Mock
    private ProfileEventMapper eventMapper;

    @Mock
    private ProfileEngineConfigService configService;

    @Mock
    private ProfileSchemaService schemaService;

    @Mock
    private ProfileIdentityService identityService;

    @Mock
    private ProfileRecalcTrigger recalcTrigger;

    @Mock
    private AnalyticsRollupTrigger rollupTrigger;

    @Mock
    private AnalyticsVisitorFirstSeenMapper firstSeenMapper;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private ProfileEventServiceImpl service;

    @BeforeAll
    static void seedPureUnitTestInfrastructure() {
        org.springframework.context.ConfigurableApplicationContext ctx =
            Mockito.mock(org.springframework.context.ConfigurableApplicationContext.class);
        org.springframework.core.env.ConfigurableEnvironment env =
            Mockito.mock(org.springframework.core.env.ConfigurableEnvironment.class);
        Mockito.when(env.getProperty("tenant.enable")).thenReturn("true");
        Mockito.when(ctx.getEnvironment()).thenReturn(env);
        Mockito.when(ctx.getBean(org.springframework.core.env.Environment.class)).thenReturn(env);
        Mockito.when(ctx.getBean(ObjectMapper.class)).thenReturn(new ObjectMapper());
        new SpringUtils().setApplicationContext(ctx);
    }

    @BeforeEach
    void stubHappyPath() {
        when(schemaService.validate(any(), any(), any(), any(), any(), any(), any())).thenReturn(List.of());
        when(identityService.resolveAndLink(any(), any(), any(), any(), any())).thenReturn("u-1");
        when(eventMapper.insertIgnore(any(ProfileEvent.class))).thenReturn(1);
        TenantHelper.setDynamic(A);
    }

    @AfterEach
    void unbindTenant() {
        TenantHelper.clearDynamic();
    }

    @Test
    void 画像关着时_publish返回false且不写任何表() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(false);

        assertFalse(service.publish(bo()));

        verify(eventMapper, never()).insertIgnore(any(ProfileEvent.class));
        verify(identityService, never()).resolveAndLink(any(), any(), any(), any(), any());
    }

    @Test
    void 画像开着的正常事件照旧受理() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(true);

        assertTrue(service.publish(bo()));

        verify(eventMapper).insertIgnore(any(ProfileEvent.class));
    }

    @Test
    void 画像关着时_outcome是MODULE_DISABLED而不是DUPLICATE() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(false);

        assertEquals(ProfilePublishOutcome.MODULE_DISABLED, service.publishWithOutcome(bo()));

        verify(eventMapper, never()).insertIgnore(any(ProfileEvent.class));
    }

    @Test
    void 重复投递时_outcome是DUPLICATE_且publish仍返回false() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(true);
        when(eventMapper.insertIgnore(any(ProfileEvent.class))).thenReturn(0);

        assertEquals(ProfilePublishOutcome.DUPLICATE, service.publishWithOutcome(bo()));
        assertFalse(service.publish(bo()));
    }

    @Test
    void 模块开着时_outcome是ACCEPTED() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(true);

        assertEquals(ProfilePublishOutcome.ACCEPTED, service.publishWithOutcome(bo()));
    }

    @Test
    void 静默发布在模块关闭时同样不写表并返回false() {
        when(moduleGate.isEnabled(A, ModuleKeys.PROFILE)).thenReturn(false);

        assertFalse(service.publishQuiet(bo()));

        verify(eventMapper, never()).insertIgnore(any(ProfileEvent.class));
    }

    private static ProfileEventBo bo() {
        ProfileEventBo bo = new ProfileEventBo();
        bo.setEventName("order.paid");
        bo.setEventUid("outcome:order:1");
        bo.setSubjectId("u-1");
        return bo;
    }
}
