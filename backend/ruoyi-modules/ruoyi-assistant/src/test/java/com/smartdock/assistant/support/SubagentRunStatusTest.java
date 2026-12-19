package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 子智能体 7 态与合法迁移（执行计划 §3.2，2026-12-19）。
 *
 * <p>钉住：7 个状态齐全；活跃=waiting/running/blocked；终态=completed/failed/cancelled/lost
 * 不可再迁；running → {blocked, completed, failed, cancelled, lost}；blocked → {running, failed, cancelled}；
 * waiting → running（补充：waiting 可直接 failed/cancelled/lost，避免排队行永久卡活跃态）。</p>
 */
@Tag("local")
class SubagentRunStatusTest {

    @Test
    void 七态齐全_活跃与终态分组不重不漏() {
        assertThat(SubagentRunStatus.ALL).containsExactlyInAnyOrder(
            "running", "waiting", "blocked", "completed", "failed", "cancelled", "lost");
        assertThat(SubagentRunStatus.ACTIVE).containsExactlyInAnyOrder("running", "waiting", "blocked");
        assertThat(SubagentRunStatus.ENDED).containsExactlyInAnyOrder(
            "completed", "failed", "cancelled", "lost");
        for (String s : SubagentRunStatus.ENDED) {
            assertThat(SubagentRunStatus.isTerminal(s)).as("终态 %s", s).isTrue();
            assertThat(SubagentRunStatus.isActive(s)).isFalse();
        }
        for (String s : SubagentRunStatus.ACTIVE) {
            assertThat(SubagentRunStatus.isActive(s)).isTrue();
            assertThat(SubagentRunStatus.isTerminal(s)).isFalse();
        }
        assertThat(SubagentRunStatus.isKnown("unknown")).isFalse();
        assertThat(SubagentRunStatus.isKnown(null)).isFalse();
    }

    @Test
    void 合法迁移表_running与blocked与waiting() {
        assertThat(SubagentRunStatus.nextOf("running"))
            .containsExactlyInAnyOrder("blocked", "completed", "failed", "cancelled", "lost");
        assertThat(SubagentRunStatus.nextOf("blocked"))
            .containsExactlyInAnyOrder("running", "failed", "cancelled");
        assertThat(SubagentRunStatus.nextOf("waiting"))
            .containsExactlyInAnyOrder("running", "failed", "cancelled", "lost");
        assertThat(SubagentRunStatus.canTransition("waiting", "running")).isTrue();
        assertThat(SubagentRunStatus.canTransition("running", "blocked")).isTrue();
        assertThat(SubagentRunStatus.canTransition("blocked", "running")).isTrue();
        assertThat(SubagentRunStatus.canTransition("running", "lost")).isTrue();
    }

    @Test
    void 终态不可再迁_同态不算迁移_非法迁移拒绝() {
        for (String terminal : SubagentRunStatus.ENDED) {
            assertThat(SubagentRunStatus.nextOf(terminal)).as("终态 %s 无出边", terminal).isEmpty();
            for (String to : SubagentRunStatus.ALL) {
                assertThat(SubagentRunStatus.canTransition(terminal, to))
                    .as("终态 %s → %s 必须拒绝", terminal, to).isFalse();
            }
        }
        assertThat(SubagentRunStatus.canTransition("running", "running")).isFalse();
        assertThat(SubagentRunStatus.canTransition("running", "waiting")).isFalse();
        assertThat(SubagentRunStatus.canTransition("blocked", "completed")).isFalse();
        assertThat(SubagentRunStatus.canTransition("waiting", "blocked")).isFalse();
        assertThat(SubagentRunStatus.canTransition("bogus", "running")).isFalse();
        assertThat(SubagentRunStatus.canTransition(null, "running")).isFalse();
    }

    @Test
    void 迁移目标集合均为已知状态() {
        for (String from : SubagentRunStatus.ALL) {
            Set<String> next = SubagentRunStatus.nextOf(from);
            for (String to : next) {
                assertThat(SubagentRunStatus.isKnown(to)).as("%s → %s", from, to).isTrue();
                assertThat(to).isNotEqualTo(from);
            }
        }
    }
}
