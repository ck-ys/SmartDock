package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * xlsx 的全部动作。读走共享字符串 + 逐行流式解析；改只重写涉及的那几个 XML 条目，
 * 其它 zip 条目原样拷贝（保真铁律）；数字运算用 BigDecimal 精确算，不用浮点硬凑。
 */
final class XlsxOps {

    private static final String WORKBOOK_ENTRY = "xl/workbook.xml";
    private static final String RELS_ENTRY = "xl/_rels/workbook.xml.rels";
    private static final String SHARED_ENTRY = "xl/sharedStrings.xml";
    private static final String SHEETS_PREFIX = "xl/worksheets/";
    private static final int MAX_COLUMNS = 16384;

    private XlsxOps() {
    }

    /** 一张表在 zip 里的位置。 */
    private record SheetRef(String name, String path) {
    }

    /** 工作簿骨架：表名 → zip 条目路径，顺序就是 Excel 里的表顺序。 */
    private record BookModel(List<SheetRef> sheets) {
    }

    /** 行访问器：cells 是 1 起算列号 → 显示值；返回 false 停止遍历。 */
    private interface RowSink {
        boolean row(int rowNo, TreeMap<Integer, String> cells) throws DocumentEngine.DocException;
    }

    // ------------------------------------------------------------------
    // 看结构
    // ------------------------------------------------------------------

    static InspectResult inspect(byte[] zipBytes, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        BookModel model = readModel(entries);
        SharedStrings sst = parseSharedStrings(entries);
        List<SheetView> views = new ArrayList<>();
        List<String> sample = new ArrayList<>();
        long[] counter = {0};
        for (int i = 0; i < model.sheets().size(); i++) {
            SheetRef ref = model.sheets().get(i);
            byte[] sheetXml = entries.get(ref.path());
            if (sheetXml == null) {
                throw corrupt("工作表「" + ref.name() + "」的内容缺失（" + ref.path() + "）");
            }
            boolean first = i == 0;
            int[] firstRow = {0};
            int[] lastRow = {0};
            int[] maxCol = {0};
            List<String> headers = new ArrayList<>();
            forEachRow(sheetXml, sst, limits, dl, counter, (rowNo, cells) -> {
                if (firstRow[0] == 0) {
                    firstRow[0] = rowNo;
                    for (int c = 1; c <= Math.min(50, cells.isEmpty() ? 0 : cells.lastKey()); c++) {
                        headers.add(cells.getOrDefault(c, ""));
                    }
                }
                lastRow[0] = rowNo;
                maxCol[0] = Math.max(maxCol[0], cells.isEmpty() ? 0 : cells.lastKey());
                if (first && sample.size() < 8) {
                    sample.add(joinRow(cells));
                }
                return true;
            });
            views.add(new SheetView(ref.name(), firstRow[0], lastRow[0], maxCol[0], headers));
            dl.checkpoint();
        }
        return new InspectResult(DocumentEngine.Format.XLSX, views, List.of(), 0, 0, 0, counter[0], sample);
    }

    // ------------------------------------------------------------------
    // 抽文字
    // ------------------------------------------------------------------

    static String extractText(byte[] zipBytes, int maxChars, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        BookModel model = readModel(entries);
        SharedStrings sst = parseSharedStrings(entries);
        TextBudget budget = new TextBudget(maxChars);
        long[] counter = {0};
        boolean[] stop = {false};
        for (SheetRef ref : model.sheets()) {
            byte[] sheetXml = entries.get(ref.path());
            if (sheetXml == null) {
                throw corrupt("工作表「" + ref.name() + "」的内容缺失（" + ref.path() + "）");
            }
            stop[0] = false;
            forEachRow(sheetXml, sst, limits, dl, counter, (rowNo, cells) -> {
                if (cells.isEmpty()) {
                    return true;
                }
                if (budget.length() > 0) {
                    budget.add("\n");
                }
                if (!budget.add(joinRow(cells))) {
                    stop[0] = true;
                    return false;
                }
                return true;
            });
            if (stop[0]) {
                break;
            }
            dl.checkpoint();
        }
        return budget.result();
    }

    // ------------------------------------------------------------------
    // 改一列
    // ------------------------------------------------------------------

    static EditResult setColumn(byte[] zipBytes, String fileName, ColumnEdit edit,
                                DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        String op = normalizeOp(edit.op());
        Double by = validateBy(op, edit.by());
        int decimals = validateDecimals(edit.decimals());
        Map<String, String> map = op.equals("replace_map") ? requireMap(edit.map()) : null;
        String newHeader = op.equals("rename_header") ? requireNewHeader(edit.newHeader()) : null;

        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        BookModel model = readModel(entries);
        int sheetIdx = resolveSheet(edit.sheet(), model);
        SheetRef ref = model.sheets().get(sheetIdx);
        byte[] sheetXml = entries.get(ref.path());
        if (sheetXml == null) {
            throw corrupt("工作表「" + ref.name() + "」的内容缺失（" + ref.path() + "）");
        }
        SharedStrings sst = parseSharedStrings(entries);

        int[] headerRowNo = {1};
        boolean[] byHeader = {false};
        String[] headerNote = {null};
        int colIdx = resolveColumn(edit.column(), sheetXml, sst, limits, dl, headerRowNo, byHeader, headerNote);
        // 第一行是不是数据（没有表头的表）：调用方明说才算；按表头文字找到列的时候第一行一定就是表头
        boolean firstRowIsData = edit.firstRowIsData() != null && edit.firstRowIsData();
        if (firstRowIsData && byHeader[0]) {
            throw badArgument("这一列是按表头文字「" + edit.column() + "」找到的，第一行就是表头——不能再把第一行当数据"
                + "（firstRowIsData）");
        }
        if (firstRowIsData && op.equals("rename_header")) {
            throw badArgument("这张表第一行是数据（firstRowIsData），没有表头可改");
        }

        CellEditor editor = new CellEditor(op, colIdx, headerRowNo[0], by, decimals, map, newHeader, sst, limits, dl,
            firstRowIsData, byHeader[0]);
        byte[] newSheetXml = editor.run(sheetXml);
        int changed = editor.changed;
        int skipped = editor.skipped;

        byte[] outZip = zipBytes;
        if (changed > 0) {
            outZip = ZipPipe.edit(zipBytes, dl, (name, data) -> name.equals(ref.path()) ? newSheetXml : null);
        }
        // 一格都没改时 newSheetXml 是 null（整份表 XML 原样保留）：预览看原来那份，不能空指针
        // （目标列没有能算的格子、或者算了数值没变，都是正常结果，不是异常）
        List<String> preview = firstRows(newSheetXml != null ? newSheetXml : sheetXml, sst, 8, limits, dl);
        // 只陈述事实和两种可能；「下一步怎么做」由调用方按它自己的参数名补（引擎不知道调用方的入参长什么样）
        String note = editor.headerNumericText == null ? null
            : "注意：这张表第一行在「" + edit.column() + "」列上的格子里是数字（" + editor.headerNumericText + "），"
                + "按表头处理、没有动它——它可能是数字表头（比如年份），也可能这张表根本没有表头、第一行就是数据";
        return new EditResult(outZip, fileName, DocumentEngine.Format.XLSX, changed, skipped,
            summary(op, ref.name(), edit.column(), by, newHeader, changed, skipped), preview, note, headerNote[0]);
    }

    /** 逐格决策的流式编辑器：只重写目标列的 `<c>` 节点，其余字节原样照抄。 */
    private static final class CellEditor {
        private final String op;
        private final int colIdx;
        private final int headerRowNo;
        private final Double by;
        private final int decimals;
        private final Map<String, String> map;
        private final String newHeader;
        private final SharedStrings sst;
        private final DocumentEngine.Limits limits;
        private final DocumentEngine.Deadline dl;
        /** 第一行是不是数据（调用方明说；见 {@link ColumnEdit#firstRowIsData()}） */
        private final boolean firstRowIsData;
        /** 这一列是不是按表头文字找到的（是的话第一行一定就是表头，不用提醒） */
        private final boolean byHeader;
        private int changed;
        private int skipped;
        /** 表头那一行的目标格是数字时记下它的写法（要提醒调用方：可能是没有表头的表）；没遇到 = null */
        private String headerNumericText;

        CellEditor(String op, int colIdx, int headerRowNo, Double by, int decimals, Map<String, String> map,
                   String newHeader, SharedStrings sst, DocumentEngine.Limits limits, DocumentEngine.Deadline dl,
                   boolean firstRowIsData, boolean byHeader) {
            this.op = op;
            this.colIdx = colIdx;
            this.headerRowNo = headerRowNo;
            this.by = by;
            this.decimals = decimals;
            this.map = map;
            this.newHeader = newHeader;
            this.sst = sst;
            this.limits = limits;
            this.dl = dl;
            this.firstRowIsData = firstRowIsData;
            this.byHeader = byHeader;
        }

        /** 流式重建整份表 XML；一个格子都没改返回 null（原样保留）。 */
        byte[] run(byte[] xml) throws DocumentEngine.DocException {
            XmlSlice xs = new XmlSlice(xml);
            ByteArrayOutputStream out = new ByteArrayOutputStream(xml.length);
            int copyPos = 0;
            boolean touched = false;
            int rowNo = 0;
            int prevRowNo = 0;
            int colCursor = 0;
            boolean inCell = false;
            int cellStart = 0;
            int cellOpenEnd = 0;
            int curCol = -1;
            String tAttr = "n";
            boolean hasFormula = false;
            boolean inV = false;
            boolean inIs = false;
            boolean inT = false;
            StringBuilder vText = null;
            StringBuilder isText = null;
            long tokens = 0;
            long cells = 0;
            XmlSlice.Tok t;
            while ((t = xs.next()) != null) {
                if (++tokens % 4096 == 0) {
                    dl.checkpoint();
                }
                if (t.kind == XmlSlice.T_TEXT) {
                    if (inT) {
                        isText.append(xs.tokenText(t));
                    } else if (inV && vText != null) {
                        vText.append(xs.tokenText(t));
                    }
                    continue;
                }
                if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                    String local = t.local();
                    boolean selfClosed = t.kind == XmlSlice.T_EMPTY;
                    if (local.equals("row")) {
                        String r = xs.attr(t, "r");
                        rowNo = r != null && isDigits(r) ? Integer.parseInt(r) : prevRowNo + 1;
                        colCursor = 0;
                    } else if (local.equals("c")) {
                        // 编辑路也数格子（2026-12-06 实测补的漏洞：原来只有「看结构 / 读文字」那条路数，
                        // 超限的表照样能改，几个任务同时改就把堆吃光）。数的是这张表的格子——内存吃在哪张表就数哪张表
                        // （「看结构」那条路数的是整本）
                        if (++cells > limits.maxCells()) {
                            throw tooLarge("单元格总数超过上限 " + limits.maxCells());
                        }
                        inCell = !selfClosed;
                        cellStart = t.start;
                        cellOpenEnd = t.end;
                        hasFormula = false;
                        inV = false;
                        inIs = false;
                        inT = false;
                        vText = null;
                        isText = null;
                        String ref = xs.attr(t, "r");
                        curCol = ref != null ? colFromRef(ref) : colCursor + 1;
                        colCursor = curCol;
                        String ta = xs.attr(t, "t");
                        tAttr = ta == null ? "n" : ta;
                        if (selfClosed) {
                            byte[] replacement = finishCell(xml, cellStart, cellOpenEnd, curCol, rowNo,
                                tAttr, hasFormula, vText, isText);
                            if (replacement != null) {
                                XmlSlice.write(out, xml, copyPos, cellStart);
                                XmlSlice.writeBytes(out, replacement);
                                copyPos = t.end;
                                touched = true;
                            }
                        }
                    } else if (inCell && local.equals("f")) {
                        hasFormula = true;
                    } else if (inCell && local.equals("v")) {
                        inV = !selfClosed;
                        if (vText == null) {
                            vText = new StringBuilder();
                        }
                    } else if (inCell && local.equals("is")) {
                        inIs = !selfClosed;
                        if (isText == null) {
                            isText = new StringBuilder();
                        }
                    } else if (inCell && local.equals("t") && inIs) {
                        inT = !selfClosed;
                    }
                    continue;
                }
                if (t.kind == XmlSlice.T_CLOSE) {
                    String local = t.local();
                    if (local.equals("t") && inT) {
                        inT = false;
                    } else if (local.equals("v") && inV) {
                        inV = false;
                    } else if (local.equals("is") && inIs) {
                        inIs = false;
                        inT = false;
                    } else if (local.equals("c") && inCell) {
                        inCell = false;
                        byte[] replacement = finishCell(xml, cellStart, cellOpenEnd, curCol, rowNo,
                            tAttr, hasFormula, vText, isText);
                        if (replacement != null) {
                            XmlSlice.write(out, xml, copyPos, cellStart);
                            XmlSlice.writeBytes(out, replacement);
                            copyPos = t.end;
                            touched = true;
                        }
                    } else if (local.equals("row")) {
                        prevRowNo = rowNo;
                    }
                }
            }
            if (!touched) {
                return null;
            }
            XmlSlice.write(out, xml, copyPos, xml.length);
            return out.toByteArray();
        }

        /** 目标列的 `<c>` 结算：返回替换后的整节字节（含开标签）；不动返回 null。 */
        private byte[] finishCell(byte[] xml, int cellStart, int cellOpenEnd, int curCol, int rowNo,
                                  String tAttr, boolean hasFormula,
                                  StringBuilder vText, StringBuilder isText) throws DocumentEngine.DocException {
            if (curCol != colIdx) {
                return null;
            }
            // 表头那一行不是数据：改表头只在这里做；另外三种数据动作都不碰它、也不把它算进「跳过」
            // （数字表头——比如年份 2024——更不能当成数据来除；2026-12-06 接进文档工具箱时发现）。
            // 没有表头的表由调用方明说（firstRowIsData），第一行才按数据走下面的逻辑
            if (rowNo == headerRowNo && !firstRowIsData) {
                if (!op.equals("rename_header")) {
                    // 表头那一格是数字：按列字母 / 序号找到的列，这一格可能是数字表头、也可能这张表根本没有表头
                    // ——记下来提醒调用方（按表头文字找到的列不会有这个疑问）
                    if (!byHeader && "n".equals(tAttr) && !hasFormula && vText != null && !vText.isEmpty()) {
                        headerNumericText = vText.toString().trim();
                    }
                    return null;
                }
                changed++;
                return inlineCellBytes(xml, cellStart, cellOpenEnd, newHeader);
            }
            if (op.equals("rename_header")) {
                return null; // 改表头只动表头那一格，数据行一格都不碰
            }
            boolean numericLiteral = "n".equals(tAttr) && !hasFormula && vText != null && !vText.isEmpty();
            if (op.equals("divide") || op.equals("multiply")) {
                if (!numericLiteral) {
                    skipped++;
                    return null;
                }
                String oldText = vText.toString().trim();
                BigDecimal num;
                try {
                    num = new BigDecimal(oldText);
                } catch (NumberFormatException nfe) {
                    skipped++;
                    return null;
                }
                BigDecimal result = op.equals("divide")
                    ? num.divide(BigDecimal.valueOf(by), decimals, RoundingMode.HALF_UP)
                    : num.multiply(BigDecimal.valueOf(by)).setScale(decimals, RoundingMode.HALF_UP);
                String newText = result.stripTrailingZeros().toPlainString();
                if (newText.equals(oldText)) {
                    return null;
                }
                changed++;
                return numericCellBytes(xml, cellStart, cellOpenEnd, newText);
            }
            // replace_map：按显示值精确匹配键
            if (vText == null && isText == null) {
                return null;
            }
            String display = displayOf(tAttr, vText, isText, sst);
            String key = null;
            for (String k : map.keySet()) {
                if (display.trim().equals(k.trim())) {
                    key = k;
                    break;
                }
            }
            if (key == null) {
                return null;
            }
            // 解析时已识别 <f>。缓存值只用来统计命中的公式，不能用对照表里的新值覆盖公式。
            if (hasFormula) {
                skipped++;
                return null;
            }
            String newVal = map.get(key);
            if (numericLiteral && parsesAsNumber(newVal)) {
                changed++;
                return numericCellBytes(xml, cellStart, cellOpenEnd,
                    new BigDecimal(newVal.trim()).stripTrailingZeros().toPlainString());
            }
            changed++;
            return inlineCellBytes(xml, cellStart, cellOpenEnd, newVal);
        }

        /** 数值写法：开标签原样 + `<v>新数</v></c>`（样式索引等属性一个不动）。 */
        private byte[] numericCellBytes(byte[] xml, int cellStart, int cellOpenEnd, String num) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(cellOpenEnd - cellStart + num.length() + 16);
            XmlSlice.write(out, xml, cellStart, cellOpenEnd);
            XmlSlice.writeBytes(out, ("<v>" + num + "</v></c>").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        }

        /** 文字写法：开标签的类型改成 inlineStr（没有 t 属性就补上）+ `<is><t>`（首尾带空格补 xml:space）。 */
        private byte[] inlineCellBytes(byte[] xml, int cellStart, int cellOpenEnd, String value) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(cellOpenEnd - cellStart + value.length() + 32);
            byte[] openTag = XmlSlice.tagWithAttrValue(xml, cellStart, cellOpenEnd, "t", "inlineStr");
            XmlSlice.writeBytes(out, openTag);
            boolean preserve = !value.equals(value.trim());
            XmlSlice.writeBytes(out, ("<is><t" + (preserve ? " xml:space=\"preserve\"" : "") + ">"
                + new String(XmlSlice.encodeText(value), StandardCharsets.UTF_8)
                + "</t></is></c>").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        }
    }

    /** 新值能不能当数字写。 */
    private static boolean parsesAsNumber(String s) {
        if (s == null || s.isBlank()) {
            return false;
        }
        try {
            new BigDecimal(s.trim());
            return true;
        } catch (NumberFormatException nfe) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 替换文字（xlsx 口径：sharedStrings 的 <t> + 表里的 inlineStr）
    // ------------------------------------------------------------------

    /**
     * 表格里一处都没换到时的提示（第二轮多审代 m4 席 P2-9，只对 xlsx）：替换是一段文字一段文字地找的，
     * 而一格里格式不同的字（前半截加粗）在文件里本来就存成几段——跨段的词搜不到。不提这一句，
     * 模型 / 用户会以为表里没有这个词。Word / PPT 的替换是跨段匹配的，没有这回事。
     */
    private static final String SPLIT_RUN_HINT =
        "Excel 会把一格里格式不同的字拆成几段存（比如「2024」加粗、「年」不加粗），表格里的替换只在一段之内找，"
            + "跨段的词搜不到；可以只搜其中一段试试";

    static EditResult replaceText(byte[] zipBytes, String fileName, String oldText, String newText,
                                  DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        long[] count = {0};
        long[] nodes = {0};
        byte[] out = ZipPipe.edit(zipBytes, dl, (name, data) -> {
            boolean shared = name.equals(SHARED_ENTRY);
            boolean sheet = name.startsWith(SHEETS_PREFIX) && name.endsWith(".xml");
            if (!shared && !sheet) {
                return null;
            }
            return TextReplacer.replacePerNode(data, oldText, newText, "t", count, nodes,
                limits.maxTextNodes(), dl);
        });
        return replaceResult(count, out, zipBytes, fileName, DocumentEngine.Format.XLSX, oldText, newText);
    }

    /** 替换动作的统一收口：一处都没换到时输出字节原样返回。 */
    private static EditResult replaceResult(long[] count, byte[] out, byte[] original, String fileName,
                                            DocumentEngine.Format format, String oldText, String newText) {
        if (count[0] == 0) {
            // 一处都没换到：引擎只陈述事实和一种可能（SPLIT_RUN_HINT），下一步由调用方按自己的参数说
            return new EditResult(original, fileName, format, 0, 0,
                "全文替换：没找到要替换的文字（" + oldText + "）", List.of(), SPLIT_RUN_HINT);
        }
        int changed = (int) Math.min(count[0], Integer.MAX_VALUE);
        return new EditResult(out, fileName, format, changed, 0,
            "全文替换「" + oldText + "」→「" + newText + "」：改 " + count[0] + " 处", List.of());
    }

    // ------------------------------------------------------------------
    // 工作簿骨架与共享字符串
    // ------------------------------------------------------------------

    /** 读 workbook.xml + 关系表，得到表名 → zip 条目路径。 */
    private static BookModel readModel(Map<String, byte[]> entries) throws DocumentEngine.DocException {
        byte[] wb = entries.get(WORKBOOK_ENTRY);
        if (wb == null) {
            throw corrupt("不是合法的 xlsx：缺少 " + WORKBOOK_ENTRY);
        }
        Map<String, String> relMap = new HashMap<>();
        byte[] rels = entries.get(RELS_ENTRY);
        if (rels != null) {
            XmlSlice xs = new XmlSlice(rels);
            XmlSlice.Tok t;
            while ((t = xs.next()) != null) {
                if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                    if (t.local().equals("Relationship")) {
                        String id = xs.attr(t, "Id");
                        String target = xs.attr(t, "Target");
                        String mode = xs.attr(t, "TargetMode");
                        if (id != null && target != null && !"External".equals(mode)) {
                            relMap.put(id, target);
                        }
                    }
                }
            }
        }
        List<SheetRef> sheets = new ArrayList<>();
        XmlSlice xs = new XmlSlice(wb);
        XmlSlice.Tok t;
        while ((t = xs.next()) != null) {
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                if (t.local().equals("sheet")) {
                    String name = xs.attr(t, "name");
                    String rid = xs.attr(t, "id");
                    String target = rid == null ? null : relMap.get(rid);
                    if (name != null && target != null) {
                        String path = target.startsWith("/") ? target.substring(1) : "xl/" + target;
                        sheets.add(new SheetRef(name, path));
                    }
                }
            }
        }
        if (sheets.isEmpty()) {
            throw corrupt("workbook.xml 里没有工作表，文件可能已损坏");
        }
        return new BookModel(sheets);
    }

    /** 共享字符串表：每个 `<si>` 里所有 `<t>` 拼成一条；没有这个条目就返回空表。 */
    private static SharedStrings parseSharedStrings(Map<String, byte[]> entries)
            throws DocumentEngine.DocException {
        byte[] xml = entries.get(SHARED_ENTRY);
        if (xml == null) {
            return new SharedStrings(new String[0]);
        }
        List<String> items = new ArrayList<>();
        XmlSlice xs = new XmlSlice(xml);
        StringBuilder piece = null;
        StringBuilder current = null;
        XmlSlice.Tok t;
        while ((t = xs.next()) != null) {
            if (t.kind == XmlSlice.T_MISC) {
                continue;
            }
            if (t.kind == XmlSlice.T_TEXT) {
                if (piece != null) {
                    piece.append(xs.tokenText(t));
                }
                continue;
            }
            String local = t.local();
            if (t.kind == XmlSlice.T_OPEN && local.equals("t")) {
                piece = new StringBuilder();
            } else if (t.kind == XmlSlice.T_CLOSE && local.equals("t") && piece != null) {
                if (current == null) {
                    current = new StringBuilder();
                }
                current.append(piece);
                piece = null;
            } else if (t.kind == XmlSlice.T_CLOSE && local.equals("si")) {
                items.add(current == null ? "" : current.toString());
                current = null;
                piece = null;
            }
        }
        return new SharedStrings(items.toArray(new String[0]));
    }

    /** 共享字符串表（t="s" 的下标 → 文字）。 */
    private static final class SharedStrings {
        private final String[] items;

        SharedStrings(String[] items) {
            this.items = items;
        }

        String get(int i) throws DocumentEngine.DocException {
            if (i < 0 || i >= items.length) {
                throw corrupt("共享字符串下标越界：" + i);
            }
            return items[i];
        }
    }

    // ------------------------------------------------------------------
    // 行级流式解析（inspect / extract / 表头定位 / preview 共用）
    // ------------------------------------------------------------------

    /** 顺序过一张表的行；cellCounter[0] 累计单元格总数，超 maxCells 抛 TOO_LARGE。 */
    private static void forEachRow(byte[] sheetXml, SharedStrings sst, DocumentEngine.Limits limits,
                                   DocumentEngine.Deadline dl, long[] cellCounter, RowSink sink)
            throws DocumentEngine.DocException {
        XmlSlice xs = new XmlSlice(sheetXml);
        TreeMap<Integer, String> cells = new TreeMap<>();
        int rowNo = 0;
        int prevRowNo = 0;
        int colCursor = 0;
        boolean rowOpen = false;
        boolean inCell = false;
        int curCol = -1;
        String tAttr = "n";
        StringBuilder vText = null;
        StringBuilder isText = null;
        boolean inIs = false;
        boolean inT = false;
        long tokens = 0;
        XmlSlice.Tok t;
        while ((t = xs.next()) != null) {
            if (++tokens % 4096 == 0) {
                dl.checkpoint();
            }
            if (t.kind == XmlSlice.T_TEXT) {
                if (inT) {
                    isText.append(xs.tokenText(t));
                } else if (vText != null) {
                    vText.append(xs.tokenText(t));
                }
                continue;
            }
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                String local = t.local();
                boolean selfClosed = t.kind == XmlSlice.T_EMPTY;
                if (local.equals("row")) {
                    if (rowOpen) {
                        if (!sink.row(rowNo, cells)) {
                            return;
                        }
                    }
                    String r = xs.attr(t, "r");
                    rowNo = r != null && isDigits(r) ? Integer.parseInt(r) : prevRowNo + 1;
                    cells.clear();
                    colCursor = 0;
                    rowOpen = !selfClosed;
                } else if (local.equals("c")) {
                    String ref = xs.attr(t, "r");
                    curCol = ref != null ? colFromRef(ref) : colCursor + 1;
                    colCursor = curCol;
                    String ta = xs.attr(t, "t");
                    tAttr = ta == null ? "n" : ta;
                    vText = null;
                    isText = null;
                    inIs = false;
                    inT = false;
                    if (++cellCounter[0] > limits.maxCells()) {
                        throw tooLarge("单元格总数超过上限 " + limits.maxCells());
                    }
                    if (selfClosed) {
                        inCell = false;
                    } else {
                        inCell = true;
                    }
                } else if (inCell && local.equals("v")) {
                    if (vText == null) {
                        vText = new StringBuilder();
                    }
                } else if (inCell && local.equals("is")) {
                    inIs = true;
                    if (isText == null) {
                        isText = new StringBuilder();
                    }
                } else if (inCell && local.equals("t") && inIs) {
                    inT = true;
                }
                continue;
            }
            if (t.kind == XmlSlice.T_CLOSE) {
                String local = t.local();
                if (local.equals("t") && inT) {
                    inT = false;
                } else if (local.equals("is") && inIs) {
                    inIs = false;
                    inT = false;
                } else if (local.equals("c") && inCell) {
                    inCell = false;
                    String display = displayOf(tAttr, vText, isText, sst);
                    if (vText != null || isText != null) {
                        cells.put(curCol, display);
                    }
                } else if (local.equals("row")) {
                    rowOpen = false;
                    prevRowNo = rowNo;
                    if (!cells.isEmpty() && !sink.row(rowNo, cells)) {
                        return;
                    }
                    cells.clear();
                }
            }
        }
        if (rowOpen && !cells.isEmpty()) {
            sink.row(rowNo, cells);
        }
    }

    /** 单元格显示值：t="s" 查共享字符串；inlineStr 拼 `<t>`；str/e 是公式缓存值；日期等一律按数值显示。 */
    private static String displayOf(String tAttr, StringBuilder vText, StringBuilder isText,
                                    SharedStrings sst) throws DocumentEngine.DocException {
        String v = vText == null ? "" : vText.toString().trim();
        switch (tAttr) {
            case "s" -> {
                if (v.isEmpty()) {
                    return "";
                }
                try {
                    return sst.get(Integer.parseInt(v));
                } catch (NumberFormatException nfe) {
                    throw corrupt("共享字符串下标不是数字：" + v);
                }
            }
            case "inlineStr" -> {
                return isText == null ? "" : isText.toString();
            }
            case "str", "e" -> {
                return v;
            }
            case "b" -> {
                return "1".equals(v) || "true".equalsIgnoreCase(v) ? "TRUE" : "FALSE";
            }
            default -> {
                return numericDisplay(v);
            }
        }
    }

    /** 数字的显示口径：按字面 BigDecimal 去尾零（"3.50"→"3.5"、"99.0"→"99"），解析不了按原文。 */
    private static String numericDisplay(String v) {
        if (v == null || v.isEmpty()) {
            return "";
        }
        try {
            return new BigDecimal(v).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException nfe) {
            return v;
        }
    }

    /** 一行的显示值按 1..最大列 制表符拼起来（稀疏列补空串）。 */
    private static String joinRow(TreeMap<Integer, String> cells) {
        if (cells.isEmpty()) {
            return "";
        }
        int max = cells.lastKey();
        StringBuilder b = new StringBuilder();
        for (int c = 1; c <= max; c++) {
            if (c > 1) {
                b.append('\t');
            }
            String v = cells.get(c);
            if (v != null) {
                b.append(v);
            }
        }
        return b.toString();
    }

    /** 一张表的前 n 个有内容行（preview 与 sample 的同一口径）。 */
    private static List<String> firstRows(byte[] sheetXml, SharedStrings sst, int n,
                                          DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        List<String> lines = new ArrayList<>();
        forEachRow(sheetXml, sst, limits, dl, new long[1], (rowNo, cells) -> {
            if (!cells.isEmpty()) {
                lines.add(joinRow(cells));
            }
            return lines.size() < n;
        });
        return lines;
    }

    // ------------------------------------------------------------------
    // 定位：表与列
    // ------------------------------------------------------------------

    /** 表定位：null/空＝第一张；纯数字＝1 起算序号；否则按名字（先精确后忽略大小写）。 */
    private static int resolveSheet(String sheet, BookModel model) throws DocumentEngine.DocException {
        List<SheetRef> sheets = model.sheets();
        if (sheet == null || sheet.isBlank()) {
            return 0;
        }
        String s = sheet.trim();
        if (isDigits(s)) {
            int idx = Integer.parseInt(s) - 1;
            if (idx < 0 || idx >= sheets.size()) {
                throw notFound("第 " + s + " 张表不存在；这份文件有 " + sheets.size() + " 张：" + sheetNames(sheets));
            }
            return idx;
        }
        for (int i = 0; i < sheets.size(); i++) {
            if (sheets.get(i).name().equals(s)) {
                return i;
            }
        }
        for (int i = 0; i < sheets.size(); i++) {
            if (sheets.get(i).name().equalsIgnoreCase(s)) {
                return i;
            }
        }
        throw notFound("找不到工作表「" + sheet + "」；可用表：" + sheetNames(sheets));
    }

    private static String sheetNames(List<SheetRef> sheets) {
        StringBuilder b = new StringBuilder();
        for (SheetRef ref : sheets) {
            if (b.length() > 0) {
                b.append("、");
            }
            b.append(ref.name());
        }
        return b.toString();
    }

    /**
     * 列定位：先按表头文字（忽略大小写、去首尾空格、精确相等）；再按列字母（C/AB）；再按 1 起算序号；
     * 都不中 → NOT_FOUND，话里列出可用表头。headerRowNo[0] 顺带带回表头所在行号；
     * byHeader[0] = 是不是按表头文字找到的（是 → 第一行一定就是表头）；
     * headerNote[0] = 表头文字重名时要说的话（只有一处同名 = null）。
     */
    private static int resolveColumn(String column, byte[] sheetXml, SharedStrings sst,
                                     DocumentEngine.Limits limits, DocumentEngine.Deadline dl, int[] headerRowNo,
                                     boolean[] byHeader, String[] headerNote) throws DocumentEngine.DocException {
        String col = column == null ? "" : column.trim();
        if (col.isEmpty()) {
            throw badArgument("缺少列定位（column）：给表头文字、列字母（如 C）或 1 起算的列序号");
        }
        TreeMap<Integer, String> headers = firstRowCells(sheetXml, sst, limits, dl, headerRowNo);
        // 表头文字重名（第二轮多审代 m4 席 P2-10）：只认最左边那一列。TreeMap 按列号升序，第一个就是最左边的
        int leftmost = -1;
        List<Integer> same = new ArrayList<>();
        for (Map.Entry<Integer, String> e : headers.entrySet()) {
            if (e.getValue().trim().equalsIgnoreCase(col)) {
                if (leftmost < 0) {
                    leftmost = e.getKey();
                }
                same.add(e.getKey());
            }
        }
        if (leftmost >= 0) {
            byHeader[0] = true;
            if (same.size() > 1) {
                headerNote[0] = duplicateHeaderNote(col, same);
            }
            return leftmost;
        }
        if (col.matches("(?i)[a-z]{1,3}")) {
            return colFromLetters(col.toUpperCase(Locale.ROOT));
        }
        if (isDigits(col)) {
            int n = Integer.parseInt(col);
            if (n >= 1 && n <= MAX_COLUMNS) {
                return n;
            }
            throw notFound("列序号 " + col + " 超出 Excel 上限（" + MAX_COLUMNS + " 列）");
        }
        throw notFound("在表里找不到列「" + column + "」；可用表头：" + joinHeaders(headers)
            + "（也可以给列字母如 C，或 1 起算的列序号）");
    }

    /**
     * 表头文字重名时的话：按表头文字只认最左边那一列，其余同名列不动。「改了 2 格」数字对得上，
     * 可用户看不出还有一列没动——所以把每一列都点名，并说清怎么改别的同名列（列字母是 column 的一种填法，
     * 不是哪个调用方的参数名，引擎里可以直接说）。
     */
    private static String duplicateHeaderNote(String header, List<Integer> columns) {
        StringBuilder all = new StringBuilder();
        for (int c : columns) {
            if (all.length() > 0) {
                all.append("、");
            }
            all.append(lettersOf(c)).append(" 列");
        }
        return "表头「" + header + "」出现了 " + columns.size() + " 处（" + all + "）：这次只改了最左边那一列（"
            + lettersOf(columns.get(0)) + " 列），其余同名的列没有动；要改别的同名列，用列字母（如 "
            + lettersOf(columns.get(1)) + "）指定";
    }

    /** 第一张有内容的行：列号 → 显示值（做表头用），行号带出。 */
    private static TreeMap<Integer, String> firstRowCells(byte[] sheetXml, SharedStrings sst,
                                                          DocumentEngine.Limits limits, DocumentEngine.Deadline dl,
                                                          int[] headerRowNo) throws DocumentEngine.DocException {
        TreeMap<Integer, String>[] out = new TreeMap[1];
        forEachRow(sheetXml, sst, limits, dl, new long[1], (rowNo, cells) -> {
            if (!cells.isEmpty()) {
                out[0] = new TreeMap<>(cells);
                headerRowNo[0] = rowNo;
                return false;
            }
            return true;
        });
        return out[0] == null ? new TreeMap<>() : out[0];
    }

    private static String joinHeaders(TreeMap<Integer, String> headers) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Integer, String> e : headers.entrySet()) {
            if (b.length() > 0) {
                b.append("、");
            }
            b.append(e.getValue());
        }
        return b.toString();
    }

    // ------------------------------------------------------------------
    // 参数校验
    // ------------------------------------------------------------------

    private static String normalizeOp(String op) throws DocumentEngine.DocException {
        if (op == null || op.isBlank()) {
            throw badArgument("缺少动作（op）：只认 divide / multiply / replace_map / rename_header");
        }
        String o = op.trim().toLowerCase(Locale.ROOT);
        if (!o.equals("divide") && !o.equals("multiply") && !o.equals("replace_map") && !o.equals("rename_header")) {
            throw badArgument("不认识的动作 op：「" + op + "」，只认 divide / multiply / replace_map / rename_header");
        }
        return o;
    }

    private static Double validateBy(String op, Double by) throws DocumentEngine.DocException {
        if (op.equals("divide") || op.equals("multiply")) {
            if (by == null) {
                throw badArgument((op.equals("divide") ? "divide（除）" : "multiply（乘）") + " 需要给数值 by");
            }
            if (op.equals("divide") && by == 0.0) {
                throw badArgument("除数不能是 0");
            }
        }
        return by;
    }

    private static int validateDecimals(Integer decimals) throws DocumentEngine.DocException {
        if (decimals == null) {
            return 4;
        }
        if (decimals < 0 || decimals > 15) {
            throw badArgument("decimals（保留小数位）要在 0–15 之间，当前是 " + decimals);
        }
        return decimals;
    }

    private static Map<String, String> requireMap(Map<String, String> map) throws DocumentEngine.DocException {
        if (map == null || map.isEmpty()) {
            throw badArgument("replace_map 需要给对照表 map（显示值 → 新值）");
        }
        return map;
    }

    private static String requireNewHeader(String newHeader) throws DocumentEngine.DocException {
        if (newHeader == null || newHeader.isBlank()) {
            throw badArgument("rename_header 需要新表头 newHeader");
        }
        return newHeader;
    }

    private static String summary(String op, String sheetName, String column, Double by, String newHeader,
                                  int changed, int skipped) {
        String where = "表「" + sheetName + "」的列「" + column + "」";
        return switch (op) {
            case "divide" -> where + "除以 " + by + "：改 " + changed + " 个单元格，跳过 " + skipped
                + " 个（公式 / 文本 / 空单元格不动）";
            case "multiply" -> where + "乘以 " + by + "：改 " + changed + " 个单元格，跳过 " + skipped
                + " 个（公式 / 文本 / 空单元格不动）";
            case "replace_map" -> where + "按对照表替换：改 " + changed + " 个单元格，跳过 " + skipped + " 格公式";
            default -> where + "表头改为「" + newHeader + "」";
        };
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    /** 单元格引用 "BC12" → 列号（1 起算）；没有字母部分或超范围返回 -1。 */
    private static int colFromRef(String ref) {
        int letters = 0;
        while (letters < ref.length() && !isAsciiDigit(ref.charAt(letters))) {
            letters++;
        }
        if (letters == 0 || letters > 3) {
            return -1;
        }
        return colFromLetters(ref.substring(0, letters).toUpperCase(Locale.ROOT));
    }

    /** "A"→1，"Z"→26，"AA"→27。 */
    private static int colFromLetters(String letters) {
        int n = 0;
        for (int i = 0; i < letters.length(); i++) {
            n = n * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return n;
    }

    /** 1→"A"，26→"Z"，27→"AA"（{@link #colFromLetters} 的反算，只用在给用户看的话里）。 */
    private static String lettersOf(int col) {
        StringBuilder b = new StringBuilder();
        for (int n = col; n > 0; n = (n - 1) / 26) {
            b.append((char) ('A' + (n - 1) % 26));
        }
        return b.reverse().toString();
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!isAsciiDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static DocumentEngine.DocException corrupt(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT, what);
    }

    private static DocumentEngine.DocException notFound(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.NOT_FOUND, what);
    }

    private static DocumentEngine.DocException badArgument(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.BAD_ARGUMENT, what);
    }

    private static DocumentEngine.DocException tooLarge(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.TOO_LARGE, what);
    }
}
