package com.smartdock.assistant.engine.doc;

import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/** PDF 的看结构与抽文字（PDFBox 3，整份在内存里，不落临时文件）。PDF 不支持任何改写动作。 */
final class PdfOps {

    private PdfOps() {
    }

    /** 看结构：页数 + 第一页前 500 字摘要。 */
    static InspectResult inspect(byte[] in, DocumentEngine.Deadline dl) throws DocumentEngine.DocException {
        try (PDDocument doc = Loader.loadPDF(in)) {
            dl.checkpoint();
            int pages = doc.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(1);
            stripper.setEndPage(1);
            String firstPage = stripper.getText(doc);
            String sample = firstPage.length() > 500 ? firstPage.substring(0, 500) : firstPage;
            return new InspectResult(DocumentEngine.Format.PDF, List.of(), List.of(),
                pages, 0, 0, 0, List.of(sample));
        } catch (IOException ioe) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                "PDF 打不开，文件可能已损坏或加了密码", ioe);
        }
    }

    /** 抽文字：逐页抽，页间用换页符；到 maxChars 就停（页为最小停止单位，页内再按字符截）。 */
    static String extractText(byte[] in, int maxChars, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        try (PDDocument doc = Loader.loadPDF(in)) {
            int pages = doc.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            TextBudget budget = new TextBudget(maxChars);
            for (int p = 1; p <= pages; p++) {
                dl.checkpoint();
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String pageText = stripper.getText(doc);
                if (p > 1 && !pageText.isEmpty()) {
                    budget.add("\f");
                }
                if (!budget.add(pageText)) {
                    break;
                }
            }
            return budget.result();
        } catch (IOException ioe) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                "PDF 打不开，文件可能已损坏或加了密码", ioe);
        }
    }
}
