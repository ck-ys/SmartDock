package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 新建租户时补五行开关、全部按关、重复调用不重复插。
 *
 * <p>变异验证（2026-12-14）：把 CLOSED 改成 OPEN → 「全部按关」变红；去掉 existing 判断 → 「已有行不重复插」变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleTenantProvisioningHandlerTest {

    private final SysModuleMapper mapper = mock(SysModuleMapper.class);
    private final ModuleTenantProvisioningHandler handler = new ModuleTenantProvisioningHandler(mapper);

    @Test
    void 新租户_补满五行_全部按关_显式写租户() {
        when(mapper.selectByTenant(anyString())).thenReturn(List.of());

        handler.provision("979001");

        ArgumentCaptor<SysModule> rows = ArgumentCaptor.forClass(SysModule.class);
        verify(mapper, times(5)).insertRow(rows.capture());
        assertEquals(ModuleRegistry.moduleKeys(), rows.getAllValues().stream().map(SysModule::getModuleKey).toList());
        Set<Long> ids = new HashSet<>();
        for (SysModule row : rows.getAllValues()) {
            assertEquals("979001", row.getTenantId(), "调用方线程上没有租户上下文，必须显式写");
            assertEquals(ModuleGateImpl.CLOSED, row.getStatus(), "新租户从零开始：要哪个开哪个");
            assertEquals(0L, row.getVersion());
            assertNotNull(row.getId(), "主键要自己生成（IdWorker）");
            ids.add(row.getId());
        }
        assertEquals(5, ids.size(), "五行主键不能撞");
    }

    @Test
    void 已有两行_只补缺的三行_不动已有的() {
        when(mapper.selectByTenant("979002")).thenReturn(List.of(row("profile", "0"), row("risk", "0")));

        handler.provision("979002");

        ArgumentCaptor<SysModule> rows = ArgumentCaptor.forClass(SysModule.class);
        verify(mapper, times(3)).insertRow(rows.capture());
        assertEquals(List.of("billing", "mission", "file_security"),
            rows.getAllValues().stream().map(SysModule::getModuleKey).toList());
        verify(mapper, never()).updateStatus(anyLong(), anyString(), any());
    }

    @Test
    void 五行都齐_什么都不插() {
        when(mapper.selectByTenant("979003")).thenReturn(
            ModuleRegistry.moduleKeys().stream().map(k -> row(k, "1")).toList());

        handler.provision("979003");

        verify(mapper, never()).insertRow(any());
    }

    @Test
    void 是核心初始化器_排在最前面() {
        assertTrue(handler instanceof TenantCoreProvisioner, "建租户事务里由 TenantCoreProvisioners 统一调它");
        assertEquals(0, handler.order(), "模块开关行要先于其它核心数据建好");
    }

    private static SysModule row(String key, String status) {
        SysModule row = new SysModule();
        row.setTenantId("x");
        row.setModuleKey(key);
        row.setStatus(status);
        return row;
    }
}
