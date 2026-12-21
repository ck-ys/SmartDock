package com.smartdock.assistant.engine.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.support.SubagentRunStatus;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * 子会话事件投影器（执行计划 §3.3 / §4.6）：把 AgentScope 2.1 {@code ReActAgent.stream(...)} 的
 * {@code io.agentscope.core.agent.Event}（REASONING 整段消息 / TOOL_RESULT 消息块 / AGENT_RESULT）
 * 投影成 §3.3 规定的 11 类事件行，并同步 run 的 latest_action / status / todo_items / result_summary / usage_json。
 *
 * <p>选择 stream() 而不是 streamEvents() 的原因：2.1-beta2 的 ToolUseBlock 输入参数与 ToolResultBlock
 * 输出文本只在 stream() 的消息块里完整可得（streamEvents 的 ToolCallStart 只有工具名/id、ToolResultEnd
 * 没有输出正文）。同一 run 的投影与子体 todo 工具可能来自不同线程，实例方法统一加对象锁串行。</p>
 *
 * <p>截断：tool_result.summary ≤200 字、resultPreview ≤2000 字；file_edit.diff ≤12 行；result_summary ≤4000 字；
 * latest_action ≤512 字。错误文案只写脱敏后的短句，完整堆栈只由运行器打日志。</p>
 */
public final class SubagentEventProjector {

    private static final int SUMMARY_MAX = 200;
    private static final int PREVIEW_MAX = 2000;
    private static final int RESULT_MAX = 4000;
    private static final int ACTION_MAX = 512;
    private static final int ERROR_MAX = 1024;
    private static final int ARG_STRING_MAX = 300;
    private static final int TODO_MAX = 20;
    private static final Set<String> FILE_EDIT_TOOLS = Set.of("write_file", "edit_file");

    private final SubagentRunRow run;
    private final SubagentRunStore store;
    private final Function<String, String> fileReader;
    private final UnaryOperator<String> masker;
    private final Clock clock;
    private final Map<String, PendingCall> pendingByCallId = new HashMap<>();
    private final List<String> reasoningTexts = new ArrayList<>();
    /** 本轮推理文本已经通过流式增量发过：聚合消息(isLast=true)里的同一段文本不能再落一遍 */
    private boolean reasoningTextStreamed;
    private String finalAgentText = "";
    private boolean finished;
    private String latestAction = "";

    private record PendingCall(String tool, String callId, Map<String, Object> args, String oldContent, long startNanos) {
    }

    public SubagentEventProjector(SubagentRunRow run, SubagentRunStore store, Function<String, String> fileReader) {
        this(run, store, fileReader, UnaryOperator.identity(), Clock.systemUTC());
    }

    public SubagentEventProjector(SubagentRunRow run, SubagentRunStore store, Function<String, String> fileReader,
                                  Clock clock) {
        this(run, store, fileReader, UnaryOperator.identity(), clock);
    }

    public SubagentEventProjector(SubagentRunRow run, SubagentRunStore store, Function<String, String> fileReader,
                                  UnaryOperator<String> masker) {
        this(run, store, fileReader, masker, Clock.systemUTC());
    }

    public SubagentEventProjector(SubagentRunRow run, SubagentRunStore store, Function<String, String> fileReader,
                                  UnaryOperator<String> masker, Clock clock) {
        this.run = run;
        this.store = store;
        this.fileReader = fileReader == null ? p -> null : fileReader;
        this.masker = masker == null ? UnaryOperator.identity() : masker;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public SubagentRunRow run() {
        return run;
    }

    // ---------------------------------------------------------------- 开始

    /** 子体开始：写 started + task + status(running) 事件，并更新 run.latest_action */
    public synchronized void projectStart(SubagentDefSnapshot def, String taskText) {
        if (finished) {
            return;
        }
        Map<String, Object> started = new LinkedHashMap<>();
        started.put("slug", def == null ? run.defSlug() : def.slug());
        started.put("name", def == null ? run.defName() : def.name());
        emit("started", started);
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("text", taskText == null ? "" : mask(taskText));
        emit("task", task);
        latestAction = "开始执行任务";
        store.updateLatestAction(run.tenantId(), run.subagentRunId(), latestAction, now());
        emitStatus(SubagentRunStatus.RUNNING, latestAction);
    }

    // ---------------------------------------------------------------- 流事件

    /** 订阅回调入口：按事件类型投影消息块 */
    public synchronized void onEvent(Event event) {
        if (finished || event == null || event.getMessage() == null || event.getType() == null) {
            return;
        }
        if (event.getType() == EventType.REASONING) {
            // AgentScope 流式事件：isLast=false 是增量块（文本增量 / 半成品工具片段），
            // isLast=true 是本轮聚合消息（文本已流过、工具入参才完整）。
            // 文本只在块里发增量；工具调用只在聚合消息里投影一次，避免 __fragment__ 与重复行。
            boolean last = event.isLast();
            boolean streamed = reasoningTextStreamed;
            boolean emittedFinalText = false;
            for (ContentBlock block : event.getMessage().getContent()) {
                if (block instanceof TextBlock text && text.getText() != null && !text.getText().isEmpty()) {
                    if (!last) {
                        reasoningTextStreamed = true;
                        reasoningTexts.add(text.getText());
                        if (reasoningTexts.size() > 32) {
                            reasoningTexts.remove(0);
                        }
                        emitText(text.getText());
                    } else if (!streamed && !emittedFinalText) {
                        emittedFinalText = true;
                        reasoningTexts.add(text.getText());
                        if (reasoningTexts.size() > 32) {
                            reasoningTexts.remove(0);
                        }
                        emitText(text.getText());
                    }
                } else if (block instanceof ToolUseBlock use && last) {
                    projectToolCall(use);
                }
            }
            if (last) {
                reasoningTextStreamed = false;
            }
        } else if (event.getType() == EventType.TOOL_RESULT) {
            // 工具进度帧（isLast=false，RUNNING）不是正式结果；只投影最终聚合帧，避免假失败与重复工具行
            if (!event.isLast()) {
                return;
            }
            for (ContentBlock block : event.getMessage().getContent()) {
                if (block instanceof ToolResultBlock result) {
                    projectToolResult(result);
                }
            }
        } else if (event.getType() == EventType.AGENT_RESULT) {
            String text = event.getMessage().getTextContent();
            if (text != null && !text.isBlank()) {
                finalAgentText = text;
            }
        }
    }

    private void emitText(String delta) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("delta", delta);
        emit("text", payload);
    }

    private void projectToolCall(ToolUseBlock use) {
        String tool = use.getName() == null ? "" : use.getName();
        if (tool.isBlank() || "__fragment__".equals(tool)) {
            return;
        }
        String callId = use.getId() == null || use.getId().isBlank()
            ? "call-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) : use.getId();
        Map<String, Object> rawArgs = use.getInput() == null ? Map.of() : new LinkedHashMap<>(use.getInput());
        String oldContent = null;
        if (FILE_EDIT_TOOLS.contains(tool)) {
            Object pathObj = rawArgs.get("path");
            if (pathObj instanceof String path) {
                oldContent = safeRead(path);
            }
        }
        pendingByCallId.put(callId, new PendingCall(tool, callId, rawArgs, oldContent, System.nanoTime()));
        String action = latestActionFor(tool, rawArgs, masker);
        latestAction = truncate(mask(action), ACTION_MAX);
        store.updateLatestAction(run.tenantId(), run.subagentRunId(), latestAction, now());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tool", tool);
        payload.put("args", sanitizeArgs(rawArgs, masker));
        payload.put("callId", callId);
        emit("tool_call", payload);
    }

    private void projectToolResult(ToolResultBlock result) {
        String callId = result.getId() == null || result.getId().isBlank() ? "" : result.getId();
        PendingCall pending = pendingByCallId.remove(callId);
        String tool = result.getName() != null && !result.getName().isBlank()
            ? result.getName() : pending == null ? "" : pending.tool();
        String text = toolOutputText(result);
        JsonNode parsed = parseJsonObject(text);
        boolean businessOk = parsed == null || !parsed.has("ok") || parsed.path("ok").asBoolean(true);
        boolean stateOk;
        ToolResultState state = result.getState();
        if (state == null) {
            stateOk = true;
        } else {
            stateOk = state == ToolResultState.SUCCESS;
        }
        boolean ok = stateOk && businessOk;
        long durationMs = pending == null ? 0L : Math.max(0L, (System.nanoTime() - pending.startNanos()) / 1_000_000L);
        String summarySource = parsed != null && parsed.path("message").isTextual()
            ? parsed.path("message").asText() : text;
        String summary = truncate(mask(summarySource.trim()), SUMMARY_MAX);
        String preview = truncate(mask(text), PREVIEW_MAX);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tool", tool);
        payload.put("callId", callId);
        payload.put("ok", ok);
        payload.put("durationMs", durationMs);
        payload.put("summary", summary);
        payload.put("resultPreview", preview);
        emit("tool_result", payload);

        if (ok && FILE_EDIT_TOOLS.contains(tool) && pending != null) {
            projectFileEdit(pending, parsed);
        }
    }

    private void projectFileEdit(PendingCall pending, JsonNode parsed) {
        Object pathObj = pending.args().get("path");
        String path = parsed != null && parsed.path("path").isTextual()
            ? parsed.path("path").asText()
            : pathObj instanceof String p ? p : "";
        if (path.isBlank()) {
            return;
        }
        String newContent;
        if ("write_file".equals(pending.tool())) {
            Object content = pending.args().get("content");
            newContent = content instanceof String s ? s : null;
        } else {
            newContent = applyEdit(pending.oldContent(), pending.args());
            if (newContent == null) {
                newContent = safeRead(path);
            }
        }
        if (newContent == null) {
            return;
        }
        SubagentDiff.Result diff = SubagentDiff.compute(pending.oldContent(), newContent);
        List<Map<String, Object>> lines = new ArrayList<>();
        for (SubagentDiff.Line line : diff.diff()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", line.type());
            item.put("text", line.text());
            lines.add(item);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("path", path);
        payload.put("added", diff.added());
        payload.put("removed", diff.removed());
        payload.put("diff", lines);
        payload.put("version", parsed != null && parsed.path("version").canConvertToInt()
            ? parsed.path("version").asInt() : 0);
        payload.put("lines", parsed != null && parsed.path("lines").canConvertToInt()
            ? parsed.path("lines").asInt() : diff.lines());
        emit("file_edit", payload);
    }

    private static String applyEdit(String oldContent, Map<String, Object> args) {
        if (oldContent == null) {
            return null;
        }
        Object oldObj = args.get("old_text");
        Object newObj = args.get("new_text");
        if (!(oldObj instanceof String oldText) || !(newObj instanceof String newText) || oldText.isEmpty()) {
            return null;
        }
        int idx = oldContent.indexOf(oldText);
        if (idx < 0) {
            return null;
        }
        return oldContent.substring(0, idx) + newText + oldContent.substring(idx + oldText.length());
    }

    // ---------------------------------------------------------------- todo

    /** 子体 todo_write：写 run.todo_items（jsonb）并发 todo 事件；不写父会话任何表。返回是否真正落库并发事件。 */
    public synchronized boolean projectTodo(List<AssistantTodoItem> items) {
        if (finished) {
            return false;
        }
        List<AssistantTodoItem> safe = new ArrayList<>();
        if (items != null) {
            for (AssistantTodoItem item : items) {
                if (item == null) {
                    continue;
                }
                safe.add(new AssistantTodoItem(mask(item.content()), item.status(), item.priority()));
            }
        }
        safe = List.copyOf(safe);
        if (!store.saveTodoItems(run.tenantId(), run.subagentRunId(), safe, now())) {
            return false;
        }
        List<Map<String, Object>> payloadItems = new ArrayList<>();
        for (AssistantTodoItem item : safe) {
            if (payloadItems.size() >= TODO_MAX) {
                break;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("content", item.content());
            m.put("status", item.status());
            m.put("priority", item.priority());
            payloadItems.add(m);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("items", payloadItems);
        emit("todo", payload);
        return true;
    }

    // ---------------------------------------------------------------- 非终止提示（如模型回退）

    /** 记录非终止提示（例如指定模型失效回退父模型）：发 error 说明事件并刷新 latest_action，不终止运行 */
    public synchronized void projectNotice(String message) {
        if (finished) {
            return;
        }
        String safe = truncate(mask(message), ERROR_MAX);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("message", safe);
        emit("error", payload);
        latestAction = truncate(mask("提示：" + safe), ACTION_MAX);
        store.updateLatestAction(run.tenantId(), run.subagentRunId(), latestAction, now());
    }

    // ---------------------------------------------------------------- 终局

    /** 完成：写 result + done，更新终态 / result_summary / usage_json */
    public synchronized boolean finishCompleted(long elapsedMs, SubagentUsageCollector usage) {
        String summary = summaryFromAgent();
        return finishTerminal(SubagentRunStatus.COMPLETED, null, elapsedMs, usage, null, summary);
    }

    /** 失败：写 error + done（脱敏文案），终态 failed */
    public synchronized boolean finishFailed(long elapsedMs, String safeMessage, SubagentUsageCollector usage) {
        String msg = safeMessage == null || safeMessage.isBlank() ? "子智能体执行失败" : safeMessage;
        return finishTerminal(SubagentRunStatus.FAILED, msg, elapsedMs, usage, null, null);
    }

    /** 取消：写 status(cancelled) + done，终态 cancelled（幂等） */
    public synchronized boolean finishCancelled(long elapsedMs, SubagentUsageCollector usage) {
        return finishTerminal(SubagentRunStatus.CANCELLED, null, elapsedMs, usage, null, null);
    }

    /** 启动恢复判丢：写 error + done，终态 lost */
    public synchronized boolean finishLost(long elapsedMs, String usageJsonOverride) {
        return finishTerminal(SubagentRunStatus.LOST, "子智能体所在实例已失联，运行标记为丢失", elapsedMs,
            null, usageJsonOverride, null);
    }

    public synchronized boolean isFinished() {
        return finished;
    }

    private boolean finishTerminal(String status, String errorMessage, long elapsedMs,
                                   SubagentUsageCollector usage, String usageJsonOverride,
                                   String completedSummary) {
        if (finished) {
            return false;
        }
        String sourceVersion = usage != null ? usage.toJson() : usageJsonOverride;
        Instant endedAt = now();
        String safeError = errorMessage == null ? null : truncate(mask(errorMessage), ERROR_MAX);
        String summary = null;
        if (SubagentRunStatus.COMPLETED.equals(status)) {
            summary = truncate(mask(completedSummary == null ? "" : completedSummary), RESULT_MAX);
        }
        // 终态行与终态事件走同一原子接口：成功提交才一起可见；CAS 被其它完成方抢先则返回 false
        // 且不重复写终态事件；提交抛异常时保持未 finished，由运行器记录待终局并在后续 tick 重试。
        List<SubagentRunStore.TerminalEvent> terminalEvents = new ArrayList<>();
        if (SubagentRunStatus.COMPLETED.equals(status)) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("summary", summary);
            terminalEvents.add(toTerminalEvent("result", payload));
        } else if (SubagentRunStatus.FAILED.equals(status) || SubagentRunStatus.LOST.equals(status)) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("message", safeError == null ? "子智能体执行失败" : safeError);
            terminalEvents.add(toTerminalEvent("error", payload));
            if (SubagentRunStatus.LOST.equals(status)) {
                latestAction = "子智能体失联";
                terminalEvents.add(toTerminalEvent("status", statusPayload(SubagentRunStatus.LOST, latestAction)));
            }
        } else if (SubagentRunStatus.CANCELLED.equals(status)) {
            latestAction = "已停止";
            terminalEvents.add(toTerminalEvent("status",
                statusPayload(SubagentRunStatus.CANCELLED, latestAction)));
        }
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("status", status);
        done.put("elapsedMs", Math.max(0L, elapsedMs));
        Object usagePayload = usage != null ? usage.toMap() : parseUsage(usageJsonOverride);
        done.put("usage", usagePayload);
        terminalEvents.add(toTerminalEvent("done", done));
        boolean updated = store.finishRunWithEvents(run.tenantId(), run.subagentRunId(), status, summary,
            safeError, sourceVersion, endedAt, Math.max(0L, elapsedMs), terminalEvents);
        finished = true;
        return updated;
    }

    private SubagentRunStore.TerminalEvent toTerminalEvent(String type, Map<String, Object> payload) {
        return new SubagentRunStore.TerminalEvent(type, SubagentJson.write(maskValue(payload)));
    }

    private Map<String, Object> statusPayload(String status, String action) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status);
        payload.put("latestAction", action);
        return payload;
    }

    private String summaryFromAgent() {
        if (finalAgentText != null && !finalAgentText.isBlank()) {
            return finalAgentText.trim();
        }
        for (int i = reasoningTexts.size() - 1; i >= 0; i--) {
            String t = reasoningTexts.get(i);
            if (t != null && !t.isBlank()) {
                return t.trim();
            }
        }
        return "";
    }

    private Object parseUsage(String usageJson) {
        if (usageJson == null || usageJson.isBlank()) {
            return null;
        }
        try {
            return SubagentJson.MAPPER.readValue(usageJson, Map.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void emitStatus(String status, String action) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status);
        payload.put("latestAction", action);
        emit("status", payload);
    }

    private void emit(String type, Map<String, Object> payload) {
        store.appendEvent(run.tenantId(), run.userId(), run.parentThreadId(), run.subagentRunId(),
            type, SubagentJson.write(maskValue(payload)));
    }

    private String mask(String text) {
        return text == null ? null : masker.apply(text);
    }

    /** 对任意事件载荷递归脱敏所有 String 叶子（数字/布尔/null 不变），写 JSON 前完成 */
    private Object maskValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence cs) {
            return mask(cs.toString());
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                out.put(String.valueOf(e.getKey()), maskValue(e.getValue()));
            }
            return out;
        }
        if (value instanceof Iterable<?> it) {
            List<Object> out = new ArrayList<>();
            for (Object o : it) {
                out.add(maskValue(o));
            }
            return out;
        }
        if (value instanceof Object[] arr) {
            List<Object> out = new ArrayList<>(arr.length);
            for (Object o : arr) {
                out.add(maskValue(o));
            }
            return out;
        }
        return value;
    }

    // ---------------------------------------------------------------- 工具

    private String safeRead(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        try {
            return fileReader.apply(path);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String latestActionFor(String tool, Map<String, Object> args, UnaryOperator<String> masker) {
        String path = stringArg(args, "path");
        return switch (tool) {
            case "read_file" -> path.isBlank() ? "正在读文件" : "正在读 " + path;
            case "write_file" -> path.isBlank() ? "正在写文件" : "正在写 " + path;
            case "edit_file" -> path.isBlank() ? "正在改文件" : "正在改 " + path;
            case "list_files" -> "正在列目录";
            case "grep_files" -> "正在搜内容";
            case "glob_files" -> "正在找文件";
            case "read_attachment" -> "正在读会话附件";
            case "web_search" -> {
                String q = stringArg(args, "query");
                yield q.isBlank() ? "正在联网搜索" : "正在联网搜索「" + truncate(masker.apply(q), 40) + "」";
            }
            case "todo_write" -> "正在更新任务清单";
            default -> "正在调用 " + tool;
        };
    }

    private static String stringArg(Map<String, Object> args, String key) {
        Object v = args == null ? null : args.get(key);
        return v instanceof String s ? s.trim() : "";
    }

    /** 事件载荷里的 args 做深度/长度裁剪（防止 write_file 全文塞进事件表）；原始 args 仍用于 diff */
    static Object sanitizeArgs(Object value) {
        return sanitizeArgs(value, 0, UnaryOperator.identity());
    }

    static Object sanitizeArgs(Object value, UnaryOperator<String> masker) {
        return sanitizeArgs(value, 0, masker == null ? UnaryOperator.identity() : masker);
    }

    private static Object sanitizeArgs(Object value, int depth, UnaryOperator<String> masker) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence cs) {
            return truncate(masker.apply(cs.toString()), ARG_STRING_MAX);
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (depth >= 4) {
            return "…";
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            int n = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (n++ >= 50) {
                    break;
                }
                out.put(String.valueOf(e.getKey()), sanitizeArgs(e.getValue(), depth + 1, masker));
            }
            return out;
        }
        if (value instanceof Iterable<?> it) {
            List<Object> out = new ArrayList<>();
            int n = 0;
            for (Object o : it) {
                if (n++ >= 50) {
                    break;
                }
                out.add(sanitizeArgs(o, depth + 1, masker));
            }
            return out;
        }
        return truncate(masker.apply(String.valueOf(value)), ARG_STRING_MAX);
    }

    private static String toolOutputText(ToolResultBlock result) {
        if (result.getOutput() == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (ContentBlock part : result.getOutput()) {
            if (part instanceof TextBlock tb && tb.getText() != null) {
                out.append(tb.getText());
            }
        }
        return out.toString();
    }

    private static JsonNode parseJsonObject(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (!trimmed.startsWith("{")) {
            return null;
        }
        try {
            JsonNode node = SubagentJson.MAPPER.readTree(trimmed);
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 按码点截断，不劈坏 emoji / 扩展区汉字 */
    static String truncate(String s, int maxCodePoints) {
        if (s == null) {
            return "";
        }
        if (s.codePointCount(0, s.length()) <= maxCodePoints) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, maxCodePoints));
    }

    private Instant now() {
        return clock.instant();
    }
}
