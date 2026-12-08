package com.smartdock.assistant.engine.doc;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 9 条：inspect 四种格式的结构字段对得上。 */
@Tag("local")
class InspectTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void xlsx出每张表的概览和样例行() throws Exception {
        InspectResult r = engine.inspect(Fixtures.ordersXlsx(), "订单.xlsx");
        assertEquals(DocumentEngine.Format.XLSX, r.format());
        assertEquals(2, r.sheets().size());
        SheetView v1 = r.sheets().get(0);
        assertEquals("订单", v1.name());
        assertEquals(1, v1.firstRow(), "第一行有内容 → 首行是第 1 行");
        assertEquals(5, v1.lastRow(), "最后一行有内容的是第 5 行（1 起算，合计行）");
        assertEquals(6, v1.cols(), "六个表头列");
        assertEquals(6, v1.headers().size());
        assertEquals("编号", v1.headers().get(0));
        assertEquals("Remark", v1.headers().get(5));
        SheetView v2 = r.sheets().get(1);
        assertEquals("汇总", v2.name());
        assertTrue(r.cells() > 0);
        // sample：第一张表前 8 行（有内容的 5 行）
        assertEquals(5, r.sample().size());
        assertEquals("编号\t名称\t价格\t数量\t金额\tRemark", r.sample().get(0), "显示值按制表符拼");
        assertTrue(r.sample().get(1).startsWith("1001\t苹果\t3.5\t4\t14"), "公式单元格按缓存值显示：" + r.sample().get(1));
        assertTrue(r.outline().isEmpty(), "xlsx 没有 outline");
        assertEquals(0, r.pages());
        assertEquals(0, r.slides());
    }

    @Test
    void docx出标题大纲与段落数() throws Exception {
        InspectResult r = engine.inspect(Fixtures.runsDocx(), "通知.docx");
        assertEquals(DocumentEngine.Format.DOCX, r.format());
        // outline：按文档顺序的两枚标题
        assertEquals(2, r.outline().size());
        assertEquals("# 项目背景", r.outline().get(0));
        assertEquals("## 详情", r.outline().get(1));
        // paragraphs：正文五段（两枚标题 + 三段正文） + 表格两个单元格里的段落 = 7
        assertEquals(7, r.paragraphs());
        // sample：前 30 个非空段落
        assertTrue(r.sample().contains("Hello World"));
        assertTrue(r.sample().contains("Hello world"), "跨 run 拼整句");
        assertTrue(r.sample().contains("再见"));
        assertTrue(r.sheets().isEmpty());
        assertEquals(0, r.pages());
        assertEquals(0, r.slides());
    }

    @Test
    void pptx出页数与每页标题() throws Exception {
        InspectResult r = engine.inspect(Fixtures.twoSlidesPptx(), "汇报.pptx");
        assertEquals(DocumentEngine.Format.PPTX, r.format());
        assertEquals(2, r.slides());
        assertEquals(2, r.outline().size(), "outline ＝ 每页标题");
        assertEquals("Q3季度总结", r.outline().get(0));
        assertEquals("Q3季度复盘", r.outline().get(1));
        assertEquals(2, r.sample().size());
        assertTrue(r.sample().get(0).startsWith("第1页："), "每页一行「第 N 页：标题 ｜ 正文」：" + r.sample().get(0));
        assertTrue(r.sample().get(0).contains("Q3季度总结"));
        assertTrue(r.sample().get(0).contains("Meeting记录"), "样例里要有正文：" + r.sample().get(0));
        assertEquals(0, r.paragraphs());
    }

    @Test
    void pdf出页数与首页摘要() throws Exception {
        InspectResult r = engine.inspect(Fixtures.twoPagesPdf(), "手册.pdf");
        assertEquals(DocumentEngine.Format.PDF, r.format());
        assertEquals(2, r.pages());
        assertEquals(1, r.sample().size());
        assertTrue(r.sample().get(0).contains("Alpha beta gamma report"), "第一页文字：" + r.sample().get(0));
        assertFalse(r.sample().get(0).contains("Second page"), "只抽第一页，不许带出第二页");
        assertEquals(0, r.paragraphs(), "PDF 的 paragraphs 固定 0");
        assertTrue(r.sheets().isEmpty());
        assertTrue(r.outline().isEmpty());
    }
}
