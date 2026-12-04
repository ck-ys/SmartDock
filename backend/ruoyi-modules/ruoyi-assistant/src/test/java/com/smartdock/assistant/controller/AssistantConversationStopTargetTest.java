package com.smartdock.assistant.controller;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 停止目标判定（2026-12-01 查漏板 G1）。
 *
 * <p>病：前端点「立即发送」是「先停当前轮、再发新消息」。停请求只带会话号，服务端停的是
 * 最新一轮——停请求晚到时，被停掉的是用户刚发出去的新消息。修法=前端带 runId，服务端只在
 * 「带了的 runId 与最新一轮对不上」时判定为晚到请求并放行（不动最新一轮）。</p>
 *
 * <p>这里钉死这个判定的四种输入；为空的兼容口径（旧客户端不带 runId）同样必须保住。</p>
 */
@Tag("local")
class AssistantConversationStopTargetTest {

    @Test
    void requestedRunIdMatchingLatestIsNotAnotherRun() {
        assertThat(AssistantConversationController.stopTargetsAnotherRun("run-2", "run-2"))
            .as("点停止的正是最新一轮——必须照常停")
            .isFalse();
    }

    @Test
    void requestedRunIdDifferentFromLatestIsAnotherRun() {
        assertThat(AssistantConversationController.stopTargetsAnotherRun("run-2", "run-1"))
            .as("停旧轮的请求晚到、最新一轮已换人——不得误停新轮")
            .isTrue();
    }

    @Test
    void blankRequestedRunIdKeepsLegacyBehavior() {
        assertThat(AssistantConversationController.stopTargetsAnotherRun("run-2", null))
            .as("旧客户端不带 runId——按最新一轮处理（兼容）")
            .isFalse();
        assertThat(AssistantConversationController.stopTargetsAnotherRun("run-2", "   "))
            .as("空白 runId 与不带同义")
            .isFalse();
    }

    @Test
    void nullLatestRunIdCannotBeProtected() {
        assertThat(AssistantConversationController.stopTargetsAnotherRun(null, "run-1"))
            .as("查不到最新一轮的 runId——无从判定，维持原路径（后续 running 判定自会兜底）")
            .isFalse();
    }
}
