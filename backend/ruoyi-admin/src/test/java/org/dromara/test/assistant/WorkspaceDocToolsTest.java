package org.dromara.test.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.doc.DocumentEngine;
import com.smartdock.assistant.engine.tools.AssistantDocSlots;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceDocTools;
import com.smartdock.assistant.engine.tools.WorkspaceDocTools.DocRequest;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Rectangle;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件总板 v1.2（2026-12-05，Q1-2 / Q6-1 / Q10-2 / Q11-1）：文档工具箱 {@code doc_toolbox}。
 *
 * <p>板上原文：「四个固定动作：看结构 · 改一列 · 替换文字 · 原样另存。……原件被标成只读：助手只读它、不改它。
 * 改完另存一个新文件，落在会话文件夹里。名字默认是『原名-改动说明』。」「PDF：能读、能把要点另存成 Word，
 * 但不改 PDF 本身。」五条保险里落在这个工具上的三条：限时、两道上限、同时最多 3 个（「排到了再做；排满了明说
 * 『前面还有几个』」）。</p>
 *
 * <p>要守的是：①四个动作各做一遍，结果对、原件逐字节不变；②新文件名字规则；③已有同名文件不覆盖；
 * ④做不了的（格式不对 / 参数缺 / 文件损坏）明说原因，不炸会话；⑤排队与限时；⑥清单里看得出原件、动作账本有记录；
 * ⑦确认卡用的「先看前几行」不落任何文件。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。样张全部用 POI / PDFBox 现造。</p>
 */
@Tag("local")
class WorkspaceDocToolsTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-doc-tools";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration NORMAL = Duration.ofSeconds(30);
    private static final String TRUNC_MARK = "…（已截断）";

    @TempDir
    Path base;

    private WorkspaceStore store;
    private WorkspaceDocTools tools;

    @BeforeEach
    void setUp() {
        store = new WorkspaceStore(base, TENANT, USER, THREAD);
        tools = newDocTools(NORMAL, AssistantDocSlots.shared());
    }

    private WorkspaceDocTools newDocTools(Duration timeout, AssistantDocSlots slots) {
        return newDocTools(timeout, slots, null);
    }

    private WorkspaceDocTools newDocTools(Duration timeout, AssistantDocSlots slots, AssistantActionLedgerHook ledger) {
        return new WorkspaceDocTools(
            new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null), store, ledger, THREAD, timeout, slots);
    }

    // ------------------------------------------------------------ 样张

    /** 一张「费用」表：部门 / 金额（数字格）/ 备注 */
    private static byte[] xlsx() throws Exception {
        String[][] rows = {{"部门", "金额", "备注"}, {"华东", "15000", "差旅"}, {"华北", "25000", "培训"}};
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("费用");
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            for (int r = 1; r < rows.length; r++) {
                sheet.getRow(r).getCell(1).setCellValue(Double.parseDouble(rows[r][1]));
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** 一份 Word：「甲方」出现 3 处，其中一处被拆在三段格式里（加粗 / 斜体），一处在一格表格里 */
    private static byte[] docx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph split = doc.createParagraph();
            split.createRun().setText("本合同由");
            XWPFRun bold = split.createRun();
            bold.setBold(true);
            bold.setText("甲");
            XWPFRun italic = split.createRun();
            italic.setItalic(true);
            italic.setText("方");
            split.createRun().setText("签署");
            doc.createParagraph().createRun().setText("乙方与甲方各执一份");
            XWPFTable table = doc.createTable(1, 1);
            XWPFTableRow row = table.getRow(0);
            row.getCell(0).setText("甲方盖章");
            doc.write(out);
            return out.toByteArray();
        }
    }

    /** 一页 PPT：标题里 1 处「甲方」，正文文本框里 1 处 */
    private static byte[] pptx() throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = ppt.createSlide(ppt.getSlideMasters().get(0).getLayout(SlideLayout.TITLE_AND_CONTENT));
            XSLFTextShape title = (XSLFTextShape) slide.getPlaceholders()[0];
            title.setText("甲方季度汇报");
            XSLFTextBox box = slide.createTextBox();
            box.setAnchor(new Rectangle(50, 150, 500, 100));
            box.setText("甲方参会");
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pdf(String... lines) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                for (String line : lines) {
                    cs.showText(line);
                    cs.newLineAtOffset(0, -16);
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    /** 只有一段长正文的一份 Word（读文字分页用） */
    private static byte[] docxOf(String text) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(text);
            doc.write(out);
            return out.toByteArray();
        }
    }

    /**
     * 展开后 {@code sheetBytes} 的「xlsx」：8 成重复短语 ＋ 2 成伪随机数字，压缩比约 9 倍（不是炸弹），
     * 压完只有 8 MB 上下——文件大小那道上限拦不住它，拦它的只能是「展开后的大小」这道。
     * 和引擎测试里的 Fixtures.writeFat 是同一个做法（那边是另一个模块的测试源码，这里够不着，只能各写一份）。
     */
    private static byte[] fatXlsx(long sheetBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zout = new ZipOutputStream(bos)) {
            zout.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] phrase = "这是一段用于压力测试的填充文字不是真实业务数据请忽略".getBytes(StandardCharsets.UTF_8);
            byte[] line = new byte[1000];
            long seed = 12345;
            for (long written = 0; written < sheetBytes; ) {
                int p = 0;
                while (p < 800) {
                    int n = Math.min(phrase.length, 800 - p);
                    System.arraycopy(phrase, 0, line, p, n);
                    p += n;
                }
                for (int k = 800; k < 1000; k++) {
                    seed = seed * 6364136223846793005L + 1442695040888963407L;
                    line[k] = (byte) ('0' + (int) ((seed >>> 33) % 10));
                }
                int n = (int) Math.min(1000, sheetBytes - written);
                zout.write(line, 0, n);
                written += n;
            }
            zout.closeEntry();
        }
        return bos.toByteArray();
    }

    /**
     * 两张表的 xlsx：「费用」3 行（部门 / 金额 / 备注），「大表」塞了 200 万零 100 个空格子。
     * 整本的格子数超过了上限（「看结构」那条路按整本数），但「费用」这张表自己很小——改它这一列不受影响。
     * 手拼 XML、边拼边压，不走 POI（POI 建 200 万个格子又慢又吃内存）。
     */
    private static byte[] workbookTooBigToDescribe() throws Exception {
        String ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
        String rels = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        String types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
            + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            + "<Override PartName=\"/xl/worksheets/sheet2.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            + "</Types>";
        String rootRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"" + rels + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>";
        String workbook = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<workbook xmlns=\"" + ns + "\" xmlns:r=\"" + rels + "\"><sheets>"
            + "<sheet name=\"费用\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"大表\" sheetId=\"2\" r:id=\"rId2\"/>"
            + "</sheets></workbook>";
        String workbookRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"" + rels + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
            + "<Relationship Id=\"rId2\" Type=\"" + rels + "/worksheet\" Target=\"worksheets/sheet2.xml\"/>"
            + "</Relationships>";
        String cell = "<c r=\"%s%d\" t=\"inlineStr\"><is><t>%s</t></is></c>";
        String num = "<c r=\"B%d\"><v>%s</v></c>";
        StringBuilder sheet1 = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            .append("<worksheet xmlns=\"").append(ns).append("\"><sheetData>")
            .append("<row r=\"1\">").append(cell.formatted("A", 1, "部门")).append(cell.formatted("B", 1, "金额"))
            .append(cell.formatted("C", 1, "备注")).append("</row>")
            .append("<row r=\"2\">").append(cell.formatted("A", 2, "华东")).append(num.formatted(2, "15000"))
            .append(cell.formatted("C", 2, "差旅")).append("</row>")
            .append("<row r=\"3\">").append(cell.formatted("A", 3, "华北")).append(num.formatted(3, "25000"))
            .append(cell.formatted("C", 3, "培训")).append("</row>")
            .append("</sheetData></worksheet>");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zout = new ZipOutputStream(bos)) {
            putXml(zout, "[Content_Types].xml", types);
            putXml(zout, "_rels/.rels", rootRels);
            putXml(zout, "xl/workbook.xml", workbook);
            putXml(zout, "xl/_rels/workbook.xml.rels", workbookRels);
            putXml(zout, "xl/worksheets/sheet1.xml", sheet1.toString());
            zout.putNextEntry(new ZipEntry("xl/worksheets/sheet2.xml"));
            Writer w = new BufferedWriter(new OutputStreamWriter(zout, StandardCharsets.UTF_8), 1 << 16);
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
            w.write("<worksheet xmlns=\"" + ns + "\"><sheetData>");
            StringBuilder row = new StringBuilder(4096);
            for (int r = 1; r <= 20001; r++) { // 每行 100 格 → 200 万零 100 格
                row.setLength(0);
                row.append("<row r=\"").append(r).append("\">");
                for (int c = 0; c < 100; c++) {
                    row.append("<c r=\"").append((char) ('A' + c)).append(r).append("\"/>");
                }
                row.append("</row>");
                w.write(row.toString());
            }
            w.write("</sheetData></worksheet>");
            w.flush();
            zout.closeEntry();
        }
        return bos.toByteArray();
    }

    private static void putXml(ZipOutputStream zout, String name, String xml) throws Exception {
        zout.putNextEntry(new ZipEntry(name));
        zout.write(xml.getBytes(StandardCharsets.UTF_8));
        zout.closeEntry();
    }

    private byte[] upload(String name, byte[] bytes) {
        store.writeBytes(name, bytes, true);
        return bytes;
    }

    private static JsonNode json(String out) throws Exception {
        return JSON.readTree(out);
    }

    private static DocRequest inspect(String path) {
        return DocRequest.of("inspect", path);
    }

    private WorkspaceFile listed(String path) {
        for (WorkspaceFile f : store.list()) {
            if (f.path().equals(path)) {
                return f;
            }
        }
        return null;
    }

    private static String sheetCell(Path file, String sheet, int row, int col) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(Files.newInputStream(file))) {
            var cell = wb.getSheet(sheet).getRow(row).getCell(col);
            if (cell == null) {
                return "";
            }
            return switch (cell.getCellType()) {
                case NUMERIC -> String.valueOf(cell.getNumericCellValue());
                case STRING -> cell.getStringCellValue();
                default -> "";
            };
        }
    }

    private static String wordText(Path file) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(Files.newInputStream(file))) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
                sb.append(p.getText()).append('\n');
            }
            for (XWPFTable t : doc.getTables()) {
                for (XWPFTableRow r : t.getRows()) {
                    r.getTableCells().forEach(c -> sb.append(c.getText()).append('\n'));
                }
            }
            return sb.toString();
        }
    }

    // ------------------------------------------------------------ ① 看结构

    @Test
    void inspectDescribesTheWorkbookWithoutTouchingIt() throws Exception {
        byte[] original = upload("费用.xlsx", xlsx());

        JsonNode out = json(tools.run(inspect("费用.xlsx")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("费用.xlsx", out.path("source").asText());
        assertEquals("xlsx", out.path("format").asText());
        assertEquals(1, out.path("sheets").size(), "一张工作表: " + out);
        assertEquals("费用", out.path("sheets").get(0).path("name").asText());
        assertEquals(List.of("部门", "金额", "备注"),
            JSON.convertValue(out.path("sheets").get(0).path("headers"), List.class));
        assertEquals(9, out.path("cells").asLong(), "3 行 × 3 列");
        assertEquals(1, store.list().size(), "看结构不产生文件");
        assertArrayEquals(original, store.rawBytes("费用.xlsx", null), "原件一个字节都不能动");
    }

    @Test
    void inspectCountsPagesAndParagraphsOfTheOtherFormats() throws Exception {
        upload("说明.pdf", pdf("First line", "Second line"));
        upload("合同.docx", docx());

        JsonNode pdfOut = json(tools.run(inspect("说明.pdf")));
        assertTrue(pdfOut.path("ok").asBoolean(), pdfOut.toString());
        assertEquals("pdf", pdfOut.path("format").asText());
        assertEquals(1, pdfOut.path("pages").asInt(), pdfOut.toString());

        JsonNode docOut = json(tools.run(inspect("合同.docx")));
        assertTrue(docOut.path("ok").asBoolean(), docOut.toString());
        assertEquals("docx", docOut.path("format").asText());
        assertTrue(docOut.path("paragraphs").asInt() >= 2, docOut.toString());
    }

    // ------------------------------------------------------------ ② 改一列

    @Test
    void setColumnDividesAndSavesUnderANewName() throws Exception {
        byte[] original = upload("费用.xlsx", xlsx());

        JsonNode out = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0).decimals(2)));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("费用-万元.xlsx", out.path("path").asText(), "新文件名 = 原名-改动说明");
        assertTrue(out.path("message").asText().contains("费用.xlsx") && out.path("message").asText().contains("没动"),
            "话里要说明原件没动: " + out.path("message").asText());
        assertEquals(2, out.path("changed").asInt(), "改了 2 个数");
        assertEquals(0, out.path("skipped").asInt());
        assertTrue(out.path("preview").isArray() && out.path("preview").size() > 0, "要带前几行预览（确认卡用）: " + out);

        Path saved = store.sessionDir().resolve("费用-万元.xlsx");
        assertEquals("1.5", sheetCell(saved, "费用", 1, 1), "15000 元 → 1.5 万元");
        assertEquals("2.5", sheetCell(saved, "费用", 2, 1), "25000 元 → 2.5 万元");
        assertEquals("华东", sheetCell(saved, "费用", 1, 0), "别的列原样");
        assertArrayEquals(original, store.rawBytes("费用.xlsx", null), "原件一个字节都不能动");
        assertFalse(listed("费用-万元.xlsx").original(), "另存出来的不是原件");
    }

    @Test
    void replaceMapAndRenameHeaderWorkOnAColumn() throws Exception {
        upload("费用.xlsx", xlsx());

        JsonNode replaced = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("部门改名")
            .column("部门").columnOp("replace_map").mapping("{\"华东\":\"华东区\"}")));
        assertTrue(replaced.path("ok").asBoolean(), replaced.toString());
        assertEquals(1, replaced.path("changed").asInt());
        assertEquals("华东区", sheetCell(store.sessionDir().resolve("费用-部门改名.xlsx"), "费用", 1, 0));

        JsonNode renamed = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("改表头")
            .column("金额").columnOp("rename_header").newHeader("金额（元）")));
        assertTrue(renamed.path("ok").asBoolean(), renamed.toString());
        assertEquals("金额（元）", sheetCell(store.sessionDir().resolve("费用-改表头.xlsx"), "费用", 0, 1));
    }

    @Test
    void replaceMapFormulaCountReachesTheConfirmationAndTheSavedResult() throws Exception {
        byte[] original;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("报价");
            sheet.createRow(0).createCell(1).setCellValue("价格");
            sheet.createRow(1).createCell(1).setCellFormula("50*2");
            sheet.createRow(2).createCell(1).setCellFormula("2*50");
            sheet.createRow(3).createCell(1).setCellValue(100);
            sheet.createRow(4).createCell(1).setCellValue("待定");
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.write(bytes);
            original = upload("报价.xlsx", bytes.toByteArray());
        }
        DocRequest request = DocRequest.of("set_column", "报价.xlsx").outLabel("调价")
            .column("价格").columnOp("replace_map").mapping("{\"100\":\"200\"}");
        JsonNode card = json(tools.plan(request));
        assertEquals(1, store.list().size(), "确认前不写文件");
        JsonNode saved = json(tools.run(request));
        for (JsonNode out : List.of(card, saved)) {
            assertTrue(out.path("ok").asBoolean(), out.toString());
            assertEquals(1, out.path("changed").asInt(), out.toString());
            assertEquals(2, out.path("skipped").asInt(), out.toString());
            assertEquals(List.of("价格", "100", "100", "200", "待定"), JSON.convertValue(out.path("preview"), List.class));
        }
        assertTrue(card.path("summary").asText().contains("跳过 2 格公式"), card.toString());
        assertTrue(saved.path("message").asText().contains("跳过 2 格公式"), saved.toString());
        assertArrayEquals(original, store.rawBytes("报价.xlsx", null));
        assertEquals("200.0", sheetCell(store.sessionDir().resolve("报价-调价.xlsx"), "报价", 3, 1));
    }

    @Test
    void replaceMapFormulaOnlyHitsAreExplainedWithoutSavingACopy() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("状态");
            sheet.createRow(0).createCell(0).setCellValue("说明");
            sheet.createRow(1).createCell(0).setCellFormula("\"待定\"");
            sheet.createRow(2).createCell(0).setCellValue("完成");
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.write(bytes);
            upload("状态.xlsx", bytes.toByteArray());
        }
        DocRequest request = DocRequest.of("set_column", "状态.xlsx").outLabel("调整")
            .column("说明").columnOp("replace_map").mapping("{\"待定\":\"确认\"}");
        for (JsonNode out : List.of(json(tools.plan(request)), json(tools.run(request)))) {
            assertFalse(out.path("ok").asBoolean(), out.toString());
            assertEquals("DENIED", out.path("errorType").asText());
            assertTrue(out.path("message").asText().contains("跳过 1 格公式"), out.toString());
            assertFalse(out.path("message").asText().contains("数字格"), out.toString());
        }
        assertEquals(1, store.list().size());
    }

    @Test
    void replaceMapNoMatchReportsTheLookupMissInsteadOfANumericError() throws Exception {
        byte[] original = upload("费用.xlsx", xlsx());
        JsonNode out = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("改名")
            .column("部门").columnOp("replace_map").mapping("{\"差旅\":\"出差\"}")));
        assertFalse(out.path("ok").asBoolean(), out.toString());
        String message = out.path("message").asText();
        assertTrue(message.contains("没找到") && message.contains("对照表"), message);
        assertFalse(message.contains("数字格") || message.contains("公式"), message);
        assertEquals(1, store.list().size());
        assertArrayEquals(original, store.rawBytes("费用.xlsx", null));
    }

    @Test
    void aColumnWithNothingToComputeProducesNoFileAndSaysSo() throws Exception {
        upload("费用.xlsx", xlsx());

        JsonNode out = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("两倍")
            .column("部门").columnOp("multiply").factor(2.0)));

        // 这一列一格数字都没有（2 格都是文字）：不另存一份一模一样的，明说原因和出路
        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertEquals("DENIED", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("没有能算的数字格"), out.toString());
        assertTrue(out.path("message").asText().contains("跳过 2"), out.toString());
        assertTrue(out.path("message").asText().contains("原件没动"), out.toString());
        assertEquals(1, store.list().size(), "0 处就不该多出一份一模一样的文件");
    }

    @Test
    void aPartlyNumericColumnStillSavesAndReportsTheSkippedCells() throws Exception {
        String[][] rows = {{"部门", "金额", "备注"}, {"华东", "15000", "差旅"}, {"华北", "待定", "培训"}};
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("费用");
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            sheet.getRow(1).getCell(1).setCellValue(15000.0);
            wb.write(out);
            upload("混合.xlsx", out.toByteArray());
        }

        JsonNode out = json(tools.run(DocRequest.of("set_column", "混合.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0)));

        assertTrue(out.path("ok").asBoolean(), "有能算的就照常另存: " + out);
        assertEquals(1, out.path("changed").asInt(), out.toString());
        assertEquals(1, out.path("skipped").asInt(), "文字格跳过，但要说: " + out);
        assertTrue(out.path("message").asText().contains("跳过 1 格"), out.toString());
        Path saved = store.sessionDir().resolve("混合-万元.xlsx");
        assertEquals("1.5", sheetCell(saved, "费用", 1, 1));
        assertEquals("待定", sheetCell(saved, "费用", 2, 1), "跳过的文字格原样留着");
    }

    @Test
    void aTableWithoutAHeaderRowSaysSoInsteadOfSilentlySkippingTheFirstRow() throws Exception {
        // 「总计 | 250」这种没有表头的表：第一行就是数据，但它和「表头本身是数字」（年份 2024）在数据上分不出来——
        // 分不出来就不猜：默认不动第一行、话里给出路；模型问过用户、明说了（first_row_is_data）才动
        String[][] rows = {{"总计", "250"}, {"备注", "季度盘点"}};
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("汇总");
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            sheet.getRow(0).getCell(1).setCellValue(250.0);
            wb.write(out);
            upload("盘点.xlsx", out.toByteArray());
        }

        JsonNode guessed = json(tools.run(DocRequest.of("set_column", "盘点.xlsx").outLabel("五分之一")
            .sheet("汇总").column("B").columnOp("divide").factor(5.0)));
        assertFalse(guessed.path("ok").asBoolean(), guessed.toString());
        assertEquals("DENIED", guessed.path("errorType").asText(), guessed.toString());
        assertTrue(guessed.path("message").asText().contains("250"), "话里要点明是哪一格: " + guessed);
        assertTrue(guessed.path("message").asText().contains("first_row_is_data"), "话里要给出路: " + guessed);
        assertEquals(1, store.list().size(), "没说清楚就不动手");

        JsonNode said = json(tools.run(DocRequest.of("set_column", "盘点.xlsx").outLabel("五分之一")
            .sheet("汇总").column("B").columnOp("divide").factor(5.0).firstRowIsData(true)));
        assertTrue(said.path("ok").asBoolean(), said.toString());
        assertEquals(1, said.path("changed").asInt(), said.toString());
        assertFalse(said.has("note"), "明说了就没有疑问要提醒: " + said);
        assertEquals("50.0", sheetCell(store.sessionDir().resolve("盘点-五分之一.xlsx"), "汇总", 0, 1), "250 ÷ 5");
        assertEquals("季度盘点", sheetCell(store.sessionDir().resolve("盘点-五分之一.xlsx"), "汇总", 1, 1),
            "文字格原样");
    }

    @Test
    void aHeaderThatAppearsTwiceOnlyTheLeftmostColumnIsChangedAndTheMessageSaysSo() throws Exception {
        // 两列都叫「金额」：按表头文字只认最左那一列（B），另一列（C）不动。改了几格数字对得上，
        // 可用户看不出还有一列没动——话里要说清（第二轮多审代 m4 席 P2-10）
        String[][] rows = {{"部门", "金额", "金额"}, {"华东", "15000", "7"}, {"华北", "25000", "9"}};
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("费用");
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            sheet.getRow(1).getCell(1).setCellValue(15000.0);
            sheet.getRow(1).getCell(2).setCellValue(7.0);
            sheet.getRow(2).getCell(1).setCellValue(25000.0);
            sheet.getRow(2).getCell(2).setCellValue(9.0);
            wb.write(out);
            upload("双列.xlsx", out.toByteArray());
        }

        // 确认卡「先看一遍」也要带上这句：用户点确认之前就该知道还有一列同名的没动
        JsonNode card = json(tools.plan(DocRequest.of("set_column", "双列.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0).decimals(2)));
        assertTrue(card.path("ok").asBoolean(), card.toString());
        assertTrue(card.path("headerNote").asText().contains("2 处"), "确认卡上也要说清: " + card);
        assertEquals(1, store.list().size(), "先看一遍不落盘");

        JsonNode out = json(tools.run(DocRequest.of("set_column", "双列.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0).decimals(2)));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals(2, out.path("changed").asInt(), "只动了 B 列的 2 格: " + out);
        Path saved = store.sessionDir().resolve("双列-万元.xlsx");
        assertEquals("1.5", sheetCell(saved, "费用", 1, 1), "B 列改了");
        assertEquals("7.0", sheetCell(saved, "费用", 1, 2), "同名的 C 列没动");
        String message = out.path("message").asText();
        assertTrue(message.contains("2 处") && message.contains("B 列") && message.contains("C 列"),
            "话里要说清表头「金额」出现 2 处、这次只改了 B 列: " + message);
        assertFalse(message.contains("first_row_is_data"), "重名是重名的提醒，不该混进「这张表没有表头」那条出路: " + message);
    }

    // ------------------------------------------------------------ ③ 替换文字

    @Test
    void replaceTextChangesEveryOccurrenceAndReportsTheRightCount() throws Exception {
        byte[] original = upload("合同.docx", docx());

        JsonNode out = json(tools.run(DocRequest.of("replace_text", "合同.docx").outLabel("换成乙方")
            .oldText("甲方").newText("乙方")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("合同-换成乙方.docx", out.path("path").asText());
        assertEquals(3, out.path("changed").asInt(), "3 处都要改到（含被拆开的那处和表格里那处）: " + out);
        assertTrue(out.path("message").asText().contains("3 处"), "话里要报处数: " + out.path("message").asText());

        String body = wordText(store.sessionDir().resolve("合同-换成乙方.docx"));
        // 样张里本来就有 1 个「乙方」（「乙方与甲方各执一份」），换出来的 3 个加上它一共 4 个
        assertEquals(4, body.split("乙方", -1).length - 1, "原有的 1 个乙方 ＋ 换出来的 3 个:\n" + body);
        assertFalse(body.contains("甲方"), "新文件里一处甲方都不剩:\n" + body);
        assertArrayEquals(original, store.rawBytes("合同.docx", null), "原件一个字节都不能动");
    }

    @Test
    void replaceTextOnASpreadsheetWorksToo() throws Exception {
        upload("费用.xlsx", xlsx());

        JsonNode out = json(tools.run(DocRequest.of("replace_text", "费用.xlsx").outLabel("华北改名")
            .oldText("华北").newText("华北区")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals(1, out.path("changed").asInt());
        assertEquals("费用-华北改名.xlsx", out.path("path").asText());
        assertEquals("华北区", sheetCell(store.sessionDir().resolve("费用-华北改名.xlsx"), "费用", 2, 0));
    }

    @Test
    void replaceTextOnASpreadsheetSaysWhenAWordMayBeSplitByCellFormatting() throws Exception {
        // 一格里的「2024」加粗、「年」不加粗：Excel 把这格的字存成两段。表格的替换只在一段里找，
        // 「2024年」搜不到——如实说没找到（不谎报成功），再提一句这种可能，不然模型 / 用户以为文件里没这个词
        // （第二轮多审代 m4 席 P2-9）
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var cell = wb.createSheet("表").createRow(0).createCell(0);
            var rich = new XSSFRichTextString("2024年");
            var bold = wb.createFont();
            bold.setBold(true);
            rich.applyFont(0, 4, bold);
            cell.setCellValue(rich);
            wb.write(out);
            upload("分段.xlsx", out.toByteArray());
        }

        JsonNode res = json(tools.run(DocRequest.of("replace_text", "分段.xlsx").outLabel("换年份")
            .oldText("2024年").newText("2025年")));

        assertFalse(res.path("ok").asBoolean(), res.toString());
        assertTrue(res.path("message").asText().contains("没找到"), res.toString());
        assertTrue(res.path("message").asText().contains("格式"), "要提一句可能是格子里的字分了段: " + res.path("message").asText());
        assertEquals(1, store.list().size(), "没换到就不多出一份文件");

        // 同一份表里不分段的词照常换得到；这时不多说那一句
        JsonNode plain = json(tools.run(DocRequest.of("replace_text", "分段.xlsx").outLabel("换年")
            .oldText("年").newText("年度")));
        assertTrue(plain.path("ok").asBoolean(), plain.toString());
        assertFalse(plain.path("message").asText().contains("格式"), plain.path("message").asText());
    }

    @Test
    void replaceTextOnSlidesCountsEverySlide() throws Exception {
        byte[] original = upload("汇报.pptx", pptx());

        JsonNode out = json(tools.run(DocRequest.of("replace_text", "汇报.pptx").outLabel("换成乙方")
            .oldText("甲方").newText("乙方")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals(2, out.path("changed").asInt(), "标题 1 处 + 文本框 1 处: " + out);
        assertEquals("汇报-换成乙方.pptx", out.path("path").asText());
        assertArrayEquals(original, store.rawBytes("汇报.pptx", null));
    }

    @Test
    void replaceTextThatMatchesNothingProducesNoFileAndSaysSo() throws Exception {
        upload("合同.docx", docx());

        JsonNode out = json(tools.run(DocRequest.of("replace_text", "合同.docx").outLabel("白改")
            .oldText("根本不存在的词").newText("x")));

        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertEquals("DENIED", out.path("errorType").asText());
        assertTrue(out.path("message").asText().contains("没找到"), out.toString());
        assertEquals(1, store.list().size(), "0 处就不该多出一份一模一样的文件");
    }

    // ------------------------------------------------------------ ④ 原样另存

    @Test
    void saveAsCopiesTheBytesUnchanged() throws Exception {
        byte[] original = upload("费用.xlsx", xlsx());

        JsonNode out = json(tools.run(DocRequest.of("save_as", "费用.xlsx").outLabel("副本")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("费用-副本.xlsx", out.path("path").asText());
        assertArrayEquals(original, store.rawBytes("费用-副本.xlsx", null), "另存件和原件逐字节一致");
        assertArrayEquals(original, store.rawBytes("费用.xlsx", null));
    }

    // ------------------------------------------------------------ ⑤ PDF 只读、要点另存

    @Test
    void pdfIsReadableButNeverEdited() throws Exception {
        byte[] original = upload("说明.pdf", pdf("Quarterly report summary"));

        JsonNode text = json(tools.run(DocRequest.of("read_text", "说明.pdf")));
        assertTrue(text.path("ok").asBoolean(), text.toString());
        assertTrue(text.path("text").asText().contains("Quarterly report"), text.toString());
        assertFalse(text.path("truncated").asBoolean(), text.toString());

        JsonNode refused = json(tools.run(DocRequest.of("replace_text", "说明.pdf").outLabel("改字")
            .oldText("Quarterly").newText("Annual")));
        assertFalse(refused.path("ok").asBoolean(), "PDF 不许改");
        assertTrue(refused.path("message").asText().contains("PDF"), refused.toString());

        JsonNode copy = json(tools.run(DocRequest.of("save_as", "说明.pdf").outLabel("副本")));
        assertTrue(copy.path("ok").asBoolean(), "原样另存可以");
        assertArrayEquals(original, store.rawBytes("说明.pdf", null));
    }

    /**
     * 沙箱欠账清点板 Q4-1 / R3（2026-12-10）：「这个格式做不了」要和「你没权限」分开。
     * 模型看到 UNSUPPORTED 才知道该换 execute，看到 DENIED 只会以为被拒。
     */
    @Test
    void anUnsupportedFormatOrActionIsNotReportedAsDenied() throws Exception {
        upload("说明.pdf", pdf("Quarterly report summary"));

        JsonNode out = json(tools.run(DocRequest.of("replace_text", "说明.pdf").outLabel("改字")
            .oldText("Quarterly").newText("Annual")));

        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertEquals("UNSUPPORTED", out.path("errorType").asText(),
            "做不了 ≠ 没权限；分不开模型就只会重复重试：" + out);
    }

    @Test
    void thePointsOfADocumentCanBeSavedAsWord() throws Exception {
        upload("说明.pdf", pdf("Quarterly report summary"));

        JsonNode out = json(tools.run(DocRequest.of("markdown_to_word", "说明.pdf").outLabel("要点")
            .markdown("# 要点\n\n第一点\n\n- 甲\n- 乙")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("说明-要点.docx", out.path("path").asText());
        String body = wordText(store.sessionDir().resolve("说明-要点.docx"));
        assertTrue(body.contains("第一点") && body.contains("甲"), body);
        assertEquals("说明.pdf", out.path("source").asText(), "说得出要点是从哪份文件来的");
    }

    @Test
    void aMarkdownWriteUpWithoutASourceFileStillGetsAName() throws Exception {
        JsonNode out = json(tools.run(DocRequest.of("markdown_to_word", null).outLabel("会议纪要")
            .markdown("# 会议纪要\n\n正文")));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("会议纪要.docx", out.path("path").asText());
    }

    @Test
    void readTextCanPageThroughALongDocument() throws Exception {
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            longText.append("这是第").append(i).append("段，写一点内容凑长度。");
        }
        longText.append("结尾标记。");
        upload("长文.docx", docxOf(longText.toString()));

        JsonNode first = json(tools.run(DocRequest.of("read_text", "长文.docx").maxChars(100)));
        assertTrue(first.path("ok").asBoolean(), first.toString());
        assertTrue(first.path("truncated").asBoolean(), "没读完要说没读完: " + first);
        assertEquals(100, first.path("text").asText().length(), "一页正好 100 个字: " + first.path("text").asText());
        assertEquals(100, first.path("next_offset").asInt());
        assertFalse(first.path("text").asText().contains(TRUNC_MARK), "截断标记不混进正文");

        JsonNode second = json(tools.run(DocRequest.of("read_text", "长文.docx").maxChars(100).offset(100)));
        assertTrue(second.path("ok").asBoolean(), second.toString());
        assertEquals(100, second.path("text").asText().length(), "第二页一样长");
        assertFalse(second.path("text").asText().equals(first.path("text").asText()), "第二页是接着往后的内容");

        int tail = longText.indexOf("结尾标记。");
        JsonNode last = json(tools.run(DocRequest.of("read_text", "长文.docx").maxChars(100).offset(tail)));
        assertTrue(last.path("ok").asBoolean(), last.toString());
        assertFalse(last.path("truncated").asBoolean(), "读到结尾: " + last);
        assertTrue(last.path("text").asText().endsWith("结尾标记。"), last.path("text").asText());

        JsonNode beyond = json(tools.run(DocRequest.of("read_text", "长文.docx").maxChars(100).offset(tail + 5)));
        assertTrue(beyond.path("ok").asBoolean(), beyond.toString());
        assertEquals("", beyond.path("text").asText(), "读完了再往后翻是空的");
        assertTrue(beyond.path("next_offset").isMissingNode(), "没有下一页就不给 next_offset: " + beyond);
    }

    // ------------------------------------------------------------ ⑥ 同名不覆盖

    @Test
    void anExistingOutputNameIsNeverOverwritten() throws Exception {
        upload("费用.xlsx", xlsx());

        assertTrue(json(tools.run(DocRequest.of("save_as", "费用.xlsx").outLabel("副本"))).path("ok").asBoolean());
        byte[] first = store.rawBytes("费用-副本.xlsx", null);

        JsonNode second = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("副本")
            .column("金额").columnOp("divide").factor(10000.0)));

        assertFalse(second.path("ok").asBoolean(), "已经有同名文件就不写");
        assertEquals("DENIED", second.path("errorType").asText());
        assertTrue(second.path("message").asText().contains("同名"), "要说清为什么: " + second);
        assertArrayEquals(first, store.rawBytes("费用-副本.xlsx", null), "已有的那份原样留着");
        assertEquals(1, store.versions("费用-副本.xlsx").size(), "也没给它留底（根本没写）");
    }

    // ------------------------------------------------------------ ⑦ 做不了的就明说

    @Test
    void thingsItCannotDoAreRefusedInPlainWords() throws Exception {
        upload("费用.xlsx", xlsx());
        upload("合同.docx", docx());
        List<Object[]> cases = new ArrayList<>();
        // 第三列=期望的 errorType：参数 / 业务拒绝是 DENIED；「这种格式做不了」是 UNSUPPORTED
        // （Q4-1 / R3 2026-12-10：分开报，模型才知道该换 execute 而不是重复重试）
        cases.add(new Object[]{inspect("没有这个.xlsx"), "不存在", "DENIED"});
        cases.add(new Object[]{DocRequest.of("set_column", "合同.docx").outLabel("x").column("金额")
            .columnOp("divide").factor(2.0), "Excel", "UNSUPPORTED"});
        cases.add(new Object[]{DocRequest.of("replace_text", "费用.xlsx").outLabel("x"), "要替换的文字", "DENIED"});
        cases.add(new Object[]{DocRequest.of("set_column", "费用.xlsx").column("金额").columnOp("divide")
            .factor(2.0), "改动说明", "DENIED"});
        cases.add(new Object[]{DocRequest.of("save_as", "费用.xlsx"), "改动说明", "DENIED"});
        cases.add(new Object[]{DocRequest.of("bogus_action", "费用.xlsx"), "动作", "DENIED"});
        cases.add(new Object[]{DocRequest.of("set_column", "费用.xlsx").outLabel("x").column("金额")
            .columnOp("hack").factor(2.0), "column_op", "DENIED"});
        cases.add(new Object[]{DocRequest.of("set_column", "费用.xlsx").outLabel("x").column("部门")
            .columnOp("replace_map"), "mapping", "DENIED"});
        cases.add(new Object[]{DocRequest.of("save_as", "费用.xlsx").outLabel("../逃出去"), "改动说明", "DENIED"});
        cases.add(new Object[]{DocRequest.of("save_as", null).outLabel("x"), "path", "DENIED"});
        for (Object[] c : cases) {
            JsonNode out = json(tools.run((DocRequest) c[0]));
            String what = ((DocRequest) c[0]).action() + " " + ((DocRequest) c[0]).path();
            assertFalse(out.path("ok").asBoolean(), what + " 应当拒: " + out);
            assertEquals((String) c[2], out.path("errorType").asText(), what + ": " + out);
            assertTrue(out.path("message").asText().contains((String) c[1]),
                what + " 的话里要有「" + c[1] + "」: " + out);
        }
        assertEquals(2, store.list().size(), "拒了的调用一个文件都不产生");
    }

    @Test
    void aCorruptFileIsRefusedWithoutKillingTheConversation() throws Exception {
        upload("坏魔数.xlsx", "PK这不是一个压缩包".getBytes(StandardCharsets.UTF_8));
        byte[] brokenZip = {'P', 'K', 3, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        upload("坏压缩包.xlsx", brokenZip);

        for (String name : new String[] {"坏魔数.xlsx", "坏压缩包.xlsx"}) {
            JsonNode out = json(tools.run(inspect(name)));
            assertFalse(out.path("ok").asBoolean(), name + ": " + out);
            assertEquals("DENIED", out.path("errorType").asText(), name + ": " + out);
            assertTrue(out.path("message").asText().contains("损坏"), name + ": " + out);
        }
        // 坏文件不影响同一个会话里别的文件，也不影响后面的调用
        upload("好的.xlsx", xlsx());
        assertTrue(json(tools.run(inspect("好的.xlsx"))).path("ok").asBoolean(), "之后照常用");
    }

    @Test
    void aNonDocumentIsRefusedWithDirectionsToTheTextTools() throws Exception {
        store.write("笔记.md", "# 标题\n");

        JsonNode out = json(tools.run(inspect("笔记.md")));

        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertTrue(out.path("message").asText().contains("read_file"), "要指路: " + out);
    }

    // ------------------------------------------------------------ ⑧ 排队与限时

    @Test
    void theFourthJobWaitsSaysHowManyWereAheadAndThenGetsDone() throws Exception {
        upload("费用.xlsx", xlsx());
        AssistantDocSlots slots = new AssistantDocSlots(1);
        WorkspaceDocTools queued = newDocTools(NORMAL, slots);
        List<String> progress = Collections.synchronizedList(new ArrayList<>());
        // 把唯一的名额先占住 = 「同时最多 N 个」已经满员
        AssistantDocSlots.Ticket held = slots.acquire(Duration.ZERO);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<JsonNode> waiting = pool.submit(() -> json(queued.run(
                DocRequest.of("save_as", "费用.xlsx").outLabel("副本"), progress::add)));
            long until = System.currentTimeMillis() + 5_000;
            while (progress.isEmpty() && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
            assertEquals(1, progress.size(), "排队时只报一次，不刷屏: " + progress);
            assertTrue(progress.get(0).contains("排队") && progress.get(0).contains("前面还有 1 个"),
                "要明说前面还有几个: " + progress.get(0));
            assertFalse(Files.exists(store.sessionDir().resolve("费用-副本.xlsx")), "排队的时候不动手");
            assertFalse(waiting.isDone(), "名额没空出来之前一直在等");

            Thread.sleep(300);
            held.close();
            JsonNode out = waiting.get(20, TimeUnit.SECONDS);
            assertTrue(out.path("ok").asBoolean(), "排到了就自动做完: " + out);
            assertEquals("费用-副本.xlsx", out.path("path").asText());
            assertEquals(1, out.path("queued").path("ahead").asInt(), out.toString());
            assertTrue(out.path("queued").path("waitedMs").asLong() >= 250, "等的时长照实报: " + out);
            assertTrue(out.path("message").asText().contains("排队"), "给模型的话里也要提: " + out);
        } finally {
            held.close();
            pool.shutdownNow();
        }
    }

    @Test
    void aJobThatNeverGetsASlotIsRefusedWithTheQueueLength() throws Exception {
        upload("费用.xlsx", xlsx());
        AssistantDocSlots slots = new AssistantDocSlots(1);
        AssistantDocSlots.Ticket held = slots.acquire(Duration.ZERO);
        WorkspaceDocTools busy = newDocTools(Duration.ofMillis(300), slots);
        try {
            JsonNode out = json(busy.run(DocRequest.of("save_as", "费用.xlsx").outLabel("副本")));

            assertFalse(out.path("ok").asBoolean(), out.toString());
            assertEquals("BUSY", out.path("errorType").asText(), out.toString());
            assertTrue(out.path("message").asText().contains("前面还有 1 个"), out.toString());
            assertTrue(out.path("message").asText().contains("没有执行"), out.toString());
            assertEquals(1, store.list().size(), "被拒的调用不产生文件");
        } finally {
            held.close();
        }
    }

    @Test
    void aJobThatRunsOutOfTimeStopsSaysSoAndTheSlotIsFreed() throws Exception {
        upload("费用.xlsx", xlsx());
        WorkspaceDocTools tiny = newDocTools(Duration.ofNanos(1), AssistantDocSlots.shared());

        JsonNode out = json(tiny.run(DocRequest.of("set_column", "费用.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0)));

        assertFalse(out.path("ok").asBoolean(), "到点就停");
        assertEquals("TIMEOUT", out.path("errorType").asText(), out.toString());
        assertTrue(out.path("message").asText().contains("限时"), out.toString());
        assertTrue(out.path("message").asText().contains("没有生成新文件"), out.toString());
        assertEquals(1, store.list().size(), "到点之后一个文件都不落");

        // 名额已经还回去：正常限时的工具箱照常用
        assertTrue(json(tools.run(DocRequest.of("save_as", "费用.xlsx").outLabel("副本"))).path("ok").asBoolean(),
            "超时之后别的对话照常用");
    }

    // ------------------------------------------------------------ ⑨ 清单、账本、先看前几行

    @Test
    void theListTellsTheAssistantWhichFilesAreOriginals() throws Exception {
        // 期望值必须是「上传的那一份」的字节数：POI 每次生成都会往 docProps/core.xml 写当前时间，
        // 同一份样张生成两次的压缩长度会差 1 字节（2026-12-09 实测 3442 / 3443 两个值都会出现）。
        byte[] original = upload("费用.xlsx", xlsx());
        WorkspaceFile row = listed("费用.xlsx");
        assertTrue(row != null && row.original());
        assertEquals(original.length, row.bytes());
    }

    @Test
    void everyRunIsWrittenToTheActionLedger() throws Exception {
        upload("费用.xlsx", xlsx());
        List<String> ledgerRows = new ArrayList<>();
        WorkspaceDocTools audited = newDocTools(NORMAL, AssistantDocSlots.shared(), recordingLedger(ledgerRows));

        audited.run(DocRequest.of("save_as", "费用.xlsx").outLabel("副本"));
        audited.run(DocRequest.of("save_as", "费用.xlsx").outLabel("副本"));
        audited.run(DocRequest.of("set_column", "合同.docx").outLabel("x").column("金额")
            .columnOp("divide").factor(2.0));

        assertEquals(3, ledgerRows.size(), "一次调用一笔: " + ledgerRows);
        assertTrue(ledgerRows.get(0).startsWith("ok:") && ledgerRows.get(0).contains("费用-副本.xlsx"), ledgerRows.get(0));
        assertTrue(ledgerRows.get(1).startsWith("failed:") && ledgerRows.get(1).contains("同名"), ledgerRows.get(1));
        assertTrue(ledgerRows.get(2).startsWith("failed:"), ledgerRows.get(2));
    }

    private static AssistantActionLedgerHook recordingLedger(List<String> rows) {
        return new AssistantActionLedgerHook(new AssistantActionLedgerHook.Port() {
            @Override
            public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                             String argsJson, String idempotencyKey, String releaseMode) {
                return 1L;
            }

            @Override
            public void finish(Long rowId, boolean ok, String summary, Long refId) {
                rows.add((ok ? "ok:" : "failed:") + summary);
            }
        }, TENANT, USER, THREAD, null);
    }

    @Test
    void theConfirmCardCanSeeTheFirstRowsWithoutAnythingBeingWritten() throws Exception {
        upload("费用.xlsx", xlsx());
        List<String> ledgerRows = new ArrayList<>();
        WorkspaceDocTools audited = newDocTools(NORMAL, AssistantDocSlots.shared(), recordingLedger(ledgerRows));

        JsonNode out = json(audited.plan(DocRequest.of("set_column", "费用.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0)));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("费用-万元.xlsx", out.path("path").asText(), "确认卡上要写明会另存成哪个文件");
        assertTrue(out.path("summary").asText().contains("费用.xlsx") && out.path("summary").asText().contains("金额"),
            "给用户看的一句话: " + out);
        assertTrue(out.path("preview").isArray() && out.path("preview").size() > 0, "前几行: " + out);
        assertTrue(out.toString().contains("1.5"), "预览里是改完之后的值: " + out);
        assertEquals(1, store.list().size(), "先看不落盘");
        assertTrue(ledgerRows.isEmpty(), "先看不记账（没执行）");

        // 读类动作的「先看」不干活：只把要做的事说清楚
        JsonNode read = json(audited.plan(inspect("费用.xlsx")));
        assertTrue(read.path("ok").asBoolean(), read.toString());
        assertTrue(read.path("summary").asText().contains("费用.xlsx"), read.toString());
    }

    /**
     * 板上的确认卡要写清「新文件是个什么样的东西」：「XLS 部门费用明细-万元.xlsx 1 张工作表 · 186 行」。
     * 所以会产出文件的动作，返回里带一个 {@code doc} 子对象：格式、每张表的表名 / 行数 / 列数 / 表头
     * （Word / PPT / PDF 换成段落数 / 页数）。「先看」和执行完都要有，前端不用自己再算一遍。
     */
    @Test
    void theNewFileSaysWhatItLooksLike() throws Exception {
        upload("费用.xlsx", xlsx());

        JsonNode plan = json(tools.plan(DocRequest.of("set_column", "费用.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0)));
        JsonNode doc = plan.path("doc");
        assertEquals("xlsx", doc.path("format").asText(), plan.toString());
        assertEquals(1, doc.path("sheets").size(), plan.toString());
        JsonNode sheet = doc.path("sheets").get(0);
        assertEquals("费用", sheet.path("name").asText(), plan.toString());
        assertEquals(3, sheet.path("rows").asInt(), "1 行表头 ＋ 2 行数据: " + plan);
        assertEquals(3, sheet.path("cols").asInt(), plan.toString());
        assertEquals("部门", sheet.path("header").get(0).asText(), plan.toString());
        assertEquals("金额", sheet.path("header").get(1).asText(), plan.toString());

        JsonNode done = json(tools.run(DocRequest.of("set_column", "费用.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0)));
        assertEquals("xlsx", done.path("doc").path("format").asText(), "执行完也要带上，前端直接显示: " + done);
        assertEquals(3, done.path("doc").path("sheets").get(0).path("rows").asInt(), done.toString());

        // 其它格式：段落数 / 页数
        upload("合同.docx", docx());
        JsonNode word = json(tools.plan(DocRequest.of("replace_text", "合同.docx").outLabel("改成乙方")
            .oldText("甲方").newText("乙方")));
        assertEquals("docx", word.path("doc").path("format").asText(), word.toString());
        assertTrue(word.path("doc").path("paragraphs").asInt() > 0, word.toString());

        upload("手册.pdf", pdf("Alpha", "Beta"));
        JsonNode pdfDoc = json(tools.plan(DocRequest.of("save_as", "手册.pdf").outLabel("副本")));
        assertEquals("pdf", pdfDoc.path("doc").path("format").asText(), pdfDoc.toString());
        assertEquals(1, pdfDoc.path("doc").path("pages").asInt(), pdfDoc.toString());
    }

    /**
     * 「文件太大」只许说一遍出路。引擎里「展开后太大」的那句话本身已经带了「请把文件拆小一点再处理」，
     * 工具层再追加一句「把文件拆小一点再传」就是同一句话说两遍。出路要说，但只说一次。
     */
    @Test
    void theTooLargeMessageSaysTheWayOutOnce() throws Exception {
        upload("胖表.xlsx", fatXlsx(70L * 1024 * 1024));

        JsonNode out = json(tools.run(inspect("胖表.xlsx")));

        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertEquals("DENIED", out.path("errorType").asText(), out.toString());
        String message = out.path("message").asText();
        assertTrue(message.contains("展开后"), "要说清是哪个上限: " + message);
        assertEquals(1, countOf(message, "拆小"), "出路只说一遍: " + message);
        assertFalse(message.contains("炸弹"), "压缩比不到 10 倍的普通大文件不是炸弹: " + message);
    }

    /**
     * 格子数上限的口径：整本超过上限，「看结构」整本被拒（说清是哪个上限）；
     * 但「改一列」只改一张表、内存也只在那张表上，所以按这张表自己数——小表照常能改。
     * （两个口径不同是有意的：看结构要读整本，改一列不读别的表。）
     */
    @Test
    void aHugeWorkbookStillLetsTheSmallSheetBeEdited() throws Exception {
        upload("大表.xlsx", workbookTooBigToDescribe());

        JsonNode inspect = json(tools.run(inspect("大表.xlsx")));
        assertFalse(inspect.path("ok").asBoolean(), inspect.toString());
        assertTrue(inspect.path("message").asText().contains("单元格"), inspect.toString());

        JsonNode out = json(tools.run(DocRequest.of("set_column", "大表.xlsx").outLabel("万元")
            .column("金额").columnOp("divide").factor(10000.0)));
        assertTrue(out.path("ok").asBoolean(), "改的是那张小表，不受整本格子数的限制: " + out);
        assertEquals(2, out.path("changed").asInt(), out.toString());
        // 形状是卡片上的装饰：整本超上限时「看结构」算不出来，就不给 doc，不能因此把成功的另存判成失败
        assertFalse(out.has("doc"), "算不出形状时不带 doc，preview 顶上: " + out);
        assertTrue(out.path("preview").size() > 0, out.toString());
    }

    /** 文本里出现几次（用来断言「只说一遍」） */
    private static int countOf(String text, String word) {
        int n = 0;
        for (int i = text.indexOf(word); i >= 0; i = text.indexOf(word, i + word.length())) {
            n++;
        }
        return n;
    }

    @Test
    void theLimitsAreTheOnesTheBoardPromised() {
        DocumentEngine.Limits limits = DocumentEngine.Limits.defaults();
        assertEquals(10L * 1024 * 1024, limits.maxFileBytes(), "单个文件 10 MB");
        assertEquals(WorkspaceStore.DEFAULT_FILE_LIMIT, limits.maxFileBytes(), "和会话文件夹的单文件上限是同一个数");
        // glm54 P2-9：原来是 > 0，改成 1 也照绿。钉成板上承诺的数：两百万格
        assertEquals(2_000_000L, limits.maxCells(), "单元格数另有一道上限：两百万格");
        assertEquals(500_000, limits.maxTextNodes(), "文字节点数另有一道上限：五十万");
        assertEquals(10 * 1024 * 1024, limits.maxOutputBytes(), "写出结果的上限：10 MB");
        assertEquals(Duration.ofSeconds(60), limits.timeout(), "限时默认 60 秒");
        assertEquals(Duration.ofSeconds(3), limits.withTimeout(Duration.ofSeconds(3)).timeout());
        assertEquals(3, AssistantDocSlots.MAX_CONCURRENT, "同时最多 3 个");
    }
}
