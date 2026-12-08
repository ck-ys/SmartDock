package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 文字替换器与段落遍历器：xlsx 的 &lt;t&gt;、docx 的 &lt;w:t&gt;、pptx 的 &lt;a:t&gt;。
 * 同段内跨 run 的匹配会拼成一串找；替换文字写进匹配起点所在的节点，其余节点只删被覆盖的部分，
 * 格式一律不动（被替换的文字沿用第一个命中 run 的格式）；段落边界不许跨。
 * 全部字节级改写：没动过的节点与字节原样保留。
 */
final class TextReplacer {

    private TextReplacer() {
    }

    /** 一个待改文本节点的字节区间与已解码文字。 */
    static final class TextNode {
        int openStart;
        int openEnd;
        int closeStart = -1;
        int closeEnd = -1;
        int nameStart;
        int nameEnd;
        boolean selfClosed;
        final StringBuilder text = new StringBuilder();
    }

    /** 段落访问器：返回该段的替换字节（null ＝ 原样保留）。 */
    interface ParaVisitor {
        byte[] visit(byte[] xml, int paraStart, int paraEnd, List<TextNode> nodes, String joined,
                     boolean inTitleShape) throws DocumentEngine.DocException;
    }

    // ------------------------------------------------------------------
    // 段落遍历（替换与只读共用）
    // ------------------------------------------------------------------

    /**
     * 遍历段落（paraLocal 如 p，textLocal 如 t）。
     * produceOutput=false 时只读（inspect / extract 用）；true 时装配整份新字节，没动过一个段落就返回 null。
     * trackTitleShape=true 时跟踪 pptx 的 p:sp / p:ph，把标题占位符里的段落标记出来。
     */
    static byte[] forEachParagraph(byte[] xml, String paraLocal, String textLocal, boolean trackTitleShape,
                                   boolean produceOutput, long[] textNodeCounter, long maxTextNodes,
                                   DocumentEngine.Deadline dl, ParaVisitor visitor)
            throws DocumentEngine.DocException {
        XmlSlice xs = new XmlSlice(xml);
        ByteArrayOutputStream out = produceOutput ? new ByteArrayOutputStream(xml.length) : null;
        int copyPos = 0;
        boolean touched = false;
        boolean inPara = false;
        int paraStart = 0;
        List<TextNode> nodes = null;
        TextNode cur = null;
        boolean titleShape = false;
        int spDepth = 0;
        long tokens = 0;
        XmlSlice.Tok t;
        while ((t = xs.next()) != null) {
            if (++tokens % 4096 == 0) {
                dl.checkpoint();
            }
            if (t.kind == XmlSlice.T_TEXT) {
                if (cur != null) {
                    cur.text.append(xs.tokenText(t));
                }
                continue;
            }
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                String local = t.local();
                if (trackTitleShape && local.equals("sp")) {
                    spDepth++;
                } else if (trackTitleShape && local.equals("ph") && spDepth > 0) {
                    String ty = xs.attr(t, "type");
                    if ("title".equals(ty) || "ctrTitle".equals(ty)) {
                        titleShape = true;
                    }
                }
                if (local.equals(paraLocal)) {
                    if (t.selfClosed) {
                        byte[] repl = visitor.visit(xml, t.start, t.end, new ArrayList<>(), "", titleShape);
                        if (repl != null && out != null) {
                            XmlSlice.write(out, xml, copyPos, t.start);
                            XmlSlice.writeBytes(out, repl);
                            copyPos = t.end;
                            touched = true;
                        }
                    } else {
                        inPara = true;
                        paraStart = t.start;
                        nodes = new ArrayList<>();
                    }
                } else if (inPara && local.equals(textLocal)) {
                    countTextNode(textNodeCounter, maxTextNodes);
                    cur = new TextNode();
                    cur.openStart = t.start;
                    cur.openEnd = t.end;
                    cur.nameStart = t.nameStart;
                    cur.nameEnd = t.nameEnd;
                    cur.selfClosed = t.selfClosed;
                    if (t.selfClosed) {
                        nodes.add(cur);
                        cur = null;
                    }
                }
                continue;
            }
            if (t.kind == XmlSlice.T_CLOSE) {
                String local = t.local();
                if (trackTitleShape && local.equals("sp")) {
                    spDepth--;
                    if (spDepth <= 0) {
                        spDepth = 0;
                        titleShape = false;
                    }
                }
                if (inPara && cur != null && local.equals(textLocal)) {
                    cur.closeStart = t.start;
                    cur.closeEnd = t.end;
                    nodes.add(cur);
                    cur = null;
                } else if (inPara && local.equals(paraLocal)) {
                    inPara = false;
                    StringBuilder joined = new StringBuilder();
                    for (TextNode n : nodes) {
                        joined.append(n.text);
                    }
                    byte[] repl = visitor.visit(xml, paraStart, t.end, nodes, joined.toString(), titleShape);
                    if (repl != null && out != null) {
                        XmlSlice.write(out, xml, copyPos, paraStart);
                        XmlSlice.writeBytes(out, repl);
                        copyPos = t.end;
                        touched = true;
                    }
                    nodes = null;
                }
            }
        }
        if (!produceOutput || !touched) {
            return null;
        }
        XmlSlice.write(out, xml, copyPos, xml.length);
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // docx / pptx：段内跨 run 替换
    // ------------------------------------------------------------------

    /** 段内跨 run 替换整份 XML；一个都没换到返回 null（调用方原样保留条目字节）。 */
    static byte[] replaceParagraphs(byte[] xml, String oldText, String newText, String paraLocal, String textLocal,
                                    long[] count, long[] textNodeCounter, long maxTextNodes,
                                    DocumentEngine.Deadline dl) throws DocumentEngine.DocException {
        return forEachParagraph(xml, paraLocal, textLocal, false, true, textNodeCounter, maxTextNodes, dl,
            (buf, paraStart, paraEnd, nodeList, joined, titleShape) ->
                editParagraph(buf, paraStart, paraEnd, nodeList, oldText, newText, count));
    }

    /** 单段改写：段内没命中返回 null。 */
    private static byte[] editParagraph(byte[] xml, int paraStart, int paraEnd, List<TextNode> nodes,
                                        String oldText, String newText, long[] count)
            throws DocumentEngine.DocException {
        StringBuilder sb = new StringBuilder();
        int[] starts = new int[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            starts[i] = sb.length();
            sb.append(nodes.get(i).text);
        }
        String s = sb.toString();
        List<int[]> matches = new ArrayList<>();
        int idx = 0;
        while ((idx = s.indexOf(oldText, idx)) >= 0) {
            matches.add(new int[] {idx, idx + oldText.length()});
            idx += oldText.length();
        }
        if (matches.isEmpty()) {
            return null;
        }
        count[0] += matches.size();

        StringBuilder[] finals = new StringBuilder[nodes.size()];
        int p = 0;
        for (int[] m : matches) {
            distribute(starts, nodes, finals, p, m[0], s);
            int f = nodeAt(starts, nodes, m[0]);
            finals[f] = ensure(finals[f]);
            finals[f].append(newText);
            p = m[1];
        }
        distribute(starts, nodes, finals, p, s.length(), s);
        // 完全落在匹配区间里的节点（中间节点）没有保留片段，要显式清空
        int regionStart = matches.get(0)[0];
        int regionEnd = matches.get(matches.size() - 1)[1];
        for (int i = 0; i < nodes.size(); i++) {
            int e = starts[i] + nodes.get(i).text.length();
            if (finals[i] == null && e > regionStart && starts[i] < regionEnd) {
                finals[i] = new StringBuilder();
            }
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(paraEnd - paraStart);
        int pos = paraStart;
        for (int i = 0; i < nodes.size(); i++) {
            TextNode n = nodes.get(i);
            StringBuilder fin = finals[i];
            if (fin == null || fin.toString().contentEquals(n.text)) {
                continue;
            }
            String finText = fin.toString();
            XmlSlice.write(out, xml, pos, n.openStart);
            byte[] openTag = XmlSlice.tagWithAttrIfMissingAndNeeded(xml, n.openStart, n.openEnd, finText);
            XmlSlice.writeBytes(out, openTag);
            byte[] textBytes = XmlSlice.encodeText(finText);
            XmlSlice.writeBytes(out, textBytes);
            if (n.selfClosed) {
                byte[] close = ("</" + new String(xml, n.nameStart, n.nameEnd - n.nameStart,
                    StandardCharsets.UTF_8) + ">").getBytes(StandardCharsets.UTF_8);
                XmlSlice.writeBytes(out, close);
                pos = n.openEnd;
            } else {
                XmlSlice.write(out, xml, n.closeStart, n.closeEnd);
                pos = n.closeEnd;
            }
        }
        XmlSlice.write(out, xml, pos, paraEnd);
        return out.toByteArray();
    }

    /** 把 [a, b) 的原文按归属切给各节点（保留片段）。 */
    private static void distribute(int[] starts, List<TextNode> nodes, StringBuilder[] finals,
                                   int a, int b, String s) {
        if (b <= a) {
            return;
        }
        for (int i = 0; i < nodes.size(); i++) {
            int ns = starts[i];
            int ne = ns + nodes.get(i).text.length();
            int lo = Math.max(a, ns);
            int hi = Math.min(b, ne);
            if (lo < hi) {
                finals[i] = ensure(finals[i]);
                finals[i].append(s, lo, hi);
            }
        }
    }

    /** 文字位置属于第几个节点（取第一个延伸过这个位置的非零长节点）。 */
    private static int nodeAt(int[] starts, List<TextNode> nodes, int pos) {
        for (int i = 0; i < nodes.size(); i++) {
            if (pos < starts[i] + nodes.get(i).text.length()) {
                return i;
            }
        }
        return Math.max(nodes.size() - 1, 0);
    }

    private static StringBuilder ensure(StringBuilder sb) {
        return sb == null ? new StringBuilder() : sb;
    }

    // ------------------------------------------------------------------
    // xlsx：单节点内替换（sharedStrings 与 inline <t>）
    // ------------------------------------------------------------------

    /** 每个文本元素各找各的替换；一个都没换到返回 null。 */
    static byte[] replacePerNode(byte[] xml, String oldText, String newText, String textLocal,
                                 long[] count, long[] textNodeCounter, long maxTextNodes,
                                 DocumentEngine.Deadline dl) throws DocumentEngine.DocException {
        XmlSlice xs = new XmlSlice(xml);
        ByteArrayOutputStream out = new ByteArrayOutputStream(xml.length);
        int copyPos = 0;
        boolean touched = false;
        boolean capturing = false;
        int openStart = 0;
        int openEnd = 0;
        StringBuilder text = null;
        long tokens = 0;
        XmlSlice.Tok t;
        while ((t = xs.next()) != null) {
            if (++tokens % 4096 == 0) {
                dl.checkpoint();
            }
            if (t.kind == XmlSlice.T_TEXT) {
                if (capturing) {
                    text.append(xs.tokenText(t));
                }
                continue;
            }
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                if (t.local().equals(textLocal)) {
                    countTextNode(textNodeCounter, maxTextNodes);
                    capturing = !t.selfClosed;
                    openStart = t.start;
                    openEnd = t.end;
                    text = new StringBuilder();
                }
                continue;
            }
            if (t.kind == XmlSlice.T_CLOSE && capturing && t.local().equals(textLocal)) {
                capturing = false;
                String nodeText = text.toString();
                text = null;
                if (nodeText.contains(oldText)) {
                    long before = count[0];
                    String replaced = replaceAllPlain(nodeText, oldText, newText, count);
                    XmlSlice.write(out, xml, copyPos, openStart);
                    byte[] openTag = XmlSlice.tagWithAttrIfMissingAndNeeded(xml, openStart, openEnd, replaced);
                    XmlSlice.writeBytes(out, openTag);
                    byte[] textBytes = XmlSlice.encodeText(replaced);
                    XmlSlice.writeBytes(out, textBytes);
                    XmlSlice.write(out, xml, t.start, t.end);
                    copyPos = t.end;
                    touched = true;
                }
            }
        }
        if (!touched) {
            return null;
        }
        XmlSlice.write(out, xml, copyPos, xml.length);
        return out.toByteArray();
    }

    /** 字面替换全部出现处（非重叠、从左到右），count 累加换了几处。 */
    private static String replaceAllPlain(String s, String oldText, String newText, long[] count) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        int i = 0;
        while (true) {
            int hit = s.indexOf(oldText, i);
            if (hit < 0) {
                b.append(s, i, s.length());
                return b.toString();
            }
            b.append(s, i, hit).append(newText);
            count[0]++;
            i = hit + oldText.length();
        }
    }

    private static void countTextNode(long[] counter, long max) throws DocumentEngine.DocException {
        counter[0]++;
        if (counter[0] > max) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.TOO_LARGE,
                "文字节点数超过上限 " + max);
        }
    }

    /** 供 OoXml 判别条目用：docx 的正文与页眉页脚。 */
    static boolean isDocxTextEntry(String name) {
        if (name.equals("word/document.xml")) {
            return true;
        }
        return (name.startsWith("word/header") || name.startsWith("word/footer")) && name.endsWith(".xml");
    }

    /** pptx 的幻灯片条目。 */
    static boolean isPptxSlideEntry(String name) {
        return name.startsWith("ppt/slides/slide") && name.endsWith(".xml");
    }
}
