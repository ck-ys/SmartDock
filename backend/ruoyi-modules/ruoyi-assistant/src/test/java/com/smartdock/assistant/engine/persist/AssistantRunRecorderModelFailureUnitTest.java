package com.smartdock.assistant.engine.persist;

import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.MessageWriteService;
import com.smartdock.assistant.service.RunLedgerService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 2026-12-31 Q4：模型调用失败同步终局化单测。
 *
 * <p>钉住：模型错误由装饰器捕获后同步把 run 迁到 FAILED/error、落问题行并退回合，
 * 让用户换模型后立刻点「再问一次」不再被 409 上一轮还在生成中挡住；同一 run
 * 重复终局化只退一次额度（防模型错误与迟到终态双退）。</p>
 */
@Tag("local")
@Tag("dev")
@ExtendWith(MockitoExtension.class)
class AssistantRunRecorderModelFailureUnitTest {

    @Mock
    private RunLedgerService runLedgerService;

    @Mock
    private MessageWriteService messageWriteService;

    @Mock
    private ConversationQueryService conversationQueryService;

    @Mock
    private AssistantDailyQuota dailyQuota;

    @InjectMocks
    private AssistantRunRecorder recorder;

    private static AssistantRun run(String status, String tenantId, Long userId) {
        AssistantRun row = new AssistantRun();
        row.setStatus(status);
        row.setTenantId(tenantId);
        row.setUserId(userId);
        return row;
    }

    @Test
    void 模型失败同步终局化_FAILED_error_落问题行并退款() {
        when(runLedgerService.finishRun("run-m1", "FAILED", "error")).thenReturn(1);
        when(runLedgerService.runByRunId("run-m1")).thenReturn(run("FAILED", "000000", 42L));

        recorder.finalizeModelFailure("run-m1", "quota_daily", "RuntimeException: free-models-per-day");

        verify(runLedgerService).finishRun("run-m1", "FAILED", "error");
        verify(runLedgerService).recordRunIssue("run-m1", "quota_daily", "RuntimeException: free-models-per-day");
        verify(dailyQuota).refundTurn("000000", 42L);
    }

    @Test
    void 同一run重复终局化_只落一次问题行且只退一次额度() {
        when(runLedgerService.finishRun("run-m2", "FAILED", "error")).thenReturn(1, 0);
        when(runLedgerService.runByRunId("run-m2")).thenReturn(run("FAILED", "000000", 43L));

        recorder.finalizeModelFailure("run-m2", "rate", "429");
        recorder.finalizeModelFailure("run-m2", "rate", "429");

        verify(runLedgerService, times(2)).finishRun("run-m2", "FAILED", "error");
        verify(runLedgerService, times(1)).recordRunIssue("run-m2", "rate", "429");
        verify(dailyQuota, times(1)).refundTurn("000000", 43L);
    }

    @Test
    void 终态回写抛异常_仍按回读状态退款且不向调用方抛出() {
        when(runLedgerService.finishRun("run-m3", "FAILED", "error"))
            .thenThrow(new RuntimeException("pg down"));
        when(runLedgerService.runByRunId("run-m3")).thenReturn(run("FAILED", "000000", 44L));

        recorder.finalizeModelFailure("run-m3", "quota_daily", "detail");

        verify(dailyQuota).refundTurn("000000", 44L);
    }

    @Test
    void runId空白_无账可终_零交互() {
        recorder.finalizeModelFailure("  ", "quota_daily", "detail");
        recorder.finalizeModelFailure(null, "quota_daily", "detail");

        verifyNoInteractions(runLedgerService, dailyQuota);
    }

    @Test
    void 工厂只给主对话接终局化_只读运行不接且汇总不带threadKey() throws Exception {
        String src = sourceOf("src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java");
        String compact = src.replaceAll("\\s+", "");

        org.assertj.core.api.Assertions.assertThat(compact)
            .contains("if(!readOnly){")
            .contains("billingModel.failureFinalizer(runRecorder::finalizeModelFailure);")
            .contains("decoratorThreadKey=readOnly&&automationRunId==null?null:aguiThreadId;");
    }

    private static String sourceOf(String rel) throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get("").toAbsolutePath();
        while (p != null) {
            for (java.nio.file.Path base : java.util.List.of(p.resolve(rel),
                p.resolve("ruoyi-modules/ruoyi-assistant").resolve(rel),
                p.resolve("backend/ruoyi-modules/ruoyi-assistant").resolve(rel))) {
                if (java.nio.file.Files.isRegularFile(base)) {
                    return java.nio.file.Files.readString(base, java.nio.charset.StandardCharsets.UTF_8);
                }
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到文件：" + rel);
    }
}
