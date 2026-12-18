package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantSandboxConfigBo;
import com.smartdock.assistant.domain.model.AssistantSandboxConfig;
import com.smartdock.assistant.domain.vo.AssistantSandboxVo;
import com.smartdock.assistant.engine.runtime.RuntimeConfig;
import com.smartdock.assistant.engine.runtime.SandboxResourceConfig;
import com.smartdock.assistant.mapper.AssistantSandboxConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
@ExtendWith(MockitoExtension.class)
class AssistantSandboxConfigServiceTest {

    @Mock
    private AssistantSandboxConfigMapper mapper;

    @InjectMocks
    private AssistantSandboxConfigService service;

    @AfterEach
    void restoreDefaults() {
        SandboxResourceConfig.applyDefaults();
        RuntimeConfig.publishDiskLimitForTest(1024L * 1024 * 1024);
    }

    @Test
    void 无配置行时读取默认值并发布到进程内快照() {
        when(mapper.selectGlobal()).thenReturn(null);
        AssistantSandboxVo.ConfigVo vo = service.current();
        assertThat(vo.cpu()).isEqualTo(1);
        assertThat(vo.memoryMiB()).isEqualTo(512);
        assertThat(vo.diskWatchdogMiB()).isEqualTo(1024);
        assertThat(vo.diskSoftLimit()).isTrue();
        assertThat(vo.diskNote()).contains("软上限").contains("非硬配额");
        assertThat(vo.appliesToNewSandboxesOnly()).isTrue();
        assertThat(SandboxResourceConfig.resources()).containsEntry("cpu", "1").containsEntry("memory", "512Mi");
        assertThat(RuntimeConfig.scriptDiskLimitBytes()).isEqualTo(1024L * 1024 * 1024);
    }

    @Test
    void 读取已持久化配置并发布资源与看门狗上限() {
        AssistantSandboxConfig row = new AssistantSandboxConfig();
        row.setId(7L);
        row.setTenantId("000000");
        row.setCpu(2);
        row.setMemoryMiB(1024);
        row.setDiskWatchdogMiB(2048);
        row.setUpdateBy(9L);
        Date at = new Date(1700000000000L);
        row.setUpdateTime(at);
        when(mapper.selectGlobal()).thenReturn(row);
        AssistantSandboxVo.ConfigVo vo = service.current();
        assertThat(vo.cpu()).isEqualTo(2);
        assertThat(vo.memoryMiB()).isEqualTo(1024);
        assertThat(vo.diskWatchdogMiB()).isEqualTo(2048);
        assertThat(vo.updatedBy()).isEqualTo(9L);
        assertThat(vo.updatedAt()).isEqualTo(at);
        assertThat(SandboxResourceConfig.resources()).containsEntry("cpu", "2").containsEntry("memory", "1024Mi");
        assertThat(SandboxResourceConfig.diskLimitBytes()).isEqualTo(2048L * 1024 * 1024);
        assertThat(RuntimeConfig.scriptDiskLimitBytes()).isEqualTo(2048L * 1024 * 1024);
    }

    @Test
    void 保存校验范围并拒绝非法参数() {
        assertThatThrownBy(() -> service.save(new AssistantSandboxConfigBo(0, 512, 1024), 1L))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> service.save(new AssistantSandboxConfigBo(1, 64, 1024), 1L))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> service.save(new AssistantSandboxConfigBo(1, 512, 10), 1L))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> service.save(null, 1L))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(400);
        verifyNoInteractions(mapper);
    }

    @Test
    void 保存首次插入并记录操作人与时间_同时发布新参数只影响新建沙箱() {
        AssistantSandboxVo.ConfigVo vo = service.save(new AssistantSandboxConfigBo(3, 1536, 4096), 88L);
        ArgumentCaptor<AssistantSandboxConfig> cap = ArgumentCaptor.forClass(AssistantSandboxConfig.class);
        verify(mapper).upsertGlobal(cap.capture());
        verify(mapper, never()).selectGlobal();
        verify(mapper, never()).insert(any(AssistantSandboxConfig.class));
        verify(mapper, never()).updateById(any(AssistantSandboxConfig.class));
        AssistantSandboxConfig saved = cap.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo("000000");
        assertThat(saved.getCpu()).isEqualTo(3);
        assertThat(saved.getMemoryMiB()).isEqualTo(1536);
        assertThat(saved.getDiskWatchdogMiB()).isEqualTo(4096);
        assertThat(saved.getUpdateBy()).isEqualTo(88L);
        assertThat(saved.getUpdateTime()).isNotNull();
        assertThat(vo.cpu()).isEqualTo(3);
        assertThat(vo.updatedBy()).isEqualTo(88L);
        assertThat(vo.appliesToNewSandboxesOnly()).isTrue();
        assertThat(SandboxResourceConfig.resources()).containsEntry("cpu", "3").containsEntry("memory", "1536Mi");
        assertThat(RuntimeConfig.scriptDiskLimitBytes()).isEqualTo(4096L * 1024 * 1024);
    }

    @Test
    void 保存已有行也走原子upsert_避免先查后插竞态() {
        AssistantSandboxVo.ConfigVo vo = service.save(new AssistantSandboxConfigBo(4, 2048, 3072), 12L);
        ArgumentCaptor<AssistantSandboxConfig> cap = ArgumentCaptor.forClass(AssistantSandboxConfig.class);
        verify(mapper).upsertGlobal(cap.capture());
        verify(mapper, never()).selectGlobal();
        verify(mapper, never()).insert(any(AssistantSandboxConfig.class));
        verify(mapper, never()).updateById(any(AssistantSandboxConfig.class));
        AssistantSandboxConfig saved = cap.getValue();
        assertThat(saved.getTenantId()).isEqualTo("000000");
        assertThat(saved.getCpu()).isEqualTo(4);
        assertThat(saved.getMemoryMiB()).isEqualTo(2048);
        assertThat(saved.getDiskWatchdogMiB()).isEqualTo(3072);
        assertThat(saved.getUpdateBy()).isEqualTo(12L);
        assertThat(vo.cpu()).isEqualTo(4);
    }

    @Test
    void 保存成功提交后才发布进程内快照_事务未提交不生效() {
        SandboxResourceConfig.applyDefaults();
        when(mapper.upsertGlobal(any(AssistantSandboxConfig.class))).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.save(new AssistantSandboxConfigBo(2, 1024, 2048), 12L);
            assertThat(SandboxResourceConfig.resources()).containsEntry("cpu", "1").containsEntry("memory", "512Mi");
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            syncs.forEach(TransactionSynchronization::afterCommit);
            assertThat(SandboxResourceConfig.resources()).containsEntry("cpu", "2").containsEntry("memory", "1024Mi");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
