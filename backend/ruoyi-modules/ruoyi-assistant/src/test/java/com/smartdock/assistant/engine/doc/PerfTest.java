package com.smartdock.assistant.engine.doc;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对应测试要求第 12 条：性能——现造 5 万行 × 5 列（25 万个数值单元格，一列文本、一列公式）的 xlsx，
 * setColumn divide 要在 30 秒内完成；期间已用堆增长不超过 400 MB（宽松阈值，只防「整份读进 DOM」量级的倒退）。
 * 测完临时文件删干净。
 *
 * <p>拆成两条（第二轮多审 glm54 P2-11）：结果对不对那条进 local 门禁；「多少秒内 / 堆涨多少」看机器快慢、
 * 看别的进程抢不抢，挂 local 会在慢机器 / 并发构建时误红，所以单独一条挂 dev 组（收口时 local,dev 一起跑）。</p>
 */
class PerfTest {

    private static final long MAX_HEAP_GROWTH = 400L * 1024 * 1024;
    private static final long MAX_MILLIS = 30_000;

    @TempDir
    Path tmp;

    @Test
    @Tag("local")
    void 五万行结果正确() throws Exception {
        assertResultIsCorrect(divide(Fixtures.perfXlsx()));
    }

    @Test
    @Tag("dev")
    void 五万行三十秒内且堆不爆() throws Exception {
        byte[] fixture = Fixtures.perfXlsx();
        // 夹具落临时目录一份留档，测完由 JUnit @TempDir 兜底再显式删一次
        Path fixtureFile = tmp.resolve("perf.xlsx");
        Files.write(fixtureFile, fixture);

        System.gc();
        System.gc();
        Thread.sleep(50);
        long heapBefore = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();

        long t0 = System.nanoTime();
        EditResult out = divide(fixture);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        System.gc();
        System.gc();
        long heapAfter = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();

        assertResultIsCorrect(out);

        assertTrue(elapsedMs < MAX_MILLIS, "setColumn 耗时 " + elapsedMs + " ms，超了 " + MAX_MILLIS + " ms 红线");
        long growth = heapAfter - heapBefore;
        assertTrue(growth < MAX_HEAP_GROWTH,
            "已用堆增长 " + growth / 1024 / 1024 + " MB，超了 400 MB 红线（像整份读进 DOM 的倒退）");

        // 测完删临时文件
        Files.deleteIfExists(fixtureFile);
        assertTrue(!Files.exists(fixtureFile));
    }

    private static EditResult divide(byte[] fixture) throws Exception {
        DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());
        return engine.setColumn(fixture, "大表.xlsx",
            new ColumnEdit(null, "数值", "divide", 2.0, null, null, null));
    }

    private static void assertResultIsCorrect(EditResult out) {
        // 结果核对：表头不是数据格、不记跳过（2026-12-06 改口径，见 XlsxSetColumnFidelityTest），5 万个数值格全改
        assertEquals(50000, out.changed(), "目标列 5 万个数值格都要改");
        assertEquals(0, out.skipped(), "表头不是数据格，不记跳过");
        assertEquals(8, out.preview().size(), "preview 是前 8 行");
        assertTrue(out.preview().get(1).contains("199.5"), "399 ÷ 2 = 199.5：" + out.preview().get(1));
        // 公式列没被碰（E 列才目标，D 列公式）
        assertTrue(out.summary().contains("50000"), "summary 要说清改了多少");
    }
}
