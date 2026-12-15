package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantAutonomyHolder;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 平台转向 B2（2026-12-14）：模块状态变化时作废本会话「始终允许」批准（计划 §3.4.3）。
 *
 * <p>仓内既有批准代次机制（once/self 档的 per-thread 批准集合 + 代次），本用例钉住新增的
 * {@code invalidateApprovals}：批准被清空、代次变化让缓存 agent 失效重建；重开模块后
 * 旧批准不再跨过一次开关继续生效。</p>
 */
@Tag("local")
class AssistantApprovalGenerationTest {

    @Test
    void 模块状态变化作废批准后同类工具不再免确认且会话需重建() {
        String thread = "b2-approval-gen-" + System.nanoTime();
        // 旧「同类问过一次」：once 档确认后免确认
        AssistantAutonomyHolder.set(thread, AssistantAutonomyHolder.ONCE);
        AssistantAutonomyHolder.rememberApproved(thread, "create_task");
        assertTrue(AssistantAutonomyHolder.isApproved(thread, "create_task"), "确认后应记为已批准");
        assertTrue(AssistantAutonomyHolder.autoAllows(thread, "create_task"), "once 档已批准的工具应免确认");
        // 建 agent 基准：档位 + 批准代次
        AssistantAutonomyHolder.markBuilt(thread, AssistantAutonomyHolder.ONCE);
        assertFalse(AssistantAutonomyHolder.needsRebuild(thread), "建后无变化不重建");

        // 模块开/关 → 作废本会话全部批准 + 代次自增
        AssistantAutonomyHolder.invalidateApprovals(thread);

        assertFalse(AssistantAutonomyHolder.isApproved(thread, "create_task"), "作废后不再算已批准");
        assertFalse(AssistantAutonomyHolder.autoAllows(thread, "create_task"), "作废后必须重新确认");
        assertTrue(AssistantAutonomyHolder.needsRebuild(thread), "批准代次变化应令缓存 agent 失效重建");
    }
}
