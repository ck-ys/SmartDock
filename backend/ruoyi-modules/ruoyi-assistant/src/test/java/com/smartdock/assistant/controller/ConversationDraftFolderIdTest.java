package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.service.ConversationDraftService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 草稿端点 folderId 解析（契约 §3.7.1 REST 宽松口径）：字符串 / 数字可解析，空串=普通草稿，
 * 非法串与对象/布尔 400「项目编号不正确」；合法值原样透传 4 参 ensureDraft。
 * 另含 expertId（专家模式一期）：合法值透传 5 参 ensureDraft，空白=未携带，
 * 带了却解析不出 400「专家参数不合法，请重新选择专家」——与首条消息同一口径。
 */
@Tag("local")
class ConversationDraftFolderIdTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final ConversationDraftService draftService = mock(ConversationDraftService.class);
    private final ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
    private final AssistantConversationDraftController controller =
        new AssistantConversationDraftController(draftService, scopeResolver);

    private void scope() {
        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.PERSONAL, TENANT, USER, false, false));
    }

    private static AssistantConversation draft(Long folderId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(11L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId("th-1");
        c.setStatus("ACTIVE");
        c.setIsDraft("1");
        c.setFolderId(folderId);
        return c;
    }

    @Test
    void parseFolderId_空与空白为null_正负零串按原值透传() {
        assertThat(AssistantConversationDraftController.parseFolderId(null)).isNull();
        assertThat(AssistantConversationDraftController.parseFolderId("")).isNull();
        assertThat(AssistantConversationDraftController.parseFolderId("   ")).isNull();
        assertThat(AssistantConversationDraftController.parseFolderId("123")).isEqualTo(123L);
        assertThat(AssistantConversationDraftController.parseFolderId(" 123 ")).isEqualTo(123L);
        // REST 宽松口径：≤0 交给服务层 resolver 报 400（与 forwardedProps 严格解析分入口）
        assertThat(AssistantConversationDraftController.parseFolderId("0")).isEqualTo(0L);
        assertThat(AssistantConversationDraftController.parseFolderId("-1")).isEqualTo(-1L);
        assertThat(AssistantConversationDraftController.parseFolderId("+1")).isEqualTo(1L);
        assertThat(AssistantConversationDraftController.parseFolderId(88)).isEqualTo(88L);
        assertThat(AssistantConversationDraftController.parseFolderId(88L)).isEqualTo(88L);
        // 数值只接受整数值：12.0 就是 12；小数不许静默截断（契约 §2.8.3 口径）
        assertThat(AssistantConversationDraftController.parseFolderId(12.0d)).isEqualTo(12L);
    }

    @Test
    void parseFolderId_非整数数字一律400不静默截断() {
        for (Object raw : List.of(1.5d, 1.5f, new java.math.BigDecimal("1.5"))) {
            assertThatThrownBy(() -> AssistantConversationDraftController.parseFolderId(raw))
                .as("输入=" + raw)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
    }

    @Test
    void parseFolderId_非法类型与溢出串一律400项目编号不正确() {
        List<Object> bad = List.of("abc", "1.5", "9223372036854775808", true, List.of(1L),
            Map.of("id", 1L), new Object());
        for (Object raw : bad) {
            assertThatThrownBy(() -> AssistantConversationDraftController.parseFolderId(raw))
                .as("输入=" + raw)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("项目编号不正确");
                });
        }
    }

    @Test
    void 端点body字符串folderId_透传给四参ensureDraft() {
        scope();
        AssistantConversation expected = draft(88L);
        when(draftService.ensureDraft(TENANT, USER, "th-1", 88L)).thenReturn(expected);

        R<AssistantConversation> r = controller.draft(Map.of("threadId", "th-1", "folderId", " 88 "), null);

        assertThat(r.getCode()).isEqualTo(200);
        assertThat(r.getData()).isSameAs(expected);
        verify(draftService).ensureDraft(TENANT, USER, "th-1", 88L);
    }

    @Test
    void 端点body数字folderId_透传_缺省与空串传null() {
        scope();
        AssistantConversation expected = draft(88L);
        when(draftService.ensureDraft(TENANT, USER, "th-1", 88L)).thenReturn(expected);
        when(draftService.ensureDraft(TENANT, USER, "th-1", null)).thenReturn(expected);

        controller.draft(Map.of("threadId", "th-1", "folderId", 88), null);
        controller.draft(Map.of("threadId", "th-1"), null);
        controller.draft(Map.of("threadId", "th-1", "folderId", "  "), null);

        ArgumentCaptor<Long> cap = ArgumentCaptor.forClass(Long.class);
        verify(draftService, org.mockito.Mockito.times(3)).ensureDraft(
            org.mockito.ArgumentMatchers.eq(TENANT), org.mockito.ArgumentMatchers.eq(USER),
            org.mockito.ArgumentMatchers.eq("th-1"), cap.capture());
        assertThat(cap.getAllValues()).containsExactly(88L, null, null);
    }

    @Test
    void 端点body非法folderId_400且不调服务层() {
        scope();

        assertThatThrownBy(() -> controller.draft(Map.of("threadId", "th-1", "folderId", "abc"), null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(e.getMessage()).isEqualTo("项目编号不正确");
            });
        assertThatThrownBy(() -> controller.draft(Map.of("threadId", "th-1", "folderId", Map.of("x", 1)), null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(draftService);
    }

    @Test
    void 端点folderId非空时仍保留threadId回退请求头行为() {
        scope();
        AssistantConversation expected = draft(88L);
        when(draftService.ensureDraft(TENANT, USER, "header-th", 88L)).thenReturn(expected);

        R<AssistantConversation> r = controller.draft(Map.of("folderId", "88"), "header-th");

        assertThat(r.getData()).isSameAs(expected);
        verify(draftService).ensureDraft(TENANT, USER, "header-th", 88L);
        verify(draftService, never()).ensureDraft(anyString(), anyLong(), anyString());
    }

    // ===== expertId（专家模式一期，2026-12-22 收紧：与首条消息同一口径） =====

    @Test
    void 端点body合法expertId_透传五参ensureDraft_缺省与空白走四参() {
        scope();
        AssistantConversation expected = draft(88L);
        when(draftService.ensureDraft(TENANT, USER, "th-1", null, 88L)).thenReturn(expected);
        when(draftService.ensureDraft(TENANT, USER, "th-1", null)).thenReturn(expected);

        controller.draft(Map.of("threadId", "th-1", "expertId", " 88 "), null);
        controller.draft(Map.of("threadId", "th-1", "expertId", 88L), null);
        controller.draft(Map.of("threadId", "th-1", "expertId", 88.0d), null);
        controller.draft(Map.of("threadId", "th-1", "expertId", ""), null);
        controller.draft(Map.of("threadId", "th-1", "expertId", "  "), null);
        controller.draft(Map.of("threadId", "th-1"), null);

        verify(draftService, org.mockito.Mockito.times(3)).ensureDraft(TENANT, USER, "th-1", null, 88L);
        verify(draftService, org.mockito.Mockito.times(3)).ensureDraft(TENANT, USER, "th-1", null);
    }

    // ---- 2026-12-22 补：漏网输入（数组 / 对象 / 科学计数 / 溢出 / 特殊浮点）/ 宽松数字串 ----

    @Test
    void 端点body非法expertId漏网输入_科学计数溢出特殊浮点与数组一律400() {
        scope();
        List<Object> bad = List.of("1e3", "9223372036854775808", "-9223372036854775809",
            new java.math.BigDecimal("1e30"), Double.NaN, Double.POSITIVE_INFINITY, new Object[0]);
        for (Object raw : bad) {
            assertThatThrownBy(() -> controller.draft(Map.of("threadId", "th-1", "expertId", raw), null))
                .as("expertId=" + raw)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("专家参数不合法，请重新选择专家");
                });
        }
        verifyNoInteractions(draftService);
    }

    @Test
    void 端点bodyexpertId带正号与前导零_当前按Long宽松解析透传() {
        // 记录现行口径：ExpertIdParser 用 Long.parseLong，接受 "+5" 与 "088"（见 F2 报告观察项）
        scope();
        AssistantConversation expected = draft(88L);
        when(draftService.ensureDraft(TENANT, USER, "th-1", null, 5L)).thenReturn(expected);
        when(draftService.ensureDraft(TENANT, USER, "th-1", null, 88L)).thenReturn(expected);

        controller.draft(Map.of("threadId", "th-1", "expertId", "+5"), null);
        controller.draft(Map.of("threadId", "th-1", "expertId", "088"), null);

        verify(draftService).ensureDraft(TENANT, USER, "th-1", null, 5L);
        verify(draftService).ensureDraft(TENANT, USER, "th-1", null, 88L);
    }

    @Test
    void 端点body非法expertId_400且不调服务层_不静默建成普通会话() {
        scope();
        // 界面显示「已选专家」而会话按普通会话跑，是最难被发现的一种错：带了但解析不出就拒绝
        List<Object> bad = List.of("abc", "0", "-1", "1.5", 88.5d, true, List.of(1L), Map.of("id", 1L));
        for (Object raw : bad) {
            assertThatThrownBy(() -> controller.draft(Map.of("threadId", "th-1", "expertId", raw), null))
                .as("expertId=" + raw)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                    assertThat(e.getMessage()).isEqualTo("专家参数不合法，请重新选择专家");
                });
        }
        verifyNoInteractions(draftService);
    }
}
