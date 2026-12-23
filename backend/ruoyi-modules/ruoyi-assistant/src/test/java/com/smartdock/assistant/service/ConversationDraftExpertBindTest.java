package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 草稿会话绑定专家语义（专家模式一期收紧）：建草稿 / 已有草稿补绑时校验不过一律明确报错、
 * 不写库；已有正式会话未绑专家带 expertId 报「请新建会话后再选择专家」；
 * 已绑不同专家报「会话已绑定的专家不能更换，请新建会话」。
 */
@Tag("local")
class ConversationDraftExpertBindTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long EXPERT_ID = 88L;
    private static final String UNAVAILABLE = "这位专家已不可用，请重新选择";
    private static final String NEED_NEW_THREAD = "请新建会话后再选择专家";
    private static final String CANNOT_CHANGE = "会话已绑定的专家不能更换，请新建会话";

    private final AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);

    private ConversationDraftService service() {
        ConversationDraftService svc = new ConversationDraftService(convMapper,
            mock(com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.class),
            mock(WorkspaceManager.class));
        svc.setExpertService(new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class)));
        return svc;
    }

    private static AssistantSubagentDef expert(String status, String snapshot) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(TENANT);
        d.setSlug("weekly-report");
        d.setPublishStatus(status);
        d.setPublishedSnapshot(snapshot);
        d.setDelFlag("0");
        return d;
    }

    private static AssistantConversation stored(String isDraft, Long expertId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(123L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId("th-1");
        c.setIsDraft(isDraft);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setExpertId(expertId);
        return c;
    }

    private static void assertBindError(Throwable t, int code, String message) {
        assertThat(t).isInstanceOf(ServiceException.class);
        ServiceException e = (ServiceException) t;
        assertThat(e.getCode()).as("code of: %s", e.getMessage()).isEqualTo(code);
        assertThat(e.getMessage()).isEqualTo(message);
    }

    @Test
    void 建草稿_合法expertId随行写入() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null, stored("1", EXPERT_ID));
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));

        service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID);

        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(convMapper).insertDraftIgnore(cap.capture());
        assertThat(cap.getValue().getExpertId()).isEqualTo(EXPERT_ID);
    }

    @Test
    void 建草稿_非法expertId明确报错且不建草稿() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(expert("draft", "{}"));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));

        verify(convMapper, never()).insertDraftIgnore(any());
    }

    @Test
    void 已有草稿补绑_写入expertId() {
        AssistantConversation existing = stored("1", null);
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(existing);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));
        when(convMapper.update(isNull(), any())).thenReturn(1);

        service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID);

        verify(convMapper, never()).insertDraftIgnore(any());
        verify(convMapper).update(isNull(), any());
        assertThat(existing.getExpertId()).isEqualTo(EXPERT_ID);
    }

    @Test
    void 已有草稿已绑专家X又带不同expertId_报不能更换() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(stored("1", 99L));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, CANNOT_CHANGE));

        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 已有正式会话未绑专家带expertId_报请新建会话后再选择专家() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(stored("0", null));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, NEED_NEW_THREAD));

        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 已有会话绑定同一专家_照常放行不再校验() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(stored("1", EXPERT_ID));

        AssistantConversation out = service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID);

        assertThat(out.getExpertId()).isEqualTo(EXPERT_ID);
        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 异主草稿带expertId_按会话无权403且不泄露专家校验结果() {
        AssistantConversation other = stored("1", null);
        other.setUserId(999L);
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(other);

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 403, "会话不存在或无权访问"));

        verify(defMapper, never()).selectByIdTenant(any(), any());
        verify(convMapper, never()).update(any(), any());
    }

    @Test
    void 已有草稿补绑CAS失败_回查已被绑不同专家回409() {
        AssistantConversation existing = stored("1", null);
        when(convMapper.selectByThread(TENANT, "th-1"))
            .thenReturn(existing, stored("1", 99L));
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));
        when(convMapper.update(isNull(), any())).thenReturn(0);

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, CANNOT_CHANGE));
    }

    // ---- 2026-12-22 补：已有草稿校验失败 / CAS 回查仍空 / 项目草稿分支 ----

    @Test
    void 已有草稿补绑_专家不可用400且不更新会话() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(stored("1", null));
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(expert("draft", "{}"));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));

        verify(convMapper, never()).update(any(), any());
        verify(convMapper, never()).insertDraftIgnore(any());
    }

    @Test
    void 已有草稿补绑CAS失败_回查仍为空回409专家绑定失败() {
        AssistantConversation existing = stored("1", null);
        when(convMapper.selectByThread(TENANT, "th-1"))
            .thenReturn(existing, stored("1", null));
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));
        when(convMapper.update(isNull(), any())).thenReturn(0);

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, "专家绑定失败，请刷新后重试"));
    }

    @Test
    void 带folderId建草稿_合法expertId随项目草稿行写入() {
        AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
        when(scopeResolver.resolveByFolder(TENANT, USER, 66L))
            .thenReturn(new WorkspaceScope("wk-proj", null, 66L, false, null));
        ConversationDraftService svc = new ConversationDraftService(convMapper, scopeResolver,
            mock(WorkspaceManager.class));
        svc.setExpertService(new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class)));
        AssistantConversation folderRow = stored("1", EXPERT_ID);
        folderRow.setFolderId(66L);
        when(convMapper.selectByThread(TENANT, "th-proj")).thenReturn(null, folderRow);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));

        AssistantConversation out = svc.ensureDraft(TENANT, USER, "th-proj", 66L, EXPERT_ID);

        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(convMapper).insertProjectDraftIgnore(cap.capture());
        assertThat(cap.getValue().getExpertId()).isEqualTo(EXPERT_ID);
        assertThat(cap.getValue().getFolderId()).isEqualTo(66L);
        assertThat(out.getExpertId()).isEqualTo(EXPERT_ID);
    }

    @Test
    void 带folderId建草稿_非法expertId400且不建行() {
        AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
        when(scopeResolver.resolveByFolder(TENANT, USER, 66L))
            .thenReturn(new WorkspaceScope("wk-proj", null, 66L, false, null));
        ConversationDraftService svc = new ConversationDraftService(convMapper, scopeResolver,
            mock(WorkspaceManager.class));
        svc.setExpertService(new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class)));
        when(convMapper.selectByThread(TENANT, "th-proj")).thenReturn(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(expert("disabled", "{}"));

        assertThatThrownBy(() -> svc.ensureDraft(TENANT, USER, "th-proj", 66L, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));

        verify(convMapper, never()).insertProjectDraftIgnore(any());
        verify(convMapper, never()).insertDraftIgnore(any());
    }

    // ---- 2026-12-22 补：并发首建同一会话，插入被别人抢先后的回查（数据面审查席 P1）----

    @Test
    void 并发首建_插入被抢先_回查到的草稿绑着别的专家_报不能更换() {
        // 两个请求同时建同一会话：插入 ON CONFLICT 不生效的一方回查拿到对方的行，原先直接放行——
        // 请求带专家 A，却成功返回一条绑着专家 B 的会话
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null, stored("1", 99L));
        when(convMapper.insertDraftIgnore(any())).thenReturn(0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, CANNOT_CHANGE));

        verify(convMapper, never()).update(any(), any());
    }

    @Test
    void 并发首建_插入被抢先_回查到的草稿没绑专家_给这条草稿补绑() {
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null, stored("1", null));
        when(convMapper.insertDraftIgnore(any())).thenReturn(0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));
        when(convMapper.update(isNull(), any())).thenReturn(1);

        AssistantConversation out = service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID);

        assertThat(out.getExpertId()).isEqualTo(EXPERT_ID);
        verify(convMapper).update(isNull(), any());
    }

    @Test
    void 并发首建_插入被抢先_回查到的是没绑专家的正式会话_报请新建会话后再选择专家() {
        // 请求自己带的专家是可用的（插入前就校验过），问题出在回查到的行已经是正式会话
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null, stored("0", null));
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, NEED_NEW_THREAD));

        verify(convMapper, never()).update(any(), any());
    }

    @Test
    void 并发首建_插入被抢先_回查到的行属于别人_按会话无权403且不去补绑() {
        // 守卫：补上专家校验后，别人的行仍然按「会话不存在或无权访问」处理，不去动那一行
        AssistantConversation other = stored("1", null);
        other.setUserId(999L);
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null, other);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));

        assertThatThrownBy(() -> service().ensureDraft(TENANT, USER, "th-1", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 403, "会话不存在或无权访问"));

        verify(convMapper, never()).update(any(), any());
    }

    @Test
    void 带folderId并发首建_插入被抢先_回查到的项目草稿绑着别的专家_报不能更换() {
        AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
        when(scopeResolver.resolveByFolder(TENANT, USER, 66L))
            .thenReturn(new WorkspaceScope("wk-proj", null, 66L, false, null));
        ConversationDraftService svc = new ConversationDraftService(convMapper, scopeResolver,
            mock(WorkspaceManager.class));
        svc.setExpertService(new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class)));
        AssistantConversation other = stored("1", 99L);
        other.setFolderId(66L);
        when(convMapper.selectByThread(TENANT, "th-proj")).thenReturn(null, other);
        when(convMapper.insertProjectDraftIgnore(any())).thenReturn(0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(expert("shared", "{\"slug\":\"weekly-report\"}"));

        assertThatThrownBy(() -> svc.ensureDraft(TENANT, USER, "th-proj", 66L, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, CANNOT_CHANGE));

        verify(convMapper, never()).update(any(), any());
    }
}
