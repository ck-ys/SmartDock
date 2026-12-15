package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.ModuleDisabledException;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 状态读取的两条口径：给后台任务用的 isEnabled 读不到按「关」；给 HTTP 入口用的 requireEnabled 读不到明确报错。
 * 两条都是 fail-closed——绝不因为读不到状态就放行。
 *
 * <p>变异验证（2026-12-14）：把 isEnabled 的 catch 改成 return true → 「读库失败」变红；
 * 去掉 requireEnabled 里的空白租户分支 → 「租户上下文缺失」变红。</p>
 *
 * <p>另两个读口 {@code openTenantIds} / {@code version} 给跨租户后台任务和装配指纹用：读不到一律明确报错，
 * 不像 isEnabled 那样悄悄按关——那两个场景把「读不到」当成「没人开 / 没变过」会一行日志都不留。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleGateImplTest {

    private static final String T = "979000";

    private static final Map<String, Boolean> ALL_CLOSED = Map.of(
        "profile", false, "billing", false, "risk", false, "mission", false, "file_security", false);

    private final SysModuleMapper mapper = mock(SysModuleMapper.class);
    private final ModuleGateImpl gate = new ModuleGateImpl(mapper);

    @Test
    void core永远开着_不查库() {
        assertTrue(gate.isEnabled(T, ModuleKeys.CORE));
        assertTrue(gate.isEnabled(null, ModuleKeys.CORE));
        assertDoesNotThrow(() -> gate.requireEnabled(null, ModuleKeys.CORE));
        verifyNoInteractions(mapper);
    }

    @Test
    void 开着就放行_关着或没有那一行都按关() {
        when(mapper.selectStatus(T, ModuleKeys.BILLING)).thenReturn(ModuleGateImpl.OPEN);
        when(mapper.selectStatus(T, ModuleKeys.RISK)).thenReturn(ModuleGateImpl.CLOSED);
        when(mapper.selectStatus(T, ModuleKeys.PROFILE)).thenReturn(null);

        assertTrue(gate.isEnabled(T, ModuleKeys.BILLING));
        assertFalse(gate.isEnabled(T, ModuleKeys.RISK));
        assertFalse(gate.isEnabled(T, ModuleKeys.PROFILE), "没有那一行 = 关");

        assertDoesNotThrow(() -> gate.requireEnabled(T, ModuleKeys.BILLING));
        assertThrows(ModuleDisabledException.class, () -> gate.requireEnabled(T, ModuleKeys.RISK));
        assertThrows(ModuleDisabledException.class, () -> gate.requireEnabled(T, ModuleKeys.PROFILE));
    }

    @Test
    void 读库失败_后台口径按关_入口口径明确报错() {
        when(mapper.selectStatus(T, ModuleKeys.MISSION)).thenThrow(new IllegalStateException("connection refused"));

        assertFalse(gate.isEnabled(T, ModuleKeys.MISSION), "读不到状态不能当成开着");
        ModuleGateException ex = assertThrows(ModuleGateException.class, () -> gate.requireEnabled(T, ModuleKeys.MISSION));
        assertTrue(ex.getMessage().contains("mission"), ex.getMessage());
        assertEquals("MODULE_STATE_UNAVAILABLE", ModuleGateException.ERROR_CODE);
        when(mapper.selectByTenant(T)).thenThrow(new IllegalStateException("connection refused"));
        assertThrows(ModuleGateException.class, () -> gate.statusByModule(T));
    }

    @Test
    void 模块关着_异常里带上是哪个模块() {
        when(mapper.selectStatus(T, ModuleKeys.FILE_SECURITY)).thenReturn(ModuleGateImpl.CLOSED);
        ModuleDisabledException ex = assertThrows(ModuleDisabledException.class,
            () -> gate.requireEnabled(T, ModuleKeys.FILE_SECURITY));
        assertEquals(ModuleKeys.FILE_SECURITY, ex.getModuleKey());
        assertEquals(T, ex.getTenantId());
        assertEquals("MODULE_DISABLED", ModuleDisabledException.ERROR_CODE);
        assertTrue(ex.getMessage().contains("「文件安全」"), ex.getMessage());
    }

    @Test
    void 租户上下文缺失_一律按关() {
        for (String blank : new String[]{null, "", "  "}) {
            assertFalse(gate.isEnabled(blank, ModuleKeys.PROFILE), "租户=[" + blank + "]");
            assertThrows(ModuleDisabledException.class, () -> gate.requireEnabled(blank, ModuleKeys.PROFILE));
            assertThrows(ModuleDisabledException.class, () -> gate.requireEnabled(blank, ModuleKeys.FILE_SECURITY));
            assertEquals(ALL_CLOSED, gate.statusByModule(blank));
        }
        verifyNoInteractions(mapper);   // 没有租户上下文时不该去查库——查了就是跨租户读
    }

    @Test
    void 未知key_入口直接拒绝() {
        assertThrows(IllegalArgumentException.class, () -> gate.requireEnabled(T, "nope"));
        assertFalse(gate.isEnabled(T, "nope"));
    }

    @Test
    void 五个模块的状态一次给全_不认识的行忽略() {
        when(mapper.selectByTenant(T)).thenReturn(List.of(
            row(ModuleKeys.PROFILE, "0"), row(ModuleKeys.MISSION, "0"),
            row("bogus", "0"), row(ModuleKeys.RISK, "1")));

        Map<String, Boolean> state = gate.statusByModule(T);
        assertEquals(Map.of(
            "profile", true, "billing", false, "risk", false, "mission", true, "file_security", false), state);
        assertEquals(List.of("profile", "billing", "risk", "mission", "file_security"), List.copyOf(state.keySet()),
            "顺序 = 依赖顺序，前端直接按这个顺序画");
    }

    @Test
    void 某个模块开着的租户_给跨租户后台任务用_核心和拼错的key直接给空() {
        when(mapper.selectOpenTenantIds(ModuleKeys.PROFILE)).thenReturn(List.of("000000", "979000"));

        assertEquals(List.of("000000", "979000"), gate.openTenantIds(ModuleKeys.PROFILE));
        assertEquals(List.of(), gate.openTenantIds(ModuleKeys.CORE), "核心不算业务模块");
        assertEquals(List.of(), gate.openTenantIds("nope"));
        verify(mapper, times(1)).selectOpenTenantIds(ModuleKeys.PROFILE);
        verify(mapper, never()).selectOpenTenantIds(ModuleKeys.CORE);
    }

    @Test
    void 枚举开着的租户时读库失败_明确报错_不能悄悄当成没人开() {
        when(mapper.selectOpenTenantIds(ModuleKeys.PROFILE)).thenThrow(new IllegalStateException("connection refused"));

        ModuleGateException ex = assertThrows(ModuleGateException.class, () -> gate.openTenantIds(ModuleKeys.PROFILE));

        assertTrue(ex.getMessage().contains("profile"), ex.getMessage());
        assertEquals("MODULE_STATE_UNAVAILABLE", ModuleGateException.ERROR_CODE);
    }

    @Test
    void 版本号_五行加一求和_没有行就是0_没有租户不去查库() {
        when(mapper.sumVersion(T)).thenReturn(7L);
        when(mapper.sumVersion("979111")).thenReturn(0L);

        assertEquals(7L, gate.version(T));
        assertEquals(0L, gate.version("979111"), "五行都没有 = 0");
        assertEquals(0L, gate.version("  "), "没有租户上下文不去查库——查了就是跨租户读");
        verify(mapper, never()).sumVersion("  ");
    }

    @Test
    void 版本号读不出来_明确报错() {
        when(mapper.sumVersion(T)).thenThrow(new IllegalStateException("connection refused"));

        assertThrows(ModuleGateException.class, () -> gate.version(T));
    }

    private static SysModule row(String key, String status) {
        SysModule row = new SysModule();
        row.setTenantId(T);
        row.setModuleKey(key);
        row.setStatus(status);
        row.setVersion(2L);
        return row;
    }
}
