package com.smartdock.assistant.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会话绑定专家语义（专家模式一期收紧）：校验不过一律明确报业务异常、不写库，不再静默按普通会话继续。
 *
 * <p>1. 新建会话行 / 草稿转正带 expertId：须本租户 + shared + 未删 + 有发布快照，否则
 * 「这位专家已不可用，请重新选择」；2. 已有会话未绑定却带 expertId（非草稿转正）→
 * 「请新建会话后再选择专家」；3. 已有会话已绑专家 X 又带不同 expertId →「会话已绑定的专家不能更换，请新建会话」；
 * 4. expertId 为空完全不碰 expert_id。</p>
 */
@Tag("local")
class AssistantExpertBindTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long EXPERT_ID = 88L;
    private static final String UNAVAILABLE = "这位专家已不可用，请重新选择";
    private static final String NEED_NEW_THREAD = "请新建会话后再选择专家";
    private static final String CANNOT_CHANGE = "会话已绑定的专家不能更换，请新建会话";

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertService service =
        new AssistantExpertService(defMapper, mock(AssistantExpertReviewMapper.class));

    private static AssistantSubagentDef def(String tenantId, String publishStatus, String snapshot) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(tenantId);
        d.setSlug("contract-review");
        d.setPublishStatus(publishStatus);
        d.setPublishedSnapshot(snapshot);
        d.setSnapshotSha256("abc");
        d.setDelFlag("0");
        return d;
    }

    private static void assertBindError(Throwable t, int code, String message) {
        assertThat(t).isInstanceOf(ServiceException.class);
        ServiceException e = (ServiceException) t;
        assertThat(e.getCode()).as("code of: %s", e.getMessage()).isEqualTo(code);
        assertThat(e.getMessage()).isEqualTo(message);
    }

    private ListAppender<ILoggingEvent> attachWarn() {
        Logger logger = (Logger) LoggerFactory.getLogger(AssistantExpertService.class);
        ListAppender<ILoggingEvent> app = new ListAppender<>();
        app.start();
        logger.addAppender(app);
        return app;
    }

    private static AssistantConversation conversation(String threadId, String isDraft, Long expertId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(77L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId(threadId);
        c.setIsDraft(isDraft);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setExpertId(expertId);
        return c;
    }

    // ------------------------------------------------------------------
    // bindExpert 校验
    // ------------------------------------------------------------------

    @Test
    void 合法专家_本租户shared且未删且有快照_返回id_空id返回null() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(TENANT, "shared", "{\"slug\":\"contract-review\"}"));

        assertThat(service.bindExpert(TENANT, EXPERT_ID)).isEqualTo(EXPERT_ID);
        assertThat(service.bindExpert(TENANT, null)).isNull();
    }

    @Test
    void 非shared或快照缺失或别租户或已删_一律明确报业务异常并warn() {
        ListAppender<ILoggingEvent> app = attachWarn();
        try {
            when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(def(TENANT, "draft", "{}"));
            when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(def(TENANT, "pending", "{}"));
            when(defMapper.selectByIdTenant(TENANT, 3L)).thenReturn(def(TENANT, "rejected", "{}"));
            when(defMapper.selectByIdTenant(TENANT, 4L)).thenReturn(def(TENANT, "disabled", "{}"));
            when(defMapper.selectByIdTenant(TENANT, 5L)).thenReturn(def(TENANT, "shared", " "));
            when(defMapper.selectByIdTenant(TENANT, 6L)).thenReturn(null);
            when(defMapper.selectByIdTenant(TENANT, 7L)).thenReturn(def("t2", "shared", "{}"));
            AssistantSubagentDef deleted = def(TENANT, "shared", "{}");
            deleted.setDelFlag("1");
            when(defMapper.selectByIdTenant(TENANT, 8L)).thenReturn(deleted);

            for (long id = 1L; id <= 8L; id++) {
                long target = id;
                assertThatThrownBy(() -> service.bindExpert(TENANT, target))
                    .as("id=%s 不得绑定", target)
                    .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));
            }

            assertThat(app.list).filteredOn(e -> e.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("专家绑定校验未通过"))
                .hasSizeGreaterThanOrEqualTo(8);
        } finally {
            ((Logger) LoggerFactory.getLogger(AssistantExpertService.class)).detachAppender(app);
        }
    }

    // ------------------------------------------------------------------
    // RunLedgerService 绑定语义
    // ------------------------------------------------------------------

    @Test
    void 首建会话_合法专家写入expertId() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation created = conversation("th-1", "0", EXPERT_ID);
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null, created);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(TENANT, "shared", "{\"slug\":\"contract-review\"}"));

        svc.ensureConversation(TENANT, USER, "th-1", "标题", null, EXPERT_ID);

        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(convMapper).insertIgnoreThread(cap.capture());
        assertThat(cap.getValue().getExpertId()).isEqualTo(EXPERT_ID);
    }

    @Test
    void 首建会话_专家不可用明确报错且不建会话() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(TENANT, "draft", "{}"));

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-1", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));

        verify(convMapper, never()).insertIgnoreThread(any());
        verify(convMapper, org.mockito.Mockito.times(1)).selectByThread(eq(TENANT), eq("th-1"));
    }

    @Test
    void 首建会话_专家服务缺失也明确报错不静默降级() {
        AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
        RunLedgerService svc = new RunLedgerService(convMapper,
            mock(com.smartdock.assistant.mapper.AssistantMessageMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantRunMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantRunIssueMapper.class),
            mock(com.smartdock.assistant.support.AssistantPiiFilter.class),
            mock(com.smartdock.assistant.domain.gateway.InstanceIdentityGateway.class),
            mock(MessageWriteService.class),
            mock(com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.class),
            mock(io.agentscope.harness.agent.workspace.WorkspaceManager.class));
        when(convMapper.selectByThread(TENANT, "th-1")).thenReturn(null);

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-1", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));
        verify(convMapper, never()).insertIgnoreThread(any());
    }

    @Test
    void 草稿转正_合法专家补写expertId() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation draft = conversation("th-draft", "1", null);
        when(convMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft);
        when(convMapper.promoteDraft(eq(TENANT), eq(USER), eq("th-draft"), any())).thenReturn(1);
        when(convMapper.update(isNull(), any())).thenReturn(1);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(TENANT, "shared", "{\"slug\":\"contract-review\"}"));

        svc.ensureConversation(TENANT, USER, "th-draft", "标题", null, EXPERT_ID);

        verify(convMapper).promoteDraft(eq(TENANT), eq(USER), eq("th-draft"), any());
        verify(convMapper).update(isNull(), any());
        assertThat(draft.getExpertId()).isEqualTo(EXPERT_ID);
    }

    @Test
    void 草稿转正_专家不可用明确报错且不转正() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation draft = conversation("th-draft", "1", null);
        when(convMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(def(TENANT, "disabled", "{}"));

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-draft", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));

        verify(convMapper, never()).promoteDraft(any(), any(), any(), any());
        verify(convMapper, never()).update(any(), any());
    }

    @Test
    void 已有正式会话未绑定专家却带expertId_报请新建会话后再选择专家() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        when(convMapper.selectByThread(TENANT, "th-old")).thenReturn(conversation("th-old", "0", null));

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-old", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, NEED_NEW_THREAD));

        verify(convMapper, never()).insertIgnoreThread(any());
        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 已有会话绑定专家X又带不同expertId_报不能更换() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        when(convMapper.selectByThread(TENANT, "th-bound")).thenReturn(conversation("th-bound", "0", 99L));

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-bound", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, CANNOT_CHANGE));

        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 已有会话绑定同一专家_照常放行且不再校验() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        when(convMapper.selectByThread(TENANT, "th-same")).thenReturn(conversation("th-same", "0", EXPERT_ID));

        Long id = svc.ensureConversation(TENANT, USER, "th-same", "标题", null, EXPERT_ID);

        assertThat(id).isEqualTo(77L);
        verify(convMapper, never()).insertIgnoreThread(any());
        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 未传expertId不触碰专家服务也不调update() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation created = conversation("th-plain", "0", null);
        when(convMapper.selectByThread(TENANT, "th-plain")).thenReturn(null, created);

        svc.ensureConversation(TENANT, USER, "th-plain", "标题");

        verify(convMapper).insertIgnoreThread(any(AssistantConversation.class));
        verify(convMapper, never()).update(any(), any());
        verify(defMapper, never()).selectByIdTenant(any(), any());
    }

    @Test
    void 会话实体序列化带expertId_前端靠它还原输入区标签() throws Exception {
        // 这里只验「实体 → JSON」这一段（by-thread 接口回给前端的就是这个实体的序列化结果）。
        // 「库里的列 → 实体」那一段由下面 byThread查询是整行select星 守：查询是 SELECT *，新列不会被投影漏掉
        AssistantConversation c = new AssistantConversation();
        c.setId(1L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId("th-by-thread");
        c.setExpertId(EXPERT_ID);

        String json = new ObjectMapper().writeValueAsString(c);

        assertThat(json).contains("\"expertId\":88");
    }

    @Test
    void byThread查询是整行select星_expert_id不会被投影漏掉() throws Exception {
        // 2026-12-22 R3-P2-06：原测试名叫「byThread 返回的会话对象序列化带 expertId」却没碰 byThread；
        // 真正会让标签还原失败的是有人把这条查询改写成显式列清单却漏了 expert_id
        java.nio.file.Path p = java.nio.file.Paths.get("").toAbsolutePath();
        String rel = "src/main/java/com/smartdock/assistant/mapper/AssistantConversationMapper.java";
        String src = null;
        while (p != null && src == null) {
            for (java.nio.file.Path base : java.util.List.of(p.resolve(rel), p.resolve("ruoyi-modules/ruoyi-assistant").resolve(rel))) {
                if (java.nio.file.Files.isRegularFile(base)) {
                    src = java.nio.file.Files.readString(base, java.nio.charset.StandardCharsets.UTF_8);
                    break;
                }
            }
            p = p.getParent();
        }
        assertThat(src).as("找不到 AssistantConversationMapper.java 源码").isNotNull();
        assertThat(src)
            .as("selectByThread 必须保持 SELECT *（或显式带上 expert_id），否则已绑定专家的会话打开后标签还原不出来")
            .containsPattern(
                "@Select\\(\"SELECT \\* FROM assistant_conversation WHERE tenant_id=#\\{tenantId\\} AND thread_id=#\\{threadId\\} AND del_flag='0'\"\\)\\s+AssistantConversation selectByThread");
    }

    // ---- 2026-12-22 补：租户缺失 / 快照 null / 状态大小写 / 草稿转正 CAS 失败分支 ----

    @Test
    void 绑定校验_租户缺失或空白按不可用400并warn() {
        ListAppender<ILoggingEvent> app = attachWarn();
        try {
            for (String t : new String[] {null, "", "  "}) {
                assertThatThrownBy(() -> service.bindExpert(t, EXPERT_ID))
                    .as("tenant=%s", t)
                    .satisfies(e -> assertBindError(e, 400, UNAVAILABLE));
            }
            verify(defMapper, never()).selectByIdTenant(any(), any());
            assertThat(app.list).filteredOn(e -> e.getLevel() == Level.WARN)
                .extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("专家绑定校验未通过(租户缺失)"));
        } finally {
            ((Logger) LoggerFactory.getLogger(AssistantExpertService.class)).detachAppender(app);
        }
    }

    @Test
    void 状态大小写不敏感_shared大写可绑定_快照null不可绑定() {
        when(defMapper.selectByIdTenant(TENANT, 1L))
            .thenReturn(def(TENANT, "SHARED", "{\"slug\":\"contract-review\"}"));
        assertThat(service.bindExpert(TENANT, 1L)).isEqualTo(1L);

        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(def(TENANT, "shared", null));
        assertThatThrownBy(() -> service.bindExpert(TENANT, 2L))
            .satisfies(t -> assertBindError(t, 400, UNAVAILABLE));
    }

    @Test
    void 草稿转正补绑CAS失败_回查已绑不同专家409() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation draft = conversation("th-draft", "1", null);
        AssistantConversation latest = conversation("th-draft", "0", 99L);
        when(convMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft, latest);
        when(convMapper.promoteDraft(eq(TENANT), eq(USER), eq("th-draft"), any())).thenReturn(1);
        when(convMapper.update(isNull(), any())).thenReturn(0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(TENANT, "shared", "{\"slug\":\"contract-review\"}"));

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-draft", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, CANNOT_CHANGE));
    }

    @Test
    void 草稿转正补绑CAS失败_回查仍为空回409专家绑定失败() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation draft = conversation("th-draft", "1", null);
        AssistantConversation latest = conversation("th-draft", "0", null);
        when(convMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft, latest);
        when(convMapper.promoteDraft(eq(TENANT), eq(USER), eq("th-draft"), any())).thenReturn(1);
        when(convMapper.update(isNull(), any())).thenReturn(0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(TENANT, "shared", "{\"slug\":\"contract-review\"}"));

        assertThatThrownBy(() -> svc.ensureConversation(TENANT, USER, "th-draft", "标题", null, EXPERT_ID))
            .satisfies(t -> assertBindError(t, 409, "专家绑定失败，请刷新后重试"));
    }

    @Test
    void 草稿转正补绑CAS失败_回查已绑同一专家放行并补写内存态() {
        RunLedgerService svc = ledgerWithRealService();
        AssistantConversationMapper convMapper = lastConvMapper;
        AssistantConversation draft = conversation("th-draft", "1", null);
        AssistantConversation latest = conversation("th-draft", "0", EXPERT_ID);
        when(convMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft, latest);
        when(convMapper.promoteDraft(eq(TENANT), eq(USER), eq("th-draft"), any())).thenReturn(1);
        when(convMapper.update(isNull(), any())).thenReturn(0);
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID))
            .thenReturn(def(TENANT, "shared", "{\"slug\":\"contract-review\"}"));

        Long id = svc.ensureConversation(TENANT, USER, "th-draft", "标题", null, EXPERT_ID);

        assertThat(id).isEqualTo(77L);
        assertThat(draft.getExpertId()).isEqualTo(EXPERT_ID);
        verify(convMapper).update(isNull(), any());
    }

    // ---- test helpers wiring RunLedgerService with mocked collaborators ----

    private AssistantConversationMapper lastConvMapper;

    private RunLedgerService ledgerWithRealService() {
        AssistantConversationMapper convMapper = mock(AssistantConversationMapper.class);
        lastConvMapper = convMapper;
        RunLedgerService svc = new RunLedgerService(convMapper,
            mock(com.smartdock.assistant.mapper.AssistantMessageMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantRunMapper.class),
            mock(com.smartdock.assistant.mapper.AssistantRunIssueMapper.class),
            mock(com.smartdock.assistant.support.AssistantPiiFilter.class),
            mock(com.smartdock.assistant.domain.gateway.InstanceIdentityGateway.class),
            mock(MessageWriteService.class),
            mock(com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.class),
            mock(io.agentscope.harness.agent.workspace.WorkspaceManager.class));
        svc.setExpertService(service);
        return svc;
    }
}
