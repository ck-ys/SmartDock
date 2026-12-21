package com.smartdock.assistant.engine.workspace;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    /** 回收站保留天数（会话文件整理 Q1，2026-12-17）：与 {@link WorkspaceStore#TRASH_RETENTION_DAYS} 同口径 */
    public static final int TRASH_RETENTION_DAYS = WorkspaceStore.TRASH_RETENTION_DAYS;
    private static final ZoneId TRASH_ZONE = WorkspaceStore.TRASH_ZONE;
    /** 跑脚本的小房间（{@code tmp/exec-*}）和全文输出暂存（{@code tmp/output-*}）这么久没人动过就清：
     *  一趟脚本最长 4 小时，5 小时没动的不可能还在用 */
    public static final long SCRIPT_ROOM_IDLE_MILLIS = 5L * 60 * 60 * 1000;
    /** s/<租户>/<用户>/<会话>：会话文件夹在 s 树里的深度 */
    private static final int SESSION_DEPTH = 3;
    /** 小房间与全文输出暂存的目录名开头（{@code RuntimeExecTool} 建的）；tmp 下别的东西不归这里管 */
    private static final List<String> SCRIPT_ROOM_PREFIXES = List.of("exec-", "output-");

    private final Path base;
    private final WorkspaceTrashLedger trashLedger;
    /**
     * 项目共享工作区的保护键集合（项目工作区批次，2026-12-20，Q6 / P0-1）：
     * {@code <safeSegment(tenant)>/<userId>/<safeSegment(workspaceKey)>}，与盘上目录名逐段对齐。
     * 不在里面的会话目录才按 30 天没访问清掉；项目行还在而共享目录被清 = 直接丢文件。
     */
    private final Set<String> protectedKeys;
    /** 锁内实时保护复查（收口回修）：快照没命中时再问一次真源；null = 不做 */
    private final LiveProtection liveProtection;

    /**
     * 项目工作区保护项：只带三列（租户 / 用户 / 工作区键），由保留期任务每轮从
     * {@code assistant_folder}（{@code del_flag='0'}，含归档）加载后传进来。
     * 构造时统一做 {@link WorkspacePaths#safeSegment(String)} 对齐盘上目录名（不能拿原始 key 直接比）。
     */
    public record ProtectedWorkspace(String tenantId, Long userId, String workspaceKey) {
    }

    /**
     * 锁内实时保护复查（收口回修）：轮初快照之后才建的项目行不在快照里，会话锁内再向真源问一次，
     * 命中即跳过（不删）。实现方读不到真源时应返回 {@code true}（按受保护处理，fail-closed）。
     */
    @FunctionalInterface
    public interface LiveProtection {
        /**
         * @param tenantId          租户号（盘上目录名）
         * @param userId            用户 id
         * @param diskWorkspaceName 盘上第三段目录名（已经过 {@link WorkspacePaths#safeSegment(String)}）
         */
        boolean isProtected(String tenantId, Long userId, String diskWorkspaceName);
    }

    public WorkspaceJanitor(Path base) {
        this(base, null, null);
    }

    /**
     * @param trashLedger 回收站台账（会话文件整理 Q1）：non-null 时 {@link #sweepExpired(int)} 顺带清一批
     *                    过期回收站；null（旧调用 / 无 DB 的纯盘测试）时跳过回收站清理
     */
    public WorkspaceJanitor(Path base, WorkspaceTrashLedger trashLedger) {
        this(base, trashLedger, null);
    }

    /**
     * 带项目保护清单的构造（30 天保留期保护，Q6 / P0-1）。
     *
     * <p>保护判定在 {@link WorkspaceStore#underSessionDirLock} 锁内复核：从列目录到拿到锁之间，
     * 目录可能刚被项目任务认领或被写入，锁内再判一次才不会被 30 天清理误删。
     * {@code protectedWorkspaces == null / 空} 视为「无保护」——读取保护清单失败的 fail-closed
     * 由调用方（{@code WorkspaceRetentionJob}）负责：失败时整个跳过 {@code sweepExpired}。</p>
     */
    public WorkspaceJanitor(Path base, WorkspaceTrashLedger trashLedger,
                            Collection<ProtectedWorkspace> protectedWorkspaces) {
        this(base, trashLedger, protectedWorkspaces, null);
    }

    /**
     * 带项目保护清单 + 锁内实时复查的构造（30 天保留期保护，Q6 / P0-1；收口回修）。
     *
     * <p>保护判定在 {@link WorkspaceStore#underSessionDirLock} 锁内复核：从列目录到拿到锁之间，
     * 目录可能刚被项目任务认领或被写入，锁内再判一次才不会被 30 天清理误删。
     * 快照（{@code protectedWorkspaces}）挡常规情况；{@code liveProtection} 对「快照没命中」的候选
     * 再向真源复查一次，挡住快照加载之后才建的项目行（旧目录被认领 / 旧任务补挂）。
     * {@code protectedWorkspaces == null / 空} 视为「无保护」——读取保护清单失败的 fail-closed
     * 由调用方（{@code WorkspaceRetentionJob}）负责：失败时整个跳过 {@code sweepExpired}。</p>
     */
    public WorkspaceJanitor(Path base, WorkspaceTrashLedger trashLedger,
                            Collection<ProtectedWorkspace> protectedWorkspaces,
                            LiveProtection liveProtection) {
        this.base = base.toAbsolutePath().normalize();
        this.trashLedger = trashLedger;
        this.liveProtection = liveProtection;
        Set<String> keys = new HashSet<>();
        if (protectedWorkspaces != null) {
            for (ProtectedWorkspace p : protectedWorkspaces) {
                if (p == null || p.tenantId() == null || p.workspaceKey() == null) {
                    continue;
                }
                keys.add(WorkspacePaths.safeSegment(p.tenantId()) + "/"
                    + (p.userId() == null ? 0L : p.userId()) + "/"
                    + WorkspacePaths.safeSegment(p.workspaceKey()));
            }
        }
        this.protectedKeys = Set.copyOf(keys);
    }

    /**
     * 删掉一批到期的会话（连同留底），顺带清掉放久了的脚本小房间。
     *
     * <p>受保护的项目共享工作区目录（含其 {@code backup} 与孤儿 {@code backup}）不参与过期清理。</p>
     *
     * @param batch 这一批最多删几个
     * @return 实际删掉的会话数（不足 batch 个 = 已经清完；删到一半失败的不算）。小房间 / 保护跳过不计入这个数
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
                Boolean gone = WorkspaceStore.underSessionDirLock(ref.tenant(), ref.user(), ref.thread(), () -> {
                    // 锁内再判一次：项目行还在（含归档）的共享工作区不能被 30 天清理删掉（Q6 / P0-1）
                    if (isProtected(ref)) {
                        return false;
                    }
                    // 轮初快照之后才建的项目行（旧目录被认领 / 旧任务补挂）：锁内实时复查，命中同样跳过
                    if (liveProtected(ref)) {
                        return false;
                    }
                    return expireIfIdle(ref);
                });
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
        if (trashLedger != null) {
            sweepExpiredTrash(limit);
        }
        return deleted;
    }

    /** 盘上目录名对齐后的保护判定：租户 / 用户 / 工作区目录名逐段相等才算命中（P0-1） */
    private boolean isProtected(SessionRef ref) {
        return !protectedKeys.isEmpty() && protectedKeys.contains(ref.key());
    }

    /** 锁内实时复查（收口回修）：没注入复查器按不保护处理；命中即按受保护跳过 */
    private boolean liveProtected(SessionRef ref) {
        return liveProtection != null && liveProtection.isProtected(ref.tenant(), ref.user(), ref.thread());
    }

    /**
     * 清掉一批已过期的回收站条目（会话文件整理 Q1，2026-12-17）：按台账 {@code expires_at <= now}
     * （GMT+8 墙上时间）判过期，物理目录在 {@code trash/<租户>/<用户>/<会话>/<trashKey>}。
     *
     * <p>每个会话在 {@link WorkspaceStore#underSessionLock} 里判过期再删，与该会话的删除 / 恢复互斥；
     * 幂等：目录已经不在也照样删台账行；台账删失败下次重试；物理目录删到一半失败也保留台账下次重试。
     * 目录链被换成链接的不删（不顺着链接删别处的东西）。</p>
     *
     * @param batch 这一批最多清几条（&lt;=0 按 1 算）
     * @return 实际清掉的条数（不足 batch 个 = 已经清完）
     */
    public int sweepExpiredTrash(int batch) {
        if (trashLedger == null) {
            return 0;
        }
        int limit = batch <= 0 ? 1 : batch;
        LocalDateTime now = LocalDateTime.now(TRASH_ZONE);
        List<WorkspaceTrashRecord> expired;
        try {
            expired = trashLedger.listExpired(now, limit);
        } catch (RuntimeException e) {
            log.warn("[WorkspaceJanitor] 列过期回收站台账失败: {}", e.toString());
            return 0;
        }
        if (expired == null || expired.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        for (WorkspaceTrashRecord r : expired) {
            if (r == null) {
                continue;
            }
            try {
                Boolean gone = WorkspaceStore.underSessionLock(r.tenantId(), r.userId(), r.threadId(),
                    () -> purgeTrashIfExpired(r, now));
                if (Boolean.TRUE.equals(gone)) {
                    deleted++;
                    log.info("[WorkspaceJanitor] 清掉过期回收站条目: trash/{}/{}/{}/{}",
                        WorkspacePaths.safeSegment(r.tenantId()), r.userId() == null ? 0L : r.userId(),
                        WorkspacePaths.safeSegment(r.threadId()), WorkspacePaths.safeSegment(r.trashKey()));
                }
            } catch (IOException | RuntimeException e) {
                log.warn("[WorkspaceJanitor] 回收站条目清理失败（下次重试）key={}: {}", r.trashKey(), e.toString());
            }
        }
        return deleted;
    }

    /** 锁内跑：再判一次过期，删物理目录 → 删台账行（幂等） */
    private boolean purgeTrashIfExpired(WorkspaceTrashRecord r, LocalDateTime now) throws IOException {
        if (r.expiresAt() == null || r.expiresAt().isAfter(now)) {
            return false;
        }
        Path itemDir = WorkspacePaths.trashItemDir(base, r.tenantId(), r.userId(), r.threadId(), r.trashKey()).normalize();
        if (!itemDir.startsWith(base)) {
            return false;
        }
        if (Files.exists(itemDir, LinkOption.NOFOLLOW_LINKS)) {
            Path real = realOrNothing(itemDir);
            if (real == null) {
                // 目录链被换成链接（或已经不是目录）：不顺着删别处的东西，台账留着下次再判
                log.warn("[WorkspaceJanitor] 回收站条目目录是链接或读不出，跳过清理 key={}", r.trashKey());
                return false;
            }
            WorkspaceTree.deleteRecursively(real, this::deleteEntry);
        }
        try {
            if (r.id() != null) {
                trashLedger.deleteById(r.id());
            } else {
                trashLedger.delete(r.tenantId(), r.userId(), r.threadId(), r.trashKey());
            }
        } catch (RuntimeException e) {
            log.warn("[WorkspaceJanitor] 回收站台账删不掉（下次重试）key={}: {}", r.trashKey(), e.toString());
            return false;
        }
        return true;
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

    /**
     * 草稿会话是否有盘上文件（Q13）：会话文件夹或留底目录里只要还有普通文件就算有；
     * 路径链接/不存在按无文件处理（清理沿 WorkspaceTree 的同套防越界）。
     *
     * @param workspaceKey 工作区目录键（语义已改 workspaceKey，项目工作区批次；对 {@code folder_id IS NULL}
     *                     的普通草稿 {@code workspaceKey == threadId}，调用方传 threadId 行为不变）
     */
    public boolean sessionHasFiles(String tenantId, Long userId, String workspaceKey) {
        Path session = WorkspacePaths.sessionDir(base, tenantId, userId, workspaceKey);
        Path backup = WorkspacePaths.backupDir(base, tenantId, userId, workspaceKey);
        return hasAnyFile(session) || hasAnyFile(backup);
    }

    private boolean hasAnyFile(Path dir) {
        Path real = realOrNothing(dir);
        if (real == null) {
            return false;
        }
        try {
            for (WorkspaceTree.Entry e : WorkspaceTree.walk(real, Integer.MAX_VALUE)) {
                if (e.file()) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            return true; // 读不出来时按「有文件」保守处理，不误删
        }
    }

    /**
     * 删除草稿会话的盘上目录（会话 + 留底 + 回收站）；只在确认无文件后调用。
     * 参数语义为工作区目录键（workspaceKey）；普通草稿等于 threadId。
     *
     * @return 三个根里是否至少删掉一个真实存在的目录层根（都不存在或全部删除失败为 false）
     */
    public boolean deleteDraftSessionDirs(String tenantId, Long userId, String workspaceKey) {
        Path session = WorkspacePaths.sessionDir(base, tenantId, userId, workspaceKey);
        Path backup = WorkspacePaths.backupDir(base, tenantId, userId, workspaceKey);
        Path trash = WorkspacePaths.trashDir(base, tenantId, userId, workspaceKey);
        boolean deleted = false;
        boolean trashCleared = true;
        for (Path raw : List.of(session, backup, trash)) {
            Path real = realOrNothing(raw);
            if (real == null) {
                continue;
            }
            try {
                WorkspaceTree.deleteRecursively(real, this::deleteEntry);
                deleted = true;
            } catch (IOException e) {
                if (raw.equals(trash)) {
                    trashCleared = false;
                }
                log.warn("[WorkspaceJanitor] 草稿会话目录删除失败 {}: {}", real, e.getMessage());
            }
        }
        if (trashLedger != null && trashCleared) {
            try {
                trashLedger.deleteBySession(tenantId, userId, workspaceKey);
            } catch (RuntimeException e) {
                log.warn("[WorkspaceJanitor] 草稿会话回收站台账删除失败 tenant={} user={} key={}: {}",
                    tenantId, userId, workspaceKey, e.toString());
            }
        }
        return deleted;
    }

    /**
     * 个人数据清除（Q20-1）：删该用户全部会话文件夹、留底目录与回收站目录；回收站目录清成功时一并删
     * 回收站台账行（删失败或台账删除异常时保留台账行，交过期清理 / 下次重试）。
     * 返回遍历到的普通文件数（包含回收站物理文件与隐藏元数据 sidecar；某根删除失败时其中已计数文件不回减）。
     * 不走链接、不出工作区根；根不存在返回 0。
     */
    public int purgeUserFiles(String tenantId, Long userId) {
        int files = 0;
        boolean trashCleared = true;
        for (Path rootRaw : List.of(WorkspacePaths.userRoot(base, tenantId, userId),
                WorkspacePaths.userBackupRoot(base, tenantId, userId),
                WorkspacePaths.userTrashRoot(base, tenantId, userId))) {
            Path real = realOrNothing(rootRaw);
            if (real == null) {
                continue;
            }
            try {
                List<WorkspaceTree.Entry> entries = WorkspaceTree.walk(real, Integer.MAX_VALUE);
                for (WorkspaceTree.Entry e : entries) {
                    if (e.file()) {
                        files++;
                    }
                }
                WorkspaceTree.deleteRecursively(real, this::deleteEntry);
            } catch (IOException e) {
                if (rootRaw.equals(WorkspacePaths.userTrashRoot(base, tenantId, userId))) {
                    trashCleared = false;
                }
                log.warn("[WorkspaceJanitor] 个人工作区目录删除失败 {}: {}", real, e.getMessage());
            }
        }
        if (trashLedger != null && trashCleared) {
            try {
                trashLedger.deleteByUser(tenantId, userId);
            } catch (RuntimeException e) {
                log.warn("[WorkspaceJanitor] 个人数据清除回收站台账失败 tenant={} user={}: {}",
                    tenantId, userId, e.toString());
            }
        }
        return files;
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

        /** 保护判定用的盘上键：与 {@link ProtectedWorkspace} 构造时拼的键同口径 */
        String key() {
            return tenant + "/" + user + "/" + thread;
        }
    }
}
