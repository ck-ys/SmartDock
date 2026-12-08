package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * XML 字节级切片器：把一段 XML（通常是一个 zip 条目的全部字节）切成令牌流。
 * 改写时只拼装需要的字节片段，没碰过的地方逐字节原样保留——保真铁律的另一半地基。
 * 只保证对「良构 XML」正确；DTD/DOCTYPE 一律拒绝（顺带堵死 XXE）。
 */
final class XmlSlice {

    /** 令牌种类：文本（含 CDATA 原文）／开标签／闭标签／自闭合标签／注释或处理指令。 */
    static final int T_TEXT = 0;
    /** 开标签。 */
    static final int T_OPEN = 1;
    /** 闭标签。 */
    static final int T_CLOSE = 2;
    /** 自闭合标签。 */
    static final int T_EMPTY = 3;
    /** 注释 / 处理指令 / 其它 <!...>。 */
    static final int T_MISC = 4;

    private final byte[] buf;
    private final int end;
    private int pos;
    private final Tok tok = new Tok();

    /** 包住一整段 XML 字节。 */
    XmlSlice(byte[] buf) {
        this(buf, 0, buf.length);
    }

    /** 包住 XML 字节的一个区间 [start, end)。 */
    XmlSlice(byte[] buf, int start, int end) {
        this.buf = buf;
        this.pos = start;
        this.end = Math.min(end, buf.length);
        this.tok.buf = buf;
    }

    /** 当前字节位置（供编辑器记录区间）。 */
    int pos() {
        return pos;
    }

    /** 令牌（切片内复用同一个实例：next() 之后必须立刻消费，不能跨 next() 存）。 */
    static final class Tok {
        byte[] buf;
        int kind;
        int start;
        int end;
        int nameStart = -1;
        int nameEnd = -1;
        boolean selfClosed;

        /** 元素本地名（去前缀），仅 open / close / empty 有意义。 */
        String local() {
            int s = nameStart;
            for (int i = nameStart; i < nameEnd; i++) {
                if (buf[i] == ':') {
                    s = i + 1;
                    break;
                }
            }
            return new String(buf, s, nameEnd - s, StandardCharsets.UTF_8);
        }
    }

    /** 下一个令牌；输入读完返回 null。XML 畸形 / 出现 DOCTYPE 时抛 CORRUPT。 */
    Tok next() throws DocumentEngine.DocException {
        if (pos >= end) {
            return null;
        }
        int s = pos;
        if (buf[pos] != '<') {
            while (pos < end && buf[pos] != '<') {
                pos++;
            }
            tok.kind = T_TEXT;
            tok.start = s;
            tok.end = pos;
            tok.nameStart = -1;
            tok.selfClosed = false;
            return tok;
        }
        if (startsWith("<!--")) {
            int close = indexOf("-->", s + 4);
            if (close < 0) {
                throw corrupt("XML 注释没有闭合");
            }
            pos = close + 3;
            return misc(s);
        }
        if (startsWith("<![CDATA[")) {
            int close = indexOf("]]>", s + 9);
            if (close < 0) {
                throw corrupt("CDATA 段没有闭合");
            }
            pos = close + 3;
            tok.kind = T_TEXT;
            tok.start = s;
            tok.end = pos;
            tok.nameStart = -1;
            tok.selfClosed = false;
            return tok;
        }
        if (startsWith("<!DOCTYPE") || startsWith("<!doctype")) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                "XML 里声明了 DTD/DOCTYPE，为安全起见拒绝处理（可能带外部实体注入）");
        }
        if (startsWith("<?")) {
            int close = indexOf("?>", s + 2);
            if (close < 0) {
                throw corrupt("XML 声明 / 处理指令没有闭合");
            }
            pos = close + 2;
            return misc(s);
        }
        if (pos + 1 >= end) {
            throw corrupt("标签没有闭合");
        }
        if (buf[pos + 1] == '/') {
            int gt = indexOfByte('>', pos + 2);
            if (gt < 0) {
                throw corrupt("闭标签没有闭合");
            }
            tok.kind = T_CLOSE;
            tok.start = s;
            tok.end = gt + 1;
            tok.nameStart = pos + 2;
            tok.nameEnd = gt;
            tok.selfClosed = false;
            pos = gt + 1;
            return tok;
        }
        int i = pos + 1;
        while (i < end && !isNameDelim(buf[i])) {
            i++;
        }
        if (i >= end) {
            throw corrupt("开标签没有闭合");
        }
        tok.kind = T_OPEN;
        tok.nameStart = pos + 1;
        tok.nameEnd = i;
        int quote = 0;
        int j = i;
        while (j < end) {
            byte b = buf[j];
            if (quote != 0) {
                if (b == quote) {
                    quote = 0;
                }
            } else if (b == '"' || b == '\'') {
                quote = b;
            } else if (b == '>') {
                break;
            }
            j++;
        }
        if (j >= end) {
            throw corrupt("开标签没有闭合");
        }
        tok.selfClosed = j > pos + 1 && buf[j - 1] == '/';
        tok.kind = tok.selfClosed ? T_EMPTY : T_OPEN;
        tok.start = s;
        tok.end = j + 1;
        pos = j + 1;
        return tok;
    }

    // ------------------------------------------------------------------
    // 属性
    // ------------------------------------------------------------------

    /** 在 open / empty 标签的原始字节里按本地名找属性值（已解码实体）；没有返回 null。 */
    String attr(Tok t, String localName) throws DocumentEngine.DocException {
        return attrInTag(buf, t.start, t.end, localName);
    }

    /** 静态版：在 [tagStart, tagEnd) 的标签字节里按本地名找属性值；没有返回 null。 */
    static String attrInTag(byte[] buf, int tagStart, int tagEnd, String localName)
            throws DocumentEngine.DocException {
        int[] rg = new int[2];
        if (!attrRange(buf, tagStart, tagEnd, localName, rg)) {
            return null;
        }
        return decode(buf, rg[0] + 1, rg[1] - 1);
    }

    /**
     * 定位标签里属性值的带引号字节范围：rg[0]＝开引号下标，rg[1]＝闭引号后一位；找到返回 true。
     */
    static boolean attrRange(byte[] buf, int tagStart, int tagEnd, String localName, int[] rg) {
        int stop = tagEnd - 1;
        if (stop > tagStart && buf[stop - 1] == '/') {
            stop = tagEnd - 2;
        }
        int p = tagStart + 1;
        while (p < stop && !isNameDelim(buf[p])) {
            p++;
        }
        while (p < stop) {
            while (p < stop && isSpace(buf[p])) {
                p++;
            }
            if (p >= stop) {
                break;
            }
            int nameS = p;
            while (p < stop && !isSpace(buf[p]) && buf[p] != '=') {
                p++;
            }
            int nameE = p;
            while (p < stop && isSpace(buf[p])) {
                p++;
            }
            if (p >= stop || buf[p] != '=') {
                continue;
            }
            p++;
            while (p < stop && isSpace(buf[p])) {
                p++;
            }
            if (p >= stop || (buf[p] != '"' && buf[p] != '\'')) {
                continue;
            }
            byte quote = buf[p];
            int valueS = p;
            p++;
            while (p < stop && buf[p] != quote) {
                p++;
            }
            if (p >= stop) {
                return false;
            }
            int valueE = p + 1;
            if (localNameMatches(buf, nameS, nameE, localName)) {
                rg[0] = valueS;
                rg[1] = valueE;
                return true;
            }
            p = valueE;
        }
        return false;
    }

    /**
     * 生成把标签里属性 localName 的值改成 newValue 的字节；没有该属性就追加到标签尾（保留自闭合形态）。
     */
    static byte[] tagWithAttrValue(byte[] buf, int tagStart, int tagEnd, String localName, String newValue) {
        int[] rg = new int[2];
        ByteArrayOutputStream out = new ByteArrayOutputStream(tagEnd - tagStart + newValue.length() + 16);
        byte[] valueBytes = encodeAttr(newValue);
        if (attrRange(buf, tagStart, tagEnd, localName, rg)) {
            out.write(buf, tagStart, rg[0] + 1 - tagStart);
            out.write(valueBytes, 0, valueBytes.length);
            out.write(buf, rg[1] - 1, tagEnd - (rg[1] - 1));
        } else {
            int tail = tagEnd - 1;
            if (tail > tagStart && buf[tail - 1] == '/') {
                tail = tagEnd - 2;
            }
            out.write(buf, tagStart, tail - tagStart);
            out.write(' ');
            byte[] pair = (localName + "=\"" + escapeAttr(newValue) + "\"").getBytes(StandardCharsets.UTF_8);
            out.write(pair, 0, pair.length);
            out.write(buf, tail, tagEnd - tail);
        }
        return out.toByteArray();
    }

    /** 标签里有没有这个属性。 */
    static boolean hasAttr(byte[] buf, int tagStart, int tagEnd, String localName) {
        return attrRange(buf, tagStart, tagEnd, localName, new int[2]);
    }

    /**
     * 文字节点的开标签收尾：新文字首尾带空格而节点又没标 xml:space="preserve" 时补上属性；
     * 不需要就原字节返回（保真）。注意 xml 是保留前缀，属性按本地名 space 找。
     */
    static byte[] tagWithAttrIfMissingAndNeeded(byte[] buf, int tagStart, int tagEnd, String newText) {
        if (!newText.equals(newText.trim())) {
            int[] rg = new int[2];
            if (!attrRange(buf, tagStart, tagEnd, "space", rg)) {
                return tagWithAttrValue(buf, tagStart, tagEnd, "xml:space", "preserve");
            }
        }
        return Arrays.copyOfRange(buf, tagStart, tagEnd);
    }

    // ------------------------------------------------------------------
    // 文本编解码
    // ------------------------------------------------------------------

    /** 令牌的文本：T_TEXT 才有意义；CDATA 段剥壳取原文（不解实体），普通文本解实体。 */
    String tokenText(Tok t) throws DocumentEngine.DocException {
        if (isCdata(t.start)) {
            return new String(buf, t.start + 9, (t.end - t.start) - 12, StandardCharsets.UTF_8);
        }
        return decode(buf, t.start, t.end);
    }

    /** 把 [from, to) 的字节按 UTF-8 解码并解 XML 实体；未知实体一律拒绝（防实体注入）。 */
    static String decode(byte[] buf, int from, int to) throws DocumentEngine.DocException {
        String raw = new String(buf, from, to - from, StandardCharsets.UTF_8);
        if (raw.indexOf('&') < 0) {
            return raw;
        }
        StringBuilder b = new StringBuilder(raw.length());
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c != '&') {
                b.append(c);
                i++;
                continue;
            }
            int semi = raw.indexOf(';', i + 1);
            if (semi < 0) {
                throw corruptText("XML 里有个「&」后面没有闭合的实体（文件可能已损坏）");
            }
            String ent = raw.substring(i + 1, semi);
            switch (ent) {
                case "amp" -> b.append('&');
                case "lt" -> b.append('<');
                case "gt" -> b.append('>');
                case "quot" -> b.append('"');
                case "apos" -> b.append('\'');
                default -> appendNumericEntity(b, ent);
            }
            i = semi + 1;
        }
        return b.toString();
    }

    /** 处理 &#123; 与 &#x1F600; 形式的数字实体；不认识的一律拒绝。 */
    private static void appendNumericEntity(StringBuilder b, String ent) throws DocumentEngine.DocException {
        try {
            int cp;
            if (ent.startsWith("#x") || ent.startsWith("#X")) {
                cp = Integer.parseInt(ent.substring(2), 16);
            } else if (ent.startsWith("#")) {
                cp = Integer.parseInt(ent.substring(1));
            } else {
                throw corruptText("XML 里有不认识的实体引用 &" + ent + ";（可能带外部实体注入）");
            }
            b.append(Character.toChars(cp));
        } catch (NumberFormatException nfe) {
            throw corruptText("XML 里的数字实体 &" + ent + "; 不合法");
        } catch (IllegalArgumentException iae) {
            throw corruptText("XML 里的实体 &" + ent + "; 不是合法的字符码位");
        }
    }

    /** 文本转 XML 字节：& < > 转义，其余原样 UTF-8。 */
    static byte[] encodeText(String s) {
        return escape(s, false).getBytes(StandardCharsets.UTF_8);
    }

    /** 属性值转义：& < > " 都转。 */
    static byte[] encodeAttr(String s) {
        return escape(s, true).getBytes(StandardCharsets.UTF_8);
    }

    private static String escape(String s, boolean quoteToo) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append(quoteToo ? "&quot;" : "\"");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    private static String escapeAttr(String s) {
        return escape(s, true);
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    /** 从 buf 的 [from, to) 复制到输出流。 */
    static void copy(OutputStream out, byte[] buf, int from, int to) throws IOException {
        out.write(buf, from, to - from);
    }

    /** 内存输出流的写（ByteArrayOutputStream 的 write 不声明受检异常，内存写也不会失败）。 */
    static void write(ByteArrayOutputStream out, byte[] buf, int from, int to) {
        out.write(buf, from, to - from);
    }

    /** 同上，写一段现成字节。 */
    static void writeBytes(ByteArrayOutputStream out, byte[] bytes) {
        out.write(bytes, 0, bytes.length);
    }

    /** 同上，写一个字节。 */
    static void writeByte(ByteArrayOutputStream out, int b) {
        out.write(b);
    }

    private boolean isCdata(int at) {
        return at + 9 <= end && buf[at] == '<' && buf[at + 1] == '!' && buf[at + 2] == '['
            && buf[at + 3] == 'C' && buf[at + 4] == 'D' && buf[at + 5] == 'A' && buf[at + 6] == 'T'
            && buf[at + 7] == 'A' && buf[at + 8] == '[';
    }

    private boolean startsWith(String ascii) {
        int len = ascii.length();
        if (pos + len > end) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (buf[pos + i] != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private int indexOf(String ascii, int from) {
        int len = ascii.length();
        for (int i = Math.max(from, pos); i + len <= end; i++) {
            boolean hit = true;
            for (int k = 0; k < len; k++) {
                if (buf[i + k] != ascii.charAt(k)) {
                    hit = false;
                    break;
                }
            }
            if (hit) {
                return i;
            }
        }
        return -1;
    }

    private int indexOfByte(char c, int from) {
        for (int i = Math.max(from, pos); i < end; i++) {
            if (buf[i] == c) {
                return i;
            }
        }
        return -1;
    }

    private Tok misc(int start) {
        tok.kind = T_MISC;
        tok.start = start;
        tok.end = pos;
        tok.nameStart = -1;
        tok.selfClosed = false;
        return tok;
    }

    private static boolean localNameMatches(byte[] buf, int nameS, int nameE, String localName) {
        int s = nameS;
        for (int i = nameS; i < nameE; i++) {
            if (buf[i] == ':') {
                s = i + 1;
            }
        }
        if (nameE - s != localName.length()) {
            return false;
        }
        for (int i = 0; i < localName.length(); i++) {
            if (buf[s + i] != localName.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNameDelim(byte b) {
        return b == ' ' || b == '\t' || b == '\r' || b == '\n' || b == '/' || b == '>';
    }

    private static boolean isSpace(byte b) {
        return b == ' ' || b == '\t' || b == '\r' || b == '\n';
    }

    private static DocumentEngine.DocException corrupt(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT, what);
    }

    private static DocumentEngine.DocException corruptText(String what) {
        return corrupt(what);
    }
}
