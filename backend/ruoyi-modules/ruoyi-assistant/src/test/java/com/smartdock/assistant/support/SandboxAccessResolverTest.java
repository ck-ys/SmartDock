package com.smartdock.assistant.support;

import com.smartdock.shared.deployment.service.DeploymentService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SandboxAccessResolverTest {

    @Mock
    private PlatformAdminResolver platformAdminResolver;
    @Mock
    private DeploymentService deploymentService;

    private SandboxAccessResolver resolver() {
        return new SandboxAccessResolver(platformAdminResolver, deploymentService);
    }

    @Test
    void Solo与Shared形态部署owner只读_普通成员与租户管理员403() {
        when(deploymentService.isOwnerOnlyMode()).thenReturn(true);
        when(deploymentService.isOwner(20L)).thenReturn(true);
        when(deploymentService.isOwner(21L)).thenReturn(false);
        SandboxAccessResolver.Access owner = resolver().resolve(20L);
        assertThat(owner.canRead()).isTrue();
        assertThat(owner.canWrite()).isFalse();
        SandboxAccessResolver.Access other = resolver().resolve(21L);
        assertThat(other.canRead()).isFalse();
        assertThat(other.canWrite()).isFalse();
        // 即使权限串 / 平台管理员判据给了，owner-only 形态下的非 owner 也不能读写
        when(platformAdminResolver.isPlatformAdmin(21L)).thenReturn(true);
        SandboxAccessResolver.Access other2 = resolver().resolve(21L);
        assertThat(other2.canRead()).isFalse();
        assertThat(other2.canWrite()).isFalse();
    }

    @Test
    void Org形态平台管理员可读可写_普通成员不可见() {
        when(deploymentService.isOwnerOnlyMode()).thenReturn(false);
        when(platformAdminResolver.isPlatformAdmin(30L)).thenReturn(true);
        when(platformAdminResolver.isPlatformAdmin(31L)).thenReturn(false);
        SandboxAccessResolver.Access admin = resolver().resolve(30L);
        assertThat(admin.canRead()).isTrue();
        assertThat(admin.canWrite()).isTrue();
        SandboxAccessResolver.Access member = resolver().resolve(31L);
        assertThat(member.canRead()).isFalse();
        assertThat(member.canWrite()).isFalse();
    }

    @Test
    void 平台超管可读可写() {
        SandboxAccessResolver.Access sup = resolver().resolve(1L);
        assertThat(sup.canRead()).isTrue();
        assertThat(sup.canWrite()).isTrue();
    }

    @Test
    void 部署形态读取失败时failClosed() {
        when(deploymentService.isOwnerOnlyMode()).thenThrow(new RuntimeException("db down"));
        SandboxAccessResolver.Access access = resolver().resolve(30L);
        assertThat(access.canRead()).isFalse();
        assertThat(access.canWrite()).isFalse();
    }
}
