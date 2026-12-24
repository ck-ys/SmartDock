package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 上传校验与文件名净化（WP2）：仅 PDF / DOCX / DOC / MD；扩展名 + MIME + 文件头三重校验；
 * 文件名去路径 / 去控制字符 / 限长；错误提示人话可读。
 */
public final class KbUploadValidator {

    public enum FileKind {
        PDF, DOCX, DOC, MD
    }

    private static final int MAX_NAME_LENGTH = 200;
    private static final int HEAD_BYTES = 8;
    private static final int MD_SNIFF_BYTES = 8192;
    private static final byte[] OLE_MAGIC = new byte[] {
        (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    private static final Set<String> PDF_MIME = Set.of("application/pdf", "application/x-pdf",
        "application/octet-stream");
    private static final Set<String> DOCX_MIME = Set.of(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/zip", "application/octet-stream");
    private static final Set<String> DOC_MIME = Set.of("application/msword", "application/octet-stream");
    private static final Set<String> MD_MIME = Set.of("text/markdown", "text/x-markdown", "text/plain",
        "application/octet-stream");

    private KbUploadValidator() {
    }

    /** 文件名净化：去目录（含 Windows 反斜杠）、去控制字符、限长 200（保留扩展名）；空 / 点号回落 file */
    public static String sanitizeFileName(String raw) {
        if (raw == null) {
            return "file";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= 0x20 && c != 0x7F) {
                sb.append(c);
            }
        }
        String cleaned = sb.toString().trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "file";
        }
        if (cleaned.length() > MAX_NAME_LENGTH) {
            int dot = cleaned.lastIndexOf('.');
            String ext = "";
            if (dot > 0 && cleaned.length() - dot <= 11) {
                ext = cleaned.substring(dot);
            }
            int keep = MAX_NAME_LENGTH - ext.length();
            if (keep < 1) {
                keep = 1;
            }
            cleaned = cleaned.substring(0, keep) + ext;
        }
        return cleaned;
    }

    /** 按扩展名识别类型；不支持返回 null */
    public static FileKind kindOf(String fileName) {
        String name = sanitizeFileName(fileName);
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return null;
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "pdf" -> FileKind.PDF;
            case "docx" -> FileKind.DOCX;
            case "doc" -> FileKind.DOC;
            case "md" -> FileKind.MD;
            default -> null;
        };
    }

    /** 落盘前预检：扩展名 / MIME / 声明大小；不合格不读上传流、不写临时文件 */
    public static void precheck(String fileName, String contentType, long declaredSize,
                                long maxFileBytes) {
        String sanitized = sanitizeFileName(fileName);
        FileKind kind = kindOf(sanitized);
        if (kind == null) {
            throw new ServiceException("仅支持 PDF、DOCX、DOC、Markdown（.md）文件", 400);
        }
        if (declaredSize > maxFileBytes) {
            throw new ServiceException("文件大小超过上限（" + formatSize(maxFileBytes) + "）", 400);
        }
        String mime = normalizeMime(contentType);
        if (!allowedMime(kind).contains(mime)) {
            throw new ServiceException("文件类型与扩展名不符（不允许的 MIME 类型）", 400);
        }
    }

    /**
     * 三重校验入口。{@code path} 是已落盘的临时文件；{@code sizeBytes} 是实际字节数。
     */
    public static void validate(String fileName, String contentType, Path path, long sizeBytes,
                                long maxFileBytes) {
        String sanitized = sanitizeFileName(fileName);
        FileKind kind = kindOf(sanitized);
        if (kind == null) {
            throw new ServiceException("仅支持 PDF、DOCX、DOC、Markdown（.md）文件", 400);
        }
        if (sizeBytes <= 0) {
            throw new ServiceException("文件内容为空", 400);
        }
        if (sizeBytes > maxFileBytes) {
            throw new ServiceException("文件大小超过上限（" + formatSize(maxFileBytes) + "）", 400);
        }
        String mime = normalizeMime(contentType);
        if (!allowedMime(kind).contains(mime)) {
            throw new ServiceException("文件类型与扩展名不符（不允许的 MIME 类型）", 400);
        }
        if (path == null || !Files.isRegularFile(path)) {
            throw new ServiceException("上传文件不存在", 400);
        }
        try {
            switch (kind) {
                case PDF -> checkPdf(path);
                case DOCX -> checkDocx(path);
                case DOC -> checkDoc(path);
                case MD -> checkMd(path);
                default -> throw new ServiceException("仅支持 PDF、DOCX、DOC、Markdown（.md）文件", 400);
            }
        } catch (IOException e) {
            throw new ServiceException("读取上传文件失败", 400);
        }
    }

    private static Set<String> allowedMime(FileKind kind) {
        return switch (kind) {
            case PDF -> PDF_MIME;
            case DOCX -> DOCX_MIME;
            case DOC -> DOC_MIME;
            case MD -> MD_MIME;
        };
    }

    private static String normalizeMime(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "application/octet-stream";
        }
        String value = contentType;
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi);
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return (bytes / (1024L * 1024L)) + " MB";
        }
        return bytes + " 字节";
    }

    private static void checkPdf(Path path) throws IOException {
        byte[] head = readHead(path, 5);
        if (head.length < 5 || head[0] != '%' || head[1] != 'P' || head[2] != 'D' || head[3] != 'F'
            || head[4] != '-') {
            throw new ServiceException("文件内容与 PDF 格式不符", 400);
        }
    }

    private static void checkDoc(Path path) throws IOException {
        byte[] head = readHead(path, HEAD_BYTES);
        if (head.length < OLE_MAGIC.length) {
            throw new ServiceException("文件内容与 DOC 格式不符", 400);
        }
        for (int i = 0; i < OLE_MAGIC.length; i++) {
            if (head[i] != OLE_MAGIC[i]) {
                throw new ServiceException("文件内容与 DOC 格式不符", 400);
            }
        }
    }

    private static void checkDocx(Path path) throws IOException {
        byte[] head = readHead(path, 4);
        if (head.length < 4 || head[0] != 'P' || head[1] != 'K' || head[2] != 0x03 || head[3] != 0x04) {
            throw new ServiceException("文件内容与 DOCX 格式不符", 400);
        }
        boolean hasWord = false;
        try (InputStream in = Files.newInputStream(path); ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            int guard = 0;
            while ((entry = zis.getNextEntry()) != null && guard++ < 5000) {
                String entryName = entry.getName();
                if (entryName != null && (entryName.startsWith("word/") || "word/document.xml".equals(entryName))) {
                    hasWord = true;
                    break;
                }
            }
        } catch (IOException e) {
            throw new ServiceException("文件内容与 DOCX 格式不符", 400);
        }
        if (!hasWord) {
            throw new ServiceException("文件内容与 DOCX 格式不符", 400);
        }
    }

    private static void checkMd(Path path) throws IOException {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path)) {
            bytes = in.readNBytes(MD_SNIFF_BYTES);
        }
        if (bytes.length == 0) {
            throw new ServiceException("文件内容为空", 400);
        }
        for (byte b : bytes) {
            if (b == 0) {
                throw new ServiceException("文件内容与 Markdown 文本格式不符", 400);
            }
        }
        try {
            // 只嗅探前 8KB：文件更长时截断处可能切在 UTF-8 多字节字符中间，
            // 让解码器按「输入未结束」处理末尾不完整序列；完整读入的文件仍严格校验。
            var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
            if (Files.size(path) <= MD_SNIFF_BYTES) {
                decoder.decode(ByteBuffer.wrap(bytes));
            } else {
                var result = decoder.decode(ByteBuffer.wrap(bytes),
                    CharBuffer.allocate(bytes.length), false);
                if (result.isError()) {
                    result.throwException();
                }
            }
        } catch (CharacterCodingException e) {
            throw new ServiceException("文件内容与 Markdown 文本格式不符", 400);
        }
    }

    private static byte[] readHead(Path path, int n) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return in.readNBytes(n);
        }
    }
}
