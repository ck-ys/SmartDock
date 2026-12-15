package org.dromara.test.assistant;

import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.assistant.service.AssistantCoreProvisioner;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 平台转向 B2（2026-12-14）：新租户助手初始化钩子（{@code TenantCoreProvisioner}）。
 *
 * <p>钉住三件事：新租户插一行 {@code enabled='1'} 且 tenant 显式赋值；已有行不覆盖（幂等）；
 * 读/写异常原样上抛——让建租户事务整体回滚，不允许「助手没初始化但租户建成功」。</p>
 */
@Tag("local")
class AssistantCoreProvisionerTest {

    private final AssistantConfigMapper configMapper = mock(AssistantConfigMapper.class);
    private final AssistantCoreProvisioner provisioner = new AssistantCoreProvisioner(configMapper);

    @Test
    void 新租户插入一行且显式赋租户与enabled一() {
        when(configMapper.selectById("t-new")).thenReturn(null);

        provisioner.provision("t-new");

        ArgumentCaptor<AssistantConfig> captor = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(configMapper).insert(captor.capture());
        AssistantConfig inserted = captor.getValue();
        assertEquals("t-new", inserted.getTenantId(), "租户必须显式赋值（建租户线程没有租户上下文）");
        assertEquals("1", inserted.getEnabled(), "新租户助手默认开启");
        assertEquals(100, provisioner.order(), "排在建租户钩子中段（order=100）");
    }

    @Test
    void 已有配置行时不再插入() {
        when(configMapper.selectById("t-old")).thenReturn(new AssistantConfig());

        provisioner.provision("t-old");

        verify(configMapper, never()).insert(any(AssistantConfig.class));
    }

    @Test
    void 查询异常原样上抛让建租户整体回滚() {
        when(configMapper.selectById("t-bad")).thenThrow(new ServiceException("db down"));

        ServiceException ex = assertThrows(ServiceException.class, () -> provisioner.provision("t-bad"));

        assertTrue(ex.getMessage().contains("db down"), "异常不得被吞成日志");
        verify(configMapper, never()).insert(any(AssistantConfig.class));
    }
}
