package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversionSetting;
import com.smartdock.assistant.domain.model.AssistantConversionTask;
import com.smartdock.assistant.domain.model.AssistantConversionWorker;
import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.engine.conversion.ConversionQueuePort;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversionSettingMapper;
import com.smartdock.assistant.mapper.AssistantConversionTaskMapper;
import com.smartdock.assistant.mapper.AssistantConversionWorkerMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 文档转换运行时的 service 口径（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>不连数据库：认领的 SQL（{@code FOR UPDATE SKIP LOCKED}）在 12 机器上真库验证；
 * 这里验证「下单校验 / 幂等 / 完成只认 PDF / 非主人写不进 / 健康三档」这些业务判断。</p>
 */
@Tag("local")
class AssistantConversionServiceUnitTest {

    private static final String TENANT = "000000";
    private static final long USER = 7L;
    private static final String THREAD = "thread-conv";

    @TempDir
    Path base;

    private AssistantConversionTaskMapper tasks;
    private AssistantConversionWorkerMapper workers;
    private AssistantConversionSettingMapper settings;
    private AssistantConversationMapper conversations;
    private ConversionQueuePort queue;
    private WorkspaceManager workspaceManager;
    private AssistantConversionService service;

    @BeforeEach
    void setUp() {
        tasks = mock(AssistantConversionTaskMapper.class);
        workers = mock(AssistantConversionWorkerMapper.class);
        settings = mock(AssistantConversionSettingMapper.class);
        conversations = mock(AssistantConversationMapper.class);
        queue = mock(ConversionQueuePort.class);
        workspaceManager = mock(WorkspaceManager.class);
        when(workspaceManager.getWorkspace()).thenReturn(base);
        when(queue.providerName()).thenReturn("Redis Stream");
        when(queue.healthy()).thenReturn(true);
        when(settings.selectGlobal()).thenReturn(null);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(USER);
        when(conversations.selectByThread(anyString(), anyString())).thenReturn(own);
        service = new AssistantConversionService(tasks, workers, settings, conversations, queue,
            workspaceManager, true, 120, 3, 60);
    }

    private Path sessionDir() {
        return new WorkspaceStore(base, TENANT, USER, THREAD).sessionDir();
    }

    private void putPptx() throws Exception {
        Files.createDirectories(sessionDir());
        Files.writeString(sessionDir().resolve("Q4-业务汇报.pptx"), "fake-pptx", StandardCharsets.UTF_8);
    }

    @Test
    void disabledSaysSoAndDoesNothing() throws Exception {
        putPptx();
        AssistantConversionService off = new AssistantConversionService(tasks, workers, settings,
            conversations, queue, workspaceManager, false, 120, 3, 60);
        ConversionException e = assertThrows(ConversionException.class,
            () -> off.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf"));
        assertEquals("DISABLED", e.code());
        verify(tasks, never()).insertOne(any());
    }

    @Test
    void onlyPptAndPptxAndOnlyToPdf() throws Exception {
        putPptx();
        Files.writeString(sessionDir().resolve("a.txt"), "x", StandardCharsets.UTF_8);
        ConversionException ext = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "a.txt", "pdf"));
        assertEquals("FORMAT", ext.code());
        ConversionException target = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "docx"));
        assertEquals("TARGET", target.code());
        verify(tasks, never()).insertOne(any());
    }

    @Test
    void foreignThreadIsRejectedBeforeTouchingFiles() {
        AssistantConversation other = new AssistantConversation();
        other.setUserId(USER + 1);
        when(conversations.selectByThread(TENANT, "thread-other")).thenReturn(other);
        ConversionException e = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, "thread-other", "Q4-业务汇报.pptx", "pdf"));
        assertEquals("THREAD", e.code());
        verify(tasks, never()).insertOne(any());
    }

    @Test
    void emptySessionSaysMissingInsteadOfNullPointer() {
        // 从没写过文件的会话：会话文件夹不存在，locateForToolRead 回 null —— 要回人话「没有这个文件」，不是 500
        ConversionException e = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf"));
        assertEquals("MISSING", e.code());
        verify(tasks, never()).insertOne(any());
    }

    @Test
    void noWorkerMeansNoOrderAndNoQueueMessage() throws Exception {
        putPptx();
        when(workers.countAlive(any())).thenReturn(0L);
        ConversionException e = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf"));
        assertEquals("NO_WORKER", e.code());
        verify(queue, never()).publish(any());
    }

    @Test
    void firstSubmitInsertsAndRingsTheBell() throws Exception {
        putPptx();
        when(workers.countAlive(any())).thenReturn(1L);
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(null);
        when(tasks.insertOne(any())).thenReturn(1);
        when(tasks.selectOneIgnore(any())).thenAnswer(inv -> {
            AssistantConversionTask saved = new AssistantConversionTask();
            saved.setId(inv.getArgument(0));
            saved.setStatus(AssistantConversionTask.STATUS_QUEUED);
            saved.setTenantId(TENANT);
            return saved;
        });

        AssistantConversionService.SubmitResult r = service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "PDF");

        ArgumentCaptor<AssistantConversionTask> inserted = ArgumentCaptor.forClass(AssistantConversionTask.class);
        verify(tasks).insertOne(inserted.capture());
        assertNotNull(inserted.getValue().getId(), "自定义 @Insert 的 SQL 直接写 #{t.id}，服务端必须先 setId");
        assertTrue(inserted.getValue().getId() > 0);
        assertFalse(r.reused());
        assertEquals(inserted.getValue().getId(), r.task().getId());
        verify(queue).publish(any());
    }

    @Test
    void sameFileTwiceReturnsTheExistingTask() throws Exception {
        putPptx();
        when(workers.countAlive(any())).thenReturn(1L);
        AssistantConversionTask existing = runningTask(9L);
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(existing);

        AssistantConversionService.SubmitResult r = service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf");

        assertTrue(r.reused());
        assertEquals(9L, r.task().getId());
        verify(tasks, never()).insertOne(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELED"})
    void reopeningAnEndedTaskOnlyReturnsItsHistory(String status) throws Exception {
        putPptx();
        when(workers.countAlive(any())).thenReturn(1L);
        long id = 2138630000000000999L;
        AssistantConversionTask ended = runningTask(id);
        ended.setStatus(status);
        ended.setLeaseOwner(null);
        ended.setErrorMessage("上次转换失败");
        ended.setFinishedAt(LocalDateTime.of(2026, 12, 31, 8, 0));
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(ended);

        var view = service.submitView(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf");

        assertTrue(view.reused());
        assertEquals(id, view.task().id());
        assertEquals(status, view.task().status());
        assertFalse(view.message().contains("队列"), "已经结束的任务不能声称在排队");
        assertEquals(1, view.task().attempts());
        assertEquals("上次转换失败", view.task().errorMessage());
        assertNotNull(view.task().finishedAt());
        verify(tasks).selectByIdempotency(eq(TENANT), anyString());
        verifyNoMoreInteractions(tasks);
        verify(queue, never()).publish(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void neitherExistingNorRacingTaskCanBeReusedByAnotherUser(boolean race) throws Exception {
        putPptx();
        when(workers.countAlive(any())).thenReturn(1L);
        AssistantConversionTask other = runningTask(42L);
        other.setUserId(USER + 1);
        other.setStatus("CANCELED");
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(race ? null : other, other);
        assertThrows(ConversionException.class,
            () -> service.submitView(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf"));
        verify(queue, never()).publish(any());
    }

    @Test
    void staleResultDoesNotEvenEnterTheWorkspaceOrReportAnotherFailure() {
        when(tasks.selectOneIgnore(42L)).thenReturn(runningTask(42L));
        when(tasks.lockForCompletion(42L)).thenReturn(runningTask(42L));
        assertFalse(service.complete(42L, "expired", "%PDF-old".getBytes(StandardCharsets.UTF_8)).accepted());
        assertFalse(service.complete(42L, "expired", new byte[0]).accepted());
        assertFalse(service.rejectOversized(42L, "expired").accepted());
        verify(workspaceManager, never()).getWorkspace();
        verify(tasks, never()).markDone(anyLong(), anyString(), anyString(), anyLong());
        verify(tasks, never()).markFailed(anyLong(), anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void completeWritesANewPdfAndNeverTheOriginal() throws Exception {
        putPptx();
        AssistantConversionTask running = runningTask(11L);
        when(tasks.lockForCompletion(11L)).thenReturn(running);
        when(tasks.markDone(eq(11L), eq("worker-1"), anyString(), anyLong())).thenReturn(1);

        byte[] pdf = "%PDF-1.4\nhello".getBytes(StandardCharsets.UTF_8);
        AssistantConversionService.CompleteResult r = service.complete(11L, "worker-1", pdf);

        assertTrue(r.accepted());
        Path result = sessionDir().resolve("Q4-业务汇报-转PDF.pdf");
        assertTrue(Files.isRegularFile(result));
        assertEquals("fake-pptx",
            Files.readString(sessionDir().resolve("Q4-业务汇报.pptx"), StandardCharsets.UTF_8));
        verify(tasks).markDone(eq(11L), eq("worker-1"), eq("Q4-业务汇报-转PDF.pdf"), eq((long) pdf.length));
    }

    @Test
    void completeRejectsSomethingThatIsNotPdf() throws Exception {
        putPptx();
        when(tasks.lockForCompletion(12L)).thenReturn(runningTask(12L));

        AssistantConversionService.CompleteResult r = service.complete(12L, "worker-1",
            "not a pdf".getBytes(StandardCharsets.UTF_8));

        assertFalse(r.accepted());
        verify(tasks, never()).markDone(anyLong(), anyString(), anyString(), anyLong());
        verify(tasks).markFailed(eq(12L), eq("worker-1"), eq("OUTPUT_INVALID"), anyString(), eq(true));
    }

    @Test
    void aLostConditionalWriteRemovesOnlyItsOwnNewFile() throws Exception {
        putPptx();
        Path previous = Files.writeString(sessionDir().resolve("Q4-业务汇报-转PDF.pdf"), "%PDF-old");
        when(tasks.lockForCompletion(13L)).thenReturn(runningTask(13L));
        when(tasks.markDone(eq(13L), eq("worker-1"), anyString(), anyLong())).thenReturn(0);

        AssistantConversionService.CompleteResult r = service.complete(13L, "worker-1",
            "%PDF-1.4\nlate".getBytes(StandardCharsets.UTF_8));

        assertFalse(r.accepted());
        verify(tasks).markDone(eq(13L), eq("worker-1"), eq("Q4-业务汇报-转PDF2.pdf"), anyLong());
        assertEquals("%PDF-old", Files.readString(previous));
        assertFalse(Files.exists(sessionDir().resolve("Q4-业务汇报-转PDF2.pdf")));
    }

    @Test
    void anExistingResultNameIsNeverOverwritten() throws Exception {
        // 波 A 第 16 件（09C）：结果文件已经在了（上一版 / 当前工人先交回），再交回不能覆盖它；
        // 另存会换一个没被占用的名字，旧文件原样保留
        putPptx();
        Path existing = sessionDir().resolve("Q4-业务汇报-转PDF.pdf");
        Files.writeString(existing, "%PDF-1.4\nfirst", StandardCharsets.UTF_8);
        when(tasks.lockForCompletion(14L)).thenReturn(runningTask(14L));
        when(tasks.markDone(eq(14L), eq("worker-1"), anyString(), anyLong())).thenReturn(1);

        AssistantConversionService.CompleteResult r = service.complete(14L, "worker-1",
            "%PDF-1.4\nsecond".getBytes(StandardCharsets.UTF_8));

        assertTrue(r.accepted());
        assertEquals("%PDF-1.4\nfirst", Files.readString(existing, StandardCharsets.UTF_8), "已有结果原样保留");
        verify(tasks).markDone(eq(14L), eq("worker-1"), eq("Q4-业务汇报-转PDF2.pdf"), anyLong());
        assertTrue(Files.exists(sessionDir().resolve("Q4-业务汇报-转PDF2.pdf")), "新结果另存成 -转PDF2.pdf");
    }

    @Test
    void healthIsDownOnlyWhenThereIsQueueAndNoWorker() {
        when(workers.countAlive(any())).thenReturn(0L);
        when(tasks.countQueued()).thenReturn(2L);
        assertFalse(service.health().up());

        when(workers.countAlive(any())).thenReturn(1L);
        assertTrue(service.health().up());

        when(tasks.countQueued()).thenReturn(0L);
        when(workers.countAlive(any())).thenReturn(0L);
        assertTrue(service.health().up());
    }

    @Test
    void pausedRefusesNewOrdersWithAHumanMessage() throws Exception {
        putPptx();
        AssistantConversionSetting paused = new AssistantConversionSetting();
        paused.setPaused("1");
        when(settings.selectGlobal()).thenReturn(paused);
        ConversionException e = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf"));
        assertEquals("PAUSED", e.code());
        assertTrue(e.getMessage().contains("暂停"));
    }

    @Test
    void workerSourceOnlyForCurrentOwner() throws Exception {
        putPptx();
        AssistantConversionTask running = runningTask(14L);
        when(tasks.selectOneIgnore(14L)).thenReturn(running);
        Path p = service.sourceOf(14L, "worker-1");
        assertNotNull(p);
        assertTrue(Files.isRegularFile(p));

        ConversionException e = assertThrows(ConversionException.class,
            () -> service.sourceOf(14L, "worker-2"));
        assertEquals("NOT_OWNER", e.code());
    }

    @Test
    void expiredLeaseSweepRequeuesAndRingsAgain() {
        when(tasks.failExpired(any(LocalDateTime.class))).thenReturn(0);
        when(tasks.requeueExpired(any(LocalDateTime.class))).thenReturn(2);
        service.sweepExpiredLeases();
        verify(queue).publish(any());
    }

    @Test
    void doneTaskWithLiveResultIsNotRedone() throws Exception {
        putPptx();
        Files.writeString(sessionDir().resolve("Q4-业务汇报-转PDF.pdf"), "%PDF-1.4\nok", StandardCharsets.UTF_8);
        when(workers.countAlive(any())).thenReturn(1L);
        AssistantConversionTask done = runningTask(15L);
        done.setStatus(AssistantConversionTask.STATUS_DONE);
        done.setResultPath("Q4-业务汇报-转PDF.pdf");
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(done);

        AssistantConversionService.SubmitResult r = service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf");

        assertTrue(r.reused());
        assertEquals(AssistantConversionTask.STATUS_DONE, r.task().getStatus());
        verify(tasks, never()).reopenDone(anyString(), anyLong(), any(int.class));
        verify(queue, never()).publish(any());
    }

    @Test
    void doneTaskWhoseResultFileVanishedIsRequeued() throws Exception {
        putPptx();
        when(workers.countAlive(any())).thenReturn(1L);
        AssistantConversionTask done = runningTask(16L);
        done.setStatus(AssistantConversionTask.STATUS_DONE);
        done.setResultPath("Q4-业务汇报-转PDF.pdf");
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(done);
        when(tasks.reopenDone(TENANT, 16L, 3)).thenReturn(1);

        AssistantConversionService.SubmitResult r = service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf");

        assertTrue(r.reused());
        assertEquals(AssistantConversionTask.STATUS_QUEUED, r.task().getStatus());
        assertNull(r.task().getResultPath());
        verify(tasks).reopenDone(TENANT, 16L, 3);
        verify(queue).publish(any());
    }

    @Test
    void oversizedResultIsMarkedTooBigAndNeverSaved() {
        when(tasks.selectOneIgnore(12L)).thenReturn(runningTask(12L));
        when(tasks.markFailed(eq(12L), eq("worker-1"), eq("TOO_BIG"), anyString(), eq(true))).thenReturn("FAILED");

        // glm54 P2-8：控制器拿这个上限去比工人声明的大小。会话文件夹单个文件本来就只收 10 MB——
        // 原来报 200 MB：10–200 MB 的结果整个读进堆，再被存储层拒掉，还白重转两遍
        assertEquals(10L * 1024 * 1024, service.maxResultBytes(12L), "结果上限跟着会话文件夹的单文件上限走");
        AssistantConversionService.CompleteResult r = service.rejectOversized(12L, "worker-1");

        assertFalse(r.accepted());
        assertEquals(AssistantConversionTask.STATUS_FAILED, r.status());
        // 任务单上要留下 TOO_BIG 的失败原因和真正的上限，不然用户只看到「失败」不知道是结果太大
        verify(tasks).markFailed(eq(12L), eq("worker-1"), eq("TOO_BIG"), contains("10 MB"), eq(true));
        verify(tasks, never()).markDone(anyLong(), anyString(), anyString(), anyLong());

        // 库里回什么状态，就原样回给工人（这里摆的是「放回排队」：重试类失败的回法，见下面两条）
        when(tasks.selectOneIgnore(13L)).thenReturn(runningTask(13L));
        when(tasks.markFailed(eq(13L), eq("worker-1"), anyString(), anyString(), anyBoolean())).thenReturn("QUEUED");
        assertEquals(AssistantConversionTask.STATUS_QUEUED, service.rejectOversized(13L, "worker-1").status());
    }

    @Test
    void failuresThatWillNotChangeOnRetryGoStraightToDeadLetter() {
        // glm54 P2-8：同一个原件、同一个转换器，重做一遍结果一模一样——结果太大 / 交回的不是 PDF / 空文件 /
        // 这一期不支持的格式 / 存不进会话文件夹。这五种直接判死信（FAILED），不占后面两次重试。
        // 原来：10–200 MB 的结果白转三遍、三次读进堆，最后才 FAILED
        when(tasks.selectOneIgnore(31L)).thenReturn(runningTask(31L));
        when(tasks.markFailed(eq(31L), eq("worker-1"), eq("TOO_BIG"), anyString(), eq(true))).thenReturn("FAILED");
        assertEquals(AssistantConversionTask.STATUS_FAILED, service.rejectOversized(31L, "worker-1").status());

        when(tasks.lockForCompletion(32L)).thenReturn(runningTask(32L));
        when(tasks.markFailed(eq(32L), eq("worker-1"), eq("OUTPUT_INVALID"), anyString(), eq(true))).thenReturn("FAILED");
        assertEquals(AssistantConversionTask.STATUS_FAILED,
            service.complete(32L, "worker-1", "not a pdf".getBytes(StandardCharsets.UTF_8)).status());

        when(tasks.lockForCompletion(33L)).thenReturn(runningTask(33L));
        when(tasks.markFailed(eq(33L), eq("worker-1"), eq("EMPTY"), anyString(), eq(true))).thenReturn("FAILED");
        assertEquals(AssistantConversionTask.STATUS_FAILED, service.complete(33L, "worker-1", new byte[0]).status());

        AssistantConversionTask wrongTarget = runningTask(34L);
        wrongTarget.setTargetFormat("docx");
        when(tasks.lockForCompletion(34L)).thenReturn(wrongTarget);
        when(tasks.markFailed(eq(34L), eq("worker-1"), eq("TARGET"), anyString(), eq(true))).thenReturn("FAILED");
        assertEquals(AssistantConversionTask.STATUS_FAILED, service.complete(34L, "worker-1",
            "%PDF-1.4\nx".getBytes(StandardCharsets.UTF_8)).status());

        when(tasks.markFailed(eq(34L), eq("worker-1"), eq("SAVE"), anyString(), eq(true))).thenReturn("FAILED");
        assertEquals(AssistantConversionTask.STATUS_FAILED, service.fail(34L, "worker-1", "SAVE", "会话文件夹满了"));
    }

    @Test
    void aResultTooBigForTheSessionFolderIsRefusedBeforeItIsStoredAndNotRetried() throws Exception {
        putPptx();
        when(tasks.lockForCompletion(35L)).thenReturn(runningTask(35L));
        when(tasks.markFailed(eq(35L), eq("worker-1"), eq("TOO_BIG"), contains("10 MB"), eq(true))).thenReturn("FAILED");
        byte[] elevenMb = new byte[11 * 1024 * 1024];
        System.arraycopy("%PDF-1.4\n".getBytes(StandardCharsets.UTF_8), 0, elevenMb, 0, 8);

        AssistantConversionService.CompleteResult r = service.complete(35L, "worker-1", elevenMb);

        assertFalse(r.accepted(), "会话文件夹只收 10 MB：11 MB 的结果存不进去，不许先存了再说");
        assertEquals(AssistantConversionTask.STATUS_FAILED, r.status());
        try (var files = Files.list(sessionDir())) {
            assertEquals(List.of("Q4-业务汇报.pptx"), files.map(p -> p.getFileName().toString()).sorted().toList(),
                "原件没被动、结果没落盘");
        }
        verify(tasks, never()).markDone(anyLong(), anyString(), anyString(), anyLong());
    }

    @Test
    void aFailureTheWorkerReportsMayStillBeRetryable() {
        // 工人自己报的转换失败（CONVERT）：可能是转换器卡了一下的偶发问题，照旧重试，用完次数才判死信
        when(tasks.markFailed(eq(36L), eq("worker-1"), eq("CONVERT"), anyString(), eq(false))).thenReturn("QUEUED");
        assertEquals(AssistantConversionTask.STATUS_QUEUED,
            service.fail(36L, "worker-1", "CONVERT", "LibreOffice 没起来"));
    }

    @Test
    void aFailureReportWithoutACodeOrMessageStillLeavesAReadableRow() {
        // glm54 J7b：工人没带原因 / 带了空白时，任务单上要留下看得懂的一句（原来去掉这层保护没有测试会红）
        when(tasks.markFailed(eq(37L), eq("worker-1"), eq("FAILED"), eq("转换失败，原件没有改动"), eq(false)))
            .thenReturn("QUEUED");
        assertEquals(AssistantConversionTask.STATUS_QUEUED, service.fail(37L, "worker-1", null, null));
        assertEquals(AssistantConversionTask.STATUS_QUEUED, service.fail(37L, "worker-1", " ", "  "));
    }

    @Test
    void aSourceExactlyAtTheLimitPassesTheSizeCheckOneByteMoreIsTooBig() throws Exception {
        // glm54 J7：下单时的原件上限 50 MB 是「大于才拒」。原来只有「超了拒」，把这道检查整句删掉也没有测试会红
        Path dir = sessionDir();
        Files.createDirectories(dir);
        Path edge = dir.resolve("正好五十兆.pptx");
        Path over = dir.resolve("多一字节.pptx");
        try (var hole = new java.io.RandomAccessFile(edge.toFile(), "rw")) {
            hole.setLength(AssistantConversionService.MAX_SOURCE_BYTES);
        }
        try (var hole = new java.io.RandomAccessFile(over.toFile(), "rw")) {
            hole.setLength(AssistantConversionService.MAX_SOURCE_BYTES + 1);
        }

        // 正好 50 MB：过了大小这一道，卡在下一道「现在没有工人」（替身里没有活着的工人）
        ConversionException next = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "正好五十兆.pptx", "pdf"));
        assertEquals("NO_WORKER", next.code(), "过了大小检查才轮到它: " + next.getMessage());

        // 多 1 个字节：拒，话里说清上限和这份的实际大小。向上取整（和上传口同一个口径）：
        // 50 MB 多一点说「这份有 51 MB」，说成 50 MB 跟在「上限 50 MB」后面读起来像没超
        ConversionException e = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "多一字节.pptx", "pdf"));
        assertEquals("TOO_BIG", e.code());
        assertTrue(e.getMessage().contains("转换上限 50 MB"), e.getMessage());
        assertTrue(e.getMessage().contains("这份有 51 MB"), e.getMessage());
    }

    @Test
    void rejectedCompletionReportsTheStatusTheTaskReallyWentTo() {
        when(tasks.lockForCompletion(17L)).thenReturn(runningTask(17L));
        when(tasks.markFailed(eq(17L), eq("worker-1"), eq("OUTPUT_INVALID"), anyString(), anyBoolean())).thenReturn("QUEUED");

        AssistantConversionService.CompleteResult r = service.complete(17L, "worker-1",
            "not a pdf".getBytes(StandardCharsets.UTF_8));

        assertFalse(r.accepted());
        // 库里放回了排队，就不能回 FAILED——工人的日志靠这个字段记「这件怎么样了」
        assertEquals(AssistantConversionTask.STATUS_QUEUED, r.status());
    }

    @Test
    void rejectedCompletionFromAWorkerWhoNoLongerHoldsTheTaskReportsItsCurrentStatus() {
        when(tasks.lockForCompletion(18L)).thenReturn(runningTask(18L));
        // 一行都没改到（这个工人已经不是租约主人）：回任务此刻的状态，不谎报 FAILED
        when(tasks.markFailed(eq(18L), eq("worker-old"), anyString(), anyString(), anyBoolean())).thenReturn(null);

        AssistantConversionService.CompleteResult r = service.complete(18L, "worker-old",
            "not a pdf".getBytes(StandardCharsets.UTF_8));

        assertFalse(r.accepted());
        assertEquals(AssistantConversionTask.STATUS_RUNNING, r.status());
    }

    @Test
    void idempotencyKeyStaysReadableAndFitsTheColumn() {
        String normal = AssistantConversionService.idempotencyKey(
            TENANT, THREAD, "Q4-业务汇报.pptx", "pdf");
        assertEquals(TENANT + "|" + THREAD + "|Q4-业务汇报.pptx|pdf", normal);

        // 边界：恰好 200 位（列宽）还是原文；201 位才改存摘要
        String prefix = TENANT + "|" + THREAD + "|";
        int pathLengthThatFits = 200 - prefix.length() - "|pdf".length();
        String fits = AssistantConversionService.idempotencyKey(TENANT, THREAD, "x".repeat(pathLengthThatFits), "pdf");
        assertEquals(200, (prefix + "x".repeat(pathLengthThatFits) + "|pdf").length(), "哨兵：这组输入拼起来确实是 200 位");
        assertEquals(200, fits.length());
        assertTrue(fits.startsWith(prefix + "xxxx") && fits.endsWith("|pdf"), "恰好 200 位应保持原文");
        String oneOver = AssistantConversionService.idempotencyKey(TENANT, THREAD, "x".repeat(pathLengthThatFits + 1), "pdf");
        assertEquals(201, (prefix + "x".repeat(pathLengthThatFits + 1) + "|pdf").length(), "哨兵：这组输入拼起来确实是 201 位");
        assertEquals(64, oneOver.length(), "201 位改存 SHA-256 摘要");

        // 四段都取理论最大值：租户 20 + 会话 128 + 路径 200 + 目标 16 = 367 位，超过列宽 200
        String longPath = "长".repeat(150) + ".pptx";
        String tooLong = TENANT + "|" + "t".repeat(128) + "|" + longPath + "|pdf";
        assertTrue(tooLong.length() > AssistantConversionService.IDEMPOTENCY_KEY_MAX);

        String key = AssistantConversionService.idempotencyKey(TENANT, "t".repeat(128), longPath, "pdf");
        assertEquals(64, key.length(), "超长改存 SHA-256 摘要");
        assertEquals(key, AssistantConversionService.idempotencyKey(TENANT, "t".repeat(128), longPath, "pdf"),
            "同一组输入永远同一个键，重复下单才认得出是同一件");
        assertNotEquals(key, AssistantConversionService.idempotencyKey(TENANT, "t".repeat(128), longPath, "docx"));
    }

    @Test
    void heartbeatFieldsAreClippedToWhatTheTableCanHold() {
        // 列宽：version 64、message 500（assistant_conversion_worker）。工人自报超了不该整条心跳写不进去——
        // 心跳写不进去，后端就当这个工人掉线了，手上的任务会被别人领走重做（第二轮多审 glm53flash P2-4）
        String longVersion = "v".repeat(80);
        String longMessage = "转".repeat(600);

        service.heartbeat("worker-1", "BUSY", null, 100, 12, 3, longVersion, longMessage, null);

        ArgumentCaptor<AssistantConversionWorker> saved = ArgumentCaptor.forClass(AssistantConversionWorker.class);
        verify(workers).upsert(saved.capture());
        assertEquals(64, saved.getValue().getVersion().length(), "version 裁到列宽");
        assertEquals(500, saved.getValue().getMessage().length(), "message 裁到列宽");
    }

    @Test
    void anOverlongWorkerIdIsRefusedWithAMessageInsteadOfFailingInsideTheDatabase() {
        // worker_id 是主键列 varchar(128)，lease_owner 也是 128：超长的标识认领时写不进、心跳也写不进
        ConversionException e = assertThrows(ConversionException.class,
            () -> service.claim("w".repeat(129)));
        assertEquals("WORKER", e.code());
        assertTrue(e.getMessage().contains("128"), "话里要说清上限是多少：" + e.getMessage());
        ConversionException beat = assertThrows(ConversionException.class,
            () -> service.heartbeat("w".repeat(129), "IDLE", null, 0, 0, 0, "1", null, null));
        assertEquals("WORKER", beat.code());
        verify(workers, never()).upsert(any());
    }

    /**
     * Q1-1·21（2026-12-10）：暂停正好插在「查过没暂停」与「插行」之间——SQL 里的 NOT EXISTS 挡住插入，
     * 回话必须是 PAUSED（管理员暂停了），不能说成笼统的「下单失败」。
     */
    @Test
    void pauseWinningTheRaceIsReportedAsPausedNotConflict() throws Exception {
        putPptx();
        AssistantConversionSetting paused = new AssistantConversionSetting();
        paused.setPaused("1");
        // 第一次读：还没暂停（放过前置检查）；插行返回 0 后第二次读：已经暂停
        when(settings.selectGlobal()).thenReturn(null, paused);
        when(workers.countAlive(any())).thenReturn(1L);
        when(tasks.insertOne(any())).thenReturn(0);
        when(tasks.selectByIdempotency(eq(TENANT), anyString())).thenReturn(null);

        ConversionException e = assertThrows(ConversionException.class,
            () -> service.submit(TENANT, USER, THREAD, "Q4-业务汇报.pptx", "pdf"));

        assertEquals("PAUSED", e.code(), "被暂停挡下要如实说暂停，不是下单失败：" + e.getMessage());
        verify(queue, never()).publish(any());
    }

    private AssistantConversionTask runningTask(long id) {
        AssistantConversionTask t = new AssistantConversionTask();
        t.setId(id);
        t.setTenantId(TENANT);
        t.setUserId(USER);
        t.setThreadId(THREAD);
        t.setSourcePath("Q4-业务汇报.pptx");
        t.setSourceName("Q4-业务汇报.pptx");
        t.setTargetFormat("pdf");
        t.setStatus(AssistantConversionTask.STATUS_RUNNING);
        t.setLeaseOwner("worker-1");
        t.setAttempts(1);
        t.setMaxAttempts(3);
        return t;
    }
}
