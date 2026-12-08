package com.smartdock.assistant.engine.tools;

import com.smartdock.assistant.engine.core.AssistantReadLedger;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.harness.agent.tool.FilesystemTool;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 会话文件夹的读三件（写文件总板 v1.2 Q3-2，2026-12-06）：{@code read_file} / {@code grep_files} /
 * {@code glob_files}——官方 {@link FilesystemTool} 上的薄壳。
 *
 * <p>三件的分页、条数上限、返回格式全用官方实现（模型在别的智能体里见过的就是这一套）；
 * 本仓只补官方没有的两样：①边界——路径先过 {@link SessionFilesystem}（真实路径核验 ＋ 会话锁）；
 * ②壳——一条注册项只暴露一个工具（与写三件同款，管理页才能一件一行分别收紧）。</p>
 *
 * <p>与旧版 {@code read_file}（题7 案1 自研）的差别：不再给每行加行号；一页按字符数封顶
 * （默认 16000、最多 32000 个字符），读不完按返回里的提示用 {@code char_offset} 接着读；
 * 搜内容、找文件是新增的两件。超长工具结果归档后的回读链路不变（{@code large_tool_results/...}
 * 照样按相对路径读）。</p>
 */
public class WorkspaceReadTools {

    /** 本轮会话 threadId（先读后改的「读过」账本按它记） */
    private final String threadId;
    private final WorkspaceStore store;

    public WorkspaceReadTools(WorkspaceStore store) {
        this.store = store;
        this.threadId = store.threadId();
    }

    public String threadId() {
        return threadId;
    }

    WorkspaceStore store() {
        return store;
    }

    /** 每次调用现建：会话文件夹可能被清掉后重建，根不能缓存 */
    private FilesystemTool official() {
        return new FilesystemTool(new SessionFilesystem(store));
    }

    /** 读文件专用：读成功时顺带拿到文件此刻的版本号（记进「读过」账本） */
    private FilesystemTool official(Consumer<WorkspaceStore.FileStamp> onRead) {
        return new FilesystemTool(new SessionFilesystem(store, onRead));
    }

    /** 读一个文本文件（不带分页参数：整份读，一页放不下按官方分页提示续读） */
    public String readFile(String path, Integer offset, Integer limit) {
        return readFile(path, offset, limit, null, null);
    }

    public String readFile(String path, Integer offset, Integer limit, Integer charOffset, Integer maxChars) {
        return readFile(null, path, offset, limit, charOffset, maxChars);
    }

    public String readFile(RuntimeContext ctx, String path, Integer offset, Integer limit, Integer charOffset, Integer maxChars) {
        AtomicReference<WorkspaceStore.FileStamp> seen = new AtomicReference<>();
        String out = text(official(seen::set).readFile(ctx == null ? RuntimeContext.empty() : ctx, path, offset, limit, charOffset, maxChars));
        WorkspaceStore.FileStamp stamp = seen.get();
        if (stamp != null) {
            // 先读后改（写文件总板 v1.2 Q8-1）：读过就记账——改之前的那道闸问的是这本账。
            // 分段读也算读过；账本里记的是版本号（改时间 ＋ 大小），内容后来变过照样拒
            AssistantReadLedger.record(threadId, stamp.key(), new AssistantReadLedger.Stamp(stamp.modifiedAt(), stamp.size()));
        }
        return out;
    }

    public String grepFiles(String pattern, String path, String glob, Integer limit) {
        return text(official().grepFiles(RuntimeContext.empty(), pattern, path, glob, limit));
    }

    public String globFiles(String pattern, String path, Integer limit) {
        return text(official().globFiles(RuntimeContext.empty(), pattern, path, limit));
    }

    /** 官方工具回的是结果块：取出里面的文字（错误块的文字也在里面），其余交给框架 */
    private static String text(ToolResultBlock block) {
        if (block == null || block.getOutput() == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (ContentBlock part : block.getOutput()) {
            if (part instanceof TextBlock tb && tb.getText() != null) {
                out.append(tb.getText());
            }
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- 三个壳

    private static final String READ_DESC =
        "读取本会话文件夹里的文本文件（自己写的 md / csv / json / txt，以及被归档的超长工具结果）。"
            + "path 用相对路径，例如 compare.md 或 large_tool_results/AGENT_ID/xxx；"
            + "文件很长时用 offset/limit 分行读，一页读不完就按返回里的提示用 char_offset 接着读，不要一次全读。"
            + "Excel / Word / PPT / PDF 这类文档不归它读（用 doc_toolbox）。"
            + "改文件之前必须先用它把目标文件读一遍（可以只读要改的那一段，用 offset/limit），否则改文件的工具会拒绝。";
    private static final String GREP_DESC =
        "在本会话文件夹里按文字内容搜索文本文件（一字不差的字面文本，不是正则），返回「文件:行号:该行内容」，"
            + "默认最多 100 条；一行太长时只回命中处前后各一小段。"
            + "Excel / Word / PPT / PDF 这类文档不搜（里面的内容用 doc_toolbox 读）。"
            + "找文件名用 glob_files；要看上下文用 read_file。";
    private static final String GLOB_DESC =
        "在本会话文件夹里按文件名找文件（通配式，如 **/*.csv 或 report*.md），默认最多 200 条。"
            + "按内容找用 grep_files。";

    /** 只暴露 read_file 的壳 */
    public static final class ReadFileOnly {
        private final WorkspaceReadTools inner;

        public ReadFileOnly(WorkspaceReadTools inner) {
            this.inner = inner;
        }

        @Tool(name = "read_file", description = READ_DESC, readOnly = true)
        public String readFile(
            RuntimeContext runtimeContext,
            @ToolParam(name = "path", description = "相对本会话文件夹的文件路径（如 compare.md 或 large_tool_results/...）")
            String path,
            @ToolParam(name = "offset", description = "起始行（从 0 开始），默认 0", required = false) Integer offset,
            @ToolParam(name = "limit", description = "最多读多少行，默认全部", required = false) Integer limit,
            @ToolParam(name = "char_offset", description = "同一批行里接着上一页往下读的字符位置（按上一页返回的提示填）",
                required = false) Integer charOffset,
            @ToolParam(name = "max_chars", description = "一页最多多少字符，默认 16000，最多 32000", required = false)
            Integer maxChars) {
            return inner.readFile(runtimeContext, path, offset, limit, charOffset, maxChars);
        }
    }

    /** 只暴露 grep_files 的壳 */
    public static final class GrepFilesOnly {
        private final WorkspaceReadTools inner;

        public GrepFilesOnly(WorkspaceReadTools inner) {
            this.inner = inner;
        }

        @Tool(name = "grep_files", description = GREP_DESC, readOnly = true)
        public String grepFiles(
            @ToolParam(name = "pattern", description = "要搜的文字（字面文本，不是正则）") String pattern,
            @ToolParam(name = "path", description = "从哪个文件或目录搜，默认整个会话文件夹", required = false) String path,
            @ToolParam(name = "glob", description = "只搜文件名符合这个通配式的文件，如 *.md", required = false) String glob,
            @ToolParam(name = "limit", description = "最多返回多少条，默认 100，最多 1000", required = false) Integer limit) {
            return inner.grepFiles(pattern, path, glob, limit);
        }
    }

    /** 只暴露 glob_files 的壳 */
    public static final class GlobFilesOnly {
        private final WorkspaceReadTools inner;

        public GlobFilesOnly(WorkspaceReadTools inner) {
            this.inner = inner;
        }

        @Tool(name = "glob_files", description = GLOB_DESC, readOnly = true)
        public String globFiles(
            @ToolParam(name = "pattern", description = "文件名通配式，如 **/*.csv 或 report*.md") String pattern,
            @ToolParam(name = "path", description = "从哪个目录找，默认整个会话文件夹", required = false) String path,
            @ToolParam(name = "limit", description = "最多返回多少个，默认 200，最多 1000", required = false) Integer limit) {
            return inner.globFiles(pattern, path, limit);
        }
    }
}
