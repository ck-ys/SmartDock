package com.smartdock.assistant.engine.doc;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 8 条：extractText——四种格式 + 截断标记。 */
@Tag("local")
class ExtractTextTest {

    private static final String TRUNCATED = "…（已截断）";

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void xlsx按行制表符抽() throws Exception {
        String text = engine.extractText(Fixtures.ordersXlsx(), "订单.xlsx", 5000);
        assertTrue(text.contains("编号\t名称\t价格\t数量\t金额\tRemark"), "第一行该是表头整行：" + text);
        assertTrue(text.contains("1001\t苹果\t3.5\t4\t14"), "数据行按显示值拼：公式列出缓存值 14：" + text);
        assertTrue(text.contains("1003\t特价\t99\t6\t594"), "文本单元格按原文、99.0 显示成 99：" + text);
        assertFalse(text.contains(TRUNCATED));
    }

    @Test
    void docx抽段落和表格() throws Exception {
        String text = engine.extractText(Fixtures.runsDocx(), "通知.docx", 5000);
        assertTrue(text.contains("Hello World"));
        assertTrue(text.contains("Hello world"), "跨 run 的段落要拼成整句");
        assertTrue(text.contains("甲\t乙&丙"), "表格行按制表符拼");
        assertTrue(text.contains("再见"));
    }

    @Test
    void pptx每页带页码行() throws Exception {
        String text = engine.extractText(Fixtures.twoSlidesPptx(), "汇报.pptx", 5000);
        assertTrue(text.contains("第1页"), "每页前要有页码行：" + text);
        assertTrue(text.contains("第2页"));
        assertTrue(text.contains("Q3季度总结"));
        assertTrue(text.contains("Meeting记录"));
    }

    @Test
    void pdf逐页抽页间换页符() throws Exception {
        String text = engine.extractText(Fixtures.twoPagesPdf(), "手册.pdf", 5000);
        assertTrue(text.contains("Alpha beta gamma report"));
        assertTrue(text.contains("Second page text"));
        assertTrue(text.indexOf('\f') > 0, "两页之间要有换页符");
    }

    @Test
    void 超限截断并带标记() throws Exception {
        String text = engine.extractText(Fixtures.ordersXlsx(), "订单.xlsx", 20);
        assertTrue(text.endsWith(TRUNCATED), "到上限要加「…（已截断）」：" + text);
        assertEquals(20, text.length() - TRUNCATED.length(), "正文部分刚好 20 个字符");
        String longText = engine.extractText(Fixtures.ordersXlsx(), "订单.xlsx", 100000);
        assertFalse(longText.contains(TRUNCATED), "没到上限不许带标记");
    }

    @Test
    void pdf截断不整份抽() throws Exception {
        // 上限很小，第一页内就该截住
        String text = engine.extractText(Fixtures.twoPagesPdf(), "手册.pdf", 5);
        assertTrue(text.endsWith(TRUNCATED));
        assertEquals(5, text.length() - TRUNCATED.length());
        assertFalse(text.contains("Second page text"), "截断后不许再往后翻页抽");
    }

    @Test
    void maxChars非法报BAD_ARGUMENT() {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.extractText(new byte[] {'P', 'K', 3, 4}, "x.xlsx", 0));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e.code());
    }
}
