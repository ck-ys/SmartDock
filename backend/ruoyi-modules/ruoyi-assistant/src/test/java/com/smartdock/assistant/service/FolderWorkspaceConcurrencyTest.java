package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.InstanceIdentityGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.domain.vo.WorkspaceFileVo;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.support.AssistantPiiFilter;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 项目工作区并发边界（阶段 3 并发审查 P1-1 / 事务锁窗口）：
 * <ul>
 *   <li>带 folderId 上传补挂普通草稿与不带 folderId 的并发上传必须串行：要么普通上传先落旧目录、补挂方 409，
 *       要么补挂先完成、普通上传看到项目归属写共享目录——绝不能出现会话已挂项目、文件却写进旧 threadId 目录；</li>
 *   <li>草稿补挂（`ConversationDraftService` / `RunLedgerService`）的事务内会话锁必须持有到事务完成
 *       （afterCompletion），不能体返回就放锁，否则提交前并发上传仍读到旧 folder_id。</li>
 * </ul>
 */
@Tag("local")
class FolderWorkspaceConcurrencyTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long FOLDER_ID = 88L;
    private static final String THREAD = "th-draft";
    private static final String PROJECT_KEY = "wk-proj";
    private static final byte[] BYTES = "并发内容".getBytes(StandardCharsets.UTF_8);

    private static WorkspaceScope projectScope() {
        AssistantFolder f = new AssistantFolder();
        f.setId(FOLDER_ID);
        f.setTenantId(TENANT);
        f.setUserId(USER);
        f.setWorkspaceKey(PROJECT_KEY);
        f.setIsArchived("0");
        f.setDelFlag("0");
        return new WorkspaceScope(PROJECT_KEY, null, FOLDER_ID, false, f);
    }

    private static AssistantConversation row(Long userId, String threadId, String isDraft, Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(100L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft(isDraft);
        c.setIsPinned("0");
        c.setFolderId(folderId);
        c.setFolderTask(folderId == null ? "0" : "1");
        return c;
    }

    private static void beginManualTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    /** 模拟事务完成（提交/回滚）：触发 afterCompletion，释放事务内注册的锁 */
    private static void finishManualTransaction() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        List<TransactionSynchronization> syncs =
            new ArrayList<>(TransactionSynchronizationManager.getSynchronizations());
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
        for (TransactionSynchronization s : syncs) {
            s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        }
    }

    /**
     * 事务尚未 afterCompletion 时，会话锁<b>和用户锁</b>都必须仍被持有（另一个线程都拿不到）；完成事务后立刻都能拿到。
     * 旧实现「锁内 CAS 完就放锁」在事务仍活跃时这里能直接拿到 → 红；只删用户锁不删会话锁 → 用户锁那半边红。
     */
    private void assertSessionLockHeldUntilTransactionCompletion() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch acquired = new CountDownLatch(1);
        CountDownLatch userAcquired = new CountDownLatch(1);
        ExecutorService ex = daemonPool(2);
        Future<?> worker = ex.submit(() -> {
            started.countDown();
            WorkspaceStore.underSessionLock(TENANT, USER, THREAD, () -> {
                acquired.countDown();
                return null;
            });
            return null;
        });
        Future<?> userWorker = ex.submit(() -> {
            WorkspaceStore.underUserLock(TENANT, USER, () -> {
                userAcquired.countDown();
                return null;
            });
            return null;
        });
        try {
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            // 等一小会儿，确认两把锁都拿不到（不是 worker 还没起步）
            Thread.sleep(300);
            assertThat(acquired.await(50, TimeUnit.MILLISECONDS))
                .as("事务未完成（afterCompletion 未触发）前，会话锁必须仍由补挂事务持有")
                .isFalse();
            assertThat(userAcquired.await(50, TimeUnit.MILLISECONDS))
                .as("事务未完成前，用户锁同样必须仍由补挂事务持有（否则并发上传能插进「CAS 已写、未提交」的窗口）")
                .isFalse();
            finishManualTransaction();
            assertThat(acquired.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(userAcquired.await(3, TimeUnit.SECONDS)).isTrue();
            worker.get(3, TimeUnit.SECONDS);
            userWorker.get(3, TimeUnit.SECONDS);
        } finally {
            finishManualTransaction();
            ex.shutdownNow();
        }
    }

    /**
     * 测试线程一律用守护线程：被测实现若漏放锁，worker 会永久卡在 {@code lock()}（不可中断），
     * 非守护线程会让测试 JVM 退不出去。
     */
    private static ExecutorService daemonPool(int n) {
        return Executors.newFixedThreadPool(n, r -> {
            Thread t = new Thread(r, "folder-ws-test-worker");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 死锁用例真失败时，两个上传线程会永久占着各自的用户锁和会话槽位锁；同 JVM 里后面的用例只要撞上这几个槽位
     * 就会永久阻塞——整套测试卡死而不是报红（复核 P2-4，撤回变红实测卡住）。所以用例收尾时把两张锁表整体换成新锁：
     * 死锁线程抱着旧锁对象等下去（守护线程，不挡 JVM 退出），后面的用例拿新锁。
     */
    private static void replaceLockTables() throws Exception {
        for (String name : new String[]{"LOCKS", "USER_LOCKS"}) {
            Field field = WorkspaceStore.class.getDeclaredField(name);
            field.setAccessible(true);
            ReentrantLock[] table = (ReentrantLock[]) field.get(null);
            for (int i = 0; i < table.length; i++) {
                table[i] = new ReentrantLock();
            }
        }
    }

    // ── P1-1：上传补挂与普通上传竞态 ───────────────────────────────────

    @Test
    @Timeout(30)
    void 并发上传_带folderId补挂与普通上传不产生旧目录孤儿文件(@TempDir Path base) throws Exception {
        AssistantConversation draft = row(USER, THREAD, "1", null);
        Map<String, AssistantConversation> rows = new ConcurrentHashMap<>();
        rows.put(THREAD, draft);

        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(eq(TENANT), anyString()))
            .thenAnswer(inv -> rows.get(inv.getArgument(1, String.class)));
        doAnswer(inv -> {
            AssistantConversation c = inv.getArgument(0);
            return rows.putIfAbsent(c.getThreadId(), c) == null ? 1 : 0;
        }).when(conversations).insertProjectDraftIgnore(any());
        CountDownLatch bound = new CountDownLatch(1);
        doAnswer(inv -> {
            AssistantConversation c = rows.get(inv.getArgument(2, String.class));
            if (c != null && "1".equals(c.getIsDraft()) && c.getFolderId() == null && USER.equals(c.getUserId())) {
                c.setFolderId(inv.getArgument(3, Long.class));
                c.setFolderTask("1");
                bound.countDown();
                return 1;
            }
            return 0;
        }).when(conversations).bindDraftFolder(anyString(), anyLong(), anyString(), anyLong());

        AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);
        CountDownLatch plainInResolve = new CountDownLatch(1);
        when(resolver.resolve(TENANT, USER, THREAD)).thenAnswer(inv -> {
            // 读到「补挂前」的普通作用域；然后停在这里等补挂方完成（旧实现无外层锁 → 补挂方能完成）
            WorkspaceScope plain = new WorkspaceScope(THREAD, THREAD, null, false, null);
            plainInResolve.countDown();
            bound.await(1200, TimeUnit.MILLISECONDS);
            return plain;
        });
        when(resolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(projectScope());
        WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
        when(workspaceManager.getWorkspace()).thenReturn(base);
        WorkspaceFileService svc = new WorkspaceFileService(conversations, base,
            mock(WorkspaceTrashLedger.class), resolver);

        ExecutorService pool = daemonPool(2);
        try {
            Future<WorkspaceFileVo> plain = pool.submit(
                () -> svc.upload(TENANT, USER, THREAD, "普通.txt", BYTES));
            assertThat(plainInResolve.await(3, TimeUnit.SECONDS)).isTrue();
            Future<WorkspaceFileVo> project = pool.submit(
                () -> svc.upload(TENANT, USER, THREAD, "项目.txt", BYTES, FOLDER_ID));

            WorkspaceFileVo plainVo = plain.get(10, TimeUnit.SECONDS);
            Throwable projectError = null;
            try {
                project.get(10, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                projectError = e.getCause();
            }

            // 允许的结果：普通上传先写入旧目录 → 带 folderId 补挂看到非空目录 409，会话不改挂项目
            assertThat(plainVo).isNotNull();
            assertThat(projectError).isInstanceOf(WorkspaceFileException.class);
            assertThat(((WorkspaceFileException) projectError).status()).isEqualTo(409);
            assertThat(((WorkspaceFileException) projectError).getMessage()).isEqualTo("草稿已有文件，请新建任务");
            assertThat(rows.get(THREAD).getFolderId()).isNull();

            Path plainDir = WorkspacePaths.sessionDir(base, TENANT, USER, THREAD);
            Path projectDir = WorkspacePaths.sessionDir(base, TENANT, USER, PROJECT_KEY);
            assertThat(Files.exists(plainDir.resolve("普通.txt"))).isTrue();
            assertThat(Files.exists(plainDir.resolve("项目.txt"))).isFalse();
            assertThat(Files.exists(projectDir.resolve("项目.txt"))).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }

    // ── 数据边界 P1：跨用户 64 槽位会话锁反向获取死锁回归 ─────────────

    private static final int LOCK_STRIPES = 64;

    private static int stripe(String tenant, Long userId, String threadId) {
        String key = WorkspacePaths.safeSegment(tenant) + "/" + userId + "/" + WorkspacePaths.safeSegment(threadId);
        return Math.floorMod(key.hashCode(), LOCK_STRIPES);
    }

    /** 暴力找映射到指定会话锁槽位的目录键（测试构造跨用户反向槽位用） */
    private static String keyForStripe(String tenant, Long userId, int stripe) {
        for (int i = 0; i < 200_000; i++) {
            String candidate = "th-" + stripe + "-" + i;
            if (stripe(tenant, userId, candidate) == stripe) {
                return candidate;
            }
        }
        throw new IllegalStateException("找不到槽位 " + stripe + " 的键");
    }

    @Test
    @Timeout(30)
    void 并发上传_跨用户槽位互换不死锁(@TempDir Path base) throws Exception {
        Long userA = 7L;
        Long userB = 8L;
        // A：thread 槽位 0 → workspace 槽位 1；B：thread 槽位 1 → workspace 槽位 0（互换）
        String threadA = keyForStripe(TENANT, userA, 0);
        String workspaceA = keyForStripe(TENANT, userA, 1);
        String threadB = keyForStripe(TENANT, userB, 1);
        String workspaceB = keyForStripe(TENANT, userB, 0);
        assertThat(stripe(TENANT, userA, threadA)).isEqualTo(0);
        assertThat(stripe(TENANT, userA, workspaceA)).isEqualTo(1);
        assertThat(stripe(TENANT, userB, threadB)).isEqualTo(1);
        assertThat(stripe(TENANT, userB, workspaceB)).isEqualTo(0);
        assertUserLocksAreDistinct(userA, userB);

        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(eq(TENANT), anyString())).thenAnswer(inv -> {
            String tid = inv.getArgument(1, String.class);
            if (threadA.equals(tid)) {
                return row(userA, threadA, "0", 101L);
            }
            if (threadB.equals(tid)) {
                return row(userB, threadB, "0", 202L);
            }
            return null;
        });
        AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);
        CyclicBarrier barrier = new CyclicBarrier(2);
        when(resolver.resolveByFolder(eq(TENANT), eq(userA), eq(101L))).thenAnswer(inv -> {
            barrier.await(5, TimeUnit.SECONDS);
            return new WorkspaceScope(workspaceA, null, 101L, false, null);
        });
        when(resolver.resolveByFolder(eq(TENANT), eq(userB), eq(202L))).thenAnswer(inv -> {
            barrier.await(5, TimeUnit.SECONDS);
            return new WorkspaceScope(workspaceB, null, 202L, false, null);
        });
        WorkspaceFileService svc = new WorkspaceFileService(conversations, base,
            mock(WorkspaceTrashLedger.class), resolver);

        ExecutorService pool = daemonPool(2);
        try {
            Future<WorkspaceFileVo> fa = pool.submit(
                () -> svc.upload(TENANT, userA, threadA, "a.txt", BYTES, 101L));
            Future<WorkspaceFileVo> fb = pool.submit(
                () -> svc.upload(TENANT, userB, threadB, "b.txt", BYTES, 202L));
            // 旧实现持 thread 会话锁后又在写盘时等 workspace 会话锁：两个用户反向槽位会永久互等
            assertThat(fa.get(5, TimeUnit.SECONDS)).isNotNull();
            assertThat(fb.get(5, TimeUnit.SECONDS)).isNotNull();
        } finally {
            pool.shutdownNow();
            // 真死锁时上面两把用户锁 + 两个会话槽位会被卡死的线程永久占着：换掉整张锁表，别连累同 JVM 的后续用例
            replaceLockTables();
        }
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, userA, workspaceA).resolve("a.txt")))
            .isTrue();
        assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, userB, workspaceB).resolve("b.txt")))
            .isTrue();
    }

    /** 前提：两个用户的用户锁不是同一把（否则两线程在 barrier 前就串行，这条用例测不到「跨用户」） */
    private static void assertUserLocksAreDistinct(Long userA, Long userB) throws Exception {
        ExecutorService probe = daemonPool(2);
        CountDownLatch aHeld = new CountDownLatch(1);
        CountDownLatch aRelease = new CountDownLatch(1);
        CountDownLatch bGot = new CountDownLatch(1);
        try {
            // A 拿着自己的用户锁不放，直到主线程说可以放
            Future<?> holdA = probe.submit(() -> {
                WorkspaceStore.underUserLock(TENANT, userA, () -> {
                    aHeld.countDown();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (aRelease.getCount() > 0 && System.nanoTime() < deadline) {
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
                    }
                    return null;
                });
                return null;
            });
            assertThat(aHeld.await(3, TimeUnit.SECONDS)).isTrue();
            // A 还持锁时，B 必须能拿到自己的用户锁（不是同一把）
            probe.submit(() -> {
                WorkspaceStore.underUserLock(TENANT, userB, () -> {
                    bGot.countDown();
                    return null;
                });
                return null;
            });
            assertThat(bGot.await(3, TimeUnit.SECONDS))
                .as("user %s 与 user %s 必须落在不同的用户锁槽位", userA, userB).isTrue();
            aRelease.countDown();
            holdA.get(3, TimeUnit.SECONDS);
        } finally {
            aRelease.countDown();
            probe.shutdownNow();
        }
    }

    // ── 复核 P2-3：草稿清理与普通上传必须在同一把用户锁上串行 ────────────

    @Test
    @Timeout(30)
    void 并发上传_草稿清理与普通上传串行_不留下无主文件(@TempDir Path base) throws Exception {
        AssistantConversation draft = row(USER, THREAD, "1", null);
        AtomicReference<AssistantConversation> live = new AtomicReference<>(draft);
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(eq(TENANT), anyString())).thenAnswer(inv -> live.get());
        doAnswer(inv -> {
            live.set(null);   // 行被删：之后 selectByThread 查不到
            return 1;
        }).when(conversations).deleteDraft(100L);
        when(conversations.selectStaleDrafts(anyInt(), anyInt(), anyLong())).thenReturn(List.of(draft));

        AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);
        CountDownLatch plainInResolve = new CountDownLatch(1);
        CountDownLatch goWrite = new CountDownLatch(1);
        when(resolver.resolve(TENANT, USER, THREAD)).thenAnswer(inv -> {
            // 上传已读到草稿行、正拿着用户锁解析目录；停在这里，给清理任务「插进读行与落盘之间」的机会
            plainInResolve.countDown();
            goWrite.await(5, TimeUnit.SECONDS);
            return new WorkspaceScope(THREAD, THREAD, null, false, null);
        });
        WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
        when(workspaceManager.getWorkspace()).thenReturn(base);
        WorkspaceFileService uploads = new WorkspaceFileService(conversations, base,
            mock(WorkspaceTrashLedger.class), resolver);
        AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
        when(folderMapper.existsByWorkspace(TENANT, USER, THREAD)).thenReturn(false);
        DraftCleanupService cleanup = new DraftCleanupService(conversations, workspaceManager,
            mock(WorkspaceTrashLedger.class), folderMapper);

        ExecutorService pool = daemonPool(2);
        try {
            Future<WorkspaceFileVo> upload = pool.submit(
                () -> uploads.upload(TENANT, USER, THREAD, "a.txt", BYTES));
            assertThat(plainInResolve.await(3, TimeUnit.SECONDS)).isTrue();
            Future<Integer> swept = pool.submit(cleanup::sweep);
            // 上传还拿着用户锁：清理不许抢在「读行」与「落盘」之间把行删掉
            //（旧实现清理只拿会话锁 → 这里 sweep 立刻跑完、行被删、上传随后 200 却留下无主文件）
            assertThrows(TimeoutException.class, () -> swept.get(300, TimeUnit.MILLISECONDS),
                "上传持用户锁期间，草稿清理必须等着（同一把用户锁串行）");
            goWrite.countDown();
            assertThat(upload.get(5, TimeUnit.SECONDS)).isNotNull();
            // 上传落盘后清理才进来：看到文件就跳过，行不删
            assertThat(swept.get(5, TimeUnit.SECONDS)).isZero();
            verify(conversations, never()).deleteDraft(anyLong());
            assertThat(live.get()).isNotNull();
            assertThat(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, THREAD).resolve("a.txt"))).isTrue();
        } finally {
            goWrite.countDown();
            pool.shutdownNow();
        }
    }

    // ── 事务内补挂锁持有到事务完成 ─────────────────────────────────────

    @Test
    @Timeout(30)
    void 草稿补挂_事务未完成前会话锁不释放(@TempDir Path base) throws Exception {
        AssistantConversation draft = row(USER, THREAD, "1", null);
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);
        WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
        when(resolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(projectScope());
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(draft);
        when(workspaceManager.getWorkspace()).thenReturn(base);
        doAnswer(inv -> {
            draft.setFolderId(FOLDER_ID);
            draft.setFolderTask("1");
            return 1;
        }).when(conversations).bindDraftFolder(TENANT, USER, THREAD, FOLDER_ID);
        ConversationDraftService svc = new ConversationDraftService(conversations, resolver, workspaceManager);

        beginManualTransaction();
        try {
            AssistantConversation out = svc.ensureDraft(TENANT, USER, THREAD, FOLDER_ID);
            assertThat(out.getFolderId()).isEqualTo(FOLDER_ID);
            assertSessionLockHeldUntilTransactionCompletion();
        } finally {
            finishManualTransaction();
        }
    }

    @Test
    @Timeout(30)
    void 首句补挂_事务未完成前会话锁不释放(@TempDir Path base) throws Exception {
        AssistantConversation draft = row(USER, THREAD, "1", null);
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
        AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
        AssistantRunIssueMapper issueMapper = mock(AssistantRunIssueMapper.class);
        AssistantPiiFilter piiFilter = mock(AssistantPiiFilter.class);
        InstanceIdentityGateway instanceIdentity = mock(InstanceIdentityGateway.class);
        MessageWriteService messageWriteService = mock(MessageWriteService.class);
        AssistantWorkspaceScopeResolver resolver = mock(AssistantWorkspaceScopeResolver.class);
        WorkspaceManager workspaceManager = mock(WorkspaceManager.class);

        when(resolver.resolveByFolder(TENANT, USER, FOLDER_ID)).thenReturn(projectScope());
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(draft);
        when(workspaceManager.getWorkspace()).thenReturn(base);
        doAnswer(inv -> {
            draft.setFolderId(FOLDER_ID);
            draft.setFolderTask("1");
            return 1;
        }).when(conversations).bindDraftFolder(TENANT, USER, THREAD, FOLDER_ID);
        doAnswer(inv -> {
            draft.setIsDraft("0");
            return 1;
        }).when(conversations).promoteDraft(TENANT, USER, THREAD, "首条标题");
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);

        RunLedgerService svc = new RunLedgerService(conversations, messageMapper, runMapper, issueMapper,
            piiFilter, instanceIdentity, messageWriteService, resolver, workspaceManager);

        beginManualTransaction();
        try {
            WorkspaceScope out = svc.persistUserRound(TENANT, USER, THREAD, "run-1", "首条标题", "你好", FOLDER_ID);
            assertThat(out.folderId()).isEqualTo(FOLDER_ID);
            assertSessionLockHeldUntilTransactionCompletion();
        } finally {
            finishManualTransaction();
        }
    }
}
