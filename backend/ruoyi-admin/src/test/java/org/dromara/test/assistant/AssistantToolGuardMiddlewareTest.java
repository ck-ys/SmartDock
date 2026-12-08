package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantPlanGateMiddleware;
import com.smartdock.assistant.engine.core.AssistantPlanSignal;
import com.smartdock.assistant.engine.core.AssistantReadLedger;
import com.smartdock.assistant.engine.core.AssistantToolGuard;
import com.smartdock.assistant.engine.core.AssistantToolGuardMiddleware;
import com.smartdock.assistant.engine.tools.WorkspaceReadTools;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件总板 v1.2（2026-12-05，Q8-1）：「没读过不许改」这道闸接在工具调用链上的样子。
 *
 * <p>板上原文：「没读过 → 拒绝并让它先读」。要守的是四件事：①拒绝发生在<b>确认卡之前</b>（被拒的调用
 * 不往里传，根本轮不到出卡）；②原因写给模型（DENIED 结果进上下文，它照话去读）；③用户看得见
 * （{@code tool_denied} 回执，前端把步骤标「已拒绝」）；④动作账本记一笔（FAILED，摘录=原因）。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class AssistantToolGuardMiddlewareTest {

    private static final String TH = "th-tool-guard-mw";

    @TempDir
    Path base;

    private WorkspaceStore store;
    private AssistantPlanSignal signal;
    private final List<String> ledgerRows = new ArrayList<>();
    private AssistantToolGuardMiddleware middleware;
    private AgentState state;

    @BeforeEach
    void setUp() {
        AssistantReadLedger.clear(TH);
        store = new WorkspaceStore(base, "000000", 7L, TH);
        signal = new AssistantPlanSignal();
        AssistantActionLedgerHook ledger = new AssistantActionLedgerHook(
            new AssistantActionLedgerHook.Port() {
                @Override
                public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                                 String argsJson, String idempotencyKey, String releaseMode) {
                    return 1L;
                }

                @Override
                public void finish(Long rowId, boolean ok, String summary, Long refId) {
                    ledgerRows.add((ok ? "ok:" : "failed:") + summary);
                }
            }, "000000", 7L, TH, null);
        middleware = new AssistantToolGuardMiddleware(
            new AssistantToolGuard((threadId, path) -> store.stampOf(path)), signal, ledger, TH);
        state = AgentState.builder().sessionId(TH).userId("t:000000:7").context(new ArrayList<>()).build();
    }

    // ------------------------------------------------------------ 夹具

    /** 只需要一个名字的智能体桩（Agent 是接口；getName 之外的用不到） */
    private static Agent agent() {
        return (Agent) Proxy.newProxyInstance(AssistantToolGuardMiddlewareTest.class.getClassLoader(),
            new Class<?>[] {Agent.class}, (proxy, method, args) -> "smartdock-assistant");
    }

    private static ToolUseBlock call(String id, String tool, Map<String, Object> input) {
        return new ToolUseBlock(id, tool, input);
    }

    private static Map<String, Object> editCall(String path) {
        return Map.of("path", path, "old_text", "正文一", "new_text", "正文二");
    }

    /** 跑一遍 onActing：往下传的那一批记进 {@code passed}，里面的读文件就真读（模拟里层的工具执行） */
    private List<AgentEvent> run(List<ActingInput> passed, ToolUseBlock... calls) {
        return middleware.onActing(agent(), RuntimeContext.builder().sessionId(TH).agentState(state).build(),
                new ActingInput(List.of(calls)), in -> {
                    passed.add(in);
                    for (ToolUseBlock c : in.toolCalls()) {
                        if ("read_file".equals(c.getName())) {
                            new WorkspaceReadTools(store).readFile((String) c.getInput().get("path"), null, null);
                        }
                    }
                    return Flux.empty();
                })
            .collectList()
            .block();
    }

    private static List<String> names(ActingInput in) {
        List<String> out = new ArrayList<>();
        for (ToolUseBlock c : in.toolCalls()) {
            out.add(c.getName());
        }
        return out;
    }

    /** 上下文里唯一那条工具结果的文字 */
    private static String onlyResultText(AgentState st) {
        assertEquals(1, st.contextMutable().size(), "拒绝结果要进上下文，而且只进一条");
        StringBuilder out = new StringBuilder();
        for (ContentBlock block : st.contextMutable().get(0).getContent()) {
            assertTrue(block instanceof ToolResultBlock, "消息体是工具结果块: " + block);
            for (ContentBlock part : ((ToolResultBlock) block).getOutput()) {
                if (part instanceof TextBlock tb) {
                    out.append(tb.getText());
                }
            }
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> denials() {
        return signal.takeDenied(TH);
    }

    // ------------------------------------------------------------ ① 没读过：出卡之前就拒

    @Test
    void anEditToAFileThatWasNeverReadIsRefusedBeforeTheCard() throws Exception {
        store.write("a.md", "正文一\n");
        List<ActingInput> passed = new ArrayList<>();

        List<AgentEvent> events = run(passed,
            call("c-read", "read_file", Map.of("path", "a.md")),
            call("c-edit", "edit_file", editCall("a.md")));

        assertTrue(events == null || events.isEmpty(), "被拒的那一下不产生事件");
        assertEquals(1, passed.size(), "没被拒的那一下照常往下传");
        assertEquals(List.of("read_file"), names(passed.get(0)), "改文件的那一下不往里传——轮不到出确认卡");

        String text = onlyResultText(state);
        assertTrue(text.startsWith("已拒绝："), text);
        assertTrue(text.contains("read_file") && text.contains("a.md"), "原因要说清读哪个文件: " + text);
        ToolResultBlock block = (ToolResultBlock) state.contextMutable().get(0).getContent().get(0);
        assertEquals("c-edit", block.getId(), "结果挂在被拒的那次调用上");
        assertEquals(ToolResultState.DENIED, block.getState(), "状态=已拒绝");

        List<Map<String, Object>> denials = denials();
        assertEquals(1, denials.size(), "每个被拒的调用一帧回执");
        assertEquals("c-edit", denials.get(0).get("toolCallId"));
        assertEquals("edit_file", denials.get(0).get("toolName"));
        assertEquals(text, denials.get(0).get("message"), "前端看到的和模型看到的是同一句话");

        assertEquals(1, ledgerRows.size(), "动作账本记一笔");
        assertTrue(ledgerRows.get(0).startsWith("failed:已拒绝："), ledgerRows.get(0));

        assertEquals("正文一\n", store.read("a.md", null).content(), "文件一个字都不能动");
    }

    @Test
    void whenEveryCallIsRefusedTheChainStopsHere() throws Exception {
        store.write("a.md", "正文一\n");
        List<ActingInput> passed = new ArrayList<>();

        List<AgentEvent> events = run(passed, call("c-edit", "edit_file", editCall("a.md")));

        assertTrue(events == null || events.isEmpty());
        assertTrue(passed.isEmpty(), "整批都被拒：不再往里走");
        assertEquals(1, state.contextMutable().size());
        assertEquals("正文一\n", store.read("a.md", null).content());
    }

    // ------------------------------------------------------------ ② 读过之后

    @Test
    void afterReadingTheEditGoesThrough() throws Exception {
        store.write("a.md", "正文一\n");
        List<ActingInput> first = new ArrayList<>();
        run(first, call("c-read", "read_file", Map.of("path", "a.md")));

        List<ActingInput> second = new ArrayList<>();
        run(second, call("c-edit", "edit_file", editCall("a.md")));

        assertEquals(List.of("edit_file"), names(second.get(0)), "读过了就放行（接下来才轮到确认卡）");
        assertTrue(state.contextMutable().isEmpty(), "没有拒绝结果");
        assertNull(denials(), "没有拒绝回执");
        assertTrue(ledgerRows.isEmpty(), "放行的调用不由这道闸记账（工具自己记）");
    }

    /** 模型爱把「读」和「改」放同一批发：改的那一下被判的时候读还没执行，照样拒；下一轮再改就通 */
    @Test
    void readingAndEditingInTheSameBatchStillNeedsAnotherTurn() throws Exception {
        store.write("a.md", "正文一\n");
        List<ActingInput> first = new ArrayList<>();

        run(first, call("c-read", "read_file", Map.of("path", "a.md")),
            call("c-edit", "edit_file", editCall("a.md")));

        assertEquals(List.of("read_file"), names(first.get(0)));
        assertEquals(1, denials().size());

        List<ActingInput> second = new ArrayList<>();
        run(second, call("c-edit-2", "edit_file", editCall("a.md")));
        assertEquals(List.of("edit_file"), names(second.get(0)), "读过了：第二轮放行");
    }

    @Test
    void aBrandNewFilePassesWithoutARead() throws Exception {
        List<ActingInput> passed = new ArrayList<>();

        run(passed, call("c-write", "write_file", Map.of("path", "new.md", "content", "内容\n")));

        assertEquals(List.of("write_file"), names(passed.get(0)), "新建文件没有「读过」一说");
        assertTrue(state.contextMutable().isEmpty());
        assertNull(denials());
    }

    // ------------------------------------------------------------ ③ 版本号

    @Test
    void aFileChangedAfterReadingIsRefusedWithReadItAgain() throws Exception {
        store.write("a.md", "正文一\n");
        List<ActingInput> first = new ArrayList<>();
        run(first, call("c-read", "read_file", Map.of("path", "a.md")));
        store.write("a.md", "正文一\n被别处改了\n");

        List<ActingInput> second = new ArrayList<>();
        run(second, call("c-edit", "edit_file", editCall("a.md")));

        assertTrue(second.isEmpty(), "读过的那一版已经不在了：拒");
        String text = onlyResultText(state);
        assertTrue(text.contains("被改过") && text.contains("重新读"), text);
        assertEquals("正文一\n被别处改了\n", store.read("a.md", null).content());
    }

    // ------------------------------------------------------------ ④ 不合法的调用同样不出卡

    @Test
    void aPathThatLeavesTheFolderIsRefusedToo() throws Exception {
        List<ActingInput> passed = new ArrayList<>();

        run(passed, call("c-escape", "edit_file", editCall("../outside.md")));

        assertTrue(passed.isEmpty(), "越界路径不出卡");
        assertTrue(onlyResultText(state).startsWith("已拒绝："), "原因照存储层那句话回");
        assertEquals(1, denials().size());
    }

    @Test
    void toolsOutsideTheWritePairAreNotThisGatesBusiness() throws Exception {
        store.write("a.md", "正文一\n");
        List<ActingInput> passed = new ArrayList<>();

        run(passed, call("c-list", "list_files", Map.of()),
            call("c-grep", "grep_files", Map.of("pattern", "正文")),
            call("c-view", "view_skill", Map.of("name", "x")));

        assertEquals(List.of("list_files", "grep_files", "view_skill"), names(passed.get(0)));
        assertTrue(state.contextMutable().isEmpty());
        assertNull(denials());
    }

    // ------------------------------------------------------------ ⑤ 链位

    @Test
    void theGateSitsInsideThePlanGate() {
        assertEquals(2, middleware.order());
        assertEquals(1, new AssistantPlanGateMiddleware(signal, name -> true, TH).order(),
            "计划闸在外（1）、这道闸在内（2）：计划态先按计划闸的规矩拒");
    }
}
