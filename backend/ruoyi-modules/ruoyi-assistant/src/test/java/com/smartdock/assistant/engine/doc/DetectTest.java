package com.smartdock.assistant.engine.doc;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 对应测试要求第 1 条：认格式——四种格式各一个、后缀和魔数对不上、不支持的后缀。 */
@Tag("local")
class DetectTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void 四种格式各认对一个() throws Exception {
        assertEquals(DocumentEngine.Format.XLSX, engine.detect(Fixtures.ordersXlsx(), "订单.xlsx"));
        assertEquals(DocumentEngine.Format.DOCX, engine.detect(Fixtures.runsDocx(), "通知.docx"));
        assertEquals(DocumentEngine.Format.PPTX, engine.detect(Fixtures.twoSlidesPptx(), "汇报.pptx"));
        assertEquals(DocumentEngine.Format.PDF, engine.detect(Fixtures.twoPagesPdf(), "手册.pdf"));
    }

    @Test
    void 后缀和魔数对不上要报BAD_MAGIC() throws Exception {
        // xlsx 的字节配上 pdf 的后缀
        DocumentEngine.DocException e1 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(Fixtures.ordersXlsx(), "假装是.pdf"));
        assertEquals(DocumentEngine.DocException.Code.BAD_MAGIC, e1.code());
        // 反过来也一样
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(Fixtures.twoPagesPdf(), "假装是.xlsx"));
        assertEquals(DocumentEngine.DocException.Code.BAD_MAGIC, e2.code());
        // 后缀对但根本不是 zip 的随机字节
        DocumentEngine.DocException e3 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(new byte[] {1, 2, 3, 4, 5}, "乱写的.xlsx"));
        assertEquals(DocumentEngine.DocException.Code.BAD_MAGIC, e3.code());
    }

    @Test
    void 不支持的后缀要报UNSUPPORTED() throws Exception {
        DocumentEngine.DocException e1 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(Fixtures.ordersXlsx(), "表格.csv"));
        assertEquals(DocumentEngine.DocException.Code.UNSUPPORTED, e1.code());
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(Fixtures.runsDocx(), "老文档.doc"));
        assertEquals(DocumentEngine.DocException.Code.UNSUPPORTED, e2.code());
        DocumentEngine.DocException e3 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(Fixtures.runsDocx(), "没有后缀"));
        assertEquals(DocumentEngine.DocException.Code.UNSUPPORTED, e3.code());
    }

    @Test
    void 参数为空报BAD_ARGUMENT() throws Exception {
        DocumentEngine.DocException e1 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(null, "x.xlsx"));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e1.code());
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.detect(Fixtures.ordersXlsx(), "  "));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e2.code());
    }
}
