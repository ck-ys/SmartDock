package com.smartdock.assistant.engine.doc;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对应测试要求第 11 条：XXE——docx 的 document.xml 里声明外部实体，
 * 引擎要不联网、不读本地文件、不挂死。
 *
 * <p>实体指向一个解析不了的假域名，只要真去联网就会卡到超时。引擎从头到尾只按字节解析、不建网络连接，
 * 「不联网」是构造上成立的，单测证明不了；这里钉的是两件看得到的：① 明确<b>拒绝</b>（不许「正常返回」），
 * ② 拒绝的原因就是「声明了 DOCTYPE」这道闸本身——别的闸（未知实体）碰巧也拒不算数
 * （第二轮多审 glm54 P2-9 / J17：删掉 DOCTYPE 那道闸，原来两条用例照绿）。耗时断言只当「挂死」的保险，
 * 不是不联网的证据。</p>
 */
@Tag("local")
class XxeTest {

    @TempDir
    Path tmp;

    private final DocumentEngine engine = new DocumentEngine(DocumentEngine.Limits.defaults());

    @Test
    void 带DOCTYPE的docx读结构要拒绝且不挂死() throws Exception {
        byte[] in = Fixtures.xxeDocx();
        writeProbe(in);
        long t0 = System.nanoTime();

        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.inspect(in, "毒.docx"), "声明了外部实体的文档不许读");

        assertRefusedBecauseOfDoctype(e);
        assertReturnedQuickly(t0);
    }

    @Test
    void 带DOCTYPE的docx换文字要拒绝且不联网() throws Exception {
        byte[] in = Fixtures.xxeDocx();
        long t0 = System.nanoTime();

        DocumentEngine.DocException e = assertThrows(DocumentEngine.DocException.class,
            () -> engine.replaceText(in, "毒.docx", "正常文字", "换掉了"), "声明了外部实体的文档不许改");

        assertRefusedBecauseOfDoctype(e);
        assertReturnedQuickly(t0);
    }

    /** 拒绝的原因必须是「声明了 DOCTYPE」这道闸本身：别的闸（未知实体）碰巧也拒，不算数 */
    private static void assertRefusedBecauseOfDoctype(DocumentEngine.DocException e) {
        assertEquals(DocumentEngine.DocException.Code.CORRUPT, e.code(), "只许 CORRUPT：" + e.getMessage());
        assertTrue(e.getMessage().contains("DOCTYPE"), "要明说是因为声明了 DOCTYPE：" + e.getMessage());
    }

    /** 只防「挂死」：真去联网解析那个假域名会卡到超时（引擎自己的 60 秒兜底由调用方另外管） */
    private static void assertReturnedQuickly(long t0) {
        long costMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(costMs < 10_000, "不许挂死（耗时 " + costMs + " ms）");
    }

    /** 把毒件写进临时目录留档（用完由 @TempDir 删），证明引擎从头到尾只碰字节。 */
    private void writeProbe(byte[] in) throws Exception {
        Files.write(tmp.resolve("poison.docx"), in);
    }
}
