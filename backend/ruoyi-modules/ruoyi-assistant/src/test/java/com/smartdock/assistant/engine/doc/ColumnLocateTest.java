package com.smartdock.assistant.engine.doc;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 3 条：列与表的定位——表头 / 列字母 / 序号；表名 / 序号；找不到列时话里带可用表头。 */
@Tag("local")
class ColumnLocateTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void 按表头文字定位_大小写空格不敏感() throws Exception {
        byte[] out = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, " remark ", "rename_header", null, null, null, "备注")).bytes();
        try (Workbook wb = Fixtures.openXlsx(out)) {
            assertEquals("备注", wb.getSheet("订单").getRow(0).getCell(5).getStringCellValue(),
                "小写加空格也要认出 Remark 列");
        }
    }

    @Test
    void 按列字母和序号定位() throws Exception {
        // 字母 C = 价格列
        byte[] byLetter = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "C", "divide", 2.0, null, null, null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(byLetter)) {
            assertEquals(1.75, wb.getSheet("订单").getRow(1).getCell(2).getNumericCellValue(), 1e-9);
        }
        // 序号 3 = 价格列（1 起算）
        byte[] byIndex = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit(null, "3", "divide", 2.0, null, null, null)).bytes();
        try (Workbook wb = Fixtures.openXlsx(byIndex)) {
            assertEquals(1.75, wb.getSheet("订单").getRow(1).getCell(2).getNumericCellValue(), 1e-9);
        }
    }

    @Test
    void 按表名和序号定位表() throws Exception {
        // 「汇总」是没有表头的表（第一行「总计 | 250」就是数据）：调用方明说第一行是数据，第一行才参与计算
        // 表名定位：在「汇总」上改 B 列（数值 250 ÷ 5 = 50）
        byte[] byName = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit("汇总", "B", "divide", 5.0, null, null, null, true)).bytes();
        try (Workbook wb = Fixtures.openXlsx(byName)) {
            Sheet s2 = wb.getSheet("汇总");
            assertEquals(50, (int) s2.getRow(0).getCell(1).getNumericCellValue(), "汇总表的 250 除以 5 = 50");
            // 订单表不许被带累
            assertEquals(3.5, wb.getSheet("订单").getRow(1).getCell(2).getNumericCellValue(), 1e-9);
        }
        // 序号定位：第 2 张表
        byte[] byIndex = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit("2", "B", "multiply", 2.0, null, null, null, true)).bytes();
        try (Workbook wb = Fixtures.openXlsx(byIndex)) {
            assertEquals(500, (int) wb.getSheet("汇总").getRow(0).getCell(1).getNumericCellValue());
        }
    }

    @Test
    void 没有表头的表_不说就不动第一行_话里给出路() throws Exception {
        // 「表头那一格是数字」有两种可能：数字表头（年份 2024）／这张表根本没有表头（「总计 | 250」）。
        // 数据上分不出来 → 不猜：默认当表头、不动，并在 note 里说清下一步（2026-12-06 接进文档工具箱时定）
        EditResult guessed = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit("汇总", "B", "divide", 5.0, null, null, null));
        assertEquals(0, guessed.changed(), "默认把第一行当表头：不算");
        assertTrue(guessed.note() != null && guessed.note().contains("250") && guessed.note().contains("没有表头"),
            "话里要点明那一格的值和两种可能（下一步由调用方按自己的参数名补）: " + guessed.note());
        try (Workbook wb = Fixtures.openXlsx(guessed.bytes())) {
            assertEquals(250, (int) wb.getSheet("汇总").getRow(0).getCell(1).getNumericCellValue(), "没动");
        }

        // 明说了就按数据算
        EditResult said = engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
            new ColumnEdit("汇总", "B", "divide", 5.0, null, null, null, true));
        assertEquals(1, said.changed());
        assertEquals(null, said.note(), "明说了就没有疑问要提醒");

        // 按表头文字找到的列：第一行一定就是表头，再说「第一行是数据」是自相矛盾
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit(null, "价格", "divide", 2.0, null, null, null, true)));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e.code());
        assertTrue(e.getMessage().contains("表头"), e.getMessage());
    }

    @Test
    void 找不到列时报错话里有可用表头() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit(null, "不存在", "divide", 2.0, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.NOT_FOUND, e.code());
        String msg = e.getMessage();
        assertTrue(msg.contains("价格"), "可用表头里该列出「价格」：" + msg);
        assertTrue(msg.contains("Remark"), "可用表头里该列出「Remark」：" + msg);
        assertTrue(msg.contains("不存在"), "报错话里该带上没找到的列名：" + msg);
    }

    @Test
    void 找不到表时报错话里列出全部表名() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit("没有的表", "A", "divide", 2.0, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.NOT_FOUND, e.code());
        assertTrue(e.getMessage().contains("订单") && e.getMessage().contains("汇总"),
            "报错话里该列出可用的表名：" + e.getMessage());
    }

    @Test
    void 序号超出范围也要报NOT_FOUND() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.ordersXlsx(), "订单.xlsx",
                new ColumnEdit("9", "A", "divide", 2.0, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.NOT_FOUND, e.code());
    }
}
