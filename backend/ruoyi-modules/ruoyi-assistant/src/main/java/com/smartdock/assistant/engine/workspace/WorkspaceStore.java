package com.smartdock.assistant.engine.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
    private final String threadId;
    private final Path sessionDir;
    private final Path backupDir;
    private final Path userRoot;
    private final Path userBackupRoot;
    private final long sessionLimit;
    private final long userLimit;
    private final long fileLimit;

    public WorkspaceStore(Path base, String tenantId, Long userId, String threadId) {
        this(base, tenantId, userId, threadId, DEFAULT_SESSION_LIMIT, DEFAULT_USER_LIMIT, DEFAULT_FILE_LIMIT);
    }

    public WorkspaceStore(Path base, String tenantId, Long userId, String threadId,
                          long sessionLimit, long userLimit, long fileLimit) {
        this.base = base.toAbsolutePath().normalize();
        this.tenantId = tenantId;
        this.userId = userId;
        this.threadId = threadId;
        this.sessionDir = WorkspacePaths.sessionDir(this.base, tenantId, userId, threadId);
        this.backupDir = WorkspacePaths.backupDir(this.base, tenantId, userId, threadId);
        this.userRoot = WorkspacePaths.userRoot(this.base, tenantId, userId);
        this.userBackupRoot = WorkspacePaths.userBackupRoot(this.base, tenantId, userId);
        this.sessionLimit = sessionLimit;
        this.userLimit = userLimit;
        this.fileLimit = fileLimit;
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
            if (!Files.isDirectory(at.realSession().resolve(dir), LinkOption.NOFOLLOW_LINKS)) {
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
        Usage usage = usageNow(at.realSession());
        if (usage.session() - currentSize + bytes.length > sessionLimit) {
            throw WorkspaceFileException.badRequest(verb + "失败：这个会话的文件已经超过 " + mb(sessionLimit)
                + " 上限，写不进去了（" + wayOut + "）");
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
        Path realSession = realSessionDir(false);
        if (realSession == null) {
            return null;
        }
        Path target = realSession.resolve(rel).normalize();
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
        return sessionLockOf(tenantId, userId, threadId);
    }

    private ReentrantLock userLockFor() {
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
        Path target = sessionDir.resolve(path).normalize();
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
            return new Located(real, rel(realSession, real), realSession);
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
        StringBuilder key = new StringBuilder(rel(realSession, realAncestor));
        for (String segment : tail) {
            if (key.length() > 0) {
                key.append('/');
            }
            key.append(segment);
        }
        return new Located(target, key.toString(), realSession);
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
        boolean exists = Files.isRegularFile(sessionDir.resolve(path).normalize(), LinkOption.NOFOLLOW_LINKS);
        if (exists) {
            return Math.max(1, maxBackup + 1);
        }
        return maxBackup;
    }

    /** 找到某一版的盘上文件；没有这一版按 404，被轮换掉的在话里点明「清理」。 */
    private Path versionFile(String path, int version) {
        Path current = sessionDir.resolve(path).normalize();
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
        Path dir = backupDir.resolve(parentOf(path)).normalize();
        createInsideBase(dir);
        String name = "v" + version + "-" + writtenAt + "-" + nameOf(path);
        Path target = dir.resolve(name);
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
        Path dir = backupDir.resolve(parentOf(path)).normalize();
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
        Path tmp = Files.createTempFile(realSession, ".writing-", ".tmp");
        try {
            ORIGINALS_JSON.writeValue(tmp.toFile(), names);
            moveIntoPlace(tmp, realSession.resolve(ORIGINALS_FILE));
        } finally {
            Files.deleteIfExists(tmp);
        }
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
    private Usage usageNow(Path realSession) throws IOException {
        long session = 0L;
        long user = 0L;
        long staleBefore = System.currentTimeMillis() - STALE_TEMP_MILLIS;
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
                if (e.path().startsWith(realSession)) {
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
