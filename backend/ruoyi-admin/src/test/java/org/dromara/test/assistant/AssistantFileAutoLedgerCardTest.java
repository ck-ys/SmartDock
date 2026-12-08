package org.dromara.test.assistant;

import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.engine.core.AssistantAutonomyHolder;
import com.smartdock.assistant.engine.core.AssistantEventEnricher;
import com.smartdock.assistant.engine.core.ProviderToolRegistry;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.service.WorkspaceFileService;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.strategy.AguiStreamContext;
import io.agentscope.core.agui.event.AguiEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 写文件总板 v1.2 Q7-1（2026-12-06）：第四档「自动改文件」的收尾卡「已自动执行 N 项操作」。
 *
 * <p>板上原文：「选了之后不弹卡，直接执行；对话里有一张『已自动执行 N 项操作』卡，每一项都能撤回。」
 * 第二轮多审（hy4fh P1-1）抓到这张卡在第四档永远出不来——它原来从「可撤清单」里取行，而可撤清单的
 * SQL 只认存记忆 / 建任务，写文件的行根本不在里面。所以这里的账本接口<b>按真实 SQL 查得出来的形状</b>
 * 答话（可撤清单里没有写文件的行），不再把生产环境不可能出现的返回值塞给它。</p>
 */
@Tag("local")
class AssistantFileAutoLedgerCardTest {

    private static final String THREAD = "t-fileauto-card";

    @AfterEach
    void clearLevel() {
        AssistantAutonomyHolder.set(THREAD, null);
    }

    private static AguiStreamContext ctx(String runId) {
        return new AguiStreamContext(THREAD, runId, AguiAdapterConfig.builder().build());
    }

    private static AssistantAction row(long id, String tool, String summary) {
        AssistantAction a = new AssistantAction();
        a.setId(id);
        a.setToolName(tool);
        a.setResultSummary(summary);
        return a;
    }

    /** 写文件落账的真实形状：正文后面带「（文件 路径#v版本号）」 */
    private static AssistantAction fileWrite(long id, String tool, String path, int version) {
        return row(id, tool, "已写入 " + path + "（第 " + version + " 版，旧内容已留底）（文件 " + path + "#v" + version + "）");
    }

    /**
     * 账本接口按真实查询的形状答话：{@code selectRevocableByRun} 的 SQL 带工具白名单
     * （只可能是存记忆 / 建任务），写文件的行只能从 {@code selectFileAutoByRun} 出来。
     */
    private static AssistantActionService serviceOverLedger(String runId, List<AssistantAction> revocable,
                                                            List<AssistantAction> fileWrites) {
        AssistantActionMapper ledger = mock(AssistantActionMapper.class, inv -> {
            if (inv.getArguments().length > 0 && runId.equals(inv.getArgument(0))) {
                switch (inv.getMethod().getName()) {
                    case "selectRevocableByRun" -> {
                        return new ArrayList<>(revocable);
                    }
                    case "selectFileAutoByRun" -> {
                        return new ArrayList<>(fileWrites);
                    }
                    default -> {
                        // 别的查询不关心
                    }
                }
            }
            return Answers.RETURNS_DEFAULTS.answer(inv);
        });
        return new AssistantActionService(ledger, mock(AssistantRunMapper.class),
            mock(AssistantMemoryService.class), mock(ProviderToolRegistry.class),
            mock(WorkspaceFileService.class));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> autoDoneItems(List<AguiEvent> out) {
        for (AguiEvent e : out) {
            if (e instanceof AguiEvent.Custom c && "auto_done".equals(c.name())) {
                Map<String, Object> value = (Map<String, Object>) c.value();
                return (List<Map<String, Object>>) value.get("items");
            }
        }
        return null;
    }

    private static AssistantEventEnricher enricher(AssistantActionService actionService) {
        // 参数顺序 = 字段顺序：gate / recorder / costLedger / planSignal / todoSignal / actionService / …
        return new AssistantEventEnricher(null, null, null, null, null, actionService, null, null, null, null, null);
    }

    private static List<AguiEvent> finishRun(AssistantActionService actionService, String runId) {
        return enricher(actionService).enrich(null,
            new ArrayList<>(List.of(new AguiEvent.RunFinished(THREAD, runId))), ctx(runId));
    }

    @Test
    void fileAutoCardListsFileWritesAndSaysHowEachOneIsUndone() {
        AssistantAutonomyHolder.set(THREAD, AssistantAutonomyHolder.FILE_AUTO);
        // a.md 原来就有（这次写成第 2 版、又改成第 3 版）；b.md 是这次新建的
        AssistantActionService service = serviceOverLedger("run-fa", List.of(), List.of(
            fileWrite(11L, "write_file", "a.md", 2),
            fileWrite(12L, "edit_file", "a.md", 3),
            fileWrite(13L, "write_file", "b.md", 1)));

        List<Map<String, Object>> items = autoDoneItems(finishRun(service, "run-fa"));

        assertTrue(items != null, "第四档要出「已自动执行」卡——可撤清单里没有写文件的行，不能从它取");
        assertEquals(3, items.size());
        assertEquals(List.of("write_file", "edit_file", "write_file"),
            items.stream().map(m -> m.get("toolName")).toList());
        assertEquals(List.of("none", "restore", "remove"),
            items.stream().map(m -> m.get("undo")).toList(),
            "同一文件只有最后一次改动能直接撤；新建的文件撤回=拿掉，覆盖的撤回=恢复上一版");
        assertEquals("", items.get(1).get("reason"), "能撤的不用解释");
        assertTrue(String.valueOf(items.get(0).get("reason")).contains("后面又被改过"),
            "不能直接撤的要说明原因");
        assertEquals("superseded", items.get(0).get("reasonCode"));
        assertEquals(List.of("a.md", "a.md", "b.md"), items.stream().map(m -> m.get("path")).toList(),
            "带上文件路径：撤回之后文件栏按它更新");
    }

    @Test
    void fileAutoCardIgnoresMemoryAndTaskRows() {
        AssistantAutonomyHolder.set(THREAD, AssistantAutonomyHolder.FILE_AUTO);
        // 这一轮除了写文件，还有确认过才执行的存记忆 / 建任务——它们不算「自动执行」
        AssistantActionService service = serviceOverLedger("run-mixed", List.of(
                row(1L, "save_memory", "已记住（记录 #501）"),
                row(2L, "create_task", "已建草稿（记录 #77）")),
            List.of(fileWrite(3L, "write_file", "a.md", 2)));

        List<Map<String, Object>> items = autoDoneItems(finishRun(service, "run-mixed"));

        assertTrue(items != null, "有写文件就要出卡");
        assertEquals(List.of("write_file"), items.stream().map(m -> m.get("toolName")).toList(),
            "催办 / 创建任务等在这一档仍然弹卡，不能算作「已自动执行」");
    }

    @Test
    void fileAutoRunWithoutFileWritesHasNoCard() {
        AssistantAutonomyHolder.set(THREAD, AssistantAutonomyHolder.FILE_AUTO);
        AssistantActionService service = serviceOverLedger("run-none", List.of(
                row(1L, "save_memory", "已记住（记录 #502）")), List.of());

        assertNull(autoDoneItems(finishRun(service, "run-none")), "这一轮没自动改文件，就不出这张卡");
    }

    @Test
    void theCardAsksTheLedgerForExactlyTheTwoFileTools() {
        // glm54 P2-5：取行时传给账本的「工具名单」原来没被钉住——替身对任何名单都照答，
        // 名单写错（多收 / 少收 / 写错名字）卡上的行就跟着错。这里把名单本身钉死。
        AssistantAutonomyHolder.set(THREAD, AssistantAutonomyHolder.FILE_AUTO);
        List<Object[]> queries = new ArrayList<>();
        AssistantActionMapper ledger = mock(AssistantActionMapper.class, inv -> {
            if ("selectFileAutoByRun".equals(inv.getMethod().getName())) {
                queries.add(inv.getArguments());
            }
            return Answers.RETURNS_DEFAULTS.answer(inv);
        });
        AssistantActionService service = new AssistantActionService(ledger, mock(AssistantRunMapper.class),
            mock(AssistantMemoryService.class), mock(ProviderToolRegistry.class), mock(WorkspaceFileService.class));

        finishRun(service, "run-tools");

        assertEquals(1, queries.size(), "取这一轮的行只查一次");
        assertEquals("run-tools", queries.get(0)[0], "按这一轮的 run 查");
        assertEquals(Set.of("write_file", "edit_file"), new HashSet<>((Collection<String>) queries.get(0)[1]),
            "传给账本的名单就是「写文件 / 改文件」两件");
        assertEquals(Set.of("write_file", "edit_file"), AssistantAutonomyHolder.fileAutoTools(),
            "第四档自动改文件的名单也还是这两件（以后加了别的工具，要连同上面那条断言一起有意识地改）");
    }

    @Test
    void fullAutoStillListsEverything() {
        AssistantAutonomyHolder.set(THREAD, AssistantAutonomyHolder.AUTO);
        AssistantActionService actionService = mock(AssistantActionService.class);
        when(actionService.listRevocableByRun("run-auto")).thenReturn(new ArrayList<>(List.of(
            row(1L, "save_memory", "已记住（记录 #1）"), row(2L, "create_task", "已建草稿（记录 #2）"))));

        assertEquals(2, autoDoneItems(finishRun(actionService, "run-auto")).size(), "全自动档口径不变：全部可撤行");
    }

    @Test
    void alwaysAskGetsNoAutoCard() {
        AssistantAutonomyHolder.set(THREAD, null); // 默认档
        AssistantActionService actionService = mock(AssistantActionService.class);
        when(actionService.listRevocableByRun("run-always")).thenReturn(new ArrayList<>(List.of(
            row(1L, "save_memory", "已记住（记录 #3）"))));

        assertTrue(autoDoneItems(finishRun(actionService, "run-always")) == null,
            "每次都问的档位不该出「已自动执行」卡");
    }
}
