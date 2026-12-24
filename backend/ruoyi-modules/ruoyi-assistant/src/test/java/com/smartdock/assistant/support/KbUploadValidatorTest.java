package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 上传三重校验（扩展名 + MIME + 文件头）与文件名净化纯单测（WP2）。
 */
@Tag("local")
class KbUploadValidatorTest {

    @TempDir
    Path tempDir;

    private Path write(String name, byte[] bytes) throws IOException {
        Path p = tempDir.resolve(name);
        Files.write(p, bytes);
        return p;
    }

    private static byte[] docxBytes() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zos.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("word/document.xml"));
            zos.write("<w:document/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return bos.toByteArray();
    }

    private static final byte[] OLE_DOC = new byte[] {
        (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0, 0, 0, 0};

    @Test
    void acceptsFourAllowedTypesWithMatchingMimeAndMagic() throws IOException {
        Path pdf = write("a.pdf", "%PDF-1.7\nbody".getBytes(StandardCharsets.UTF_8));
        Path docx = write("a.docx", docxBytes());
        Path doc = write("a.doc", OLE_DOC);
        Path md = write("a.md", "# 标题\n正文".getBytes(StandardCharsets.UTF_8));

        assertThatCode(() -> KbUploadValidator.validate("a.pdf", "application/pdf", pdf, Files.size(pdf), 1024))
            .doesNotThrowAnyException();
        assertThatCode(() -> KbUploadValidator.validate("a.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docx, Files.size(docx), 1024))
            .doesNotThrowAnyException();
        assertThatCode(() -> KbUploadValidator.validate("a.doc", "application/msword", doc, Files.size(doc), 1024))
            .doesNotThrowAnyException();
        assertThatCode(() -> KbUploadValidator.validate("a.md", "text/markdown", md, Files.size(md), 1024))
            .doesNotThrowAnyException();
        // 浏览器偶发 octet-stream：仍要过文件头校验
        assertThatCode(() -> KbUploadValidator.validate("a.pdf", "application/octet-stream", pdf, Files.size(pdf), 1024))
            .doesNotThrowAnyException();
    }

    @Test
    void rejectsUnsupportedExtension() throws IOException {
        Path exe = write("a.exe", new byte[] {0x4D, 0x5A, 0, 0});
        assertThatThrownBy(() -> KbUploadValidator.validate("a.exe", "application/octet-stream", exe, 4, 1024))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("PDF");
        Path txt = write("a.txt", "hello".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> KbUploadValidator.validate("a.txt", "text/plain", txt, 5, 1024))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void rejectsMimeMismatch() throws IOException {
        Path pdf = write("a.pdf", "%PDF-1.7\nbody".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> KbUploadValidator.validate("a.pdf", "text/plain", pdf, Files.size(pdf), 1024))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("类型");
    }

    @Test
    void rejectsMagicMismatch() throws IOException {
        Path fakePdf = write("a.pdf", "not a pdf".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> KbUploadValidator.validate("a.pdf", "application/pdf", fakePdf, 9, 1024))
            .isInstanceOf(ServiceException.class);
        Path fakeDocx = write("a.docx", "not a zip".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> KbUploadValidator.validate("a.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", fakeDocx, 9, 1024))
            .isInstanceOf(ServiceException.class);
        Path badZipDocx = write("b.docx", new byte[] {0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0});
        assertThatThrownBy(() -> KbUploadValidator.validate("b.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", badZipDocx, 8, 1024))
            .isInstanceOf(ServiceException.class);
        Path binaryMd = write("a.md", new byte[] {0x23, 0x00, 0x01});
        assertThatThrownBy(() -> KbUploadValidator.validate("a.md", "text/markdown", binaryMd, 3, 1024))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void acceptsLongUtf8MarkdownWhenPreviewBoundarySplitsMultibyteChar() throws IOException {
        // 8192 字节预览窗口正好切在中文字符（3 字节 UTF-8）中间，不能误判为非法文本
        byte[] prefix = "a".repeat(KbUploadValidatorTest.MD_PREVIEW_BYTES - 1).getBytes(StandardCharsets.UTF_8);
        byte[] chinese = "中文正文".getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[prefix.length + chinese.length];
        System.arraycopy(prefix, 0, body, 0, prefix.length);
        System.arraycopy(chinese, 0, body, prefix.length, chinese.length);
        Path md = write("long.md", body);
        assertThat(body.length).isGreaterThan(KbUploadValidatorTest.MD_PREVIEW_BYTES);
        assertThatCode(() -> KbUploadValidator.validate("long.md", "text/markdown", md,
            Files.size(md), 1024 * 1024))
            .doesNotThrowAnyException();
    }

    @Test
    void stillRejectsInvalidUtf8Markdown() throws IOException {
        byte[] bad = new byte[] {'#', ' ', (byte) 0xE4, (byte) 0xB8, 'x'};
        Path md = write("bad.md", bad);
        assertThatThrownBy(() -> KbUploadValidator.validate("bad.md", "text/markdown", md,
            Files.size(md), 1024))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("Markdown");
    }

    private static final int MD_PREVIEW_BYTES = 8192;

    @Test
    void rejectsEmptyAndOversizeFiles() throws IOException {
        Path pdf = write("a.pdf", "%PDF-1.7\nbody".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> KbUploadValidator.validate("a.pdf", "application/pdf", pdf, 0, 1024))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> KbUploadValidator.validate("a.pdf", "application/pdf", pdf, 1025, 1024))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("大小");
    }

    @Test
    void sanitizeFileNameStripsPathControlCharsAndLimitsLength() {
        assertThat(KbUploadValidator.sanitizeFileName("../../etc/passwd.md")).isEqualTo("passwd.md");
        assertThat(KbUploadValidator.sanitizeFileName("C:\\tmp\\dir\\合同 2026.pdf")).isEqualTo("合同 2026.pdf");
        assertThat(KbUploadValidator.sanitizeFileName("a\u0000b\u0007c.md")).isEqualTo("abc.md");
        assertThat(KbUploadValidator.sanitizeFileName("  ")).isEqualTo("file");
        assertThat(KbUploadValidator.sanitizeFileName("..")).isEqualTo("file");
        String longName = "长".repeat(400) + ".pdf";
        String sanitized = KbUploadValidator.sanitizeFileName(longName);
        assertThat(sanitized.length()).isLessThanOrEqualTo(200);
        assertThat(sanitized).endsWith(".pdf");
    }
}
