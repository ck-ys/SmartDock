package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.RetentionPolicyVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.mission.service.NoticeService;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q20-1 数据保留口径与到期提醒（纯函数 + 画像 mapper 替身）。
 */
@Tag("local")
class RetentionPolicyServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final AssistantConversationMapper conversationMapper = mapperWith(invocation -> List.of());
    private final NoticeService noticeService = mock(NoticeService.class);
    private final RetentionPolicyService service = new RetentionPolicyService(conversationMapper, noticeService);

    @Test
    void 保留口径_固定天数与开关全部下发给前端() {
        RetentionPolicyVo vo = service.currentPolicy();

        assertThat(vo.getMessageRetentionDays()).isEqualTo(90);
        assertThat(vo.getConversationRetentionDays()).isEqualTo(180);
        assertThat(vo.getSessionRetentionDays()).isEqualTo(180);
        assertThat(vo.getActionRetentionDays()).isEqualTo(180);
        assertThat(vo.getWriteAuditRetentionDays()).isEqualTo(180);
        assertThat(vo.getWorkspaceRetentionDays()).isEqualTo(30);
        assertThat(vo.getDraftRetentionDays()).isEqualTo(7);
        assertThat(vo.getRemindBeforeDays()).isEqualTo(7);
        assertThat(vo.getAuditBackupRetentionYears()).isEqualTo(3);
        assertThat(vo.isPinnedExempt()).isTrue();
        assertThat(vo.isDraftExcludedFromList()).isTrue();
        assertThat(vo.isAuditAnonymized()).isTrue();
        assertThat(vo.isAppliesToAllMembers()).isTrue();
        assertThat(vo.isPinnedSessionExempt()).isTrue();
        assertThat(vo.isRemindOnce()).isTrue();
        assertThat(vo.getNonComplianceNotice()).contains("不构成合规认证");
    }

    @Test
    void 到期提醒_逐人幂等发收件箱_跳过缺租户或用户_单条异常不影响其余() {
        Date expire = Date.from(LocalDateTime.of(2026, 12, 20, 10, 0).atZone(ZONE).toInstant());
        Map<String, Object> good = new HashMap<>();
        good.put("tenant_id", "t1");
        good.put("user_id", 7L);
        good.put("expire_at", expire);
        Map<String, Object> missingTenant = new HashMap<>();
        missingTenant.put("tenant_id", null);
        missingTenant.put("user_id", 8L);
        missingTenant.put("expire_at", expire);
        Map<String, Object> missingUser = new HashMap<>();
        missingUser.put("tenant_id", "t1");
        missingUser.put("expire_at", expire);
        Map<String, Object> failing = new HashMap<>();
        failing.put("tenant_id", "t1");
        failing.put("user_id", 9L);
        failing.put("expire_at", expire);
        Map<String, Object> dedup = new HashMap<>();
        dedup.put("tenant_id", "t1");
        dedup.put("user_id", 10L);
        dedup.put("expire_at", expire);
        List<Map<String, Object>> rows = new ArrayList<>(List.of(good, missingTenant, missingUser, failing, dedup));

        when(noticeService.notifyIdem(eq("t1"), eq(7L), eq("RETENTION"), any(), any(),
            isNull(), eq("retention-expiring:t1:7:20261220"), isNull())).thenReturn(true);
        when(noticeService.notifyIdem(eq("t1"), eq(9L), eq("RETENTION"), any(), any(),
            isNull(), any(), isNull())).thenThrow(new RuntimeException("db down"));
        when(noticeService.notifyIdem(eq("t1"), eq(10L), eq("RETENTION"), any(), any(),
            isNull(), eq("retention-expiring:t1:10:20261220"), isNull())).thenReturn(false);

        RetentionPolicyService expiringService = new RetentionPolicyService(
            mapperWith(invocation -> rows), noticeService);
        int sent = expiringService.notifyExpiringSoon();

        assertThat(sent).isEqualTo(1);
        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(noticeService).notifyIdem(eq("t1"), eq(7L), eq("RETENTION"), title.capture(),
            content.capture(), isNull(), eq("retention-expiring:t1:7:20261220"), isNull());
        assertThat(title.getValue()).contains("7 天内");
        assertThat(content.getValue()).contains("180 天").contains("置顶");
        // 缺租户/缺用户的行不发也不抛
        verify(noticeService, org.mockito.Mockito.never()).notifyIdem(isNull(), any(), any(), any(), any(),
            any(), any(), any());
    }

    @Test
    void 到期提醒_超过200候选按游标分页全部处理() {
        Date expire = Date.from(LocalDateTime.of(2026, 12, 20, 10, 0).atZone(ZONE).toInstant());
        List<Map<String, Object>> all = rows("t1", 1, 450, expire);
        List<Object[]> calls = new ArrayList<>();
        AssistantConversationMapper mapper = mapperWith(invocation -> {
            Object[] args = invocation.getArguments();
            calls.add(args.clone());
            if (args.length == 1) {
                return all.stream().limit((Integer) args[0]).toList();
            }
            return page(all, (Integer) args[2], (String) args[3], (Long) args[4]);
        });

        int sent = new RetentionPolicyService(mapper, noticeServiceAcceptingAll()).notifyExpiringSoon();

        assertThat(sent).isEqualTo(450);
        assertThat(calls).hasSize(3);
        assertCall(calls.get(0), null, null);
        assertCall(calls.get(1), "t1", 200L);
        assertCall(calls.get(2), "t1", 400L);
    }

    @Test
    void 到期提醒_已提醒用户不阻塞后续候选() {
        Date expire = Date.from(LocalDateTime.of(2026, 12, 20, 10, 0).atZone(ZONE).toInstant());
        List<Map<String, Object>> all = rows("t1", 1, 250, expire);
        List<Object[]> calls = new ArrayList<>();
        AssistantConversationMapper mapper = mapperWith(invocation -> {
            Object[] args = invocation.getArguments();
            calls.add(args.clone());
            if (args.length == 1) {
                return all.stream().limit((Integer) args[0]).toList();
            }
            return page(all, (Integer) args[2], (String) args[3], (Long) args[4]);
        });
        NoticeService notice = mock(NoticeService.class);
        when(notice.notifyIdem(anyString(), anyLong(), eq("RETENTION"), anyString(), anyString(),
            isNull(), anyString(), isNull()))
            .thenAnswer(invocation -> ((Number) invocation.getArgument(1)).longValue() > 200L);

        int sent = new RetentionPolicyService(mapper, notice).notifyExpiringSoon();

        assertThat(sent).isEqualTo(50);
        assertThat(calls).hasSize(2);
        assertCall(calls.get(1), "t1", 200L);
    }

    @Test
    void 到期提醒_窗口边界复用保留期常量且SQL使用参数占位() throws Exception {
        assertThat(RetentionPolicyService.CONVERSATION_RETENTION_DAYS).isEqualTo(180);
        assertThat(RetentionPolicyService.REMIND_BEFORE_DAYS).isEqualTo(7);
        assertThat(RetentionPolicyService.CONVERSATION_RETENTION_DAYS
            - RetentionPolicyService.REMIND_BEFORE_DAYS).isEqualTo(173);
        Date expire = Date.from(LocalDateTime.of(2026, 12, 20, 10, 0).atZone(ZONE).toInstant());
        List<Map<String, Object>> rows = List.of(row("t1", 7L, expire));
        List<Object[]> calls = new ArrayList<>();
        AssistantConversationMapper mapper = mapperWith(invocation -> {
            calls.add(invocation.getArguments().clone());
            return rows;
        });

        int sent = new RetentionPolicyService(mapper, noticeServiceAcceptingAll()).notifyExpiringSoon();

        assertThat(sent).isEqualTo(1);
        assertThat(calls).hasSize(1);
        assertCall(calls.getFirst(), null, null);

        Method method = AssistantConversationMapper.class.getMethod("selectExpiringSoon",
            int.class, int.class, int.class, String.class, Long.class);
        String sql = String.join("", method.getAnnotation(Select.class).value());
        assertThat(sql).contains("make_interval(days =&gt; #{beforeDays})")
            .contains("make_interval(days =&gt; #{retentionDays})")
            .contains("ORDER BY tenant_id ASC, user_id ASC")
            .contains("#{afterTenantId}")
            .contains("#{afterUserId}")
            .doesNotContain("173 days", "180 days", "INTERVAL '173", "INTERVAL '180");
    }

    @Test
    void 幂等键_按租户用户与到期日规范化() {
        Date d = Date.from(LocalDateTime.of(2026, 12, 20, 23, 30).atZone(ZONE).toInstant());
        assertThat(RetentionPolicyService.dedupKey("t1", 7L, d))
            .isEqualTo("retention-expiring:t1:7:20261220");
        assertThat(RetentionPolicyService.dedupKey("t1", 7L, LocalDate.of(2026, 1, 5)))
            .isEqualTo("retention-expiring:t1:7:20260105");
        assertThat(RetentionPolicyService.dedupKey("t1", 7L, LocalDateTime.of(2026, 3, 9, 1, 0)))
            .isEqualTo("retention-expiring:t1:7:20260309");
        assertThat(RetentionPolicyService.dedupKey("t1", 7L, "2026-12-20T15:00:00Z"))
            .isEqualTo("retention-expiring:t1:7:20261220");
        assertThat(RetentionPolicyService.dedupKey("t1", 7L, null))
            .startsWith("retention-expiring:t1:7:")
            .contains(LocalDate.now(ZONE).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE));
    }

    private static AssistantConversationMapper mapperWith(Answer<Object> selectExpiringSoonAnswer) {
        return mock(AssistantConversationMapper.class, invocation -> {
            if ("selectExpiringSoon".equals(invocation.getMethod().getName())) {
                return selectExpiringSoonAnswer.answer(invocation);
            }
            Class<?> type = invocation.getMethod().getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            return null;
        });
    }

    private static NoticeService noticeServiceAcceptingAll() {
        NoticeService notice = mock(NoticeService.class);
        when(notice.notifyIdem(anyString(), anyLong(), eq("RETENTION"), anyString(), anyString(),
            isNull(), anyString(), isNull())).thenReturn(true);
        return notice;
    }

    private static Map<String, Object> row(String tenantId, Long userId, Date expire) {
        Map<String, Object> row = new HashMap<>();
        row.put("tenant_id", tenantId);
        row.put("user_id", userId);
        row.put("expire_at", expire);
        return row;
    }

    private static List<Map<String, Object>> rows(String tenantId, int from, int count, Date expire) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = from; i < from + count; i++) {
            list.add(row(tenantId, (long) i, expire));
        }
        return list;
    }

    private static List<Map<String, Object>> page(List<Map<String, Object>> all, int batch,
                                                  String afterTenantId, Long afterUserId) {
        return all.stream().filter(r -> {
            String tenant = (String) r.get("tenant_id");
            long user = ((Number) r.get("user_id")).longValue();
            return afterTenantId == null || tenant.compareTo(afterTenantId) > 0
                || (tenant.equals(afterTenantId) && user > afterUserId);
        }).limit(batch).toList();
    }

    private static void assertCall(Object[] call, String afterTenantId, Long afterUserId) {
        assertThat(call).hasSize(5);
        assertThat(call[0]).isEqualTo(RetentionPolicyService.CONVERSATION_RETENTION_DAYS
            - RetentionPolicyService.REMIND_BEFORE_DAYS);
        assertThat(call[1]).isEqualTo(RetentionPolicyService.CONVERSATION_RETENTION_DAYS);
        assertThat(call[2]).isEqualTo(200);
        if (afterTenantId == null) {
            assertThat(call[3]).isNull();
        } else {
            assertThat(call[3]).isEqualTo(afterTenantId);
        }
        if (afterUserId == null) {
            assertThat(call[4]).isNull();
        } else {
            assertThat(call[4]).isEqualTo(afterUserId);
        }
    }
}
