package com.smartdock.assistant.engine.workspace;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作区清理与占用统计（写文件拍板板 2026-12-04，Q8）。
 *
 * <p>「访问」= 会话文件夹自己的修改时间、和树里所有文件的修改时间里最新的那个（含
 * {@code large_tool_results} 里的驱逐归档）——文件夹本身很旧、里面有新文件，说明还在用，不能删。
 * <b>子目录和链接自己的修改时间不算</b>：清理删到一半失败时，被删掉的那些项会把所在目录的时间刷成
 * 「现在」，那不是访问；不算它，半删的会话才仍然是「过期」，第二天接着清（多审回修 S1-09）。
 * 超过 30 天没访问 → 删会话文件夹，连带它的留底目录。</p>
 *
 * <p>删到一半失败：把根目录的修改时间拨回删之前的样子再抛出，这次不算清掉，次日重试。
 * 会话文件夹已经没了、只剩留底目录的（上次删了一半），按留底目录自己的时间判过期，一样清。</p>
 *
 * <p>遍历一律走 {@link WorkspaceTree}：不进链接（符号链接 / Windows 目录联接），删的时候只删链接本身。</p>
 *
 * <p>{@link #sweepExpired(int)} 分批删（一批最多 batch 个），job 侧循环到不足一批为止，
 * 避免一次删太多拖住启动/调度线程。每个会话在 {@link WorkspaceStore#underSessionDirLock} 里判过期再删，
 * 和正在进行的写入 / 读取互斥（多审回修 S1-04）。每天这一趟顺带回收放久了的脚本小房间
 * （{@code tmp/exec-*}，见 {@link #sweepStaleScriptRooms}）。</p>
 */
@Slf4j
public class WorkspaceJanitor {

    /** 保留期：30 天没访问就清 */
    public static final long RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000;
    /** 跑脚本的小房间（{@code tmp/exec-*}）和全文输出暂存（{@code tmp/output-*}）这么久没人动过就清：
     *  一趟脚本最长 4 小时，5 小时没动的不可能还在用 */
    public static final long SCRIPT_ROOM_IDLE_MILLIS = 5L * 60 * 60 * 1000;
    /** s/<租户>/<用户>/<会话>：会话文件夹在 s 树里的深度 */
    private static final int SESSION_DEPTH = 3;
    /** 小房间与全文输出暂存的目录名开头（{@code RuntimeExecTool} 建的）；tmp 下别的东西不归这里管 */
    private static final List<String> SCRIPT_ROOM_PREFIXES = List.of("exec-", "output-");

    private final Path base;

    public WorkspaceJanitor(Path base) {
        this.base = base.toAbsolutePath().normalize();
    }

    /**
     * 删掉一批到期的会话（连同留底），顺带清掉放久了的脚本小房间。
     *
     * @param batch 这一批最多删几个
     * @return 实际删掉的会话数（不足 batch 个 = 已经清完；删到一半失败的不算）。小房间不计入这个数
     */
    public int sweepExpired(int batch) {
        int limit = batch <= 0 ? 1 : batch;
        int deleted = 0;
        for (SessionRef ref : sessions(null)) {
            if (deleted >= limit) {
                break;
            }
            try {
                // 目录名是盘上转义过的，不能再转一次：会话号里带 . 这类字符时会和写入方落在两把锁上（glm54 P2-7）
                Boolean gone = WorkspaceStore.underSessionDirLock(ref.tenant(), ref.user(), ref.thread(),
                    () -> expireIfIdle(ref));
                if (gone) {
                    deleted++;
                    log.info("[WorkspaceJanitor] 清理 30 天没访问的会话文件: {}", ref.home());
                }
            } catch (IOException e) {
                log.warn("[WorkspaceJanitor] 清理失败(没清干净的仍按过期算，次日接着清) {}: {}",
                    ref.home(), e.getMessage());
            }
        }
        sweepStaleScriptRooms();
        return deleted;
    }

    /**
     * 清掉五小时没人动过的脚本小房间（{@code tmp/exec-*}），返回清掉的个数。
     *
     * <p>小房间正常用完即删（{@code RuntimeExecTool} 的 finally）；后端被强杀、或删到一半失败时会留下来，
     * 原来没有任何地方清它们，也不占配额（第二轮多审 glm54 P2-1，2026-12-06）。「没人动过」= 房间目录和
     * 里面所有文件的修改时间全都超过五小时——只看目录自己的时间不够，脚本往子目录里写、原地覆盖文件都不刷新它。
     * 2026-12-09 起脚本上限从 10 分钟放宽到 4 小时，这条线同步放到 5 小时（4 小时 ＋ 1 小时余量）。</p>
     *
     * <p>只认 {@code exec-} 开头、真是目录、目录链没被换成链接的；{@code tmp} 下不是我们建的东西不碰。</p>
     */
    public int sweepStaleScriptRooms() {
        Path tmp = realOrNothing(base.resolve("tmp"));
        if (tmp == null) {
            return 0;
        }
        List<WorkspaceTree.Entry> rooms;
        try {
            rooms = WorkspaceTree.walk(tmp, 1);
        } catch (IOException e) {
            log.warn("[WorkspaceJanitor] 列脚本小房间失败 {}: {}", tmp, e.getMessage());
            return 0;
        }
        int deleted = 0;
        long now = System.currentTimeMillis();
        for (WorkspaceTree.Entry e : rooms) {
            Path room = e.path();
            String name = room.getFileName() == null ? "" : room.getFileName().toString();
            if (e.link() || !e.attrs().isDirectory()
                || SCRIPT_ROOM_PREFIXES.stream().noneMatch(name::startsWith)) {
                continue;
            }
            Path real = realOrNothing(room);
            if (real == null) {
                continue;    // 目录链被换成链接：不顺着它去删别处的东西
            }
            try {
                if (now - newestOf(real) <= SCRIPT_ROOM_IDLE_MILLIS) {
                    continue;
                }
                WorkspaceTree.deleteRecursively(real, this::deleteEntry);
                deleted++;
                log.info("[WorkspaceJanitor] 清掉五小时没人动过的脚本小房间: {}", real);
            } catch (IOException ex) {
                log.warn("[WorkspaceJanitor] 脚本小房间没清掉（下次清理接着清） {}: {}", real, ex.getMessage());
            }
        }
        return deleted;
    }

    /** 当前占用（全部租户）：会话文件 ＋ 留底的总字节、会话文件夹数、最久没访问的那个的时间。 */
    public WorkspaceUsage usage() {
        return usage(null);
    }

    /**
     * 只看某个租户的占用（管理页按登录租户收窄，多审回修 S2-02）。
     *
     * @param tenantId 租户号；{@code null} = 全部租户
     */
    public WorkspaceUsage usage(String tenantId) {
        String tenant = tenantId == null ? null : WorkspacePaths.safeSegment(tenantId);
        long total = 0L;
        int dirs = 0;
        long oldest = 0L;
        for (SessionRef ref : sessions(tenant)) {
            // 目录链被换成链接的不统计（同清理：不顺着链接把外面的东西算进来）
            Path session = ref.hasSession() ? realOrNothing(ref.sessionDir()) : null;
            Path backup = realOrNothing(ref.backupDir());
            if (!ref.hasSession()) {
                // 只剩留底的：占着盘，也算进总字节
                total += backup == null ? 0L : bytesOf(backup);
                continue;
            }
            if (session == null) {
                continue;
            }
            dirs++;
            total += bytesOf(session);
            total += backup == null ? 0L : bytesOf(backup);
            try {
                long newest = newestOf(session);
                if (newest > 0 && (oldest == 0 || newest < oldest)) {
                    oldest = newest;
                }
            } catch (IOException e) {
                log.debug("[WorkspaceJanitor] 统计失败 {}: {}", session, e.getMessage());
            }
        }
        return new WorkspaceUsage(total, dirs, oldest);
    }

    // ---------------------------------------------------------------- 内部

    /** 锁里跑：过没过期再判一次，过期才删；返回这次有没有清掉 */
    private boolean expireIfIdle(SessionRef ref) throws IOException {
        long now = System.currentTimeMillis();
        // 锁里把目录链再核一遍：从工作区根到这个目录，中间哪一级被换成了指到别处的链接，这一轮就不碰它——
        // 清理只删工作区自己树里的东西（多审二轮第 4 席 S4-07：backup/<租户> 被换成联接后曾顺着删到外面）
        Path session = ref.hasSession() ? realOrNothing(ref.sessionDir()) : null;
        Path backup = realOrNothing(ref.backupDir());
        if (!ref.hasSession()) {
            // 列完清单到拿到锁之间，这个会话又被访问了（文件夹重新建了出来）：这一轮不动，下一轮按正常会话走
            if (Files.exists(ref.sessionDir(), LinkOption.NOFOLLOW_LINKS) || backup == null
                || now - newestOf(backup) <= RETENTION_MILLIS) {
                return false;
            }
            long before = mtimeOf(backup);
            try {
                WorkspaceTree.deleteRecursively(backup, this::deleteEntry);
            } catch (IOException e) {
                // 删到一半失败：目录时间被刚才删掉的文件刷成「现在」，不拨回去这个半删的孤儿要再等 30 天（S4-01）
                restoreMtime(backup, before);
                throw e;
            }
            return true;
        }
        if (session == null) {
            return false;    // 列完清单到拿到锁之间没了 / 被换了链接：这一轮不动
        }
        if (now - newestOf(session) <= RETENTION_MILLIS) {
            return false;
        }
        long before = mtimeOf(session);
        try {
            WorkspaceTree.deleteRecursively(session, this::deleteEntry);
        } catch (IOException e) {
            restoreMtime(session, before);
            throw e;
        }
        if (backup == null) {
            return true;     // 没有留底目录（或者它的目录链被换了）：没有可删的
        }
        long backupBefore = mtimeOf(backup);
        try {
            WorkspaceTree.deleteRecursively(backup, this::deleteEntry);
        } catch (IOException e) {
            restoreMtime(backup, backupBefore);
            throw e;
        }
        return true;
    }

    /**
     * 列出全部会话：{@code s} 树里第三层的目录（含被换成链接的），加上 {@code backup} 树里
     * 对不上会话文件夹的「孤儿留底」。按租户过滤时只留那个租户的。
     */
    private List<SessionRef> sessions(String tenant) {
        Path sessionRoot = realOrNothing(base.resolve(WorkspacePaths.SESSION_DIR));
        Path backupRoot = realOrNothing(base.resolve(WorkspacePaths.BACKUP_DIR));
        Map<String, SessionRef> out = new LinkedHashMap<>();
        List<WorkspaceTree.Entry> sessions = atDepth(sessionRoot);
        List<WorkspaceTree.Entry> backups = atDepth(backupRoot);
        for (WorkspaceTree.Entry e : sessions) {
            String[] names = names(sessionRoot, e.path());
            if (!wanted(e, names, tenant)) {
                continue;
            }
            Path backup = base.resolve(WorkspacePaths.BACKUP_DIR).resolve(names[0]).resolve(names[1]).resolve(names[2]);
            out.put(key(names), new SessionRef(names[0], Long.valueOf(names[1]), names[2], e.path(), backup, true));
        }
        for (WorkspaceTree.Entry e : backups) {
            String[] names = names(backupRoot, e.path());
            if (!wanted(e, names, tenant)) {
                continue;
            }
            // 已经有会话文件夹的会话保持原样（它的留底路径按 s 树那边拼）
            Path session = base.resolve(WorkspacePaths.SESSION_DIR).resolve(names[0]).resolve(names[1]).resolve(names[2]);
            out.putIfAbsent(key(names),
                new SessionRef(names[0], Long.valueOf(names[1]), names[2], session, e.path(), false));
        }
        List<SessionRef> refs = new ArrayList<>(out.values());
        refs.sort(Comparator.comparing(SessionRef::home));
        return refs;
    }

    /** 根下面第三层上的每一项（目录、或者被换成链接的目录）；根不存在回空 */
    private static List<WorkspaceTree.Entry> atDepth(Path root) {
        if (root == null) {
            return List.of();
        }
        try {
            return WorkspaceTree.walk(root, SESSION_DEPTH).stream()
                .filter(WorkspaceJanitor::isSessionEntry).toList();
        } catch (IOException e) {
            log.warn("[WorkspaceJanitor] 列会话文件夹失败 {}: {}", root, e.getMessage());
            return List.of();
        }
    }

    private static boolean isSessionEntry(WorkspaceTree.Entry e) {
        return e.link() || e.attrs().isDirectory();
    }

    /** 第三层上的那一项拆成 [租户, 用户, 会话]；不是第三层的回 null */
    private static String[] names(Path root, Path path) {
        Path rel = root.relativize(path);
        if (rel.getNameCount() != SESSION_DEPTH) {
            return null;
        }
        return new String[] {
            rel.getName(0).toString(), rel.getName(1).toString(), rel.getName(2).toString()};
    }

    /** 是第三层上的会话项、用户那一段是数字（我们建的）、租户对得上 */
    private static boolean wanted(WorkspaceTree.Entry e, String[] names, String tenant) {
        if (names == null || !isSessionEntry(e)) {
            return false;
        }
        if (tenant != null && !tenant.equals(names[0])) {
            return false;
        }
        try {
            Long.parseLong(names[1]);
            return true;
        } catch (NumberFormatException x) {
            return false;    // 不是我们建的目录，不碰
        }
    }

    private static String key(String[] names) {
        return names[0] + "/" + names[1] + "/" + names[2];
    }

    /**
     * 工作区根下某个目录的真实路径；根（或它在工作区里的上级）要是被换成了链接，回 null——
     * 清理不顺着链接去删别处的东西。工作区根本身还没建出来也回 null。
     */
    private Path realOrNothing(Path dir) {
        try {
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            Path real = dir.toRealPath();
            Path expected = base.toRealPath().resolve(base.relativize(dir));
            return real.equals(expected) ? real : null;
        } catch (IOException e) {
            log.debug("[WorkspaceJanitor] 读目录真实路径失败 {}: {}", dir, e.getMessage());
            return null;
        }
    }

    /** 最近一次「访问」的时间：根目录自己的、和树里所有普通文件的修改时间里最新的那个（见类注释）；不存在回 0 */
    private static long newestOf(Path root) throws IOException {
        long newest = 0L;
        List<WorkspaceTree.Entry> entries = WorkspaceTree.walk(root, Integer.MAX_VALUE);
        for (int i = 0; i < entries.size(); i++) {
            WorkspaceTree.Entry e = entries.get(i);
            if (i == 0 || e.file()) {
                newest = Math.max(newest, e.mtime());
            }
        }
        return newest;
    }

    /** 这棵树里普通文件一共多少字节；目录已经不在了回 0 */
    private static long bytesOf(Path dir) {
        try {
            return Files.exists(dir, LinkOption.NOFOLLOW_LINKS)
                ? WorkspaceTree.sumBytes(WorkspaceTree.walk(dir, Integer.MAX_VALUE)) : 0L;
        } catch (IOException e) {
            log.debug("[WorkspaceJanitor] 统计失败 {}: {}", dir, e.getMessage());
            return 0L;
        }
    }

    private static long mtimeOf(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return 0L;
        }
        return Files.readAttributes(dir, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
            .lastModifiedTime().toMillis();
    }

    /** 把根目录的修改时间拨回去（删到一半失败时用）；拨不回去只记日志 */
    private static void restoreMtime(Path dir, long stamp) {
        if (stamp <= 0 || !Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            // 不跟链接
            Files.getFileAttributeView(dir, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                .setTimes(FileTime.fromMillis(stamp), null, null);
        } catch (IOException e) {
            log.warn("[WorkspaceJanitor] 修改时间拨不回去，这个会话要再等 30 天才会被清: {}: {}", dir, e.getMessage());
        }
    }

    /** 删掉一项（文件或空目录）。单独成方法是为了让测试能在这里注入「删不掉」 */
    protected void deleteEntry(Path entry) throws IOException {
        Files.deleteIfExists(entry);
    }

    /**
     * 一个会话（文件目录 ＋ 留底目录）。
     * {@code hasSession=false} 表示列清单时会话文件夹已经没了、只剩留底目录——这时 {@code sessionDir}
     * 只是个拼出来的路径，拿来判断「现在有没有」，{@code backupDir} 才是它的落脚处。
     */
    private record SessionRef(String tenant, Long user, String thread, Path sessionDir, Path backupDir,
                              boolean hasSession) {

        /** 日志里指代这个会话的路径 */
        Path home() {
            return hasSession ? sessionDir : backupDir;
        }
    }
}
