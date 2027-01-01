package com.smartdock.assistant.engine.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantDocWorkLimits;
import com.smartdock.assistant.engine.doc.ColumnEdit;
import com.smartdock.assistant.engine.doc.DocumentEngine;
import com.smartdock.assistant.engine.doc.DocumentEngine.DocException;
import com.smartdock.assistant.engine.doc.EditResult;
import com.smartdock.assistant.engine.doc.InspectResult;
import com.smartdock.assistant.engine.doc.SheetView;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolEmitter;
import io.agentscope.core.tool.ToolParam;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 文档工具箱 {@code doc_toolbox}（写文件总板 v1.2 Q1-2 / Q6-1 / Q10-2 / Q11-1，2026-12-06）：
 * 不靠 Docker、在后端自己的进程里处理 Excel / Word / PPT / PDF。
 *
 * <p>板上原文：「四个固定动作：看结构 · 改一列 · 替换文字 · 原样另存。……原件被标成只读：助手只读它、不改它。
 * 改完另存一个新文件，落在会话文件夹里。名字默认是『原名-改动说明』。」「PDF：能读、能把要点另存成 Word，
 * 但不改 PDF 本身。」这里比四个固定动作多两件读 / 存类的小事：{@code read_text}（把文档里的字抽出来给模型读）
 * 和 {@code markdown_to_word}（把整理好的要点存成 Word）——「PDF 能读、能把要点另存成 Word」靠的正是这两件。</p>
 *
 * <p><b>规矩</b></p>
 * <ul>
 *   <li><b>原件永远不动</b>：所有会产出文件的动作都另存成新文件（{@link WorkspaceStore#createBytes}，名字被人用了就拒）；
 *       上传的原件在存储层本来就对助手的写 / 改只读。</li>
 *   <li><b>每次都问</b>：整件工具登记成「每次都问」（ASK）；确认卡出来之前前端调 {@link #plan} 先算一遍，
 *       把「会另存成哪个文件、前几行长什么样」摆给用户看——那一遍只算不落盘。</li>
 *   <li><b>五条保险里落在这里的三条</b>：限时（{@link AssistantDocWorkLimits}，默认 60 秒）、三道上限
 *       （文件 10 MB ＋ 单元格数，在 {@link DocumentEngine.Limits}；文档「展开后」的大小在 {@code ZipPipe}——
 *       后端整个进程只有 2 GB 堆，这个数是对着它实测定的，2026-12-06 从 200 MB 收到 64 MB）、
 *       同时最多 3 个（{@link AssistantDocSlots}，其余排队）。</li>
 *   <li><b>落盘只在调用线程</b>：引擎的活在另一个线程算（到点可以被叫停），算完的字节由本线程写盘——
 *       所以「到点停下」的那一次一定一个字节都没写。</li>
 * </ul>
 *
 * <p>返回一律 JSON（成功 {@code ok=true}；失败 {@code ok=false} ＋ {@code errorType} ＋ 人话 {@code message}），
 * <b>不抛异常给框架</b>——模型照 message 转告用户，会话不因一次处理失败中断。
 * {@code errorType}：UNSUPPORTED=这种格式 / 这个动作文档工具箱做不了（不是没权限，下一步是换 execute）；
 * DENIED=参数不对或业务上拒绝（话里说了下一步）；TIMEOUT=到限时；BUSY=排队没排到；
 * CANCELLED=被打断；SYSTEM=系统异常。</p>
 */
@Slf4j
public class WorkspaceDocTools {

    public static final String NAME = "doc_toolbox";

    static final String DESC =
        "文档工具箱：看懂并处理 Excel / Word / PPT / PDF 这类文档（纯文本文件不归它——读用 read_file，改用 edit_file）。"
            + "规矩只有一条要记牢：上传的原件永远不动——凡是改了内容的，一律另存成一个新文件，名字是「原名-改动说明」"
            + "（用 out_label 写改动说明，例如 path=费用.xlsx、out_label=万元 → 新文件叫 费用-万元.xlsx）；"
            + "同名文件已经存在会被拒绝，这时换一个改动说明再来。"
            + "action 选一个："
            + "inspect=看结构（Excel 有哪些工作表、每张表的表头；Word / PPT / PDF 的页数、段落数、大纲）——动手改之前先看它；"
            + "read_text=读文字（把文档里的字抽出来读；max_chars 是一页最多几个字，默认 6000，"
            + "没读完按返回里的 next_offset 用 offset 接着读）；"
            + "set_column=改一列，只对 Excel：column_op 选 divide（除以 factor）/ multiply（乘以 factor）/"
            + "replace_map（按 mapping 对照表换，mapping 填 JSON 对象）/ rename_header（把表头改成 new_header）；"
            + "column 填表头文字或列字母，sheet 填表名（不填=第一张）。乘除只算数字格，跳过文字和公式；"
            + "replace_map 只换匹配的普通值，保留公式，skipped 是结果匹配但跳过的公式格数，请转告用户；"
            + "表头那一行不参与计算（表头是数字也不动）；有的表没有表头、第一行就是数据（比如「总计 | 250」）——"
            + "返回里有 note 提醒时，先问用户第一行是不是表头，是数据再把 first_row_is_data 设为 true 重做；"
            + "同一句表头文字有两列以上同名时只改最左边那一列，返回里的 headerNote 会点名是哪几列——"
            + "原样转告用户，要改别的同名列就用列字母再指定；"
            + "replace_text=替换文字（Excel / Word / PPT；PDF 不改）：把 old_text 全部换成 new_text，区分大小写、按字面匹配，"
            + "Word / PPT 里被格式拆开的词也能匹配上（Excel 里搜不到，一处都没找到时话里会提醒）；changed 是改了的处数。"
            + "注意：Excel 里被多个单元格共用的词会一起换；"
            + "Word 的脚注、尾注、批注和 PPT 的备注页不在范围内；"
            + "save_as=原样另存（内容一个字节不改）；"
            + "markdown_to_word=存成 Word：把 markdown 里写好的内容（标题、段落、列表、表格）存成 .docx——"
            + "path 可省略，给了就用它的文件名给新文件起名。PDF 的要点就是这么另存的：先 read_text 读出来，整理成 markdown 再存。"
            + "一次调用做不完的活（批量排版、拆分合并、按公式重算、图片版 PDF 的文字识别）不归这里，需要运行环境；"
            + "运行环境没开就照实告诉用户「这项需要运行环境，找管理员开」，不要用别的办法绕。"
            + "单个文件最大 10 MB，单元格数量也有上限，超了会明说原因和出路。";

    /** 读文字一页默认几个字 */
    static final int DEFAULT_READ_CHARS = 6000;
    /** 读文字一页最多几个字 */
    static final int MAX_READ_CHARS = 20000;
    /** 改动说明（进文件名的那一段）最长几个字 */
    private static final int MAX_LABEL = 40;
    private static final Pattern LABEL_FORBIDDEN = Pattern.compile("[/\\\\:*?\"<>|\\p{Cntrl}]");
    /** 确认卡 / 返回里的预览：最多几行、每行多宽、为它抽多少字 */
    private static final int PREVIEW_ROWS = 8;
    private static final int PREVIEW_LINE_CHARS = 200;
    private static final int PREVIEW_CHARS = 800;
    /** 引擎抽文字截断时缀在末尾的标记（TextBudget.result） */
    private static final String TRUNC_MARK = "…（已截断）";
    /** 账本里文字类入参只留开头这么多字 */
    private static final int LEDGER_PREVIEW = 200;
    /** 引擎提醒「表头那一格是数字」时的下一步（引擎只陈述事实，出路按本工具的参数名说） */
    private static final String FIRST_ROW_WAY_OUT =
        "。拿不准就先问用户；这张表确实没有表头，把 first_row_is_data 设为 true 再做一次";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ToolIdentity identity;
    private final WorkspaceStore store;
    /** 动作账本（可空——单测 / 旧路径不落账本） */
    private final AssistantActionLedgerHook actionLedger;
    /** 本轮会话 threadId（排障日志用；可空） */
    private final String aguiThreadId;
    private final Duration timeout;
    private final AssistantDocSlots slots;
    /** 一次调用建一个够用；实例无状态、线程安全，随工具实例（随 agent）走 */
    private final DocumentEngine engine;

    public WorkspaceDocTools(ToolIdentity identity, WorkspaceStore store, AssistantActionLedgerHook actionLedger,
                             String aguiThreadId, Duration timeout) {
        this(identity, store, actionLedger, aguiThreadId, timeout, AssistantDocSlots.shared());
    }

    public WorkspaceDocTools(ToolIdentity identity, WorkspaceStore store, AssistantActionLedgerHook actionLedger,
                             String aguiThreadId, Duration timeout, AssistantDocSlots slots) {
        this.identity = identity;
        this.store = store;
        this.actionLedger = actionLedger;
        this.aguiThreadId = aguiThreadId;
        this.timeout = timeout == null || timeout.isZero() || timeout.isNegative()
            ? AssistantDocWorkLimits.DEFAULT : timeout;
        this.slots = slots;
        this.engine = new DocumentEngine(DocumentEngine.Limits.defaults().withTimeout(this.timeout));
    }

    // ---------------------------------------------------------------- 一次调用的内容

    /**
     * 一次调用要做什么：{@code action} ＋ 各动作用得上的参数（用不上的留 null）。
     * {@code mapping} 在模型入参里是 JSON 字符串，{@link #mapping(String)} 负责解析。
     */
    public record DocRequest(String action, String path, String outLabel, String sheet, String column, String columnOp,
                             Double factor, Integer decimals, Map<String, String> mapping, String newHeader,
                             String oldText, String newText, String markdown, Integer maxChars, Integer offset,
                             Boolean firstRowIsData) {

        public static DocRequest of(String action, String path) {
            return new DocRequest(action, path, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null);
        }

        public DocRequest outLabel(String v) {
            return change(m -> m.outLabel = v);
        }

        public DocRequest sheet(String v) {
            return change(m -> m.sheet = v);
        }

        public DocRequest column(String v) {
            return change(m -> m.column = v);
        }

        public DocRequest columnOp(String v) {
            return change(m -> m.columnOp = v);
        }

        public DocRequest factor(Double v) {
            return change(m -> m.factor = v);
        }

        public DocRequest decimals(Integer v) {
            return change(m -> m.decimals = v);
        }

        /** @throws IllegalArgumentException 不是合法的 JSON 对象 */
        public DocRequest mapping(String json) {
            return change(m -> m.mapping = parseMapping(json));
        }

        public DocRequest newHeader(String v) {
            return change(m -> m.newHeader = v);
        }

        public DocRequest oldText(String v) {
            return change(m -> m.oldText = v);
        }

        public DocRequest newText(String v) {
            return change(m -> m.newText = v);
        }

        public DocRequest markdown(String v) {
            return change(m -> m.markdown = v);
        }

        public DocRequest maxChars(Integer v) {
            return change(m -> m.maxChars = v);
        }

        public DocRequest offset(Integer v) {
            return change(m -> m.offset = v);
        }

        public DocRequest firstRowIsData(Boolean v) {
            return change(m -> m.firstRowIsData = v);
        }

        private DocRequest change(Consumer<Mutable> edit) {
            Mutable m = new Mutable(this);
            edit.accept(m);
            return m.toRequest();
        }

        private static final class Mutable {
            private String action;
            private String path;
            private String outLabel;
            private String sheet;
            private String column;
            private String columnOp;
            private Double factor;
            private Integer decimals;
            private Map<String, String> mapping;
            private String newHeader;
            private String oldText;
            private String newText;
            private String markdown;
            private Integer maxChars;
            private Integer offset;
            private Boolean firstRowIsData;

            Mutable(DocRequest r) {
                action = r.action();
                path = r.path();
                outLabel = r.outLabel();
                sheet = r.sheet();
                column = r.column();
                columnOp = r.columnOp();
                factor = r.factor();
                decimals = r.decimals();
                mapping = r.mapping();
                newHeader = r.newHeader();
                oldText = r.oldText();
                newText = r.newText();
                markdown = r.markdown();
                maxChars = r.maxChars();
                offset = r.offset();
                firstRowIsData = r.firstRowIsData();
            }

            DocRequest toRequest() {
                return new DocRequest(action, path, outLabel, sheet, column, columnOp, factor, decimals, mapping,
                    newHeader, oldText, newText, markdown, maxChars, offset, firstRowIsData);
            }
        }
    }

    // ---------------------------------------------------------------- 模型入口

    @Tool(name = NAME, description = DESC, readOnly = false)
    public String docToolbox(
        ToolEmitter emitter,
        @ToolParam(name = "action", description = "inspect / read_text / set_column / replace_text / save_as / markdown_to_word")
        String action,
        @ToolParam(name = "path", description = "要处理的文档在会话文件夹里的相对路径（如 费用.xlsx 或 报表/季度.docx）",
            required = false) String path,
        @ToolParam(name = "out_label", description = "改动说明：另存的新文件叫「原名-改动说明」（如「万元」「换成乙方」「副本」）",
            required = false) String outLabel,
        @ToolParam(name = "sheet", description = "改一列用：工作表名字（不填=第一张）", required = false) String sheet,
        @ToolParam(name = "column", description = "改一列用：表头文字或列字母（如「金额」或 C）", required = false)
        String column,
        @ToolParam(name = "column_op", description = "改一列用：divide / multiply / replace_map / rename_header",
            required = false) String columnOp,
        @ToolParam(name = "factor", description = "divide / multiply 用：除以 / 乘以多少", required = false) Double factor,
        @ToolParam(name = "decimals", description = "divide / multiply 后保留几位小数（可选）", required = false)
        Integer decimals,
        @ToolParam(name = "mapping", description = "replace_map 用：JSON 对象，原内容 → 新内容", required = false)
        String mapping,
        @ToolParam(name = "new_header", description = "rename_header 用：新的表头文字", required = false) String newHeader,
        @ToolParam(name = "old_text", description = "replace_text 用：要被替换的文字（一字不差）", required = false)
        String oldText,
        @ToolParam(name = "new_text", description = "replace_text 用：替换成什么（要删掉就给空字符串）", required = false)
        String newText,
        @ToolParam(name = "markdown", description = "markdown_to_word 用：要存成 Word 的内容（Markdown 写法）",
            required = false) String markdown,
        @ToolParam(name = "max_chars", description = "read_text 用：这一页最多几个字（默认 6000，最多 20000）",
            required = false) Integer maxChars,
        @ToolParam(name = "offset", description = "read_text 用：从第几个字开始读（按上一页的 next_offset 填）",
            required = false) Integer offset,
        @ToolParam(name = "first_row_is_data", description = "set_column 用：这张表没有表头、第一行就是数据时填 true"
            + "（默认把第一行当表头、不动它；返回里有 note 提醒时先问用户）", required = false) Boolean firstRowIsData) {
        Consumer<String> progress = emitter == null ? null : text -> emitter.emit(ToolResultBlock.text(text));
        try {
            return run(DocRequest.of(action, path).outLabel(outLabel).sheet(sheet).column(column).columnOp(columnOp)
                .factor(factor).decimals(decimals).mapping(mapping).newHeader(newHeader).oldText(oldText)
                .newText(newText).markdown(markdown).maxChars(maxChars).offset(offset)
                .firstRowIsData(firstRowIsData), progress);
        } catch (IllegalArgumentException e) {
            return failure("DENIED", e.getMessage());
        }
    }

    /** 执行一次（落盘）。 */
    public String run(DocRequest request) {
        return run(request, null);
    }

    /**
     * 执行一次：占名额 → 带限时地算 → 本线程落盘；动作账本开一笔、收一笔。
     *
     * @param progress 进度回报（排队中 / 处理中已用时；可空）
     */
    public String run(DocRequest request, Consumer<String> progress) {
        Long row = actionLedger == null ? null : actionLedger.open(NAME, argsJson(request));
        try {
            ObjectNode out = execute(request, false, progress);
            if (out.path("ok").asBoolean()) {
                String ref = AssistantActionLedgerHook.fileRefOf(Map.of("path", out.path("path").asText(),
                    "version", out.path("version").asInt()));
                actionLedgerFinish(row, true, out.path("message").asText() + "（文件 " + ref + "）");
            } else {
                actionLedgerFinish(row, false, out.path("message").asText());
            }
            return ToolSupport.secureJsonNoPii(MAPPER.convertValue(out, Map.class));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            actionLedgerFinish(row, false, "被取消");
            return failure("CANCELLED", "这次处理被取消了：没有执行，没有生成新文件，原件没动");
        } catch (RuntimeException e) {
            log.warn("[WorkspaceDoc] doc_toolbox 失败 thread={} tenant={} user={} action={}: {}", aguiThreadId,
                identity.getTenantId(), identity.getUserId(), request.action(), e.toString());
            actionLedgerFinish(row, false, "系统异常");
            return failure("SYSTEM", "文档工具箱出错（系统异常）：这次没有执行，没有生成新文件，原件没动。请稍后再试");
        }
    }

    /**
     * 给确认卡用的「先看一遍」：把参数核一遍、把会另存成哪个文件定下来，会产出文件的动作真算一遍
     * （取前几行给用户看）——<b>只算不落盘、不记账</b>。读类动作不干活，只回「要做的事」那一句。
     */
    public String plan(DocRequest request) {
        try {
            return MAPPER.writeValueAsString(execute(request, true, null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failure("CANCELLED", "这次处理被取消了：没有执行，没有生成新文件，原件没动");
        } catch (RuntimeException | java.io.IOException e) {
            log.warn("[WorkspaceDoc] doc_toolbox 先看失败 thread={} tenant={} user={} action={}: {}", aguiThreadId,
                identity.getTenantId(), identity.getUserId(), request.action(), e.toString());
            return failure("SYSTEM", "文档工具箱出错（系统异常），这次没有执行。请稍后再试");
        }
    }

    // ---------------------------------------------------------------- 主流程

    private enum Action {
        INSPECT("inspect", false),
        READ_TEXT("read_text", false),
        SET_COLUMN("set_column", true),
        REPLACE_TEXT("replace_text", true),
        SAVE_AS("save_as", true),
        MARKDOWN_TO_WORD("markdown_to_word", true);

        final String key;
        final boolean writes;

        Action(String key, boolean writes) {
            this.key = key;
            this.writes = writes;
        }

        static Action parse(String raw) {
            String s = raw == null ? "" : raw.trim();
            for (Action a : values()) {
                if (a.key.equals(s)) {
                    return a;
                }
            }
            throw new Refusal("不认识动作「" + s + "」：" + NAME + " 只认 inspect（看结构）/ read_text（读文字）/"
                + " set_column（改一列）/ replace_text（替换文字）/ save_as（原样另存）/ markdown_to_word（存成 Word）");
        }
    }

    /** 一次调用的「打算怎么做」：参数核过了、输出名字定了、给用户看的一句话也有了 */
    private record Plan(Action action, String source, String outPath, String summary, String opText, ColumnEdit edit,
                        String oldText, String newText, String markdown, int readOffset, int readMax) {
        boolean writes() {
            return action.writes;
        }

        boolean replacesValues() {
            return action == Action.SET_COLUMN && "replace_map".equals(edit.op());
        }
    }

    /**
     * 会产出文件的动作算出来的东西：新文件的字节 ＋ 计数 ＋ 前几行 ＋ 新文件的形状 ＋（要转告用户的提示，没有 = null）。
     * {@code note} 是要模型拿主意的（表头那一格是数字：先问用户），{@code headerNote} 是引擎已经说完的话
     * （表头重名、这次只改了最左边那一列），两条可能同时有，所以分开放。
     */
    private record Draft(byte[] bytes, int changed, int skipped, List<String> preview, ObjectNode doc, String note,
                         String headerNote) {
    }

    /** 一次带限时的工作的结果，连同拿到的名额（结果里要报排队情况） */
    private record Outcome<T>(T value, AssistantDocSlots.Ticket ticket) {
    }

    /** 做不了 / 参数不对：话里说了下一步怎么做 */
    private static final class Refusal extends RuntimeException {
        Refusal(String message) {
            super(message, null, false, false);
        }
    }

    /**
     * 这种格式 / 这个动作文档工具箱做不了——不是没权限（Q4-1 / R3，2026-12-10）。
     * 和 {@link Refusal} 分开报：模型看到 UNSUPPORTED 才知道换 execute，而不是重复重试同一条。
     */
    private static final class Unsupported extends RuntimeException {
        Unsupported(String message) {
            super(message, null, false, false);
        }
    }

    /** 排队等到头也没排到 */
    private static final class Busy extends RuntimeException {
        final int ahead;

        Busy(int ahead) {
            super("文档工具箱正忙", null, false, false);
            this.ahead = ahead;
        }
    }

    /** 到了限时还没做完 */
    private static final class Expired extends RuntimeException {
        Expired() {
            super("到了限时", null, false, false);
        }
    }

    private ObjectNode execute(DocRequest request, boolean dryRun, Consumer<String> progress) throws InterruptedException {
        try {
            Plan plan = prepare(request);
            if (!plan.writes() && dryRun) {
                return planNode(plan, List.of(), 0, 0, null, null);
            }
            byte[] sourceBytes = sourceBytesOf(plan);
            if (plan.writes()) {
                Outcome<Draft> outcome = withEngine(progress, engine -> draftOf(plan, sourceBytes, engine));
                if (dryRun) {
                    return planNode(plan, outcome.value());
                }
                WorkspaceFile file = store.createBytes(plan.outPath(), outcome.value().bytes());
                return fileNode(plan, outcome.value(), file, outcome.ticket());
            }
            Outcome<ObjectNode> outcome = withEngine(progress, engine -> readNode(plan, sourceBytes, engine));
            return outcome.value();
        } catch (Unsupported e) {
            return failureNode("UNSUPPORTED", e.getMessage());
        } catch (Refusal e) {
            return failureNode("DENIED", e.getMessage());
        } catch (Busy e) {
            return failureNode("BUSY", busyMessage(e.ahead));
        } catch (WorkspaceFileException e) {
            // 400（参数 / 路径 / 同名 / 配额）和 404（文件不存在）都是「这次做不了」：话里说清下一步；
            // 500 才是系统异常
            return failureNode(e.status() == 500 ? "SYSTEM" : "DENIED", e.getMessage());
        } catch (Expired e) {
            return failureNode("TIMEOUT", timedOutMessage());
        } catch (DocException e) {
            return failureNode(docErrorType(e), docMessage(request, e));
        }
    }

    /** 核参数、定输出名字、写一句给用户看的话。纯计算，不碰盘上的内容。 */
    private Plan prepare(DocRequest req) {
        Action action = Action.parse(req.action());
        String path = blankToNull(req.path());
        switch (action) {
            case INSPECT, READ_TEXT -> {
                String source = documentPath(path);
                String summary = action == Action.INSPECT ? "看看 " + source + " 的结构" : "读出 " + source + " 里的文字";
                int max = req.maxChars() == null ? DEFAULT_READ_CHARS
                    : Math.max(1, Math.min(MAX_READ_CHARS, req.maxChars()));
                int offset = req.offset() == null || req.offset() < 0 ? 0 : req.offset();
                return new Plan(action, source, null, summary, null, null, null, null, null, offset, max);
            }
            case MARKDOWN_TO_WORD -> {
                String markdown = blankToNull(req.markdown());
                if (markdown == null) {
                    throw new Refusal("markdown_to_word 要把存成 Word 的内容写在 markdown 里（标题、段落、列表、表格）");
                }
                String source = path == null ? null : documentPath(path);
                String out = outputName(source, requireLabel(req), "docx");
                return new Plan(action, source, out, "把整理好的要点存成 Word：" + out, null, null, null, null,
                    markdown, 0, 0);
            }
            case SAVE_AS -> {
                String source = documentPath(path);
                String out = outputName(source, requireLabel(req), extOf(source));
                return new Plan(action, source, out, "把 " + source + " 原样另存为 " + out, null, null, null, null,
                    null, 0, 0);
            }
            case SET_COLUMN -> {
                String source = documentPath(path);
                String ext = extOf(source);
                if (!"xlsx".equals(ext)) {
                    throw new Unsupported("改一列（set_column）只对 Excel（.xlsx）表格；" + source + " 是 "
                        + kindName(ext) + "——要改它的文字请用 replace_text（替换文字）");
                }
                String column = requireText(req.column(), "改哪一列：用 column 填表头文字或列字母（比如「金额」或 C）");
                String op = blankToNull(req.columnOp());
                ColumnEdit edit;
                String opText;
                if ("divide".equals(op) || "multiply".equals(op)) {
                    if (req.factor() == null) {
                        throw new Refusal("column_op 是 " + op + " 时要给 factor（除以 / 乘以多少）");
                    }
                    edit = new ColumnEdit(req.sheet(), column, op, req.factor(), req.decimals(), null, null,
                        req.firstRowIsData());
                    opText = ("divide".equals(op) ? "除以 " : "乘以 ") + number(req.factor())
                        + (req.decimals() == null ? "" : "，保留 " + req.decimals() + " 位小数");
                } else if ("replace_map".equals(op)) {
                    Map<String, String> map = req.mapping();
                    if (map == null || map.isEmpty()) {
                        throw new Refusal("column_op 是 replace_map 时要给 mapping（JSON 对象，原内容 → 新内容，"
                            + "比如 {\"华东\":\"华东区\"}）");
                    }
                    edit = new ColumnEdit(req.sheet(), column, op, null, null, map, null, req.firstRowIsData());
                    opText = "按对照表换内容（" + map.size() + " 条）";
                } else if ("rename_header".equals(op)) {
                    String header = requireText(req.newHeader(), "column_op 是 rename_header 时要给 new_header（新的表头文字）");
                    edit = new ColumnEdit(req.sheet(), column, op, null, null, null, header);
                    opText = "的表头改成「" + header + "」";
                } else {
                    throw new Refusal("column_op 只认 divide（除以 factor）/ multiply（乘以 factor）/"
                        + "replace_map（按 mapping 换）/ rename_header（改表头），收到的是「" + op + "」");
                }
                String out = outputName(source, requireLabel(req), ext);
                return new Plan(action, source, out, "把 " + source + " 的「" + column + "」一列" + opText
                    + "，另存为 " + out, opText, edit, null, null, null, 0, 0);
            }
            case REPLACE_TEXT -> {
                String source = documentPath(path);
                String ext = extOf(source);
                if ("pdf".equals(ext)) {
                    throw new Unsupported(source + " 是 PDF：PDF 只读、不改。要改它的内容，请先用 read_text 读出来，"
                        + "整理成 markdown，再用 markdown_to_word 另存一份 Word");
                }
                if (req.oldText() == null || req.oldText().isEmpty() || req.newText() == null) {
                    throw new Refusal("替换文字要说清两样：old_text（要替换的文字，一字不差）和 new_text（改成什么；"
                        + "要删掉就给空字符串）");
                }
                String out = outputName(source, requireLabel(req), ext);
                return new Plan(action, source, out, "把 " + source + " 里的「" + req.oldText() + "」换成「"
                    + req.newText() + "」，另存为 " + out, null, null, req.oldText(), req.newText(), null, 0, 0);
            }
            default -> throw new IllegalStateException("不可达：" + action);
        }
    }

    /** 原件的字节。存成 Word 只借原文件的名字，核一下它在不在就够了，不把整份读进来。 */
    private byte[] sourceBytesOf(Plan plan) {
        if (plan.source() == null) {
            return null;
        }
        if (plan.action() == Action.MARKDOWN_TO_WORD) {
            store.bytes(plan.source(), null);
            return null;
        }
        return store.rawBytes(plan.source(), null);
    }

    // ---------------------------------------------------------------- 引擎的活（在带限时的线程里跑）

    @FunctionalInterface
    private interface EngineWork<T> {
        T run(DocumentEngine engine) throws Exception;
    }

    /**
     * 占名额 → 带限时地跑引擎的活。名额在活真的干完时才还（见 {@link AssistantDocSlots}）；
     * 活还没开始就被叫停的，由这里还。
     */
    private <T> Outcome<T> withEngine(Consumer<String> progress, EngineWork<T> work)
        throws DocException, InterruptedException {
        if (slots.saturated() && progress != null) {
            report(progress, "排队中·文档工具箱同时最多做 " + slots.max() + " 个，这次来的时候前面还有 "
                + (slots.busy() + slots.queued()) + " 个，排到了就自动开始");
        }
        AssistantDocSlots.Ticket ticket = slots.acquire(timeout);
        if (ticket == null) {
            throw new Busy(slots.busy() + slots.queued());
        }
        AtomicBoolean started = new AtomicBoolean();
        try {
            T value;
            try {
                value = AssistantDeadlineRunner.call(timeout, () -> {
                    started.set(true);
                    try {
                        return work.run(engine);
                    } finally {
                        ticket.close();
                    }
                }, elapsed -> report(progress, "文档工具箱处理中·已用时 " + elapsed / 1000 + " 秒"));
            } catch (TimeoutException e) {
                throw new Expired();
            } catch (ExecutionException e) {
                rethrow(e);
                throw new IllegalStateException("不可达", e);
            }
            return new Outcome<>(value, ticket);
        } finally {
            if (!started.get()) {
                ticket.close();
            }
        }
    }

    /** 引擎线程里抛的异常原样交回调用线程：引擎的受检异常照抛，别的原样抛 */
    private static void rethrow(ExecutionException e) throws DocException {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        if (cause instanceof DocException doc) {
            throw doc;
        }
        if (cause instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        throw new IllegalStateException("文档引擎抛了没见过的异常", cause);
    }

    /** 会产出文件的动作：字节进、字节出，不落盘 */
    private Draft draftOf(Plan plan, byte[] sourceBytes, DocumentEngine engine) throws DocException {
        String sourceName = plan.source() == null ? plan.outPath() : nameOf(plan.source());
        String outName = nameOf(plan.outPath());
        EditResult result;
        boolean rename = plan.action() == Action.SET_COLUMN && "rename_header".equals(plan.edit().op());
        switch (plan.action()) {
            case SAVE_AS -> result = engine.saveAs(sourceBytes, sourceName, outName);
            case SET_COLUMN -> result = engine.setColumn(sourceBytes, sourceName, plan.edit());
            case REPLACE_TEXT -> result = engine.replaceText(sourceBytes, sourceName, plan.oldText(), plan.newText());
            case MARKDOWN_TO_WORD -> result = engine.markdownToWord(plan.markdown(), outName);
            default -> throw new IllegalStateException("不可达：" + plan.action());
        }
        if (plan.action() == Action.SET_COLUMN && !rename && result.changed() == 0) {
            String column = plan.edit().column();
            if (plan.replacesValues()) {
                String reason = result.skipped() == 0 ? "没找到与对照表匹配的值"
                    : "只有公式结果与对照表匹配，跳过 " + result.skipped() + " 格公式";
                throw new Refusal("「" + column + "」这一列" + reason + "，没有另存文件，原件没动。"
                    + (result.note() == null ? "请核对列名和对照表" : result.note() + FIRST_ROW_WAY_OUT));
            }
            // 表头那一格是数字时（可能这张表根本没有表头）：「换一列试试」说不到点子上，换成引擎给的出路
            throw new Refusal(result.note() == null
                ? "「" + column + "」这一列里没有能算的数字格（跳过 " + result.skipped()
                    + " 格文字 / 公式），所以没有另存文件，原件没动。换一列试试"
                : "「" + column + "」这一列除表头那一行之外没有能算的数字格（跳过 " + result.skipped()
                    + " 格文字 / 公式），所以没有另存文件，原件没动。" + result.note() + FIRST_ROW_WAY_OUT);
        }
        if (plan.action() == Action.REPLACE_TEXT && result.changed() == 0) {
            // 表格（xlsx）一处都没搜到时，引擎在 note 里提一种可能：一格里格式不同的字被存成了几段，跨段的词搜不到
            // （第二轮多审代 m4 席 P2-9）。Word / PPT 没有 note，话和原来一样
            throw new Refusal("没找到要替换的文字「" + plan.oldText() + "」：" + plan.source()
                + " 里一处都没有，所以没有另存文件，原件没动。请核对要替换的文字——区分大小写、要一字不差"
                + (result.note() == null ? "" : "。" + result.note()));
        }
        List<String> preview = plan.action() == Action.SET_COLUMN && result.preview() != null && !result.preview().isEmpty()
            ? clip(result.preview()) : head(engine, result.bytes(), outName);
        int changed = plan.action() == Action.SAVE_AS ? 0 : result.changed();
        return new Draft(result.bytes(), changed, result.skipped(), preview, docNode(engine, result.bytes(), outName),
            result.note() == null ? null : result.note() + FIRST_ROW_WAY_OUT, result.headerNote());
    }

    /**
     * 新文件「是个什么样的东西」：确认卡上要写「1 张工作表 · 186 行」，右栏要用它的表头和行数开个头。
     * 形状就用引擎自己的「看结构」算（同一套解析，前端不用再猜）。
     *
     * <p><b>算不出来就不给，不算失败</b>：形状是卡片上的装饰，改一列成不成不能看它。整本格子数超上限的表
     * 「看结构」会被拒，但那张表本身照样改得了（编辑路只数这一张表）——这种时候返回里没有 {@code doc}，
     * 前端拿 preview 顶上，不能反过来把一次成功的另存判成失败（2026-12-06 实测到过这一下）。</p>
     */
    private static ObjectNode docNode(DocumentEngine engine, byte[] bytes, String fileName) {
        InspectResult result;
        try {
            result = engine.inspect(bytes, fileName);
        } catch (DocException e) {
            log.debug("[WorkspaceDoc] 新文件的形状算不出来（不影响这次另存）file={} code={}", fileName, e.code());
            return null;
        }
        ObjectNode doc = MAPPER.createObjectNode();
        doc.put("format", result.format() == null ? "" : result.format().name().toLowerCase(Locale.ROOT));
        if (result.sheets() != null && !result.sheets().isEmpty()) {
            ArrayNode sheets = doc.putArray("sheets");
            for (SheetView sheet : result.sheets()) {
                ObjectNode node = sheets.addObject();
                node.put("name", sheet.name());
                // 行数按有内容的行算：表头那一行也算一行（Excel 里 1 起算）
                node.put("rows", sheet.firstRow() == 0 ? 0 : sheet.lastRow() - sheet.firstRow() + 1);
                node.put("cols", sheet.cols());
                ArrayNode header = node.putArray("header");
                if (sheet.headers() != null) {
                    sheet.headers().forEach(header::add);
                }
            }
        }
        if (result.paragraphs() > 0) {
            doc.put("paragraphs", result.paragraphs());
        }
        if (result.slides() > 0) {
            doc.put("slides", result.slides());
        }
        if (result.pages() > 0) {
            doc.put("pages", result.pages());
        }
        return doc;
    }

    /** 读类动作：看结构 / 读文字 */
    private ObjectNode readNode(Plan plan, byte[] sourceBytes, DocumentEngine engine) throws DocException {
        String name = nameOf(plan.source());
        ObjectNode out = MAPPER.createObjectNode();
        if (plan.action() == Action.INSPECT) {
            InspectResult result = engine.inspect(sourceBytes, name);
            String format = result.format() == null ? "" : result.format().name().toLowerCase(Locale.ROOT);
            out.put("ok", true);
            out.put("action", Action.INSPECT.key);
            out.put("source", plan.source());
            out.put("format", format);
            if (result.sheets() != null && !result.sheets().isEmpty()) {
                ArrayNode sheets = out.putArray("sheets");
                for (SheetView sheet : result.sheets()) {
                    ObjectNode node = sheets.addObject();
                    node.put("name", sheet.name());
                    node.put("firstRow", sheet.firstRow());
                    node.put("lastRow", sheet.lastRow());
                    node.put("cols", sheet.cols());
                    ArrayNode headers = node.putArray("headers");
                    if (sheet.headers() != null) {
                        sheet.headers().forEach(headers::add);
                    }
                }
            }
            putLines(out, "outline", result.outline());
            putLines(out, "sample", result.sample());
            out.put("pages", result.pages());
            out.put("slides", result.slides());
            out.put("paragraphs", result.paragraphs());
            out.put("cells", result.cells());
            out.put("message", inspectMessage(plan.source(), format, result));
            return out;
        }
        String raw = engine.extractText(sourceBytes, name, plan.readOffset() + plan.readMax());
        boolean truncated = raw.endsWith(TRUNC_MARK);
        String body = truncated ? raw.substring(0, raw.length() - TRUNC_MARK.length()) : raw;
        String page = body.length() > plan.readOffset() ? body.substring(plan.readOffset()).stripTrailing() : "";
        out.put("ok", true);
        out.put("action", Action.READ_TEXT.key);
        out.put("source", plan.source());
        out.put("text", page);
        out.put("truncated", truncated);
        out.put("chars", page.length());
        if (truncated) {
            out.put("next_offset", plan.readOffset() + page.length());
        }
        String message;
        if (raw.isEmpty()) {
            message = plan.source() + " 里没读出文字：它可能是扫描件 / 图片版的 PDF，这种文档工具箱读不了——"
                + "照实告诉用户，不要编内容";
        } else if (truncated) {
            message = "已读出 " + plan.source() + " 开头 " + page.length() + " 个字，后面还有：用 offset="
                + (plan.readOffset() + page.length()) + " 接着读";
        } else {
            message = "已读出 " + plan.source() + " 里的文字（" + page.length() + " 个字，读完了）";
        }
        out.put("message", message);
        return out;
    }

    // ---------------------------------------------------------------- 返回的形状

    private ObjectNode fileNode(Plan plan, Draft draft, WorkspaceFile file, AssistantDocSlots.Ticket ticket) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", true);
        out.put("action", plan.action().key);
        if (plan.source() != null) {
            out.put("source", plan.source());
        }
        out.put("path", file.path());
        out.put("name", file.name());
        out.put("bytes", file.bytes());
        out.put("version", file.version());
        out.put("modifiedAt", file.modifiedAt());
        out.put("changed", draft.changed());
        out.put("skipped", draft.skipped());
        putLines(out, "preview", draft.preview());
        if (draft.doc() != null) {
            out.set("doc", draft.doc());
        }
        if (draft.note() != null) {
            out.put("note", draft.note());
        }
        if (draft.headerNote() != null) {
            out.put("headerNote", draft.headerNote());
        }
        StringBuilder message = new StringBuilder(doneMessage(plan, draft));
        if (draft.note() != null) {
            message.append(' ').append(draft.note());
        }
        if (draft.headerNote() != null) {
            message.append(' ').append(draft.headerNote());
        }
        if (ticket.hadToQueue()) {
            ObjectNode queued = out.putObject("queued");
            queued.put("ahead", ticket.aheadAtArrival());
            queued.put("waitedMs", ticket.waitedMs());
            message.append("（来的时候文档工具箱正忙：前面还有 ").append(ticket.aheadAtArrival())
                .append(" 个任务，排队等了 ").append(ticket.waitedMs() / 1000.0).append(" 秒）");
        }
        out.put("message", message.toString());
        return out;
    }

    private static String doneMessage(Plan plan, Draft draft) {
        String out = plan.outPath();
        String original = plan.source() == null ? "" : "原件 " + plan.source() + " 没动。";
        String skipped = draft.skipped() > 0 ? "，跳过 " + draft.skipped()
            + (plan.replacesValues() ? " 格公式" : " 格文字 / 公式") : "";
        return switch (plan.action()) {
            case SET_COLUMN -> "已另存为 " + out + "：「" + plan.edit().column() + "」一列" + plan.opText() + "，改了 "
                + draft.changed() + ("rename_header".equals(plan.edit().op()) ? " 处" : " 格") + skipped + "。" + original;
            case REPLACE_TEXT -> "已另存为 " + out + "：把「" + plan.oldText() + "」换成「" + plan.newText() + "」，改了 "
                + draft.changed() + " 处。" + original;
            case SAVE_AS -> "已原样另存为 " + out + "（内容一个字节没改）。" + original;
            case MARKDOWN_TO_WORD -> "已存成 Word：" + out + "。" + original;
            default -> "已另存为 " + out + "。" + original;
        };
    }

    private ObjectNode planNode(Plan plan, Draft draft) {
        return planNode(plan, draft.preview(), draft.changed(), draft.skipped(), draft.doc(), draft.note(),
            draft.headerNote());
    }

    private ObjectNode planNode(Plan plan, List<String> preview, int changed, int skipped, ObjectNode doc, String note) {
        return planNode(plan, preview, changed, skipped, doc, note, null);
    }

    /** 确认卡「先看一遍」的返回：表头重名的提醒也要带上——用户点确认之前就该知道「还有一列同名的没动」 */
    private ObjectNode planNode(Plan plan, List<String> preview, int changed, int skipped, ObjectNode doc, String note,
                                String headerNote) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", true);
        out.put("action", plan.action().key);
        if (plan.source() != null) {
            out.put("source", plan.source());
        }
        if (plan.outPath() != null) {
            out.put("path", plan.outPath());
        }
        out.put("summary", plan.replacesValues() && skipped > 0
            ? plan.summary() + "（将改 " + changed + " 格，跳过 " + skipped + " 格公式）" : plan.summary());
        putLines(out, "preview", preview);
        out.put("changed", changed);
        out.put("skipped", skipped);
        if (doc != null) {
            out.set("doc", doc);
        }
        if (note != null) {
            out.put("note", note);
        }
        if (headerNote != null) {
            out.put("headerNote", headerNote);
        }
        return out;
    }

    private static String inspectMessage(String source, String format, InspectResult result) {
        int sheets = result.sheets() == null ? 0 : result.sheets().size();
        return switch (format) {
            case "xlsx" -> source + " 是 Excel：" + sheets + " 张工作表，共 " + result.cells() + " 个单元格。"
                + "动手改之前先看 sheets 里的表名和表头";
            case "docx" -> source + " 是 Word：" + result.paragraphs() + " 个段落";
            case "pptx" -> source + " 是 PPT：" + result.slides() + " 页";
            case "pdf" -> source + " 是 PDF：" + result.pages() + " 页";
            default -> source + " 是 " + format + " 文档";
        };
    }

    // ---------------------------------------------------------------- 做不了的话

    private String timedOutMessage() {
        String howLong = timeout.toMillis() < 1000 ? "不到 1 秒" : timeout.toSeconds() + " 秒";
        return "到了限时（" + howLong + "）还没做完，已经停下：这次没有执行，没有生成新文件，原件没动。"
            + "可以把文件拆小一点再试；确实需要更长时间，请找管理员调大限时";
    }

    private String busyMessage(int ahead) {
        return "文档工具箱现在忙：同时最多做 " + slots.max() + " 个，前面还有 " + ahead
            + " 个任务，等了一会儿还没排到。这次没有执行，没有生成新文件，原件没动。请过一会儿再试";
    }

    /** 引擎报的错翻成给模型 / 用户看的话：{@code path} 用来说清是哪个文件 */
    private static String docMessage(DocRequest request, DocException e) {
        String path = blankToNull(request.path()) == null ? "这份文件" : request.path().trim();
        return switch (e.code()) {
            case UNSUPPORTED -> path + " 这种格式文档工具箱处理不了：只认 .xlsx / .docx / .pptx / .pdf";
            case BAD_MAGIC, CORRUPT -> path + " 打不开：文件可能已损坏，或者只是把别的文件改成了这个后缀。"
                + "请让用户重新上传一份完好的";
            // 引擎的「展开后太大」那句自己已经带了出路，别再追加一句同样的话
            case TOO_LARGE -> "文件太大：" + e.getMessage()
                + (e.getMessage().contains("拆小") ? "" : "。把文件拆小一点再传（比如只保留要处理的那几张表 / 那几页）");
            case TIMEOUT, CANCELLED -> "处理没有做完（" + e.getMessage() + "）：这次没有生成新文件，原件没动";
            default -> e.getMessage();
        };
    }

    private static String docErrorType(DocException e) {
        return switch (e.code()) {
            case UNSUPPORTED -> "UNSUPPORTED";
            case TIMEOUT -> "TIMEOUT";
            case CANCELLED -> "CANCELLED";
            default -> "DENIED";
        };
    }

    private static String requireText(String raw, String what) {
        String s = blankToNull(raw);
        if (s == null) {
            throw new Refusal(what);
        }
        return s;
    }

    /** 改动说明：进文件名的那一段，只能是一小段文字 */
    private static String requireLabel(DocRequest req) {
        String label = req.outLabel() == null ? "" : req.outLabel().trim();
        if (label.isEmpty()) {
            throw new Refusal("另存的新文件要一句「改动说明」：用 out_label 写（比如「万元」「换成乙方」「副本」），"
                + "新文件就叫「原名-改动说明」");
        }
        if (label.startsWith(".") || LABEL_FORBIDDEN.matcher(label).find()) {
            throw new Refusal("改动说明（out_label）只能用文字、数字和空格，不能带 / \\ : * ? \" < > | 这些符号，"
                + "也不能以点开头");
        }
        if (label.length() > MAX_LABEL) {
            throw new Refusal("改动说明（out_label）太长了，最多 " + MAX_LABEL + " 个字");
        }
        return label;
    }

    /** 要处理的文档：会话文件夹里的相对路径、白名单内的四种文档之一 */
    private static String documentPath(String path) {
        if (path == null) {
            throw new Refusal("没说要处理哪个文件：path 填会话文件夹里的相对路径（文件名可以先问用户，或用 list_files 看）");
        }
        String rel = WorkspacePaths.normalizeReadPath(path);
        if (!WorkspacePaths.isDocument(rel)) {
            throw new Unsupported(rel + " 是纯文本文件，不是文档（文档指 Excel / Word / PPT / PDF）：读它用 read_file，"
                + "改它用 edit_file，不用文档工具箱");
        }
        return rel;
    }

    // ---------------------------------------------------------------- 小件

    /** 新文件名：「原名-改动说明.后缀」，落在原件所在的目录；没有原件（存成 Word）就叫「改动说明.docx」 */
    private static String outputName(String source, String label, String ext) {
        String stem = label.toLowerCase(Locale.ROOT).endsWith("." + ext) ? label.substring(0, label.length() - ext.length() - 1)
            : label;
        if (stem.isBlank()) {
            stem = "新文件";
        }
        if (source == null) {
            return WorkspacePaths.normalizeDocumentPath(stem + "." + ext);
        }
        int slash = source.lastIndexOf('/');
        String dir = slash < 0 ? "" : source.substring(0, slash + 1);
        String name = source.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        return WorkspacePaths.normalizeDocumentPath(dir + (dot > 0 ? name.substring(0, dot) : name) + "-" + stem + "." + ext);
    }

    private static Map<String, String> parseMapping(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Map<String, String> map = MAPPER.readValue(json, MAPPER.getTypeFactory()
                .constructMapType(Map.class, String.class, String.class));
            for (Map.Entry<String, String> entry : map.entrySet()) {
                if (entry.getValue() == null) {
                    throw new IllegalArgumentException("mapping 里每一项都要有新内容（\"原内容\":\"新内容\"）");
                }
            }
            return map;
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("mapping 不是合法的 JSON 对象：" + e.getMessage()
                + "。照 {\"原内容\":\"新内容\"} 的写法给");
        }
    }

    /** 新文件的前几行：抽一点文字、按行切开、留前几行 */
    private static List<String> head(DocumentEngine engine, byte[] bytes, String fileName) throws DocException {
        String text = engine.extractText(bytes, fileName, PREVIEW_CHARS);
        if (text.endsWith(TRUNC_MARK)) {
            text = text.substring(0, text.length() - TRUNC_MARK.length());
        }
        return clip(List.of(text.split("\n", -1)));
    }

    private static List<String> clip(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            String trimmed = line == null ? "" : line.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            out.add(trimmed.length() > PREVIEW_LINE_CHARS ? trimmed.substring(0, PREVIEW_LINE_CHARS) + "…" : trimmed);
            if (out.size() >= PREVIEW_ROWS) {
                break;
            }
        }
        return out;
    }

    private static void putLines(ObjectNode out, String field, List<String> lines) {
        ArrayNode array = out.putArray(field);
        if (lines != null) {
            for (String line : lines) {
                array.add(line);
            }
        }
    }

    private static void report(Consumer<String> progress, String text) {
        try {
            progress.accept(text);
        } catch (RuntimeException e) {
            // 进度报不出去（断连 / 回放后通道已关）不影响这次处理
        }
    }

    /** 账本收笔：没挂账本、或开笔失败（行 id 为 null）时什么都不做 */
    private void actionLedgerFinish(Long row, boolean ok, String summary) {
        if (actionLedger == null || row == null) {
            return;
        }
        actionLedger.finish(row, ok, summary, null);
    }

    /** 账本参数快照：文字类入参只留开头，长度照实给 */
    private static String argsJson(DocRequest req) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("action", String.valueOf(req.action()));
        putIfPresent(n, "path", req.path());
        putIfPresent(n, "out_label", req.outLabel());
        putIfPresent(n, "sheet", req.sheet());
        putIfPresent(n, "column", req.column());
        putIfPresent(n, "column_op", req.columnOp());
        if (req.factor() != null) {
            n.put("factor", req.factor());
        }
        if (req.decimals() != null) {
            n.put("decimals", req.decimals());
        }
        if (req.mapping() != null) {
            n.put("mappingSize", req.mapping().size());
        }
        putIfPresent(n, "new_header", req.newHeader());
        if (req.oldText() != null) {
            n.put("old_text", headOf(req.oldText()));
        }
        if (req.newText() != null) {
            n.put("new_text", headOf(req.newText()));
        }
        if (req.markdown() != null) {
            n.put("markdownLength", req.markdown().length());
        }
        if (req.maxChars() != null) {
            n.put("max_chars", req.maxChars());
        }
        if (req.offset() != null) {
            n.put("offset", req.offset());
        }
        if (req.firstRowIsData() != null) {
            n.put("first_row_is_data", req.firstRowIsData());
        }
        return n.toString();
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static String headOf(String text) {
        return text.length() > LEDGER_PREVIEW ? text.substring(0, LEDGER_PREVIEW) : text;
    }

    private static ObjectNode failureNode(String errorType, String message) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("ok", false);
        out.put("error", "ERROR");
        out.put("errorType", errorType);
        out.put("message", message);
        return out;
    }

    private static String failure(String errorType, String message) {
        return failureNode(errorType, message).toString();
    }

    private static String blankToNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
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

    private static String kindName(String ext) {
        return switch (ext) {
            case "docx" -> "Word";
            case "pptx" -> "PPT";
            case "pdf" -> "PDF";
            default -> "." + ext + " 文件";
        };
    }

    /** 数字的人话写法：10000.0 写成 10000，0.5 还是 0.5 */
    private static String number(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
}
