package org.dromara.test.assistant;

import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.core.ProviderToolRegistry;
import com.smartdock.assistant.engine.workspace.WorkspaceFile;
import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.service.WorkspaceFileService;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 写文件总板 v1.2 Q7-1（2026-12-06，第二轮多审 hy4fh P1-1 回修）：第四档「自动改文件」的逐项撤回。
 *
 * <p>板上原文「对话里有一张『已自动执行 N 项操作』卡，每一项都能撤回」。这里把链路的后半截钉住：
 * 账本行尾段「（文件 路径#vN）」→ 找到文件和版本 → 会话文件夹里把文件退回去 → 账本标「已撤回」。
 * 账本与记忆用假件，<b>文件那半截是真的</b>（临时目录），所以「撤回后文件到底变成什么样」看的是盘上的结果，
 * 不是看某个假件被调用过。</p>
 */
@Tag("local")
class AssistantActionFileUndoTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String THREAD = "th-file-undo";

    private final AssistantActionMapper ledger = mock(AssistantActionMapper.class);
    private final AssistantMemoryService memory = mock(AssistantMemoryService.class);
    private WorkspaceFileService files;
    /** 往会话文件夹里放文件用的（与被测服务同一个根目录） */
    private WorkspaceStore seed;
    private Path base;

    @BeforeEach
    void setUp(@TempDir Path dir) {
        base = dir;
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(USER);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(own);
        files = new WorkspaceFileService(conversations, base);
        seed = new WorkspaceStore(base, TENANT, USER, THREAD);
    }

    private AssistantActionService service() {
        return new AssistantActionService(ledger, mock(AssistantRunMapper.class), memory,
            mock(ProviderToolRegistry.class), files);
    }

    private static AssistantAction fileRow(long id, String tool, String summary, Long userId) {
        AssistantAction a = new AssistantAction();
        a.setId(id);
        a.setTenantId(TENANT);
        a.setUserId(userId);
        a.setThreadId(THREAD);
        a.setToolName(tool);
        a.setStatus(AssistantActionService.STATUS_DONE);
        a.setResultSummary(summary);
        return a;
    }

    /** 写文件落账的真实形状（WorkspaceWriteTools.finish 拼的） */
    private static String writeSummary(String path, int version) {
        return "已写入 " + path + "（第 " + version + " 版，旧内容已留底）（文件 " + path + "#v" + version + "）";
    }

    @Test
    void tailIsReadBackAsFileAndVersion() {
        assertEquals(new AssistantActionService.FileRef("notes/a.md", 3),
            AssistantActionService.parseFileRef(writeSummary("notes/a.md", 3)));
        assertEquals(new AssistantActionService.FileRef("v2.md", 12),
            AssistantActionService.parseFileRef(writeSummary("v2.md", 12)), "路径里带 v 和数字也不读错");
        assertNull(AssistantActionService.parseFileRef("已记住一件事（记录 #501）"), "存记忆的尾段不是文件");
        assertNull(AssistantActionService.parseFileRef("已写入 a.md"), "没有尾段不猜");
        assertNull(AssistantActionService.parseFileRef("（文件 a.md#v0）"), "版本号得是正数");
        assertNull(AssistantActionService.parseFileRef(null));
    }

    @Test
    void onlyTheLastChangeOfAFileIsDirectlyUndoable() {
        List<AssistantAction> rows = List.of(
            fileRow(11L, "write_file", writeSummary("a.md", 2), USER),
            fileRow(12L, "edit_file", "已改好 a.md（第 3 版，替换 1 处）（文件 a.md#v3）", USER),
            fileRow(13L, "write_file", writeSummary("b.md", 1), USER),
            fileRow(14L, "write_file", "已写入 c.md", USER));

        Map<Long, AssistantActionService.FileUndo> plan = AssistantActionService.fileUndoPlan(rows);

        assertEquals("none", plan.get(11L).kind(), "a.md 后面又改过一次：最早那次不能单独撤");
        assertEquals("superseded", plan.get(11L).code(), "给界面认的情况代号");
        assertTrue(plan.get(11L).reason().contains("后面又被改过"), "要说明为什么撤不了、去哪撤");
        assertEquals("restore", plan.get(12L).kind(), "a.md 最后那次是覆盖：恢复上一版");
        assertEquals("remove", plan.get(13L).kind(), "b.md 是新建的：拿掉");
        assertEquals("none", plan.get(14L).kind(), "没记下文件的撤不了");
        assertEquals("no-file", plan.get(14L).code());
        assertEquals("", plan.get(13L).reason());
    }

    @Test
    void revokingAnOverwritePutsThePreviousContentBack() {
        seed.write("a.md", "改之前\n");
        seed.write("a.md", "自动改完\n");
        when(ledger.selectById(5L)).thenReturn(fileRow(5L, "write_file", writeSummary("a.md", 2), USER));

        String message = service().revoke(TENANT, USER, 5L);

        assertTrue(message.startsWith("已撤回") && message.contains("a.md") && message.contains("第 1 版"),
            "回给人看的一句话要说清撤了哪个文件、退回到第几版：" + message);
        assertEquals("改之前\n", seed.read("a.md", null).content(), "文件退回这次写入之前的样子");
        assertEquals(3, seed.read("a.md", null).version(), "退回是一次新写入：版本号照常往前走、留底照常留着");
        assertEquals("自动改完\n", seed.read("a.md", 2).content(), "被撤掉的那一版还查得到，撤错了能再恢复");
        verify(ledger).markRevoked(5L, USER);
    }

    @Test
    void revokingANewFileTakesItOutOfTheFolder() {
        seed.write("notes.md", "新建的\n");
        when(ledger.selectById(6L)).thenReturn(fileRow(6L, "write_file", writeSummary("notes.md", 1), USER));

        service().revoke(TENANT, USER, 6L);

        assertFalse(Files.exists(seed.sessionDir().resolve("notes.md")), "这次新建的文件拿掉了");
        assertEquals(404, assertThrows(WorkspaceFileException.class, () -> seed.read("notes.md", null)).status());
        assertTrue(seed.list().stream().noneMatch(f -> f.path().equals("notes.md")), "清单里也不再列它");
        WorkspaceFile again = seed.write("notes.md", "后来又建了一份\n");
        assertEquals(2, again.version(), "之后同名文件再建出来，接着版本号往下数");
        assertEquals("新建的\n", seed.read("notes.md", 1).content(), "拿掉的那份留在第 1 版，不至于凭空消失");
        verify(ledger).markRevoked(6L, USER);
    }

    @Test
    void aFileChangedAfterwardsIsLeftAloneAndTheRowStaysDone() {
        seed.write("a.md", "一\n");
        seed.write("a.md", "二\n");
        seed.write("a.md", "三\n");
        when(ledger.selectById(7L)).thenReturn(fileRow(7L, "edit_file", writeSummary("a.md", 2), USER));

        ServiceException e = assertThrows(ServiceException.class, () -> service().revoke(TENANT, USER, 7L));

        assertTrue(e.getMessage().contains("又被改过"),
            "单独撤中间那次会把后面的改动一起丢，所以不撤，并说清楚原因：" + e.getMessage());
        assertEquals("三\n", seed.read("a.md", null).content(), "文件没动");
        verify(ledger, never()).markRevoked(anyLong(), anyLong());
    }

    @Test
    void aFileThatIsAlreadyGoneIsNotUndone() throws Exception {
        seed.write("a.md", "一\n");
        seed.write("a.md", "二\n");
        Files.delete(seed.sessionDir().resolve("a.md"));
        when(ledger.selectById(8L)).thenReturn(fileRow(8L, "write_file", writeSummary("a.md", 2), USER));

        ServiceException e = assertThrows(ServiceException.class, () -> service().revoke(TENANT, USER, 8L));

        assertEquals(404, e.getCode(), "文件不在了：回 404 的人话，不是「发生未知异常」");
        verify(ledger, never()).markRevoked(anyLong(), anyLong());
    }

    @Test
    void somebodyElsesConversationIsRefusedBeforeAnyFileIsTouched() {
        seed.write("a.md", "一\n");
        when(ledger.selectById(12L)).thenReturn(fileRow(12L, "write_file", writeSummary("a.md", 2), USER));
        AssistantConversationMapper conversations = mock(AssistantConversationMapper.class);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(null); // 这个会话不是「我」的
        AssistantActionService stranger = new AssistantActionService(ledger, mock(AssistantRunMapper.class), memory,
            mock(ProviderToolRegistry.class), new WorkspaceFileService(conversations, base));

        ServiceException e = assertThrows(ServiceException.class, () -> stranger.revoke(TENANT, USER, 12L));

        assertEquals(404, e.getCode());
        assertEquals("一\n", seed.read("a.md", null).content());
        verify(ledger, never()).markRevoked(anyLong(), anyLong());
    }

    @Test
    void aRowWithoutTheFileTailHasNothingToUndo() {
        seed.write("a.md", "一\n");
        when(ledger.selectById(9L)).thenReturn(fileRow(9L, "write_file", "已写入 a.md", USER));

        ServiceException e = assertThrows(ServiceException.class, () -> service().revoke(TENANT, USER, 9L));

        assertEquals("该操作没有可撤回的业务对象", e.getMessage());
        verify(ledger, never()).markRevoked(anyLong(), anyLong());
    }

    @Test
    void somebodyElsesRowIsRefusedBeforeAnyFileIsTouched() {
        seed.write("a.md", "一\n");
        seed.write("a.md", "二\n");
        when(ledger.selectById(10L)).thenReturn(fileRow(10L, "write_file", writeSummary("a.md", 2), 2L));

        ServiceException e = assertThrows(ServiceException.class, () -> service().revoke(TENANT, USER, 10L));

        assertEquals(403, e.getCode());
        assertEquals("二\n", seed.read("a.md", null).content());
        verify(ledger, never()).markRevoked(anyLong(), anyLong());
    }

    @Test
    void undoingTheLaterChangeDoesNotMakeTheEarlierOneDirectlyUndoable() {
        // glm54 P2-6 证伪：同一文件一轮里改两次，先撤后面那次，前面那次在卡上仍写着「后面又被改过」——
        // 这是对的，不是卡没刷新。撤回本身是一次新写入（版本号往前走），前面那次产出的那一版再也回不到
        // 「当前版」，单独撤它照样被拒；想退到最前面，去文件栏的「历史版本」里挑。
        seed.write("a.md", "最初\n");        // 第 1 版
        seed.write("a.md", "第一次改\n");    // 第 2 版 ← 行 20
        seed.write("a.md", "第二次改\n");    // 第 3 版 ← 行 21
        when(ledger.selectById(21L)).thenReturn(fileRow(21L, "edit_file", writeSummary("a.md", 3), USER));
        when(ledger.selectById(20L)).thenReturn(fileRow(20L, "write_file", writeSummary("a.md", 2), USER));

        service().revoke(TENANT, USER, 21L); // 先撤后面那次

        assertEquals("第一次改\n", seed.read("a.md", null).content(), "内容回到第一次改完的样子");
        assertEquals(4, seed.read("a.md", null).version(), "但撤回是一次新写入：现在是第 4 版，不是「回到第 2 版」");
        ServiceException e = assertThrows(ServiceException.class, () -> service().revoke(TENANT, USER, 20L));
        assertTrue(e.getMessage().contains("又被改过") && e.getMessage().contains("第 4 版"),
            "再撤前面那次：被拒，并说清文件现在是第几版：" + e.getMessage());
        assertEquals("第一次改\n", seed.read("a.md", null).content(), "文件没动");
        verify(ledger).markRevoked(21L, USER);
        verify(ledger, never()).markRevoked(eq(20L), anyLong());
    }

    @Test
    void memoryRevokesStillGoTheirOwnWay() {
        seed.write("a.md", "一\n");
        when(ledger.selectById(11L)).thenReturn(fileRow(11L, "save_memory", "已记住（记录 #501）", USER));
        when(memory.remove(TENANT, USER, 501L)).thenReturn(true);

        service().revoke(TENANT, USER, 11L);

        verify(memory).remove(TENANT, USER, 501L);
        verify(ledger).markRevoked(11L, USER);
        assertEquals("一\n", seed.read("a.md", null).content(), "存记忆的撤回不碰文件");
        assertFalse(AssistantActionService.canRevoke("DONE", 1L, "write_file"),
            "存记忆 / 建任务那条老路不变：写文件不走它");
    }

    /**
     * Q1-1·14（2026-12-10）：先落「待撤回」，再动磁盘；当场失败退回 DONE。
     * 原来整套包事务，盘上恢复退不回去；现在断在中间也有据可查（巡检补做）。
     */
    @Test
    void revokeMarksPendingBeforeTouchingTheDiskAndRollsBackOnFailure() {
        AssistantAction row = fileRow(30L, "write_file", writeSummary("a.md", 2), USER);
        when(ledger.selectById(30L)).thenReturn(row);
        WorkspaceFileService failing = mock(WorkspaceFileService.class);
        when(failing.undoAutoWrite(TENANT, USER, THREAD, "a.md", 2))
            .thenThrow(new WorkspaceFileException(500, "撤回失败：盘上读写不了，请稍后再试"));
        AssistantActionService svc = new AssistantActionService(ledger, mock(AssistantRunMapper.class), memory,
            mock(ProviderToolRegistry.class), failing);

        assertThrows(ServiceException.class, () -> svc.revoke(TENANT, USER, 30L));

        org.mockito.InOrder in = org.mockito.Mockito.inOrder(ledger, failing);
        in.verify(ledger).markRevoking(30L, USER);
        in.verify(failing).undoAutoWrite(TENANT, USER, THREAD, "a.md", 2);
        verify(ledger).markRevokeBack(30L);
        verify(ledger, never()).markRevoked(anyLong(), anyLong());
    }

    /**
     * Q1-1·14：进程在「盘已改、账未改」的中间被杀——巡检看到 REVOKING，补做成功并落 REVOKED。
     * 撤回本身是一次新写入，补做必须幂等：版本号不能再往前走一版。
     */
    @Test
    void sweeperRedoesRevokeLeftPendingAfterACrash() {
        seed.write("a.md", "一\n");
        seed.write("a.md", "二\n");
        seed.undoWrite("a.md", 2); // 模拟崩在「盘已恢复、账本还没改成已撤回」
        AssistantAction pending = fileRow(31L, "write_file", writeSummary("a.md", 2), USER);
        pending.setStatus(AssistantActionService.STATUS_REVOKING);
        when(ledger.selectRevoking(20)).thenReturn(List.of(pending));

        service().sweepPendingRevokes();

        verify(ledger).markRevoked(31L, USER);
        verify(ledger, never()).markRevokeFailed(anyLong(), org.mockito.ArgumentMatchers.anyString());
        assertEquals("一\n", seed.read("a.md", null).content(), "文件回到改之前的样子");
        assertEquals(3, seed.read("a.md", null).version(), "补做没有重复写一版");
    }
}
