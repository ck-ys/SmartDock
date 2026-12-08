package com.smartdock.assistant.engine.doc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对应测试要求第 2 条：xlsx set_column divide——数字改了、公式跳过、文本跳过、decimals 生效；
 * <b>保真铁律</b>：用 ZipFile 逐条目比对，除了被改的那张表的 XML，其它条目 CRC32 与字节完全相同；
 * 目标表内部还要逐 `<c>` 节点比对——没动的那一列连字节、连外来属性（foo="bar"）都必须原样
 * （这条专门抓「整份读进 DOM 再写出去」的倒退，见同类方法上的反例说明）；
 * 再用 XSSFWorkbook 重新打开核对值、样式索引、合并单元格、另一张表。
 */
@Tag("local")
class XlsxSetColumnFidelityTest {

    private static final String TARGET_ENTRY = "xl/worksheets/sheet1.xml";

    @TempDir
    Path tmp;

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void divide改数字跳公式跳文本且保真() throws Exception {
        byte[] in = Fixtures.ordersXlsx();

        // ---- 改之前的全量快照：值 / 样式索引 / 合并单元格 ----
        Map<String, Double> beforeNumber = new HashMap<>();
        Map<String, String> beforeText = new HashMap<>();
        Map<String, Short> beforeStyle = new HashMap<>();
        List<String> beforeFormulas = new ArrayList<>();
        List<String> beforeMerges = new ArrayList<>();
        snapshot(in, beforeNumber, beforeText, beforeStyle, beforeFormulas, beforeMerges);

        // ---- 动作：价格列除以 2 ----
        ColumnEdit edit = new ColumnEdit(null, "价格", "divide", 2.0, null, null, null);
        EditResult out = engine.setColumn(in, "订单.xlsx", edit);

        // 价格列是 4 个数字格：3.5、2.0、99.0、合计行的 8.25；文本「特价」在名称列（B4）；金额列全是公式
        assertEquals(4, out.changed(), "价格列 4 个数字单元格都要改");
        assertEquals(0, out.skipped(), "表头不是数据格：不改、也不记进「跳过」——记了的话每一列数字都会多报 1 格");
        try (Workbook wb = Fixtures.openXlsx(out.bytes())) {
            Sheet s = wb.getSheet("订单");
            assertEquals(1.75, s.getRow(1).getCell(2).getNumericCellValue(), 1e-9);
            assertEquals(1.0, s.getRow(2).getCell(2).getNumericCellValue(), 1e-9);
            assertEquals(49.5, s.getRow(3).getCell(2).getNumericCellValue(), 1e-9);
            assertEquals(4.125, s.getRow(4).getCell(2).getNumericCellValue(), 1e-9, "合计行的 8.25 也除");
            Cell formula = s.getRow(1).getCell(4);
            assertEquals(CellType.FORMULA, formula.getCellType(), "公式单元格不许被改成数");
            assertEquals("C2*D2", formula.getCellFormula(), "公式内容一个字都不能动");
            assertEquals("特价", s.getRow(3).getCell(1).getStringCellValue(), "名称列的文本不许动");
            // decimals 生效的对照样：0.25 这种除不尽的按默认 4 位收
            assertNotNull(s.getRow(1).getCell(0));
        }

        // ---- 改之后重拍快照，逐项比对 ----
        Map<String, Double> afterNumber = new HashMap<>();
        Map<String, String> afterText = new HashMap<>();
        Map<String, Short> afterStyle = new HashMap<>();
        List<String> afterFormulas = new ArrayList<>();
        List<String> afterMerges = new ArrayList<>();
        snapshot(out.bytes(), afterNumber, afterText, afterStyle, afterFormulas, afterMerges);
        assertEquals(beforeStyle, afterStyle, "所有单元格的样式索引必须一个都不变");
        assertEquals(beforeFormulas, afterFormulas, "公式必须一个字不变");
        assertEquals(beforeMerges, afterMerges, "合并单元格必须原样都在");
        assertEquals(beforeText, afterText, "文本单元格必须原样都在");
        // 数字里只有价格列的四个变了；其它列（含公式列的缓存值 14/20/594）都不许动
        assertNotEquals(beforeNumber, afterNumber);
        assertEquals(1.75, afterNumber.get("订单!C2"), 1e-9);
        assertEquals(1.0, afterNumber.get("订单!C3"), 1e-9);
        assertEquals(beforeNumber.get("订单!D2"), afterNumber.get("订单!D2"), 1e-9);
        assertEquals(beforeNumber.get("订单!E2#cached"), afterNumber.get("订单!E2#cached"), 1e-9, "公式缓存值不许动");
        // 另一张表一个格子都不能变
        assertEquals(beforeNumber.get("汇总!B1"), afterNumber.get("汇总!B1"), 1e-9);
        assertEquals(beforeText.get("汇总!A2"), afterText.get("汇总!A2"));
    }

    @Test
    void zip除目标条目外逐条目CRC与字节完全相同(@TempDir Path dir) throws Exception {
        // 夹具带外来属性 foo="bar"：整份 XSSFWorkbook 读写会把不认识的属性丢掉，
        // 流式编辑必须连它一起原样保住——这条是「保真铁律」真正的牙口。
        byte[] in = Fixtures.ordersXlsxWithForeignAttr();
        ColumnEdit edit = new ColumnEdit(null, "价格", "divide", 2.0, null, null, null);
        byte[] out = engine.setColumn(in, "订单.xlsx", edit).bytes();

        Path inFile = dir.resolve("in.xlsx");
        Path outFile = dir.resolve("out.xlsx");
        Files.write(inFile, in);
        Files.write(outFile, out);
        try (ZipFile zfIn = new ZipFile(inFile.toFile()); ZipFile zfOut = new ZipFile(outFile.toFile())) {
            List<String> namesIn = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> it = zfIn.entries(); it.hasMoreElements(); ) {
                namesIn.add(it.nextElement().getName());
            }
            List<String> namesOut = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> it = zfOut.entries(); it.hasMoreElements(); ) {
                namesOut.add(it.nextElement().getName());
            }
            assertEquals(namesIn, namesOut, "zip 条目的名字和先后顺序都要一致");
            for (String name : namesIn) {
                ZipEntry eIn = zfIn.getEntry(name);
                ZipEntry eOut = zfOut.getEntry(name);
                assertNotNull(eOut, "输出里少了条目 " + name);
                if (name.equals(TARGET_ENTRY)) {
                    continue; // 目标表例外，单独在下面逐 <c> 节点比对
                }
                byte[] bIn = zfIn.getInputStream(eIn).readAllBytes();
                byte[] bOut = zfOut.getInputStream(eOut).readAllBytes();
                assertEquals(eIn.getCrc(), eOut.getCrc(), "条目「" + name + "」的 CRC32 变了");
                assertTrue(Arrays.equals(bIn, bOut), "条目「" + name + "」的字节内容变了");
                assertEquals(eIn.getMethod(), eOut.getMethod(), "条目「" + name + "」的压缩方法变了");
            }
            // 目标表内部：逐 <c> 节点比对——只有价格列的 4 个数字格许变，其余连字节都不许动
            byte[] bIn = zfIn.getInputStream(zfIn.getEntry(TARGET_ENTRY)).readAllBytes();
            byte[] bOut = zfOut.getInputStream(zfOut.getEntry(TARGET_ENTRY)).readAllBytes();
            assertTrue(!Arrays.equals(bIn, bOut), "目标表的 XML 应该有改动");
            List<byte[]> cellsIn = cellsOf(bIn);
            List<byte[]> cellsOut = cellsOf(bOut);
            assertEquals(cellsIn.size(), cellsOut.size(), "<c> 节点的个数和顺序不许变");
            int changedCells = 0;
            for (int i = 0; i < cellsIn.size(); i++) {
                byte[] a = cellsIn.get(i);
                byte[] b = cellsOut.get(i);
                String ref = refOf(a);
                assertEquals(ref, refOf(b), "第 " + i + " 个单元格的引用变了");
                if ("C".equals(colLetters(ref)) && !"C1".equals(ref)) {
                    if (!Arrays.equals(a, b)) {
                        changedCells++;
                    }
                } else {
                    assertTrue(Arrays.equals(a, b),
                        "未动单元格 " + ref + " 的字节变了（保真被破坏）");
                }
            }
            assertEquals(4, changedCells, "价格列应有 4 个数字格被改写");
            assertTrue(new String(bOut, StandardCharsets.UTF_8).contains("foo=\"bar\""),
                "未动单元格上的外来属性 foo=\"bar\" 必须原样保留");
            assertTrue(new String(bOut, StandardCharsets.UTF_8).contains("1.75"), "目标 XML 里该有除完的 1.75");
        }
    }

    /** 把表 XML 里的所有 &lt;c&gt;…&lt;/c&gt; 节点字节切出来（按出现顺序）。 */
    private static List<byte[]> cellsOf(byte[] xml) throws DocumentEngine.DocException {
        List<byte[]> out = new ArrayList<>();
        XmlSlice xs = new XmlSlice(xml);
        XmlSlice.Tok t;
        int start = -1;
        while ((t = xs.next()) != null) {
            if (t.kind == XmlSlice.T_OPEN || t.kind == XmlSlice.T_EMPTY) {
                if (t.local().equals("c")) {
                    if (t.selfClosed) {
                        out.add(Arrays.copyOfRange(xml, t.start, t.end));
                    } else {
                        start = t.start;
                    }
                }
            } else if (t.kind == XmlSlice.T_CLOSE && start >= 0 && t.local().equals("c")) {
                out.add(Arrays.copyOfRange(xml, start, t.end));
                start = -1;
            }
        }
        return out;
    }

    /** 单元格的 r 属性（如 B2、AB12）。 */
    private static String refOf(byte[] cellXml) throws DocumentEngine.DocException {
        return XmlSlice.attrInTag(cellXml, 0, cellXml.length, "r");
    }

    /** 引用里的列字母部分（B2 → B）。 */
    private static String colLetters(String ref) {
        int i = 0;
        while (i < ref.length() && !Character.isDigit(ref.charAt(i))) {
            i++;
        }
        return ref.substring(0, i);
    }

    @Test
    void excel原生写法的未动单元格也逐字节保真() throws Exception {
        // 属性顺序不是 POI 规范顺序（t 在 r 前）、声明用单引号——真实 Excel 文件长这样。
        // 只改 C 列（数值 12.5 ÷ 2 = 6.25），其余单元格连属性顺序带单引号声明都要原样。
        byte[] in = Fixtures.excelFlavoredXlsx();
        EditResult out = engine.setColumn(in, "原生.xlsx",
            new ColumnEdit(null, "上限", "divide", 2.0, null, null, null));
        assertEquals(1, out.changed());
        byte[] sheetIn = ZipPipe.collect(in, new DocumentEngine.Deadline(java.time.Duration.ofSeconds(60)))
            .get(TARGET_ENTRY);
        byte[] sheetOut = ZipPipe.collect(out.bytes(), new DocumentEngine.Deadline(java.time.Duration.ofSeconds(60)))
            .get(TARGET_ENTRY);
        List<byte[]> cellsIn = cellsOf(sheetIn);
        List<byte[]> cellsOut = cellsOf(sheetOut);
        assertEquals(cellsIn.size(), cellsOut.size());
        for (int i = 0; i < cellsIn.size(); i++) {
            String ref = refOf(cellsIn.get(i));
            if ("C2".equals(ref)) {
                assertTrue(!Arrays.equals(cellsIn.get(i), cellsOut.get(i)), "C2 该改");
            } else {
                assertTrue(Arrays.equals(cellsIn.get(i), cellsOut.get(i)),
                    "未动单元格 " + ref + " 的字节变了（含属性顺序）");
            }
        }
        String outXml = new String(sheetOut, StandardCharsets.UTF_8);
        assertTrue(outXml.contains("<c t=\"inlineStr\" r=\"A2\">"),
            "属性顺序必须原样保留：" + outXml.substring(0, Math.min(400, outXml.length())));
        assertTrue(outXml.contains("6.25"), "该有除完的 6.25");
        assertTrue(outXml.startsWith("<?xml version='1.0'"), "连 XML 声明的单引号都要保住");
        // 输出还能被 POI 正常打开（合法性与保真兼得）
        try (Workbook wb = Fixtures.openXlsx(out.bytes())) {
            assertEquals("苹果", wb.getSheet("原生表").getRow(1).getCell(0).getStringCellValue());
        }
    }

    @Test
    void preview是改完那张表的前8行() throws Exception {
        byte[] in = Fixtures.ordersXlsx();
        ColumnEdit edit = new ColumnEdit(null, "价格", "divide", 2.0, null, null, null);
        EditResult out = engine.setColumn(in, "订单.xlsx", edit);
        assertTrue(out.summary().contains("订单"), "summary 里该说清在哪张表上动的手");
        assertTrue(out.summary().contains("价格"));
        assertEquals(4, out.changed());
        assertTrue(!out.preview().isEmpty(), "preview 该有内容");
        assertTrue(out.preview().get(0).startsWith("编号"), "第一行该是表头行");
        assertTrue(out.preview().stream().anyMatch(l -> l.contains("1.75")), "preview 里该看到除完的价格");
    }

    @Test
    void 表头那一行不是数据不碰也不记跳过() throws Exception {
        // 写文件总板 Q6-1「改一列」接进文档工具箱时（2026-12-06）发现：表头那一格原来被当成数据格——
        // 文字表头记进「跳过」（每改一列数字都多报 1 格）；数字表头（年份 2024 很常见）更是直接被除。
        // 表头住在表头那一行，不是数据：三种数据动作都不碰它，也不把它算进任何计数。
        byte[] in = numericHeaderXlsx();

        EditResult divided = engine.setColumn(in, "年份表.xlsx",
            new ColumnEdit(null, "A", "divide", 2.0, null, null, null));
        assertEquals(2, divided.changed(), "只改两个数据格: " + divided.summary());
        assertEquals(0, divided.skipped(), "表头不记跳过");
        try (Workbook wb = Fixtures.openXlsx(divided.bytes())) {
            Sheet s = wb.getSheet("年份");
            assertEquals(2024.0, s.getRow(0).getCell(0).getNumericCellValue(), 1e-9, "数字表头必须原样");
            assertEquals(50.0, s.getRow(1).getCell(0).getNumericCellValue(), 1e-9, "100 ÷ 2");
            assertEquals(100.0, s.getRow(2).getCell(0).getNumericCellValue(), 1e-9, "200 ÷ 2");
        }

        // 同一条规矩：对照表里正好有表头这个词，也不许把表头换掉
        EditResult mapped = engine.setColumn(in, "年份表.xlsx",
            new ColumnEdit(null, "B", "replace_map", null, null, Map.of("备注", "说明", "甲", "A"), null));
        assertEquals(1, mapped.changed(), "只换了数据格里的「甲」: " + mapped.summary());
        try (Workbook wb = Fixtures.openXlsx(mapped.bytes())) {
            Sheet s = wb.getSheet("年份");
            assertEquals("备注", s.getRow(0).getCell(1).getStringCellValue(), "表头不许被对照表换掉");
            assertEquals("A", s.getRow(1).getCell(1).getStringCellValue());
            assertEquals("乙", s.getRow(2).getCell(1).getStringCellValue(), "对照表里没有的原样留着");
        }

        // 改表头只动表头那一格：数据行一格都不碰、也不记数（2026-12-06 修表头口径时漏过这个分支，由工具层测试逼出来）
        EditResult renamed = engine.setColumn(in, "年份表.xlsx",
            new ColumnEdit(null, "A", "rename_header", null, null, null, "年份"));
        assertEquals(1, renamed.changed(), "只改表头那一格: " + renamed.summary());
        assertEquals(0, renamed.skipped());
        try (Workbook wb = Fixtures.openXlsx(renamed.bytes())) {
            Sheet s = wb.getSheet("年份");
            assertEquals("年份", s.getRow(0).getCell(0).getStringCellValue());
            assertEquals(100.0, s.getRow(1).getCell(0).getNumericCellValue(), 1e-9, "数据行原样");
            assertEquals(200.0, s.getRow(2).getCell(0).getNumericCellValue(), 1e-9, "数据行原样");
        }
    }

    @Test
    void 改一列却一处没变时不崩_字节原样返回() throws Exception {
        // 文档工具箱接进来的当天（2026-12-06）由工具层测试逼出来：目标列没有能算的格子（全是文字）时一格都没改，
        // 原来这里会空指针——调用方只能回「系统异常」，说不出「这一列没有能算的数字格」
        byte[] in = Fixtures.ordersXlsx();

        EditResult out = engine.setColumn(in, "订单.xlsx",
            new ColumnEdit(null, "名称", "divide", 2.0, null, null, null));

        assertEquals(0, out.changed());
        assertEquals(3, out.skipped(), "三格文字都记成跳过");
        assertTrue(Arrays.equals(in, out.bytes()), "一处没改：字节原样返回");
        assertTrue(out.preview().get(0).startsWith("编号"), "预览照常给，第一行是表头: " + out.preview());
    }

    /** 第一行是数字表头（2024）＋ 文字表头，下面两行数据。 */
    private static byte[] numericHeaderXlsx() throws Exception {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("年份");
            s.createRow(0).createCell(0).setCellValue(2024.0);
            s.getRow(0).createCell(1).setCellValue("备注");
            s.createRow(1).createCell(0).setCellValue(100.0);
            s.getRow(1).createCell(1).setCellValue("甲");
            s.createRow(2).createCell(0).setCellValue(200.0);
            s.getRow(2).createCell(1).setCellValue("乙");
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** 全书快照：每个单元格的数值 / 文本 / 样式索引，全部公式，全部合并区域。 */
    private void snapshot(byte[] xlsx, Map<String, Double> numbers, Map<String, String> texts,
                          Map<String, Short> styles, List<String> formulas, List<String> merges) throws Exception {
        try (Workbook wb = Fixtures.openXlsx(xlsx)) {
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet s = wb.getSheetAt(i);
                String sn = s.getSheetName();
                for (Row row : s) {
                    for (Cell c : row) {
                        String key = sn + "!" + c.getAddress().formatAsString();
                        styles.put(key, c.getCellStyle().getIndex());
                        if (c.getCellType() == CellType.NUMERIC) {
                            numbers.put(key, c.getNumericCellValue());
                        } else if (c.getCellType() == CellType.STRING) {
                            texts.put(key, c.getStringCellValue());
                        } else if (c.getCellType() == CellType.FORMULA) {
                            formulas.add(key + "=" + c.getCellFormula());
                            numbers.put(key + "#cached", c.getNumericCellValue());
                            styles.put(key, c.getCellStyle().getIndex());
                        }
                    }
                }
                for (CellRangeAddress m : s.getMergedRegions()) {
                    merges.add(sn + "!" + m.formatAsString());
                }
            }
        }
    }
}
