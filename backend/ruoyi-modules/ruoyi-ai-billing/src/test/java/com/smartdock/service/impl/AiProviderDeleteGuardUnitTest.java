package com.smartdock.service.impl;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 厂商整厂删除的默认模型守卫（2026-12-09 拍板 Q3-1 纯函数单测）。
 *
 * <p>口径：删除厂商=软删该厂全部模型。助手默认槽/后台任务默认槽只要指向待删模型，
 * 就必须拦阻并给出两条人话原因（先换默认再删）；槽未设（null/0）或指向非待删模型
 * 一律不拦。本测试只测判定文本与顺序，不碰库。</p>
 */
@Tag("dev")
class AiProviderDeleteGuardUnitTest {

    private static final Map<Long, String> NAMES = Map.of(
        101L, "deepseek-chat",
        102L, "deepseek-reasoner",
        900L, "other-model");

    @Test
    void noBlockersWhenSlotsPointOutsideDeletingSet() {
        assertThat(AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L, 102L), 900L, null, NAMES)).isEmpty();
    }

    @Test
    void noBlockersWhenSlotsUnset() {
        assertThat(AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L), null, 0L, NAMES)).isEmpty();
        assertThat(AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L), 0L, null, NAMES)).isEmpty();
    }

    @Test
    void assistantSlotBlocksWithHumanMessage() {
        List<String> blockers = AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L, 102L), 101L, null, NAMES);
        assertThat(blockers).hasSize(1);
        assertThat(blockers.get(0)).contains("deepseek-chat").contains("助手默认模型");
    }

    @Test
    void backendSlotBlocksWithHumanMessage() {
        List<String> blockers = AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(102L), null, 102L, NAMES);
        assertThat(blockers).hasSize(1);
        assertThat(blockers.get(0)).contains("deepseek-reasoner").contains("后台任务默认模型");
    }

    @Test
    void bothSlotsBlockAndAssistantComesFirst() {
        List<String> blockers = AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L, 102L), 102L, 101L, NAMES);
        assertThat(blockers).hasSize(2);
        assertThat(blockers.get(0)).contains("助手默认模型").contains("deepseek-reasoner");
        assertThat(blockers.get(1)).contains("后台任务默认模型").contains("deepseek-chat");
    }

    @Test
    void sameModelInBothSlotsYieldsTwoDistinctBlockers() {
        List<String> blockers = AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L), 101L, 101L, NAMES);
        assertThat(blockers).hasSize(2);
    }

    @Test
    void missingModelNameFallsBackInsteadOfNull() {
        List<String> blockers = AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(101L), 101L, null, Map.of());
        assertThat(blockers).hasSize(1);
        assertThat(blockers.get(0)).contains("未命名模型");
    }

    @Test
    void emptyDeletingSetNeverBlocks() {
        assertThat(AiProviderAccessServiceImpl.defaultSlotBlockers(
            Set.of(), 101L, 101L, NAMES)).isEmpty();
        assertThat(AiProviderAccessServiceImpl.defaultSlotBlockers(
            null, 101L, 101L, NAMES)).isEmpty();
    }
}
