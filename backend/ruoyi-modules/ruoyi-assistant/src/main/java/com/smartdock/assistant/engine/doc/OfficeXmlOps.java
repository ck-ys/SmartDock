package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** docx / pptx 的看结构、换文字、抽文字。改写只动涉及的 XML 条目，其余 zip 条目原样拷贝。 */
final class OfficeXmlOps {

    private static final String DOCX_DOCUMENT = "word/document.xml";
    private static final String PPTX_SLIDES_PREFIX = "ppt/slides/slide";

    private OfficeXmlOps() {
    }

    // ------------------------------------------------------------------
    // 看结构
    // ------------------------------------------------------------------

    /** docx：outline＝标题（Heading 1/2/3）；paragraphs＝正文段落数（含表格里的）；sample＝前 30 个非空段落。 */
    static InspectResult inspectDocx(byte[] zipBytes, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        byte[] doc = entries.get(DOCX_DOCUMENT);
        if (doc == null) {
            throw corrupt("不是合法的 docx：缺少 " + DOCX_DOCUMENT);
        }
        long[] nodes = {0};
        List<String> outline = new ArrayList<>();
        List<String> sample = new ArrayList<>();
        int[] paraCount = {0};
        TextReplacer.forEachParagraph(doc, "p", "t", false, false, nodes, limits.maxTextNodes(), dl,
            (buf, paraStart, paraEnd, nodeList, joined, titleShape) -> {
                paraCount[0]++;
                if (!joined.isBlank()) {
                    if (sample.size() < 30) {
                        sample.add(joined);
                    }
                    int level = headingLevel(paragraphStyle(buf, paraStart, paraEnd));
                    if (level > 0) {
                        outline.add("#".repeat(level) + " " + joined);
                    }
                }
                return null;
            });
        return new InspectResult(DocumentEngine.Format.DOCX, List.of(), outline, 0, 0, paraCount[0], 0, sample);
    }

    /** pptx：slides＝页数；outline＝每页标题；sample＝每页「第 N 页：标题 ｜ 前两条正文」。 */
    static InspectResult inspectPptx(byte[] zipBytes, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        List<Integer> slides = slideNumbers(entries);
        if (slides.isEmpty()) {
            throw corrupt("不是合法的 pptx：没有幻灯片");
        }
        List<String> outline = new ArrayList<>();
        List<String> sample = new ArrayList<>();
        long[] nodes = {0};
        for (int n : slides) {
            byte[] slide = entries.get(slideEntry(n));
            String[] title = {null};
            List<String> body = new ArrayList<>();
            TextReplacer.forEachParagraph(slide, "p", "t", true, false, nodes, limits.maxTextNodes(), dl,
                (buf, paraStart, paraEnd, nodeList, joined, titleShape) -> {
                    if (joined.isBlank()) {
                        return null;
                    }
                    if (titleShape) {
                        if (title[0] == null) {
                            title[0] = joined;
                        }
                    } else {
                        body.add(joined);
                    }
                    return null;
                });
            outline.add(title[0] == null ? "" : title[0]);
            String line = "第" + n + "页：" + (title[0] == null ? "" : title[0]);
            if (!body.isEmpty()) {
                line += " ｜ " + body.get(0);
            }
            if (body.size() > 1) {
                line += " ｜ " + body.get(1);
            }
            sample.add(line);
            dl.checkpoint();
        }
        return new InspectResult(DocumentEngine.Format.PPTX, List.of(), outline, 0, slides.size(), 0, 0, sample);
    }

    // ------------------------------------------------------------------
    // 抽文字
    // ------------------------------------------------------------------

    /** docx：段落 ＋ 表格单元格（同一行的单元格用制表符拼）。 */
    static String extractDocx(byte[] zipBytes, int maxChars, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        byte[] doc = entries.get(DOCX_DOCUMENT);
        if (doc == null) {
            throw corrupt("不是合法的 docx：缺少 " + DOCX_DOCUMENT);
        }
        TextBudget budget = new TextBudget(maxChars);
        int tblDepth = 0;
        boolean inP = false;
        boolean inT = false;
        int pStart = 0;
        StringBuilder pText = new StringBuilder();
        StringBuilder cellText = null;
        List<String> rowCells = new ArrayList<>();
        boolean stop = false;
        XmlSlice xs = new XmlSlice(doc);
        long tokens = 0;
        XmlSlice.Tok t;
        while (!stop && (t = xs.next()) != null) {
            if (++tokens % 4096 == 0) {
                dl.checkpoint();
            }
            if (t.kind == XmlSlice.T_TEXT) {
                if (inT) {
                    pText.append(xs.tokenText(t));
                }
                continue;
            }
            if (t.kind == XmlSlice.T_MISC) {
                continue;
            }
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                String local = t.local();
                if (local.equals("tbl")) {
                    tblDepth++;
                } else if (local.equals("tc")) {
                    cellText = new StringBuilder();
                } else if (local.equals("p")) {
                    if (t.selfClosed) {
                        if (handleParagraphText(doc, budget, tblDepth, "", cellText, rowCells)) {
                            stop = true;
                        }
                    } else {
                        inP = true;
                        inT = false;
                        pStart = t.start;
                        pText.setLength(0);
                    }
                } else if (inP && local.equals("t")) {
                    inT = !t.selfClosed;
                }
                continue;
            }
            String local = t.local();
            if (local.equals("t") && inT) {
                inT = false;
            } else if (local.equals("p") && inP) {
                inP = false;
                inT = false;
                String text = pText.toString();
                if (handleParagraphText(doc, budget, tblDepth, text, cellText, rowCells)) {
                    stop = true;
                }
                pText.setLength(0);
            } else if (local.equals("tc")) {
                if (cellText != null) {
                    rowCells.add(cellText.toString());
                }
                cellText = null;
            } else if (local.equals("tr")) {
                if (!rowCells.isEmpty()) {
                    if (budget.length() > 0) {
                        budget.add("\n");
                    }
                    if (!budget.add(String.join("\t", rowCells))) {
                        stop = true;
                    }
                    rowCells.clear();
                }
            } else if (local.equals("tbl")) {
                tblDepth = Math.max(0, tblDepth - 1);
            }
        }
        return budget.result();
    }

    /** 抽文字时一段文字的归宿：表格外成行；表格内进单元格缓冲。返回 true 表示预算用尽。 */
    private static boolean handleParagraphText(byte[] doc, TextBudget budget, int tblDepth, String text,
                                               StringBuilder cellText, List<String> rowCells) {
        if (tblDepth > 0) {
            if (cellText != null && !text.isEmpty()) {
                if (cellText.length() > 0) {
                    cellText.append(' ');
                }
                cellText.append(text);
            }
            return budget.truncated();
        }
        if (text.isBlank()) {
            return budget.truncated();
        }
        if (budget.length() > 0) {
            budget.add("\n");
        }
        boolean ok = budget.add(text);
        return !ok || budget.truncated();
    }

    /** pptx：每页先「第 N 页」一行，再跟该页的文字。 */
    static String extractPptx(byte[] zipBytes, int maxChars, DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = ZipPipe.collect(zipBytes, dl);
        List<Integer> slides = slideNumbers(entries);
        if (slides.isEmpty()) {
            throw corrupt("不是合法的 pptx：没有幻灯片");
        }
        TextBudget budget = new TextBudget(maxChars);
        long[] nodes = {0};
        for (int n : slides) {
            byte[] slide = entries.get(slideEntry(n));
            if (budget.length() > 0) {
                budget.add("\n");
            }
            budget.add("第" + n + "页");
            TextReplacer.forEachParagraph(slide, "p", "t", false, false, nodes, limits.maxTextNodes(), dl,
                (buf, paraStart, paraEnd, nodeList, joined, titleShape) -> {
                    if (joined.isBlank()) {
                        return null;
                    }
                    budget.add("\n");
                    budget.add(joined);
                    return null;
                });
            if (budget.truncated()) {
                break;
            }
            dl.checkpoint();
        }
        return budget.result();
    }

    // ------------------------------------------------------------------
    // 替换文字
    // ------------------------------------------------------------------

    /** docx：正文（含表格）＋ 页眉页脚。 */
    static EditResult replaceTextDocx(byte[] zipBytes, String fileName, String oldText, String newText,
                                      DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        long[] count = {0};
        long[] nodes = {0};
        byte[] out = ZipPipe.edit(zipBytes, dl, (name, data) -> {
            if (!TextReplacer.isDocxTextEntry(name)) {
                return null;
            }
            return TextReplacer.replaceParagraphs(data, oldText, newText, "p", "t", count, nodes,
                limits.maxTextNodes(), dl);
        });
        return replaceResult(count, out, zipBytes, fileName, DocumentEngine.Format.DOCX, oldText, newText);
    }

    /** pptx：所有幻灯片的文字节点。 */
    static EditResult replaceTextPptx(byte[] zipBytes, String fileName, String oldText, String newText,
                                      DocumentEngine.Limits limits, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        long[] count = {0};
        long[] nodes = {0};
        byte[] out = ZipPipe.edit(zipBytes, dl, (name, data) -> {
            if (!TextReplacer.isPptxSlideEntry(name)) {
                return null;
            }
            return TextReplacer.replaceParagraphs(data, oldText, newText, "p", "t", count, nodes,
                limits.maxTextNodes(), dl);
        });
        return replaceResult(count, out, zipBytes, fileName, DocumentEngine.Format.PPTX, oldText, newText);
    }

    private static EditResult replaceResult(long[] count, byte[] out, byte[] original, String fileName,
                                            DocumentEngine.Format format, String oldText, String newText) {
        if (count[0] == 0) {
            return new EditResult(original, fileName, format, 0, 0,
                "全文替换：没找到要替换的文字（" + oldText + "）", List.of());
        }
        int changed = (int) Math.min(count[0], Integer.MAX_VALUE);
        return new EditResult(out, fileName, format, changed, 0,
            "全文替换「" + oldText + "」→「" + newText + "」：改 " + count[0] + " 处", List.of());
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /** 段落样式：子区间里扫 `<w:pStyle w:val="...">`。 */
    private static String paragraphStyle(byte[] buf, int paraStart, int paraEnd)
            throws DocumentEngine.DocException {
        XmlSlice xs = new XmlSlice(buf, paraStart, paraEnd);
        XmlSlice.Tok t;
        while ((t = xs.next()) != null) {
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                if (t.local().equals("pStyle")) {
                    String val = xs.attr(t, "val");
                    if (val != null) {
                        return val;
                    }
                }
            }
        }
        return null;
    }

    /** 标题级：Heading1–3（含中文 Word 的样式 id「1」「2」「3」）→ 1–3；其它 → 0。 */
    private static int headingLevel(String style) {
        if (style == null) {
            return 0;
        }
        String s = style.toLowerCase(Locale.ROOT).replace(" ", "");
        return switch (s) {
            case "heading1", "1" -> 1;
            case "heading2", "2" -> 2;
            case "heading3", "3" -> 3;
            default -> 0;
        };
    }

    /** 幻灯片条目按文件名里的序号升序（ppt/slides/slide1.xml、slide2.xml……）。 */
    private static List<Integer> slideNumbers(Map<String, byte[]> entries) {
        TreeMap<Integer, String> sorted = new TreeMap<>();
        for (String name : entries.keySet()) {
            if (name.startsWith(PPTX_SLIDES_PREFIX) && name.endsWith(".xml")) {
                String mid = name.substring(PPTX_SLIDES_PREFIX.length(), name.length() - 4);
                if (isDigits(mid)) {
                    sorted.put(Integer.parseInt(mid), name);
                }
            }
        }
        return new ArrayList<>(sorted.keySet());
    }

    private static String slideEntry(int n) {
        return PPTX_SLIDES_PREFIX + n + ".xml";
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    private static DocumentEngine.DocException corrupt(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT, what);
    }
}
