package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * 测试夹具：所有 xlsx / docx / pptx / pdf 都用 POI / PDFBox 现造，另配手搓 zip 的
 * 内联字符串 xlsx、解压炸弹、带 DOCTYPE 的 docx、5 万行性能件。
 * 全部在内存里造，不落盘（要落盘由各测试自己写进 @TempDir）。
 */
final class Fixtures {

    private Fixtures() {
    }

    // ------------------------------------------------------------------
    // xlsx：两张表，带样式 / 合并单元格 / 公式 / 文本列
    // ------------------------------------------------------------------

    /**
     * 「订单」表：表头 编号|名称|价格|数量|金额|Remark；三行数据，
     * 价格列有数字（3.5、2.0）、文本（特价）、金额列是公式 =价格*数量；
     * 第 5 行 A5:B5 合并写「合计」；「汇总」表有独立数据。
     * 公式先求值，让 <v> 里有缓存结果。
     */
    static byte[] ordersXlsx() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("订单");
            CellStyle headerStyle = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);
            headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle moneyStyle = wb.createCellStyle();
            moneyStyle.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));

            Row header = s.createRow(0);
            String[] titles = {"编号", "名称", "价格", "数量", "金额", "Remark"};
            for (int i = 0; i < titles.length; i++) {
                Cell c = header.createCell(i);
                c.setCellValue(titles[i]);
                c.setCellStyle(headerStyle);
            }
            Object[][] rows = {
                {1001, "苹果", 3.5, 4},
                {1002, "香蕉", 2.0, 10},
                {1003, "特价", 99.0, 6},
            };
            for (int r = 0; r < rows.length; r++) {
                Row row = s.createRow(r + 1);
                row.createCell(0).setCellValue((int) rows[r][0]);
                row.createCell(1).setCellValue((String) rows[r][1]);
                Cell price = row.createCell(2);
                if (rows[r][2] instanceof Double d) {
                    price.setCellValue(d);
                    price.setCellStyle(moneyStyle);
                } else {
                    price.setCellValue((String) rows[r][2]);
                }
                row.createCell(3).setCellValue((int) rows[r][3]);
                Cell amount = row.createCell(4);
                amount.setCellFormula("C" + (r + 2) + "*D" + (r + 2));
            }
            Row total = s.createRow(4);
            total.createCell(0).setCellValue("合计");
            total.createCell(2).setCellValue(8.25);
            s.addMergedRegion(new CellRangeAddress(4, 4, 0, 1));

            Sheet s2 = wb.createSheet("汇总");
            s2.createRow(0).createCell(0).setCellValue("总计");
            s2.getRow(0).createCell(1).setCellValue(250);
            s2.createRow(1).createCell(0).setCellValue("备注");
            s2.getRow(1).createCell(1).setCellValue("季度盘点");

            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.write(bos);
            return bos.toByteArray();
        }
    }

    /**
     * 在订单表 B2 单元格上注入一个 POI bean 模型不认识的外来属性 foo="bar"。
     * 用途：保真反例——用 XSSFWorkbook 整份读进来再写出去，这个属性会被丢掉；
     * 字节级流式编辑则必须原样保留。它也顺带验证保真测试「未动单元格逐字节相同」这条不是摆设。
     */
    static byte[] ordersXlsxWithForeignAttr() throws Exception {
        byte[] base = ordersXlsx();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (java.io.ByteArrayInputStream bin = new java.io.ByteArrayInputStream(base);
             java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(bin);
             java.util.zip.ZipOutputStream zout = new java.util.zip.ZipOutputStream(bos)) {
            java.util.zip.ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                zout.putNextEntry(new java.util.zip.ZipEntry(e.getName()));
                byte[] data = zin.readAllBytes();
                if (e.getName().equals("xl/worksheets/sheet1.xml")) {
                    String xml = new String(data, StandardCharsets.UTF_8);
                    String from = "<c r=\"B2\" t=\"s\"";
                    String to = "<c r=\"B2\" foo=\"bar\" t=\"s\"";
                    if (!xml.contains(from)) {
                        throw new IllegalStateException("夹具里找不到 B2 单元格，注入外来属性失败");
                    }
                    data = xml.replace(from, to).getBytes(StandardCharsets.UTF_8);
                }
                zout.write(data);
                zout.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------
    // docx：单 run / 三 run / 表格 / 页眉
    // ------------------------------------------------------------------

    /** 正文三段：单 run「Hello World」；三 run「Hello 」+「wo」+「rld」；中文段「再见」；标题两枚；1×2 表格；页眉。 */
    static byte[] runsDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            XWPFParagraph h1 = doc.createParagraph();
            h1.setStyle("Heading1");
            h1.createRun().setText("项目背景");
            XWPFParagraph p1 = doc.createParagraph();
            p1.createRun().setText("Hello World");
            XWPFParagraph p2 = doc.createParagraph();
            p2.createRun().setText("Hello ");
            p2.createRun().setText("wo");
            p2.createRun().setText("rld");
            XWPFParagraph h2 = doc.createParagraph();
            h2.setStyle("Heading2");
            h2.createRun().setText("详情");
            doc.createParagraph().createRun().setText("再见");
            XWPFTable table = doc.createTable(1, 2);
            table.getRow(0).getCell(0).setText("甲");
            table.getRow(0).getCell(1).setText("乙&丙");
            XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
            header.createParagraph().createRun().setText("页眉文字abc");
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    // ------------------------------------------------------------------
    // pptx：两页，标题占位符 + 跨 run 正文
    // ------------------------------------------------------------------

    /** 两页幻灯片，标题占位符（真 ph type=title）；第一页正文里「Meeting」拆成三个 run。 */
    static byte[] twoSlidesPptx() throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            XSLFSlide layout0 = ppt.createSlide(ppt.getSlideMasters().get(0).getLayout(SlideLayout.TITLE_AND_CONTENT));
            fillPlaceholder(layout0, 0, "Q3季度总结");
            XSLFTextShape body0 = textShapeAt(layout0, 1);
            body0.clearText();
            XSLFTextParagraph para = body0.addNewTextParagraph();
            XSLFTextRun r1 = para.addNewTextRun();
            r1.setText("M");
            XSLFTextRun r2 = para.addNewTextRun();
            r2.setText("ee");
            XSLFTextRun r3 = para.addNewTextRun();
            r3.setText("ting记录");
            XSLFSlide slide2 = ppt.createSlide(ppt.getSlideMasters().get(0).getLayout(SlideLayout.TITLE_AND_CONTENT));
            fillPlaceholder(slide2, 0, "Q3季度复盘");
            XSLFTextShape body1 = textShapeAt(slide2, 1);
            body1.clearText();
            body1.addNewTextParagraph().addNewTextRun().setText("第二页的正文");
            ppt.write(bos);
            return bos.toByteArray();
        }
    }

    /** 占位符填文字（占位符序号取自版式，0=标题、1=正文）。 */
    private static void fillPlaceholder(XSLFSlide slide, int idx, String text) {
        textShapeAt(slide, idx).setText(text);
    }

    /** 取页面上第 idx 个可写字形状。 */
    private static XSLFTextShape textShapeAt(XSLFSlide slide, int idx) {
        int seen = 0;
        for (var shape : slide.getPlaceholders()) {
            if (shape instanceof XSLFTextShape ts) {
                if (seen == idx) {
                    return ts;
                }
                seen++;
            }
        }
        throw new IllegalStateException("页面上没有第 " + idx + " 个占位符");
    }

    // ------------------------------------------------------------------
    // pdf：两页，标准 14 字体（ASCII）
    // ------------------------------------------------------------------

    /** 两页 PDF：第一页「Alpha beta gamma report」，第二页「Second page text」。 */
    static byte[] twoPagesPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            writePage(doc, "Alpha beta gamma report");
            writePage(doc, "Second page text");
            doc.save(bos);
            return bos.toByteArray();
        }
    }

    private static void writePage(PDDocument doc, String text) throws Exception {
        PDPage page = new PDPage();
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.beginText();
            cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            cs.newLineAtOffset(72, 720);
            cs.showText(text);
            cs.endText();
        }
    }

    // ------------------------------------------------------------------
    // 手搓 zip：内联字符串 xlsx
    // ------------------------------------------------------------------

    /**
     * Excel 原生写法的手搓 xlsx：单元格属性顺序故意不是 POI 的规范顺序（t 在 r 前），
     * 声明用单引号。流式编辑必须连这些「非 POI 风味」的字节一起保住；
     * 用 XSSFWorkbook 整份读写则会把属性顺序规范化（保真反例会红在这里）。
     */
    static byte[] excelFlavoredXlsx() throws Exception {
        String sheet = "<?xml version='1.0' encoding='UTF-8' standalone='yes'?>"
            + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
            + "<dimension ref=\"A1:C2\"/>"
            + "<sheetData>"
            + "<row r=\"1\" spans=\"1:3\"><c t=\"inlineStr\" r=\"A1\"><is><t>名称</t></is></c>"
            + "<c t=\"inlineStr\" r=\"B1\"><is><t>数量</t></is></c>"
            + "<c t=\"inlineStr\" r=\"C1\"><is><t>上限</t></is></c></row>"
            + "<row r=\"2\" spans=\"1:3\"><c t=\"inlineStr\" r=\"A2\"><is><t>苹果</t></is></c>"
            + "<c t=\"inlineStr\" r=\"B2\"><is><t>一箱</t></is></c>"
            + "<c t=\"n\" r=\"C2\"><v>12.5</v></c></row>"
            + "</sheetData></worksheet>";
        return zipOf(new String[][] {
            {"[Content_Types].xml", minimalTypes()},
            {"_rels/.rels", minimalRootRels()},
            {"xl/workbook.xml", minimalWorkbook("原生表")},
            {"xl/_rels/workbook.xml.rels", minimalWorkbookRels()},
            {"xl/worksheets/sheet1.xml", sheet},
        });
    }


    /** 表头与数据全用 inlineStr 的极小 xlsx（含一个带首尾空格、要保 xml:space 的单元格）。 */
    static byte[] inlineStrXlsx() throws Exception {
        String sheet = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
            + "<sheetData>"
            + "<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>名称</t></is></c>"
            + "<c r=\"B1\" t=\"inlineStr\"><is><t xml:space=\"preserve\"> 带空格 </t></is></c>"
            + "<c r=\"C1\"><v>12.50</v></c></row>"
            + "<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>苹果</t></is></c>"
            + "<c r=\"B2\" t=\"inlineStr\"><is><t>香蕉</t></is></c>"
            + "<c r=\"C2\"><v>3</v></c></row>"
            + "</sheetData></worksheet>";
        String workbook = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
            + "<sheets><sheet name=\"表1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" "
            + "Target=\"worksheets/sheet1.xml\"/></Relationships>";
        String types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
            + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            + "</Types>";
        String rootRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" "
            + "Target=\"xl/workbook.xml\"/></Relationships>";
        return zipOf(new String[][] {
            {"[Content_Types].xml", types},
            {"_rels/.rels", rootRels},
            {"xl/workbook.xml", workbook},
            {"xl/_rels/workbook.xml.rels", rels},
            {"xl/worksheets/sheet1.xml", sheet},
        });
    }

    /** 手搓 zip：按名字 → 内容（UTF-8）写条目，全部 DEFLATED。 */
    static byte[] zipOf(String[][] entries) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zout = new ZipOutputStream(bos)) {
            for (String[] e : entries) {
                zout.putNextEntry(new ZipEntry(e[0]));
                zout.write(e[1].getBytes(StandardCharsets.UTF_8));
                zout.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------
    // 解压炸弹：单条目压缩比 ~1000，总量 40 MB（体积这条上限以内，单条目比例超）
    // ------------------------------------------------------------------

    /** 一个 40 MB 全零的 sheet 条目压出来的「xlsx」：体积远在「展开后」上限以内，靠压缩比这条拦。 */
    static byte[] bombXlsx() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zout = new ZipOutputStream(bos)) {
            zout.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] zeros = new byte[65536];
            for (int i = 0; i < 40 * 1024 * 1024 / zeros.length; i++) {
                zout.write(zeros);
            }
            zout.closeEntry();
        }
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------
    // 「展开后很大、但不是炸弹」的文件：考「展开后的大小」这道上限（2026-12-06）
    // ------------------------------------------------------------------

    /** {@link #fatXlsx(int, long, boolean) fatXlsx}{@code (entries, bytesPerEntry, false)} */
    static byte[] fatXlsx(int entries, long bytesPerEntry) throws Exception {
        return fatXlsx(entries, bytesPerEntry, false);
    }

    /**
     * 若干个展开后各 {@code bytesPerEntry} 字节的 sheet 条目压出来的「xlsx」：内容是 8 成重复短语 ＋ 2 成伪随机数字，
     * 压缩比约 9 倍（远低于炸弹的比例线 100），所以拦它的只能是「展开后的大小」这道上限，不是比例。
     * 边压边写，不先拼大字符串。
     *
     * <p>{@code headerSize} 分两种打包法，引擎里对应两段报错代码，所以两种都要考：</p>
     * <ul>
     *   <li>{@code false}（常见）：条目头里不带大小，大小写在数据后面（Java / Python 这类边压边写的工具都是这样）——
     *       只能展开到上限才发现超了；</li>
     *   <li>{@code true}：条目头里带大小（先压好再写头的工具；Excel / WPS 另存出来的文件也多半是这种）——
     *       不用展开就能拒。</li>
     * </ul>
     */
    static byte[] fatXlsx(int entries, long bytesPerEntry, boolean headerSize) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zout = new ZipOutputStream(bos)) {
            zout.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zout.write(minimalTypes().getBytes(StandardCharsets.UTF_8));
            zout.closeEntry();
            byte[] data = null;
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            long compressed = 0;
            if (headerSize) {
                ByteArrayOutputStream one = new ByteArrayOutputStream();
                writeFat(one, bytesPerEntry);
                data = one.toByteArray();
                crc.reset();
                crc.update(data);
                compressed = deflateToBytes(data);
            }
            for (int i = 0; i < entries; i++) {
                ZipEntry e = new ZipEntry("xl/worksheets/sheet" + (i + 1) + ".xml");
                if (headerSize) {
                    // 头里写上大小、校验值：写头之后 ZipOutputStream 还会用同样的参数再压一遍，压缩结果必须和预先压的一致
                    e.setMethod(ZipEntry.DEFLATED);
                    e.setSize(data.length);
                    e.setCrc(crc.getValue());
                    e.setCompressedSize(compressed);
                }
                zout.putNextEntry(e);
                if (headerSize) {
                    zout.write(data);
                } else {
                    writeFat(zout, bytesPerEntry);
                }
                zout.closeEntry();
            }
        }
        byte[] zip = bos.toByteArray();
        assertFatShape(zip, headerSize);
        return zip;
    }

    /** 和 ZipOutputStream 同样的参数（默认压缩级别、不带 zlib 头）压一遍，只为拿到压缩后的字节数。 */
    private static long deflateToBytes(byte[] data) {
        java.util.zip.Deflater def = new java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true);
        def.setInput(data);
        def.finish();
        long total = 0;
        byte[] buf = new byte[65536];
        while (!def.finished()) {
            total += def.deflate(buf);
        }
        def.end();
        return total;
    }

    /** 夹具前提自检：第一个 sheet 条目读出来的「声明大小」必须是预期的那种（带 / 不带），不然考的不是想考的那条路。 */
    private static void assertFatShape(byte[] zip, boolean headerSize) throws Exception {
        try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip))) {
            java.util.zip.ZipEntry first = zin.getNextEntry();
            java.util.zip.ZipEntry sheet = zin.getNextEntry();
            if (first == null || sheet == null || !sheet.getName().equals("xl/worksheets/sheet1.xml")) {
                throw new IllegalStateException("夹具前提不成立：前两个条目应该是 [Content_Types].xml 和 sheet1.xml");
            }
            long declared = sheet.getSize();
            if (headerSize && declared <= 0) {
                throw new IllegalStateException("夹具前提不成立：要求条目头里带大小，读出来却是 " + declared);
            }
            if (!headerSize && declared != -1) {
                throw new IllegalStateException("夹具前提不成立：要求条目头里不带大小，读出来却是 " + declared);
            }
        }
    }

    private static void writeFat(java.io.OutputStream out, long bytes) throws Exception {
        byte[] phrase = "这是一段用于压力测试的填充文字不是真实业务数据请忽略".getBytes(StandardCharsets.UTF_8);
        byte[] line = new byte[1000];
        long seed = 12345;
        long written = 0;
        while (written < bytes) {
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
            int n = (int) Math.min(1000, bytes - written);
            out.write(line, 0, n);
            written += n;
        }
    }

    // ------------------------------------------------------------------
    // XXE：word/document.xml 里声明外部实体
    // ------------------------------------------------------------------

    /** document.xml 带 DOCTYPE 外部实体声明 + 引用；用连不上的假地址，真去联网就会挂住。 */
    static byte[] xxeDocx() throws Exception {
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<!DOCTYPE w:document [<!ENTITY secret SYSTEM \"https://nonexistent.invalid/xxe-probe\">]>"
            + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:body><w:p><w:r><w:t>&secret;正常文字</w:t></w:r></w:p></w:body></w:document>";
        String types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
            + "</Types>";
        String rootRels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" "
            + "Target=\"word/document.xml\"/></Relationships>";
        return zipOf(new String[][] {
            {"[Content_Types].xml", types},
            {"_rels/.rels", rootRels},
            {"word/document.xml", document},
        });
    }

    // ------------------------------------------------------------------
    // 性能件：5 万行 × 5 列（一列文本、一列公式），手搓保证不把测试自身拖爆
    // ------------------------------------------------------------------

    /** 50000 行 × 5 列：A 序号、B 数量（数值）、C 文本（inlineStr）、D 公式 =A+B、E 数值（待除列）。 */
    static byte[] perfXlsx() throws Exception {
        int rowCount = 50000;
        StringBuilder sb = new StringBuilder(1 << 24);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
            .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
            .append("<sheetData>");
        sb.append("<row r=\"1\">");
        String[] titles = {"编号", "数量", "文本", "公式", "数值"};
        for (int c = 0; c < titles.length; c++) {
            String col = colLetter(c);
            sb.append("<c r=\"").append(col).append("1\" t=\"inlineStr\"><is><t>").append(titles[c])
                .append("</t></is></c>");
        }
        sb.append("</row>");
        for (int r = 2; r <= rowCount + 1; r++) {
            int n = r - 2;
            sb.append("<row r=\"").append(r).append("\">");
            sb.append("<c r=\"A").append(r).append("\"><v>").append(n).append("</v></c>");
            sb.append("<c r=\"B").append(r).append("\"><v>").append(n * 2).append("</v></c>");
            sb.append("<c r=\"C").append(r).append("\" t=\"inlineStr\"><is><t>txt").append(n).append("</t></is></c>");
            sb.append("<c r=\"D").append(r).append("\"><f>A").append(r).append("+B").append(r).append("</f><v>")
                .append(n * 3).append("</v></c>");
            sb.append("<c r=\"E").append(r).append("\"><v>").append(399).append("</v></c>");
            sb.append("</row>");
        }
        sb.append("</sheetData></worksheet>");
        byte[] sheetXml = sb.toString().getBytes(StandardCharsets.UTF_8);
        return zipOf(new String[][] {
            {"[Content_Types].xml", minimalTypes()},
            {"_rels/.rels", minimalRootRels()},
            {"xl/workbook.xml", minimalWorkbook("大表")},
            {"xl/_rels/workbook.xml.rels", minimalWorkbookRels()},
            {"xl/worksheets/sheet1.xml", new String(sheetXml, StandardCharsets.UTF_8)},
        });
    }

    static String minimalTypes() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
            + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
            + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
            + "</Types>";
    }

    static String minimalRootRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" "
            + "Target=\"xl/workbook.xml\"/></Relationships>";
    }

    static String minimalWorkbook(String sheetName) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
            + "<sheets><sheet name=\"" + sheetName + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";
    }

    static String minimalWorkbookRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" "
            + "Target=\"worksheets/sheet1.xml\"/></Relationships>";
    }

    /** 0 → A，25 → Z，26 → AA。 */
    static String colLetter(int zeroBased) {
        int n = zeroBased;
        StringBuilder b = new StringBuilder();
        n++;
        while (n > 0) {
            n--;
            b.insert(0, (char) ('A' + n % 26));
            n /= 26;
        }
        return b.toString();
    }

    /** 把字节包回输入流（读回自校时用）。 */
    static ByteArrayInputStream streamOf(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    /** 供 Workbook 读回自校：新开 XSSFWorkbook。 */
    static Workbook openXlsx(byte[] bytes) throws Exception {
        return new XSSFWorkbook(streamOf(bytes));
    }
}
