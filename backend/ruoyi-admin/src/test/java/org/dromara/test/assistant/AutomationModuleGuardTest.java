package org.dromara.test.assistant;

import com.smartdock.assistant.service.AutomationModuleGuard;
import com.smartdock.shared.module.domain.ModuleGate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 平台转向 B2（2026-12-14）：自动化引用了已关模块 → 暂停判定的纯函数与判定缝。
 *
 * <p>钉住：①逗号串解析只认五个业务模块且去重；②并集不丢已用模块；③第一个关闭的模块
 * 被选中（暂停原因稳定）；④人话名与可读错误文案（手动运行报错不许 500）。</p>
 */
@Tag("local")
class AutomationModuleGuardTest {

    private final ModuleGate gate = mock(ModuleGate.class);
    private final AutomationModuleGuard guard = new AutomationModuleGuard(gate);

    @Test
    void 解析只认五个模块并去重忽略脏值() {
        assertEquals(List.of("profile", "mission"),
            AutomationModuleGuard.parse(" profile, mission ,profile,core,bogus, "));
        assertEquals(List.of(), AutomationModuleGuard.parse(null));
        assertEquals(List.of(), AutomationModuleGuard.parse("  "));
        assertEquals(List.of(), AutomationModuleGuard.parse("dcs,core"));
    }

    @Test
    void 并集保留已有顺序并追加新模块() {
        assertEquals("profile,mission", AutomationModuleGuard.merge("profile", Set.of("mission")));
        assertEquals("profile,mission", AutomationModuleGuard.merge("profile,mission", Set.of("mission")));
        assertEquals("mission", AutomationModuleGuard.merge(null, Set.of("mission")));
        assertNull(AutomationModuleGuard.merge(null, Set.of()));
        assertNull(AutomationModuleGuard.merge("bogus", Set.of()), "未知值不扩散");
    }

    @Test
    void 列表展示用关闭模块集合_读失败按全部可用() {
        when(gate.statusByModule("t1")).thenReturn(Map.of(
            "profile", true, "billing", false, "risk", false, "mission", true, "file_security", false));
        assertEquals(Set.of("billing", "risk", "file_security"), guard.closedModules("t1"),
            "只返回关着的业务模块，开着的和 core 不算");

        when(gate.statusByModule("t2")).thenThrow(new IllegalStateException("db down"));
        assertEquals(Set.of(), guard.closedModules("t2"),
            "读失败按全部可用（展示口径 fail-open，不把模板全标灰）");
    }

    @Test
    void 第一个关闭的模块作为暂停原因() {
        when(gate.isEnabled("t1", "profile")).thenReturn(true);
        when(gate.isEnabled("t1", "mission")).thenReturn(false);

        assertEquals("mission", guard.firstClosedModule("t1", "profile,mission"));
        assertNull(guard.firstClosedModule("t1", null), "没用过模块的自动化不受影响");
        assertNull(guard.firstClosedModule("t1", ""), "空串不受影响");

        when(gate.isEnabled("t1", "profile")).thenReturn(false);
        assertEquals("profile", guard.firstClosedModule("t1", "profile,mission"), "按 used_modules 顺序取第一个");
    }

    @Test
    void 人话名与暂停错误可读() {
        assertEquals("任务", AutomationModuleGuard.labelOf("mission"));
        assertEquals("画像与分析", AutomationModuleGuard.labelOf("profile"));
        String msg = AutomationModuleGuard.pausedMessage("mission");
        assertTrue(msg.contains("任务"), "错误里要说人话模块名");
        assertTrue(msg.contains("已关闭"), "要说清原因");
        assertTrue(msg.contains("已暂停"), "要说清当前状态");
        assertTrue(msg.contains("自动恢复"), "要给出路");
    }
}
