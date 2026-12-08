package com.smartdock.assistant.engine.doc;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 文档工具箱的发动机：文件字节进、文件字节出。
 * 四个固定动作——看结构（inspect）、改一列（setColumn）、替换文字（replaceText）、原样另存（saveAs），
 * 外加「Markdown 另存成 Word」（markdownToWord）和给助手读的文字抽取（extractText）。
 * 纯函数、无状态、线程安全，不碰 Spring、不碰盘上的业务目录；一个进程一个实例即可。
 */
public final class DocumentEngine {

    private static final Logger LOG = LoggerFactory.getLogger(DocumentEngine.class);

    /** 引擎认得的四种文件格式。 */
    public enum Format {
        /** Excel 工作簿（OOXML zip 容器）。 */
        XLSX,
        /** Word 文档（OOXML zip 容器）。 */
        DOCX,
        /** PowerPoint 演示文稿（OOXML zip 容器）。 */
        PPTX,
        /** PDF 文档。 */
        PDF;

        /** 按小写后缀认格式；不认识的返回 null。 */
        static Format fromSuffix(String lowerSuffix) {
            return switch (lowerSuffix) {
                case "xlsx" -> XLSX;
                case "docx" -> DOCX;
                case "pptx" -> PPTX;
                case "pdf" -> PDF;
                default -> null;
            };
        }

        /** 是不是 OOXML（zip）容器格式。 */
        boolean isOoXml() {
            return this != PDF;
        }
    }

    /** 处理上限（两道数据上限 + 一道时间上限），不可变。 */
    public record Limits(int maxFileBytes, long maxCells, int maxTextNodes, int maxOutputBytes, Duration timeout) {

        /** 紧凑构造：非法上限直接拒绝。 */
        public Limits {
            Objects.requireNonNull(timeout, "timeout 不能为空");
            if (maxFileBytes <= 0) {
                throw new IllegalArgumentException("maxFileBytes 必须为正数");
            }
            if (maxCells <= 0) {
                throw new IllegalArgumentException("maxCells 必须为正数");
            }
            if (maxTextNodes <= 0) {
                throw new IllegalArgumentException("maxTextNodes 必须为正数");
            }
            if (maxOutputBytes <= 0) {
                throw new IllegalArgumentException("maxOutputBytes 必须为正数");
            }
            if (timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout 必须是正时长");
            }
        }

        /** 默认上限：文件 10 MB、200 万单元格、50 万文本节点、产出 10 MB、限时 60 秒。 */
        public static Limits defaults() {
            return new Limits(10 * 1024 * 1024, 2_000_000L, 500_000, 10 * 1024 * 1024, Duration.ofSeconds(60));
        }

        /** 只换限时的副本（管理员在系统参数里改了 {@code assistant.doc.timeout-seconds} 时用；其余上限不动）。 */
        public Limits withTimeout(Duration newTimeout) {
            return new Limits(maxFileBytes, maxCells, maxTextNodes, maxOutputBytes, newTimeout);
        }
    }

    /** 唯一的异常类型：code 给程序判分支，message 是给人看的中文。 */
    public static final class DocException extends Exception {

        /** 错误码。 */
        public enum Code {
            /** 后缀不在支持范围。 */
            UNSUPPORTED,
            /** 后缀和文件内容（魔数）对不上。 */
            BAD_MAGIC,
            /** 文件或解压内容超过上限。 */
            TOO_LARGE,
            /** 超过限时。 */
            TIMEOUT,
            /** 找不到目标（工作表 / 列）。 */
            NOT_FOUND,
            /** 调用参数不合法。 */
            BAD_ARGUMENT,
            /** 文件损坏，或不是合法的该格式文件。 */
            CORRUPT,
            /** 调用方线程的中断标记被置位，主动取消。 */
            CANCELLED
        }

        private final Code code;

        /** 用错误码 + 中文说明构造。 */
        public DocException(Code code, String message) {
            super(message);
            this.code = code;
        }

        /** 同上，可带底层原因（只进日志，不进用户文案）。 */
        public DocException(Code code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        /** 错误码。 */
        public Code code() {
            return code;
        }
    }

    /** 处理的截止时间：动作开始时起算；大循环里定期 checkpoint，超时抛 TIMEOUT、被中断抛 CANCELLED。 */
    static final class Deadline {

        private final long deadlineNanos;
        private final long limitMillis;

        Deadline(Duration timeout) {
            this.limitMillis = timeout.toMillis();
            this.deadlineNanos = System.nanoTime() + timeout.toNanos();
        }

        /** 定期调：超时抛 TIMEOUT；中断标记被置位抛 CANCELLED。 */
        void checkpoint() throws DocException {
            if (Thread.currentThread().isInterrupted()) {
                throw new DocException(DocException.Code.CANCELLED, "任务已被取消（收到中断信号）");
            }
            if (System.nanoTime() - deadlineNanos > 0) {
                throw new DocException(DocException.Code.TIMEOUT, "处理超时（限时 " + limitMillis + " 毫秒）");
            }
        }
    }

    private final Limits limits;

    /** 构造：传入上限；一个进程一个实例即可（实例无状态、线程安全）。 */
    public DocumentEngine(Limits limits) {
        this.limits = Objects.requireNonNull(limits, "limits 不能为空");
    }

    /** 每个动作开始时新建一个截止时间（动作耗时从这里起算）。 */
    private Deadline deadline() {
        return new Deadline(limits.timeout());
    }

    // ------------------------------------------------------------------
    // 认格式
    // ------------------------------------------------------------------

    /**
     * 认格式：先看文件名后缀，再看文件头魔数；两者对不上抛 BAD_MAGIC，后缀不在四种之内抛 UNSUPPORTED。
     */
    public Format detect(byte[] in, String fileName) throws DocException {
        return checkInput(in, fileName).format();
    }

    // ------------------------------------------------------------------
    // 看结构
    // ------------------------------------------------------------------

    /** 看结构：xlsx 出每张表的概览，docx 出标题与段落数，pptx 出页数与每页标题，pdf 出页数与首页摘要。 */
    public InspectResult inspect(byte[] in, String fileName) throws DocException {
        Input s = checkInput(in, fileName);
        Deadline dl = deadline();
        LOG.debug("inspect：{}（{} 字节）", fileName, in.length);
        return switch (s.format()) {
            case XLSX -> XlsxOps.inspect(in, limits, dl);
            case DOCX -> OfficeXmlOps.inspectDocx(in, limits, dl);
            case PPTX -> OfficeXmlOps.inspectPptx(in, limits, dl);
            case PDF -> PdfOps.inspect(in, dl);
        };
    }

    // ------------------------------------------------------------------
    // 改一列（只对 xlsx）
    // ------------------------------------------------------------------

    /** 改一列（只对 xlsx）：divide / multiply / replace_map / rename_header 四种固定动作。 */
    public EditResult setColumn(byte[] in, String fileName, ColumnEdit edit) throws DocException {
        Input s = checkInput(in, fileName);
        if (s.format() != Format.XLSX) {
            throw new DocException(DocException.Code.UNSUPPORTED,
                "改一列只支持 .xlsx 文件，当前是 ." + s.suffix() + "；PDF 不许改，Word/PPT 请用「替换文字」");
        }
        if (edit == null) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "缺少编辑指令（ColumnEdit）");
        }
        Deadline dl = deadline();
        LOG.debug("setColumn：{} op={}", fileName, edit.op());
        return XlsxOps.setColumn(in, fileName, edit, limits, dl);
    }

    // ------------------------------------------------------------------
    // 替换文字
    // ------------------------------------------------------------------

    /** 替换文字（xlsx / docx / pptx；PDF 不许改，抛 UNSUPPORTED）。全部出现处都换、区分大小写、字面匹配。 */
    public EditResult replaceText(byte[] in, String fileName, String oldText, String newText) throws DocException {
        Input s = checkInput(in, fileName);
        if (s.format() == Format.PDF) {
            throw new DocException(DocException.Code.UNSUPPORTED,
                "PDF 是排版定死的格式，本引擎不改它的文字；可以先用「把要点另存成 Word」导出，再在 Word 上改");
        }
        if (oldText == null || oldText.isEmpty()) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "要替换的原文字（oldText）不能为空");
        }
        if (newText == null) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "新文字（newText）不能为 null（想删掉原文字请传空字符串）");
        }
        Deadline dl = deadline();
        LOG.debug("replaceText：{}（{} 字节）", fileName, in.length);
        return switch (s.format()) {
            case XLSX -> XlsxOps.replaceText(in, fileName, oldText, newText, limits, dl);
            case DOCX -> OfficeXmlOps.replaceTextDocx(in, fileName, oldText, newText, limits, dl);
            case PPTX -> OfficeXmlOps.replaceTextPptx(in, fileName, oldText, newText, limits, dl);
            default -> throw new IllegalStateException("不可达分支");
        };
    }

    // ------------------------------------------------------------------
    // 原样另存
    // ------------------------------------------------------------------

    /** 原样另存：不重新编码，字节原样返回，只校验新名字（后缀必须与源一致）和上限。 */
    public EditResult saveAs(byte[] in, String fileName, String outName) throws DocException {
        Input s = checkInput(in, fileName);
        if (outName == null || outName.isBlank()) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "缺少另存的新文件名");
        }
        int dot = outName.lastIndexOf('.');
        if (dot <= 0 || dot == outName.length() - 1) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "新文件名必须带后缀，例如「结果.xlsx」");
        }
        String outSuffix = outName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!outSuffix.equals(s.suffix())) {
            throw new DocException(DocException.Code.BAD_ARGUMENT,
                "另存的后缀要和源文件一致：源是 ." + s.suffix() + "，新名字后缀却是 ." + outSuffix);
        }
        if (in.length > limits.maxOutputBytes()) {
            throw new DocException(DocException.Code.TOO_LARGE,
                "另存内容超过产出上限（" + kb(limits.maxOutputBytes()) + "），当前 " + kb(in.length));
        }
        return new EditResult(in, outName, s.format(), 1, 0,
            "原样另存为 " + outName + "（内容一个字节没动，" + kb(in.length) + "）", List.of());
    }

    // ------------------------------------------------------------------
    // Markdown → Word
    // ------------------------------------------------------------------

    /** 把 Markdown 另存成 Word（.docx）：支持 #–### 标题、空行分段、两种列表、**粗体**、GFM 管道表格。 */
    public EditResult markdownToWord(String markdown, String outName) throws DocException {
        if (markdown == null) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "缺少 Markdown 内容");
        }
        if (outName == null || outName.isBlank() || !outName.toLowerCase(Locale.ROOT).endsWith(".docx")) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "另存成 Word 的新文件名必须以 .docx 结尾");
        }
        Deadline dl = deadline();
        LOG.debug("markdownToWord：{}（{} 字符）", outName, markdown.length());
        byte[] out = MarkdownDocxWriter.write(markdown, limits, dl);
        return new EditResult(out, outName, Format.DOCX, 1, 0,
            "已把 Markdown 另存为 Word：" + outName + "（" + kb(out.length) + "）", List.of());
    }

    // ------------------------------------------------------------------
    // 抽文字
    // ------------------------------------------------------------------

    /** 抽文字（给助手读）：超过 maxChars 按字符截断并在末尾加「…（已截断）」；边抽边数，不先抽完再截。 */
    public String extractText(byte[] in, String fileName, int maxChars) throws DocException {
        Input s = checkInput(in, fileName);
        if (maxChars <= 0) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "maxChars 必须是正整数");
        }
        Deadline dl = deadline();
        LOG.debug("extractText：{}（上限 {} 字符）", fileName, maxChars);
        return switch (s.format()) {
            case XLSX -> XlsxOps.extractText(in, maxChars, limits, dl);
            case DOCX -> OfficeXmlOps.extractDocx(in, maxChars, limits, dl);
            case PPTX -> OfficeXmlOps.extractPptx(in, maxChars, limits, dl);
            case PDF -> PdfOps.extractText(in, maxChars, dl);
        };
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /** 输入检查的中间结果：格式 + 归一化后缀。 */
    private record Input(Format format, String suffix) {
    }

    /** 顺序：先参数、再大小、再后缀、再魔数（大小在魔数之前，防先解析炸弹）。 */
    private Input checkInput(byte[] in, String fileName) throws DocException {
        if (in == null || in.length == 0) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "文件内容为空");
        }
        if (fileName == null || fileName.isBlank()) {
            throw new DocException(DocException.Code.BAD_ARGUMENT, "缺少文件名");
        }
        if (in.length > limits.maxFileBytes()) {
            throw new DocException(DocException.Code.TOO_LARGE,
                "文件超过大小上限（" + kb(limits.maxFileBytes()) + "），当前 " + kb(in.length));
        }
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            throw new DocException(DocException.Code.UNSUPPORTED,
                "不认识这个文件名（没有后缀）：「" + fileName + "」，只支持 .xlsx / .docx / .pptx / .pdf");
        }
        String suffix = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        Format f = Format.fromSuffix(suffix);
        if (f == null) {
            throw new DocException(DocException.Code.UNSUPPORTED,
                "不支持的文件后缀 ." + suffix + "，只支持 .xlsx / .docx / .pptx / .pdf");
        }
        boolean magicOk;
        if (f == Format.PDF) {
            magicOk = in.length >= 5 && in[0] == '%' && in[1] == 'P' && in[2] == 'D' && in[3] == 'F' && in[4] == '-';
        } else {
            magicOk = in.length >= 4 && in[0] == 'P' && in[1] == 'K' && in[2] == 0x03 && in[3] == 0x04;
        }
        if (!magicOk) {
            throw new DocException(DocException.Code.BAD_MAGIC,
                "文件内容和后缀 ." + suffix + " 对不上（文件可能已损坏，或被人改了后缀）");
        }
        return new Input(f, suffix);
    }

    /** 字节数的人话表示（用于给用户看的文案）。 */
    static String kb(long bytes) {
        if (bytes >= 1024 * 1024) {
            return Math.round(bytes / (1024.0 * 1024.0) * 10) / 10.0 + " MB";
        }
        return Math.round(bytes / 1024.0 * 10) / 10.0 + " KB";
    }
}
