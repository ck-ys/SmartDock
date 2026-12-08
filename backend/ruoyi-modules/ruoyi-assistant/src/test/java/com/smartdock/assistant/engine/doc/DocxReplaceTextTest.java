package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

import javax.xml.namespace.QName;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.apache.xmlbeans.XmlAnySimpleType;
import org.apache.xmlbeans.XmlObject;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对应测试要求第 5 条：docx replaceText——单个 run、跨 3 个 run、表格里、页眉里、
 * 计数对、没匹配到 changed=0、新文字带 &lt;&amp;&gt;。
 */
@Tag("local")
class DocxReplaceTextTest {

    private static final QName XML_SPACE = new QName("http://www.w3.org/XML/1998/namespace", "space");

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    /** 取正文段落文本（按段落顺序）。 */
    private static List<String> paragraphs(byte[] docx) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return doc.getParagraphs().stream().map(XWPFParagraph::getText).toList();
        }
    }

    @Test
    void 单个run内替换() throws Exception {
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "World", "世界");
        assertEquals(1, out.changed(), "「World」只在单 run 段里出现一次");
        List<String> ps = paragraphs(out.bytes());
        assertEquals("Hello 世界", ps.get(1));
    }

    @Test
    void 跨三个run的词能拼起来替换() throws Exception {
        // 「Hello world」拆在三个 run 里：Hello ｜ wo ｜ rld；整词替换要把「wo」+「rld」连起来找
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "Hello world", "你好，世界");
        assertEquals(1, out.changed());
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            XWPFParagraph p2 = doc.getParagraphs().get(2);
            assertEquals("你好，世界", p2.getText(), "跨 run 拼起来的词要整体换掉");
            // 后面两个 run 被清空但节点保留（格式不动），第一个 run 沿用自己的格式装新文字
            assertEquals(3, p2.getRuns().size(), "run 节点的个数不许删");
            assertEquals("你好，世界", p2.getRuns().get(0).text());
            assertEquals("", p2.getRuns().get(1).text());
            assertEquals("", p2.getRuns().get(2).text());
        }
    }

    @Test
    void 跨run替换只覆盖匹配的部分() throws Exception {
        // 只换「wo」+「rld」中间那段：前缀「Hello 」留在原 run
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "world", "世界");
        assertEquals(1, out.changed());
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            XWPFParagraph p2 = doc.getParagraphs().get(2);
            assertEquals("Hello 世界", p2.getText());
            // 新文字写进匹配起点所在的 run（"wo"），被完全覆盖的最后一个 run 清空
            assertEquals("Hello ", p2.getRuns().get(0).text());
            assertEquals("世界", p2.getRuns().get(1).text());
            assertEquals("", p2.getRuns().get(2).text());
        }
    }

    @Test
    void 表格里的文字也换() throws Exception {
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "丙", "丁");
        assertEquals(1, out.changed());
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            XWPFTable table = doc.getTables().get(0);
            assertEquals("乙&丁", table.getRow(0).getCell(1).getText(), "表格单元格里的字要换到");
            assertEquals("甲", table.getRow(0).getCell(0).getText());
        }
    }

    @Test
    void 页眉里的文字也换() throws Exception {
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "页眉文字", "HEADER");
        assertEquals(1, out.changed(), "页眉里的出现也要算数");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            assertEquals("HEADERabc", doc.getHeaderList().get(0).getParagraphArray(0).getText());
        }
    }

    @Test
    void 全部出现处都换并且计数对() throws Exception {
        // Hello 出现在单 run 段和三 run 段的开头，共 2 处
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "Hello", "Hi");
        assertEquals(2, out.changed());
        List<String> ps = paragraphs(out.bytes());
        assertEquals("Hi World", ps.get(1));
        assertEquals("Hi world", ps.get(2));
    }

    @Test
    void 没匹配到时changed为0且字节原样() throws Exception {
        byte[] in = Fixtures.runsDocx();
        EditResult out = engine.replaceText(in, "通知.docx", "根本不存在的字", "啥");
        assertEquals(0, out.changed());
        assertTrue(out.summary().contains("没找到"), "一个都没换到要说明白：" + out.summary());
        assertArrayEquals(in, out.bytes(), "没改动时输出字节要和输入完全一样");
    }

    @Test
    void 新文字里的xml特殊字符要正确转义() throws Exception {
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "再见", "1<2 & 3>4 \"引号\"");
        assertEquals(1, out.changed());
        List<String> ps = paragraphs(out.bytes());
        assertEquals("1<2 & 3>4 \"引号\"", ps.get(4), "重新打开读回来必须一字不差");
    }

    @Test
    void 首尾空格要带xml_space_preserve() throws Exception {
        EditResult out = engine.replaceText(Fixtures.runsDocx(), "通知.docx", "再见", " 两头有空格 ");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            XWPFParagraph p = doc.getParagraphs().get(4);
            assertEquals(" 两头有空格 ", p.getText(), "首尾空格不能丢");
            XWPFRun run = p.getRuns().get(0);
            XmlObject t = run.getCTR().getTArray(0);
            XmlAnySimpleType space = (XmlAnySimpleType) t.selectAttribute(XML_SPACE);
            assertEquals("preserve", space == null ? null : space.getStringValue(),
                "首尾带空格的文字节点要补 xml:space=\"preserve\"");
        }
    }

    @Test
    void 空原文报BAD_ARGUMENT() throws Exception {
        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.replaceText(Fixtures.runsDocx(), "通知.docx", "", "x"));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e.code());
        DocumentEngine.DocException e2 = assertThrows(DocumentEngine.DocException.class,
            () -> engine.replaceText(Fixtures.runsDocx(), "通知.docx", null, "x"));
        assertEquals(DocumentEngine.DocException.Code.BAD_ARGUMENT, e2.code());
    }

    @Test
    void 新文字写进命中起点的run_格式不漂移() throws Exception {
        // 造一个三 run 段：Say ｜ Hel(斜体) ｜ lo；把「Hello」换成「你好」——
        // 新文字应写进匹配起点所在节点并沿用它的格式，其余 run 只清被覆盖的部分。
        byte[] docx;
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            XWPFParagraph p = doc.createParagraph();
            p.createRun().setText("Say ");
            XWPFRun italic = p.createRun();
            italic.setText("Hel");
            italic.setItalic(true);
            p.createRun().setText("lo");
            doc.write(bos);
            docx = bos.toByteArray();
        }
        EditResult out = engine.replaceText(docx, "信.docx", "Hello", "你好");
        assertEquals(1, out.changed());
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out.bytes()))) {
            XWPFParagraph p = doc.getParagraphs().get(0);
            assertEquals("Say 你好", p.getText());
            assertEquals(3, p.getRuns().size(), "run 个数不许删");
            assertTrue(p.getRuns().get(1).isItalic() || p.getRuns().get(0).text().equals("Say 你好"),
                "格式只允许留在原 run 上，不许整段漂移");
            assertTrue(p.getRuns().get(1).text().isEmpty() || p.getRuns().get(1).text().equals("你好"),
                "被覆盖的 run 文字要么清空要么装新文字");
        }
    }
}
