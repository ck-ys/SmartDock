package com.smartdock.assistant.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversionSetting;
import com.smartdock.assistant.domain.model.AssistantConversionTask;
import com.smartdock.assistant.domain.model.AssistantConversionWorker;
import com.smartdock.assistant.engine.conversion.AssistantConversionHolder;
import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.engine.conversion.ConversionQueuePort;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversionSettingMapper;
import com.smartdock.assistant.mapper.AssistantConversionTaskMapper;
import com.smartdock.assistant.mapper.AssistantConversionWorkerMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 文档转换运行时（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>职责：下单 → 落库 → 敲门；工人认领 → 写租约；回写完成 / 失败带 owner 双条件；
 * 租约到期巡检放回排队或标死信。队列只是门铃，<b>数据库是唯一真相</b>（设计页 §06）。</p>
 *
 * <p>安全：任务单带租户 / 用户 / 会话，内部接口只按任务号取，取之前由 service 校验归属；
 * 原文件只读，结果另存为新文件（{@code 原名-转PDF.pdf}），从不写回原件。</p>
 *
 * <p>为什么结果走会话文件夹而不是 sys_oss：本仓文件面板与助手工具都以会话文件夹为准
 * （写文件总板 v1.2 Q6/Q9），转换结果必须和用户在右栏看到的是同一份文件。设计页写的
 * {@code ossId} 是旧附件模型；这里按现仓口径改成会话相对路径。</p>
 */
@Slf4j
@Service
public class AssistantConversionService {

    static final String GLOBAL_TENANT = "000000";
    private static final ZoneOffset TZ = ZoneOffset.ofHours(8);
    static final long MAX_SOURCE_BYTES = 50L * 1024 * 1024;
    static final long MAX_RESULT_BYTES = 200L * 1024 * 1024;
    /** 幂等键落库的列宽（{@code idempotency_key varchar(200)}）；超长改存摘要，查重复单的口径不变 */
    static final int IDEMPOTENCY_KEY_MAX = 200;
    private static final Set<String> SOURCE_EXTS = Set.of("ppt", "pptx");
    private static final String TARGET_PDF = "pdf";
    /**
     * 重试也不会变好的失败（第二轮多审 glm54 P2-8）：同一个原件、同一个转换器，再做一遍结果一模一样——
     * 结果太大 / 交回的不是 PDF / 空文件 / 这一期不支持的格式 / 存不进会话文件夹。这几种直接判死信。
     * 工人自己报的 {@code CONVERT} 不在其中：可能是转换器卡了一下的偶发问题，照旧重试到次数用完。
     */
    private static final Set<String> FINAL_CODES = Set.of("TOO_BIG", "OUTPUT_INVALID", "EMPTY", "TARGET", "SAVE");
    /** 归档项目只读回放（Q5）：转换提交 / 结果回写一律按 THREAD 拒绝（项目恢复后再做） */
    static final String ARCHIVED_READONLY_MESSAGE = "项目已归档（只读回放），请先恢复项目后再操作";

    private final AssistantConversionTaskMapper taskMapper;
    private final AssistantConversionWorkerMapper workerMapper;
    private final AssistantConversionSettingMapper settingMapper;
    private final AssistantConversationMapper conversationMapper;
    private final ConversionQueuePort queue;
    private final WorkspaceManager workspaceManager;
    /** 工作区统一解析器（项目工作区批次）：项目任务的结果写到项目共享目录；归档项目拒绝转换 */
    private final AssistantWorkspaceScopeResolver scopeResolver;

    private final boolean enabled;
    private final int leaseSeconds;
    private final int maxAttempts;
    private final int workerWindowSeconds;

    /** 旧 10 参测试构造：无项目表（folder_id 一律按 THREAD 拒绝 fail-closed） */
    public AssistantConversionService(AssistantConversionTaskMapper taskMapper,
                                      AssistantConversionWorkerMapper workerMapper,
                                      AssistantConversionSettingMapper settingMapper,
                                      AssistantConversationMapper conversationMapper,
                                      ConversionQueuePort queue,
                                      WorkspaceManager workspaceManager,
                                      @Value("${assistant.conversion.enabled:false}") boolean enabled,
                                      @Value("${assistant.conversion.lease-seconds:120}") int leaseSeconds,
                                      @Value("${assistant.conversion.max-attempts:3}") int maxAttempts,
                                      @Value("${assistant.conversion.worker-window-seconds:60}") int workerWindowSeconds) {
        this(taskMapper, workerMapper, settingMapper, conversationMapper, queue, workspaceManager,
            enabled, leaseSeconds, maxAttempts, workerWindowSeconds,
            new AssistantWorkspaceScopeResolver(conversationMapper));
    }

    /** Spring 主构造（多注入统一解析器） */
    @Autowired
    public AssistantConversionService(AssistantConversionTaskMapper taskMapper,
                                      AssistantConversionWorkerMapper workerMapper,
                                      AssistantConversionSettingMapper settingMapper,
                                      AssistantConversationMapper conversationMapper,
                                      ConversionQueuePort queue,
                                      WorkspaceManager workspaceManager,
                                      @Value("${assistant.conversion.enabled:false}") boolean enabled,
                                      @Value("${assistant.conversion.lease-seconds:120}") int leaseSeconds,
                                      @Value("${assistant.conversion.max-attempts:3}") int maxAttempts,
                                      @Value("${assistant.conversion.worker-window-seconds:60}") int workerWindowSeconds,
                                      AssistantWorkspaceScopeResolver scopeResolver) {
        this.taskMapper = taskMapper;
        this.workerMapper = workerMapper;
        this.settingMapper = settingMapper;
        this.conversationMapper = conversationMapper;
        this.queue = queue;
        this.workspaceManager = workspaceManager;
        this.scopeResolver = scopeResolver;
        this.enabled = enabled;
        this.leaseSeconds = Math.max(30, leaseSeconds);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.workerWindowSeconds = Math.max(15, workerWindowSeconds);
    }

    /** 工具层拿到的是这个桥：engine 不反向依赖 service（与运行环境探活同一写法） */
    @PostConstruct
    void bindToolBridge() {
        AssistantConversionHolder.bind(this::submitForTool);
        AssistantConversionHolder.bindVisible(() -> enabled);
    }

    // ------------------------------------------------------------------ 下单

    /** 工具入口：只传会话相对路径与目标格式（设计页 §04 第 2 步） */
    private AssistantConversionHolder.SubmitOutcome submitForTool(String tenantId, Long userId, String threadId,
                                                                  String path, String target) {
        SubmitResult r = submit(tenantId, userId, threadId, path, target);
        return new AssistantConversionHolder.SubmitOutcome(r.task().getId(), r.task().getStatus(),
            r.message(), r.reused());
    }

    public record SubmitResult(AssistantConversionTask task, boolean reused, String message) {
    }

    private void checkAccepting() {
        if (!enabled) {
            throw new ConversionException("DISABLED", "当前环境未启用文档转换，可下载原文件");
        }
        if (isPaused()) {
            throw new ConversionException("PAUSED", "管理员暂停了文档转换，稍后再试");
        }
    }

    public SubmitResult submit(String tenantId, Long userId, String threadId, String rawPath, String targetFormat) {
        checkAccepting();
        String target = targetFormat == null || targetFormat.isBlank()
            ? TARGET_PDF : targetFormat.trim().toLowerCase(Locale.ROOT);
        if (!TARGET_PDF.equals(target)) {
            throw new ConversionException("TARGET", "这一期只支持转成 PDF");
        }
        if (threadId == null || threadId.isBlank()) {
            throw new ConversionException("THREAD", "会话编号不能为空");
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || !Objects.equals(conv.getUserId(), userId)) {
            throw new ConversionException("THREAD", "会话不存在或无权访问");
        }
        String path;
        try {
            path = WorkspacePaths.normalizeReadPath(rawPath);
        } catch (WorkspaceFileException e) {
            throw new ConversionException("PATH", e.getMessage());
        }
        String ext = extOf(path);
        if (!SOURCE_EXTS.contains(ext)) {
            throw new ConversionException("FORMAT", "只支持把 PPT / PPTX 转成 PDF（这一期）");
        }

        WorkspaceStore store = storeFor(tenantId, userId, threadId);
        Path source;
        long size;
        try {
            // 从没写过文件的会话：locateForToolRead 回 null，不是「路径错」而是「文件不存在」
            WorkspaceStore.ToolTarget located = store.locateForToolRead(path);
            if (located == null) {
                throw new ConversionException("MISSING", "会话里没有这个文件：" + path);
            }
            source = located.target();
            if (!Files.isRegularFile(source)) {
                throw new ConversionException("MISSING", "会话里没有这个文件：" + path);
            }
            size = Files.size(source);
        } catch (WorkspaceFileException e) {
            throw new ConversionException("PATH", e.getMessage());
        } catch (IOException e) {
            throw new ConversionException("MISSING", "会话里没有这个文件：" + path);
        }
        if (size > MAX_SOURCE_BYTES) {
            // 「这份有多大」向上取整（和上传口同一个口径）：50 MB 多一点说「这份有 51 MB」，
            // 说成 50 MB 跟在「上限 50 MB」后面读起来像没超
            throw new ConversionException("TOO_BIG", "文件太大：转换上限 50 MB，这份有 "
                + ((size + (1L << 20) - 1) >> 20) + " MB");
        }
        String idem = idempotencyKey(tenantId, threadId, path, target);
        AssistantConversionTask existing = taskMapper.selectByIdempotency(tenantId, idem);
        if (existing != null) {
            requireOwner(existing, tenantId, userId);
            // 打开预览和工具下单走同一入口。结束状态只读，工人离线也能看上次的结果。
            if (retryable(existing)) {
                return reused(existing);
            }
        }
        if (!hasAliveWorker()) {
            throw new ConversionException("NO_WORKER", "现在没有可用的转换工人，请稍后再试");
        }
        if (existing != null) {
            if (AssistantConversionTask.STATUS_DONE.equals(existing.getStatus())
                && !resultFileExists(store, existing.getResultPath())) {
                // 单子说做完了，但结果文件已经不在（容器重建 / 清理把会话文件夹抹了）：
                // 同一张单子放回排队重转，不能把一个 404 的路径交给前端
                if (taskMapper.reopenDone(tenantId, existing.getId(), maxAttempts) > 0) {
                    existing.setStatus(AssistantConversionTask.STATUS_QUEUED);
                    existing.setAttempts(0);
                    existing.setMaxAttempts(maxAttempts);
                    existing.setResultPath(null);
                    existing.setResultBytes(null);
                    existing.setErrorCode(null);
                    existing.setErrorMessage(null);
                    publishAfterSubmit(existing);
                    return new SubmitResult(existing, true, "上次转出来的文件已经不在了，这次重新转一遍");
                }
            }
            return reused(existing);
        }

        AssistantConversionTask task = new AssistantConversionTask();
        // 自定义 @Insert 的 SQL 直接写 #{t.id}，MP 不会替它生成主键——必须在这里显式 setId
        task.setId(IdWorker.getId());
        task.setTenantId(tenantId);
        task.setUserId(userId);
        task.setThreadId(threadId);
        task.setSourcePath(path);
        task.setSourceName(nameOf(path));
        task.setSourceBytes(size);
        task.setTargetFormat(target);
        task.setMaxAttempts(maxAttempts);
        task.setIdempotencyKey(idem);
        task.setCreateBy(userId);
        int inserted = taskMapper.insertOne(task);
        if (inserted == 0) {
            // 0 有两种来源：幂等键已存在，或「暂停」在插行那一刻先生效（SQL 里的 NOT EXISTS）。
            // 先按幂等键认领主的单子；没有的话再判暂停——被暂停挡下要说 PAUSED，不能说成「下单失败」。
            AssistantConversionTask winner = taskMapper.selectByIdempotency(tenantId, idem);
            if (winner != null) {
                requireOwner(winner, tenantId, userId);
                return reused(winner);
            }
            if (isPaused()) {
                throw new ConversionException("PAUSED", "管理员暂停了文档转换，稍后再试");
            }
            throw new ConversionException("CONFLICT", "下单失败，请稍后再试");
        }
        AssistantConversionTask saved = taskMapper.selectOneIgnore(task.getId());
        publishAfterSubmit(saved);
        return new SubmitResult(saved, false, "已排队，原件只读，完成后会出现在「本会话文件」");
    }

    private static void requireOwner(AssistantConversionTask task, String tenantId, Long userId) {
        if (tenantId == null || tenantId.isBlank() || !tenantId.equals(task.getTenantId())
            || userId == null || !userId.equals(task.getUserId())) {
            throw new ConversionException("NOT_FOUND", "没有这件转换任务");
        }
    }

    private static boolean retryable(AssistantConversionTask task) {
        return AssistantConversionTask.STATUS_FAILED.equals(task.getStatus())
            || AssistantConversionTask.STATUS_CANCELED.equals(task.getStatus());
    }

    private static SubmitResult reused(AssistantConversionTask task) {
        String message = retryable(task) ? statusText(task.getStatus()) : "这件已经在转换队列里了，不用重复下单";
        return new SubmitResult(task, true, message);
    }

    /**
     * 幂等键 = 租户 | 会话 | 原文件 | 目标格式。正常路径（6 位租户 + 36 位会话号 + 文件名）远不到列宽；
     * 四段都取理论最大值时是 367 位，超过列宽 200 会被数据库拒掉——这种改存 SHA-256 摘要（64 位），
     * 同一组输入永远得到同一个键，重复下单照样认得出是同一件。
     */
    static String idempotencyKey(String tenantId, String threadId, String path, String target) {
        String key = tenantId + "|" + threadId + "|" + path + "|" + target;
        return key.length() <= IDEMPOTENCY_KEY_MAX ? key : DigestUtil.sha256Hex(key);
    }

    /** 下单本身不在事务里（单条 insert 自动提交），落库后立刻敲门；门铃坏了由补扫兜底。 */
    private void publishAfterSubmit(AssistantConversionTask task) {
        if (task == null) {
            return;
        }
        queue.publish(new ConversionQueuePort.ConversionTaskNotify(
            task.getId(), task.getTenantId(), task.getAttempts() == null ? 0 : task.getAttempts(),
            System.currentTimeMillis()));
    }

    /** 结果文件还在不在会话文件夹里（不在了就当没做完，重转一遍）。 */
    private static boolean resultFileExists(WorkspaceStore store, String resultPath) {
        if (resultPath == null || resultPath.isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(store.locateForToolRead(resultPath).target());
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 工人协议

    public record ClaimResult(Long taskId, String tenantId, String threadId, String sourcePath,
                              String sourceName, long sourceBytes, String targetFormat, int attempt, String leaseId) {
    }

    /**
     * 同一工人可以再次认领同一任务，管理员也能重置尝试次数。每次认领单独编号，
     * 与工人标识一起放进原有的 128 位列。旧版已发出的租约仅能以原工人标识交回。
     */
    public static String leaseOwner(String workerId, String leaseId) {
        requireWorkerId(workerId);
        if (leaseId == null && !workerId.startsWith("lease:")) {
            return workerId;
        }
        if (leaseId == null || !leaseId.matches("[0-9]{1,19}")) {
            throw new ConversionException("LEASE", "缺少有效的认领编号");
        }
        return "lease:" + DigestUtil.sha256Hex(leaseId + ":" + workerId);
    }

    /** 长轮询里的「在门铃上等一会儿」；数据库补扫是兜底，所以等不到也会继续查库。 */
    public void awaitPulse(java.time.Duration timeout) {
        queue.await(timeout);
    }

    /** 认领一件；没有就返回 null（调用方自己决定等多久） */
    public ClaimResult claim(String workerId) {
        String leaseId = Long.toString(IdWorker.getId());
        LocalDateTime now = LocalDateTime.now();
        AssistantConversionTask task = taskMapper.claimNext(now, leaseOwner(workerId, leaseId), now.plusSeconds(leaseSeconds));
        if (task == null) {
            return null;
        }
        return new ClaimResult(task.getId(), task.getTenantId(), task.getThreadId(), task.getSourcePath(),
            task.getSourceName(), task.getSourceBytes(), task.getTargetFormat(),
            task.getAttempts() == null ? 1 : task.getAttempts(), leaseId);
    }

    /** 心跳：旧尝试既不能续租，也不能把工人当前任务改回旧任务。 */
    public void heartbeat(String workerId, String status, Long currentTaskId, Integer memUsedMb,
                          Integer cpuPercent, Integer doneToday, String version, String message, String leaseId) {
        requireWorkerId(workerId);
        if (currentTaskId != null && taskMapper.renewLease(currentTaskId, leaseOwner(workerId, leaseId),
            LocalDateTime.now().plusSeconds(leaseSeconds)) == 0) {
            return;
        }
        AssistantConversionWorker w = new AssistantConversionWorker();
        w.setWorkerId(workerId);
        w.setStatus(AssistantConversionWorker.STATUS_BUSY.equals(status)
            ? AssistantConversionWorker.STATUS_BUSY : AssistantConversionWorker.STATUS_IDLE);
        w.setCurrentTaskId(currentTaskId);
        w.setMemUsedMb(memUsedMb);
        w.setCpuPercent(cpuPercent);
        w.setDoneToday(doneToday == null ? 0 : Math.max(0, doneToday));
        // 列宽：version 64、message 500。工人自报超了就裁——整条心跳写不进去的话，后端会当这个工人掉线了
        w.setVersion(version == null ? null : clip(version, 64));
        w.setMessage(message == null ? null : clip(message, 500));
        w.setStartedAt(LocalDateTime.now());
        workerMapper.upsert(w);
    }

    /** worker_id 主键列是 128 位，超长的直接拒，别等进数据库才报错。 */
    private static void requireWorkerId(String workerId) {
        if (workerId == null || workerId.isBlank()) {
            throw new ConversionException("WORKER", "缺少工人标识");
        }
        if (workerId.length() > 128) {
            throw new ConversionException("WORKER", "工人标识太长（最多 128 个字符）");
        }
    }

    private static boolean ownsLease(AssistantConversionTask task, String owner) {
        return AssistantConversionTask.STATUS_RUNNING.equals(task.getStatus())
            && owner != null && owner.equals(task.getLeaseOwner());
    }

    /** 原文件只读：工人拿它去转换（路径已经过会话归属校验；只许当前租约主人取） */
    public Path sourceOf(Long taskId, String owner) {
        AssistantConversionTask task = requireTask(taskId);
        if (!ownsLease(task, owner)) {
            throw new ConversionException("NOT_OWNER", "这件任务不在你手上");
        }
        WorkspaceStore store = storeFor(task.getTenantId(), task.getUserId(), task.getThreadId());
        try {
            return store.locateForToolRead(task.getSourcePath()).target();
        } catch (IOException e) {
            throw new ConversionException("SOURCE", "原文件读不到了：" + task.getSourcePath());
        }
    }

    public record CompleteResult(boolean accepted, String status) {
    }

    /** 从核对租约到写文件、标完成一直持有任务行锁，避免旧回传与下一次认领交错写同名文件。 */
    @Transactional(rollbackFor = Exception.class)
    public CompleteResult complete(Long taskId, String owner, byte[] data) {
        AssistantConversionTask task = taskMapper.lockForCompletion(taskId);
        if (task == null) {
            throw new ConversionException("NOT_FOUND", "没有这件转换任务");
        }
        if (!ownsLease(task, owner)) {
            return new CompleteResult(false, task.getStatus());
        }
        if (!TARGET_PDF.equals(task.getTargetFormat())) {
            return rejected(task, owner, "TARGET", "这一期只支持 PDF");
        }
        if (data == null || data.length == 0) {
            return rejected(task, owner, "EMPTY", "转换出来是空文件，原件没有改动");
        }
        WorkspaceStore store = storeFor(task.getTenantId(), task.getUserId(), task.getThreadId());
        long limit = resultLimit(store);
        if (data.length > limit) {
            return rejected(task, owner, "TOO_BIG", tooBig(limit));
        }
        if (!looksLikePdf(data)) {
            return rejected(task, owner, "OUTPUT_INVALID", "工人交回的不是 PDF，已拒绝");
        }

        String resultPath = uniqueResultPath(store, task.getSourcePath());
        try {
            store.createBytes(resultPath, data);
        } catch (WorkspaceFileException e) {
            return rejected(task, owner, "SAVE", "结果存不进会话文件夹：" + e.getMessage());
        }
        int rows = taskMapper.markDone(taskId, owner, resultPath, (long) data.length);
        if (rows == 0) {
            // 条件更新未命中时，只清理本次在锁内新建的文件。
            deleteQuietly(store, resultPath);
            log.warn("转换结果未被接受，丢弃结果 task={}", taskId);
            return new CompleteResult(false, AssistantConversionTask.STATUS_RUNNING);
        }
        return new CompleteResult(true, AssistantConversionTask.STATUS_DONE);
    }

    /**
     * 结果上限（按任务号）：绝对上限 {@link #MAX_RESULT_BYTES} 和这个会话的单文件上限（默认 10 MB）取小。
     * 控制器在把 multipart 读进堆之前先拿它比工人声明的大小。
     *
     * <p>原来固定报 200 MB（第二轮多审 glm54 P2-8）：会话文件夹单个文件只收 10 MB，10–200 MB 的结果照样整个
     * 读进堆，再被存储层拒掉、记成「存不进去」、放回排队——同一个原件重转三遍才判失败。</p>
     */
    public long maxResultBytes(Long taskId) {
        AssistantConversionTask task = requireTask(taskId);
        return resultLimit(storeFor(task.getTenantId(), task.getUserId(), task.getThreadId()));
    }

    private long resultLimit(WorkspaceStore store) {
        return Math.min(MAX_RESULT_BYTES, store.fileLimit());
    }

    private static String tooBig(long limit) {
        return "转换结果超过 " + (limit >> 20) + " MB，已拒绝（同一个原件再转一遍还是这么大，不再重试）";
    }

    /** 声明的大小就超限的交回：不读内容，直接按 TOO_BIG 回记（与 {@link #complete} 同一句人话、同一个回法） */
    public CompleteResult rejectOversized(Long taskId, String owner) {
        AssistantConversionTask task = requireTask(taskId);
        if (!ownsLease(task, owner)) {
            return new CompleteResult(false, task.getStatus());
        }
        return rejected(task, owner, "TOO_BIG",
            tooBig(resultLimit(storeFor(task.getTenantId(), task.getUserId(), task.getThreadId()))));
    }

    /**
     * 交回不合格时的统一回法：回记失败原因，并把库里<b>实际</b>变成的状态原样回给工人——
     * 次数没用完是放回排队（QUEUED），用完了才是 FAILED；一行都没改到 = 这个工人已经不是租约主人
     * （被换主 / 已结束），回任务此刻的状态。以前这里写死回 FAILED：库里明明放回了排队，
     * 工人的日志却记成失败（2026-12-06 活体取证时抓到）。
     *
     * <p>例外是 {@link #FINAL_CODES} 里的几种：重试也不会变好，直接 FAILED，不占后面几次。</p>
     */
    private CompleteResult rejected(AssistantConversionTask task, String owner, String code, String message) {
        String status = fail(task.getId(), owner, code, message);
        return new CompleteResult(false,
            status.isEmpty() ? Objects.requireNonNullElse(task.getStatus(), AssistantConversionTask.STATUS_RUNNING) : status);
    }

    /** 失败上报（工人调，或上面几种不合格的交回）。返回库里实际变成的状态；空串 = 这条不是当前租约主人的活 */
    public String fail(Long taskId, String owner, String code, String message) {
        String normalized = code == null || code.isBlank() ? "FAILED" : clip(code, 32);
        String status = taskMapper.markFailed(taskId, owner, normalized,
            clip(message == null || message.isBlank() ? "转换失败，原件没有改动" : message, 1000),
            FINAL_CODES.contains(normalized));
        return status == null ? "" : status;
    }

    // ------------------------------------------------------------------ 用户侧

    public record TaskVo(Long id, Long userId, String sourcePath, String sourceName, long sourceBytes,
                         String targetFormat, String status, String statusText, String resultPath,
                         Long resultBytes, Long durationMs, String errorCode, String errorMessage,
                         int attempts, int maxAttempts, Long createTime, Long startedAt, Long finishedAt) {
    }

    /** 单文件预览按下单时的同一个键查询，不受会话最近 50 件的限制。 */
    public List<TaskVo> listForPreview(String tenantId, Long userId, String threadId, String rawPath) {
        String path;
        try {
            path = WorkspacePaths.normalizeReadPath(rawPath);
        } catch (WorkspaceFileException e) {
            throw new ConversionException("PATH", e.getMessage());
        }
        AssistantConversionTask task = taskMapper.selectByIdempotency(tenantId,
            idempotencyKey(tenantId, threadId, path, TARGET_PDF));
        if (task == null || !threadId.equals(task.getThreadId()) || !path.equals(task.getSourcePath())) {
            return List.of();
        }
        requireOwner(task, tenantId, userId);
        return List.of(toVo(task));
    }

    public List<TaskVo> listThread(String tenantId, Long userId, String threadId) {
        List<AssistantConversionTask> rows = taskMapper.listThread(tenantId, userId, threadId);
        List<TaskVo> out = new ArrayList<>(rows.size());
        for (AssistantConversionTask t : rows) {
            out.add(toVo(t));
        }
        return out;
    }

    /** 网页端点「PPT 预览」用：走同一套下单逻辑（幂等 / 暂停 / 工人在线都照查），回任务单视图 */
    public record SubmitView(TaskVo task, boolean reused, String message) {
    }

    public SubmitView submitView(String tenantId, Long userId, String threadId, String path, String target) {
        SubmitResult r = submit(tenantId, userId, threadId, path, target);
        return new SubmitView(toVo(r.task()), r.reused(), r.message());
    }

    public void cancelOwn(String tenantId, Long userId, Long id) {
        if (taskMapper.cancelOwn(tenantId, userId, id) == 0) {
            throw new ConversionException("NOT_QUEUED", "只有还在排队的任务能取消");
        }
    }

    public void retryOwn(String tenantId, Long userId, Long id) {
        AssistantConversionTask task = requireTask(id);
        requireOwner(task, tenantId, userId);
        checkAccepting();
        SubagentReadOnlyGuard.assertWritable(tenantId, task.getThreadId());
        storeFor(tenantId, userId, task.getThreadId()); // 会话异主、项目已归档时不能重新排队
        // 即使新一轮又很快失败，也不能让读到旧状态的另一次点击重新入队。
        if (!retryable(task) || taskMapper.retry(tenantId, userId, id, maxAttempts, task.getUpdateTime()) == 0) {
            throw new ConversionException("NOT_FAILED", "只有失败或已取消的任务能重试");
        }
        publishAfterSubmit(task);
    }

    // ------------------------------------------------------------------ 管理侧

    public record WorkerVo(String workerId, String status, Long currentTaskId, Integer memUsedMb,
                           Integer cpuPercent, Integer doneToday, String version, String message,
                           Long startedAt, Long lastHeartbeat, long heartbeatAgeSeconds) {
    }

    public record AdminVo(boolean enabled, boolean paused, String provider, boolean queueHealthy,
                          String status, String statusText, long queued, long oldestQueuedSeconds,
                          long doneToday, long failedToday, long deadLetters, long avgDurationMs,
                          long p95DurationMs, List<WorkerVo> workers, List<TaskVo> tasks) {
    }

    public AdminVo adminView() {
        boolean paused = isPaused();
        LocalDateTime since = LocalDateTime.now().minusDays(1);
        List<AssistantConversionWorker> workers = workerMapper.listAlive(
            LocalDateTime.now().minusSeconds(workerWindowSeconds));
        long queued = taskMapper.countQueued();
        long oldest = taskMapper.oldestQueuedSeconds();
        long done = taskMapper.countDoneSince(since);
        long failed = taskMapper.countFailedSince(since);
        long dead = taskMapper.countDeadLetters();
        long avg = taskMapper.avgDurationSince(since);
        long p95 = taskMapper.p95DurationSince(since);
        List<WorkerVo> workerVos = new ArrayList<>(workers.size());
        LocalDateTime now = LocalDateTime.now();
        for (AssistantConversionWorker w : workers) {
            workerVos.add(new WorkerVo(w.getWorkerId(), w.getStatus(), w.getCurrentTaskId(),
                w.getMemUsedMb(), w.getCpuPercent(), w.getDoneToday(), w.getVersion(), w.getMessage(),
                millis(w.getStartedAt()), millis(w.getLastHeartbeat()),
                w.getLastHeartbeat() == null ? 999_999 : Math.max(0,
                    java.time.Duration.between(w.getLastHeartbeat(), now).getSeconds())));
        }
        String status;
        String statusText;
        if (!enabled) {
            status = "DISABLED";
            statusText = "未启用";
        } else if (paused) {
            status = "PAUSED";
            statusText = "已暂停接单";
        } else if (workers.isEmpty() && queued > 0) {
            status = "NO_WORKER";
            statusText = "没有可用工人";
        } else if (oldest > 120) {
            status = "SLOW";
            statusText = "排队变长";
        } else {
            status = "RUNNING";
            statusText = "运行中";
        }
        List<TaskVo> tasks = new ArrayList<>();
        for (AssistantConversionTask t : taskMapper.listAdmin(null, 100)) {
            tasks.add(toVo(t));
        }
        return new AdminVo(enabled, paused, queue.providerName(), queue.healthy(), status, statusText,
            queued, oldest, done, failed, dead, avg, p95, workerVos, tasks);
    }

    public void setPaused(Long userId, boolean paused) {
        settingMapper.upsertGlobal(System.currentTimeMillis(), paused ? "1" : "0", userId);
    }

    public void adminRetry(Long id) {
        AssistantConversionTask task = requireTask(id);
        if (taskMapper.retryAdmin(task.getTenantId(), id, maxAttempts) == 0) {
            throw new ConversionException("NOT_FAILED", "只有失败的任务能重试");
        }
        publishAfterSubmit(taskMapper.selectOneIgnore(id));
    }

    public void adminCancel(Long id) {
        AssistantConversionTask task = requireTask(id);
        if (taskMapper.cancelAdmin(task.getTenantId(), id) == 0) {
            throw new ConversionException("NOT_QUEUED", "只有还在排队的任务能取消");
        }
    }

    // ------------------------------------------------------------------ 健康与巡检

    public record HealthVo(boolean up, String message) {
    }

    /**
     * 设计页 §09 口径：没排队任务 → UP（工人全掉线也不影响用户）；有排队且 60 秒没有工人心跳 → DOWN；
     * 暂停接单 → OUT_OF_SERVICE（不是故障）。聚合层把 OUT_OF_SERVICE 翻成 UP + 黄条。
     */
    public HealthVo health() {
        if (!enabled) {
            return new HealthVo(true, "文档转换未启用");
        }
        if (isPaused()) {
            return new HealthVo(true, "管理员暂停接单");
        }
        long queued = taskMapper.countQueued();
        long alive = workerMapper.countAlive(LocalDateTime.now().minusSeconds(workerWindowSeconds));
        if (queued > 0 && alive == 0) {
            return new HealthVo(false, "有 " + queued + " 件在排队，但 " + workerWindowSeconds + " 秒内没有工人心跳");
        }
        return new HealthVo(true, queued > 0 ? "有 " + queued + " 件排队，工人正常" : "没有排队任务");
    }

    /** 租约巡检：5 秒一次（设计页 §05）。到期且次数用尽 → 死信；还有次数 → 回排队。 */
    @Scheduled(fixedDelay = 5000L)
    public void sweepExpiredLeases() {
        try {
            LocalDateTime now = LocalDateTime.now();
            int dead = taskMapper.failExpired(now);
            int back = taskMapper.requeueExpired(now);
            if (dead > 0 || back > 0) {
                log.warn("转换租约巡检：{} 件转死信，{} 件放回排队", dead, back);
                if (back > 0) {
                    queue.publish(new ConversionQueuePort.ConversionTaskNotify(0L, GLOBAL_TENANT, 0,
                        System.currentTimeMillis()));
                }
            }
        } catch (RuntimeException e) {
            log.warn("转换租约巡检失败：{}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 内部

    private AssistantConversionTask requireTask(Long taskId) {
        AssistantConversionTask task = taskId == null ? null : taskMapper.selectOneIgnore(taskId);
        if (task == null) {
            throw new ConversionException("NOT_FOUND", "没有这件转换任务");
        }
        return task;
    }

    private boolean isPaused() {
        AssistantConversionSetting row = settingMapper.selectGlobal();
        return row != null && "1".equals(row.getPaused());
    }

    private boolean hasAliveWorker() {
        return workerMapper.countAlive(LocalDateTime.now().minusSeconds(workerWindowSeconds)) > 0;
    }

    /**
     * 按会话解析工作区（项目工作区批次）：项目任务在项目共享目录里找原件 / 写结果；
     * 归档项目（只读回放）拒绝转换，错误码沿用 THREAD（保持转换错误码体系）。
     * 解析器的 {@link WorkspaceFileException} 也翻成 {@code ConversionException("THREAD", msg)}。
     */
    private WorkspaceStore storeFor(String tenantId, Long userId, String threadId) {
        AssistantWorkspaceScopeResolver.WorkspaceScope scope;
        try {
            scope = scopeResolver.resolve(tenantId, userId, threadId);
        } catch (WorkspaceFileException e) {
            throw new ConversionException("THREAD", e.getMessage());
        }
        if (scope.archived()) {
            throw new ConversionException("THREAD", ARCHIVED_READONLY_MESSAGE);
        }
        return new WorkspaceStore(workspaceManager.getWorkspace(), tenantId, userId,
            scope.workspaceKey(), scope.threadId(), scope.projectScope());
    }

    private static String uniqueResultPath(WorkspaceStore store, String sourcePath) {
        String dir = parentOf(sourcePath);
        String base = stripExt(nameOf(sourcePath));
        Set<String> used = new HashSet<>();
        for (WorkspaceFile f : store.list()) {
            used.add(f.path().toLowerCase(Locale.ROOT));
        }
        for (int i = 1; i <= 20; i++) {
            String label = i == 1 ? "-转PDF" : "-转PDF" + i;
            String candidate = (dir.isEmpty() ? "" : dir + "/") + base + label + ".pdf";
            if (!used.contains(candidate.toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
        throw new ConversionException("NAME", "同名结果文件太多了，先把旧的「转PDF」文件移走或改名");
    }

    private static void deleteQuietly(WorkspaceStore store, String rel) {
        try {
            Files.deleteIfExists(store.locateForToolRead(rel).target());
        } catch (Exception e) {
            log.warn("删除孤儿转换结果失败 {}：{}", rel, e.getMessage());
        }
    }

    private static boolean looksLikePdf(byte[] data) {
        return data.length >= 5 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F'
            && data[4] == '-';
    }

    private static String extOf(String path) {
        String name = nameOf(path);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String nameOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String parentOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static Long millis(LocalDateTime t) {
        return t == null ? null : t.toInstant(TZ).toEpochMilli();
    }

    private static TaskVo toVo(AssistantConversionTask t) {
        return new TaskVo(t.getId(), t.getUserId(), t.getSourcePath(), t.getSourceName(),
            t.getSourceBytes() == null ? 0 : t.getSourceBytes(), t.getTargetFormat(), t.getStatus(),
            statusText(t.getStatus()), t.getResultPath(), t.getResultBytes(), t.getDurationMs(),
            t.getErrorCode(), t.getErrorMessage(),
            t.getAttempts() == null ? 0 : t.getAttempts(),
            t.getMaxAttempts() == null ? 3 : t.getMaxAttempts(),
            millis(t.getCreateTime()), millis(t.getStartedAt()), millis(t.getFinishedAt()));
    }

    private static String statusText(String status) {
        if (AssistantConversionTask.STATUS_QUEUED.equals(status)) {
            return "排队中";
        }
        if (AssistantConversionTask.STATUS_RUNNING.equals(status)) {
            return "转换中";
        }
        if (AssistantConversionTask.STATUS_DONE.equals(status)) {
            return "已完成";
        }
        if (AssistantConversionTask.STATUS_FAILED.equals(status)) {
            return "失败";
        }
        if (AssistantConversionTask.STATUS_CANCELED.equals(status)) {
            return "已取消";
        }
        return status;
    }
}
