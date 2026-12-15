package com.smartdock.shared.module.domain;

import com.smartdock.shared.module.domain.ModuleSwitchPlanner.Change;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 开关的算账规则：依赖闭包、幂等、先关后开的顺序，任何时候都不会把依赖弄坏。
 *
 * <p>最后两条用例把 32 种状态全部穷举（单步开关 640 种组合；任意两个状态之间的切换 1024 对），
 * 每一步落下去之后都断言「依赖违例不新增」——不是只挑几个例子。</p>
 *
 * <p>变异验证（2026-12-14）：去掉「打开时不带连带就拒绝」那段 → 两条拒绝用例变红；
 * 把 planTarget 的先关后开改成先开后关 → 穷举用例里「关画像压着任务」的中间态变红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleSwitchPlannerTest {

    private static final List<String> KEYS = ModuleRegistry.moduleKeys();

    /** 全部模块先关，再把点名的打开 */
    private static Map<String, Boolean> state(String... openKeys) {
        Map<String, Boolean> state = ModuleSwitchPlanner.allClosed();
        for (String key : openKeys) {
            state.put(key, true);
        }
        return state;
    }

    private static List<String> keys(List<Change> changes) {
        List<String> out = new ArrayList<>();
        for (Change c : changes) {
            out.add(c.moduleKey() + (c.enable() ? ":on" : ":off"));
        }
        return out;
    }

    /** 状态里的依赖违例，每条形如 mission→profile（开着的模块依赖一个关着的模块） */
    private static Set<String> violations(Map<String, Boolean> state) {
        Set<String> out = new TreeSet<>();
        for (ModuleDef def : ModuleRegistry.all()) {
            if (!ModuleSwitchPlanner.isOpen(state, def.key())) {
                continue;
            }
            for (String dep : def.dependsOn()) {
                if (!ModuleSwitchPlanner.isOpen(state, dep)) {
                    out.add(def.key() + "→" + dep);
                }
            }
        }
        return out;
    }

    @Test
    void 开任务_画像没开_不带连带_拒绝并点名画像() {
        ServiceException ex = assertThrows(ServiceException.class,
            () -> ModuleSwitchPlanner.planSwitch(state(), ModuleKeys.MISSION, true, false));
        assertTrue(ex.getMessage().contains("「画像」"), ex.getMessage());
        assertTrue(ex.getMessage().contains("连带"), "要告诉用户有「连带打开」这条路：" + ex.getMessage());
    }

    @Test
    void 开任务_带连带_先开画像再开任务() {
        assertEquals(List.of("profile:on", "mission:on"), keys(
            ModuleSwitchPlanner.planSwitch(state(), ModuleKeys.MISSION, true, true)));
    }

    @Test
    void 开文件安全_连带_只开风控_不动别的() {
        assertEquals(List.of("risk:on", "file_security:on"), keys(
            ModuleSwitchPlanner.planSwitch(state(), ModuleKeys.FILE_SECURITY, true, true)));
    }

    @Test
    void 状态本来就是这样_返回空_什么都不动() {
        assertEquals(List.of(), ModuleSwitchPlanner.planSwitch(state(ModuleKeys.PROFILE), ModuleKeys.PROFILE, true, true));
        assertEquals(List.of(), ModuleSwitchPlanner.planSwitch(state(), ModuleKeys.PROFILE, false, true));
        // 依赖已满足时，开任务只需要动任务自己
        assertEquals(List.of("mission:on"), keys(
            ModuleSwitchPlanner.planSwitch(state(ModuleKeys.PROFILE), ModuleKeys.MISSION, true, false)));
    }

    @Test
    void 关画像_任务还开着_不带连带_拒绝并点名任务() {
        ServiceException ex = assertThrows(ServiceException.class,
            () -> ModuleSwitchPlanner.planSwitch(state(ModuleKeys.PROFILE, ModuleKeys.MISSION), ModuleKeys.PROFILE, false, false));
        assertTrue(ex.getMessage().contains("「任务」"), ex.getMessage());
        assertTrue(ex.getMessage().contains("连带"), ex.getMessage());
    }

    @Test
    void 关画像_带连带_先关下游的任务再关自己() {
        assertEquals(List.of("mission:off", "profile:off"), keys(
            ModuleSwitchPlanner.planSwitch(state(ModuleKeys.PROFILE, ModuleKeys.MISSION), ModuleKeys.PROFILE, false, true)));
    }

    @Test
    void 关风控_下游没开_只关自己() {
        assertEquals(List.of("risk:off"), keys(
            ModuleSwitchPlanner.planSwitch(state(ModuleKeys.RISK), ModuleKeys.RISK, false, false)));
    }

    @Test
    void 目标里出现依赖违例_直接拒绝() {
        Map<String, Boolean> bad = ModuleSwitchPlanner.allClosed();
        bad.put(ModuleKeys.MISSION, true);
        ServiceException ex = assertThrows(ServiceException.class,
            () -> ModuleSwitchPlanner.planTarget(ModuleSwitchPlanner.allClosed(), bad));
        assertTrue(ex.getMessage().contains("不能只开前者"), ex.getMessage());
    }

    @Test
    void 全开到全关_从最下游往上游() {
        assertEquals(List.of("file_security:off", "mission:off", "risk:off", "billing:off", "profile:off"),
            keys(ModuleSwitchPlanner.planTarget(state(KEYS.toArray(new String[0])), ModuleSwitchPlanner.allClosed())));
    }

    @Test
    void 推荐组合_只开画像和任务() {
        Map<String, Boolean> target = ModuleSwitchPlanner.presetTarget(ModuleSwitchPlanner.PRESET_MINIMAL);
        assertEquals(state(ModuleKeys.PROFILE, ModuleKeys.MISSION), target);
        assertEquals(ModuleSwitchPlanner.allClosed(), ModuleSwitchPlanner.presetTarget(ModuleSwitchPlanner.PRESET_CLOSE_ALL));
        // 全关 → 推荐组合：只动两个
        assertEquals(List.of("profile:on", "mission:on"),
            keys(ModuleSwitchPlanner.planTarget(ModuleSwitchPlanner.allClosed(), target)));
    }

    @Test
    void 未知组合名_直接报错_不能静默当成全部关闭() {
        assertThrows(IllegalArgumentException.class, () -> ModuleSwitchPlanner.presetTarget(""));
        assertThrows(IllegalArgumentException.class, () -> ModuleSwitchPlanner.presetTarget("MINIMAL "));
        assertThrows(IllegalArgumentException.class, () -> ModuleSwitchPlanner.presetTarget("CLOSE_EVERYTHING"));
    }

    @Test
    void 还开着的下游_决定现在能不能单独关() {
        assertEquals(List.of(ModuleKeys.MISSION),
            ModuleSwitchPlanner.openDependents(state(ModuleKeys.PROFILE, ModuleKeys.MISSION), ModuleKeys.PROFILE));
        assertEquals(List.of(),
            ModuleSwitchPlanner.openDependents(state(ModuleKeys.PROFILE), ModuleKeys.PROFILE));
    }

    @Test
    void 库里已有违例时_不相关的开关照常放行_也不新增违例() {
        Map<String, Boolean> broken = state(ModuleKeys.MISSION);   // 任务开着、画像关着：本不该出现的状态
        assertEquals(Set.of("mission→profile"), violations(broken));

        assertEquals(List.of("billing:on"), keys(ModuleSwitchPlanner.planSwitch(broken, ModuleKeys.BILLING, true, false)),
            "开计费和那条违例无关，不该被它挡住");
        assertEquals(List.of("risk:on", "file_security:on"),
            keys(ModuleSwitchPlanner.planSwitch(broken, ModuleKeys.FILE_SECURITY, true, true)));
        assertEquals(List.of("profile:on"), keys(ModuleSwitchPlanner.planSwitch(broken, ModuleKeys.PROFILE, true, false)),
            "打开被依赖的画像，顺手把违例修好");
        assertEquals(List.of("mission:off"), keys(ModuleSwitchPlanner.planSwitch(broken, ModuleKeys.MISSION, false, false)),
            "关掉违例里的依赖者");
        assertEquals(List.of("risk:on"), keys(ModuleSwitchPlanner.planSwitch(broken, ModuleKeys.RISK, true, false)));
    }

    @Test
    void 穷举全部状态_每一步落下去依赖违例都不新增() {
        int planned = 0;
        int refused = 0;
        int validStarts = 0;
        for (int mask = 0; mask < (1 << KEYS.size()); mask++) {
            Map<String, Boolean> current = ModuleSwitchPlanner.allClosed();
            for (int bit = 0; bit < KEYS.size(); bit++) {
                current.put(KEYS.get(bit), (mask & (1 << bit)) != 0);
            }
            Set<String> before = violations(current);
            if (before.isEmpty()) {
                validStarts++;
            }
            for (String key : KEYS) {
                for (boolean open : new boolean[]{true, false}) {
                    for (boolean cascade : new boolean[]{true, false}) {
                        List<Change> changes;
                        try {
                            changes = ModuleSwitchPlanner.planSwitch(current, key, open, cascade);
                        } catch (ServiceException e) {
                            // 只有「不带连带 + 依赖不满足」才允许拒绝；带连带永远给得出方案
                            assertFalse(cascade, "带连带时不该拒绝，却拒了：" + e.getMessage());
                            boolean needsCascade = open
                                ? !ModuleRegistry.transitiveDependencies(key).stream().allMatch(current::get)
                                : !ModuleSwitchPlanner.openDependents(current, key).isEmpty();
                            assertTrue(needsCascade, "依赖没问题却被拒绝：" + e.getMessage());
                            refused++;
                            continue;
                        }
                        Map<String, Boolean> after = new HashMap<>(current);
                        for (Change change : changes) {
                            after.put(change.moduleKey(), change.enable());
                            assertTrue(before.containsAll(violations(after)),
                                "中间态新增了依赖违例：" + violations(after) + "（原状态 " + before + "，正在 " + change + "）");
                        }
                        assertEquals(open, after.get(key), "目标模块最后必须是想要的状态：" + key);
                        // 只许动目标模块和它的依赖闭包 / 下游闭包，别的模块一格都不能动
                        List<String> reach = open
                            ? ModuleRegistry.transitiveDependencies(key)
                            : ModuleRegistry.transitiveDependents(key);
                        for (String other : KEYS) {
                            if (other.equals(key) || reach.contains(other)) {
                                continue;
                            }
                            assertEquals(current.get(other), after.get(other), "不该被动到的模块被动了：" + other);
                        }
                        // 目标是「打开」且起点合法：最后必须真的合法（不是靠「原来就违例」蒙混过去）
                        if (open && before.isEmpty()) {
                            assertTrue(violations(after).isEmpty(), "打开之后出现了依赖违例：" + violations(after));
                        }
                        planned++;
                    }
                }
            }
        }
        // 32 种状态 × 5 个模块 × 开/关 × 连带/不连带 = 640 种组合，一种都不能漏
        assertEquals(640, planned + refused, "穷举范围不对");
        // 会拒绝的恰好 32 种：开任务缺画像 8 + 开文件安全缺风控 8 + 关画像压着任务 8 + 关风控压着文件安全 8
        // （「目标模块已经是想要的状态」时直接返回空，不算拒绝，所以每个方向是 8 不是 16）
        assertEquals(32, refused, "拒绝的次数变了——要么依赖图变了，要么拒绝条件写宽/写窄了");
        // 32 种状态里合法的只有 18 种：任务开而画像关 8 种、文件安全开而风控关 8 种非法，两者重叠 2 种 → 非法 14 种
        assertEquals(18, validStarts);
    }

    @Test
    void 穷举_任意两个状态之间切换_先关后开_不多动_中途不新增违例() {
        int switched = 0;
        for (int from = 0; from < (1 << KEYS.size()); from++) {
            for (int to = 0; to < (1 << KEYS.size()); to++) {
                Map<String, Boolean> current = ModuleSwitchPlanner.allClosed();
                Map<String, Boolean> target = ModuleSwitchPlanner.allClosed();
                for (int bit = 0; bit < KEYS.size(); bit++) {
                    current.put(KEYS.get(bit), (from & (1 << bit)) != 0);
                    target.put(KEYS.get(bit), (to & (1 << bit)) != 0);
                }
                if (!violations(target).isEmpty()) {
                    assertThrows(ServiceException.class, () -> ModuleSwitchPlanner.planTarget(current, target),
                        "目标本身违例必须拒绝：from=" + from + " to=" + to);
                    continue;
                }
                List<Change> changes = ModuleSwitchPlanner.planTarget(current, target);
                Set<String> before = violations(current);
                Map<String, Boolean> after = new HashMap<>(current);
                boolean closing = true;
                for (Change change : changes) {
                    assertTrue(closing || change.enable(), "必须先关后开");
                    closing = closing && !change.enable();
                    after.put(change.moduleKey(), change.enable());
                    assertTrue(before.containsAll(violations(after)), "中途新增了依赖违例：from=" + from + " to=" + to);
                }
                assertEquals(target, after);
                assertTrue(violations(after).isEmpty(), "合法的目标状态落完必须合法");
                int expected = 0;
                for (String key : KEYS) {
                    if (!current.get(key).equals(target.get(key))) {
                        expected++;
                    }
                }
                assertEquals(expected, changes.size(), "只改有差异的模块");
                switched++;
            }
        }
        assertEquals(18 * 32, switched, "合法目标 18 种 × 任意起点 32 种");
    }
}
