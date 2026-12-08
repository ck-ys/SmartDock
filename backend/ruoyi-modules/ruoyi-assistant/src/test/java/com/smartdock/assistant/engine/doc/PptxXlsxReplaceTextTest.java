package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayInputStream;
import java.util.Arrays;

import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 6 条：pptx replaceText（跨页、跨 run）；xlsx replaceText（共享字符串 + 内联字符串）。 */
@Tag("local")
class PptxXlsxReplaceTextTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void pptx跨页都换并计数对() throws Exception {
        // 「季度」出现在两页的标题里
        EditResult out = engine.replaceText(Fixtures.twoSlidesPptx(), "汇报.pptx", "季度", "年度");
        assertEquals(2, out.changed(), "两页标题各一处");
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(out.bytes()))) {
            assertEquals("Q3年度总结", textOf(ppt, 0, 0), "第一页标题要换到");
            assertEquals("Q3年度复盘", textOf(ppt, 1, 0), "第二页标题要换到");
        }
    }

    @Test
    void pptx跨run的词能拼起来替换() throws Exception {
        // 第一页正文「Meeting记录」拆在三个 run（M｜ee｜ting记录）；整词换掉
        EditResult out = engine.replaceText(Fixtures.twoSlidesPptx(), "汇报.pptx", "Meeting", "例会");
        assertEquals(1, out.changed());
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(out.bytes()))) {
            assertEquals("例会记录", textOf(ppt, 0, 1), "跨 run 的词要整体换掉");
        }
    }

    @Test
    void xlsx共享字符串里的字换() throws Exception {
        // 「苹果」在共享字符串里
        EditResult out = engine.replaceText(Fixtures.ordersXlsx(), "订单.xlsx", "苹果", "红苹果");
        assertEquals(1, out.changed());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.bytes()))) {
            XSSFSheet s = wb.getSheet("订单");
            assertEquals("红苹果", s.getRow(1).getCell(1).getStringCellValue());
            // 别的共享字符串不许被带累
            assertEquals("编号", s.getRow(0).getCell(0).getStringCellValue());
        }
    }

    @Test
    void xlsx内联字符串里的字换且空格语义保住() throws Exception {
        byte[] in = Fixtures.inlineStrXlsx();
        EditResult out = engine.replaceText(in, "表1.xlsx", "带空格", "空格带");
        assertEquals(1, out.changed(), "内联字符串里出现一处");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.bytes()))) {
            XSSFSheet s = wb.getSheet("表1");
            assertEquals(" 空格带 ", s.getRow(0).getCell(1).getStringCellValue(),
                "内联字符串里首尾的空格要原样保住");
            assertEquals("名称", s.getRow(0).getCell(0).getStringCellValue(), "别的单元格不许动");
            assertEquals(12.5, s.getRow(0).getCell(2).getNumericCellValue(), 1e-9, "数值单元格不许动");
        }
    }

    @Test
    void xlsx共享字符串与内联字符串同题都换() throws Exception {
        // 「香蕉」在共享字符串（orders 夹具）与内联字符串（inline 夹具）里各一处——分开两份文件验证口径一致
        EditResult o1 = engine.replaceText(Fixtures.ordersXlsx(), "订单.xlsx", "香蕉", "芒果");
        assertEquals(1, o1.changed());
        EditResult o2 = engine.replaceText(Fixtures.inlineStrXlsx(), "表1.xlsx", "香蕉", "芒果");
        assertEquals(1, o2.changed());
    }

    @Test
    void 没匹配到时changed为0字节原样() throws Exception {
        byte[] in = Fixtures.twoSlidesPptx();
        EditResult out = engine.replaceText(in, "汇报.pptx", "没有这个词", "啥");
        assertEquals(0, out.changed());
        assertTrue(Arrays.equals(in, out.bytes()), "没改动时字节要原样返回");
    }

    /** 取第 slideIdx 页第 shapeIdx 个可写字形状的文字。 */
    private static String textOf(XMLSlideShow ppt, int slideIdx, int shapeIdx) {
        var slide = ppt.getSlides().get(slideIdx);
        int seen = 0;
        for (var shape : slide.getPlaceholders()) {
            if (shape instanceof XSLFTextShape ts) {
                if (seen == shapeIdx) {
                    return ts.getText();
                }
                seen++;
            }
        }
        throw new IllegalStateException("没有第 " + shapeIdx + " 个形状");
    }
}
