package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.McpServer;
import com.smartdock.assistant.mapper.McpCallLogMapper;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.McpServerConfigService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 外部工具（MCP）的平台级写口必须认「平台管理员」（账号 1 或部署 owner），不能只认账号 1（2026-12-15 终审 glm54 P1-1）。
 *
 * <p>首启建出来的 owner 是雪花 ID（不是 1），权限下发为 *:*:* 且 @OwnerOnly 放行；但控制器内层
 * {@code LoginHelper.isSuperAdmin()} 只认 1 → 新装环境 owner 配不了任何外部服务。</p>
 *
 * @author smartdock
 */
@Tag("local")
class AssistantMcpPlatformAdminTest {

    private static final long OWNER = 7L;

    private final McpServerConfigService mcpService = mock(McpServerConfigService.class);
    private final McpCallLogMapper callLogMapper = mock(McpCallLogMapper.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
    private final AssistantMcpController controller = new AssistantMcpController(mcpService, callLogMapper, configService, scopeResolver);

    @Test
    void 部署owner_能保存外部服务() {
        when(scopeResolver.resolve()).thenReturn(new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, "000000", OWNER, true, true));
        try (MockedStatic<LoginHelper> login = org.mockito.Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(OWNER);
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);
            assertDoesNotThrow(() -> controller.save(new McpServer()),
                "部署 owner 拥有 *:*:* 且过 @OwnerOnly，内层不该再按账号 1 拒绝");
        }
        verify(mcpService).save(any(McpServer.class));
    }

    @Test
    void 普通成员_仍不能保存外部服务() {
        when(scopeResolver.resolve()).thenReturn(new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, "000000", 9L, false, false));
        try (MockedStatic<LoginHelper> login = org.mockito.Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(9L);
            login.when(LoginHelper::isSuperAdmin).thenReturn(false);
            assertThrows(ServiceException.class, () -> controller.save(new McpServer()));
        }
        verify(mcpService, never()).save(any());
    }
}
