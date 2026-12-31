package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.KbCallLogQueryBo;
import com.smartdock.assistant.domain.bo.KbConnectionBo;
import com.smartdock.assistant.domain.vo.KbCallLogPageVo;
import com.smartdock.assistant.domain.vo.KbCallLogSummaryVo;
import com.smartdock.assistant.domain.vo.KbConnectionVo;
import com.smartdock.assistant.domain.vo.KbDocumentListVo;
import com.smartdock.assistant.domain.vo.KbDocumentVo;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbProviderVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import com.smartdock.assistant.service.AssistantKbCallLogService;
import com.smartdock.assistant.service.AssistantKbConnectionService;
import com.smartdock.assistant.service.AssistantKbDocumentService;
import com.smartdock.assistant.service.AssistantKbProviderRegistry;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 知识库控制器契约测试（WP2）：路径 / 权限串（三段式、不新增权限）/ 敏感写接口不记请求体 /
 * 仅做门卫与透传，业务全部在 service。
 */
@Tag("local")
class AssistantKnowledgeControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private AssistantKbConnectionService connectionService;
    private AssistantKbDocumentService documentService;
    private AssistantKbProviderRegistry providerRegistry;
    private AssistantKbCallLogService callLogService;
    private ActiveScopeResolver scopeResolver;
    private AssistantKnowledgeController controller;

    @BeforeEach
    void setUp() {
        connectionService = mock(AssistantKbConnectionService.class);
        documentService = mock(AssistantKbDocumentService.class);
        providerRegistry = mock(AssistantKbProviderRegistry.class);
        callLogService = mock(AssistantKbCallLogService.class);
        scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(new ActiveScopeResolver.Context(
            ActiveScopeResolver.Scope.TENANT, TENANT, USER, false, true));
        controller = new AssistantKnowledgeController(connectionService, documentService,
            providerRegistry, scopeResolver, callLogService);
    }

    @Test
    void annotationContractPathsPermissionsAndNoSecretInOperLog() throws Exception {
        RequestMapping root = AssistantKnowledgeController.class.getAnnotation(RequestMapping.class);
        assertThat(root.value()).containsExactly("/assistant/knowledge");

        var providers = AssistantKnowledgeController.class.getMethod("providers");
        assertThat(providers.getAnnotation(GetMapping.class).value()).containsExactly("/providers");
        assertThat(providers.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        var connection = AssistantKnowledgeController.class.getMethod("connection");
        assertThat(connection.getAnnotation(GetMapping.class).value()).containsExactly("/connection");
        assertThat(connection.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        var save = AssistantKnowledgeController.class.getMethod("saveConnection", KbConnectionBo.class);
        assertThat(save.getAnnotation(PutMapping.class).value()).containsExactly("/connection");
        assertThat(save.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:config");
        Log saveLog = save.getAnnotation(Log.class);
        assertThat(saveLog.isSaveRequestData()).as("保存连接请求体含明文 API Key，禁止进操作日志").isFalse();
        assertThat(saveLog.isSaveResponseData()).isFalse();

        var test = AssistantKnowledgeController.class.getMethod("testConnection", KbConnectionBo.class);
        assertThat(test.getAnnotation(PostMapping.class).value()).containsExactly("/connection/test");
        assertThat(test.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:config");
        assertThat(test.getAnnotation(Log.class).isSaveRequestData()).isFalse();

        var kbs = AssistantKnowledgeController.class.getMethod("knowledgeBases");
        assertThat(kbs.getAnnotation(GetMapping.class).value()).containsExactly("/knowledge-bases");
        SaCheckPermission kbPerm = kbs.getAnnotation(SaCheckPermission.class);
        assertThat(kbPerm.value()).containsExactly("smartdock:assistant:subagent:edit", "smartdock:assistant:config");
        assertThat(kbPerm.mode()).isEqualTo(SaMode.OR);

        var docs = AssistantKnowledgeController.class.getMethod("documents", String.class);
        assertThat(docs.getAnnotation(GetMapping.class).value()).containsExactly("/documents");
        assertThat(docs.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:use");

        var upload = AssistantKnowledgeController.class.getMethod("upload", MultipartFile.class, String.class);
        assertThat(upload.getAnnotation(PostMapping.class).value()).containsExactly("/documents");
        assertThat(upload.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:config");
        assertThat(upload.getAnnotation(Log.class).isSaveRequestData()).isFalse();

        var retry = AssistantKnowledgeController.class.getMethod("retry", Long.class);
        assertThat(retry.getAnnotation(PostMapping.class).value()).containsExactly("/documents/{id}/retry");
        assertThat(retry.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:config");

        var delete = AssistantKnowledgeController.class.getMethod("delete", Long.class);
        assertThat(delete.getAnnotation(DeleteMapping.class).value()).containsExactly("/documents/{id}");
        assertThat(delete.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:config");

        var callLogs = AssistantKnowledgeController.class.getMethod("callLogs",
            Integer.class, Integer.class, String.class, Long.class, String.class, String.class, String.class);
        assertThat(callLogs.getAnnotation(GetMapping.class).value()).containsExactly("/call-logs");
        assertThat(callLogs.getAnnotation(SaCheckPermission.class).value())
            .containsExactly("smartdock:assistant:config");

        // 权限串全部三段式，且不新增权限
        for (var m : AssistantKnowledgeController.class.getDeclaredMethods()) {
            SaCheckPermission p = m.getAnnotation(SaCheckPermission.class);
            if (p == null) {
                continue;
            }
            for (String perm : p.value()) {
                assertThat(perm.split(":")).as("权限串必须三段及以上（同 PermSegmentGuardTest）: " + perm)
                    .hasSizeGreaterThanOrEqualTo(3);
                assertThat(perm).startsWith("smartdock:assistant:");
            }
        }
    }

    @Test
    void delegatesToServicesWithResolvedTenantAndUser() {
        KbConnectionBo bo = new KbConnectionBo("WEKNORA", "n", "http://8.8.8.8", "ws", "sk-x",
            false, 3000, true, List.of("kb-1"), null);
        when(connectionService.getConnection(TENANT)).thenReturn(KbConnectionVo.unconfigured());
        when(connectionService.saveConnection(TENANT, USER, bo)).thenReturn(KbConnectionVo.unconfigured());
        when(connectionService.testConnection(TENANT, USER, bo))
            .thenReturn(new KbTestResultVo(KbTestResultVo.CONNECTED, "ok", 1L));
        when(connectionService.listKnowledgeBases(TENANT, USER))
            .thenReturn(List.of(new KbKnowledgeBaseVo("kb-1", "制度库", 1)));
        when(providerRegistry.listProviders()).thenReturn(List.of());
        KbDocumentVo docVo = new KbDocumentVo(1L, 100L, "kb-1", "doc-1", "a.pdf", "application/pdf",
            10L, "PARSING", null, null, null, "LOCAL", false);
        when(documentService.list(TENANT, USER, "kb-1"))
            .thenReturn(new KbDocumentListVo(List.of(docVo), false, null));
        MockMultipartFile file = new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1});
        when(documentService.upload(TENANT, USER, "kb-1", file)).thenReturn(docVo);
        when(documentService.retry(TENANT, USER, 5L)).thenReturn(docVo);

        assertThat(controller.providers().getData()).isEmpty();
        assertThat(controller.connection().getData().configured()).isFalse();
        assertThat(controller.saveConnection(bo).getData().configured()).isFalse();
        assertThat(controller.testConnection(bo).getData().status()).isEqualTo(KbTestResultVo.CONNECTED);
        assertThat(controller.knowledgeBases().getData()).hasSize(1);
        KbDocumentListVo documents = controller.documents("kb-1").getData();
        assertThat(documents.items()).hasSize(1);
        assertThat(documents.externalUnavailable()).isFalse();
        assertThat(documents.externalMessage()).isNull();
        assertThat(controller.upload(file, "kb-1").getData().id()).isEqualTo(1L);
        assertThat(controller.retry(5L).getData().id()).isEqualTo(1L);
        R<Void> deleted = controller.delete(5L);
        assertThat(deleted.getCode()).isEqualTo(R.SUCCESS);

        verify(connectionService).getConnection(TENANT);
        verify(connectionService).saveConnection(TENANT, USER, bo);
        verify(connectionService).testConnection(TENANT, USER, bo);
        verify(connectionService).listKnowledgeBases(TENANT, USER);
        verify(documentService).list(TENANT, USER, "kb-1");
        verify(documentService).upload(TENANT, USER, "kb-1", file);
        verify(documentService).retry(TENANT, USER, 5L);
        verify(documentService).delete(TENANT, USER, 5L);
        verify(providerRegistry).listProviders();
    }

    @Test
    void callLogsPassesFiltersAndResolvedTenantToService() {
        KbCallLogSummaryVo summary = new KbCallLogSummaryVo(10L, 9L, 90.0,
            10, 10, "2026-12-28", "本地模拟连接自动验收（待部署环境复测）");
        KbCallLogPageVo page = new KbCallLogPageVo(10L, 2, 20, 90, List.of(), summary);
        when(callLogService.page(eq(TENANT), any(KbCallLogQueryBo.class))).thenReturn(page);

        R<KbCallLogPageVo> resp = controller.callLogs(2, 20, "OK", 100L, "年假",
            "2026-12-01", "2026-12-02T10:30:00");

        assertThat(resp.getCode()).isEqualTo(R.SUCCESS);
        assertThat(resp.getData().retentionDays()).isEqualTo(90);
        assertThat(resp.getData().summary().citationHitRate()).isEqualTo(90.0);
        ArgumentCaptor<KbCallLogQueryBo> cap = ArgumentCaptor.forClass(KbCallLogQueryBo.class);
        verify(callLogService).page(eq(TENANT), cap.capture());
        KbCallLogQueryBo sent = cap.getValue();
        assertThat(sent.pageNum()).isEqualTo(2);
        assertThat(sent.pageSize()).isEqualTo(20);
        assertThat(sent.status()).isEqualTo("OK");
        assertThat(sent.connectionId()).isEqualTo(100L);
        assertThat(sent.keyword()).isEqualTo("年假");
        assertThat(sent.from()).isEqualTo("2026-12-01");
        assertThat(sent.to()).isEqualTo("2026-12-02T10:30:00");
    }

    @Test
    void connectionRedactsWorkspaceRefForNonConfigViewerAndKeepsMask() {
        KbConnectionVo vo = new KbConnectionVo(true, 100L, "WEKNORA", "WeKnora", "制度库",
            "http://8.8.8.8:18080", "ws-secret", "API_KEY", "sk-****1234", List.of("kb-1"),
            Map.of("kb-1", "制度库"), 3000, true, false, "CONNECTED", null, "连接成功");
        when(connectionService.getConnection(TENANT)).thenReturn(vo);

        when(scopeResolver.resolve()).thenReturn(new ActiveScopeResolver.Context(
            ActiveScopeResolver.Scope.TENANT, TENANT, USER, false, false));
        KbConnectionVo member = controller.connection().getData();
        assertThat(member.workspaceRef()).isNull();
        assertThat(member.credentialMask()).isEqualTo("sk-****1234");
        assertThat(member.kbNames()).containsEntry("kb-1", "制度库");

        when(scopeResolver.resolve()).thenReturn(new ActiveScopeResolver.Context(
            ActiveScopeResolver.Scope.TENANT, TENANT, USER, false, true));
        assertThat(controller.connection().getData().workspaceRef()).isEqualTo("ws-secret");
    }

    @Test
    void documentsResponseSerializesListVoWithOriginAndReadOnlyContract() throws Exception {
        KbDocumentVo local = new KbDocumentVo(1L, 100L, "kb-1", "ext-1", "a.pdf", "application/pdf",
            10L, "READY", null, null, null, "LOCAL", false);
        KbDocumentVo external = new KbDocumentVo(null, 100L, "kb-1", "ext-2", "b.pdf", null,
            null, "PARSING", null, null, null, "EXTERNAL", true);
        when(documentService.list(TENANT, USER, "kb-1"))
            .thenReturn(new KbDocumentListVo(List.of(local, external), true, "知识库服务暂不可用"));

        R<KbDocumentListVo> resp = controller.documents("kb-1");

        assertThat(resp.getCode()).isEqualTo(R.SUCCESS);
        KbDocumentListVo data = resp.getData();
        assertThat(data.items()).hasSize(2);
        assertThat(data.externalUnavailable()).isTrue();
        assertThat(data.externalMessage()).isEqualTo("知识库服务暂不可用");
        assertThat(data.items().get(0).origin()).isEqualTo("LOCAL");
        assertThat(data.items().get(0).readOnly()).isFalse();
        assertThat(data.items().get(1).origin()).isEqualTo("EXTERNAL");
        assertThat(data.items().get(1).readOnly()).isTrue();

        JsonNode json = new ObjectMapper().valueToTree(data);
        assertThat(json.has("items")).isTrue();
        assertThat(json.get("items").isArray()).isTrue();
        assertThat(json.get("externalUnavailable").asBoolean()).isTrue();
        assertThat(json.get("externalMessage").asText()).isEqualTo("知识库服务暂不可用");
        JsonNode first = json.get("items").get(0);
        List<String> fieldNames = new ArrayList<>();
        first.fieldNames().forEachRemaining(fieldNames::add);
        assertThat(fieldNames).containsExactlyInAnyOrder(
            "id", "connectionId", "kbId", "externalDocId", "fileName", "mimeType", "sizeBytes",
            "uploadStatus", "errorMessage", "createTime", "updateTime", "origin", "readOnly");
        assertThat(first.get("origin").asText()).isEqualTo("LOCAL");
        assertThat(first.get("readOnly").asBoolean()).isFalse();
        JsonNode second = json.get("items").get(1);
        assertThat(second.get("id").isNull()).isTrue();
        assertThat(second.get("origin").asText()).isEqualTo("EXTERNAL");
        assertThat(second.get("readOnly").asBoolean()).isTrue();
    }

}
