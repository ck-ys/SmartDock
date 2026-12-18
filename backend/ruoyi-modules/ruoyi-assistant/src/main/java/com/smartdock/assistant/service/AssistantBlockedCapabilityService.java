package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantBlockedCapability;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.vo.BlockedCapabilityStatsVo;
import com.smartdock.assistant.domain.vo.BlockedCapabilityNeedVo;
import com.smartdock.assistant.mapper.AssistantBlockedCapabilityMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 被挡能力登记与统计（三张板并行 Q2，2026-12-17）。
 *
 * <p><b>登记</b>：模型工具 {@code report_blocked_capability} 调 {@link #recordFromTool}（source=tool），
 * 用户点「我需要这个能力」调 {@link #recordFromButton}（source=button）。state 只记 A（运行环境未开启）
 * 或 B（已开启但检测未通过）；运行环境当前可用（C）时按钮不写库、返回 recorded=false。
 * 同一用户同一会话 60 秒内重复点按钮只记一条（返回 ok/recorded=true 幂等）。</p>
 *
 * <p><b>归属</b>：按钮接口的 threadId 必须能在当前租户查到会话行且 {@code user_id} 是本人，
 * 否则一律 404「会话不存在或无权访问」——不告诉调用方这个 thread 是谁的（防探测）。</p>
 *
 * <p><b>统计</b>：{@link #stats} 只给管理员看。平台超管（由控制器判定后传 crossTenant=true）看全租户聚合；
 * 租户管理员只统计本租户（todayCount=tenantTodayCount，byDay/byTenant 也只含本租户）。
 * 时间边界与入库时间都用 GMT+8 墙上时间（{@link LocalDateTime}），不依赖 DB 会话时区。
 * 按租户聚合时 SQL LEFT JOIN {@code sys_tenant} 取企业名，取不到回退 tenantId，不报错。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantBlockedCapabilityService {

    /** 登记来源：模型工具 */
    public static final String SOURCE_TOOL = "tool";
    /** 登记来源：用户按钮 */
    public static final String SOURCE_BUTTON = "button";
    /** 挡在 A 档：运行环境未开启 */
    public static final String STATE_A = "A";
    /** 挡在 B 档：已开启但检测未通过 */
    public static final String STATE_B = "B";
    /** 状态 C：运行环境可用（不登记） */
    public static final String STATE_C = "C";
    /** 按钮去重窗口（秒）：同一用户同一会话 1 分钟内只记一条 */
    public static final int BUTTON_DEDUPE_SECONDS = 60;
    /** need_text 列宽上限（工具侧另限 200 字，这里兜底 500） */
    public static final int MAX_NEED_CHARS = 500;
    /** 工具没填需求摘要时的兜底文案 */
    static final String DEFAULT_NEED = "用户想做的事需要运行环境";
    /** 按钮没传 need 且本会话没有任何登记时的兜底文案（契约原文） */
    static final String DEFAULT_BUTTON_NEED = "用户点了需要这个能力";
    /** 统计窗口默认天数 / 最大天数（契约：默认 7，最大 90） */
    public static final int DEFAULT_DAYS = 7;
    public static final int MAX_DAYS = 90;
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AssistantBlockedCapabilityMapper mapper;
    private final AssistantConversationMapper conversationMapper;
    private final AssistantRuntimeService runtimeService;

    // ---------------------------------------------------------------- 登记

    /**
     * 模型工具登记（source=tool，state=A/B）。写库失败直接抛出——由工具层捕获并转成 recorded=false，
     * 不让模型因为登记失败而崩掉；真实运行时这条链路必须落库。
     */
    public void recordFromTool(String tenantId, Long userId, String threadId, String needText, String state) {
        String normalized = normalizeState(state);
        if (normalized == null) {
            throw new IllegalArgumentException("被挡登记 state 只能是 A 或 B");
        }
        insert(tenantId, userId, threadId, needText == null || needText.isBlank() ? DEFAULT_NEED : needText,
            normalized, SOURCE_TOOL, LocalDateTime.now(ZONE));
    }

    /**
     * 用户点「我需要这个能力」（source=button）：state 取当前运行环境状态（A/B）；
     * 当前可用（C）不写库返回 ok=true/recorded=false；同一用户同一会话 60 秒内重复点击只记一条。
     */
    public BlockedCapabilityNeedVo recordFromButton(String tenantId, Long userId, String threadId, String need) {
        return recordFromButton(tenantId, userId, threadId, need, LocalDateTime.now(ZONE));
    }

    /** 同上，时间可注入（单测去重用） */
    BlockedCapabilityNeedVo recordFromButton(String tenantId, Long userId, String threadId, String need,
                                             LocalDateTime now) {
        if (threadId == null || threadId.isBlank()) {
            throw new ServiceException("会话编号不能为空", 400);
        }
        AssistantConversation conv = conversationMapper.selectByThread(tenantId, threadId);
        if (conv == null || !Objects.equals(conv.getUserId(), userId)) {
            throw new ServiceException("会话不存在或无权访问", 404);
        }
        String state = currentState();
        if (STATE_C.equals(state)) {
            return new BlockedCapabilityNeedVo(true, false);
        }
        AssistantBlockedCapability last = mapper.selectLatestButton(tenantId, userId, threadId);
        if (last != null && last.getCreateTime() != null
            && now.isBefore(last.getCreateTime().plusSeconds(BUTTON_DEDUPE_SECONDS))) {
            // 60 秒内已经登记过一条：幂等返回成功，不再写库
            return new BlockedCapabilityNeedVo(true, true);
        }
        String text = resolveButtonNeed(tenantId, userId, threadId, need);
        insert(tenantId, userId, threadId, text, state, SOURCE_BUTTON, now);
        return new BlockedCapabilityNeedVo(true, true);
    }

    /** 纯函数：由运行环境状态推出 A / B / C（与工具侧同口径：没开=A；开了且可用=C；开了没用=B） */
    public static String stateOf(boolean enabled, boolean ready) {
        if (!enabled) {
            return STATE_A;
        }
        return ready ? STATE_C : STATE_B;
    }

    // ---------------------------------------------------------------- 统计

    /** 管台统计（days 默认 7、上限 90）：按租户管理员口径只统计本租户 */
    public BlockedCapabilityStatsVo stats(String tenantId, Integer days) {
        return stats(tenantId, days, false);
    }

    /** 管台统计（days 默认 7、上限 90；crossTenant 只有平台超管为 true） */
    public BlockedCapabilityStatsVo stats(String tenantId, Integer days, boolean crossTenant) {
        return stats(tenantId, days, crossTenant, LocalDateTime.now(ZONE));
    }

    /** 同上，时间可注入（单测今日/按天边界用） */
    BlockedCapabilityStatsVo stats(String tenantId, Integer days, boolean crossTenant, LocalDateTime now) {
        int span = clampDays(days);
        LocalDate today = now.toLocalDate();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime tomorrowStart = today.plusDays(1).atStartOfDay();
        LocalDateTime from = today.minusDays(span - 1L).atStartOfDay();
        LocalDateTime to = tomorrowStart;
        // 租户管理员只统计本租户；平台超管传 null 跨租户聚合
        String scopeTenant = crossTenant ? null : tenantId;

        BlockedCapabilityStatsVo out = new BlockedCapabilityStatsVo();
        out.setTodayCount(mapper.countRange(scopeTenant, todayStart, tomorrowStart));
        out.setTenantTodayCount(mapper.countRange(tenantId, todayStart, tomorrowStart));
        out.setTotal(mapper.countRange(scopeTenant, from, to));

        List<Map<String, Object>> byDay = mapper.countByDay(scopeTenant, from, to);
        if (byDay != null) {
            for (Map<String, Object> row : byDay) {
                String day = text(row, "day");
                if (day == null) {
                    continue;
                }
                out.getByDay().add(new BlockedCapabilityStatsVo.DayCount(day, number(row, "cnt")));
            }
        }
        List<Map<String, Object>> byTenant = crossTenant
            ? mapper.countByTenantAll(from, to)
            : mapper.countByTenantOne(tenantId, from, to);
        if (byTenant != null) {
            for (Map<String, Object> row : byTenant) {
                String tid = text(row, "tenantid");
                if (tid == null) {
                    continue;
                }
                String tname = text(row, "tenantname");
                out.getByTenant().add(new BlockedCapabilityStatsVo.TenantCount(
                    tid, tname == null || tname.isBlank() ? tid : tname, number(row, "cnt")));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- 内部

    private AssistantBlockedCapability insert(String tenantId, Long userId, String threadId, String needText,
                                              String state, String source, LocalDateTime now) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("被挡登记缺少租户编号");
        }
        if (userId == null) {
            throw new IllegalArgumentException("被挡登记缺少用户编号");
        }
        AssistantBlockedCapability row = new AssistantBlockedCapability();
        row.setTenantId(tenantId);
        row.setUserId(userId);
        row.setThreadId(threadId);
        row.setNeedText(cut(needText == null ? "" : needText.trim(), MAX_NEED_CHARS));
        row.setState(state);
        row.setSource(source);
        row.setCreateTime(now);
        mapper.insert(row);
        return row;
    }

    /** 当前运行环境状态：读不到（异常）按 A 处理，不让按钮接口 500 */
    private String currentState() {
        try {
            AssistantRuntimeService.RuntimeVo vo = runtimeService.view();
            if (vo == null) {
                return STATE_A;
            }
            return stateOf(vo.enabled(), vo.ready());
        } catch (Exception e) {
            log.warn("[BlockedCapability] 读运行环境状态失败，按未开启处理: {}", e.getMessage());
            return STATE_A;
        }
    }

    private String resolveButtonNeed(String tenantId, Long userId, String threadId, String need) {
        String text = need == null ? "" : need.trim();
        if (!text.isEmpty()) {
            return cut(text, MAX_NEED_CHARS);
        }
        AssistantBlockedCapability latest = mapper.selectLatest(tenantId, userId, threadId);
        if (latest != null && latest.getNeedText() != null && !latest.getNeedText().isBlank()) {
            return cut(latest.getNeedText().trim(), MAX_NEED_CHARS);
        }
        return DEFAULT_BUTTON_NEED;
    }

    private static String normalizeState(String state) {
        if (state == null) {
            return null;
        }
        String s = state.trim().toUpperCase(Locale.ROOT);
        return STATE_A.equals(s) || STATE_B.equals(s) ? s : null;
    }

    /** 天数：默认 7；夹在 1–90 之间 */
    static int clampDays(Integer days) {
        int d = days == null ? DEFAULT_DAYS : days;
        return Math.max(1, Math.min(MAX_DAYS, d));
    }

    /** 截断到 max 个 UTF-16 单元（不把代理对劈成半个） */
    static String cut(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.length() <= max) {
            return text;
        }
        int end = max;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    /** Map 取值大小写不敏感（PG 列标签小写，mock 可能给别的拼写） */
    private static Object value(Map<String, Object> row, String key) {
        if (row == null || key == null) {
            return null;
        }
        Object direct = row.get(key);
        if (direct != null || row.containsKey(key)) {
            return direct;
        }
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String text(Map<String, Object> row, String key) {
        Object v = value(row, key);
        return v == null ? null : String.valueOf(v);
    }

    private static long number(Map<String, Object> row, String key) {
        Object v = value(row, key);
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v != null) {
            try {
                return Long.parseLong(String.valueOf(v));
            } catch (NumberFormatException ignore) {
                return 0L;
            }
        }
        return 0L;
    }
}
