package com.smartdock.assistant.engine.doc;

import java.time.Duration;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 对应测试要求第 10 条：上限与参数守卫——大小、zip 炸弹、后缀、saveAs 名字、空原文、PDF 拒改。 */
@Tag("local")
class LimitsGuardTest {

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void 文件超过10MB报TOO_LARGE() throws Exception {
        byte[] big = new byte[10 * 1024 * 1024 + 1];
        big[0] = 'P';
        big[1] = 'K';
        big[2] = 3;
        big[3] = 4;
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.inspect(big, "大文件.xlsx"));
        assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code(), "大小在魔数之前先拦：" + e.getMessage());
    }

    @Test
    void zip炸弹报TOO_LARGE() throws Exception {
        // 单条目压缩比约 1000 倍（40MB 全零压成 ~40KB），体积远在「展开后」上限以内，靠比例这条拦
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.inspect(Fixtures.bombXlsx(), "炸弹.xlsx"));
        assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code());
        assertTrue(e.getMessage().contains("压缩比"), "小体积高压缩比的才是炸弹口径: " + e.getMessage());
        // 换个动作也一样拦
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.extractText(Fixtures.bombXlsx(), "炸弹.xlsx", 100));
        assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e2.code());
    }

    /**
     * 2026-12-06 对着 2 GB 的堆实测后收紧：展开后的部件加起来最多 64 MB（原来 200 MB）。
     * 实测（3 个任务同时改、另留 600 MB 给后端自己）：展开 82 MB 的表存活 1.3 GB、停顿 11 次；
     * 164 MB 时存活 1.8 GB、还有一个任务 OOM；定 64 MB 后贴着上限复测，展开 62 MB 的表存活 1.0 GB、不 OOM。
     * 这种文件不是炸弹（压缩比不到 10 倍），话里要说「展开后太大」，不许说「炸弹」，还要给人指条路。
     *
     * <p>下面几条每个都考两种打包法（{@link Fixtures#fatXlsx(int, long, boolean)}）：条目头里不带大小的，
     * 要展开到上限才发现；条目头里带大小的，不用展开就能拒。引擎里这是两段报错代码，哪段话术写歪了都要抓得到。</p>
     */
    @Test
    void 展开后超过64MB的部件被拒_话里说是展开后太大不是炸弹() throws Exception {
        for (boolean headerSize : new boolean[] {false, true}) {
            String how = "（条目头里" + (headerSize ? "带" : "不带") + "大小）";
            DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
                () -> engine.inspect(Fixtures.fatXlsx(1, 70L * 1024 * 1024, headerSize), "大表.xlsx"), how);
            assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code(), how + e.getMessage());
            assertTrue(e.getMessage().contains("展开后"), how + e.getMessage());
            assertFalse(e.getMessage().contains("炸弹"), "压缩比不到 10 倍的普通大文件不是炸弹" + how + ": " + e.getMessage());
            assertTrue(e.getMessage().contains("拆小"), "要给人指条路" + how + ": " + e.getMessage());
        }
    }

    @Test
    void 每个部件都不超_加起来超了也一样拒() throws Exception {
        for (boolean headerSize : new boolean[] {false, true}) {
            String how = "（条目头里" + (headerSize ? "带" : "不带") + "大小）";
            DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
                () -> engine.inspect(Fixtures.fatXlsx(2, 40L * 1024 * 1024, headerSize), "大表.xlsx"), how);
            assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code(), how + e.getMessage());
            assertTrue(e.getMessage().contains("加起来"), how + e.getMessage());
        }
    }

    @Test
    void 展开后在上限以内的文件照常处理() throws Exception {
        for (boolean headerSize : new boolean[] {false, true}) {
            // 上限以内：看结构能过（内容不是合法的表 XML，所以只要求它不是被「大小」拦下的）
            DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
                () -> engine.inspect(Fixtures.fatXlsx(1, 30L * 1024 * 1024, headerSize), "大表.xlsx"));
            assertNotEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code(),
                "30 MB 展开后在上限以内，不该被大小拦: " + e.getMessage());
        }
    }

    /**
     * 2026-12-06 实测发现的漏洞：单元格数上限原来只在「看结构 / 读文字」那条路上数，「改一列」这条编辑路不数
     * ——超限的表照样改。编辑路也要数，数到超限就停。
     */
    @Test
    void 改一列也要数单元格_超限就拒() throws Exception {
        DocumentEngine.Limits d = DocumentEngine.Limits.defaults();
        DocumentEngine small = new DocumentEngine(new DocumentEngine.Limits(d.maxFileBytes(), 1000, d.maxTextNodes(),
            d.maxOutputBytes(), Duration.ofSeconds(30)));
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> small.setColumn(Fixtures.perfXlsx(), "大表.xlsx",
                new ColumnEdit(null, "E", "divide", 2.0, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code(), e.getMessage());
        assertTrue(e.getMessage().contains("单元格"), e.getMessage());
        // 上限够用时同一次编辑照常做得了
        EditResult ok = engine.setColumn(Fixtures.perfXlsx(), "大表.xlsx",
            new ColumnEdit(null, "E", "divide", 2.0, null, null, null));
        assertEquals(50000, ok.changed());
    }

    @Test
    void 后缀不支持报UNSUPPORTED() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.inspect(Fixtures.ordersXlsx(), "表格.csv"));
        assertEquals(DocumentEngine.DocException.Code.UNSUPPORTED, e.code());
    }

    @Test
    void saveAs后缀不一致报BAD_ARGUMENT() throws Exception {
        byte[] in = Fixtures.ordersXlsx();
        DocumentEngine.DocException e1 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.saveAs(in, "订单.xlsx", "订单.docx"));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e1.code());
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.saveAs(in, "订单.xlsx", "没有后缀"));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e2.code());
        // 合法的原样另存：字节不变、changed=1
        EditResult ok = engine.saveAs(in, "订单.xlsx", "副本.xlsx");
        assertEquals(1, ok.changed());
        assertEquals(in, ok.bytes());
        assertTrue(ok.preview().isEmpty(), "saveAs 的 preview 为空");
    }

    @Test
    void replaceText空原文报BAD_ARGUMENT() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.replaceText(Fixtures.runsDocx(), "通知.docx", "", "x"));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e.code());
    }

    @Test
    void 对PDF调replaceText报UNSUPPORTED() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.replaceText(Fixtures.twoPagesPdf(), "手册.pdf", "Alpha", "Beta"));
        assertEquals(DocumentEngine.DocException.Code.UNSUPPORTED, e.code());
        assertTrue(e.getMessage().contains("Word"), "话里要给人指条路：" + e.getMessage());
    }

    @Test
    void 对docx调setColumn报UNSUPPORTED() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.setColumn(Fixtures.runsDocx(), "通知.docx",
                new ColumnEdit(null, "A", "divide", 2.0, null, null, null)));
        assertEquals(DocumentEngine.DocException.Code.UNSUPPORTED, e.code());
    }

    @Test
    void 自定义上限生效() throws Exception {
        DocumentEngine small = new DocumentEngine(new DocumentEngine.Limits(100, 10, 10, 1000,
            Duration.ofSeconds(5)));
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> small.inspect(Fixtures.ordersXlsx(), "订单.xlsx"));
        assertEquals(DocumentEngine.DocException.Code.TOO_LARGE, e.code(), "文件比自定义上限大就拦");
    }
}
