package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblBorders;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;

/**
 * Markdown → Word（.docx）。支持 #–### 标题、空行分段、- / * 无序列表、1. 有序列表、**粗体**、
 * GFM 管道表格（第一行表头、第二行 --- 分隔）；其它 Markdown 语法当普通文字。
 * 这是引擎里唯一允许整份用 POI 对象模型的地方（新建文档没有「保真」一说）。
 */
final class MarkdownDocxWriter {

    private static final Pattern ORDERED = Pattern.compile("\\d{1,3}\\.\\s+.*");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("[\\s:|\\-]*-[\\s:|\\-]*");

    private MarkdownDocxWriter() {
    }

    static byte[] write(String markdown, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            ensureHeadingStyles(doc);
            String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
            List<String> paraLines = new ArrayList<>();
            int i = 0;
            while (i < lines.length) {
                dl.checkpoint();
                String line = lines[i];
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    flushParagraph(doc, paraLines);
                    i++;
                    continue;
                }
                // GFM 管道表格：本行带 | 且下一行是 --- 分隔行
                if (trimmed.contains("|") && i + 1 < lines.length && isTableSeparator(lines[i + 1])) {
                    flushParagraph(doc, paraLines);
                    List<List<String>> rows = new ArrayList<>();
                    rows.add(tableCells(trimmed));
                    i += 2;
                    while (i < lines.length && lines[i].trim().contains("|") && !lines[i].trim().isEmpty()) {
                        dl.checkpoint();
                        rows.add(tableCells(lines[i].trim()));
                        i++;
                    }
                    addTable(doc, rows);
                    continue;
                }
                // 标题 # 到 ###
                int hash = 0;
                while (hash < trimmed.length() && trimmed.charAt(hash) == '#') {
                    hash++;
                }
                if (hash >= 1 && hash <= 3 && hash < trimmed.length()
                        && Character.isWhitespace(trimmed.charAt(hash))) {
                    flushParagraph(doc, paraLines);
                    XWPFParagraph p = doc.createParagraph();
                    p.setStyle("Heading" + hash);
                    addRuns(p, trimmed.substring(hash).trim(), false);
                    i++;
                    continue;
                }
                // 无序列表
                if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                    flushParagraph(doc, paraLines);
                    XWPFParagraph p = doc.createParagraph();
                    p.setIndentationLeft(420);
                    XWPFRun bullet = p.createRun();
                    bullet.setText("• ");
                    addRuns(p, trimmed.substring(2).trim(), false);
                    i++;
                    continue;
                }
                // 有序列表：保留原编号文字
                if (ORDERED.matcher(trimmed).matches()) {
                    flushParagraph(doc, paraLines);
                    XWPFParagraph p = doc.createParagraph();
                    p.setIndentationLeft(420);
                    addRuns(p, trimmed, false);
                    i++;
                    continue;
                }
                paraLines.add(trimmed);
                i++;
            }
            flushParagraph(doc, paraLines);
            doc.write(bos);
            byte[] out = bos.toByteArray();
            if (out.length > limits.maxOutputBytes()) {
                throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.TOO_LARGE,
                    "产出的 Word 超过上限 " + DocumentEngine.kb(limits.maxOutputBytes()) + "，当前 "
                        + DocumentEngine.kb(out.length));
            }
            return out;
        } catch (IOException ioe) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                "Word 文档写不出来（内部错误）", ioe);
        }
    }

    /** 相邻的非空普通行合成一段（Markdown 软换行）。 */
    private static void flushParagraph(XWPFDocument doc, List<String> paraLines) {
        if (paraLines.isEmpty()) {
            return;
        }
        XWPFParagraph p = doc.createParagraph();
        addRuns(p, String.join(" ", paraLines), false);
        paraLines.clear();
    }

    /** **粗体** 拆 run；没闭合的 ** 原样当文字。 */
    private static void addRuns(XWPFParagraph p, String text, boolean bold) {
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf("**", i);
            if (open < 0) {
                emit(p, text.substring(i), bold);
                return;
            }
            int close = text.indexOf("**", open + 2);
            if (close < 0) {
                emit(p, text.substring(i), bold);
                return;
            }
            emit(p, text.substring(i, open), bold);
            emit(p, text.substring(open + 2, close), true);
            i = close + 2;
        }
    }

    private static void emit(XWPFParagraph p, String text, boolean bold) {
        if (text.isEmpty()) {
            return;
        }
        XWPFRun r = p.createRun();
        r.setText(text);
        if (bold) {
            r.setBold(true);
        }
    }

    /** 分隔行：只由 | - : 和空格组成、至少有一个 -。 */
    private static boolean isTableSeparator(String line) {
        String t = line.trim();
        return t.indexOf('-') >= 0 && TABLE_SEPARATOR.matcher(t).matches();
    }

    /** 管道行 → 单元格：去掉行首行尾的空段。 */
    private static List<String> tableCells(String line) {
        String[] parts = line.split("\\|", -1);
        int from = parts.length > 0 && parts[0].isBlank() ? 1 : 0;
        int to = parts.length > 0 && parts[parts.length - 1].isBlank() ? parts.length - 1 : parts.length;
        List<String> cells = new ArrayList<>();
        for (int i = from; i < to; i++) {
            cells.add(parts[i].trim());
        }
        return cells;
    }

    private static void addTable(XWPFDocument doc, List<List<String>> rows) {
        int cols = 1;
        for (List<String> row : rows) {
            cols = Math.max(cols, row.size());
        }
        XWPFTable table = doc.createTable(rows.size(), cols);
        setBorders(table);
        for (int r = 0; r < rows.size(); r++) {
            List<String> cells = rows.get(r);
            for (int c = 0; c < cols; c++) {
                String text = c < cells.size() ? cells.get(c) : "";
                table.getRow(r).getCell(c).setText(text);
                if (r == 0) {
                    boldFirstRun(table.getRow(r).getCell(c));
                }
            }
        }
    }

    /** 表头行的文字加粗。 */
    private static void boldFirstRun(XWPFTableCell cell) {
        if (cell.getParagraphs().isEmpty()) {
            return;
        }
        var runs = cell.getParagraphs().get(0).getRuns();
        if (!runs.isEmpty()) {
            runs.get(0).setBold(true);
        }
    }

    /** 全边框（POI 默认表不带可见边框）。 */
    private static void setBorders(XWPFTable table) {
        CTTblBorders borders = table.getCTTbl().getTblPr() != null
            ? table.getCTTbl().getTblPr().addNewTblBorders()
            : table.getCTTbl().addNewTblPr().addNewTblBorders();
        borders.addNewTop().setVal(STBorder.SINGLE);
        borders.addNewBottom().setVal(STBorder.SINGLE);
        borders.addNewLeft().setVal(STBorder.SINGLE);
        borders.addNewRight().setVal(STBorder.SINGLE);
        borders.addNewInsideH().setVal(STBorder.SINGLE);
        borders.addNewInsideV().setVal(STBorder.SINGLE);
    }

    /** 给新文档补上 Heading1–3 的样式定义（否则 Word 打开不认样式）。 */
    private static void ensureHeadingStyles(XWPFDocument doc) throws IOException {
        XWPFStyles styles = doc.createStyles();
        int[] sizes = {32, 28, 26};
        for (int level = 1; level <= 3; level++) {
            CTStyle st = CTStyle.Factory.newInstance();
            st.setStyleId("Heading" + level);
            st.setType(STStyleType.PARAGRAPH);
            st.addNewName().setVal("heading " + level);
            st.addNewBasedOn().setVal("Normal");
            st.addNewQFormat();
            st.addNewPPr().addNewOutlineLvl().setVal(BigInteger.valueOf(level - 1));
            var rPr = st.addNewRPr();
            rPr.addNewSz().setVal(BigInteger.valueOf(sizes[level - 1]));
            rPr.addNewB();
            styles.addStyle(new XWPFStyle(st));
        }
    }
}
