package com.smartdock.assistant.engine.workspace;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 工作区目录树的遍历与删除（写文件拍板板 2026-12-04 多审回修，第 1 席 S1-05 / S1-09）。
 *
 * <p>为什么不用 {@link Files#walk}：Windows 的「目录联接」（junction）在 Java 里不算符号链接
 * （{@code isSymbolicLink()=false}、{@code isDirectory()=true}），{@code Files.walk} 会跟着走进去——
 * 清理时顺着联接删，删掉的就是工作区外面那个目录里的文件；统计时也会把外面的文件算进来，
 * 或者同一个文件被数两遍。本类按「真实路径和字面路径不一样就是链接」识别，链接只列一条、不进去。</p>
 *
 * <p>实测（本机 JDK 21 / NTFS，2026-12-04）：联接的 {@code toRealPath()} 得到的是它指向的目录，
 * 普通目录的 {@code toRealPath()} 等于自身；{@code Files.delete(联接)} 只删联接本身。</p>
 */
final class WorkspaceTree {

    private WorkspaceTree() {
    }

    /** 树里的一项；{@code link=true} 表示它是链接（符号链接 / 目录联接），只列出来、不进去 */
    record Entry(Path path, BasicFileAttributes attrs, boolean link) {

        boolean file() {
            return !link && attrs.isRegularFile();
        }

        long mtime() {
            return attrs.lastModifiedTime().toMillis();
        }
    }

    /** 删一项（文件或空目录）。单独成接口是为了让测试能在这里注入「删不掉」 */
    @FunctionalInterface
    interface EntryDeleter {
        void delete(Path entry) throws IOException;
    }

    private record Dir(Path path, int depth) {
    }

    /**
     * 先父后子地列出根和它下面的每一项，最多到 {@code maxDepth} 层（根下面第一层是 1）。
     * 根本身是第一项。
     */
    static List<Entry> walk(Path root, int maxDepth) throws IOException {
        List<Entry> out = new ArrayList<>();
        BasicFileAttributes rootAttrs = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        boolean rootIsLink = rootAttrs.isSymbolicLink() || (rootAttrs.isDirectory() && redirected(root));
        out.add(new Entry(root, rootAttrs, rootIsLink));
        if (!rootAttrs.isDirectory() || rootIsLink || maxDepth <= 0) {
            return out;
        }
        Deque<Dir> pending = new ArrayDeque<>();
        pending.push(new Dir(root, 0));
        while (!pending.isEmpty()) {
            Dir dir = pending.pop();
            try (DirectoryStream<Path> children = Files.newDirectoryStream(dir.path())) {
                for (Path child : children) {
                    BasicFileAttributes attrs;
                    try {
                        attrs = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    } catch (NoSuchFileException gone) {
                        continue;    // 别的会话正在写：临时文件刚被挪走，不算漏
                    } catch (AccessDeniedException deleting) {
                        // 刚才还列得到、现在连属性都读不了：这一项正被别的线程删（Windows 删到一半回「拒绝访问」）。
                        // 不是「盘上读不出来」，跳过——算配额翻到正在清理的会话时，写入不该跟着失败（S1-4）
                        continue;
                    }
                    boolean link = attrs.isSymbolicLink() || (attrs.isDirectory() && redirected(child));
                    out.add(new Entry(child, attrs, link));
                    if (attrs.isDirectory() && !link && dir.depth() + 1 < maxDepth) {
                        pending.push(new Dir(child, dir.depth() + 1));
                    }
                }
            } catch (NoSuchFileException gone) {
                // 目录刚被别的线程清掉（清理任务删别的会话）：跳过
            } catch (AccessDeniedException e) {
                // 打开目录时回「拒绝访问」：目录还在就是真的没权限读——照旧抛，读不出来不许当成「没有」；
                // 已经不在了（删除中的目录读不出属性）才是正被别的线程删，跳过
                if (Files.isDirectory(dir.path(), LinkOption.NOFOLLOW_LINKS)) {
                    throw e;
                }
            } catch (DirectoryIteratorException e) {
                IOException cause = e.getCause();
                if (cause instanceof NoSuchFileException || cause instanceof AccessDeniedException) {
                    // 打开目录 / 往下翻的时候它正在被删：目录已经不在了（读不出属性的删除中状态也算）才是被删；
                    // 还在的目录回「拒绝访问」是真的没权限读——照旧抛，读不出来不许当成「没有」
                    if (!Files.isDirectory(dir.path(), LinkOption.NOFOLLOW_LINKS)) {
                        continue;
                    }
                }
                throw cause;
            }
        }
        return out;
    }

    /** 这棵树里普通文件一共多少字节（链接不算） */
    static long sumBytes(List<Entry> entries) {
        long total = 0L;
        for (Entry e : entries) {
            if (e.file()) {
                total += e.attrs().size();
            }
        }
        return total;
    }

    /**
     * 删掉整棵树：先子后父。链接只删链接本身，绝不顺着它删到别处；根不存在就什么都不做。
     */
    static void deleteRecursively(Path root, EntryDeleter deleter) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        List<Entry> entries = walk(root, Integer.MAX_VALUE);
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry e = entries.get(i);
            if (e.link()) {
                Files.deleteIfExists(e.path());
            } else {
                deleter.delete(e.path());
            }
        }
    }

    /**
     * 这个目录是不是「指到别处」的链接（符号链接 / 目录联接）：拿它自己的真实路径，
     * 和「它上级的真实路径 ＋ 它自己的名字」比。只看它自己——上级是链接（比如系统临时目录）不算它的。
     */
    static boolean redirected(Path dir) {
        try {
            Path parent = dir.getParent();
            if (parent == null) {
                return false;
            }
            return !dir.toRealPath().equals(parent.toRealPath().resolve(dir.getFileName()));
        } catch (IOException e) {
            return true;    // 读不出真实路径的，一律当链接处理（不进去）
        }
    }
}
