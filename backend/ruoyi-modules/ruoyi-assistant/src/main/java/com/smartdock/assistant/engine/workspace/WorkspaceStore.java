package com.smartdock.assistant.engine.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 会话文件的存储层（写文件拍板板 2026-12-04，Q6 / Q8 / Q9 / Q14）。
 *
 * <p>能力：写（新建或覆盖）／精确替换／恢复某一版／读（含截断）／列清单／列版本／touch／占用量。
 * 留底落在会话文件夹外面（{@link WorkspacePaths#backupDir}），每个文件最多留 5 份；版本号 = 第几次写入，
 * 恢复本身也是一次写入（先给当前内容留底）。</p>
 *
 * <p><b>配额</b>（Q8）：单文件 10 MB；会话 50 MB 只算当前文件（这批没有删除界面，留底也算会话占用会
 * 把用户困死）；用户 500 MB 算当前文件 ＋ 留底（留底也是盘上占用）。系统归档目录
 * {@code large_tool_results} 两边都不算（用户看不到也删不掉它，多审回修 S1-07）。</p>
 *
 * <p><b>并发</b>：按「租户/用户」和「租户/用户/会话」各取一把分段锁（固定 64 条，不随会话增长）。
 * 写 / 改 / 恢复先拿用户锁、再拿会话锁（同一用户两个会话同时写不能都放行，多审回修 S1-03）；
 * 读 / 列只拿会话锁。写入走「临时文件 ＋ 原子 move」，读数不会读到半截文件。</p>
 *
 * <p><b>路径</b>：读写两边都按真实路径核一次——会话文件夹里要是被放了个指到外面的链接（符号链接 /
 * Windows 目录联接），一律 400；版本链按盘上真实拼写来串（大小写不敏感的卷上 {@code REPORT.md} 和
 * {@code report.md} 是同一个文件，多审回修 S1-02）。</p>
 */
@Slf4j
public class WorkspaceStore {

    public static final long DEFAULT_SESSION_LIMIT = 50L * 1024 * 1024;
    public static final long DEFAULT_USER_LIMIT = 500L * 1024 * 1024;
    public static final long DEFAULT_FILE_LIMIT = 10L * 1024 * 1024;
    /** 读内容兜底上限 256 KB：网页右栏另按 assistant.workspace.preview-limit-bytes 传更明确的上限 */
    public static final int DEFAULT_READ_LIMIT = 256 * 1024;
    /** 每个文件最多留几份底 */
    public static final int MAX_BACKUPS = 5;
    /** 回收站保留天数（Q1，2026-12-17）：{@code expiresAt = deletedAt + 30 天}，GMT+8 墙上时间 */
    public static final int TRASH_RETENTION_DAYS = 30;
    static final ZoneId TRASH_ZONE = ZoneId.of("Asia/Shanghai");
    /** 回收站条目目录里记录「这一项原来是不是上传原件」的清单文件（恢复时还原 .originals） */
    private static final String TRASH_ORIGINALS_FILE = ".originals.json";

    private static final Pattern BACKUP_NAME = Pattern.compile("^v(\\d+)-(\\d+)-(.+)$");
    /** 落盘过程中的临时文件（{@code .writing-*.tmp} 新内容 / {@code .backup-*.tmp} 留底）：不是用户的文件 */
    private static final Pattern TEMP_NAME = Pattern.compile("^\\.(writing|backup)-.*\\.tmp$");
    /** 临时文件放了这么久就算「上次写到一半进程被杀留下的」，下一次写入顺手清掉 */
    private static final long STALE_TEMP_MILLIS = 10L * 60 * 1000;
    private static final int LOCK_STRIPES = 64;
    private static final ReentrantLock[] LOCKS = new ReentrantLock[LOCK_STRIPES];
    /** 用户级的锁（用户配额用），和会话锁 {@link #LOCKS} 分开 */
    private static final ReentrantLock[] USER_LOCKS = new ReentrantLock[LOCK_STRIPES];

    static {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            LOCKS[i] = new ReentrantLock();
            USER_LOCKS[i] = new ReentrantLock();
        }
    }

    private final Path base;
    private final String tenantId;
    private final Long userId;
    /** 磁盘目录键（项目工作区批次）：普通会话=threadId；项目=folder.workspace_key；子体=parentWorkspaceKey */
    private final String workspaceKey;
    private final String threadId;
    /** true=项目共享工作区（配额 / 文案按项目算）；false=普通会话或普通子体 */
    private final boolean projectScope;
    private final Path sessionDir;
    private final Path backupDir;
    /** 会话配额统计根：普通 / 项目父=sessionDir；项目子体=项目共享根；普通子体=子体 sessionDir */
    private final Path quotaSessionDir;
    private final Path userRoot;
    private final Path userBackupRoot;
    private final Path trashDir;
    private final WorkspaceTrashLedger trashLedger;
    private final long sessionLimit;
    private final long userLimit;
    private final long fileLimit;
    /** 分段锁键：普通会话=workspaceKey；子体=parentWorkspaceKey#sub:&lt;parentThreadId&gt;:&lt;slug&gt;（同项目同任务同 slug 共用一把锁） */
    private final String lockThreadKey;
    /** 回收站台账作用域：普通 / 项目=workspaceKey；子体=scopeKey（与父会话回收站互不可见） */
    private final String trashScopeId;
    /** true=子智能体作用域（sessionDir 在父工作区 subagents/&lt;parentThreadId&gt;/&lt;slug&gt; 下） */
    private final boolean subagentScope;

    public WorkspaceStore(Path base, String tenantId, Long userId, String threadId) {
        this(base, tenantId, userId, threadId, threadId, false, DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT,
            DEFAULT_FILE_LIMIT, null, null, null, null);
    }

    public WorkspaceStore(Path base, String tenantId, Long userId, String threadId,
                          long sessionLimit, long userLimit, long fileLimit) {
        this(base, tenantId, userId, threadId, threadId, false, sessionLimit, userLimit, fileLimit, null, null, null, null);
    }

    /** 带回收站台账的构造（会话文件整理 Q1）：单测 / 非 Spring 场景直接传台账实现（可传 null = 回收站不可用） */
    public WorkspaceStore(Path base, String tenantId, Long userId, String threadId, WorkspaceTrashLedger trashLedger) {
        this(base, tenantId, userId, threadId, threadId, false, DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT,
            DEFAULT_FILE_LIMIT, trashLedger, null, null, null);
    }

    public WorkspaceStore(Path base, String tenantId, Long userId, String threadId,
                          long sessionLimit, long userLimit, long fileLimit, WorkspaceTrashLedger trashLedger) {
        this(base, tenantId, userId, threadId, threadId, false, sessionLimit, userLimit, fileLimit, trashLedger, null, null, null);
    }

    /** 项目工作区构造（项目工作区批次，2026-12-20）：workspaceKey 与 threadId 分开；threadId 可为 null 仅用于项目信息只读 store */
    public WorkspaceStore(Path base, String tenantId, Long userId, String workspaceKey, String threadId,
                          boolean projectScope) {
        this(base, tenantId, userId, workspaceKey, threadId, projectScope, DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT,
            DEFAULT_FILE_LIMIT, null, null, null, null);
    }

    public WorkspaceStore(Path base, String tenantId, Long userId, String workspaceKey, String threadId,
                          boolean projectScope, long sessionLimit, long userLimit, long fileLimit) {
        this(base, tenantId, userId, workspaceKey, threadId, projectScope, sessionLimit, userLimit, fileLimit,
            null, null, null, null);
    }

    public WorkspaceStore(Path base, String tenantId, Long userId, String workspaceKey, String threadId,
                          boolean projectScope, WorkspaceTrashLedger trashLedger) {
        this(base, tenantId, userId, workspaceKey, threadId, projectScope, DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT,
            DEFAULT_FILE_LIMIT, trashLedger, null, null, null);
    }

    public WorkspaceStore(Path base, String tenantId, Long userId, String workspaceKey, String threadId,
                          boolean projectScope, long sessionLimit, long userLimit, long fileLimit,
                          WorkspaceTrashLedger trashLedger) {
        this(base, tenantId, userId, workspaceKey, threadId, projectScope, sessionLimit, userLimit, fileLimit,
            trashLedger, null, null, null);
    }

    /**
     * 子智能体作用域 store（项目工作区批次，2026-12-20）：会话目录=
     * {@code s/<租户>/<用户>/<parentWorkspaceKey>/subagents/<父任务号>/<slug>}，
     * 留底目录同构放到 {@code backup/...}；用户配额 / 留底根仍与父工作区共用。
     * {@link #threadId()} 返回 scopeKey（供读后写账本 / 工具守卫隔离）；分段锁按
     * 父工作区 + 父任务号 + slug 共用，同项目两条任务同名 slug 不串目录也不串锁。
     *
     * @param parentWorkspaceKey 父工作区目录键（普通父=parentThreadId；项目父=folder.workspace_key）
     * @param parentThreadId     父任务号（进目录名的一段，单独 safeSegment；用于隔离同项目不同任务）
     * @param subagentSlug       子智能体 slug（必须符合 {@link WorkspacePaths#isValidSubagentSlug(String)}）
     * @param scopeKey           子体会话标识（用于回收站 / 读后写账本 / 工具守卫）
     * @param projectScope       父工作区是否项目共享工作区（true=子体配额计入项目 50MB，文案「这个项目」）
     */
    public static WorkspaceStore forSubagent(Path base, String tenantId, Long userId,
                                             String parentWorkspaceKey, String parentThreadId,
                                             String subagentSlug, String scopeKey, boolean projectScope) {
        return forSubagent(base, tenantId, userId, parentWorkspaceKey, parentThreadId, subagentSlug, scopeKey,
            projectScope, DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT, DEFAULT_FILE_LIMIT, null);
    }

    public static WorkspaceStore forSubagent(Path base, String tenantId, Long userId,
                                             String parentWorkspaceKey, String parentThreadId,
                                             String subagentSlug, String scopeKey, boolean projectScope,
                                             long sessionLimit, long userLimit, long fileLimit,
                                             WorkspaceTrashLedger trashLedger) {
        if (parentThreadId == null || parentThreadId.isBlank()) {
            throw new IllegalArgumentException("父会话标识不能为空");
        }
        if (parentWorkspaceKey == null || parentWorkspaceKey.isBlank()) {
            throw new IllegalArgumentException("父工作区标识不能为空");
        }
        if (scopeKey == null || scopeKey.isBlank()) {
            throw new IllegalArgumentException("子体会话标识不能为空");
        }
        return new WorkspaceStore(base, tenantId, userId, parentWorkspaceKey, scopeKey, projectScope,
            sessionLimit, userLimit, fileLimit, trashLedger, parentWorkspaceKey, parentThreadId, subagentSlug);
    }

    /** 旧 6 参子体重载：委托 {@code parentWorkspaceKey=parentThreadId}、{@code projectScope=false}（路径为新布局） */
    public static WorkspaceStore forSubagent(Path base, String tenantId, Long userId,
                                             String parentThreadId, String subagentSlug, String scopeKey) {
        return forSubagent(base, tenantId, userId, parentThreadId, parentThreadId, subagentSlug, scopeKey, false,
            DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT, DEFAULT_FILE_LIMIT, null);
    }

    /** 旧 10 参子体重载：委托 {@code parentWorkspaceKey=parentThreadId}、{@code projectScope=false}（路径为新布局） */
    public static WorkspaceStore forSubagent(Path base, String tenantId, Long userId,
                                             String parentThreadId, String subagentSlug, String scopeKey,
                                             long sessionLimit, long userLimit, long fileLimit,
                                             WorkspaceTrashLedger trashLedger) {
        return forSubagent(base, tenantId, userId, parentThreadId, parentThreadId, subagentSlug, scopeKey, false,
            sessionLimit, userLimit, fileLimit, trashLedger);
    }

    private WorkspaceStore(Path base, String tenantId, Long userId, String workspaceKey, String threadId,
                           boolean projectScope, long sessionLimit, long userLimit, long fileLimit,
                           WorkspaceTrashLedger trashLedger, String parentWorkspaceKey, String parentThreadId,
                           String subagentSlug) {
        this.base = base.toAbsolutePath().normalize();
        this.tenantId = tenantId;
        this.userId = userId;
        this.workspaceKey = workspaceKey;
        this.threadId = threadId;
        this.projectScope = projectScope;
        this.subagentScope = subagentSlug != null;
        if (subagentSlug != null) {
            this.lockThreadKey = parentWorkspaceKey + "#sub:" + parentThreadId + ":" + subagentSlug;
            this.sessionDir = WorkspacePaths.subagentSessionDir(this.base, tenantId, userId,
                parentWorkspaceKey, parentThreadId, subagentSlug);
            this.backupDir = WorkspacePaths.subagentBackupDir(this.base, tenantId, userId,
                parentWorkspaceKey, parentThreadId, subagentSlug);
        } else {
            this.lockThreadKey = workspaceKey;
            this.sessionDir = WorkspacePaths.sessionDir(this.base, tenantId, userId, workspaceKey);
            this.backupDir = WorkspacePaths.backupDir(this.base, tenantId, userId, workspaceKey);
        }
        this.quotaSessionDir = subagentSlug == null
            ? this.sessionDir
            : (projectScope
                ? WorkspacePaths.sessionDir(this.base, tenantId, userId, parentWorkspaceKey)
                : this.sessionDir);
        this.userRoot = WorkspacePaths.userRoot(this.base, tenantId, userId);
        this.userBackupRoot = WorkspacePaths.userBackupRoot(this.base, tenantId, userId);
        this.trashScopeId = subagentSlug != null ? threadId : workspaceKey;
        this.trashDir = WorkspacePaths.trashDir(this.base, tenantId, userId, trashScopeId);
        this.trashLedger = trashLedger;
        this.sessionLimit = sessionLimit;
        this.userLimit = userLimit;
        this.fileLimit = fileLimit;
    }

    /** 工作区目录键（普通会话=threadId；项目=folder.workspace_key；子体=parentWorkspaceKey） */
    public String workspaceKey() {
        return workspaceKey;
    }

    /** true=项目共享工作区（配额 50MB 按项目总量、错误文案「这个项目」） */
    public boolean projectScope() {
        return projectScope;
    }

    /** 工作区根（给需要反推根目录的工具用；子体 / 项目嵌套目录下不能用 sessionDir 反推） */
    public Path workspaceBase() {
        return base;
    }

    /** true=子智能体作用域（父会话列表隐藏 / 复制跳过 subagents，子体自己的相对路径不跳） */
    public boolean subagentScope() {
        return subagentScope;
    }

    /** 会话文件夹（首次取用时建出来：调用方据它读 / 写，不该自己再造目录） */
    public Path sessionDir() {
        try {
            createInsideBase(sessionDir);
        } catch (IOException e) {
            log.debug("[WorkspaceStore] 会话文件夹建失败 thread={}: {}", threadId, e.getMessage());
        }
        return sessionDir;
    }

    public Path backupDir() {
        return backupDir;
    }

    /** 这个 store 属于哪个会话（读三件的「先读后改」账本按它记） */
    public String threadId() {
        return threadId;
    }

    /** 这个 store 属于哪个租户（Q6-1：后台任务登记要按租户落库） */
    public String tenantId() {
        return tenantId;
    }

    /** 这个 store 属于哪个用户（Q6-1：后台任务登记要按用户归属） */
    public Long userId() {
        return userId;
    }

    /** 单文件上限（字节）。给「读进内存之前先看大小」的地方用——跑脚本交回结果就是这么做的 */
    public long fileLimit() {
        return fileLimit;
    }

    /**
     * 写入（新建或覆盖）。覆盖时先给旧内容留底，版本号 +1。
     *
     * @throws WorkspaceFileException 400 路径 / 配额 / 越界；500 盘上写失败
     */
    public WorkspaceFile write(String rawPath, String content) {
        return write(rawPath, content, null);
    }

    /**
     * 同 {@link #write(String, String)}，另带先读后改的约定（写文件总板 v1.2 Q8-1）：
     * {@code expected} 是「读的时候记下的版本号」，文件此刻必须还是那一版，否则不写（400）。
     * {@code expected=null} 表示不核（新建文件没有「读过」一说）。
     */
    public WorkspaceFile write(String rawPath, String content, FileStamp expected) {
        // R6-1：目录上限代码写死，先于 normalize 判——第三层目录要回 UNSUPPORTED（422），
        // 不是「最多三层目录」的 400（两个门说两件事：层数门管目录、normalize 管路径拼法）
        requireDirDepthWithinLimit(rawPath);
        String path = WorkspacePaths.normalizeWritePath(rawPath);
        if (content == null) {
            throw WorkspaceFileException.badRequest("写入内容不能为空");
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > fileLimit) {
            throw WorkspaceFileException.badRequest("单文件最多 " + mb(fileLimit) + "，这份有 " + mb(bytes.length));
        }
        lockWrite();
        try {
            Located at = locate(path, true);
            List<String> newDirs = requireDirCountWithin(at, path);
            requireStillReadVersion(at, Files.isRegularFile(at.target()), expected, path);
            requireNotOriginal(at, path);
            WorkspaceFile file = put(at, bytes, "写入", WRITE_WAY_OUT, false);
            // 写成功才记「谁建的」：这次新建出来的每一层记进 .fp-meta/dirs.json（失败不记）
            recordAssistantCreatedDirs(at.realSession(), newDirs);
            return file;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 写入失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "写入失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 目录层数门（R6-1）：目录最多 2 层。放在 normalize 之前用原始入参判——normalize 对
     * 4 段路径回的是「路径拼法」的 400，而这里拒的是「目录超了」这件不同的事（UNSUPPORTED）。
     * 带 {@code ..} 段的不拦（那是越界，normalize 的 400 说得比上限准），空段同理放行给 normalize。
     */
    private static void requireDirDepthWithinLimit(String rawPath) {
        if (rawPath == null) {
            return;    // 空路径由 normalize 报「路径不能为空」
        }
        String s = rawPath.trim().replace('\\', '/');
        int segments = 0;
        for (String part : s.split("/", -1)) {
            if (part.isBlank() || "..".equals(part)) {
                return;    // 拼法 / 越界问题交给 normalize 报 400（话更准）
            }
            segments++;
        }
        if (segments - 1 > WorkspaceDirs.MAX_DIR_DEPTH) {
            throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
        }
    }

    /**
     * 目录数量门（R6-1）：每会话最多 20 个（可见）目录。返回这条路径<b>将要新建</b>的每一层
     * 目录（调用方写成功后拿它记「谁建的」）；一个新目录都不建时返回空表、不做计数。
     *
     * @throws WorkspaceFileException 422 建完会超 20 个
     */
    private List<String> requireDirCountWithin(Located at, String path) throws IOException {
        String[] segs = path.split("/");
        List<String> missing = new ArrayList<>();
        String dir = null;
        for (int i = 0; i < segs.length - 1; i++) {
            dir = dir == null ? segs[i] : dir + "/" + segs[i];
            if (!Files.isDirectory(resolveTarget(at.realSession(), dir), LinkOption.NOFOLLOW_LINKS)) {
                missing.add(dir);
            }
        }
        if (missing.isEmpty()) {
            return missing;
        }
        if (WorkspaceDirs.countVisible(at.realSession()) + missing.size() > WorkspaceDirs.MAX_DIR_COUNT) {
            throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
        }
        return missing;
    }

    /** 写成功后把新建的每一层记进记录（记录失败只告警：它只管「刚由助手新建」徽章，不影响文件本身） */
    private void recordAssistantCreatedDirs(Path realSession, List<String> newDirs) {
        if (newDirs == null || newDirs.isEmpty() || realSession == null) {
            return;
        }
        try {
            WorkspaceDirs.recordCreated(realSession, newDirs);
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceStore] 目录记录写失败 path={} thread={}: {}", newDirs, threadId, e.toString());
        }
    }

    /**
     * 按字节落盘（写文件总板 v1.2 Q1-2 / Q13-1）：网页端上传文件进会话文件夹——纯文本和四种文档都行，
     * 字节原样存、原样取。{@code original=true} 把它登记成「上传的原件」：之后助手的写 / 改一律拒
     * （助手只读它、不改它；要改就另存一个新文件）；上传的人自己重新传同名文件不受限，旧内容照常留底。
     *
     * @throws WorkspaceFileException 400 路径 / 类型 / 大小（单文件上限）/ 配额；500 盘上写失败
     */
    public WorkspaceFile writeBytes(String rawPath, byte[] bytes, boolean original) {
        String path = WorkspacePaths.normalizeUploadPath(rawPath);
        if (bytes == null || bytes.length == 0) {
            throw WorkspaceFileException.badRequest("上传内容不能为空");
        }
        if (bytes.length > fileLimit) {
            throw WorkspaceFileException.badRequest("文件太大：单个文件最多 " + mb(fileLimit) + "，这份有 "
                + mb(bytes.length) + "（把文件拆小一点再传，或者只传要处理的那几张表）");
        }
        lockWrite();
        try {
            Located at = locate(path, true);
            if (original) {
                markOriginal(at.key());
            }
            return put(at, bytes, "上传", UPLOAD_WAY_OUT, original);
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 上传落盘失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "上传失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 另存（写文件总板 v1.2 Q1-2 / Q6-1）：文档工具箱产出的新文件按字节落盘——<b>名字已经有人用就拒</b>，
     * 不覆盖、不留底（要改就换一个改动说明）。另存出来的不是原件。
     * 「已有同名」按盘上的真实拼写判：大小写不敏感的盘上「费用.XLSX」和「费用.xlsx」是同一个文件。
     *
     * @throws WorkspaceFileException 400 名字已被占用 / 路径 / 大小 / 配额；500 盘上写失败
     */
    public WorkspaceFile createBytes(String rawPath, byte[] bytes) {
        String path = WorkspacePaths.normalizeDocumentPath(rawPath);
        if (bytes == null || bytes.length == 0) {
            throw WorkspaceFileException.badRequest("另存的内容不能为空");
        }
        if (bytes.length > fileLimit) {
            throw WorkspaceFileException.badRequest("另存出来的文件太大：单个文件最多 " + mb(fileLimit) + "，这份有 "
                + mb(bytes.length) + "（把源文件拆小一点再处理）");
        }
        lockWrite();
        try {
            Located at = locate(path, true);
            if (Files.isRegularFile(at.target())) {
                throw WorkspaceFileException.badRequest("已经有同名文件：" + path
                    + "（没有覆盖它，原件也没动）。换一个改动说明（out_label）再试");
            }
            return put(at, bytes, "另存", SAVE_AS_WAY_OUT, false);
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 另存落盘失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "另存失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /** 配额核算 → 留底 → 原子落盘（写 / 改 / 上传 / 另存 / 恢复共用）。{@code verb} ＋ {@code wayOut} 进配额超限的话里 */
    private WorkspaceFile put(Located at, byte[] bytes, String verb, String wayOut, boolean original) throws IOException {
        boolean exists = Files.isRegularFile(at.target());
        long currentSize = exists ? Files.size(at.target()) : 0L;
        // 算配额的这一遍顺手把上次写到一半留下的临时文件清掉（多审二轮第 1 席 S1-3）
        Usage usage = usageNow();
        if (usage.session() - currentSize + bytes.length > sessionLimit) {
            throw WorkspaceFileException.badRequest(verb + "失败：" + quotaScopeLabel() + "的文件已经超过 " + mb(sessionLimit)
                + " 上限，写不进去了（" + quotaWayOut(wayOut) + "）");
        }
        if (usage.user() + bytes.length > userLimit) {
            throw WorkspaceFileException.badRequest(verb + "失败：这个账号的文件已经超过 " + mb(userLimit)
                + " 上限（含历史留底；留底随 30 天没访问的会话自动清理），写不进去了");
        }
        int currentVersion = currentVersionOf(at.key());
        commit(at, bytes, exists, currentVersion);
        return fileOf(at.key(), at.target(), currentVersion + 1, original);
    }

    private static final String WRITE_WAY_OUT = "让助手把内容拆成几个小文件，或者换一个新会话接着写";
    private static final String UPLOAD_WAY_OUT = "把不要的文件去掉再传，或者换一个新会话接着弄";
    private static final String SAVE_AS_WAY_OUT = "换一个新会话接着弄（每个会话的文件夹各算各的）";
    /** 项目共享工作区的配额出口文案（Q9：50MB 按整个项目算，不能叫用户去开新会话） */
    private static final String PROJECT_WRITE_WAY_OUT = "让助手把内容拆成几个小文件，或者换一个新项目接着写";
    private static final String PROJECT_UPLOAD_WAY_OUT = "把不要的文件去掉再传，或者换一个新项目接着弄";
    private static final String PROJECT_SAVE_AS_WAY_OUT = "换一个新项目接着弄（每个项目的文件夹各算各的）";

    /** 配额超限文案里的作用域主语：项目共享工作区说「这个项目」，普通会话说「这个会话」 */
    private String quotaScopeLabel() {
        return projectScope ? "这个项目" : "这个会话";
    }

    private String quotaWayOut(String wayOut) {
        if (!projectScope) {
            return wayOut;
        }
        if (WRITE_WAY_OUT.equals(wayOut)) {
            return PROJECT_WRITE_WAY_OUT;
        }
        if (UPLOAD_WAY_OUT.equals(wayOut)) {
            return PROJECT_UPLOAD_WAY_OUT;
        }
        if (SAVE_AS_WAY_OUT.equals(wayOut)) {
            return PROJECT_SAVE_AS_WAY_OUT;
        }
        return wayOut;
    }

    /**
     * 精确替换：{@code oldText} 必须恰好出现一处才改（0 处 / 多处一律拒），改完照常留底。
     */
    public WorkspaceFile edit(String rawPath, String oldText, String newText) {
        return edit(rawPath, oldText, newText, null);
    }

    /** 同 {@link #edit(String, String, String)}，另带先读后改的约定（见 {@link #write(String, String, FileStamp)}） */
    public WorkspaceFile edit(String rawPath, String oldText, String newText, FileStamp expected) {
        String path = WorkspacePaths.normalizeWritePath(rawPath);
        if (oldText == null || oldText.isEmpty()) {
            throw WorkspaceFileException.badRequest("要替换的原文不能为空");
        }
        lockWrite();
        try {
            Located at = locate(path, true);
            if (!Files.isRegularFile(at.target())) {
                throw WorkspaceFileException.notFound("文件不存在：" + path + "（先用 write_file 写出来）");
            }
            requireNotOriginal(at, path);
            requireStillReadVersion(at, true, expected, path);
            String body = Files.readString(at.target(), StandardCharsets.UTF_8);
            int first = body.indexOf(oldText);
            if (first < 0) {
                throw WorkspaceFileException.badRequest("找不到要替换的原文（原文要一字不差，包括空格）");
            }
            if (body.indexOf(oldText, first + oldText.length()) >= 0) {
                int count = countOccurrences(body, oldText);
                throw WorkspaceFileException.badRequest("要替换的原文出现了 " + count + " 处，改哪一处不明确；"
                    + "请把原文写长一点，只留下一处");
            }
            String updated = body.substring(0, first) + (newText == null ? "" : newText)
                + body.substring(first + oldText.length());
            return write(at.key(), updated, expected);
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 改文件失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "改文件失败：读不出来，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 恢复某一版：先把当前内容留底，再把那一版的内容当一次新写入（版本号 +1）。
     *
     * <p>两处口径（写文件总板 v1.2，2026-12-06）：①这条路只有网页端「恢复成这一版」走（接口先核过是本人的会话），
     * 助手没有这件工具——所以<b>上传的原件也能恢复</b>：板上「原件只读」管的是助手；恢复完它还是原件，
     * 对助手照旧只读。②文档（Excel / Word / PPT / PDF）<b>按字节</b>恢复——当成文字转一圈会把文件弄坏。</p>
     */
    public WorkspaceFile restore(String rawPath, int version) {
        return restore(rawPath, version, null);
    }

    /**
     * 同 {@link #restore(String, int)}，另带「期望的当前版本」（整轮回滚，2026-12-11）。
     *
     * <p>网页端整轮回滚前先在本地核过「文件还是本轮最后一版」，但核完到真正执行 restore 之间还有窗口：
     * 另一个标签页 / 客户端可能又写了一次。这里在会话写锁内再核一遍当前版本，对不上就 400，
     * 不把后面的改动静默盖掉。{@code expectedCurrentVersion == null} 时保持旧行为（历史版本里手动恢复）。</p>
     */
    public WorkspaceFile restore(String rawPath, int version, Integer expectedCurrentVersion) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        lockWrite();
        try {
            // 先按「不建目录」看一眼：文件本身已经没了（只剩留底）的不许恢复——那是把删掉的文件复活（S3-2）
            Located at = locate(path, false);
            requireCurrent(at, path);
            if (expectedCurrentVersion != null) {
                int current = currentVersionOf(at.key());
                if (current != expectedCurrentVersion) {
                    throw WorkspaceFileException.badRequest("这个文件在本轮之后又被改过（现在是第 " + current
                        + " 版），不能整轮回滚：请在文件栏的「历史版本」里挑一版恢复");
                }
            }
            Path source = versionFile(at.key(), version);
            boolean original = originalsOf(at.realSession()).contains(at.key());
            byte[] bytes = Files.readAllBytes(source);
            if (bytes.length > fileLimit) {
                throw WorkspaceFileException.badRequest("那一版比现在的单文件上限还大（" + mb(bytes.length) + "），恢复不了："
                    + "请把它下载下来留档");
            }
            return put(at, bytes, "恢复", WRITE_WAY_OUT, original);
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 恢复失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "恢复失败：读不出来，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 撤回一次自动写入（写文件总板 v1.2 Q7-1「每一项都能撤回」）：那次写入产出的是第 {@code version} 版，
     * 文件现在必须还是这一版——中间又被改过就不撤（单独撤这一下会把后面的改动一起丢），让人去「历史版本」里挑。
     * <ul>
     *   <li>{@code version > 1}（那次是覆盖）：恢复成第 {@code version-1} 版，当前内容照常留底；</li>
     *   <li>{@code version == 1}（那次是新建）：把文件拿掉，内容留一份底（之后同名文件再建出来，
     *       「历史版本」第 1 版就是它，不至于凭空消失）。</li>
     * </ul>
     *
     * @throws WorkspaceFileException 400 文件后来被改过 / 404 文件已经不在了；500 盘上读写失败
     */
    public String undoWrite(String rawPath, int version) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        lockWrite();
        try {
            Located at;
            try {
                at = locate(path, false);
                requireCurrent(at, path);
            } catch (WorkspaceFileException e) {
                // 新建文件（第 1 版）已经被拿掉了：上一次撤回其实做完了（巡检补做会再走一遍），
                // 按成功回，不再报「文件不存在」（Q1-1·14 幂等）。
                if (version == 1 && e.status() == 404) {
                    return "已撤回（此前已完成）：" + path;
                }
                throw e;
            }
            int current = currentVersionOf(at.key());
            if (version >= 1 && current == version + 1) {
                // 撤回本身是一次新写入（版本号往前走）：当前是 version+1、内容又等于 version-1，
                // 说明上一次撤回已经落地，只是没来得及把账本改成「已撤回」。补做按成功算，不重复写。
                Path previous = versionFile(at.key(), version - 1);
                if (Files.isRegularFile(previous) && Files.mismatch(at.target(), previous) == -1L) {
                    return "已撤回（此前已完成）：" + path + " 在第 " + (version - 1) + " 版";
                }
            }
            if (version < 1 || current != version) {
                throw WorkspaceFileException.badRequest("这个文件在这次改动之后又被改过（现在是第 " + current
                    + " 版），不能只撤这一项：请在文件栏的「历史版本」里挑一版恢复");
            }
            if (version == 1) {
                Path kept = backupAtomically(at.target(), at.key(), 1,
                    Files.getLastModifiedTime(at.target()).toMillis());
                try {
                    Files.delete(at.target());
                } catch (IOException e) {
                    // 文件没拿掉：刚留的那份底也不许留下，否则凭空多出一版
                    Files.deleteIfExists(kept);
                    throw e;
                }
                pruneBackups(at.key());
                return "已撤回：拿掉了新建的 " + path;
            }
            Path source = versionFile(at.key(), version - 1);
            byte[] bytes = Files.readAllBytes(source);
            if (bytes.length > fileLimit) {
                throw WorkspaceFileException.badRequest("改之前那一版比现在的单文件上限还大（" + mb(bytes.length)
                    + "），恢复不了：请把它下载下来留档");
            }
            boolean original = originalsOf(at.realSession()).contains(at.key());
            put(at, bytes, "恢复", WRITE_WAY_OUT, original);
            return "已撤回：" + path + " 恢复成第 " + (version - 1) + " 版";
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 撤回失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "撤回失败：盘上读写不了，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /** 读某一版（version=null 读当前）。超过上限按 UTF-8 字符边界截断。 */
    public WorkspaceContent read(String rawPath, Integer version) {
        return read(rawPath, version, DEFAULT_READ_LIMIT);
    }

    public WorkspaceContent read(String rawPath, Integer version, int maxBytes) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        if (WorkspacePaths.isDocument(path)) {
            // 文档不是文本：预览 / 下载走 rawBytes（右栏按类型渲染），不许把二进制当 UTF-8 吐出去
            throw WorkspaceFileException.badRequest(path + " 是文档，不能当纯文本读；要看它请用下载接口取整份文件");
        }
        if (WorkspacePaths.isImage(path)) {
            // 图片同理（预览页重做 Q8-3）：字节走下载接口给 <img>，纯文本通道不接
            throw WorkspaceFileException.badRequest(path + " 是图片，不能当纯文本读；要看它请用下载接口取整份文件");
        }
        if (WorkspacePaths.isArchive(path)) {
            // 压缩包同理（W3c 裁定 10）：纯文本通道不接，指到跑脚本那条路
            throw WorkspaceFileException.badRequest(path + " 是压缩包，不能当纯文本读；要解包请让助手跑脚本（unzip，或 python 的 zipfile）");
        }
        int cap = maxBytes <= 0 ? DEFAULT_READ_LIMIT : maxBytes;
        lockRead();
        try {
            Located at = locate(path, false);
            requireCurrent(at, path);
            int current = currentVersionOf(at.key());
            int targetVersion = version == null ? current : version;
            if (targetVersion <= 0) {
                throw WorkspaceFileException.notFound("文件不存在：" + path);
            }
            Path file = versionFile(at.key(), targetVersion);
            long total = Files.size(file);
            int readBytes = (int) Math.min(total, cap);
            byte[] head = new byte[readBytes];
            try (var in = Files.newInputStream(file)) {
                int off = 0;
                while (off < readBytes) {
                    int n = in.read(head, off, readBytes - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
            }
            String content;
            if (total <= cap) {
                content = new String(head, StandardCharsets.UTF_8);
            } else {
                int cut = safeCut(head);
                content = new String(head, 0, cut, StandardCharsets.UTF_8);
            }
            boolean truncated = total > cap;
            String name = nameOf(at.key());
            boolean original = originalsOf(at.realSession()).contains(at.key());
            return new WorkspaceContent(at.key(), name, extOf(name), content, truncated, total,
                linesOf(at.key(), file), total <= cap ? total : head.length, targetVersion,
                versions(at.key()).size(), targetVersion == current, Files.getLastModifiedTime(file).toMillis(),
                original);
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 读取失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "读取失败：盘上读不出来，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /** 某一版的字节数（下载用 Content-Length，也是 404 判定入口）。 */
    public long bytes(String rawPath, Integer version) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        lockRead();
        try {
            Located at = locate(path, false);
            requireCurrent(at, path);
            int target = version == null ? currentVersionOf(at.key()) : version;
            if (target <= 0) {
                throw WorkspaceFileException.notFound("文件不存在：" + path);
            }
            return Files.size(versionFile(at.key(), target));
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 取大小失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "读取失败：盘上读不出来，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /** 某一版的完整字节（下载用，不截断）。 */
    public byte[] rawBytes(String rawPath, Integer version) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        lockRead();
        try {
            Located at = locate(path, false);
            requireCurrent(at, path);
            int target = version == null ? currentVersionOf(at.key()) : version;
            if (target <= 0) {
                throw WorkspaceFileException.notFound("文件不存在：" + path);
            }
            return Files.readAllBytes(versionFile(at.key(), target));
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 读字节失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "读取失败：盘上读不出来，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /** 还能查到的版本（升序，含当前，最多 5 条）。 */
    public List<WorkspaceVersion> versions(String rawPath) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        lockRead();
        try {
            Located at = locate(path, false);
            requireCurrent(at, path);
            Path current = at.target();
            int currentVersion = currentVersionOf(at.key());
            List<WorkspaceVersion> out = new ArrayList<>();
            for (Backup b : backupsOf(at.key())) {
                out.add(new WorkspaceVersion(b.version(), b.writtenAt(), b.bytes(), b.lines()));
            }
            out.add(new WorkspaceVersion(currentVersion, Files.getLastModifiedTime(current).toMillis(),
                Files.size(current), linesOf(at.key(), current)));
            out.sort(Comparator.comparingInt(WorkspaceVersion::version));
            int from = Math.max(0, out.size() - MAX_BACKUPS);
            return List.copyOf(out.subList(from, out.size()));
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 列版本失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "列版本失败：盘上读不出来，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /**
     * 会话里的全部会话文件（白名单内、按路径排序；系统目录与临时文件不列）。
     * 盘上读不出来时抛 500——不许回「空清单」，那会让模型以为文件丢了（多审回修 S1-04）。
     */
    public List<WorkspaceFile> list() {
        lockRead();
        try {
            Path realSession = realSessionDir(false);
            if (realSession == null) {
                return List.of();
            }
            List<WorkspaceFile> out = new ArrayList<>();
            Set<String> originals = originalsOf(realSession);
            for (WorkspaceTree.Entry e : WorkspaceTree.walk(realSession, Integer.MAX_VALUE)) {
                if (!e.file()) {
                    continue;
                }
                String rel = realSession.relativize(e.path()).toString().replace('\\', '/');
                if (rel.startsWith(WorkspacePaths.RESERVED_DIR + "/") || rel.startsWith(".")) {
                    continue;
                }
                if (!subagentScope && isSubagentPath(rel)) {
                    continue;    // 子体工作区独立账本：父会话清单不列子体文件
                }
                if (!validSessionFileName(rel)) {
                    continue;
                }
                out.add(fileOf(rel, e.path(), Math.max(1, currentVersionOf(rel)), originals.contains(rel)));
            }
            out.sort(Comparator.comparing(WorkspaceFile::path));
            return out;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 列文件失败 thread={}: {}", threadId, e.toString());
            throw new WorkspaceFileException(500, "列文件失败：盘上读不出来，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /**
     * 会话文件夹的目录清单（运行环境与文档工具链板 R6-1，2026-12-08）：目录一行——相对路径、
     * 内含文件数（<b>含嵌套</b>）、子目录数、是不是助手建的（{@code .fp-meta/dirs.json} 里有记录）、
     * 建立时间（毫秒字符串：助手建的取记录；用户建的取目录自己的修改时间）。空目录也在清单里；
     * 系统目录（{@code large_tool_results}）与点开头目录（{@code .fp-meta} / 隐藏目录）一律不列。
     * 会话文件夹还不存在回空表；盘上读不出来抛 500（与 {@link #list()} 同口径，不谎称没有）。
     */
    public List<WorkspaceDirs.DirInfo> dirs() {
        lockRead();
        try {
            Path realSession = realSessionDir(false);
            if (realSession == null) {
                return List.of();
            }
            List<WorkspaceTree.Entry> entries = WorkspaceTree.walk(realSession, Integer.MAX_VALUE);
            Set<String> recorded = WorkspaceDirs.recordedPaths(realSession);
            List<WorkspaceDirs.DirInfo> out = new ArrayList<>();
            for (WorkspaceTree.Entry e : entries) {
                if (e.path().equals(realSession) || e.link() || !e.attrs().isDirectory()) {
                    continue;
                }
                String rel = realSession.relativize(e.path()).toString().replace('\\', '/');
                if (WorkspaceDirs.isHiddenOrReserved(rel)) {
                    continue;
                }
                if (!subagentScope && isSubagentPath(rel)) {
                    continue;    // 子体工作区目录不混进父会话目录清单
                }
                int files = 0;
                int subdirs = 0;
                for (WorkspaceTree.Entry child : entries) {
                    if (child.path().equals(e.path())) {
                        continue;
                    }
                    String childRel = realSession.relativize(child.path()).toString().replace('\\', '/');
                    if (!childRel.startsWith(rel + "/")) {
                        continue;
                    }
                    if (child.link()) {
                        continue;
                    }
                    if (child.attrs().isDirectory()) {
                        subdirs++;
                    } else if (child.attrs().isRegularFile()) {
                        files++;
                    }
                }
                boolean byAssistant = recorded.contains(rel);
                String createdAt = byAssistant
                    ? recordedAt(realSession, rel)
                    : String.valueOf(e.attrs().lastModifiedTime().toMillis());
                out.add(new WorkspaceDirs.DirInfo(rel, files, subdirs, byAssistant, createdAt));
            }
            out.sort(Comparator.comparing(WorkspaceDirs.DirInfo::path));
            return out;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 列目录失败 thread={}: {}", threadId, e.toString());
            throw new WorkspaceFileException(500, "列目录失败：盘上读不出来，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /** 记录里某个目录的建立时间（毫秒字符串）；记录刚损坏时兜底空串（不会走到：recordedPaths 含它才会查） */
    private static String recordedAt(Path realSession, String rel) {
        for (WorkspaceDirs.MetaEntry m : WorkspaceDirs.readMeta(realSession)) {
            if (rel.equals(m.path())) {
                return m.at() == null ? "" : m.at();
            }
        }
        return "";
    }

    /**
     * 把会话文件夹的修改时间拨到现在（「访问过」，清理 job 据此算 30 天）。
     * 文件夹不在就建出来——接口侧用（本人看过这个会话，给它建文件夹是合理的）。
     */
    public void touch() {
        lockRead();
        try {
            if (!Files.isDirectory(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                createInsideBase(sessionDir);
            }
            touchDir(sessionDir, false);
        } catch (IOException e) {
            log.debug("[WorkspaceStore] touch 失败 thread={}: {}", threadId, e.getMessage());
        } finally {
            unlockRead();
        }
    }

    /**
     * 同上，但绝不建目录：从没写过文件的会话，助手读 / 列过之后盘上不该长出文件夹
     * （工具侧用，多审回修 S1-01：助手读文件也算访问，否则 30 天后被清掉）。
     */
    public void touchExisting() {
        lockRead();
        try {
            touchDir(sessionDir, false);
        } finally {
            unlockRead();
        }
    }

    /** {@link #touchExisting()} 的只认路径版本：{@code read_file} 工具手里只有会话文件夹 */
    public static void touchExisting(Path dir) {
        touchDir(dir, false);
    }

    /** 读三件（read_file / grep_files / glob_files）用：和这个会话的写入、清理取同一把锁 */
    public <T> T readLocked(Supplier<T> body) {
        lockRead();
        try {
            return body.get();
        } finally {
            unlockRead();
        }
    }

    /** 读三件用的落点：会话文件夹的真实路径 ＋ 目标（目标可能还不存在） */
    public record ToolTarget(Path realSession, Path target) {
    }

    /**
     * 文件的「版本号」（先读后改用，写文件总板 v1.2 Q8-1）。
     * 版本号本体是 {@code modifiedAt}（最后一次修改的时间，毫秒）＋ {@code size}（字节数）——改时间认得出
     * 「改回去了」，大小认得出「加了一行又删掉」。{@code key} 是按盘上真实拼写还原的相对路径：
     * 读的时候、改的时候两边都用它对账（大小写不敏感的卷上 {@code REPORT.md} 和 {@code report.md} 是同一个文件）。
     */
    public record FileStamp(String key, long modifiedAt, long size) {
    }

    /**
     * 文件此刻的版本号。文件不存在（或这个会话还没有文件夹）回 null；路径不合法 / 越界照常 400。
     * 调用方：{@code AssistantToolGuard}（确认卡之前）、写工具动手之前。
     */
    public FileStamp stampOf(String rawPath) {
        String path = WorkspacePaths.normalizeReadPath(rawPath);
        lockRead();
        try {
            Located at = locate(path, false);
            if (at.realSession() == null || !Files.isRegularFile(at.target())) {
                return null;
            }
            FileStamp stamp = stampOf(at.key(), at.target());
            if (stamp == null) {
                throw new WorkspaceFileException(500, "读不出文件的版本号，请稍后再试");
            }
            return stamp;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 读版本号失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "读不出文件的版本号，请稍后再试");
        } finally {
            unlockRead();
        }
    }

    /** 盘上某个文件的版本号（{@code key} 照调用方给的算）；读不到属性回 null（文件刚被删了之类） */
    public static FileStamp stampOf(String key, Path file) {
        try {
            return new FileStamp(key, Files.getLastModifiedTime(file).toMillis(), Files.size(file));
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 把一条相对路径落到会话文件夹里的真实位置，<b>不建任何目录</b>（读三件用，2026-12-06 总板 STEP 1）。
     * 规则与 {@link #locate} 一致：会话文件夹自己被换成链接 → 400；目标是链接 → 400；指到外面 → 400；
     * 目标还不存在时，已存在的最近一级祖先也要核一遍。
     *
     * @return 会话文件夹还不存在时回 null（从没写过文件的会话，读什么都是「不存在」）
     */
    public ToolTarget locateForToolRead(String rel) throws IOException {
        rejectParentSubagentPath(rel);
        Path realSession = realSessionDir(false);
        if (realSession == null) {
            return null;
        }
        Path target = resolveTarget(realSession, rel);
        if (!target.startsWith(realSession)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
        }
        if (Files.isSymbolicLink(target)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过符号链接）");
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Path real = target.toRealPath();
            if (!real.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
            }
            rejectParentSubagentPath(rel(realSession, real));
            return new ToolTarget(realSession, real);
        }
        Path ancestor = target.getParent();
        while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor != null && !ancestor.toRealPath().startsWith(realSession)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
        }
        return new ToolTarget(realSession, target);
    }

    // ---------------------------------------------------------------- 会话文件整理与回收站（Q1，2026-12-17）

    /**
     * 新建文件夹（会话文件整理 Q1）。目录最多 2 层、每会话最多 20 个（与 {@link WorkspaceDirs} 同一口径）；
     * 用户自己建的目录不记「助手新建」徽章。同名已存在（不管文件还是文件夹）→ 400。
     *
     * @return 规范化后的相对路径（正斜杠）
     */
    public String mkdir(String rawPath) {
        String path = WorkspacePaths.normalizeDirPath(rawPath);
        rejectParentSubagentPath(path);
        lockWrite();
        try {
            Path realSession = realSessionDir(true);
            String[] segs = path.split("/");
            Path walk = realSession;
            StringBuilder prefix = new StringBuilder();
            List<String> missing = new ArrayList<>();
            for (int i = 0; i < segs.length; i++) {
                if (i > 0) {
                    prefix.append('/');
                }
                prefix.append(segs[i]);
                Path next = resolveTarget(walk, segs[i]);
                if (!next.startsWith(realSession)) {
                    throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
                }
                if (Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
                    if (Files.isSymbolicLink(next) || WorkspaceTree.redirected(next)) {
                        throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过链接）");
                    }
                    Path real = next.toRealPath();
                    if (!real.startsWith(realSession)) {
                        throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
                    }
                    if (i == segs.length - 1) {
                        throw WorkspaceFileException.badRequest(Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS)
                            ? "同名的文件夹已存在：" + path : "同名的文件或文件夹已存在：" + path);
                    }
                    if (!Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS)) {
                        throw WorkspaceFileException.badRequest("路径里有一段不是文件夹：" + prefix);
                    }
                    walk = real;
                } else {
                    StringBuilder p = new StringBuilder(prefix);
                    missing.add(p.toString());
                    for (int j = i + 1; j < segs.length; j++) {
                        p.append('/').append(segs[j]);
                        missing.add(p.toString());
                    }
                    break;
                }
            }
            if (!missing.isEmpty()) {
                if (WorkspaceDirs.countVisible(realSession) + missing.size() > WorkspaceDirs.MAX_DIR_COUNT) {
                    throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
                }
                Path target = resolveTarget(realSession, path);
                if (!target.startsWith(realSession)) {
                    throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
                }
                createInsideBase(realSession, target);
            }
            return path;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 新建文件夹失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "新建文件夹失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 改名（会话文件整理 Q1）：文件或目录都行，{@code newName} 只能是单段名字（不含 /、..）。
     * 只改这一层名字、不换目录；目标已存在 → 400「同名文件或文件夹已存在」。
     * 留底 / 上传原件登记 / 「助手新建」目录记录跟着改路径。
     *
     * @return 改名后的相对路径（正斜杠）
     */
    public String rename(String rawPath, String rawNewName) {
        String path = WorkspacePaths.normalizeAnyPath(rawPath);
        lockWrite();
        try {
            Located at = locate(path, false);
            requireExistingObject(at, path);
            Path realSession = at.realSession();
            String key = at.key();
            boolean isDir = Files.isDirectory(at.target(), LinkOption.NOFOLLOW_LINKS);
            String newName = WorkspacePaths.normalizeRenameName(rawNewName, isDir);
            String oldName = nameOf(key);
            if (newName.equals(oldName)) {
                return key;
            }
            String parent = parentOf(key);
            String newPath = parent.isEmpty() ? newName : parent + "/" + newName;
            Path newTarget = resolveTarget(realSession, newPath);
            if (!newTarget.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
            }
            boolean caseOnly = newName.equalsIgnoreCase(oldName);
            if (!caseOnly && Files.exists(newTarget, LinkOption.NOFOLLOW_LINKS)) {
                throw WorkspaceFileException.badRequest("同名文件或文件夹已存在：" + newPath);
            }
            try {
                if (caseOnly) {
                    // 大小写不敏感的盘上 a.md → A.md：直接 move 会撞上自己，先改成临时名再改新名
                    Path parentDir = resolveTarget(realSession, parent);
                    Path tmp = parentDir.resolve(".writing-rename-" + System.nanoTime() + ".tmp");
                    Files.move(at.target(), tmp);
                    try {
                        Files.move(tmp, newTarget);
                    } catch (IOException e) {
                        try {
                            Files.move(tmp, at.target());
                        } catch (IOException ignore) {
                            log.warn("[WorkspaceStore] 大小写改名回滚失败 path={} thread={}", path, threadId);
                        }
                        throw e;
                    }
                } else {
                    Files.move(at.target(), newTarget);
                }
            } catch (FileAlreadyExistsException e) {
                throw WorkspaceFileException.badRequest("同名文件或文件夹已存在：" + newPath);
            }
            migrateAfterPathChange(realSession, key, newPath, isDir);
            return newPath;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 改名失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "改名失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 移动（会话文件整理 Q1）：文件或目录都行，{@code targetDir} 为空串表示会话根，否则必须是会话里
     * 已存在的文件夹（不能经过链接）。不能把文件夹移到它自己或它的子文件夹里；目标已存在同名 → 400；
     * 文件移动后路径不能超过三层目录、目录不能超过两层。
     *
     * @return 移动后的相对路径（正斜杠）
     */
    public String move(String rawPath, String rawTargetDir) {
        String path = WorkspacePaths.normalizeAnyPath(rawPath);
        String targetDir = rawTargetDir == null || rawTargetDir.isBlank()
            ? "" : WorkspacePaths.normalizeDirPath(rawTargetDir);
        rejectParentSubagentPath(targetDir);
        lockWrite();
        try {
            Located at = locate(path, false);
            requireExistingObject(at, path);
            Path realSession = at.realSession();
            String key = at.key();
            boolean isDir = Files.isDirectory(at.target(), LinkOption.NOFOLLOW_LINKS);
            String targetRel = targetDir.isEmpty() ? "" : existingDirKey(realSession, targetDir);
            String oldParent = parentOf(key);
            if (targetRel.equals(oldParent)) {
                return key;    // 本来就在这个文件夹里：什么都不动
            }
            if (isDir) {
                String lowerKey = key.toLowerCase(Locale.ROOT);
                String lowerTarget = targetRel.toLowerCase(Locale.ROOT);
                if (lowerTarget.equals(lowerKey) || lowerTarget.startsWith(lowerKey + "/")) {
                    throw WorkspaceFileException.badRequest("不能把文件夹移到它自己或它的子文件夹里");
                }
            }
            String name = nameOf(key);
            String newPath = targetRel.isEmpty() ? name : targetRel + "/" + name;
            rejectParentSubagentPath(newPath);
            if (isDir) {
                if (newPath.split("/").length > WorkspaceDirs.MAX_DIR_DEPTH) {
                    throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
                }
                requireMovedDirTreeWithinLimits(at.target(), newPath);
            } else {
                WorkspacePaths.normalizeAnyPath(newPath);    // 只借它的三层上限与段校验
            }
            Path newTarget = resolveTarget(realSession, newPath);
            if (!newTarget.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
            }
            if (Files.exists(newTarget, LinkOption.NOFOLLOW_LINKS)) {
                throw WorkspaceFileException.badRequest("同名文件或文件夹已存在：" + newPath);
            }
            try {
                Files.move(at.target(), newTarget);
            } catch (FileAlreadyExistsException e) {
                throw WorkspaceFileException.badRequest("同名文件或文件夹已存在：" + newPath);
            }
            migrateAfterPathChange(realSession, key, newPath, isDir);
            return newPath;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 移动失败 path={} target={} thread={}: {}", path, targetDir, threadId, e.toString());
            throw new WorkspaceFileException(500, "移动失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 移动整个目录前，按目标位置检查它里面的每一层子目录：目录最多 2 层。
     * 只查顶层新路径不够——把带子目录的文件夹挪到第二层，子目录会沉到第三层，里面的文件变成四段路径读不到。
     */
    private static void requireMovedDirTreeWithinLimits(Path sourceDir, String newPath) throws IOException {
        for (WorkspaceTree.Entry e : WorkspaceTree.walk(sourceDir, Integer.MAX_VALUE)) {
            if (e.path().equals(sourceDir) || e.link() || !e.attrs().isDirectory()) {
                continue;
            }
            String relInside = rel(sourceDir, e.path());
            if ((newPath + "/" + relInside).split("/").length > WorkspaceDirs.MAX_DIR_DEPTH) {
                throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
            }
        }
    }

    /**
     * 软删除进回收站（会话文件整理 Q1）：文件或整棵目录移入 {@code trash/<租户>/<用户>/<会话>/<trashKey>/<name>}
     * （会话可见目录之外，不在 /list 与 dirs 里，也不计入会话配额——删进回收站就把会话占用让出来了）。
     *
     * <p>落盘顺序：先把盘上对象移进回收站 → 再写台账 {@code assistant_workspace_trash}；台账写失败就把对象移回
     * 原处并报错，正常情况下不会出现「台账有行、文件没了」或「台账没行、文件不在会话里」。若台账写失败且原位置
     * 已被占用导致自动放回失败，则保留无台账行的回收站物理条目目录（不覆盖原位置，交后续人工 / 孤儿清理处理，
     * 该条目不会出现在回收站列表、也无法凭 trashId 恢复）。原上传原件登记在回收站条目目录里留一份 sidecar，
     * 恢复时还原。保留 30 天（{@code expiresAt = deletedAt + 30 天}，GMT+8）。</p>
     *
     * @return 落库后的回收站条目（{@code trashKey} 即接口的 {@code trashId}）
     */
    public WorkspaceTrashRecord delete(String rawPath) {
        if (trashLedger == null) {
            throw new WorkspaceFileException(500, "回收站暂时不可用，请稍后再试");
        }
        String path = WorkspacePaths.normalizeAnyPath(rawPath);
        lockWrite();
        try {
            Located at = locate(path, false);
            requireExistingObject(at, path);
            Path realSession = at.realSession();
            String key = at.key();
            String name = nameOf(key);
            boolean isDir = Files.isDirectory(at.target(), LinkOption.NOFOLLOW_LINKS);
            long size = isDir
                ? WorkspaceTree.sumBytes(WorkspaceTree.walk(at.target(), Integer.MAX_VALUE))
                : Files.size(at.target());
            LocalDateTime deletedAt = LocalDateTime.now(TRASH_ZONE).truncatedTo(ChronoUnit.MILLIS);
            LocalDateTime expiresAt = deletedAt.plusDays(TRASH_RETENTION_DAYS);
            String trashKey = UUID.randomUUID().toString();
            Path itemDir = WorkspacePaths.trashItemDir(base, tenantId, userId, trashScopeId, trashKey).normalize();
            if (!itemDir.startsWith(base)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
            }
            createInsideBase(base, itemDir);
            Path item = resolveTarget(itemDir, name);
            if (!item.startsWith(itemDir)) {
                cleanupTrashItemDir(itemDir);
                throw WorkspaceFileException.badRequest("文件名不合法：" + name);
            }
            Set<String> allOriginals = originalsOf(realSession);
            Set<String> movingOriginals = new LinkedHashSet<>();
            for (String k : allOriginals) {
                if (isDir ? (k.equals(key) || k.startsWith(key + "/")) : k.equals(key)) {
                    movingOriginals.add(k);
                }
            }
            Set<String> remaining = new LinkedHashSet<>(allOriginals);
            remaining.removeAll(movingOriginals);
            try {
                if (!movingOriginals.isEmpty()) {
                    writeOriginalsSidecar(itemDir, movingOriginals);
                }
                Files.move(at.target(), item);
            } catch (IOException e) {
                if (!Files.exists(item, LinkOption.NOFOLLOW_LINKS)) {
                    cleanupTrashItemDir(itemDir);
                }
                throw e;
            }
            try {
                if (!movingOriginals.isEmpty()) {
                    writeOriginals(realSession, remaining);
                }
                WorkspaceTrashRecord record = new WorkspaceTrashRecord(null, tenantId, userId, trashScopeId, trashKey,
                    key, name, isDir, size, deletedAt, expiresAt);
                Long id;
                try {
                    id = trashLedger.insert(record);
                } catch (RuntimeException insertError) {
                    log.warn("[WorkspaceStore] 回收站台账写入失败，尝试放回原处 path={} thread={}: {}", path, threadId,
                        insertError.toString());
                    boolean restored = restoreAfterFailedDelete(at.target(), item, realSession, allOriginals, movingOriginals);
                    if (restored) {
                        cleanupTrashItemDir(itemDir);
                    } else {
                        log.error("[WorkspaceStore] 删除失败后回滚没能把文件放回原处，保留回收站条目目录 path={} thread={} itemDir={}",
                            path, threadId, itemDir);
                    }
                    throw new WorkspaceFileException(500, restored
                        ? "删除失败：回收站台账没记上，文件已放回原处，请稍后再试"
                        : "删除失败：回收站台账没记上，文件没能自动放回原处（不会出现在回收站列表，也无法通过回收站恢复），请联系管理员处理");
                }
                return record.withId(id);
            } catch (IOException e) {
                boolean restored = restoreAfterFailedDelete(at.target(), item, realSession, allOriginals, movingOriginals);
                if (restored) {
                    cleanupTrashItemDir(itemDir);
                } else {
                    log.error("[WorkspaceStore] 删除失败后回滚没能把文件放回原处，保留回收站条目目录 path={} thread={} itemDir={}",
                        path, threadId, itemDir);
                    throw new WorkspaceFileException(500, "删除失败：盘上写不进去，文件没能自动放回原处（不会出现在回收站列表，也无法通过回收站恢复），请联系管理员处理");
                }
                throw e;
            }
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 删除进回收站失败 path={} thread={}: {}", path, threadId, e.toString());
            throw new WorkspaceFileException(500, "删除失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /** 本会话的回收站条目（按删除时间倒序；已过期的（expiresAt &lt;= now）不再显示，等清理任务清掉） */
    public List<WorkspaceTrashRecord> listTrash() {
        if (trashLedger == null) {
            return List.of();
        }
        lockRead();
        try {
            List<WorkspaceTrashRecord> rows = trashLedger.listBySession(tenantId, userId, trashScopeId);
            LocalDateTime now = LocalDateTime.now(TRASH_ZONE);
            List<WorkspaceTrashRecord> out = new ArrayList<>();
            if (rows != null) {
                for (WorkspaceTrashRecord r : rows) {
                    if (r == null || r.expiresAt() == null || !r.expiresAt().isAfter(now)) {
                        continue;
                    }
                    out.add(r);
                }
            }
            out.sort(Comparator
                .comparing((WorkspaceTrashRecord r) -> r.deletedAt() == null ? LocalDateTime.MIN : r.deletedAt())
                .reversed()
                .thenComparing(r -> r.trashKey() == null ? "" : r.trashKey()));
            return out;
        } finally {
            unlockRead();
        }
    }

    /**
     * 从回收站恢复（会话文件整理 Q1）：放回 {@code originalPath} 原位置（父目录不在会补建）。
     * 恢复前显式复核会话 / 用户配额与 20 个可见目录上限；2 层目录深度依赖 {@code originalPath} 最多 3 段的
     * 路径校验及既有建目录 / 移动门禁，不在此单独遍历子树复核。
     * 原位置被占用 → 400「原位置已有同名文件，先改名或移走后再恢复」；过期项 → 400（回收站只留 30 天）。
     * 顺序与删除相反：先移回原处 → 再删台账；台账删失败把文件移回回收站并报错，两侧状态保持一致。
     *
     * @return 恢复后的相对路径（正斜杠，= 原路径）
     */
    public String restoreTrash(String rawTrashId) {
        if (trashLedger == null) {
            throw new WorkspaceFileException(500, "回收站暂时不可用，请稍后再试");
        }
        String trashId = validateTrashId(rawTrashId);
        lockWrite();
        try {
            WorkspaceTrashRecord rec = trashLedger.find(tenantId, userId, trashScopeId, trashId);
            if (rec == null) {
                throw WorkspaceFileException.notFound("回收站里没有这一项（可能已经恢复或已过期清理）");
            }
            LocalDateTime now = LocalDateTime.now(TRASH_ZONE);
            if (rec.expiresAt() == null || !rec.expiresAt().isAfter(now)) {
                throw WorkspaceFileException.badRequest("这一项已过期（回收站只留 30 天），不能再恢复");
            }
            String originalPath = WorkspacePaths.normalizeAnyPath(rec.originalPath());
            rejectParentSubagentPath(originalPath);
            String name = rec.name();
            if (name == null || name.isBlank() || name.contains("/") || name.contains("\\") || name.contains("..")) {
                throw WorkspaceFileException.notFound("回收站里的文件已经不在了，无法恢复：" + rec.originalPath());
            }
            Path itemDir = WorkspacePaths.trashItemDir(base, tenantId, userId, trashScopeId, rec.trashKey()).normalize();
            if (!itemDir.startsWith(base) || !safeDirUnderBase(itemDir)) {
                throw WorkspaceFileException.notFound("回收站里的文件已经不在了，无法恢复：" + name);
            }
            Path item = resolveTarget(itemDir, name);
            if (!item.startsWith(itemDir) || Files.isSymbolicLink(item) || WorkspaceTree.redirected(item)) {
                throw WorkspaceFileException.notFound("回收站里的文件已经不在了，无法恢复：" + name);
            }
            boolean existsDir = Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS);
            boolean existsFile = Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS);
            if ((!existsDir && !existsFile) || rec.isDir() != existsDir) {
                throw WorkspaceFileException.notFound("回收站里的文件已经不在了，无法恢复：" + name);
            }
            Path realSession = realSessionDir(true);
            Path target = resolveTarget(realSession, originalPath);
            if (!target.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw WorkspaceFileException.badRequest("原位置已有同名文件，先改名或移走后再恢复");
            }
            ensureRestoreParents(realSession, originalPath);
            ensureRestoreWithinQuota(realSession, originalPath, item, rec.isDir());
            createInsideBase(realSession, target.getParent());
            try {
                Files.move(item, target);
            } catch (FileAlreadyExistsException e) {
                throw WorkspaceFileException.badRequest("原位置已有同名文件，先改名或移走后再恢复");
            }
            try {
                trashLedger.delete(tenantId, userId, trashScopeId, rec.trashKey());
            } catch (RuntimeException deleteError) {
                // 台账没删掉：把对象移回回收站，别让两处对不上
                try {
                    Files.move(target, item);
                } catch (IOException rollbackError) {
                    log.error("[WorkspaceStore] 恢复失败后移回回收站失败 trashId={} thread={}: {}",
                        rec.trashKey(), threadId, rollbackError.toString());
                }
                log.warn("[WorkspaceStore] 恢复时回收站台账没删掉 trashId={} thread={}: {}",
                    rec.trashKey(), threadId, deleteError.toString());
                throw new WorkspaceFileException(500, "恢复失败：回收站台账没更新成功，请稍后再试");
            }
            restoreOriginalsFromSidecar(realSession, itemDir);
            cleanupTrashItemDir(itemDir);
            return originalPath;
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 恢复回收站条目失败 trashId={} thread={}: {}", trashId, threadId, e.toString());
            throw new WorkspaceFileException(500, "恢复失败：盘上写不进去，请稍后再试");
        } finally {
            unlockWrite();
        }
    }

    /**
     * 清理本会话已过期的回收站条目（物理目录 ＋ 台账行；幂等：目录已经不在也照样删台账）。
     * 每日保留期任务走 {@link WorkspaceJanitor} 跨会话扫；这里是会话内的同一件事（单测 / 补偿用）。
     *
     * @param now   判定过期的时刻（null = 现在，GMT+8）
     * @param limit 最多清几条（&lt;=0 按 1 算）
     * @return 实际清掉的条数（物理删失败或台账删失败的下次重试，不计入）
     */
    public int purgeExpiredTrash(LocalDateTime now, int limit) {
        if (trashLedger == null) {
            return 0;
        }
        LocalDateTime at = now == null ? LocalDateTime.now(TRASH_ZONE) : now;
        int max = limit <= 0 ? 1 : limit;
        lockWrite();
        try {
            List<WorkspaceTrashRecord> rows;
            try {
                rows = trashLedger.listBySession(tenantId, userId, trashScopeId);
            } catch (RuntimeException e) {
                log.warn("[WorkspaceStore] 列回收站台账失败 thread={}: {}", threadId, e.toString());
                return 0;
            }
            if (rows == null) {
                return 0;
            }
            int purged = 0;
            for (WorkspaceTrashRecord r : rows) {
                if (purged >= max) {
                    break;
                }
                if (r == null || r.expiresAt() == null || r.expiresAt().isAfter(at)) {
                    continue;
                }
                if (purgeTrashRecord(r)) {
                    purged++;
                }
            }
            return purged;
        } finally {
            unlockWrite();
        }
    }

    /** 删一条回收站条目（目录已不在 = 已经清过，照样删台账；目录链被换链接或删失败则保留台账下次重试） */
    private boolean purgeTrashRecord(WorkspaceTrashRecord r) {
        String trashKey = r.trashKey();
        if (trashKey == null || trashKey.isBlank()) {
            return false;
        }
        Path itemDir = WorkspacePaths.trashItemDir(base, tenantId, userId, trashScopeId, trashKey).normalize();
        if (!itemDir.startsWith(trashDir) || !itemDir.startsWith(base)) {
            log.warn("[WorkspaceStore] 回收站条目路径不合法，跳过清理 key={}", trashKey);
            return false;
        }
        if (Files.exists(itemDir, LinkOption.NOFOLLOW_LINKS)) {
            if (!safeDirUnderBase(itemDir)) {
                log.warn("[WorkspaceStore] 回收站条目目录是链接或读不出，跳过清理: {}", itemDir);
                return false;
            }
            try {
                WorkspaceTree.deleteRecursively(itemDir, Files::deleteIfExists);
            } catch (IOException e) {
                log.warn("[WorkspaceStore] 回收站条目目录删不掉（下次清理再试）{}: {}", itemDir, e.toString());
                return false;
            }
        }
        try {
            if (r.id() != null) {
                trashLedger.deleteById(r.id());
            } else {
                trashLedger.delete(tenantId, userId, trashScopeId, trashKey);
            }
        } catch (RuntimeException e) {
            log.warn("[WorkspaceStore] 回收站台账删不掉（下次清理再试）key={}: {}", trashKey, e.toString());
            return false;
        }
        return true;
    }

    /** 路径上的对象必须存在、不是链接、且字面路径与盘上真实拼写是同一个（只差大小写可以） */
    private static void requireExistingObject(Located at, String path) {
        if (at.realSession() == null) {
            throw WorkspaceFileException.notFound("文件或文件夹不存在：" + path);
        }
        if (Files.isSymbolicLink(at.target())) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过符号链接）");
        }
        if (!Files.exists(at.target(), LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFileException.notFound("文件或文件夹不存在：" + path);
        }
        boolean dir = Files.isDirectory(at.target(), LinkOption.NOFOLLOW_LINKS);
        if (dir && WorkspaceTree.redirected(at.target())) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过目录链接）");
        }
        if (!dir && !Files.isRegularFile(at.target(), LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFileException.notFound("文件或文件夹不存在：" + path);
        }
        if (!at.key().equalsIgnoreCase(path)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过链接）");
        }
    }

    /** 移动目标目录：必须是本会话里已存在的目录，不能是链接；返回按盘上真实拼写算的相对路径 */
    private static String existingDirKey(Path realSession, String targetDir) throws IOException {
        Path dir = resolveTarget(realSession, targetDir);
        if (!dir.startsWith(realSession)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
        }
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFileException.notFound("目标文件夹不存在：" + targetDir);
        }
        if (Files.isSymbolicLink(dir) || WorkspaceTree.redirected(dir)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过链接）");
        }
        Path real = dir.toRealPath();
        if (!real.startsWith(realSession) || !Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFileException.badRequest("目标不是本会话里的文件夹：" + targetDir);
        }
        String realKey = rel(realSession, real);
        if (!realKey.equalsIgnoreCase(targetDir)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过链接）");
        }
        return realKey;
    }

    /** 恢复的落点父目录逐段核：已存在的祖先必须是本会话里的文件夹、不是链接；缺的层数仍受 20 个上限约束 */
    private static void ensureRestoreParents(Path realSession, String originalPath) throws IOException {
        String[] segs = originalPath.split("/");
        Path walk = realSession;
        StringBuilder prefix = new StringBuilder();
        for (int i = 0; i < segs.length - 1; i++) {
            if (i > 0) {
                prefix.append('/');
            }
            prefix.append(segs[i]);
            Path next = resolveTarget(walk, segs[i]);
            if (!next.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
            }
            if (!Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
                int missing = (segs.length - 1) - i;
                if (WorkspaceDirs.countVisible(realSession) + missing > WorkspaceDirs.MAX_DIR_COUNT) {
                    throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
                }
                return;
            }
            if (Files.isSymbolicLink(next) || WorkspaceTree.redirected(next)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过链接）");
            }
            Path real = next.toRealPath();
            if (!real.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
            }
            if (!Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS)) {
                throw WorkspaceFileException.badRequest("原位置中间有一段不是文件夹：" + prefix);
            }
            walk = real;
        }
    }

    /**
     * 恢复前复核配额（会话 50 MB / 用户 500 MB）与目录数（20 个）：回收站里的对象恢复后重新计入配额和可见目录数，
     * 必须与写入同口径，不能靠反复「删除 → 恢复」绕过上限。
     */
    private void ensureRestoreWithinQuota(Path realSession, String originalPath, Path item, boolean isDir)
        throws IOException {
        long addBytes = 0L;
        int addDirs = 0;
        if (isDir) {
            for (WorkspaceTree.Entry e : WorkspaceTree.walk(item, Integer.MAX_VALUE)) {
                if (e.link()) {
                    continue;
                }
                String relInside = rel(item, e.path());
                String fullRel = relInside.isEmpty() ? originalPath : originalPath + "/" + relInside;
                if (e.attrs().isDirectory()) {
                    if (!WorkspaceDirs.isHiddenOrReserved(fullRel)) {
                        addDirs++;
                    }
                } else if (e.file() && countedInQuota(fullRel, e.path())) {
                    addBytes += e.attrs().size();
                }
            }
        } else if (countedInQuota(originalPath, item)) {
            addBytes = Files.size(item);
        }
        Usage usage = usageNow();
        if (usage.session() + addBytes > sessionLimit) {
            throw WorkspaceFileException.badRequest("恢复失败：" + quotaScopeLabel() + "的文件已经超过 " + mb(sessionLimit)
                + " 上限，放不回去了（先删掉一些文件再恢复）");
        }
        if (usage.user() + addBytes > userLimit) {
            throw WorkspaceFileException.badRequest("恢复失败：这个账号的文件已经超过 " + mb(userLimit)
                + " 上限（含历史留底；先删掉一些文件再恢复）");
        }
        if (isDir) {
            int missingParents = 0;
            String[] segs = originalPath.split("/");
            Path walk = realSession;
            for (int i = 0; i < segs.length - 1; i++) {
                Path next = resolveTarget(walk, segs[i]);
                if (Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) {
                    walk = next;
                } else {
                    missingParents++;
                }
            }
            if (WorkspaceDirs.countVisible(realSession) + missingParents + addDirs > WorkspaceDirs.MAX_DIR_COUNT) {
                throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
            }
        }
    }

    /** 恢复后这份文件会不会被 {@link #usageNow} 计入配额（与配额扫描同口径：跳过系统归档和写盘临时文件） */
    private static boolean countedInQuota(String fullRel, Path file) {
        String first = fullRel;
        int slash = fullRel.indexOf('/');
        if (slash >= 0) {
            first = fullRel.substring(0, slash);
        }
        if (first.equalsIgnoreCase(WorkspacePaths.RESERVED_DIR)) {
            return false;
        }
        Path fileName = file.getFileName();
        return fileName == null || !TEMP_NAME.matcher(fileName.toString()).matches();
    }

    private static String validateTrashId(String rawTrashId) {
        if (rawTrashId == null || rawTrashId.isBlank()) {
            throw WorkspaceFileException.badRequest("回收站编号不能为空");
        }
        String s = rawTrashId.trim();
        if (s.length() > 64 || s.contains("/") || s.contains("\\") || s.contains("..")) {
            throw WorkspaceFileException.badRequest("回收站编号不合法");
        }
        return s;
    }

    /** 改名 / 移动之后把留底、上传原件登记、「助手新建」目录记录一起迁到新路径（失败只告警，不回滚改名本身） */
    private void migrateAfterPathChange(Path realSession, String oldPath, String newPath, boolean isDir) {
        try {
            if (isDir) {
                moveBackupTree(resolveTarget(backupDir, oldPath), resolveTarget(backupDir, newPath));
            } else {
                moveFileBackups(oldPath, newPath);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceStore] 改名/移动后留底没跟着搬 path={} -> {}: {}", oldPath, newPath, e.toString());
        }
        try {
            migrateOriginals(realSession, oldPath, newPath, isDir);
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceStore] 改名/移动后原件登记没跟着改 path={} -> {}: {}", oldPath, newPath, e.toString());
        }
        if (isDir) {
            try {
                WorkspaceDirs.rewritePrefix(realSession, oldPath, newPath);
            } catch (IOException | RuntimeException e) {
                log.warn("[WorkspaceStore] 改名/移动后目录记录没跟着改 path={} -> {}: {}", oldPath, newPath, e.toString());
            }
        }
    }

    /** 目录改名 / 移动：把留底目录子树搬过去；目标已有留底树（同名旧文件留下的）时逐个文件并过去 */
    private void moveBackupTree(Path from, Path to) throws IOException {
        if (!Files.exists(from, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(from)) {
            createInsideBase(base, to.getParent());
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        if (!safeDirUnderBase(from)) {
            log.warn("[WorkspaceStore] 留底子树是链接或读不出，跳过迁移: {}", from);
            return;
        }
        if (!Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
            createInsideBase(base, to.getParent());
            Files.move(from, to);
            return;
        }
        if (!safeDirUnderBase(to)) {
            log.warn("[WorkspaceStore] 留底目标子树是链接或读不出，跳过迁移: {}", to);
            return;
        }
        List<WorkspaceTree.Entry> entries = WorkspaceTree.walk(from, Integer.MAX_VALUE);
        for (WorkspaceTree.Entry e : entries) {
            if (e.path().equals(from) || e.link()) {
                continue;
            }
            Path dst = to.resolve(from.relativize(e.path())).normalize();
            if (!dst.startsWith(to)) {
                continue;
            }
            if (e.attrs().isDirectory()) {
                createInsideBase(base, dst);
            } else if (e.attrs().isRegularFile()) {
                createInsideBase(base, dst.getParent());
                Files.move(e.path(), dst, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        WorkspaceTree.deleteRecursively(from, Files::deleteIfExists);
    }

    /** 文件改名 / 移动：把 {@code v<版本>-<时间>-<旧名>} 留底改到新父目录、新名字下（版本链不丢） */
    private void moveFileBackups(String oldPath, String newPath) throws IOException {
        String oldParent = parentOf(oldPath);
        String newParent = parentOf(newPath);
        String oldName = nameOf(oldPath);
        String newName = nameOf(newPath);
        if (oldParent.equals(newParent) && oldName.equals(newName)) {
            return;
        }
        Path fromDir = resolveTarget(backupDir, oldParent);
        if (!Files.isDirectory(fromDir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!safeDirUnderBase(fromDir)) {
            log.warn("[WorkspaceStore] 留底目录是链接或读不出，跳过迁移: {}", fromDir);
            return;
        }
        Path toDir = resolveTarget(backupDir, newParent);
        if (!fromDir.equals(toDir)) {
            createInsideBase(base, toDir);
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(fromDir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                Matcher m = BACKUP_NAME.matcher(p.getFileName().toString());
                if (!m.matches() || !m.group(3).equals(oldName)) {
                    continue;
                }
                String renamed = "v" + m.group(1) + "-" + m.group(2) + "-" + newName;
                Files.move(p, resolveTarget(toDir, renamed), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** 上传原件登记跟着改名 / 移动改 key（文件改整条 key；目录改前缀） */
    private void migrateOriginals(Path realSession, String oldPath, String newPath, boolean isDir) throws IOException {
        Set<String> current = originalsOf(realSession);
        if (current.isEmpty()) {
            return;
        }
        Set<String> out = new LinkedHashSet<>();
        boolean changed = false;
        for (String key : current) {
            String mapped = key;
            if (isDir) {
                if (key.equals(oldPath) || key.startsWith(oldPath + "/")) {
                    mapped = newPath + key.substring(oldPath.length());
                }
            } else if (key.equals(oldPath)) {
                mapped = newPath;
            }
            if (!mapped.equals(key)) {
                changed = true;
            }
            out.add(mapped);
        }
        if (changed) {
            writeOriginals(realSession, out);
        }
    }

    /** 整体原子写 .originals 登记簿 */
    private void writeOriginals(Path realSession, Set<String> names) throws IOException {
        Path tmp = Files.createTempFile(realSession, ".writing-", ".tmp");
        try {
            ORIGINALS_JSON.writeValue(tmp.toFile(), names);
            moveIntoPlace(tmp, realSession.resolve(ORIGINALS_FILE));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** 回收站条目目录里的原件 sidecar（记录这一项原来是不是上传原件） */
    private static void writeOriginalsSidecar(Path itemDir, Set<String> names) throws IOException {
        Path sidecar = itemDir.resolve(TRASH_ORIGINALS_FILE);
        Path tmp = Files.createTempFile(itemDir, ".writing-", ".tmp");
        try {
            ORIGINALS_JSON.writeValue(tmp.toFile(), names);
            try {
                Files.move(tmp, sidecar, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, sidecar, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Set<String> readOriginalsSidecar(Path itemDir) {
        Path sidecar = itemDir.resolve(TRASH_ORIGINALS_FILE);
        if (!Files.isRegularFile(sidecar, LinkOption.NOFOLLOW_LINKS)) {
            return Set.of();
        }
        try {
            String[] names = ORIGINALS_JSON.readValue(sidecar.toFile(), String[].class);
            Set<String> out = new LinkedHashSet<>();
            if (names != null) {
                for (String n : names) {
                    if (n != null && !n.isBlank()) {
                        out.add(n);
                    }
                }
            }
            return out;
        } catch (IOException | RuntimeException e) {
            return Set.of();
        }
    }

    private void restoreOriginalsFromSidecar(Path realSession, Path itemDir) {
        Set<String> side = readOriginalsSidecar(itemDir);
        if (side.isEmpty()) {
            return;
        }
        try {
            Set<String> current = new LinkedHashSet<>(originalsOf(realSession));
            current.addAll(side);
            writeOriginals(realSession, current);
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceStore] 恢复上传原件登记失败 thread={}: {}", threadId, e.toString());
        }
    }

    /** 删除失败回滚：把对象从回收站移回原处（原父目录还在），并把原件登记还原成删除前；返回这次是否真的把对象移回原处 */
    private boolean restoreAfterFailedDelete(Path target, Path item, Path realSession, Set<String> allOriginals,
                                             Set<String> movingOriginals) {
        boolean fileBack = false;
        try {
            if (Files.exists(item, LinkOption.NOFOLLOW_LINKS) && !Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                Files.move(item, target);
                fileBack = true;
            } else if (Files.exists(item, LinkOption.NOFOLLOW_LINKS)) {
                log.error("[WorkspaceStore] 删除失败后目标位置已被占用，文件仍在回收站 target={} item={}", target, item);
            }
        } catch (IOException e) {
            log.error("[WorkspaceStore] 删除失败后放不回原处 target={}: {}", target, e.toString());
        }
        if (!movingOriginals.isEmpty()) {
            try {
                writeOriginals(realSession, allOriginals);
            } catch (IOException | RuntimeException e) {
                log.warn("[WorkspaceStore] 删除失败后原件登记还原失败 thread={}: {}", threadId, e.toString());
            }
        }
        return fileBack;
    }

    /** 清掉回收站条目目录（sidecar ＋ 空目录；只删工作区里的真实目录，链接不碰） */
    private void cleanupTrashItemDir(Path itemDir) {
        try {
            if (itemDir == null || !Files.exists(itemDir, LinkOption.NOFOLLOW_LINKS) || !safeDirUnderBase(itemDir)) {
                return;
            }
            WorkspaceTree.deleteRecursively(itemDir.toRealPath(), Files::deleteIfExists);
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceStore] 回收站条目目录清理失败 {}: {}", itemDir, e.toString());
        }
    }

    /** 工作区根下某个目录是真实目录、不是链接（链接指向别处一律不碰） */
    private boolean safeDirUnderBase(Path dir) {
        try {
            if (dir == null || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || WorkspaceTree.redirected(dir)) {
                return false;
            }
            Path real = dir.toRealPath();
            Path expected = baseReal(base).resolve(base.relativize(dir));
            return real.equals(expected);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 内部

    private void lockRead() {
        lockFor().lock();
    }

    private void unlockRead() {
        lockFor().unlock();
    }

    /** 写 / 改 / 恢复：先用户锁、后会话锁（顺序固定，别处不许反着拿） */
    private void lockWrite() {
        userLockFor().lock();
        lockFor().lock();
    }

    private void unlockWrite() {
        lockFor().unlock();
        userLockFor().unlock();
    }

    private ReentrantLock lockFor() {
        return sessionLockOf(tenantId, userId, lockThreadKey);
    }

    private ReentrantLock userLockFor() {
        return userLockOf(tenantId, userId);
    }

    private static ReentrantLock userLockOf(String tenantId, Long userId) {
        String key = WorkspacePaths.safeSegment(tenantId) + "/" + (userId == null ? 0L : userId);
        return USER_LOCKS[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
    }

    /** {@link #underSessionLock} 里跑的活：只会抛 IOException */
    @FunctionalInterface
    public interface SessionWork<T> {
        T run() throws IOException;
    }

    /**
     * 清理任务用：和这个会话的写入 / 读取取同一把锁。清理在锁里判「过没过期」再删，
     * 就不会删到一半撞上正在进行的写入（多审第 1 席 S1-04）。
     * 三个参数是<b>原始</b>租户号 / 会话号——和写入方建 store 时拿到的是同一种。
     * 手里是盘上目录名的（清理器列目录得到的那种）走 {@link #underSessionDirLock}。
     */
    public static <T> T underSessionLock(String tenantId, Long userId, String threadId, SessionWork<T> body)
        throws IOException {
        return underSessionDirLock(WorkspacePaths.safeSegment(tenantId), userId,
            WorkspacePaths.safeSegment(threadId), body);
    }

    /**
     * 用户级写锁（阶段 3 并发审查 P1-1 + 数据边界 P1 死锁修正）：「解析归属 + 落盘」在整个用户锁内完成。
     * 同用户的所有写入 / 补挂事务都先取这把用户锁（{@link #lockWrite()} 同序），因此上传与补挂串行，
     * 又不会同时持两把不同的 64 槽位会话锁（跨用户反向槽位会死锁）。
     */
    public static <T> T underUserLock(String tenantId, Long userId, SessionWork<T> body) throws IOException {
        ReentrantLock userLock = userLockOf(tenantId, userId);
        userLock.lock();
        try {
            return body.run();
        } finally {
            userLock.unlock();
        }
    }

    /**
     * 事务内补挂用锁：先用户锁、再会话锁，两把都持有到事务完成（afterCompletion）才释放。
     * 补挂 CAS 的体返回时事务尚未提交；若此时放锁，并发上传仍会读到旧 folder_id 把文件写进旧目录。
     * 没有真实数据库事务（未开同步、或只开了同步却没有事务）时退化为「锁随体返回释放」。
     */
    public static <T> T underSessionLockUntilCompletion(String tenantId, Long userId, String threadId,
                                                        SessionWork<T> body) throws IOException {
        boolean realTransaction = TransactionSynchronizationManager.isSynchronizationActive()
            && TransactionSynchronizationManager.isActualTransactionActive();
        if (!realTransaction) {
            ReentrantLock userLock = userLockOf(tenantId, userId);
            userLock.lock();
            try {
                return underSessionLock(tenantId, userId, threadId, body);
            } finally {
                userLock.unlock();
            }
        }
        ReentrantLock userLock = userLockOf(tenantId, userId);
        ReentrantLock sessionLock = sessionLockOf(tenantId, userId, threadId);
        boolean userLocked = false;
        boolean sessionLocked = false;
        boolean unlockRegistered = false;
        try {
            // 两把锁都记「拿到没有」：第二把 lock() 抛 Error 时，第一把也要放掉（复核 P2-6）
            userLock.lock();
            userLocked = true;
            sessionLock.lock();
            sessionLocked = true;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    // ReentrantLock 只能由持锁线程解：Spring 的线程绑定事务总在原线程回调；
                    // 万一回调换了线程（手工同步等异常用法），解不了就记错误日志，不静默吞掉
                    boolean sessionHeld = sessionLock.isHeldByCurrentThread();
                    boolean userHeld = userLock.isHeldByCurrentThread();
                    if (!sessionHeld || !userHeld) {
                        log.error("[WorkspaceStore] 事务完成回调不在持锁线程，锁无法释放 tenant={} user={} thread={}",
                            tenantId, userId, threadId);
                    }
                    if (sessionHeld) {
                        sessionLock.unlock();
                    }
                    if (userHeld) {
                        userLock.unlock();
                    }
                }
            });
            unlockRegistered = true;
            return body.run();
        } finally {
            if (!unlockRegistered) {
                if (sessionLocked) {
                    sessionLock.unlock();
                }
                if (userLocked) {
                    userLock.unlock();
                }
            }
        }
    }

    /**
     * 同一把会话锁，三个参数是盘上<b>已经</b>转义过的目录名，这里不再转义。
     *
     * <p>清理器原来拿着目录名去走 {@link #underSessionLock}，被又转义了一次：{@link WorkspacePaths#safeSegment}
     * 不满足「转两次 = 转一次」（{@code ~} 自己也会被编掉），会话号里带 {@code .} 这类字符时
     * （{@code a.b} → 目录名 {@code a~00002eb} → 再转成 {@code a~00007e00002eb}）两边落在不同的锁条纹上，
     * 清理和写入根本不互斥——写入还在进行，过期会话照样被删（第二轮多审 glm54 P2-7，2026-12-06）。</p>
     */
    public static <T> T underSessionDirLock(String tenantDirName, Long userId, String threadDirName,
                                            SessionWork<T> body) throws IOException {
        ReentrantLock lock = lockOfDirNames(tenantDirName, userId, threadDirName);
        lock.lock();
        try {
            return body.run();
        } finally {
            lock.unlock();
        }
    }

    /** 锁的键按目录名算（净化后的租户 / 会话号）：写入方和清理器必须算出同一个键 */
    private static ReentrantLock sessionLockOf(String tenantId, Long userId, String threadId) {
        return lockOfDirNames(WorkspacePaths.safeSegment(tenantId), userId, WorkspacePaths.safeSegment(threadId));
    }

    private static ReentrantLock lockOfDirNames(String tenantDirName, Long userId, String threadDirName) {
        String key = tenantDirName + "/" + (userId == null ? 0L : userId) + "/" + threadDirName;
        return LOCKS[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
    }

    private static void touchDir(Path dir, boolean create) {
        try {
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                if (!create) {
                    return;
                }
                Files.createDirectories(dir);
            }
            // 不跟链接：目录要是被换成了链接，别去改它指向的那个目录的时间
            Files.getFileAttributeView(dir, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                .setTimes(FileTime.fromMillis(System.currentTimeMillis()), null, null);
        } catch (IOException e) {
            log.debug("[WorkspaceStore] touch 失败 dir={}: {}", dir, e.getMessage());
        }
    }

    /** 一个相对路径在盘上的落点：{@code target} 是拼出来的绝对路径，{@code key} 是按盘上真实拼写还原的相对路径 */
    private record Located(Path target, String key, Path realSession) {
    }

    /** 运行环境文件编码不支持用户文件名时的统一人话（D14 兜底；是环境配置错，不是用户填错名字，所以 500 不给 400） */
    static final String INVALID_PATH_MESSAGE = "当前运行环境不支持这个文件名（需要 UTF-8 文件系统编码），请联系管理员";

    /**
     * 把相对路径拼到目录下并 normalize。Unix 容器 JVM 的 {@code sun.jnu.encoding} 不是 UTF-8 时，
     * 含中文等字符的文件名会让 {@link Path#resolve(String)} 抛 unchecked 的 {@link InvalidPathException}
     * （它不继承 IOException，会直接冒成 500 白页）；这里统一翻成 500 人话并记 WARN。
     * 抽成包内可见静态方法，方便单测直接喂非法输入验证异常转换。
     */
    static Path resolveTarget(Path dir, String raw) {
        try {
            return dir.resolve(raw).normalize();
        } catch (InvalidPathException e) {
            log.warn("[WorkspaceStore] 路径编码不可用 path={}: {}", raw, e.getMessage());
            throw new WorkspaceFileException(500, INVALID_PATH_MESSAGE);
        }
    }

    /**
     * 读写共用的落点解析。
     * <ul>
     *   <li>目标已存在：真实路径必须还在会话文件夹里（否则是链接指到外面，400）；版本链按盘上真实拼写；</li>
     *   <li>目标还不存在：已存在的最近一级祖先换成真实拼写（大小写、目录联接都按盘上的算），
     *       它也必须还在会话文件夹里；</li>
     *   <li>会话文件夹还不存在：{@code create=false} 时没什么可核的（读回去自然是 404），{@code create=true} 时建出来。</li>
     * </ul>
     */
    private Located locate(String path, boolean create) throws IOException {
        rejectParentSubagentPath(path);
        Path target = resolveTarget(sessionDir, path);
        if (!target.startsWith(sessionDir)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹");
        }
        Path realSession = realSessionDir(create);
        if (realSession == null) {
            return new Located(target, path, null);
        }
        if (Files.isSymbolicLink(target)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（不能经过符号链接）");
        }
        if (Files.exists(target)) {
            Path real = target.toRealPath();
            if (!real.startsWith(realSession)) {
                throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
            }
            // 读写都走盘上已有的拼写：大小写不敏感的卷上，用 REPORT.md 去覆盖 report.md 会把目录项
            // 改成新拼写（本机实测），留底按名字对不上、版本链就断了。按原拼写落笔，名字一直不变
            String realKey = rel(realSession, real);
            rejectParentSubagentPath(realKey);
            return new Located(real, realKey, realSession);
        }
        Deque<String> tail = new ArrayDeque<>();
        tail.add(target.getFileName().toString());
        Path ancestor = target.getParent();
        while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            tail.addFirst(ancestor.getFileName().toString());
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) {
            return new Located(target, path, realSession);
        }
        Path realAncestor = ancestor.toRealPath();
        if (!realAncestor.startsWith(realSession)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
        }
        StringBuilder keyBuilder = new StringBuilder(rel(realSession, realAncestor));
        for (String segment : tail) {
            if (keyBuilder.length() > 0) {
                keyBuilder.append('/');
            }
            keyBuilder.append(segment);
        }
        String key = keyBuilder.toString();
        rejectParentSubagentPath(key);
        return new Located(target, key, realSession);
    }

    /** 父会话不能直接读写/建/移入子智能体工作区；路径首段大小写不敏感（Windows/macOS 盘上同目录） */
    private static boolean isSubagentPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        String normalized = path.replace('\\', '/');
        int slash = normalized.indexOf('/');
        String first = slash < 0 ? normalized : normalized.substring(0, slash);
        return WorkspacePaths.SUBAGENT_DIR.equalsIgnoreCase(first);
    }

    private void rejectParentSubagentPath(String path) {
        if (!subagentScope && isSubagentPath(path)) {
            throw WorkspaceFileException.badRequest("子智能体工作目录不能从父会话直接访问");
        }
    }

    /** 会话文件夹的真实路径；{@code create=false} 且它还不存在时回 null */
    private Path realSessionDir(boolean create) throws IOException {
        if (!Files.isDirectory(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
            if (!create) {
                return null;
            }
            createInsideBase(sessionDir);
        }
        return realInsideBase(sessionDir);
    }

    private void createInsideBase(Path dir) throws IOException {
        createInsideBase(base, dir);
    }

    /**
     * 在工作区里建一个目录，<b>先核后建、建完再核</b>（多审二轮第 3 席 S3-4）：从它往上找最近的一级已经存在的，
     * 它必须确实还在工作区里（中间任何一级被换成指到外面的链接就拒）；然后才建；建完再核一遍真实路径。
     * 核不过时一个目录都不许建出去——修之前是先 {@code createDirectories} 后核，目录已经顺着链接长到外面了。
     *
     * <p>公开给 {@code AssistantAgentFactory}：驱逐归档目录（{@code read_file} 的根）是同一个会话文件夹，也要这么建。</p>
     */
    public static void createInsideBase(Path base, Path dir) throws IOException {
        Path root = base.toAbsolutePath().normalize();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(root);
        }
        Deque<Path> missing = new ArrayDeque<>();
        Path existing = dir;
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            missing.addFirst(existing);
            existing = existing.getParent();
        }
        realInsideBase(root, existing);
        if (missing.isEmpty()) {
            return;
        }
        try {
            Files.createDirectories(dir);
            realInsideBase(root, dir);
        } catch (IOException | RuntimeException e) {
            // 把刚才建出来的（空）目录收回去：建了一半失败 / 建完才发现被换了链接
            for (Path created : missing) {
                try {
                    Files.deleteIfExists(created);
                } catch (IOException ignore) {
                    // 不是空目录就不是我们刚建的那个样子了，留着不碰
                }
            }
            throw e;
        }
    }

    /**
     * 工作区里面某个目录的真实路径。目录自己或它在工作区里的上级要是被换成了链接（指到别处），
     * 按越界拒（400）——读不许顺着读出去，写不许顺着写到外面。工作区根自己的上级是链接没关系
     * （比如系统临时目录），所以拿「根的真实路径 ＋ 相对路径」当预期值来比。
     */
    private Path realInsideBase(Path dir) throws IOException {
        return realInsideBase(base, dir);
    }

    private static Path realInsideBase(Path base, Path dir) throws IOException {
        Path real = dir.toRealPath();
        Path expected = baseReal(base).resolve(base.relativize(dir));
        if (!real.equals(expected)) {
            throw WorkspaceFileException.badRequest("路径越出了本会话文件夹（链接指向外面）");
        }
        return real;
    }

    private static Path baseReal(Path base) throws IOException {
        return Files.exists(base) ? base.toRealPath() : base;
    }

    private static String rel(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    /**
     * 文件的「当前版」必须真的在会话文件夹里（多审二轮第 3 席 S3-2）：会话文件夹没了、或者文件本身没了、
     * 只剩留底——一律 404。留底是给「还在的文件」看的历史，不能反过来当成文件本身：读出来是旧内容、
     * 恢复等于把已经删掉的文件复活。读 / 下载 / 列版本 / 恢复都要先过这一关。
     */
    private static void requireCurrent(Located at, String path) {
        if (at.realSession() == null || !Files.isRegularFile(at.target(), LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFileException.notFound("文件不存在：" + path);
        }
    }

    /**
     * 先读后改的第二道防线（写文件总板 v1.2 Q8-1）：带了 {@code expected}（读的时候记下的版本号），文件此刻
     * 就必须还是那一版——已经不在了，或者改时间 / 大小变过，都不写。确认卡出来之后、用户点确认之前的那几秒里，
     * 文件可能被用户恢复旧版 / 被别的窗口改掉，所以这一步在会话锁里、落盘之前做。
     */
    private static void requireStillReadVersion(Located at, boolean exists, FileStamp expected, String path) {
        if (expected == null) {
            return;
        }
        FileStamp now = exists ? stampOf(at.key(), at.target()) : null;
        if (now == null) {
            throw WorkspaceFileException.goneSinceRead(path);
        }
        if (now.modifiedAt() != expected.modifiedAt() || now.size() != expected.size()) {
            throw WorkspaceFileException.changedSinceRead(path);
        }
    }

    /**
     * 落盘（多审二轮第 1 席 S1-1：失败的写入要当作没发生过）。顺序是：
     * ① 新内容写进同目录的临时文件 → ② 覆盖时给旧内容留底（也是先写临时文件、再原子改名，盘上不会出现半份留底）
     * → ③ 新内容原子换上位 → ④ <b>成功之后</b>才裁剪旧留底。
     * ③ 失败就把 ② 刚留的那份删掉：版本号不 +1、不多出版本、原本还读得到的最旧一版也不许被挤掉。
     */
    private void commit(Located at, byte[] bytes, boolean exists, int currentVersion) throws IOException {
        Path parent = at.target().getParent();
        createInsideBase(parent);
        Path tmp = Files.createTempFile(parent, ".writing-", ".tmp");
        Path newBackup = null;
        try {
            Files.write(tmp, bytes);
            if (exists) {
                newBackup = backupAtomically(at.target(), at.key(), currentVersion,
                    Files.getLastModifiedTime(at.target()).toMillis());
            }
            try {
                moveIntoPlace(tmp, at.target());
            } catch (IOException e) {
                if (newBackup != null) {
                    try {
                        Files.deleteIfExists(newBackup);
                    } catch (IOException ignore) {
                        // 留底没删成：它和当前内容一样，下次写入裁剪时会按份数处理
                    }
                }
                throw e;
            }
            pruneBackups(at.key());
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** 临时文件换上位（原子 move；文件系统不支持就退回普通 move）。单独成方法是为了让测试能注入「改名失败」 */
    protected void moveIntoPlace(Path tmp, Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private int currentVersionOf(String path) {
        int maxBackup = 0;
        for (Backup b : backupsOf(path)) {
            maxBackup = Math.max(maxBackup, b.version());
        }
        boolean exists = Files.isRegularFile(resolveTarget(sessionDir, path), LinkOption.NOFOLLOW_LINKS);
        if (exists) {
            return Math.max(1, maxBackup + 1);
        }
        return maxBackup;
    }

    /** 找到某一版的盘上文件；没有这一版按 404，被轮换掉的在话里点明「清理」。 */
    private Path versionFile(String path, int version) {
        Path current = resolveTarget(sessionDir, path);
        int currentVersion = currentVersionOf(path);
        // 对外能查到 / 能恢复的只有最近 5 版（与 versions() 同一口径）：
        // 更早的版本号即使留底文件还在盘上，也按「已清理」回 404，别让调用方以为能无限回滚
        int floor = Math.max(1, currentVersion - (MAX_BACKUPS - 1));
        if (currentVersion > 0 && version < floor) {
            throw WorkspaceFileException.notFound("第 " + version + " 版已经被自动清理了（每个文件只保留最近 "
                + MAX_BACKUPS + " 版）");
        }
        if (currentVersion > 0 && version == currentVersion && Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS)) {
            return current;
        }
        for (Backup b : backupsOf(path)) {
            if (b.version() == version) {
                return b.file();
            }
        }
        if (version < currentVersion) {
            throw WorkspaceFileException.notFound("第 " + version + " 版已经被自动清理了（每个文件只保留最近 "
                + MAX_BACKUPS + " 版）");
        }
        throw WorkspaceFileException.notFound("没有第 " + version + " 版（这个文件现在到第 " + currentVersion + " 版）");
    }

    /** 留底（先核后建目录）：先写进留底目录里的临时文件，再原子改名成正式名字——盘上不会出现半份留底 */
    private Path backupAtomically(Path source, String path, int version, long writtenAt) throws IOException {
        Path dir = resolveTarget(backupDir, parentOf(path));
        createInsideBase(dir);
        String name = "v" + version + "-" + writtenAt + "-" + nameOf(path);
        Path target = resolveTarget(dir, name);
        Path tmp = Files.createTempFile(dir, ".backup-", ".tmp");
        try {
            Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        return target;
    }

    /** 每个文件最多留 5 份底：按版本升序，超出从最旧的开始删。 */
    private void pruneBackups(String path) throws IOException {
        List<Backup> all = backupsOf(path);
        if (all.size() <= MAX_BACKUPS) {
            return;
        }
        all.sort(Comparator.comparingInt(Backup::version));
        for (int i = 0; i < all.size() - MAX_BACKUPS; i++) {
            Files.deleteIfExists(all.get(i).file());
        }
    }

    private List<Backup> backupsOf(String path) {
        Path dir = resolveTarget(backupDir, parentOf(path));
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try {
            realInsideBase(dir);
        } catch (IOException e) {
            log.warn("[WorkspaceStore] 读留底目录失败 path={}: {}", path, e.toString());
            throw new WorkspaceFileException(500, "列版本失败：盘上读不出来，请稍后再试");
        }
        String baseName = nameOf(path);
        List<Backup> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                // 不跟链接：留底目录里要是被人放了个链接，不把它当成某一版去读
                if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                Matcher m = BACKUP_NAME.matcher(p.getFileName().toString());
                if (!m.matches() || !m.group(3).equals(baseName)) {
                    continue;
                }
                try {
                    out.add(new Backup(Integer.parseInt(m.group(1)), Long.parseLong(m.group(2)), Files.size(p),
                        linesOf(path, p), p));
                } catch (NumberFormatException | IOException ignore) {
                    // 文件被并发删了 / 名字不是我们写的：跳过，不影响其它版本
                }
            }
        } catch (IOException e) {
            log.debug("[WorkspaceStore] 列留底失败 path={}: {}", path, e.getMessage());
        }
        return out;
    }

    private WorkspaceFile fileOf(String path, Path file, int version, boolean original) throws IOException {
        String name = nameOf(path);
        return new WorkspaceFile(path, name, extOf(name), Files.size(file), linesOf(path, file), version,
            Files.getLastModifiedTime(file).toMillis(), original);
    }

    /** 行数只对纯文本有意义；文档（Excel / Word / PPT / PDF）、图片与压缩包（W3c）恒为 0 */
    private static int linesOf(String path, Path file) throws IOException {
        return WorkspacePaths.isDocument(path) || WorkspacePaths.isImage(path) || WorkspacePaths.isArchive(path)
            ? 0 : linesOf(file);
    }

    // ---------------------------------------------------------------- 上传的原件

    /**
     * 原件登记簿（写文件总板 v1.2 Q1-2）：会话文件夹根下的隐藏文件，JSON 数组，记着哪些文件是上传的原件。
     * 跟会话文件夹一起存、一起清理，进程重启也还在；工具的路径规则不许碰点开头的名字，助手改不了它。
     */
    static final String ORIGINALS_FILE = ".originals";
    private static final ObjectMapper ORIGINALS_JSON = new ObjectMapper();

    /** 这个会话登记过的原件（按盘上真实拼写核对）。登记簿读不出来当空的：只影响「标没标」，不影响别的 */
    private Set<String> originalsOf(Path realSession) {
        if (realSession == null) {
            return Set.of();
        }
        Path marker = realSession.resolve(ORIGINALS_FILE);
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            return Set.of();
        }
        try {
            String[] names = ORIGINALS_JSON.readValue(marker.toFile(), String[].class);
            Set<String> out = new HashSet<>();
            if (names != null) {
                for (String n : names) {
                    if (n != null && !n.isBlank()) {
                        out.add(n);
                    }
                }
            }
            return out;
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceStore] 原件登记簿读不出来 thread={}: {}", threadId, e.toString());
            return Set.of();
        }
    }

    /** 把一个文件登记成原件（已登记过就不动）。先写临时文件再原子换上位，登记簿不会出现半份 */
    private void markOriginal(String key) throws IOException {
        Path realSession = realSessionDir(true);
        if (originalsOf(realSession).contains(key)) {
            return;
        }
        Set<String> names = new LinkedHashSet<>(originalsOf(realSession));
        names.add(key);
        writeOriginals(realSession, names);
    }

    /** 原件对助手只读：写 / 改到这一步一律拒（上传的人自己重传、自己「恢复成这一版」不受限——那两条不是助手走的） */
    private void requireNotOriginal(Located at, String path) {
        if (originalsOf(at.realSession()).contains(at.key())) {
            throw WorkspaceFileException.badRequest(path + " 是上传的原件，只读：助手只读它、不改它。"
                + "要改请另存一个新文件" + (WorkspacePaths.isDocument(path) ? "（用 doc_toolbox）" : "（用 write_file 写一个新名字）"));
        }
    }

    /** 本会话当前文件 ＋ 本用户全部会话文件与留底，各占多少字节（配额用） */
    private record Usage(long session, long user) {
    }

    /**
     * 每次写入前算一遍配额。原来扫三遍树（会话一遍、用户会话文件一遍、用户留底一遍），
     * 现在扫两遍：会话那一份从「用户全部会话」那一遍里顺带算出来（多审回修 S1-08）。
     * 仍然是每次写入都把用户的全部文件走一遍——用户文件特别多时这里还是线性的。
     */
    private Usage usageNow() throws IOException {
        long session = 0L;
        long user = 0L;
        long staleBefore = System.currentTimeMillis() - STALE_TEMP_MILLIS;
        // 会话配额统计根：普通 / 项目父 = 自身目录；项目子体 = 项目共享根；普通子体 = 子体目录
        Path quotaRoot = realOf(quotaSessionDir);
        Path root = realOf(userRoot);
        if (root != null) {
            for (WorkspaceTree.Entry e : WorkspaceTree.walk(root, Integer.MAX_VALUE)) {
                if (!e.file()) {
                    continue;
                }
                Path rel = root.relativize(e.path());
                // <会话>/large_tool_results/ 是系统归档：会话配额和用户配额都不算它
                if (rel.getNameCount() > 1 && rel.getName(1).toString().equalsIgnoreCase(WorkspacePaths.RESERVED_DIR)) {
                    continue;
                }
                if (TEMP_NAME.matcher(e.path().getFileName().toString()).matches()) {
                    // 写到一半的临时文件不是用户的文件：不占配额（S1-3）。超过 10 分钟的不可能还有人在写
                    // （写入先拿用户锁，同一时刻每个用户只有一次写入在走）——拿着用户锁的这一趟顺手清掉
                    if (e.mtime() <= staleBefore) {
                        try {
                            Files.deleteIfExists(e.path());
                        } catch (IOException ignore) {
                            // 没删成：下次写入再清
                        }
                    }
                    continue;
                }
                long size = e.attrs().size();
                user += size;
                boolean inSession = quotaRoot != null && e.path().startsWith(quotaRoot);
                // 只有普通父会话把子体目录排除在 50MB 外：项目父会话与项目子体都按项目总量算（Q9 / P1-4）
                if (inSession && !subagentScope && !projectScope) {
                    String relFromSession = quotaRoot.relativize(e.path()).toString().replace('\\', '/');
                    if (isSubagentPath(relFromSession)) {
                        inSession = false;    // 子体目录单独计会话配额，不挤占父会话 50MB
                    }
                }
                if (inSession) {
                    session += size;
                }
            }
        }
        Path backups = realOf(userBackupRoot);
        if (backups != null) {
            user += WorkspaceTree.sumBytes(WorkspaceTree.walk(backups, Integer.MAX_VALUE));
        }
        return new Usage(session, user);
    }

    private static Path realOf(Path dir) throws IOException {
        return Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) ? dir.toRealPath() : null;
    }

    private static boolean validSessionFileName(String rel) {
        String name = nameOf(rel);
        if (name.startsWith(".")) {
            return false;
        }
        int dot = name.lastIndexOf('.');
        if (dot <= 0) {
            return false;
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return WorkspacePaths.SERVED_EXTENSIONS.contains(ext);
    }

    private static int countOccurrences(String body, String needle) {
        int count = 0;
        int at = body.indexOf(needle);
        while (at >= 0) {
            count++;
            at = body.indexOf(needle, at + needle.length());
        }
        return count;
    }

    /** 往回退到 UTF-8 字符边界（截断点最多回退 3 字节）。 */
    private static int safeCut(byte[] bytes) {
        int cut = bytes.length;
        int back = 0;
        while (cut > 0 && back < 4 && (bytes[cut - 1] & 0xC0) == 0x80) {
            cut--;
            back++;
        }
        if (cut > 0 && (bytes[cut - 1] & 0x80) != 0) {
            // 前一个字节是某个多字节字符的起始字节：它连同后面的续字节已被一起截掉，不完整就不算
            cut--;
        }
        return Math.max(0, cut);
    }

    private static int linesOf(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int lines = 0;
            long last = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    if (buf[i] == '\n') {
                        lines++;
                    }
                }
                last = buf[n - 1];
            }
            if (last != -1 && last != '\n') {
                lines++;
            }
            return lines;
        }
    }

    private static String nameOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String parentOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static String mb(long bytes) {
        long mb = (bytes + 1024 * 1024 - 1) / (1024 * 1024);
        return mb + " MB";
    }

    /** 留底里的一份（内部用） */
    private record Backup(int version, long writtenAt, long bytes, int lines, Path file) {
    }
}
