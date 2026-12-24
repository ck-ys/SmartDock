package com.smartdock.assistant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.AssistantSubagentEvent;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.vo.AssistantSubagentDiffLineVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDirectoryVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEditedFileVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEventVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEventsVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentRunVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentTodoItemVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.SubagentLimits;
import com.smartdock.assistant.support.SubagentRunStatus;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 子智能体运行查询服务（WP-A，执行计划 §4.4，2026-12-19）：目录、单查、事件增量。
 *
 * <p>访问校验：{@code threadId} 必须在本租户的会话表里且 {@code user_id} 是本人
 * （复用 {@link AssistantConversationMapper#selectByThread}，草稿会话也可按 owner 读），
 * 否则 404「会话不存在或无权访问」；run 还必须 {@code parent_thread_id == threadId}
 * 且 {@code user_id} 是本人，否则 404「子智能体运行不存在或无权访问」（不泄露归属）。
 * 所有 mapper 查询显式带 {@code tenant_id}。</p>
 *
 * <p>目录口径：running = running/waiting/blocked（按 startedAt 倒序，不分页，取前 100）；
 * ended = 终态按 ended_at 倒序分页（默认 20、封顶 100），{@code endedTotal}/{@code hasMoreEnded}
 * 决定「再显示 20 个」。{@code group=all} 同时返回前 pageSize 条 running + 第 page 页 ended。</p>
 */
@RequiredArgsConstructor
@Service
public class AssistantSubagentQueryService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantSubagentRunMapper runMapper;
    private final AssistantSubagentEventMapper eventMapper;
    private final AssistantSubagentDefMapper defMapper;
    private final AssistantConversationMapper conversationMapper;

    /**
     * GET /runs：目录（group=running|ended|all）或单查（runId 非空 → DirectoryVo.detail）。
     * page 下限 1；pageSize 缺省/≤0 取 20，封顶 100。
     */
    public AssistantSubagentDirectoryVo directory(String tenantId, Long userId, String threadId,
                                                  String groupRaw, int page, int pageSize, String runId) {
        return directory(tenantId, userId, threadId, groupRaw, page, pageSize, runId, null);
    }

    /**
     * 同 {@link #directory(String, Long, String, String, int, int, String)}，多一个可选 teamRunId 过滤
     * （专家团成员目录用；null=不过滤，与旧行为一致）。
     */
    public AssistantSubagentDirectoryVo directory(String tenantId, Long userId, String threadId,
                                                  String groupRaw, int page, int pageSize, String runId,
                                                  Long teamRunId) {
        requireThreadOwner(tenantId, userId, threadId);
        if (runId != null && !runId.isBlank()) {
            AssistantSubagentRun run = requireRunOwned(tenantId, userId, threadId, runId.trim());
            return new AssistantSubagentDirectoryVo(List.of(), List.of(), 0L, false, 1, 0,
                assembleOne(tenantId, threadId, run));
        }
        String group = normalizeGroup(groupRaw);
        int safePage = Math.max(page, 1);
        int safeSize = pageSize <= 0
            ? SubagentLimits.DEFAULT_PAGE_SIZE : Math.min(pageSize, SubagentLimits.MAX_PAGE_SIZE);
        boolean wantRunning = "all".equals(group) || "running".equals(group);
        boolean wantEnded = "all".equals(group) || "ended".equals(group);
        int runningLimit = "running".equals(group) ? SubagentLimits.MAX_PAGE_SIZE : safeSize;

        List<AssistantSubagentRun> active = wantRunning
            ? (teamRunId == null
                ? runMapper.selectActiveByThread(tenantId, threadId, runningLimit)
                : runMapper.selectActiveByThreadAndTeamRun(tenantId, threadId, teamRunId, runningLimit))
            : List.of();
        long endedTotal = wantEnded
            ? (teamRunId == null
                ? runMapper.countEndedByThread(tenantId, threadId)
                : runMapper.countEndedByThreadAndTeamRun(tenantId, threadId, teamRunId))
            : 0L;
        long offset = (long) (safePage - 1) * safeSize;
        List<AssistantSubagentRun> ended = wantEnded
            ? (teamRunId == null
                ? runMapper.selectEndedByThread(tenantId, threadId, safeSize, offset)
                : runMapper.selectEndedByThreadAndTeamRun(tenantId, threadId, teamRunId, safeSize, offset))
            : List.of();
        List<AssistantSubagentRun> all = new ArrayList<>(active.size() + ended.size());
        all.addAll(active);
        all.addAll(ended);
        Map<String, AssistantSubagentRunVo> assembled = assembleAll(tenantId, threadId, all);
        List<AssistantSubagentRunVo> runningVos = orderedVos(active, assembled);
        List<AssistantSubagentRunVo> endedVos = orderedVos(ended, assembled);
        boolean hasMoreEnded = wantEnded && offset + endedVos.size() < endedTotal;
        return new AssistantSubagentDirectoryVo(runningVos, endedVos, endedTotal, hasMoreEnded,
            safePage, safeSize, null);
    }

    /** GET /runs/{runId}：单个运行详情（与 directory 的 runId 单查同形状） */
    public AssistantSubagentRunVo detail(String tenantId, Long userId, String threadId, String runId) {
        requireThreadOwner(tenantId, userId, threadId);
        if (runId == null || runId.isBlank()) {
            throw new ServiceException("runId 不能为空", 400);
        }
        AssistantSubagentRun run = requireRunOwned(tenantId, userId, threadId, runId.trim());
        return assembleOne(tenantId, threadId, run);
    }

    /** GET /runs/{runId}/events?afterSeq=&limit=：按 seq 增量拉取（无新事件返回空数组） */
    public AssistantSubagentEventsVo events(String tenantId, Long userId, String threadId, String runId,
                                            long afterSeq, int limit) {
        requireThreadOwner(tenantId, userId, threadId);
        if (runId == null || runId.isBlank()) {
            throw new ServiceException("runId 不能为空", 400);
        }
        AssistantSubagentRun run = requireRunOwned(tenantId, userId, threadId, runId.trim());
        int after = afterSeq <= 0 ? 0 : (afterSeq > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) afterSeq);
        int safeLimit = limit <= 0
            ? SubagentLimits.DEFAULT_EVENTS_LIMIT : Math.min(limit, SubagentLimits.MAX_EVENTS_LIMIT);
        List<AssistantSubagentEvent> rows = eventMapper.selectAfterSeq(tenantId, threadId,
            run.getSubagentRunId(), after, safeLimit);
        List<AssistantSubagentEventVo> vos = new ArrayList<>();
        long nextSeq = Math.max(afterSeq, 0L);
        if (rows != null) {
            for (AssistantSubagentEvent row : rows) {
                if (row == null || row.getSeq() == null) {
                    continue;
                }
                vos.add(toEventVo(row));
                nextSeq = row.getSeq();
            }
        }
        String status = run.getStatus();
        return new AssistantSubagentEventsVo(vos, nextSeq, status, SubagentRunStatus.isTerminal(status));
    }

    // ------------------------------------------------------------------
    // 归属校验
    // ------------------------------------------------------------------

    private void requireThreadOwner(String tenantId, Long userId, String threadId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        if (threadId == null || threadId.isBlank()) {
            throw new ServiceException("缺少 threadId", 400);
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || !Objects.equals(conv.getUserId(), userId)) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
    }

    private AssistantSubagentRun requireRunOwned(String tenantId, Long userId, String threadId, String runId) {
        AssistantSubagentRun run = runMapper.selectByRunId(tenantId, runId);
        if (run == null || !Objects.equals(threadId, run.getParentThreadId())
            || !Objects.equals(userId, run.getUserId())) {
            throw new ServiceException("子智能体运行不存在或无权访问", 404);
        }
        return run;
    }

    private static String normalizeGroup(String raw) {
        if (raw == null || raw.isBlank()) {
            return "all";
        }
        String group = raw.trim();
        if (!"running".equals(group) && !"ended".equals(group) && !"all".equals(group)) {
            throw new ServiceException("group 只能是 running / ended / all", 400);
        }
        return group;
    }

    // ------------------------------------------------------------------
    // 组装
    // ------------------------------------------------------------------

    private AssistantSubagentRunVo assembleOne(String tenantId, String threadId, AssistantSubagentRun run) {
        Map<String, AssistantSubagentRunVo> one = assembleAll(tenantId, threadId, List.of(run));
        AssistantSubagentRunVo vo = one.get(run.getSubagentRunId());
        return vo != null ? vo : assembleRun(run, runDefColor(tenantId, run), List.of());
    }

    private String runDefColor(String tenantId, AssistantSubagentRun run) {
        if (run.getDefId() == null) {
            return SubagentLimits.DEFAULT_COLOR;
        }
        List<AssistantSubagentDef> defs = defMapper.selectByTenantAndIds(tenantId, List.of(run.getDefId()));
        if (defs != null) {
            for (AssistantSubagentDef def : defs) {
                if (def != null && run.getDefId().equals(def.getId()) && def.getColor() != null
                    && !def.getColor().isBlank()) {
                    return def.getColor();
                }
            }
        }
        return SubagentLimits.DEFAULT_COLOR;
    }

    private Map<String, AssistantSubagentRunVo> assembleAll(String tenantId, String threadId,
                                                             List<AssistantSubagentRun> runs) {
        Map<String, AssistantSubagentRunVo> out = new LinkedHashMap<>();
        if (runs == null || runs.isEmpty()) {
            return out;
        }
        List<Long> defIds = new ArrayList<>();
        List<String> runIds = new ArrayList<>();
        for (AssistantSubagentRun run : runs) {
            if (run == null || run.getSubagentRunId() == null) {
                continue;
            }
            if (run.getDefId() != null && !defIds.contains(run.getDefId())) {
                defIds.add(run.getDefId());
            }
            if (!runIds.contains(run.getSubagentRunId())) {
                runIds.add(run.getSubagentRunId());
            }
        }
        Map<Long, String> colors = new HashMap<>();
        if (!defIds.isEmpty()) {
            List<AssistantSubagentDef> defs = defMapper.selectByTenantAndIds(tenantId, defIds);
            if (defs != null) {
                for (AssistantSubagentDef def : defs) {
                    if (def != null && def.getId() != null && def.getColor() != null
                        && !def.getColor().isBlank()) {
                        colors.put(def.getId(), def.getColor());
                    }
                }
            }
        }
        Map<String, List<AssistantSubagentEvent>> eventsByRun = new HashMap<>();
        Map<String, Map<String, int[]>> editTotalsByRun = new HashMap<>();
        if (!runIds.isEmpty()) {
            List<AssistantSubagentEvent> events = eventMapper.selectAssemblyEvents(tenantId, threadId, runIds);
            if (events != null) {
                for (AssistantSubagentEvent ev : events) {
                    if (ev == null || ev.getSubagentRunId() == null) {
                        continue;
                    }
                    eventsByRun.computeIfAbsent(ev.getSubagentRunId(), k -> new ArrayList<>()).add(ev);
                }
            }
            // added/removed 必须按全部 file_edit 事件聚合，不能只累加最近 50 条窗口内事件
            List<AssistantSubagentEventMapper.FileEditTotal> totals =
                eventMapper.selectFileEditTotals(tenantId, threadId, runIds);
            if (totals != null) {
                for (AssistantSubagentEventMapper.FileEditTotal total : totals) {
                    if (total == null || total.getSubagentRunId() == null) {
                        continue;
                    }
                    int added = clampNonNegative(total.getAdded());
                    int removed = clampNonNegative(total.getRemoved());
                    editTotalsByRun
                        .computeIfAbsent(total.getSubagentRunId(), k -> new HashMap<>())
                        .put(total.getPath() == null ? "" : total.getPath(), new int[] {added, removed});
                }
            }
        }
        for (AssistantSubagentRun run : runs) {
            if (run == null || run.getSubagentRunId() == null) {
                continue;
            }
            String color = colors.get(run.getDefId());
            if (color == null || color.isBlank()) {
                color = SubagentLimits.DEFAULT_COLOR;
            }
            List<AssistantSubagentEvent> events = eventsByRun.getOrDefault(run.getSubagentRunId(), List.of());
            Map<String, int[]> editTotals = editTotalsByRun.getOrDefault(run.getSubagentRunId(), Map.of());
            out.put(run.getSubagentRunId(), assembleRun(run, color, events, editTotals));
        }
        return out;
    }

    static int clampNonNegative(Long value) {
        if (value == null || value <= 0) {
            return 0;
        }
        return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : value.intValue();
    }

    private static List<AssistantSubagentRunVo> orderedVos(List<AssistantSubagentRun> rows,
                                                           Map<String, AssistantSubagentRunVo> assembled) {
        List<AssistantSubagentRunVo> out = new ArrayList<>();
        if (rows == null) {
            return out;
        }
        for (AssistantSubagentRun row : rows) {
            if (row == null || row.getSubagentRunId() == null) {
                continue;
            }
            AssistantSubagentRunVo vo = assembled.get(row.getSubagentRunId());
            if (vo != null) {
                out.add(vo);
            }
        }
        return out;
    }

    /**
     * 把运行行 + todo/file_edit 事件组装成 RunVo（纯函数，供单测直调）：
     * todo 取最后一条 {@code todo} 事件（缺失时回退 run.todo_items）；
     * editedFiles 同 path 跨事件累加 added/removed，diff 预览与 version 取最新一条 {@code file_edit}。
     */
    static AssistantSubagentRunVo assembleRun(AssistantSubagentRun run, String color,
                                              List<AssistantSubagentEvent> events) {
        return assembleRun(run, color, events, null);
    }

    /**
     * 带全量行差聚合结果的组装：{@code editTotals} 为 path → {added, removed}（来自对全部
     * {@code file_edit} 事件的 SQL 聚合，不受有界事件窗口影响）；缺省时退回按传入事件累加。
     */
    static AssistantSubagentRunVo assembleRun(AssistantSubagentRun run, String color,
                                              List<AssistantSubagentEvent> events,
                                              Map<String, int[]> editTotals) {
        List<AssistantSubagentTodoItemVo> todoItems = List.of();
        boolean sawTodo = false;
        Map<String, AssistantSubagentEditedFileVo> files = new LinkedHashMap<>();
        if (events != null) {
            for (AssistantSubagentEvent ev : events) {
                if (ev == null || ev.getPayloadJson() == null || ev.getType() == null) {
                    continue;
                }
                if ("todo".equals(ev.getType())) {
                    List<AssistantSubagentTodoItemVo> parsed = parseTodoPayload(ev.getPayloadJson());
                    if (parsed != null) {
                        todoItems = parsed;
                        sawTodo = true;
                    }
                } else if ("file_edit".equals(ev.getType())) {
                    AssistantSubagentEditedFileVo file = parseFileEdit(ev.getPayloadJson());
                    if (file != null) {
                        AssistantSubagentEditedFileVo prev = files.get(file.path());
                        if (prev != null) {
                            file = new AssistantSubagentEditedFileVo(file.path(),
                                prev.added() + file.added(), prev.removed() + file.removed(),
                                file.version(), file.diff());
                        }
                        files.put(file.path(), file);
                    }
                }
            }
        }
        if (editTotals != null && !editTotals.isEmpty()) {
            for (Map.Entry<String, AssistantSubagentEditedFileVo> entry : files.entrySet()) {
                int[] total = editTotals.get(entry.getKey());
                if (total != null) {
                    AssistantSubagentEditedFileVo f = entry.getValue();
                    entry.setValue(new AssistantSubagentEditedFileVo(f.path(), total[0], total[1],
                        f.version(), f.diff()));
                }
            }
        }
        if (!sawTodo && run.getTodoItems() != null && !run.getTodoItems().isBlank()) {
            List<AssistantSubagentTodoItemVo> fallback = parseTodoArray(run.getTodoItems());
            if (fallback != null) {
                todoItems = fallback;
            }
        }
        String safeColor = color == null || color.isBlank() ? SubagentLimits.DEFAULT_COLOR : color;
        return new AssistantSubagentRunVo(
            run.getSubagentRunId(),
            run.getDefId(),
            run.getDefSlug(),
            run.getDefName(),
            safeColor,
            run.getParentThreadId(),
            run.getParentRunId(),
            run.getTeamRunId() == null ? null : String.valueOf(run.getTeamRunId()),
            run.getStatus(),
            run.getTaskText(),
            run.getLatestAction() == null ? "" : run.getLatestAction(),
            run.getResultSummary(),
            run.getErrorMessage(),
            todoItems,
            new ArrayList<>(files.values()),
            run.getStartedAt(),
            run.getEndedAt(),
            run.getElapsedMs(),
            run.getUpdateTime());
    }

    static AssistantSubagentEventVo toEventVo(AssistantSubagentEvent row) {
        return new AssistantSubagentEventVo(
            row.getSeq() == null ? 0 : row.getSeq(),
            row.getType(),
            parsePayloadMap(row.getPayloadJson()),
            row.getCreateTime());
    }

    static Map<String, Object> parsePayloadMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = JSON.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static List<AssistantSubagentTodoItemVo> parseTodoPayload(String json) {
        JsonNode root = readTree(json);
        if (root == null) {
            return null;
        }
        JsonNode items = root.isObject() ? root.get("items") : root;
        if (items == null || !items.isArray()) {
            return null;
        }
        return parseTodoNodes(items);
    }

    private static List<AssistantSubagentTodoItemVo> parseTodoArray(String json) {
        JsonNode root = readTree(json);
        if (root == null) {
            return null;
        }
        JsonNode items = root.isObject() ? root.get("items") : root;
        if (items == null || !items.isArray()) {
            return null;
        }
        return parseTodoNodes(items);
    }

    private static List<AssistantSubagentTodoItemVo> parseTodoNodes(JsonNode items) {
        List<AssistantSubagentTodoItemVo> out = new ArrayList<>();
        for (JsonNode n : items) {
            if (n == null || !n.isObject()) {
                continue;
            }
            out.add(new AssistantSubagentTodoItemVo(
                n.path("content").asText(""),
                n.path("status").asText(""),
                n.path("priority").asText("")));
        }
        return out;
    }

    private static AssistantSubagentEditedFileVo parseFileEdit(String json) {
        JsonNode root = readTree(json);
        if (root == null || !root.isObject()) {
            return null;
        }
        String path = root.path("path").asText("");
        if (path.isBlank()) {
            return null;
        }
        int added = root.path("added").asInt(0);
        int removed = root.path("removed").asInt(0);
        int version = root.path("version").asInt(1);
        List<AssistantSubagentDiffLineVo> diff = new ArrayList<>();
        JsonNode lines = root.get("diff");
        if (lines != null && lines.isArray()) {
            for (JsonNode line : lines) {
                if (diff.size() >= 12) {
                    break;
                }
                if (line == null || !line.isObject()) {
                    continue;
                }
                String type = line.path("type").asText("same");
                if (!"add".equals(type) && !"del".equals(type) && !"same".equals(type)) {
                    type = "same";
                }
                diff.add(new AssistantSubagentDiffLineVo(type, line.path("text").asText("")));
            }
        }
        return new AssistantSubagentEditedFileVo(path, added, removed, version, diff);
    }

    private static JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }
}
