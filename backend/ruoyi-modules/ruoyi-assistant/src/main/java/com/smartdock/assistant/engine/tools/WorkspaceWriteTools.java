package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantReadLedger;
import com.smartdock.assistant.engine.core.AssistantToolGuard;
import com.smartdock.assistant.engine.workspace.WorkspaceDirs;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

/**
 * 助手会话文件三件（写文件拍板板 2026-12-04，Q3-2 / Q4-1）：{@code write_file} / {@code edit_file} /
 * {@code list_files}。
 *
 * <p>为什么写三件不直接用框架的 {@code FilesystemTool}：官方的 write 覆盖时不留底、没有配额，也没有
 * 「本会话目录」的概念（读三件 2026-12-06 起已是官方实现上的薄壳，见 {@link WorkspaceReadTools}；写仍自己写）。
 * 这里边界统一交给 {@link com.smartdock.assistant.engine.workspace.WorkspacePaths}（防线 ②）、留底与配额交给
 * {@link WorkspaceStore}（防线 ③ / Q8）。</p>
 *
 * <p><b>先读过才能改</b>（写文件总板 v1.2 Q8-1）：改已有文件之前，这个会话必须用 read_file 读过它，而且文件
 * 还得是读的时候那一版（改时间 ＋ 大小）。第一道闸在确认卡之前（{@link AssistantToolGuardMiddleware}），
 * 这里是第二道：动手之前再核一次，并把「读的时候记的版本号」交给存储层在会话锁里落盘前再对一次
 * （确认卡出来之后、用户点确认之前文件被别处改了，也写不进去）。</p>
 *
 * <p>返回一律 JSON（成功 {@code ok=true}，失败 {@code ok=false} ＋ {@code errorType} ＋ 人话
 * {@code message}），<b>不抛异常给框架</b>——模型照 message 转告用户，会话不因一次写失败中断。
 * 三条都是「每次都问」（ASK）：确认卡在前端，见 Q5 / Q7。</p>
 */
@Slf4j
public class WorkspaceWriteTools {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** 账本里 content 只留开头这么多字，别把整份文件塞进审计表 */
    private static final int LEDGER_CONTENT_PREVIEW = 200;
    private static final String WRITE_DESC =
        "在本会话的文件夹里新建或覆盖一个纯文本文件（支持 md / csv / json / txt）。"
            + "路径用相对路径，如 compare.md 或 reports/q3.csv；不能写绝对路径、不能带 ..。"
            + "覆盖已有文件时会自动留底（用户可恢复上一版）。只能写纯文本，不能生成 Excel / PPT / PDF"
            + "（要处理文档用 doc_toolbox），也不能运行命令或脚本。"
            + "要覆盖的文件已经在的话，必须先用 read_file 读过它（没读过会被拒绝）；"
            + "读过之后它被别处改过也会被拒绝，要重新读一遍。";
    private static final String EDIT_DESC =
        "把本会话文件里的一段原文替换成新内容（原文必须一字不差、且只出现一处才改）。"
            + "适合改动几行；整份重写请用 write_file。改之前会自动留底。"
            + "改之前必须先用 read_file 读过这个文件（没读过会被拒绝）；"
            + "读过之后它被别处改过也会被拒绝，要重新读一遍再重新出差异。";
    private static final String LIST_DESC =
        "列出本会话文件夹里已有的文件（路径 / 行数 / 第几版 / 更新时间 / 是不是上传的原件）。"
            + "只读，不会改任何东西；写文件前想确认有没有同名文件时用它。"
            + "Excel / Word / PPT / PDF 这类文档也在清单里（original=true 的是用户上传的原件，只读；要处理用 doc_toolbox）。";

    private final ToolIdentity identity;
    private final WorkspaceStore store;
    /** 三批③：动作账本（可空——单测 / 旧路径不落账本） */
    private final AssistantActionLedgerHook actionLedger;
    /** 本轮会话 threadId（账本出处列用；可空） */
    private final String aguiThreadId;
    /** 先读后改的第二道防线（写文件总板 v1.2 Q8-1）：读的时候记的版本号，必须是文件现在这一版 */
    private final AssistantToolGuard readGuard;

    public WorkspaceWriteTools(ToolIdentity identity, WorkspaceStore store) {
        this(identity, store, null, null);
    }

    public WorkspaceWriteTools(ToolIdentity identity, WorkspaceStore store,
                               AssistantActionLedgerHook actionLedger,
                               String aguiThreadId) {
        this.identity = identity;
        this.store = store;
        this.actionLedger = actionLedger;
        this.aguiThreadId = aguiThreadId;
        this.readGuard = new AssistantToolGuard((threadId, path) -> store.stampOf(path));
    }

    @Tool(name = "write_file", description = WRITE_DESC, readOnly = false)
    public String writeFile(
        @ToolParam(name = "path", description = "相对本会话文件夹的路径（如 compare.md / reports/q3.csv）") String path,
        @ToolParam(name = "content", description = "文件的完整内容（UTF-8 纯文本）") String content) {
        Long ledger = actionLedger == null ? null : actionLedger.open("write_file", argsJson(path, content, null));
        try {
            WorkspaceStore.FileStamp expected = readGuard.expectedVersion(aguiThreadId, "write_file", path);
            WorkspaceFile file = store.write(path, content, expected);
            rememberRead(file);
            boolean backed = file.version() > 1;
            ObjectNode out = MAPPER.createObjectNode();
            out.put("ok", true);
            out.put("path", file.path());
            out.put("name", file.name());
            out.put("bytes", file.bytes());
            out.put("lines", file.lines());
            out.put("version", file.version());
            out.put("backup", backed);
            out.put("modifiedAt", file.modifiedAt());
            out.put("message", "已写入 " + file.path() + "（第 " + file.version() + " 版"
                + (backed ? "，旧内容已留底" : "") + "）");
            finish(ledger, true, out.get("message").asText(), file);
            return ToolSupport.secureJson(out, identity);
        } catch (WorkspaceFileException e) {
            finish(ledger, false, e.getMessage());
            return failure(errorTypeOf(e), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[WorkspaceWrite] write_file 失败 path={}: {}", path, e.getMessage());
            finish(ledger, false, "系统异常");
            return failure("SYSTEM", "写入失败（系统异常），请稍后再试");
        }
    }

    @Tool(name = "edit_file", description = EDIT_DESC, readOnly = false)
    public String editFile(
        @ToolParam(name = "path", description = "相对本会话文件夹的路径") String path,
        @ToolParam(name = "old_text", description = "要被替换的原文（一字不差，含空格与换行）") String oldText,
        @ToolParam(name = "new_text", description = "替换成的新内容") String newText) {
        Long ledger = actionLedger == null ? null : actionLedger.open("edit_file", argsJson(path, null, oldText));
        try {
            WorkspaceStore.FileStamp expected = readGuard.expectedVersion(aguiThreadId, "edit_file", path);
            WorkspaceFile file = store.edit(path, oldText, newText, expected);
            rememberRead(file);
            ObjectNode out = MAPPER.createObjectNode();
            out.put("ok", true);
            out.put("path", file.path());
            out.put("name", file.name());
            out.put("bytes", file.bytes());
            out.put("lines", file.lines());
            out.put("version", file.version());
            out.put("backup", file.version() > 1);
            out.put("modifiedAt", file.modifiedAt());
            out.put("replacements", 1);
            out.put("message", "已改好 " + file.path() + "（第 " + file.version() + " 版，替换 1 处）");
            finish(ledger, true, out.get("message").asText(), file);
            return ToolSupport.secureJson(out, identity);
        } catch (WorkspaceFileException e) {
            finish(ledger, false, e.getMessage());
            return failure(errorTypeOf(e), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[WorkspaceWrite] edit_file 失败 path={}: {}", path, e.getMessage());
            finish(ledger, false, "系统异常");
            return failure("SYSTEM", "改文件失败（系统异常），请稍后再试");
        }
    }

    @Tool(name = "list_files", description = LIST_DESC, readOnly = true)
    public String listFiles() {
        Long ledger = actionLedger == null ? null : actionLedger.open("list_files", "{}");
        try {
            List<WorkspaceFile> found = store.list();
            // 助手列过也算「访问」（多审回修 S1-01 / S2-05）：只拨时间，不建目录
            store.touchExisting();
            ArrayNode files = MAPPER.createArrayNode();
            for (WorkspaceFile f : found) {
                ObjectNode n = files.addObject();
                n.put("path", f.path());
                n.put("name", f.name());
                n.put("ext", f.ext());
                n.put("bytes", f.bytes());
                n.put("lines", f.lines());
                n.put("version", f.version());
                n.put("modifiedAt", f.modifiedAt());
                n.put("original", f.original());
            }
            // 目录清单（运行环境与文档工具链板 R6-1）：只加字段，老的 files 原样不动
            ArrayNode dirs = MAPPER.createArrayNode();
            for (WorkspaceDirs.DirInfo d : store.dirs()) {
                ObjectNode n = dirs.addObject();
                n.put("path", d.path());
                n.put("files", d.files());
                n.put("dirs", d.dirs());
                n.put("createdByAssistant", d.createdByAssistant());
                n.put("createdAt", d.createdAt());
            }
            ObjectNode out = MAPPER.createObjectNode();
            out.put("ok", true);
            out.set("files", files);
            out.set("dirs", dirs);
            out.put("message", files.isEmpty() && dirs.isEmpty()
                ? "本会话文件夹里还没有文件" : "本会话有 " + files.size() + " 个文件、"
                + dirs.size() + " 个文件夹");
            finish(ledger, true, out.get("message").asText());
            return ToolSupport.secureJson(out, identity);
        } catch (WorkspaceFileException e) {
            // 盘上读不出来时存储层会抛 500：把人话原样带给模型，不许说成「还没有文件」（多审回修 S1-04）
            log.warn("[WorkspaceWrite] list_files 失败: {}", e.getMessage());
            finish(ledger, false, e.getMessage());
            return failure(errorTypeOf(e), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("[WorkspaceWrite] list_files 失败: {}", e.getMessage());
            finish(ledger, false, "系统异常");
            return failure("SYSTEM", "列文件失败（系统异常），请稍后再试");
        }
    }

    /**
     * 存储层状态码 → 工具结果的 errorType：400=没权限 / 参数不对（DENIED）；
     * <b>422=这个动作对这份文件根本做不到（UNSUPPORTED，R6-1 目录上限）</b>——做不了 ≠ 没权限；
     * 其余（500）=系统错。
     */
    private static String errorTypeOf(WorkspaceFileException e) {
        return switch (e.status()) {
            case 400 -> "DENIED";
            case 422 -> "UNSUPPORTED";
            default -> "SYSTEM";
        };
    }

    private void finish(Long ledger, boolean ok, String summary) {
        finish(ledger, ok, summary, null);
    }

    /**
     * 自己刚写完 / 改完的文件，在「读过」账本里记成最新一版（写文件总板 v1.2 Q8-1）：
     * 模型手里就是这份内容，接着改不用再读一遍；之后文件被别处改了，版本号照样对不上。
     */
    private void rememberRead(WorkspaceFile file) {
        AssistantReadLedger.record(aguiThreadId, file.path(),
            new AssistantReadLedger.Stamp(file.modifiedAt(), file.bytes()));
    }

    /** 成功收口带上文件锚点尾巴「（文件 compare.md#v3）」——审计行指回具体文件的第几版 */
    private void finish(Long ledger, boolean ok, String summary, WorkspaceFile file) {
        if (actionLedger == null || ledger == null) {
            return;
        }
        String ref = file == null ? null : AssistantActionLedgerHook
            .fileRefOf(Map.of("path", file.path(), "version", file.version()));
        actionLedger.finish(ledger, ok, ref == null ? summary : summary + "（文件 " + ref + "）", null);
    }

    private static String failure(String errorType, String message) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", false);
        out.put("error", "ERROR");
        out.put("errorType", errorType);
        out.put("message", message);
        return out.toString();
    }

    /** 账本参数快照：content / 原文只留开头，长度照实给 */
    private static String argsJson(String path, String content, String oldText) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("path", path == null ? "" : path);
        if (content != null) {
            n.put("contentLength", content.length());
            n.put("contentPreview", content.length() > LEDGER_CONTENT_PREVIEW
                ? content.substring(0, LEDGER_CONTENT_PREVIEW) : content);
        }
        if (oldText != null) {
            n.put("oldText", oldText.length() > LEDGER_CONTENT_PREVIEW
                ? oldText.substring(0, LEDGER_CONTENT_PREVIEW) : oldText);
        }
        return n.toString();
    }

    /**
     * 单工具外壳：一条 ToolSpec 只暴露一个 {@code @Tool} 方法。
     *
     * <p>三件同为一个类上的三个方法时，三条 ToolSpec 各建一个实例会把三个工具都注册一遍，
     * 第二条就撞「already registered」；而且档位只能三件共进退。管理页要求「登记表三条」、
     * 每条可分别收紧（板 Q3-2 / 验收行 18），所以这里一个壳对一个方法，逻辑仍复用
     * {@link WorkspaceWriteTools}（单测直接测它）。</p>
     */
    public static final class WriteFileOnly {
        private final WorkspaceWriteTools inner;

        public WriteFileOnly(WorkspaceWriteTools inner) {
            this.inner = inner;
        }

        @Tool(name = "write_file", description = WRITE_DESC, readOnly = false)
        public String writeFile(
            @ToolParam(name = "path", description = "相对本会话文件夹的路径（如 compare.md / reports/q3.csv）") String path,
            @ToolParam(name = "content", description = "文件的完整内容（UTF-8 纯文本）") String content) {
            return inner.writeFile(path, content);
        }
    }

    /** {@link WriteFileOnly} 的姊妹壳：只暴露 edit_file。 */
    public static final class EditFileOnly {
        private final WorkspaceWriteTools inner;

        public EditFileOnly(WorkspaceWriteTools inner) {
            this.inner = inner;
        }

        @Tool(name = "edit_file", description = EDIT_DESC, readOnly = false)
        public String editFile(
            @ToolParam(name = "path", description = "相对本会话文件夹的路径") String path,
            @ToolParam(name = "old_text", description = "要被替换的原文（一字不差，含空格与换行）") String oldText,
            @ToolParam(name = "new_text", description = "替换成的新内容") String newText) {
            return inner.editFile(path, oldText, newText);
        }
    }

    /** {@link WriteFileOnly} 的姊妹壳：只暴露 list_files。 */
    public static final class ListFilesOnly {
        private final WorkspaceWriteTools inner;

        public ListFilesOnly(WorkspaceWriteTools inner) {
            this.inner = inner;
        }

        @Tool(name = "list_files", description = LIST_DESC, readOnly = true)
        public String listFiles() {
            return inner.listFiles();
        }
    }
}
