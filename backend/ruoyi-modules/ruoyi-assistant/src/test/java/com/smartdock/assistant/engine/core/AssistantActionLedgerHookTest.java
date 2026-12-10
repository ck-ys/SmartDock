package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 沙箱欠账清点板 Q1-1·15（2026-12-10）：账本收口要连 Error 一起咽下去。
 *
 * <p>原来的 {@code open}/{@code finish} 只 catch {@code Exception}；内存溢出（OOM）这类
 * {@code Error} 会从这里逃出去——工具执行线程拿不到行号，账本那一行永远停在「执行中」。
 * 这里用 {@code AssertionError} 当「严重错误」的替身：两者都是 {@code Error}，走同一条分支。</p>
 */
@Tag("local")
class AssistantActionLedgerHookTest {

    private static final AssistantActionLedgerHook.Port BOOM = new AssistantActionLedgerHook.Port() {
        @Override
        public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                         String argsJson, String idempotencyKey, String releaseMode) {
            throw new AssertionError("模拟 OOM");
        }

        @Override
        public void finish(Long rowId, boolean ok, String summary, Long refId) {
            throw new AssertionError("模拟 OOM");
        }
    };

    @Test
    void openCatchesErrorAndReturnsNoRow() {
        AssistantActionLedgerHook hook = new AssistantActionLedgerHook(BOOM, "000000", 7L, "t", null);

        Long row = assertDoesNotThrow(() -> hook.open("execute", "{}"),
            "落行抛 Error 也不能炸掉工具执行");

        assertNull(row, "没落成行：返回 null，finish 会当 no-op");
    }

    @Test
    void finishCatchesErrorSoTheToolAnswerStillGetsOut() {
        AssistantActionLedgerHook hook = new AssistantActionLedgerHook(BOOM, "000000", 7L, "t", null);

        assertDoesNotThrow(() -> hook.finish(1L, false, "失败", null),
            "收口抛 Error 也只能记日志：调用方已经拿到回话，不能再抛回去");
    }
}
