package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayOutputStream;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 4 条：replace_map 与 rename_header。 */
@Tag("local")
class ColumnOpsTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void replace_map数字换数字() throws Exception {
        byte[] in = Fixtures.ordersXlsx();
        short styleBefore;
        try (Workbook wb = Fixtures.openXlsx(in)) {
            styleBefore = wb.getSheet("订单").getRow(1).getCell(2).getCellStyle().getIndex();
        }
        // 价格列 3.5 换成 9.9：原单元格是数值、新值能解析成数 → 写数值
        byte[] out = engine.setColumn(in, "订单.xlsx",
            new ColumnEdit(null, "价格", "replace_map", null, null,
                Map.of("3.5", "9.9", "2", "1"), null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(out)) {
            Sheet s = wb.getSheet("订单");
            Cell c2 = s.getRow(1).getCell(2);
            assertEquals(CellType.NUMERIC, c2.getCellType(), "数值换数值后还该是数值单元格");
            assertEquals(9.9, c2.getNumericCellValue(), 1e-9);
            // 2.0 的显示值是「2」，对照表键「2」→ 1
            Cell c3 = s.getRow(2).getCell(2);
            assertEquals(1.0, c3.getNumericCellValue(), 1e-9);
            // 文本「特价」在名称列 B4；价格列的 99.0 和合计行的 8.25 不在键里，不许动
            assertEquals("特价", s.getRow(3).getCell(1).getStringCellValue());
            assertEquals(99.0, s.getRow(3).getCell(2).getNumericCellValue(), 1e-9);
            assertEquals(8.25, s.getRow(4).getCell(2).getNumericCellValue(), 1e-9);
            // 样式索引不许掉
            assertEquals(styleBefore, c2.getCellStyle().getIndex(), "换了值样式索引也要保住");
        }
    }

    @Test
    void replaceMap仅改命中的普通值且保留公式格式与复算能力() throws Exception {
        byte[] in;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("报价");
            sheet.createRow(0).createCell(1).setCellValue("价格");
            sheet.createRow(1).createCell(0).setCellValue(50);
            sheet.getRow(1).createCell(1).setCellFormula("A2*2");
            sheet.createRow(2).createCell(1).setCellFormula("A2+50");
            sheet.createRow(3).createCell(1).setCellValue(100);
            sheet.getRow(3).createCell(0).setCellValue(100);
            sheet.getRow(3).createCell(2).setCellFormula("A4");
            sheet.createRow(4).createCell(1).setCellValue("待定");
            sheet.createRow(5).createCell(1).setCellFormula("A2*3");
            var money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            for (int i = 1; i <= 3; i++) {
                sheet.getRow(i).getCell(1).setCellStyle(money);
            }
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.write(bytes);
            in = bytes.toByteArray();
        }
        byte[] original = in.clone();
        EditResult result = engine.setColumn(in, "报价.xlsx",
            new ColumnEdit(null, "价格", "replace_map", null, null, Map.of("100", "200"), null));

        assertArrayEquals(original, in);
        try (Workbook wb = Fixtures.openXlsx(result.bytes())) {
            Sheet sheet = wb.getSheetAt(0);
            Cell b2 = sheet.getRow(1).getCell(1);
            Cell b3 = sheet.getRow(2).getCell(1);
            Cell b4 = sheet.getRow(3).getCell(1);
            assertEquals(CellType.FORMULA, b2.getCellType());
            assertEquals(CellType.FORMULA, b3.getCellType());
            assertEquals("A2*2", b2.getCellFormula());
            assertEquals("A2+50", b3.getCellFormula());
            assertEquals(100d, b2.getNumericCellValue());
            assertEquals(100d, b3.getNumericCellValue());
            assertEquals(CellType.NUMERIC, b4.getCellType());
            assertEquals(200d, b4.getNumericCellValue());
            for (int i = 1; i <= 3; i++) {
                assertEquals("#,##0.00", sheet.getRow(i).getCell(1).getCellStyle().getDataFormatString());
            }
            assertEquals(100d, sheet.getRow(3).getCell(0).getNumericCellValue());
            assertEquals("A4", sheet.getRow(3).getCell(2).getCellFormula());
            assertEquals("待定", sheet.getRow(4).getCell(1).getStringCellValue());
            assertEquals("A2*3", sheet.getRow(5).getCell(1).getCellFormula());
            sheet.getRow(1).getCell(0).setCellValue(60);
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            assertEquals(120d, b2.getNumericCellValue());
            assertEquals(110d, b3.getNumericCellValue());
        }
        assertEquals(1, result.changed());
        assertEquals(2, result.skipped(), "未命中的公式和其它列都不计入");
        assertTrue(result.summary().contains("跳过 2 格公式"), result.summary());
    }

    @Test
    void replace_map数字换文字() throws Exception {
        // 价格列 3.5 换成「打折」：新值不是数 → 写字符串（内联字符串）
        byte[] out = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "价格", "replace_map", null, null,
                Map.of("3.5", "打折"), null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(out)) {
            Sheet s = wb.getSheet("订单");
            assertEquals("打折", s.getRow(1).getCell(2).getStringCellValue());
        }
        // 名称列的文字换成新名（显示值精确相等）
        byte[] out2 = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "名称", "replace_map", null, null,
                Map.of("苹果", "红苹果"), null)).bytes();
        try (Workbook wb2 = Fixtures.openXlsx(out2)) {
            assertEquals("红苹果", wb2.getSheet("订单").getRow(1).getCell(1).getStringCellValue());
        }
    }

    @Test
    void rename_header改表头不动样式() throws Exception {
        byte[] in = Fixtures.ordersXlsx();
        short styleBefore;
        try (Workbook wb = Fixtures.openXlsx(in)) {
            styleBefore = wb.getSheet("订单").getRow(0).getCell(2).getCellStyle().getIndex();
        }
        EditResult out = engine.setColumn(in, "订单.xlsx", new ColumnEdit(null, "价格", "rename_header",
            null, null, null, "单价"));
        assertEquals(1, out.changed(), "改表头成功就是 1 个单元格");
        byte[] bytes = out.bytes();
        try (Workbook wb = Fixtures.openXlsx(bytes)) {
            Sheet s = wb.getSheet("订单");
            assertEquals("单价", s.getRow(0).getCell(2).getStringCellValue());
            assertEquals("编号", s.getRow(0).getCell(0).getStringCellValue(), "别的表头不许动");
            assertEquals(styleBefore, s.getRow(0).getCell(2).getCellStyle().getIndex(), "表头样式索引要保住");
        }
    }

    @Test
    void divide的decimals四舍五入并去尾零() throws Exception {
        // 3.5 / 3 = 1.16666...，默认 4 位 → 1.1667；2.0 / 3 = 0.6667
        byte[] out = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "价格", "divide", 3.0, null, null, null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(out)) {
            Sheet s = wb.getSheet("订单");
            assertEquals(1.1667, s.getRow(1).getCell(2).getNumericCellValue(), 1e-9);
            assertEquals(0.6667, s.getRow(2).getCell(2).getNumericCellValue(), 1e-9);
        }
        // 指定 2 位 → 1.17
        byte[] out2 = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "价格", "divide", 3.0, 2, null, null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(out2)) {
            assertEquals(1.17, wb.getSheet("订单").getRow(1).getCell(2).getNumericCellValue(), 1e-9);
        }
    }

    @Test
    void multiply乘完去尾零() throws Exception {
        byte[] out = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "数量", "multiply", 2.5, null, null, null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(out)) {
            Sheet s = wb.getSheet("订单");
            assertEquals(10.0, s.getRow(1).getCell(3).getNumericCellValue(), 1e-9);
            assertEquals(25.0, s.getRow(2).getCell(3).getNumericCellValue(), 1e-9);
        }
    }

    @Test
    void 除以零与参数不合法报BAD_ARGUMENT() throws Exception {
        DocumentEngine.DocException e1 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit(null, "价格", "divide", 0.0, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e1.code());
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit(null, "价格", "divide", null, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e2.code());
        DocumentEngine.DocException e3 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit(null, "价格", "神奇操作", null, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e3.code());
        DocumentEngine.DocException e4 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit(null, "价格", "replace_map", null, null, java.util.Map.of(), null)));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e4.code());
    }
}
