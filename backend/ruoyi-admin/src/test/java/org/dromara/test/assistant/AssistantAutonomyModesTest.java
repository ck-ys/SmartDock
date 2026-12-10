package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantAutonomyHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 沙箱欠账清点板 Q3-1（2026-12-10）：运行模式照 ZCode 四项。
 *
 * <p>先问 ask / 自主 self / 计划 plan / 完全访问 full；旧的 auto / once / fileauto 继续认，
 * 老前端不迁移也不放宽。这里钉住四件事：</p>
 * <ul>
 *   <li>新四项的放行面（ask 全问、self 只多放写文件＋同类确认、full 全放、plan 全问）；</li>
 *   <li>计划的闸：没确认前合上，确认后那一轮放开，新一轮消息重新合上；</li>
 *   <li>换档作废确认（不能在别的档里继承一次确认）；</li>
 *   <li>旧档位行为一个字不变。</li>
 * </ul>
 */
@Tag("local")
class AssistantAutonomyModesTest {

    private static final String TH = "th-q3-modes";

    @AfterEach
    void reset() {
        AssistantAutonomyHolder.set(TH, null);
    }

    @Test
    void askConfirmsEveryWriteTool() {
        AssistantAutonomyHolder.set(TH, "ask");
        assertEquals("ask", AssistantAutonomyHolder.level(TH));
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "先问：写文件也要问");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "create_task"), "先问：业务写也要问");
        assertFalse(AssistantAutonomyHolder.planGateActive(TH), "先问不是计划模式");
    }

    @Test
    void selfLetsFileToolsThroughAndAsksBusinessToolsOnce() {
        AssistantAutonomyHolder.set(TH, "self");
        assertEquals("self", AssistantAutonomyHolder.level(TH));
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "自主：写文件直接执行（可撤回）");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "edit_file"), "自主：改文件直接执行");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "create_task"), "自主：没确认过的业务写仍要问");

        AssistantAutonomyHolder.rememberApproved(TH, "create_task");

        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "create_task"), "自主：同类确认过一次就不再问");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "act_remind"), "按工具名记键，别的仍要问");
    }

    @Test
    void fullAllowsEverythingAndStillDoesNotTouchFilesThroughTheFileAutoDoor() {
        AssistantAutonomyHolder.set(TH, "full");
        assertEquals("full", AssistantAutonomyHolder.level(TH));
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "create_task"), "完全访问：业务写直接执行");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "完全访问：写文件直接执行");
        assertFalse(AssistantAutonomyHolder.fileAutoAllows(TH, "write_file"),
            "完全访问不是「自动改文件」：收尾卡不能把它的写文件记成 file_auto");
    }

    @Test
    void planBlocksWritesUntilTheUserConfirmsThatRoundsPlan() {
        AssistantAutonomyHolder.set(TH, "plan");
        assertEquals("plan", AssistantAutonomyHolder.level(TH));
        assertTrue(AssistantAutonomyHolder.planGateActive(TH), "计划：没确认前合上");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "计划：确认前写操作不放行");

        AssistantAutonomyHolder.markPlanConfirmed(TH);

        assertFalse(AssistantAutonomyHolder.planGateActive(TH), "确认后那一轮续跑要放行");

        AssistantAutonomyHolder.clearPlanConfirmed(TH);

        assertTrue(AssistantAutonomyHolder.planGateActive(TH), "新的一条消息重新要求先出计划");
    }

    @Test
    void switchingModeDropsAnyPlanConfirmation() {
        AssistantAutonomyHolder.set(TH, "plan");
        AssistantAutonomyHolder.markPlanConfirmed(TH);
        AssistantAutonomyHolder.set(TH, "full");

        AssistantAutonomyHolder.set(TH, "plan");

        assertTrue(AssistantAutonomyHolder.planGateActive(TH), "换档再切回来不能继承上一次确认");
    }

    @Test
    void planConfirmationOnlySticksInPlanMode() {
        AssistantAutonomyHolder.set(TH, "full");
        AssistantAutonomyHolder.markPlanConfirmed(TH);
        AssistantAutonomyHolder.set(TH, "plan");

        assertTrue(AssistantAutonomyHolder.planGateActive(TH), "别的档里的确认不许带进计划档");
    }

    @Test
    void legacyLevelsKeepTheirOldMeaning() {
        AssistantAutonomyHolder.set(TH, "always");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "旧 always：一律问");

        AssistantAutonomyHolder.set(TH, "once");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "旧 once：没确认过就问");
        AssistantAutonomyHolder.rememberApproved(TH, "write_file");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "旧 once：同类确认过就放");
        AssistantAutonomyHolder.set(TH, "fileauto");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "write_file"), "旧 fileauto：写文件放");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "create_task"), "旧 fileauto：业务写照旧问");
        AssistantAutonomyHolder.set(TH, "auto");
        assertTrue(AssistantAutonomyHolder.autoAllows(TH, "create_task"), "旧 auto：全放");

        AssistantAutonomyHolder.set(TH, "乱填");
        assertEquals(AssistantAutonomyHolder.ALWAYS, AssistantAutonomyHolder.level(TH), "乱填一律回默认，不能借机放宽");
    }
}
