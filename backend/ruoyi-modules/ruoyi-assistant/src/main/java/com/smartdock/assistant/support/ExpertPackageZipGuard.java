package com.smartdock.assistant.support;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 专家包 ZIP 安全护栏（二期之三 · WP2，板 Q7-1 / §3.4）。
 *
 * <p>硬限制：压缩包 ≤32 MB、解压总量 ≤64 MB、条目数 ≤2000、压缩比 ≤100；路径穿越 /
 * 绝对路径 / 反斜杠逃逸 / 符号链接 / 硬链接 / 设备文件 / 嵌套压缩包一律整包拒收。
 * 只做内存解压，不落盘、不执行任何包内文件。</p>
 */
public final class ExpertPackageZipGuard {

    public static final long MAX_ARCHIVE_BYTES = 32L * 1024 * 1024;
    public static final long MAX_TOTAL_UNCOMPRESSED = 64L * 1024 * 1024;
    public static final int MAX_ENTRIES = 2000;
    public static final long MAX_COMPRESSION_RATIO = 100L;
    public static final int MAX_ICON_BYTES = 256 * 1024;
    public static final int MAX_DECLARATIVE_BYTES = 5 * 1024 * 1024;

    private static final long SIG_EOCD = 0x06054b50L;
    private static final long SIG_CENTRAL = 0x02014b50L;
    private static final int UNIX_TYPE_MASK = 0xF000;
    private static final int UNIX_REGULAR = 0x8000;
    private static final int UNIX_DIR = 0x4000;
    private static final Set<String> ARCHIVE_SUFFIXES = Set.of(
        ".zip", ".jar", ".war", ".ear", ".apk", ".tar", ".gz", ".tgz", ".bz2", ".tbz2",
        ".xz", ".txz", ".7z", ".rar", ".zst", ".lz4", ".cab", ".arj");

    private ExpertPackageZipGuard() {
    }

    /** 安全解压结果：files 只含已通过结构护栏的普通文件，路径统一为前向斜杠相对路径。
     *  补充工单 C2：expandedBytes=解压后总字节数，entryCount=条目数（不含目录项），
     *  maxCompressionRatio=逐条目最大压缩比（保留一位小数；全部为存储法时记 1.0）。 */
    public record Inspection(Map<String, byte[]> files, List<ExpertPackageFinding> findings,
                             String zipSha256, long expandedBytes, int entryCount,
                             double maxCompressionRatio) {
        public Inspection(Map<String, byte[]> files, List<ExpertPackageFinding> findings,
                          String zipSha256) {
            this(files, findings, zipSha256, 0L, 0, 0.0);
        }

        public boolean hardRejected() {
            for (ExpertPackageFinding f : findings) {
                if (f.isHard()) {
                    return true;
                }
            }
            return false;
        }
    }

    private record CentralEntry(String name, int flags, int method, long crc, long compressedSize,
                                long uncompressedSize, long externalAttr, boolean directory) {
    }

    public static Inspection inspect(byte[] zipBytes) {
        List<ExpertPackageFinding> findings = new ArrayList<>();
        if (zipBytes == null || zipBytes.length == 0) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null, "压缩包为空"));
            return new Inspection(Map.of(), findings, "");
        }
        String zipSha = ExpertPackageFingerprint.sha256Hex(zipBytes);
        if (zipBytes.length > MAX_ARCHIVE_BYTES) {
            findings.add(ExpertPackageFinding.hard("ARCHIVE_TOO_LARGE", null,
                "压缩包超过 32 MB 上限"));
            return new Inspection(Map.of(), findings, zipSha);
        }
        List<CentralEntry> entries = readCentralDirectory(zipBytes, findings);
        if (entries == null) {
            return new Inspection(Map.of(), findings, zipSha);
        }
        if (entries.size() > MAX_ENTRIES) {
            findings.add(ExpertPackageFinding.hard("ENTRY_COUNT_LIMIT", null,
                "压缩包条目数超过 2000 上限"));
            return new Inspection(Map.of(), findings, zipSha);
        }
        long totalUncompressed = 0;
        long totalCompressed = 0;
        double maxCompressionRatio = 0.0;
        Set<String> seenPaths = new HashSet<>();
        List<CentralEntry> fileEntries = new ArrayList<>();
        for (CentralEntry entry : entries) {
            checkMetadata(entry, findings);
            String normalized = validateEntryPath(entry.name(), findings);
            if (normalized != null) {
                if (!seenPaths.add(normalized)) {
                    findings.add(ExpertPackageFinding.hard("DUPLICATE_ENTRY", normalized,
                        "压缩包内存在重复路径"));
                }
                if (!entry.directory() && hasArchiveSuffix(normalized)) {
                    findings.add(ExpertPackageFinding.hard("NESTED_ARCHIVE", normalized,
                        "不允许嵌套压缩包"));
                }
            }
            if (!entry.directory()) {
                totalUncompressed += Math.max(0, entry.uncompressedSize());
                totalCompressed += Math.max(0, entry.compressedSize());
                fileEntries.add(entry);
                double ratio = compressionRatioOf(entry);
                if (ratio > maxCompressionRatio) {
                    maxCompressionRatio = ratio;
                }
            }
        }
        int entryCount = fileEntries.size();
        double reportedMaxRatio = entryCount == 0 ? 1.0 : roundOneDecimal(maxCompressionRatio);
        if (totalUncompressed > MAX_TOTAL_UNCOMPRESSED) {
            findings.add(ExpertPackageFinding.hard("UNCOMPRESSED_TOO_LARGE", null,
                "解压总量超过 64 MB 上限"));
        }
        if (totalCompressed > 0 && exceedsCompressionRatio(totalUncompressed, totalCompressed)) {
            findings.add(ExpertPackageFinding.hard("COMPRESSION_RATIO_LIMIT", null,
                "压缩比超过 100 上限"));
        }
        if (hasHard(findings)) {
            return new Inspection(Map.of(), findings, zipSha, totalUncompressed, entryCount,
                reportedMaxRatio);
        }
        Map<String, CentralEntry> centralByName = new LinkedHashMap<>();
        for (CentralEntry entry : fileEntries) {
            centralByName.put(entry.name(), entry);
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        long actualTotal = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes),
            StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory() || entry.getName().endsWith("/")) {
                    continue;
                }
                CentralEntry central = centralByName.get(entry.getName());
                if (central == null) {
                    findings.add(ExpertPackageFinding.hard("ZIP_INVALID", entry.getName(),
                        "压缩包目录项与中央目录不一致"));
                    return new Inspection(Map.of(), findings, zipSha, totalUncompressed,
                        entryCount, reportedMaxRatio);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    actualTotal += read;
                    if (actualTotal > MAX_TOTAL_UNCOMPRESSED) {
                        findings.add(ExpertPackageFinding.hard("UNCOMPRESSED_TOO_LARGE", null,
                            "解压总量超过 64 MB 上限"));
                        return new Inspection(Map.of(), findings, zipSha, totalUncompressed,
                            entryCount, reportedMaxRatio);
                    }
                    out.write(buffer, 0, read);
                }
                zis.closeEntry();
                byte[] data = out.toByteArray();
                if (data.length != central.uncompressedSize()) {
                    findings.add(ExpertPackageFinding.hard("ZIP_SIZE_MISMATCH", entry.getName(),
                        "实际解压大小与清单声明不一致"));
                    return new Inspection(Map.of(), findings, zipSha, totalUncompressed,
                        entryCount, reportedMaxRatio);
                }
                CRC32 crc = new CRC32();
                crc.update(data);
                if (central.crc() >= 0 && crc.getValue() != central.crc()) {
                    findings.add(ExpertPackageFinding.hard("ZIP_CRC_MISMATCH", entry.getName(),
                        "压缩包校验和不一致"));
                    return new Inspection(Map.of(), findings, zipSha, totalUncompressed,
                        entryCount, reportedMaxRatio);
                }
                if (looksLikeArchiveMagic(data)) {
                    findings.add(ExpertPackageFinding.hard("NESTED_ARCHIVE", entry.getName(),
                        "不允许嵌套压缩包"));
                    return new Inspection(Map.of(), findings, zipSha, totalUncompressed,
                        entryCount, reportedMaxRatio);
                }
                files.put(entry.getName(), data);
            }
        } catch (Exception e) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null, "压缩包读取失败或已损坏"));
            return new Inspection(Map.of(), findings, zipSha, totalUncompressed, entryCount,
                reportedMaxRatio);
        }
        if (files.size() != fileEntries.size()) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                "解压文件数与中央目录不一致"));
            return new Inspection(Map.of(), findings, zipSha, totalUncompressed, entryCount,
                reportedMaxRatio);
        }
        return new Inspection(files, findings, zipSha, totalUncompressed, entryCount,
            reportedMaxRatio);
    }

    /** 压缩比是否超过 100 上限（浮点比较，防整数除法把 100.99 截成 100 放行）。 */
    static boolean exceedsCompressionRatio(long uncompressed, long compressed) {
        return compressed > 0
            && (double) Math.max(0L, uncompressed) / (double) compressed > MAX_COMPRESSION_RATIO;
    }

    /** 单条目压缩比（补充工单 C2）：存储法恒 1.0，deflate 按声明大小计算，不做额外解压。 */
    private static double compressionRatioOf(CentralEntry entry) {
        if (entry.method() == 0) {
            return 1.0;
        }
        long uncompressed = Math.max(0L, entry.uncompressedSize());
        long compressed = Math.max(0L, entry.compressedSize());
        if (uncompressed == 0L) {
            return 1.0;
        }
        if (compressed == 0L) {
            return (double) uncompressed;
        }
        return (double) uncompressed / (double) compressed;
    }

    private static double roundOneDecimal(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static void checkMetadata(CentralEntry entry, List<ExpertPackageFinding> findings) {
        if ((entry.flags() & 0x1) != 0) {
            findings.add(ExpertPackageFinding.hard("ENCRYPTED_ENTRY", entry.name(),
                "不支持加密 ZIP 条目"));
        }
        if (entry.method() != 0 && entry.method() != 8) {
            findings.add(ExpertPackageFinding.hard("UNSUPPORTED_COMPRESSION", entry.name(),
                "仅支持 stored / deflate 压缩方式"));
        }
        long uncompressed = entry.uncompressedSize();
        long compressed = entry.compressedSize();
        if (uncompressed > MAX_TOTAL_UNCOMPRESSED) {
            findings.add(ExpertPackageFinding.hard("UNCOMPRESSED_TOO_LARGE", entry.name(),
                "单条目解压大小超过 64 MB 上限"));
        } else if (uncompressed > 0) {
            if (compressed <= 0) {
                findings.add(ExpertPackageFinding.hard("COMPRESSION_RATIO_LIMIT", entry.name(),
                    "压缩比超过 100 上限"));
            } else if (compressed <= 0
                || exceedsCompressionRatio(uncompressed, compressed)) {
                findings.add(ExpertPackageFinding.hard("COMPRESSION_RATIO_LIMIT", entry.name(),
                    "压缩比超过 100 上限"));
            }
        }
        long mode = (entry.externalAttr() >>> 16) & 0xFFFFL;
        long type = mode & UNIX_TYPE_MASK;
        if (type != 0 && type != UNIX_REGULAR && type != UNIX_DIR) {
            findings.add(ExpertPackageFinding.hard("LINK_OR_DEVICE_FILE", entry.name(),
                "符号链接 / 硬链接 / 设备文件等非普通文件拒收"));
        }
    }

    /** 校验并归一包内路径；非法返回 null 并写 finding。 */
    static String validateEntryPath(String rawName, List<ExpertPackageFinding> findings) {
        if (rawName == null || rawName.isEmpty()) {
            findings.add(ExpertPackageFinding.hard("INVALID_PATH", null, "压缩包存在空路径条目"));
            return null;
        }
        if (!rawName.equals(rawName.trim())) {
            findings.add(ExpertPackageFinding.hard("INVALID_PATH", rawName,
                "路径首尾不允许空白字符"));
            return null;
        }
        for (int i = 0; i < rawName.length(); i++) {
            char c = rawName.charAt(i);
            if (c == '\0' || Character.isISOControl(c)) {
                findings.add(ExpertPackageFinding.hard("INVALID_PATH", rawName,
                    "路径包含非法控制字符"));
                return null;
            }
        }
        if (rawName.indexOf('\\') >= 0) {
            findings.add(ExpertPackageFinding.hard("PATH_BACKSLASH", rawName,
                "路径不允许反斜杠（跨平台逃逸风险）"));
            return null;
        }
        if (rawName.startsWith("/") || rawName.matches("^[A-Za-z]:.*")) {
            findings.add(ExpertPackageFinding.hard("ABSOLUTE_PATH", rawName,
                "不允许绝对路径条目"));
            return null;
        }
        String trimmed = rawName.endsWith("/") ? rawName.substring(0, rawName.length() - 1) : rawName;
        String[] segments = trimmed.split("/", -1);
        for (String segment : segments) {
            if ("..".equals(segment)) {
                findings.add(ExpertPackageFinding.hard("PATH_TRAVERSAL", rawName,
                    "路径穿越（..）拒收"));
                return null;
            }
            if (segment.isEmpty() || ".".equals(segment)) {
                findings.add(ExpertPackageFinding.hard("INVALID_PATH", rawName,
                    "路径含空段或当前目录段"));
                return null;
            }
        }
        return trimmed;
    }

    private static boolean hasArchiveSuffix(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        for (String suffix : ARCHIVE_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeArchiveMagic(byte[] data) {
        if (data == null || data.length < 2) {
            return false;
        }
        if (data.length >= 4 && data[0] == 'P' && data[1] == 'K'
            && (data[2] == 3 || data[2] == 5 || data[2] == 7)
            && (data[3] == 4 || data[3] == 6 || data[3] == 8)) {
            return true;
        }
        if (data[0] == 0x1F && data[1] == (byte) 0x8B) {
            return true;
        }
        if (data.length >= 3 && data[0] == 'B' && data[1] == 'Z' && data[2] == 'h') {
            return true;
        }
        if (data.length >= 6 && data[0] == 0xFD && data[1] == '7' && data[2] == 'z'
            && data[3] == 'X' && data[4] == 'Z' && data[5] == 0) {
            return true;
        }
        if (data.length >= 6 && data[0] == '7' && data[1] == 'z' && data[2] == 0xBC
            && data[3] == (byte) 0xAF && data[4] == 0x27 && data[5] == 0x1C) {
            return true;
        }
        return data.length >= 4 && data[0] == 'R' && data[1] == 'a' && data[2] == 'r'
            && data[3] == '!';
    }

    private static List<CentralEntry> readCentralDirectory(byte[] zip, List<ExpertPackageFinding> findings) {
        int eocd = findEocd(zip);
        if (eocd < 0) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                "不是合法 ZIP 文件"));
            return null;
        }
        int diskNumber = u16(zip, eocd + 4);
        int cdDisk = u16(zip, eocd + 6);
        int entriesOnDisk = u16(zip, eocd + 8);
        int totalEntries = u16(zip, eocd + 10);
        long cdSize = u32(zip, eocd + 12);
        long cdOffset = u32(zip, eocd + 16);
        if (diskNumber != 0 || cdDisk != 0 || entriesOnDisk != totalEntries) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                "不支持分卷 ZIP"));
            return null;
        }
        if (totalEntries == 0xFFFF || cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                "不支持 ZIP64 或条目数异常"));
            return null;
        }
        if (cdOffset < 0 || cdSize < 0 || cdOffset + cdSize > zip.length) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                "ZIP 中央目录越界"));
            return null;
        }
        List<CentralEntry> entries = new ArrayList<>();
        long pos = cdOffset;
        for (int i = 0; i < totalEntries; i++) {
            if (pos + 46 > zip.length || u32(zip, (int) pos) != SIG_CENTRAL) {
                findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                    "ZIP 中央目录损坏"));
                return null;
            }
            int at = (int) pos;
            int versionMadeBy = u16(zip, at + 4);
            int flags = u16(zip, at + 8);
            int method = u16(zip, at + 10);
            long crc = u32(zip, at + 16);
            long compressed = u32(zip, at + 20);
            long uncompressed = u32(zip, at + 24);
            int nameLen = u16(zip, at + 28);
            int extraLen = u16(zip, at + 30);
            int commentLen = u16(zip, at + 32);
            long externalAttr = u32(zip, at + 38);
            if (at + 46 + nameLen + extraLen + commentLen > zip.length) {
                findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                    "ZIP 条目名越界"));
                return null;
            }
            String name = new String(zip, at + 46, nameLen, StandardCharsets.UTF_8);
            boolean directory = name.endsWith("/");
            entries.add(new CentralEntry(name, flags, method, crc, compressed, uncompressed,
                externalAttr, directory));
            pos += 46L + nameLen + extraLen + commentLen;
        }
        if (pos != cdOffset + cdSize) {
            findings.add(ExpertPackageFinding.hard("ZIP_INVALID", null,
                "ZIP 中央目录长度不一致"));
            return null;
        }
        return entries;
    }

    private static int findEocd(byte[] zip) {
        int min = Math.max(0, zip.length - 22 - 65535);
        for (int i = zip.length - 22; i >= min; i--) {
            if (u32(zip, i) == SIG_EOCD) {
                int commentLen = u16(zip, i + 20);
                if (i + 22 + commentLen == zip.length) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int u16(byte[] b, int off) {
        if (off < 0 || off + 2 > b.length) {
            return -1;
        }
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int off) {
        if (off < 0 || off + 4 > b.length) {
            return -1;
        }
        return (b[off] & 0xFFL) | ((b[off + 1] & 0xFFL) << 8)
            | ((b[off + 2] & 0xFFL) << 16) | ((b[off + 3] & 0xFFL) << 24);
    }

    private static boolean hasHard(List<ExpertPackageFinding> findings) {
        for (ExpertPackageFinding f : findings) {
            if (f.isHard()) {
                return true;
            }
        }
        return false;
    }

    static byte[] copyRange(byte[] source, int from, int to) {
        return Arrays.copyOfRange(source, from, to);
    }
}
