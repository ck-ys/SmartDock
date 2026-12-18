package com.smartdock.assistant.engine.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 会话文件夹的目录清单与「谁建的」记录（运行环境与文档工具链板 R6-1，2026-12-08）。
 *
 * <p>「谁建的」只记一类事：{@code write_file} / {@code edit_file} 自动建父目录时，把建出来的
 * <b>每一层</b>追加进 {@code .fp-meta/dirs.json}（{@code {"path":"scripts","by":"assistant","at":"..毫秒.."}}）。
 * <b>用户上传不建目录</b>（上传口只收文件名，本来就没有目录段）；已有的目录不覆盖记录。
 * 记录文件在会话文件夹里跟着一起清理；损坏时按「都是用户建的」处理，不抛错、不挡写——
 * 下一次写入顺手重建。</p>
 *
 * <p>上限（代码写死，不靠审批）：目录最多 <b>2 层</b>、每会话最多 <b>20 个</b>；超了
 * {@code write_file} 回 UNSUPPORTED（HTTP 422，{@link #DIR_LIMIT_MESSAGE}）。可见目录数
 * 不含系统目录（{@code large_tool_results}）与点开头的目录（{@code .fp-meta} / 隐藏目录）。</p>
 */
@Slf4j
public final class WorkspaceDirs {

    /** 每会话最多多少个（可见）目录 */
    public static final int MAX_DIR_COUNT = 20;
    /** 目录最多几层（scripts=1 层、scripts/sub=2 层；第 3 层拒） */
    public static final int MAX_DIR_DEPTH = 2;
    /** 记录所在目录（点开头：list()/dirs() 本来就跳过，助手也写不进点开头的名字） */
    public static final String META_DIR = ".fp-meta";
    public static final String META_FILE = "dirs.json";
    /** 超上限的话（工具原样带给模型）：说清上限 ＋ 给下一步 */
    public static final String DIR_LIMIT_MESSAGE =
        "本会话最多 20 个文件夹、最深 2 层——换个别处放，或者把没用的空文件夹删掉";

    /** 目录清单一行：{@code createdAt} 是毫秒字符串（助手建的取记录；用户建的取目录修改时间） */
    public record DirInfo(String path, int files, int dirs, boolean createdByAssistant, String createdAt) {
    }

    /** 记录文件里的一条（形状照规格原文） */
    public record MetaEntry(String path, String by, String at) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private WorkspaceDirs() {
    }

    /**
     * 读记录。文件不在 / 损坏 / 条目不合法一律退回空表（= 都按用户建的算）——
     * 只影响「刚由助手新建」徽章，不影响任何写读。
     */
    static List<MetaEntry> readMeta(Path realSession) {
        Path marker = realSession.resolve(META_DIR).resolve(META_FILE);
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try {
            MetaEntry[] entries = JSON.readValue(marker.toFile(), MetaEntry[].class);
            List<MetaEntry> out = new ArrayList<>();
            if (entries != null) {
                for (MetaEntry e : entries) {
                    if (e != null && e.path() != null && !e.path().isBlank()) {
                        out.add(e);
                    }
                }
            }
            return out;
        } catch (IOException | RuntimeException e) {
            log.warn("[WorkspaceDirs] 目录记录读不出来，按「都是用户建的」处理: {}", e.toString());
            return List.of();
        }
    }

    /**
     * 追加记录（已有的目录不覆盖）。先写临时文件再原子换上位，记录不会出现半份；
     * 调用方已确认这些目录确实因这次写入新建成功。
     */
    static void recordCreated(Path realSession, List<String> paths) throws IOException {
        if (paths == null || paths.isEmpty()) {
            return;
        }
        List<MetaEntry> merged = new ArrayList<>(readMeta(realSession));
        Set<String> known = new HashSet<>();
        for (MetaEntry m : merged) {
            known.add(m.path());
        }
        boolean changed = false;
        for (String p : paths) {
            if (p == null || p.isBlank() || known.contains(p)) {
                continue;
            }
            merged.add(new MetaEntry(p, "assistant", String.valueOf(System.currentTimeMillis())));
            changed = true;
        }
        if (!changed) {
            return;
        }
        writeMeta(realSession, merged);
    }

    /**
     * 目录被改名 / 移动后把记录里的路径前缀一起改掉（会话文件整理 Q1，2026-12-17）：不跟着改的话
     * 「刚由助手新建」徽章会落到一个不存在的路径上，新路径反而显示成用户建的。只改记录里的字符串，
     * 不创建目录、不碰盘；记录为空或没有命中的条目时什么都不写。
     */
    static void rewritePrefix(Path realSession, String oldPrefix, String newPrefix) throws IOException {
        if (realSession == null || oldPrefix == null || oldPrefix.isEmpty()
            || newPrefix == null || newPrefix.isEmpty() || oldPrefix.equals(newPrefix)) {
            return;
        }
        List<MetaEntry> current = readMeta(realSession);
        if (current.isEmpty()) {
            return;
        }
        List<MetaEntry> out = new ArrayList<>(current.size());
        boolean changed = false;
        for (MetaEntry m : current) {
            String p = m.path();
            if (p.equals(oldPrefix) || p.startsWith(oldPrefix + "/")) {
                out.add(new MetaEntry(newPrefix + p.substring(oldPrefix.length()), m.by(), m.at()));
                changed = true;
            } else {
                out.add(m);
            }
        }
        if (changed) {
            writeMeta(realSession, out);
        }
    }

    /** 记录整体原子换上位（临时文件 → move，盘上不会出现半份记录） */
    private static void writeMeta(Path realSession, List<MetaEntry> entries) throws IOException {
        Path dir = realSession.resolve(META_DIR);
        WorkspaceStore.createInsideBase(realSession, dir);
        Path tmp = Files.createTempFile(dir, ".writing-", ".tmp");
        try {
            JSON.writeValue(tmp.toFile(), entries);
            Path target = dir.resolve(META_FILE);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * 会话文件夹里「可见」目录数（上限计数口径）：不算系统目录、点开头目录、链接。
     * 会话文件夹还不存在算 0。
     */
    static int countVisible(Path realSession) throws IOException {
        if (realSession == null || !Files.isDirectory(realSession, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        int n = 0;
        for (WorkspaceTree.Entry e : WorkspaceTree.walk(realSession, Integer.MAX_VALUE)) {
            if (e.path().equals(realSession) || e.link() || !e.attrs().isDirectory()) {
                continue;
            }
            String rel = realSession.relativize(e.path()).toString().replace('\\', '/');
            if (isHiddenOrReserved(rel)) {
                continue;
            }
            n++;
        }
        return n;
    }

    /** 系统目录与点开头目录（含其下所有层级）——清单不列、计数不算 */
    static boolean isHiddenOrReserved(String rel) {
        return rel.startsWith(".") || rel.equals(WorkspacePaths.RESERVED_DIR)
            || rel.startsWith(WorkspacePaths.RESERVED_DIR + "/");
    }

    /** 记录里出现过的路径（去重保序，dirs() 判「谁建的」用） */
    static Set<String> recordedPaths(Path realSession) {
        Set<String> out = new LinkedHashSet<>();
        for (MetaEntry m : readMeta(realSession)) {
            out.add(m.path());
        }
        return out;
    }
}
