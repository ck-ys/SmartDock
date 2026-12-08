package com.smartdock.assistant.engine.doc;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 字符预算的截断点（第二轮多审代 m4 席 P2-11，2026-12-06）：emoji / 生僻字在 Java 里占两个 char（UTF-16 代理对），
 * 预算正好切在中间时会留下半个——抽出来的文字末尾是一个孤立的乱码方块，紧跟着「…（已截断）」还像是截断符号的一部分。
 */
@Tag("local")
class TextBudgetTest {

    @Test
    void 截断不把一个字切成两半() {
        // "ab👍cd"：预算 3 → a、b 之后只剩 1 个字符，正好切在 👍（两个 char）中间
        TextBudget cut = new TextBudget(3);
        assertTrue(cut.add("ab"));
        assertFalse(cut.add("👍cd"), "放不下就停");
        assertTrue(cut.result().startsWith("ab…"), "整个 👍 不要，也不留半个：" + describe(cut.result()));
    }

    @Test
    void 预算正好放下整个字时照常收下() {
        // 预算 4：a、b、👍（两个 char）正好占满
        TextBudget fits = new TextBudget(4);
        assertTrue(fits.add("ab"));
        assertFalse(fits.add("👍cd"), "👍 之后的 cd 放不下，还是要标截断");
        assertTrue(fits.result().startsWith("ab👍…"), fits.result());
    }

    @Test
    void 一上来就切在字的中间_结果是空的加截断标记() {
        TextBudget tiny = new TextBudget(1);
        assertFalse(tiny.add("👍"));
        assertTrue(tiny.result().startsWith("…"), describe(tiny.result()));
    }

    @Test
    void 增补平面的生僻字同理() {
        // 𠀋（U+2000B）：也是代理对
        TextBudget budget = new TextBudget(2);
        assertTrue(budget.add("𠀋"));      // 两个 char，正好占满
        assertFalse(budget.add("x"));
        assertTrue(budget.result().startsWith("𠀋…"), budget.result());
    }

    /** 把结果里的代理对情况说清楚，断言失败时一眼看出是「半个字」 */
    private static String describe(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c) && (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1)))) {
                sb.append("[半个字 U+").append(Integer.toHexString(c).toUpperCase()).append(']');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
