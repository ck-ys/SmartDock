package org.dromara.test.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.core.AssistantReadLedger;
import com.smartdock.assistant.engine.core.AssistantToolGuard;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceReadTools;
import com.smartdock.assistant.engine.tools.WorkspaceWriteTools;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件总板 v1.2（2026-12-05，Q8-1 全按推荐）：改之前先读过 ＋ 带版本号。
 *
 * <p>板上原文：「先读过才能改：这一轮没读过这个文件，改文件的工具直接拒绝，让它先读。
 * 带版本号：读的时候记下文件的版本（改时间 ＋ 大小）；动手时版本对不上就不写，让它重新读一遍、重新出差异。」</p>
 *
 * <p>两道防线：①确认卡之前（{@link AssistantToolGuard}——没读过的调用根本不出卡，直接回一句让它先读）；
 * ②动手时（写工具在锁里再对一次版本——用户看着确认卡的那几秒里文件被别处改了，也写不进去）。</p>
 */
@Tag("local")
class ReadBeforeWriteGateTest {

    private static final String TH = "th-read-before-write";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path base;

    private WorkspaceStore store;
    private WorkspaceStore otherThreadStore;
    private AssistantToolGuard guard;
    private WorkspaceWriteTools write;
    private WorkspaceReadTools read;

    @BeforeEach
    void setUp() {
        AssistantReadLedger.clear(TH);
        AssistantReadLedger.clear("th-other");
        store = new WorkspaceStore(base, "000000", 7L, TH);
        otherThreadStore = new WorkspaceStore(base, "000000", 7L, "th-other");
        ToolIdentity identity = new ToolIdentity(7L, "000000", ToolIdentity.LEVEL_MEMBER, null);
        guard = new AssistantToolGuard((threadId, path) -> storeOf(threadId).stampOf(path));
        write = new WorkspaceWriteTools(identity, store, null, TH);
        read = new WorkspaceReadTools(store);
    }

    private WorkspaceStore storeOf(String threadId) {
        return TH.equals(threadId) ? store : otherThreadStore;
    }

    private static Map<String, Object> editCall(String path) {
        return Map.of("path", path, "old_text", "正文一", "new_text", "正文二");
    }

    private static Map<String, Object> writeCall(String path) {
        return Map.of("path", path, "content", "整份新内容\n");
    }

    private static JsonNode json(String out) throws Exception {
        return JSON.readTree(out);
    }

    // ------------------------------------------------------------ ① 没读过

    @Test
    void editingAFileThatWasNeverReadIsRefusedBeforeTheCard() throws Exception {
        store.write("a.md", "# 标题\n正文一\n");

        String reason = guard.denyReason(TH, "edit_file", editCall("a.md"));

        assertTrue(reason != null && reason.contains("read_file"), "要告诉它用 read_file 去读: " + reason);
        assertTrue(reason != null && reason.contains("a.md"), "话里要带上是哪个文件: " + reason);
        assertEquals("# 标题\n正文一\n", store.read("a.md", null).content(), "文件一个字都不能动");
    }

    @Test
    void overwritingAFileThatWasNeverReadIsRefusedBeforeTheCard() throws Exception {
        store.write("a.md", "旧内容\n");

        String reason = guard.denyReason(TH, "write_file", writeCall("a.md"));

        assertTrue(reason != null && reason.contains("read_file"), "覆盖已有文件同样要先读: " + reason);
        assertEquals("旧内容\n", store.read("a.md", null).content());
    }

    @Test
    void writingABrandNewFileNeedsNoRead() {
        assertNull(guard.denyReason(TH, "write_file", writeCall("brand-new.md")), "新建文件没有「读过」一说，不许拦");
    }

    /**
     * W3c（运行环境板裁定 10）：压缩包是二进制——纯文本的写 / 改在<b>出卡之前</b>就拒，原因是存储层那句原话。
     * 「新建一个 .zip」也一样拒：没有「用写文件工具新建压缩包」这回事；这里不拒的话，用户会先看到一张确认卡、
     * 点了才在动手那一步失败。同一条路上的文档、图片两段一并钉住——三段是一组，以前一段都没有测试盯着
     * （主审变异验红 2026-12-08：把压缩包那段删掉，当时全绿的 212 条里没有一条变红）。
     */
    @Test
    void binaryFilesAreRefusedBeforeTheCardNotAfterIt() {
        assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT, guard.denyReason(TH, "edit_file", editCall("打包.zip")),
            "改压缩包：出卡之前就拒");
        assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT, guard.denyReason(TH, "write_file", writeCall("新包.zip")),
            "新建压缩包：同样出卡之前就拒");
        assertEquals(WorkspacePaths.IMAGE_NOT_TEXT, guard.denyReason(TH, "write_file", writeCall("图.png")),
            "图片：二进制，同一条路");
        assertEquals(WorkspacePaths.DOCUMENT_NOT_TEXT, guard.denyReason(TH, "edit_file", editCall("合同.docx")),
            "文档：二进制，同一条路");
        assertNull(guard.denyReason(TH, "write_file", writeCall("脚本.py")), "脚本是纯文本：不归这三段管，照常往下走");
    }

    @Test
    void listingAndReadingNeverNeedARead() {
        assertNull(guard.denyReason(TH, "list_files", Map.of()));
        assertNull(guard.denyReason(TH, "read_file", Map.of("path", "a.md")));
    }

    // ------------------------------------------------------------ ② 读过之后

    @Test
    void afterReadingTheEditGoesThrough() throws Exception {
        store.write("a.md", "# 标题\n正文一\n");

        String out = read.readFile("a.md", null, null);
        assertTrue(out.contains("正文一"), "读到的要是正文: " + out);
        assertNull(guard.denyReason(TH, "edit_file", editCall("a.md")), "读过了就放行");

        JsonNode result = json(write.editFile("a.md", "正文一", "正文二"));
        assertTrue(result.get("ok").asBoolean(), "读过的文件能改: " + result);
        assertEquals("# 标题\n正文二\n", store.read("a.md", null).content());
    }

    @Test
    void aPartialReadAlsoCountsAsRead() throws Exception {
        store.write("a.md", "一\n二\n三\n四\n五\n");
        read.readFile("a.md", 0, 2);
        assertNull(guard.denyReason(TH, "edit_file", editCall("a.md")), "分段读也算读过（版本号兜底：内容变过照样拒）");
    }

    @Test
    void theAssistantsOwnWritesCountAsKnowingTheFile() throws Exception {
        assertTrue(json(write.writeFile("b.md", "正文一\n")).get("ok").asBoolean(), "新建不用读");
        JsonNode edited = json(write.editFile("b.md", "正文一", "正文二"));
        assertTrue(edited.get("ok").asBoolean(), "自己刚写的文件，接着改不用再读一遍: " + edited);
        assertTrue(json(write.editFile("b.md", "正文二", "正文三")).get("ok").asBoolean(), "连续改同理");
    }

    // ------------------------------------------------------------ ③ 版本号

    @Test
    void aFileChangedSomewhereElseAfterReadingIsRefused() throws Exception {
        store.write("a.md", "# 标题\n正文一\n");
        read.readFile("a.md", null, null);
        // 用户在右栏把文件恢复到旧版 / 别的窗口改了它：改时间和大小至少一样会变
        store.write("a.md", "# 标题\n被别人改过了\n");

        String reason = guard.denyReason(TH, "edit_file", editCall("a.md"));
        assertTrue(reason != null && reason.contains("被改过"), "要明说文件变过: " + reason);
        assertTrue(reason != null && reason.contains("重新读"), "要让它重新读一遍: " + reason);
        assertEquals("# 标题\n被别人改过了\n", store.read("a.md", null).content(), "外面的改动必须原样留着");
    }

    @Test
    void theWriteToolItselfAlsoRefusesWhenTheVersionMovedAfterTheCard() throws Exception {
        store.write("a.md", "# 标题\n正文一\n");
        read.readFile("a.md", null, null);
        // 确认卡出来之后、用户点确认之前，文件被别处改了：第二道防线在锁里再对一次
        store.write("a.md", "# 标题\n正文一\n又多了一行\n");

        JsonNode result = json(write.editFile("a.md", "正文一", "正文二"));
        assertFalse(result.get("ok").asBoolean(), "版本对不上不许写: " + result);
        assertEquals("DENIED", result.get("errorType").asText());
        assertTrue(result.get("message").asText().contains("被改过"), "要说清是文件变过: " + result);
        assertEquals("# 标题\n正文一\n又多了一行\n", store.read("a.md", null).content(), "没写成，内容原样");
    }

    @Test
    void aFileCreatedAfterTheCardIsNotOverwritten() throws Exception {
        // 波 A 第 19 件（09C）：确认卡出来时还没有这个文件，放行「新建」；点确认之前别人先建了同名文件。
        // 动手时第二道闸会重新查一次：文件已经在了、而这一轮没读过它 → 拒，不许把别人的新文件覆盖掉。
        assertNull(guard.denyReason(TH, "write_file", writeCall("a.md")), "新建文件在出卡前不该被拦");
        store.write("a.md", "别人先建的内容\n");

        JsonNode result = json(write.writeFile("a.md", "助手整份覆盖\n"));

        assertFalse(result.get("ok").asBoolean(), "不能覆盖别人刚建的文件: " + result);
        assertEquals("DENIED", result.get("errorType").asText());
        assertTrue(result.get("message").asText().contains("还没读过"), "要说清先读一遍: " + result);
        assertEquals("别人先建的内容\n", store.read("a.md", null).content(), "别人的内容原样留着");
    }

    @Test
    void sameSizeSameContentChangedBackAndForthIsCaughtByModifiedTime() throws Exception {
        store.write("a.md", "甲\n");
        read.readFile("a.md", null, null);
        // 两次改动大小一样：只能靠改时间认出来。Windows 上文件时间的粒度粗（一个时钟节拍），
        // 中间隔开一点，免得两次写落在同一个节拍里
        Thread.sleep(30);
        store.write("a.md", "乙\n");       // 大小一样、内容不一样
        Thread.sleep(30);
        store.write("a.md", "甲\n");       // 再改回去：内容和读的时候一样了
        AssistantReadLedger.Stamp seen = AssistantReadLedger.lastSeen(TH, "a.md");
        WorkspaceStore.FileStamp now = store.stampOf("a.md");
        assertTrue(seen != null && now != null);
        assertTrue(seen.modifiedAt() != now.modifiedAt(), "版本号里的改时间要能认出「改回去了」");
        assertTrue(guard.denyReason(TH, "edit_file", editCall("a.md")) != null, "内容改回去了也算变过（读的时候的那个版本已经不在了）");
    }

    /** 第二道防线长在存储层自己身上：不管是谁带着一版旧的版本号来写，存储层都不写 */
    @Test
    void theStoreItselfRefusesAWriteCarryingAnOldVersion() throws Exception {
        store.write("a.md", "正文一\n");
        WorkspaceStore.FileStamp seen = store.stampOf("a.md");
        store.write("a.md", "正文一\n别处又改了\n");

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> store.edit("a.md", "正文一", "正文二", seen));
        assertTrue(e.getMessage().contains("被改过"), e.getMessage());
        assertEquals(400, e.status(), "按「拒绝」回（400），不是系统错误");
        assertEquals("正文一\n别处又改了\n", store.read("a.md", null).content(), "别处的改动原样留着");

        WorkspaceFileException gone = assertThrows(WorkspaceFileException.class,
            () -> store.write("a.md", "整份覆盖\n", seen));
        assertTrue(gone.getMessage().contains("被改过"), gone.getMessage());
    }

    @Test
    void aFileThatDisappearedBeforeCommitIsNotResurrectedByAStaleWrite() throws Exception {
        store.write("a.md", "正文一\n");
        WorkspaceStore.FileStamp seen = store.stampOf("a.md");
        Files.delete(store.sessionDir().resolve("a.md"));

        WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
            () -> store.write("a.md", "整份覆盖\n", seen));
        assertTrue(e.getMessage().contains("已经不在了"), e.getMessage());
        assertFalse(Files.exists(store.sessionDir().resolve("a.md")), "带着旧版本号的写入不许把删掉的文件写回来");
    }

    /** 不带版本号（新建文件 / 网页端上传恢复 / 别的调用方）：照常写，不核 */
    @Test
    void writingWithoutAVersionIsNotChecked() throws Exception {
        store.write("a.md", "正文一\n");
        store.write("a.md", "别处改的\n");

        store.write("a.md", "网页端恢复\n");
        store.edit("a.md", "网页端", "用户");

        assertEquals("用户恢复\n", store.read("a.md", null).content());
    }

    // ------------------------------------------------------------ ④ 会话隔离 / 清理

    @Test
    void readingInOneConversationDoesNotUnlockAnother() throws Exception {
        store.write("a.md", "# 标题\n正文一\n");
        otherThreadStore.write("a.md", "# 标题\n正文一\n");
        read.readFile("a.md", null, null);

        String reason = guard.denyReason("th-other", "edit_file", editCall("a.md"));
        assertTrue(reason != null && reason.contains("read_file"), "别的会话没读过，照样拒: " + reason);
    }

    @Test
    void clearingTheConversationLedgerForcesAFreshRead() throws Exception {
        store.write("a.md", "# 标题\n正文一\n");
        read.readFile("a.md", null, null);
        AssistantReadLedger.clear(TH);
        assertTrue(guard.denyReason(TH, "edit_file", editCall("a.md")) != null, "账本清了就得重新读");
    }
}
