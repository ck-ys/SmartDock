package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.domain.gateway.RunStatusGateway;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * {@link RunStatusGateway} 的唯一实现（批 7 · 7B，2026-11-20）。
 *
 * <p>建接口时 run 表 Mapper 还在 legacy（写路径属 7C），本实现是唯一跨线点：只做
 * 「查列表 + 换成集合」，不改查询口径。批 7C-1 后该 Mapper 已搬进新根
 * {@code mapper/AssistantRunMapper}，本实现随之改指向，<b>不再跨线</b>；接口保留是因为
 * 新根 query 服务只认接口、不认具体 mapper。口径自搬移起未变。</p>
 *
 * <p><b>空值语义</b>：{@code null} 与空列表一律返回<b>空集/空 Map、不抛异常</b>（旧实现遇 null 会 NPE；
 * 列表查询按 MyBatis 契约不会返回 null，这里是有意的防御性收口）。两个分支都返回<b>可变</b>
 * {@code HashSet / HashMap}，调用方对返回值增删不会踩 {@code Set.of()} / {@code Map.of()} 的不可变异常
 * （多审 dspro P2-1/P2-5）。</p>
 */
@Component
@RequiredArgsConstructor
public class RunStatusGatewayImpl implements RunStatusGateway {

    private final AssistantRunMapper runMapper;

    @Override
    public Set<String> runningThreadIds(String tenantId, Long userId) {
        List<String> rows = runMapper.selectRunningThreadIds(tenantId, userId);
        return rows == null ? new HashSet<>() : new HashSet<>(rows);
    }

    @Override
    public Map<String, String> latestRunStatusByThreads(String tenantId, Long userId,
                                                         Collection<String> threadIds) {
        Map<String, String> out = new HashMap<>();
        if (threadIds == null || threadIds.isEmpty()) {
            return out;
        }
        // 过滤 null / 空白、去重后再下发，避免 IN 列表里混入无效参数
        List<String> unique = threadIds.stream()
            .filter(Objects::nonNull)
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .distinct()
            .toList();
        if (unique.isEmpty()) {
            return out;
        }
        List<AssistantRun> rows = runMapper.selectLatestByThreads(tenantId, userId, unique);
        if (rows == null) {
            return out;
        }
        for (AssistantRun row : rows) {
            if (row == null || row.getThreadId() == null) {
                continue;
            }
            // 查库时按 trim 后的键下发，回填也用同一个键：两侧口径对称，库里带首尾空格的行不会查得到却对不上
            String key = row.getThreadId().trim();
            if (key.isEmpty()) {
                continue;
            }
            String mapped = mapRunStatus(row.getStatus());
            if (mapped != null) {
                out.put(key, mapped);
            }
        }
        return out;
    }

    @Override
    public Map<String, String> latestRunIdsByThreads(String tenantId, Long userId,
                                                     Collection<String> threadIds) {
        Map<String, String> out = new HashMap<>();
        if (threadIds == null || threadIds.isEmpty()) {
            return out;
        }
        List<String> unique = threadIds.stream()
            .filter(Objects::nonNull)
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .distinct()
            .toList();
        if (unique.isEmpty()) {
            return out;
        }
        List<AssistantRun> rows = runMapper.selectLatestByThreads(tenantId, userId, unique);
        if (rows == null) {
            return out;
        }
        for (AssistantRun row : rows) {
            if (row == null || row.getThreadId() == null || row.getRunId() == null
                || row.getRunId().isBlank()) {
                continue;
            }
            String key = row.getThreadId().trim();
            if (key.isEmpty()) {
                continue;
            }
            out.put(key, row.getRunId().trim());
        }
        return out;
    }

    /** run 表原始状态 → 契约三态（Q7：INTERRUPTED 归 FAILED；未知状态不编造，返回 null 不入 map） */
    private static String mapRunStatus(String status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case "RUNNING" -> "RUNNING";
            case "COMPLETED" -> "SUCCESS";
            case "FAILED", "INTERRUPTED" -> "FAILED";
            default -> null;
        };
    }
}
