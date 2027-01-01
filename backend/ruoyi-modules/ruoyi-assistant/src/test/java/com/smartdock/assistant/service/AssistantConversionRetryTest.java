package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.controller.AssistantConversionController;
import com.smartdock.assistant.controller.AssistantConversionInternalController;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversionTask;
import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.engine.conversion.ConversionQueuePort;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantConversionSettingMapper;
import com.smartdock.assistant.mapper.AssistantConversionTaskMapper;
import com.smartdock.assistant.mapper.AssistantConversionWorkerMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.apache.ibatis.session.Configuration;
import org.dromara.common.json.config.JacksonConfig;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Q5-1：通过真实 MVC 路由验长编号、取消后重试和同一工人两次认领。只替换数据源和队列。 */
@Tag("local")
class AssistantConversionRetryTest {
    private static final String ROOT = "/assistant/conversion";
    private static final String INTERNAL = ROOT + "/internal";
    private static final String TENANT = "000001";
    private static final String THREAD = "slides";
    private static final long USER = 7L;
    private static final String WORKER = "w".repeat(128);
    private final ObjectMapper json = new ObjectMapper().registerModule(new JacksonConfig().registerJavaTimeModule());
    private final ConversionQueuePort queue = mock(ConversionQueuePort.class);
    private final AssistantConversionTask row = new AssistantConversionTask();
    private final AssistantConversionTaskMapper tasks = mock(AssistantConversionTaskMapper.class);
    private AssistantConversionService service;
    private MockMvc mvc;
    private Path dir;

    @BeforeEach
    void setUp(@TempDir Path base) throws Exception {
        var conversations = mock(AssistantConversationMapper.class);
        var own = new AssistantConversation();
        own.setUserId(USER);
        when(conversations.selectByThread(TENANT, THREAD)).thenReturn(own);
        var workers = mock(AssistantConversionWorkerMapper.class);
        when(workers.countAlive(any())).thenReturn(1L);
        var manager = mock(WorkspaceManager.class);
        when(manager.getWorkspace()).thenReturn(base);
        dir = new WorkspaceStore(base, TENANT, USER, THREAD).sessionDir();
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("brief.ppt"), "ppt");
        row.setId(42L);
        row.setUserId(USER);
        row.setTenantId(TENANT);
        row.setThreadId(THREAD);
        row.setSourcePath("brief.ppt");
        row.setSourceName("brief.ppt");
        row.setSourceBytes(3L);
        row.setTargetFormat("pdf");
        row.setAttempts(1);
        row.setMaxAttempts(3);
        row.setStatus("CANCELED");
        row.setCreateTime(LocalDateTime.of(2026, 12, 31, 8, 0));
        row.setUpdateTime(row.getCreateTime().plusSeconds(5));
        when(tasks.selectOneIgnore(any())).thenReturn(row);
        when(tasks.lockForCompletion(any())).thenReturn(row);
        when(tasks.listThread(TENANT, USER, THREAD)).thenReturn(List.of(row));
        service = new AssistantConversionService(tasks, workers, mock(AssistantConversionSettingMapper.class),
            conversations, queue, manager, true, 120, 3, 60);
        mvc = MockMvcBuilders.standaloneSetup(new AssistantConversionController(service),
                new AssistantConversionInternalController(service, "test"))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(json)).build();
    }

    @Test
    void retryStatementRequiresOwnerAndEndedStatusAndKeepsTheHistory() {
        Configuration configuration = new Configuration();
        configuration.addMapper(AssistantConversionTaskMapper.class);
        String mapper = AssistantConversionTaskMapper.class.getName() + ".";
        // 即便 userId 缺失，也不能省略归属谓词变成管理员写入。
        var retry = configuration.getMappedStatement(mapper + "retry").getBoundSql(Map.of("tenantId", TENANT, "id", 42L));
        assertThat(retry.getSql().replaceAll("\\s+", ""))
            .contains("WHEREid=?ANDtenant_id=?ANDuser_id=?", "statusIN('FAILED','CANCELED')", "del_flag='0'",
                "update_timeISNOTDISTINCTFROM?", "max_attempts=attempts+?")
            .doesNotContain("attempts=0", "create_time=", "idempotency_key=");
        assertThat(retry.getParameterMappings()).extracting(p -> p.getProperty())
            .containsExactly("maxAttempts", "id", "tenantId", "userId", "updateTime");
        String admin = configuration.getMappedStatement(mapper + "retryAdmin").getBoundSql(Map.of()).getSql();
        assertThat(admin).contains("tenant_id=?", "status='FAILED'", "attempts=0").doesNotContain("CANCELED");
        for (String name : List.of("markDone", "markFailed", "renewLease")) {
            String sql = configuration.getMappedStatement(mapper + name).getBoundSql(Map.of()).getSql();
            assertThat(sql).as(name).contains("WHERE id=? AND status='RUNNING' AND lease_owner=? AND del_flag='0'");
        }
        assertThat(configuration.getMappedStatement(mapper + "lockForCompletion").getBoundSql(Map.of()).getSql())
            .contains("WHERE id=?", "FOR UPDATE");
    }

    @Test
    void nullUserCannotBecomeAdminAndOtherOwnersCannotPublish() {
        assertThrows(ConversionException.class, () -> service.retryOwn(TENANT, null, 42L));
        assertThrows(ConversionException.class, () -> service.retryOwn("000002", USER, 42L));
        assertThrows(ConversionException.class, () -> service.retryOwn(TENANT, USER + 1, 42L));
        verify(tasks, never()).retry(any(), any(), any(), anyInt(), any());
        verify(tasks, never()).retryAdmin(any(), any(), anyInt());
        verifyNoInteractions(queue);
    }

    @ParameterizedTest
    @CsvSource({"FAILED", "CANCELED", "RUNNING"})
    void previewFindsOriginalTaskOutsideRecentList(String status) throws Exception {
        row.setStatus(status);
        when(tasks.listThread(TENANT, USER, THREAD)).thenReturn(List.of());
        when(tasks.selectByIdempotency(TENANT, AssistantConversionService.idempotencyKey(TENANT, THREAD, "brief.ppt", "pdf")))
            .thenReturn(row);
        try (var login = mockStatic(LoginHelper.class); var tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT);
            JsonNode result = call(get(ROOT + "/tasks").param("threadId", THREAD).param("path", "brief.ppt")).path("data");
            assertThat(result.size()).isEqualTo(1);
            assertThat(result.get(0).path("status").asText()).isEqualTo(status);
            assertThat(result.get(0).path("id").asLong()).isEqualTo(42L);
            assertThat(call(get(ROOT + "/tasks").param("threadId", THREAD).param("path", "Brief.ppt")).path("data").size()).isZero();
            assertThat(call(get(ROOT + "/tasks").param("threadId", THREAD)).path("data").size()).isZero();
            verifyNoInteractions(queue);
        }
    }

    @Test
    void onlyTheWinnerOfTwoUpdatesOfTheSameSnapshotCanNotifyTheWorker() {
        // 模拟两个请求都读到同一份取消记录。第二次更新时，第一笔已生效。
        when(tasks.retry(TENANT, USER, 42L, 3, row.getUpdateTime())).thenReturn(1, 0);
        service.retryOwn(TENANT, USER, 42L);
        assertThrows(ConversionException.class, () -> service.retryOwn(TENANT, USER, 42L));
        verify(queue).publish(argThat(n -> n.taskId() == 42L && n.attempt() == 1));
    }

    @Test
    void adminUsesTheIndependentFailedOnlyOperation() {
        row.setStatus("FAILED");
        when(tasks.retryAdmin(TENANT, 42L, 3)).thenReturn(1);
        service.adminRetry(42L);
        verify(tasks, never()).retry(any(), any(), any(), anyInt(), any());
        verify(queue).publish(argThat(n -> n.taskId() == 42L));
    }

    @ParameterizedTest
    @CsvSource({"2138630000000000999,FAILED", "2138630000000001301,CANCELED", "42,CANCELED"})
    void retryUsesTheExactIdAndReturnsNoReplacementTask(long id, String status) throws Exception {
        row.setId(id);
        row.setStatus(status);
        when(tasks.retry(TENANT, USER, id, 3, row.getUpdateTime())).thenAnswer(inv -> {
            row.setStatus("QUEUED");
            return 1;
        });
        try (var login = mockStatic(LoginHelper.class); var tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(USER);
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT);
            JsonNode before = call(get(ROOT + "/tasks").param("threadId", THREAD)).path("data").get(0);
            assertThat(before.path("id").asText()).isEqualTo(Long.toString(id));
            assertThat(before.path("id").isTextual()).isEqualTo(id != 42L);
            JsonNode first = call(post(ROOT + "/{id}/retry", id));
            assertThat(first.path("code").asInt()).isEqualTo(200);
            assertThat(first.path("data").isNull()).isTrue();
            JsonNode second = call(post(ROOT + "/{id}/retry", id));
            assertThat(second.path("code").asInt()).isEqualTo(500);
            JsonNode after = call(get(ROOT + "/tasks").param("threadId", THREAD)).path("data").get(0);
            assertThat(after.path("id")).isEqualTo(before.path("id"));
            assertThat(after.path("status").asText()).isEqualTo("QUEUED");
            assertThat(after.path("createTime")).isEqualTo(before.path("createTime"));
            assertThat(after.path("attempts").asInt()).isEqualTo(1);
        }
        verify(tasks, never()).insertOne(any());
        verify(queue).publish(argThat(n -> n.taskId() == id && TENANT.equals(n.tenantId())));
    }

    @Test
    void anOldWorkerMustNotTakeAJobItCannotReturn() throws Exception {
        when(tasks.claimNext(any(), anyString(), any())).thenReturn(row);
        var response = mvc.perform(get(INTERNAL + "/claim").header("X-Converter-Token", "test")
            .param("workerId", WORKER)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(400);
        verify(tasks, never()).claimNext(any(), anyString(), any());
    }

    @Test
    void sameWorkerAndAttemptNumberCannotReuseThePreviousLease() throws Exception {
        when(tasks.claimNext(any(), anyString(), any())).thenAnswer(inv -> {
            row.setStatus("RUNNING");
            row.setLeaseOwner(inv.getArgument(1));
            return row;
        });
        when(tasks.markFailed(eq(42L), anyString(), any(), any(), any(boolean.class))).thenAnswer(inv -> {
            if (!inv.getArgument(1).equals(row.getLeaseOwner())) {
                return null;
            }
            row.setStatus("FAILED");
            row.setLeaseOwner(null);
            return "FAILED";
        });
        String old = claim();
        String oldOwner = row.getLeaseOwner();
        assertThat(call(fail(old)).path("ok").asBoolean()).isTrue();
        // 两轮的 attempt 都为 1，覆盖管理员清零后恰好由同一工人重新领走的情形。
        String current = claim();
        String owner = row.getLeaseOwner();
        assertThat(current).isNotBlank().isNotEqualTo(old);
        assertThat(owner).isNotEqualTo(oldOwner).hasSizeLessThanOrEqualTo(128);
        when(tasks.renewLease(eq(42L), eq(owner), any())).thenReturn(1);
        when(tasks.markDone(eq(42L), eq(owner), anyString(), any())).thenReturn(1);

        var source = mvc.perform(get(INTERNAL + "/42/source").header("X-Converter-Token", "test")
            .param("workerId", WORKER).param("leaseId", current)).andReturn().getResponse();
        assertThat(source.getContentAsString()).isEqualTo("ppt");
        for (var request : List.of(get(INTERNAL + "/42/source").param("workerId", WORKER).param("leaseId", old),
            get(INTERNAL + "/42/source").param("workerId", "other").param("leaseId", current),
            get(INTERNAL + "/42/source").param("workerId", WORKER))) {
            assertThat(mvc.perform(request.header("X-Converter-Token", "test")).andReturn().getResponse().getStatus())
                .isEqualTo(400);
        }
        call(beat(old));
        verify(tasks, never()).renewLease(eq(42L), eq(owner), any());
        assertThat(call(fail(old)).path("ok").asBoolean()).isFalse();
        assertThat(call(upload(old, "%PDF-late")).path("ok").asBoolean()).isFalse();
        assertThat(call(upload(old, "invalid")).path("ok").asBoolean()).isFalse();
        assertThat(dir.resolve("brief-转PDF.pdf")).doesNotExist();
        call(beat(current));
        verify(tasks).renewLease(eq(42L), eq(owner), any());
        assertThat(call(upload(current, "%PDF-new")).path("ok").asBoolean()).isTrue();
        row.setStatus("DONE");
        row.setLeaseOwner(null);
        assertThat(call(upload(old, "%PDF-late")).path("ok").asBoolean()).isFalse();
        assertThat(dir.resolve("brief-转PDF.pdf")).hasContent("%PDF-new");
        assertThat(dir.resolve("brief-转PDF2.pdf")).doesNotExist();
    }

    private String claim() throws Exception {
        return call(get(INTERNAL + "/claim").param("workerId", WORKER).param("leaseAware", "true"))
            .path("task").path("leaseId").asText();
    }

    private MockHttpServletRequestBuilder beat(String lease) throws Exception {
        return post(INTERNAL + "/heartbeat").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(
            Map.of("workerId", WORKER, "status", "BUSY", "currentTaskId", 42L, "leaseId", lease)));
    }

    private MockHttpServletRequestBuilder fail(String lease) throws Exception {
        return post(INTERNAL + "/42/fail").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(
            Map.of("workerId", WORKER, "leaseId", lease, "code", "CONVERT", "message", "late")));
    }

    private MockHttpServletRequestBuilder upload(String lease, String content) {
        return multipart(INTERNAL + "/42/complete").file(new MockMultipartFile("file", "brief.pdf", "application/pdf",
            content.getBytes(StandardCharsets.UTF_8))).param("workerId", WORKER).param("leaseId", lease);
    }

    private JsonNode call(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request.header("X-Converter-Token", "test")).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return json.readTree(body);
    }
}
