package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayInputStream;
import java.util.List;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 7 条：markdownToWord——标题 / 段落 / 两种列表 / 粗体 / 表格，用 XWPFDocument 重开核对。 */
@Tag("local")
class MarkdownToWordTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    private static final String MD = """
        # 项目计划

        ## 背景

        这是一个 普通段落，
        软换行接在第二行。

        - 第一项
        - 第二项**加粗的尾巴**

        1. 第一步
        2. 第二步

        ### 小节

        | 列A | 列B |
        | --- | --- |
        | 值1 | 值2 |
        | 值3 | 值4 |

        收尾段落。
        """;

    @Test
    void 标题段落列表粗体表格全部落地() throws Exception {
        EditResult out = engine.markdownToWord(MD, "计划.docx");
        assertEquals("计划.docx", out.fileName());
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            List<XWPFParagraph> ps = doc.getParagraphs();
            // 标题
            assertEquals("Heading1", ps.get(0).getStyle(), "一级标题样式");
            assertEquals("项目计划", ps.get(0).getText());
            assertEquals("Heading2", ps.get(1).getStyle());
            assertEquals("背景", ps.get(1).getText());
            assertEquals("Heading3", ps.get(7).getStyle(), "### 是三级");
            assertEquals("小节", ps.get(7).getText());
            // 普通段落：两行软换行合成一段
            assertEquals("这是一个 普通段落， 软换行接在第二行。", ps.get(2).getText());
            // 无序列表：项目符号 + 内容；粗体拆成独立 run
            assertEquals("• 第一项", ps.get(3).getText());
            XWPFParagraph boldTail = ps.get(4);
            // runs：[• ]、[第二项]、[加粗的尾巴(粗体)]
            assertTrue(boldTail.getRuns().size() >= 3, "项目符号、原文、加粗段要拆成独立 run");
            assertEquals("• ", boldTail.getRuns().get(0).text());
            assertEquals("第二项", boldTail.getRuns().get(1).text());
            assertEquals("加粗的尾巴", boldTail.getRuns().get(2).text());
            assertTrue(boldTail.getRuns().get(2).isBold(), "这段 run 要是粗体");
            // 有序列表：保留原编号
            assertEquals("1. 第一步", ps.get(5).getText());
            assertEquals("2. 第二步", ps.get(6).getText());
            // 表格
            XWPFTable table = doc.getTables().get(0);
            assertEquals(3, table.getRows().size(), "表头 + 两行数据");
            assertEquals("列A", table.getRow(0).getCell(0).getText());
            assertEquals("值3", table.getRow(2).getCell(0).getText());
            assertEquals("值4", table.getRow(2).getCell(1).getText());
            // 收尾
            assertEquals("收尾段落。", ps.get(8).getText());
        }
    }

    @Test
    void 未闭合的星号当普通文字() throws Exception {
        EditResult out = engine.markdownToWord("这句 **没闭合的星号", "x.docx");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            assertEquals("这句 **没闭合的星号", doc.getParagraphs().get(0).getText(),
                "没闭合的 ** 要原样当文字");
        }
    }

    @Test
    void 空内容也能产出合法docx() throws Exception {
        EditResult out = engine.markdownToWord("", "空.docx");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            assertNotNull(doc);
            assertEquals(0, doc.getParagraphs().size());
        }
    }

    @Test
    void 文件名不是docx报BAD_ARGUMENT() throws Exception {
        DocumentEngine.DocException e = assertThrowsDoc("内容", "结果.pdf");
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e.code());
        DocumentEngine.DocException e2 = assertThrowsDoc(null, "结果.docx");
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e2.code());
    }

    private DocumentEngine.DocException assertThrowsDoc(String md, String name) {
        try {
            engine.markdownToWord(md, name);
        } catch (DocumentEngine.DocException e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("应该抛 DocException");
    }
}
