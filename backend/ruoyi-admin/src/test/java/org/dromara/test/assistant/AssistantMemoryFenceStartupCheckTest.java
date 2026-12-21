package org.dromara.test.assistant;

import com.smartdock.assistant.support.AssistantMemoryFenceStartupCheck;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 批 7 前置 D1 多审 P1（席2）：索引漏跑 = 修复静默失效 → 启动 fail-fast 且提示先跑迁移。
 * 二轮席3 加固后是双断言：栅栏索引（有效且唯一）+ pref 唯一键（按列集）。
 * 变异验证（2026-11-20）：条件改恒抛后 passesWhenIndexPresent 变红，证明测试咬得住。
 */
@Tag("local")
class AssistantMemoryFenceStartupCheckTest {

    /** 四查询桩：按 SQL 内容分流——栅栏查 uk_asst_memory_active_topic，pref 查表名，自动记任务表查部分唯一索引，
     * 整理批次查 uk_asst_mem_consol_planned */
    private static JdbcTemplate jt(Integer fenceCount, Integer prefCount) {
        return jt(fenceCount, prefCount, 2, 1);
    }

    private static JdbcTemplate jt(Integer fenceCount, Integer prefCount, Integer autoIndexCount) {
        return jt(fenceCount, prefCount, autoIndexCount, 1);
    }

    private static JdbcTemplate jt(Integer fenceCount, Integer prefCount, Integer autoIndexCount,
                                   Integer consolIndexCount) {
        JdbcTemplate t = mock(JdbcTemplate.class);
        when(t.queryForObject(anyString(), eq(Integer.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("uk_asst_memory_active_topic")) {
                return fenceCount;
            }
            if (sql.contains("assistant_memory_consolidation_batch")) {
                return consolIndexCount;
            }
            if (sql.contains("assistant_memory_auto_task")) {
                return autoIndexCount;
            }
            return prefCount;
        });
        return t;
    }

    @Test
    void refusesStartupWhenFenceIndexMissing() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(0, 1)).check());
        assertTrue(ex.getMessage().contains("uk_asst_memory_active_topic"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2026-11-20_memory_active_topic_unique.sql"),
            "提示里要指到迁移文件: " + ex.getMessage());
    }

    @Test
    void refusesStartupWhenFenceQueryReturnsNull() {
        assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(null, 1)).check());
    }

    /** 二轮席3 P2-11：pref 唯一键也要自检——缺了它「应用正常启动、用户点开关才 500」 */
    @Test
    void refusesStartupWhenPrefUniqueMissing() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(1, 0)).check());
        assertTrue(ex.getMessage().contains("assistant_memory_pref"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2026-11-20_memory_pref_constraints.sql"),
            "提示里要指到 pref 迁移文件: " + ex.getMessage());
    }

    @Test
    void passesWhenBothPresent() {
        assertDoesNotThrow(() -> new AssistantMemoryFenceStartupCheck(jt(1, 1)).check());
    }

    /** P1（2026-12-20）：自动记任务表的部分唯一索引缺一条就要拒绝启动（等待位/在跑位靠它仲裁） */
    @Test
    void refusesStartupWhenAutoTaskPartialUniqueIndexMissing() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(1, 1, 1)).check());
        assertTrue(ex.getMessage().contains("uk_asst_mem_auto_pending"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2026-12-20_memory_auto_task.sql"),
            "提示里要指到自动记任务表迁移: " + ex.getMessage());
    }

    @Test
    void refusesStartupWhenAutoTaskIndexQueryReturnsNull() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(1, 1, null)).check());
        assertTrue(ex.getMessage().contains("assistant_memory_auto_task"), ex.getMessage());
    }

    /** P3-2（2026-12-20）：整理批次表的「每人只许一条 PLANNED」部分唯一索引缺了要拒绝启动（并发建两批整理） */
    @Test
    void refusesStartupWhenConsolidationPlannedIndexMissing() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(1, 1, 2, 0)).check());
        assertTrue(ex.getMessage().contains("uk_asst_mem_consol_planned"), ex.getMessage());
        assertTrue(ex.getMessage().contains("2026-12-20_memory_consolidation_batch.sql"),
            "提示里要指到整理批次表迁移: " + ex.getMessage());
    }

    @Test
    void refusesStartupWhenConsolidationIndexQueryReturnsNull() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> new AssistantMemoryFenceStartupCheck(jt(1, 1, 2, null)).check());
        assertTrue(ex.getMessage().contains("assistant_memory_consolidation_batch"), ex.getMessage());
    }
}
