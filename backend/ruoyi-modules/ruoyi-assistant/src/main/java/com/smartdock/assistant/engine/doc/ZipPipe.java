package com.smartdock.assistant.engine.doc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * OOXML 的 zip 容器通道：读入时做解压炸弹守卫（Q11）和「展开后的大小」上限，重写时只换指定条目、其余条目原样拷贝
 * （保留原来的压缩方法、时间、内容字节）——「保真铁律」的地基。
 * 全程内存流，不落临时文件。
 */
final class ZipPipe {

    /**
     * 「展开后」的上限：解压后全部部件加起来最多这么多。
     *
     * <p>为什么是 64 MB（2026-12-06 对着 2 GB 的堆实测定的，原来写的 200 MB 挡不住）：这个通道全程在内存里，
     * 改一份表要同时留着展开后的原件、改写中的副本、重新打包时再展开一遍。板上定的是「同时最多 3 个」，
     * 而线上后端整个进程只有 2 GB。实测（2 GB 堆、3 个任务同时改、另留 600 MB 当后端自己）：
     * 展开 82 MB 的表存活 1.3 GB、分配停顿 11 次共 0.45 秒；164 MB 时存活 1.8 GB、停顿 17 次、还有一个任务 OOM。
     * 定 64 MB 以后贴着上限复测：展开 62 MB 的表存活 1.0 GB（含留的 600 MB）、停顿 4 次共 0.11 秒、不 OOM；
     * 200 万格（展开 63 MB）的表存活 1.06 GB、零停顿。</p>
     *
     * <p>注意条目头里不一定带大小：边压边写的打包工具（Java / Python 的流式写法）把大小写在数据后面，
     * 这种条目只能展开到上限才发现超了（白展开约 64 MB、0.2 秒）；头里带大小的才用得上「不用展开就拒」的提前判。</p>
     */
    static final long MAX_UNCOMPRESSED_TOTAL = 64L * 1024 * 1024;
    /** 炸弹守卫：条目数上限。 */
    static final int MAX_ENTRIES = 20000;
    /** 炸弹守卫：单条目压缩比上限（解压后大小 / 压缩后大小）。 */
    static final int MAX_RATIO = 100;
    private static final String TOO_BIG_HINT = "。Excel / Word / PPT 都是压缩包，内容多的文件展开后会大很多，一次处理不了这么多。"
        + "请把文件拆小一点再处理（比如只留要处理的那几张表）";

    private ZipPipe() {
    }

    /** 条目编辑器：返回 null 表示这个条目一个字节都不动（原样拷贝）。 */
    interface EntryEditor {
        byte[] edit(String name, byte[] data) throws DocumentEngine.DocException;
    }

    /** 只读顺序扫一遍 zip（带守卫），条目交给访问者。 */
    interface EntryVisitor {
        void entry(String name, byte[] data) throws DocumentEngine.DocException;
    }

    /** 只读扫一遍：守卫照跑，不产生输出。 */
    static void scan(byte[] zipBytes, DocumentEngine.Deadline dl, EntryVisitor visitor)
            throws DocumentEngine.DocException {
        stream(zipBytes, dl, (name, data) -> {
            visitor.entry(name, data);
            return null;
        }, false, "zip 容器");
    }

    /** 顺序读入并守卫，同时写出新 zip：编辑器返回 null 的条目原样拷贝。 */
    static byte[] edit(byte[] zipBytes, DocumentEngine.Deadline dl, EntryEditor editor)
            throws DocumentEngine.DocException {
        return stream(zipBytes, dl, editor, true, "zip 容器");
    }

    /** 收集全部条目（顺序保留），供需要随机访问的工作簿级操作用。 */
    static Map<String, byte[]> collect(byte[] zipBytes, DocumentEngine.Deadline dl)
            throws DocumentEngine.DocException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        stream(zipBytes, dl, (name, data) -> {
            entries.put(name, data);
            return null;
        }, false, "zip 容器");
        return entries;
    }

    /**
     * 公共管线：逐条目解压、守卫、（可选）写出。写出时用 JDK 的 ZipOutputStream 重建容器：
     * 每个条目按原始压缩方法（STORED/DEFLATED）、原始时间、过滤掉 zip64 头后的 extra 写出，
     * 未被编辑的内容字节逐字节照抄——CRC 与解压内容因此和原文件完全一致。
     */
    private static byte[] stream(byte[] zipBytes, DocumentEngine.Deadline dl, EntryEditor editor,
                                 boolean produceOutput, String what) throws DocumentEngine.DocException {
        ByteArrayOutputStream outBuf = produceOutput ? new ByteArrayOutputStream(zipBytes.length + 1024) : null;
        ZipOutputStream zout = null;
        long totalUncompressed = 0;
        int count = 0;
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            if (produceOutput) {
                zout = new ZipOutputStream(outBuf);
            }
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                dl.checkpoint();
                if (++count > MAX_ENTRIES) {
                    throw tooLarge("zip 里的条目数超过 " + MAX_ENTRIES + "（疑似解压炸弹）");
                }
                // 头里声明的大小已经超线：不等它展开就拒（省掉白白展开到上限的那一下，3 个任务同时来时更是）
                long declared = e.getSize();
                if (declared > MAX_UNCOMPRESSED_TOTAL) {
                    throw tooLarge("这份文件「展开后」太大：单个部件超过 " + mb() + " MB" + TOO_BIG_HINT);
                }
                if (declared > 0 && totalUncompressed + declared > MAX_UNCOMPRESSED_TOTAL) {
                    throw tooLarge("这份文件「展开后」太大：全部部件加起来超过 " + mb() + " MB" + TOO_BIG_HINT);
                }
                byte[] data = readAll(zin, e);
                totalUncompressed += data.length;
                if (totalUncompressed > MAX_UNCOMPRESSED_TOTAL) {
                    throw tooLarge("这份文件「展开后」太大：全部部件加起来超过 " + mb() + " MB" + TOO_BIG_HINT);
                }
                long compressedSize = e.getCompressedSize();
                if (compressedSize > 0 && data.length / compressedSize > MAX_RATIO) {
                    throw tooLarge("zip 条目「" + e.getName() + "」的压缩比超过 " + MAX_RATIO
                        + " 倍（疑似解压炸弹）");
                }
                byte[] replaced = editor.edit(e.getName(), data);
                if (zout != null) {
                    writeEntry(zout, e, replaced == null ? data : replaced);
                }
            }
            if (count == 0) {
                throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                    what + "里一个条目都没有，文件可能已损坏");
            }
        } catch (IOException ioe) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                what + "读不出来，文件可能已损坏", ioe);
        }
        if (zout == null) {
            return null;
        }
        try {
            zout.finish();
            zout.close();
        } catch (IOException ioe) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                "zip 容器写不出来（内部错误）", ioe);
        }
        return outBuf.toByteArray();
    }

    /** 解出一个条目的全部内容（带单条目上限守卫）。 */
    private static byte[] readAll(ZipInputStream zin, ZipEntry e)
            throws IOException, DocumentEngine.DocException {
        long known = e.getSize();
        if (known >= 0 && known <= MAX_UNCOMPRESSED_TOTAL) {
            byte[] buf = new byte[(int) known];
            int off = 0;
            int n;
            while (off < buf.length && (n = zin.read(buf, off, buf.length - off)) != -1) {
                off += n;
            }
            if (off != buf.length) {
                throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                    "zip 条目「" + e.getName() + "」的内容比声明的大小短，文件可能已损坏");
            }
            return buf;
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream(8192);
        byte[] chunk = new byte[8192];
        int n;
        while ((n = zin.read(chunk)) != -1) {
            b.write(chunk, 0, n);
            if (b.size() > MAX_UNCOMPRESSED_TOTAL) {
                throw tooLarge("这份文件「展开后」太大：单个部件超过 " + mb() + " MB" + TOO_BIG_HINT);
            }
        }
        return b.toByteArray();
    }

    private static String mb() {
        return Long.toString(MAX_UNCOMPRESSED_TOTAL / 1024 / 1024);
    }

    /** 写一个条目：保压缩方法、保时间、保内容、保（去 zip64 后的）extra；STORED 需要显式给大小和 CRC。 */
    private static void writeEntry(ZipOutputStream zout, ZipEntry src, byte[] data)
            throws DocumentEngine.DocException {
        try {
            ZipEntry ne = new ZipEntry(src.getName());
            int method = src.getMethod();
            if (method != ZipEntry.STORED && method != ZipEntry.DEFLATED) {
                throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                    "zip 条目「" + src.getName() + "」用了本引擎不支持的压缩方法（" + method + "）");
            }
            ne.setMethod(method);
            long time = src.getTime();
            if (time > 0) {
                ne.setTime(time);
            }
            byte[] extra = filterZip64(src.getExtra());
            if (extra != null && extra.length > 0) {
                ne.setExtra(extra);
            }
            if (method == ZipEntry.STORED) {
                ne.setSize(data.length);
                CRC32 crc = new CRC32();
                crc.update(data);
                ne.setCrc(crc.getValue());
            }
            zout.putNextEntry(ne);
            zout.write(data);
            zout.closeEntry();
        } catch (IOException ioe) {
            throw new DocumentEngine.DocException(DocumentEngine.DocException.Code.CORRUPT,
                "zip 条目「" + src.getName() + "」写不出来（内部错误）", ioe);
        }
    }

    /** extra 块里 zip64 字段（id=0x0001）不能照抄（JDK 会按需自己写），其余原样保留。 */
    private static byte[] filterZip64(byte[] extra) {
        if (extra == null || extra.length < 4) {
            return extra;
        }
        ByteArrayOutputStream keep = new ByteArrayOutputStream(extra.length);
        int p = 0;
        while (p + 4 <= extra.length) {
            int id = (extra[p] & 0xFF) | ((extra[p + 1] & 0xFF) << 8);
            int size = (extra[p + 2] & 0xFF) | ((extra[p + 3] & 0xFF) << 8);
            if (p + 4 + size > extra.length) {
                return extra;
            }
            if (id != 0x0001) {
                keep.write(extra, p, size + 4);
            }
            p += size + 4;
        }
        return keep.toByteArray();
    }

    private static DocumentEngine.DocException tooLarge(String what) {
        return new DocumentEngine.DocException(DocumentEngine.DocException.Code.TOO_LARGE, what);
    }
}
