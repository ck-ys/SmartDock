package com.smartdock.assistant.engine.doc;

/** 字符预算：边抽边数，到上限就截断并做标记——大文件不许先整份抽完再截。 */
final class TextBudget {

    private final StringBuilder sb = new StringBuilder();
    private final int max;
    private boolean truncated;

    /** maxChars 为最大字符数。 */
    TextBudget(int maxChars) {
        this.max = maxChars;
    }

    /** 追加一段文字；预算用尽时按字符截断。返回 false 表示已经截断、调用方应停止抽取。 */
    boolean add(String s) {
        if (truncated) {
            return false;
        }
        if (s.isEmpty()) {
            return true;
        }
        int room = max - sb.length();
        if (room <= 0) {
            truncated = true;
            return false;
        }
        if (s.length() <= room) {
            sb.append(s);
            return true;
        }
        int cut = room;
        // 别切在半个字上：emoji / 生僻字在 Java 里是两个 char（代理对），预算正好卡在中间就把整个字让出去
        if (cut > 0 && cut < s.length() && Character.isHighSurrogate(s.charAt(cut - 1))
            && Character.isLowSurrogate(s.charAt(cut))) {
            cut--;
        }
        sb.append(s, 0, cut);
        truncated = true;
        return false;
    }

    /** 是否已截断。 */
    boolean truncated() {
        return truncated;
    }

    /** 已收下的字符数。 */
    int length() {
        return sb.length();
    }

    /** 结果：截断过的在末尾加「…（已截断）」。 */
    String result() {
        return truncated ? sb + "…（已截断）" : sb.toString();
    }
}
