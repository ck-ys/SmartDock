package com.smartdock.assistant.engine.tools;

import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.filesystem.AbstractFilesystem;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.filesystem.model.EditResult;
import io.agentscope.harness.agent.filesystem.model.FileDownloadResponse;
import io.agentscope.harness.agent.filesystem.model.FileInfo;
import io.agentscope.harness.agent.filesystem.model.FileUploadResponse;
import io.agentscope.harness.agent.filesystem.model.GlobResult;
import io.agentscope.harness.agent.filesystem.model.GrepMatch;
import io.agentscope.harness.agent.filesystem.model.GrepResult;
import io.agentscope.harness.agent.filesystem.model.LsResult;
import io.agentscope.harness.agent.filesystem.model.ReadResult;
import io.agentscope.harness.agent.filesystem.model.WriteResult;
import io.agentscope.harness.agent.filesystem.util.FilesystemUtils;
import io.agentscope.harness.agent.workspace.LocalFsMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 会话文件夹上的只读文件系统（写文件总板 v1.2 Q3-2，2026-12-06）：官方 {@code FilesystemTool} 底下那一层。
 *
 * <p>读文件 / 搜内容 / 找文件三件换成官方实现之后，模型给的路径由官方 {@link LocalFilesystem} 解析。
 * 官方在「沙箱模式」下只做字面校验（拼出来还在根目录下就算过），<b>不解析链接</b>——会话文件夹里要是被
 * 塞了符号链接 / 目录联接，顺着读就出去了。所以这里在官方实现外面再包一层：</p>
 * <ol>
 *   <li>字面校验：只收相对路径，拒绝对路径与 {@code ..}；</li>
 *   <li>真实路径校验（交给 {@link WorkspaceStore}，与写三件同一套）：会话文件夹自己被换成链接 → 拒；
 *       目标是链接 → 拒；链接指到外面 → 拒；</li>
 *   <li>会话锁：和这个会话的写入、清理取同一把锁（多审二轮第 3 席 S3-3 / 第 4 席 P2-2）；</li>
 *   <li>搜内容 / 找文件的结果逐条再核一遍路径——官方的遍历可能读到链接指向的文件，核不过的那条不吐出去；</li>
 *   <li>搜内容不搜文档（Excel / Word / PPT / PDF …的内部字节不是文本，读文档走 doc_toolbox），
 *       一条命中行太长时只回命中处前后各一段（{@link #windowed}）；</li>
 * </ol>
 *
 * <p>只读：写 / 改 / 删 / 搬 / 传 / 取一律不支持。每次读都算「访问」会话文件夹（把目录时间拨到现在，
 * 30 天清理才不会把它清掉）。</p>
 *
 * <p><b>底下有两条路，行为不完全一样</b>（2026-12-06 读 pinned 版 sources 实测）：官方 {@code grep} 先找机器上有没有
 * ripgrep，有就起一个 {@code rg} 进程搜，没有才退回纯 Java 搜索。本仓的后端镜像没装 ripgrep（走纯 Java）；
 * 开发机上可能装了（走 rg，此时行里一有英文双引号就被截断——官方解析 rg 输出不处理转义，上游缺陷）。
 * 所以搜内容的测试要在两条路上各跑一遍（测试启动器的 {@code -NoRipgrep} 开关）。</p>
 */
final class SessionFilesystem implements AbstractFilesystem {

    /** 搜内容时单个文件超过这个大小就跳过（与官方默认一致） */
    private static final int MAX_SEARCH_FILE_MB = 10;
    /** 一条命中行太长时，命中处前后各留这么多字符（见 {@link #windowed}） */
    private static final int MATCH_WINDOW_CHARS = 120;
    /** 一条命中行不超过这个长度就原样回 */
    private static final int MATCH_KEEP_AS_IS = 2 * MATCH_WINDOW_CHARS + 200;
    private static final String READ_ONLY = "只读：这里只能读会话文件夹，不能写";
    private static final String BINARY_HINT =
        " 是二进制文档（Excel / Word / PPT / PDF 这类），read_file 只读文本。"
            + "要看它的内容请用 doc_toolbox（看结构 / 摘要点），不要反复读它。";

    private final WorkspaceStore store;
    /** 读成功之后回调文件此刻的版本号（先读后改的账本用；可空） */
    private final Consumer<WorkspaceStore.FileStamp> onRead;

    SessionFilesystem(WorkspaceStore store) {
        this(store, null);
    }

    SessionFilesystem(WorkspaceStore store, Consumer<WorkspaceStore.FileStamp> onRead) {
        this.store = store;
        this.onRead = onRead;
    }

    // ---------------------------------------------------------------- 读

    @Override
    public ReadResult read(RuntimeContext rc, String path, int offset, int limit) {
        return store.readLocked(() -> {
            Target at = resolve(path);
            if (at.failure() != null) {
                return ReadResult.fail(at.failure());
            }
            if (!at.exists()) {
                return ReadResult.fail("读取失败：文件不存在或不可读（" + at.raw() + "）");
            }
            if (!at.isFile()) {
                return ReadResult.fail("读取失败：不是文件（" + at.raw() + "）");
            }
            if (isDocument(at.rel())) {
                return ReadResult.fail("读取失败：" + at.raw() + BINARY_HINT);
            }
            ReadResult result = fs(at.realSession()).read(rc, at.rel(), offset, limit);
            if (result.isSuccess()) {
                store.touchExisting();
                if (onRead != null) {
                    // 在同一把会话锁里取版本号：记下的就是模型这次读到的那一版
                    WorkspaceStore.FileStamp stamp = WorkspaceStore.stampOf(at.rel(), at.target());
                    if (stamp != null) {
                        onRead.accept(stamp);
                    }
                }
            }
            return result;
        });
    }

    // ---------------------------------------------------------------- 搜内容 / 找文件

    @Override
    public GrepResult grep(RuntimeContext rc, String pattern, String path, String glob) {
        return store.readLocked(() -> {
            Target at = resolve(base(path));
            if (at.failure() != null || !at.exists()) {
                return GrepResult.success(List.of());
            }
            GrepResult result;
            try {
                result = fs(at.realSession()).grep(rc, pattern, at.rel(), glob);
            } catch (RuntimeException e) {
                // 官方实现遇到非法的过滤表达式会直接抛；对模型按「没搜到」回，不炸会话
                return GrepResult.success(List.of());
            }
            if (!result.isSuccess() || result.matches() == null) {
                return result;
            }
            // 起始路径是一个文件时只搜这个文件。官方的纯 Java 搜索在这里搜的是它所在的整个目录
            // （LocalFilesystem.javaSearch：起始路径不是目录就把上级目录当根），走 ripgrep 那条路才只搜这个文件
            // ——两条路结果不一样，这里按工具说明的口径收口（2026-12-06 两条路各跑一遍时实测）
            boolean singleFile = at.isFile();
            List<GrepMatch> kept = new ArrayList<>();
            for (GrepMatch match : result.matches()) {
                Target hit = insideTarget(match.path());
                // 文档（Excel / Word / PPT / PDF …）的内部字节不当文本搜：命中的那一「行」是文件的内部数据，
                // 吐给模型是乱码，还会把别的命中挤出那份封顶的输出。读文档走 doc_toolbox。
                // 后缀表和 read_file 用的是同一张（官方的）
                if (hit == null || isDocument(hit.rel()) || (singleFile && !hit.rel().equals(at.rel()))) {
                    continue;
                }
                kept.add(windowed(match, pattern));
            }
            store.touchExisting();
            return GrepResult.success(kept);
        });
    }

    @Override
    public GlobResult glob(RuntimeContext rc, String pattern, String path) {
        return store.readLocked(() -> {
            Target at = resolve(base(path));
            if (at.failure() != null || !at.exists()) {
                return GlobResult.success(List.of());
            }
            GlobResult result;
            try {
                result = fs(at.realSession()).glob(rc, pattern, at.rel());
            } catch (RuntimeException e) {
                return GlobResult.success(List.of());
            }
            if (!result.isSuccess() || result.matches() == null) {
                return result;
            }
            List<FileInfo> kept = new ArrayList<>();
            for (FileInfo file : result.matches()) {
                if (inside(file.path())) {
                    kept.add(file);
                }
            }
            store.touchExisting();
            return GlobResult.success(kept);
        });
    }

    @Override
    public LsResult ls(RuntimeContext rc, String path) {
        return store.readLocked(() -> {
            Target at = resolve(base(path));
            if (at.failure() != null) {
                return LsResult.fail(at.failure());
            }
            if (!at.exists()) {
                return LsResult.fail("目录不存在（" + at.raw() + "）");
            }
            return fs(at.realSession()).ls(rc, at.rel());
        });
    }

    @Override
    public boolean exists(RuntimeContext rc, String path) {
        return store.readLocked(() -> {
            Target at = resolve(base(path));
            return at.failure() == null && at.exists();
        });
    }

    // ---------------------------------------------------------------- 不支持的写操作

    @Override
    public WriteResult write(RuntimeContext rc, String filePath, String content) {
        return WriteResult.fail(READ_ONLY);
    }

    @Override
    public EditResult edit(RuntimeContext rc, String filePath, String oldString, String newString, boolean replaceAll) {
        return EditResult.fail(READ_ONLY);
    }

    @Override
    public WriteResult delete(RuntimeContext rc, String path) {
        return WriteResult.fail(READ_ONLY);
    }

    @Override
    public WriteResult move(RuntimeContext rc, String fromPath, String toPath) {
        return WriteResult.fail(READ_ONLY);
    }

    @Override
    public List<FileUploadResponse> uploadFiles(RuntimeContext rc, List<Map.Entry<String, byte[]>> files) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    @Override
    public List<FileDownloadResponse> downloadFiles(RuntimeContext rc, List<String> paths) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 一个模型给的路径在会话文件夹里的落点；{@code failure} 非空 = 字面校验没过。
     * {@code target} 是它在盘上的真实位置（文件存在时才有，记版本号用）。
     */
    private record Target(String raw, String rel, boolean exists, boolean isFile, String failure, Path realSession,
                          Path target) {
        static Target failed(String raw, String failure) {
            return new Target(raw, raw, false, false, failure, null, null);
        }
    }

    /** 官方实现：锚定在「真实的」会话文件夹上，沙箱模式（所有路径都钉在这个根下） */
    private static LocalFilesystem fs(Path realSession) {
        return new LocalFilesystem(realSession, LocalFsMode.SANDBOXED, null, MAX_SEARCH_FILE_MB, null);
    }

    private static String base(String path) {
        return path == null || path.isBlank() ? "." : path;
    }

    /**
     * 模型给的路径 → 会话文件夹里的落点。字面校验在这里做，真实路径校验交给
     * {@link WorkspaceStore#locateForToolRead}（不建任何目录）。
     */
    private Target resolve(String raw) {
        if (raw == null || raw.isBlank()) {
            return Target.failed(String.valueOf(raw), "读取失败：path 不能为空（用会话文件夹里的相对路径）");
        }
        String s = raw.trim().replace('\\', '/');
        if (s.startsWith("//") || s.matches("^[A-Za-z]:.*")) {
            // UNC 路径（\\server\share）与盘符路径：真正的本机绝对路径，一律拒
            return Target.failed(raw, "读取失败：只接受会话文件夹里的相对路径，不接受绝对路径");
        }
        // 官方实现是「沙箱模式」：以 / 开头的路径意思是「会话文件夹根下的 …」，搜内容 / 找文件回给模型的
        // 就是这种写法（/sub/ok.txt）。这里按同一口径收下——去掉开头的斜杠当相对路径用，照样钉在会话文件夹里
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        for (String segment : s.split("/", -1)) {
            if ("..".equals(segment)) {
                return Target.failed(raw, "读取失败：路径越出了本会话文件夹（不允许 .. 或符号链接逃逸）");
            }
            // 点开头的名字是系统自己的（原件登记簿、落盘中的临时文件）：不归模型读。单独的「.」是根目录本身，放行
            if (segment.startsWith(".") && segment.length() > 1) {
                return Target.failed(raw, "读取失败：不读点开头的名字（" + segment + " 是系统文件）");
            }
        }
        String rel = s.isEmpty() ? "." : s;
        try {
            WorkspaceStore.ToolTarget at = store.locateForToolRead(rel);
            if (at == null) {
                return new Target(raw, rel, false, false, null, null, null);
            }
            boolean exists = Files.exists(at.target(), LinkOption.NOFOLLOW_LINKS);
            boolean isFile = exists && Files.isRegularFile(at.target(), LinkOption.NOFOLLOW_LINKS);
            // 落点按盘上真实拼写交给官方实现（大小写不敏感的卷上，模型写 REPORT.md、盘上是 report.md 也能读）
            String realRel = exists ? at.realSession().relativize(at.target()).toString().replace('\\', '/') : rel;
            return new Target(raw, realRel.isEmpty() ? "." : realRel, exists, isFile, null, at.realSession(),
                exists ? at.target() : null);
        } catch (WorkspaceFileException e) {
            return Target.failed(raw, "读取失败：" + e.getMessage());
        } catch (IOException e) {
            return Target.failed(raw, "读取失败：路径不合法（" + raw + "）");
        }
    }

    /**
     * 搜内容 / 找文件的每一条结果再核一遍：落在会话文件夹里、是普通文件、且不是链接，才算数。
     * 官方回的路径是「/sub/ok.txt」这种写法，所以照模型给路径的同一套规则解析。
     */
    private boolean inside(String matchPath) {
        return insideTarget(matchPath) != null;
    }

    /** 同上，核得过就把它在会话文件夹里的落点交回来（比路径用），核不过返回 null。 */
    private Target insideTarget(String matchPath) {
        Target at = resolve(matchPath);
        return at.failure() == null && at.exists() && at.isFile() ? at : null;
    }

    /** 是不是文档（Excel / Word / PPT / PDF / 压缩包 / 图片 …）：按官方的后缀表判，读文件和搜内容用同一张表 */
    private static boolean isDocument(String path) {
        return "binary".equals(FilesystemUtils.getFileType(path));
    }

    /**
     * 一条命中行太长时只留命中处前后各一段。官方把整份输出封在 16000 个字符内，可它的封法是「放不下就停」——
     * 第一条命中行自己就超过这个数时，回给模型的是「显示 0 条」，一条都拿不到，还被引导去缩小范围（2026-12-06 实测）。
     * 搜的是字面文本不是正则，所以按字面找命中处就行。
     */
    private static GrepMatch windowed(GrepMatch match, String pattern) {
        String text = match.text();
        if (text == null || text.length() <= MATCH_KEEP_AS_IS) {
            return match;
        }
        int hit = pattern == null ? 0 : Math.max(0, text.indexOf(pattern));
        int patternLength = pattern == null ? 0 : pattern.length();
        int from = Math.max(0, hit - MATCH_WINDOW_CHARS);
        int to = Math.min(text.length(), hit + patternLength + MATCH_WINDOW_CHARS);
        // 别把一个字符（代理对）从中间切开
        if (from > 0 && Character.isLowSurrogate(text.charAt(from))) {
            from--;
        }
        if (to < text.length() && Character.isHighSurrogate(text.charAt(to - 1))) {
            to--;
        }
        return new GrepMatch(match.path(), match.line(),
            (from > 0 ? "…" : "") + text.substring(from, to) + (to < text.length() ? "…" : ""));
    }
}
