package org.dromara.test.assistant;

import com.smartdock.assistant.engine.workspace.WorkspaceContent;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件总板 v1.2（2026-12-05，Q1-2 / Q13-1）：文档进会话文件夹 ＋ 上传的原件只读。
 *
 * <p>板上原文：「纯文本附件（txt / csv / md）和 Office 文档（Excel / Word / PPT）都算。原件被标成只读：
 * 助手只读它、不改它。改完另存一个新文件，落在会话文件夹里。」</p>
 *
 * <p>要守的是：①文档字节进来多少、出去多少（逐字节不变）；②纯文本的写 / 改碰不了文档扩展名；
 * ③上传的原件对助手只读（写 / 改都拒；「恢复成这一版」是上传的人自己在网页上点的，不算助手——见
 * {@link #theOwnerCanPutAnOldUploadBackAndItStaysReadOnlyForTheAssistant()}），另起一个新名字不受影响；
 * ④标记要活得过重启；⑤路径规则、大小上限对文档一样生效。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class WorkspaceDocumentStoreTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-doc-store";

    /** 不是真的 xlsx，只要前四个字节是 zip 魔数就行——存储层不看内容 */
    private static final byte[] FAKE_XLSX = "PK\u0003\u0004fake-workbook-bytes-\u00ff\u00fe\u0000tail".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path base;

    private WorkspaceStore store;

    @BeforeEach
    void setUp() {
        store = new WorkspaceStore(base, TENANT, USER, THREAD);
    }

    private WorkspaceFile listed(String path) {
        for (WorkspaceFile f : store.list()) {
            if (f.path().equals(path)) {
                return f;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ ① 文档进出

    @Test
    void documentBytesRoundTripUnchanged() {
        WorkspaceFile f = store.writeBytes("报表.xlsx", FAKE_XLSX, true);

        assertEquals("报表.xlsx", f.path());
        assertEquals("xlsx", f.ext());
        assertEquals(FAKE_XLSX.length, f.bytes());
        assertEquals(0, f.lines(), "文档不数行数");
        assertArrayEquals(FAKE_XLSX, store.rawBytes("报表.xlsx", null), "下载到的和上传的逐字节一致");

        WorkspaceFile row = listed("报表.xlsx");
        assertTrue(row != null, "文档要出现在文件清单里");
        assertEquals(FAKE_XLSX.length, row.bytes());
        assertEquals(0, row.lines());
    }

    @Test
    void everyDocumentTypeIsAccepted() {
        for (String ext : new String[] {"xlsx", "docx", "pptx", "pdf"}) {
            store.writeBytes("a." + ext, FAKE_XLSX, true);
            assertArrayEquals(FAKE_XLSX, store.rawBytes("a." + ext, null), "." + ext);
        }
        assertEquals(4, store.list().size());
    }

    @Test
    void savingUnderAnExistingNameRefusesInsteadOfOverwriting() {
        store.writeBytes("费用.xlsx", FAKE_XLSX, true);
        byte[] other = "PK\u0003\u0004另一份".getBytes(StandardCharsets.UTF_8);

        // 文档工具箱「另存」走这条：名字已经有人用就拒，绝不覆盖（上传走 writeBytes，不受这条限制）
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> store.createBytes("费用.xlsx", other));
        assertEquals(400, e.status());
        assertTrue(e.getMessage().contains("同名"), e.getMessage());
        assertArrayEquals(FAKE_XLSX, store.rawBytes("费用.xlsx", null), "已有的那份原样留着");
        assertEquals(1, store.versions("费用.xlsx").size(), "没写就不留底");

        // 大小写不敏感的盘（Windows）上「费用.XLSX」就是同一个文件：一样拒
        if (Files.exists(store.sessionDir().resolve("费用.XLSX"))) {
            assertThrows(WorkspaceFileException.class, () -> store.createBytes("费用.XLSX", other),
                "换个大小写也不能把已有文件盖掉");
        }

        // 名字没人用：正常落盘，而且不算上传的原件
        WorkspaceFile fresh = store.createBytes("费用-副本.xlsx", other);
        assertFalse(fresh.original(), "另存出来的不是原件");
        assertEquals("费用-副本.xlsx", fresh.path());
        assertArrayEquals(other, store.rawBytes("费用-副本.xlsx", null));
        assertEquals("费用.xlsx", listed("费用.xlsx").path(), "原件没被顶掉");
    }

    // ------------------------------------------------------------ ② 纯文本写工具碰不了文档

    @Test
    void textWritesRefuseDocumentExtensions() throws Exception {
        WorkspaceFileException w = assertThrows(WorkspaceFileException.class, () -> store.write("a.xlsx", "当文本写"));
        assertTrue(w.getMessage().contains("文档"), w.getMessage());
        assertTrue(w.getMessage().contains("doc_toolbox"), "要指路到文档工具箱: " + w.getMessage());

        store.writeBytes("b.docx", FAKE_XLSX, true);
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.edit("b.docx", "a", "b"));
        assertTrue(e.getMessage().contains("文档"), e.getMessage());

        // 白名单外的类型照旧拒（防线 ⑤ 不变）
        assertEquals(400, assertThrows(WorkspaceFileException.class, () -> store.writeBytes("x.exe", FAKE_XLSX, true)).status());
        assertEquals(400, assertThrows(WorkspaceFileException.class, () -> store.writeBytes("x.html", FAKE_XLSX, true)).status());
        assertEquals(400, assertThrows(WorkspaceFileException.class, () -> store.writeBytes("x.doc", FAKE_XLSX, true)).status(),
            "老版二进制 .doc 不在四种之内");
    }

    @Test
    void aDocumentCannotBeReadAsText() {
        store.writeBytes("报表.xlsx", FAKE_XLSX, true);

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.read("报表.xlsx", null));
        assertTrue(e.getMessage().contains("文档"), "文档不能当文本读（预览走下载）: " + e.getMessage());
    }

    // ------------------------------------------------------------ ③ 上传的原件只读

    @Test
    void uploadedOriginalsAreReadOnlyForWrites() throws Exception {
        byte[] body = "内容一\n".getBytes(StandardCharsets.UTF_8);
        store.writeBytes("原稿.md", body, true);

        for (Runnable attempt : List.<Runnable>of(
            () -> store.write("原稿.md", "改过了\n"),
            () -> store.edit("原稿.md", "内容一", "内容二"))) {
            WorkspaceFileException e = assertThrows(WorkspaceFileException.class, attempt::run);
            assertEquals(400, e.status());
            assertTrue(e.getMessage().contains("原件") && e.getMessage().contains("只读"), e.getMessage());
        }
        assertArrayEquals(body, store.rawBytes("原稿.md", null), "原件一个字节都不能动");

        // 另起一个新名字不受影响（「改完另存」走的正是这条路）
        WorkspaceFile saved = store.write("原稿-改过.md", "改过了\n");
        assertFalse(saved.original(), "另存出来的不是原件");
        assertEquals("改过了\n", store.read("原稿-改过.md", null).content());

        // 用户自己重新上传同名原件不受限（「只读」管的是助手，不是上传的人）——旧内容照常留底
        store.writeBytes("原稿.md", "重新上传\n".getBytes(StandardCharsets.UTF_8), true);
        assertEquals("重新上传\n", new String(store.rawBytes("原稿.md", null), StandardCharsets.UTF_8));
        assertEquals(2, store.versions("原稿.md").size(), "上一次上传的那份在留底里");
        assertThrows(WorkspaceFileException.class, () -> store.edit("原稿.md", "重新上传", "助手想改"),
            "重新上传之后对助手还是只读");
    }

    @Test
    void theOwnerCanPutAnOldUploadBackAndItStaysReadOnlyForTheAssistant() throws Exception {
        byte[] first = "第一次上传\n".getBytes(StandardCharsets.UTF_8);
        store.writeBytes("原稿.md", first, true);
        store.writeBytes("原稿.md", "第二次上传\n".getBytes(StandardCharsets.UTF_8), true);

        // 「恢复成这一版」是上传的人自己在网页上点的（只有网页接口走这条路，助手没有这件工具）：
        // 板上「原件只读」管的是助手，不是上传的人——所以不受限
        WorkspaceFile back = store.restore("原稿.md", 1);

        assertArrayEquals(first, store.rawBytes("原稿.md", null), "回到第一次上传的那一份");
        assertEquals(first.length, back.bytes());
        assertEquals(3, store.versions("原稿.md").size(), "恢复之前的那一份照常留底");
        assertTrue(listed("原稿.md").original(), "恢复之后它还是原件");
        assertThrows(WorkspaceFileException.class, () -> store.edit("原稿.md", "第一次", "助手想改"),
            "对助手仍然只读");
    }

    @Test
    void restoringADocumentVersionIsByteExact() {
        byte[] v1 = "PK\u0003\u0004第一版".getBytes(StandardCharsets.UTF_8);
        byte[] v2 = "PK\u0003\u0004第二版".getBytes(StandardCharsets.UTF_8);
        store.writeBytes("报表.xlsx", v1, true);
        store.writeBytes("报表.xlsx", v2, true);

        // 文档的历史版本也要能恢复，而且必须按字节来——当成文字转一圈会把文件弄坏
        store.restore("报表.xlsx", 1);

        assertArrayEquals(v1, store.rawBytes("报表.xlsx", null), "恢复出来的和第一版逐字节一致");
        assertEquals(3, store.versions("报表.xlsx").size());
    }

    @Test
    void theReadOnlyMarkSurvivesARestart() throws Exception {
        store.writeBytes("原稿.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8), true);

        // 新建一个 store ＝ 进程重启之后再来看这个会话文件夹
        WorkspaceStore afterRestart = new WorkspaceStore(base, TENANT, USER, THREAD);
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> afterRestart.write("原稿.csv", "x\n"));
        assertTrue(e.getMessage().contains("只读"), e.getMessage());
        assertTrue(afterRestart.list().get(0).original(), "清单里仍标着原件");
    }

    @Test
    void theListSaysWhichFilesAreOriginals() {
        store.writeBytes("原稿.md", "x\n".getBytes(StandardCharsets.UTF_8), true);
        store.write("助手写的.md", "y\n");

        assertTrue(listed("原稿.md").original());
        assertFalse(listed("助手写的.md").original());
        assertEquals(2, store.list().size(), "标记文件自己不算会话文件");
    }

    @Test
    void theMarkFileItselfIsNotAFileTheAssistantCanTouch() throws Exception {
        store.writeBytes("原稿.md", "x\n".getBytes(StandardCharsets.UTF_8), true);

        // 会话文件夹里多出来的那个隐藏文件：读接口按白名单外的名字拒
        Path marker = store.sessionDir().resolve(".originals");
        assertTrue(Files.exists(marker), "标记落在会话文件夹里（跟会话一起清理）");
        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.read(".originals", null));
        assertEquals(400, e.status());
    }

    // ------------------------------------------------------------ ⑤ 路径与上限照旧

    @Test
    void documentPathsFollowTheSameRules() {
        for (String bad : new String[] {"../x.xlsx", "/x.xlsx", "C:/x.xlsx", "a/b/c/d/x.xlsx", "large_tool_results/x.xlsx",
            "x", "x.", ".x.xlsx", "CON.xlsx"}) {
            WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
                () -> store.writeBytes(bad, FAKE_XLSX, true), "path=" + bad);
            assertEquals(400, e.status(), "path=" + bad);
        }
        store.writeBytes("子目录/报表.xlsx", FAKE_XLSX, true);
        assertTrue(listed("子目录/报表.xlsx") != null, "三层以内的子目录可以");
    }

    @Test
    void anOversizedUploadIsRefusedUpFront() {
        byte[] tooBig = new byte[10 * 1024 * 1024 + 1];

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class, () -> store.writeBytes("大表.xlsx", tooBig, true));
        assertEquals(400, e.status());
        assertTrue(e.getMessage().contains("最多 10 MB"), "要明说上限是多少: " + e.getMessage());
        assertTrue(store.list().isEmpty(), "拒了就不落盘");
    }

    @Test
    void contentOfATextUploadIsReadable() {
        store.writeBytes("笔记.txt", "第一行\n第二行\n".getBytes(StandardCharsets.UTF_8), true);

        WorkspaceContent c = store.read("笔记.txt", null);
        assertEquals("第一行\n第二行\n", c.content());
        assertEquals(2, c.lines());
        assertTrue(c.original(), "读出来也带着「原件」标记");
    }
}
