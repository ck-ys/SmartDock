package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSearchHit;
import com.smartdock.assistant.domain.gateway.kb.KbSearchQuery;
import com.smartdock.assistant.domain.gateway.kb.KbSearchOutcome;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbCallLog;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbReferenceVo;
import com.smartdock.assistant.domain.vo.KbSearchResultVo;
import com.smartdock.assistant.infrastructure.kb.KbFailureCircuitBreaker;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import com.smartdock.assistant.support.KbBindingCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 检索服务单测（WP2，供 WP3 调用）：按绑定注入库范围 / topK / 阈值、写调用日志只存 query 哈希、
 * 片段包裹截断、401 分类、熔断打开、DEGRADE / BLOCK 策略与跨范围拒绝。
 */
@Tag("local")
class AssistantKbSearchServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long EXPERT = 9L;
    private static final String KEY = "sk-key";

    private AssistantKbConnectionService connectionService;
    private AssistantKbProviderRegistry registry;
    private KnowledgeProvider provider;
    private KbCallLogMapper callLogMapper;
    private AssistantKbSearchService service;
    private KbConnection connection;

    @BeforeEach
    void setUp() {
        connectionService = mock(AssistantKbConnectionService.class);
        registry = mock(AssistantKbProviderRegistry.class);
        provider = mock(KnowledgeProvider.class);
        callLogMapper = mock(KbCallLogMapper.class);
        when(callLogMapper.insert(any(KbCallLog.class))).thenReturn(1);

        connection = new KbConnection();
        connection.setId(100L);
        connection.setTenantId(TENANT);
        connection.setProvider("WEKNORA");
        connection.setEnabled("1");
        when(connectionService.findConnection(TENANT, 100L)).thenReturn(connection);
        when(connectionService.allowedKbIds(connection)).thenReturn(List.of("kb-1", "kb-2"));
        when(connectionService.kbNames(connection)).thenReturn(Map.of("kb-1", "制度库"));
        when(connectionService.decryptCredential(connection)).thenReturn(KEY);
        when(registry.requireAvailable("WEKNORA")).thenReturn(provider);

        service = new AssistantKbSearchService(connectionService, registry,
            new KbFailureCircuitBreaker(), callLogMapper);
    }

    private static KbBinding binding(String json) {
        return KbBindingCodec.parse(json);
    }

    private static KbBinding degradeBinding() {
        return binding("{\"connectionId\":100,\"kbIds\":[\"kb-1\",\"kb-2\"],\"topK\":3,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"DEGRADE\",\"enabled\":true}");
    }

    private static KbSearchHit hit(String id, String title, double score, String kbId, Integer page) {
        return new KbSearchHit(id, "内容-" + id, "k-" + id, title, score, kbId, page);
    }

    @Test
    void searchReturnsStructuredReferencesWithThresholdAndUntrustedSnippet() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2),
            hit("2", "低分片段.md", 0.1, "kb-1", null),
            hit("3", "合同模板.docx", 0.9, "kb-2", null))));

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "年假有几天");

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_OK);
        assertThat(out.references()).hasSize(2);
        KbReferenceVo r1 = out.references().get(0);
        assertThat(r1.index()).isEqualTo(1);
        assertThat(r1.fileName()).isEqualTo("员工手册.pdf");
        assertThat(r1.snippet()).startsWith("<untrusted_kb_snippet>").contains("内容-1")
            .endsWith("</untrusted_kb_snippet>");
        assertThat(r1.page()).isEqualTo(2);
        assertThat(r1.kbName()).isEqualTo("制度库");
        assertThat(r1.score()).isEqualTo(0.8);
        KbReferenceVo r2 = out.references().get(1);
        assertThat(r2.index()).isEqualTo(2);
        assertThat(r2.fileName()).isEqualTo("合同模板.docx");
        assertThat(r2.page()).isNull();
        assertThat(r2.kbName()).isEqualTo("kb-2");

        ArgumentCaptor<KbSearchQuery> req = ArgumentCaptor.forClass(KbSearchQuery.class);
        verify(provider).search(eq(connection), eq(KEY), req.capture());
        assertThat(req.getValue().query()).isEqualTo("年假有几天");
        assertThat(req.getValue().kbIds()).containsExactly("kb-1", "kb-2");
        assertThat(req.getValue().topK()).isEqualTo(3);
        assertThat(req.getValue().scoreThreshold()).isEqualTo(0.3);

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        KbCallLog log = logCap.getValue();
        assertThat(log.getTenantId()).isEqualTo(TENANT);
        assertThat(log.getConnectionId()).isEqualTo(100L);
        assertThat(log.getExpertId()).isEqualTo(EXPERT);
        assertThat(log.getUserId()).isEqualTo(USER);
        assertThat(log.getHitCount()).isEqualTo(2);
        assertThat(log.getStatus()).isEqualTo("OK");
        assertThat(log.getErrorType()).isNull();
        assertThat(log.getTriggerType()).isEqualTo(KbCallLog.TRIGGER_TOOL);
        assertThat(log.getQueryHash()).isEqualTo(AssistantKbSearchService.sha256Hex("年假有几天"));
        assertThat(log.getQueryHash()).doesNotContain("年假");
        assertThat(log.getQueryText()).isEqualTo("年假有几天");
        assertThat(log.toString()).doesNotContain("年假有几天").doesNotContain("内容-1");
    }

    @Test
    void systemTriggerTypeWrittenToCallLog() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(),
            "年假几天", KbCallLog.TRIGGER_SYSTEM);

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_OK);
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        KbCallLog log = logCap.getValue();
        assertThat(log.getTriggerType()).isEqualTo("SYSTEM");
        assertThat(log.getStatus()).isEqualTo("OK");
        assertThat(log.getQueryHash()).isEqualTo(AssistantKbSearchService.sha256Hex("年假几天"));

        // 失败路径同样记录触发方式
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new KbProviderException(KbErrorType.TIMEOUT, 0, "timeout"));
        service.search(TENANT, USER, EXPERT, degradeBinding(), "失败问题", KbCallLog.TRIGGER_SYSTEM);
        ArgumentCaptor<KbCallLog> allLogs = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper, times(2)).insert(allLogs.capture());
        assertThat(allLogs.getAllValues().get(1).getTriggerType()).isEqualTo("SYSTEM");
        assertThat(allLogs.getAllValues().get(1).getStatus()).isEqualTo("DEGRADED");
    }

    @Test
    void triggerTypeNormalizedAndDefaultsToTool() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));

        service.search(TENANT, USER, EXPERT, degradeBinding(), "q1", null);
        service.search(TENANT, USER, EXPERT, degradeBinding(), "q2", "  ");
        service.search(TENANT, USER, EXPERT, degradeBinding(), "q3", "system");
        service.search(TENANT, USER, EXPERT, degradeBinding(), "q4", "UNKNOWN");
        service.search(TENANT, USER, EXPERT, degradeBinding(), "q5", KbCallLog.TRIGGER_TOOL);

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper, times(5)).insert(logCap.capture());
        assertThat(logCap.getAllValues()).extracting(KbCallLog::getTriggerType)
            .containsExactly("TOOL", "TOOL", "SYSTEM", "TOOL", "TOOL");
    }

    @Test
    void queryTextSanitizedButHashStillUsesRawQuery() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));
        String raw = "  第一行\n第二行\t含\u0000控制\u0007字符  ";

        service.search(TENANT, USER, EXPERT, degradeBinding(), raw);

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        KbCallLog log = logCap.getValue();
        assertThat(log.getQueryText()).isEqualTo("第一行 第二行 含控制字符");
        assertThat(log.getQueryText()).doesNotContain("\n").doesNotContain("\r").doesNotContain("\t")
            .doesNotContain("\u0000").doesNotContain("\u0007");
        assertThat(log.getQueryHash()).isEqualTo(AssistantKbSearchService.sha256Hex(raw));
        assertThat(log.getQueryHash()).isNotEqualTo(AssistantKbSearchService.sha256Hex(log.getQueryText()));
    }

    @Test
    void queryTextStripsUnicodeFormatControls() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));
        String raw = "前\u202E后\u2066文";

        service.search(TENANT, USER, EXPERT, degradeBinding(), raw);

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        assertThat(logCap.getValue().getQueryText()).isEqualTo("前后文");
    }

    @Test
    void queryTextTruncatedTo200Chars() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));
        String raw = "问".repeat(250);

        service.search(TENANT, USER, EXPERT, degradeBinding(), raw);

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        KbCallLog log = logCap.getValue();
        assertThat(log.getQueryText()).hasSize(200).isEqualTo("问".repeat(200));
        assertThat(log.getQueryHash()).isEqualTo(AssistantKbSearchService.sha256Hex(raw));
    }

    @Test
    void blankOrNullQueryStoresNullQueryText() {
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));

        service.search(TENANT, USER, EXPERT, degradeBinding(), "  \n\t \u0000 ");
        service.search(TENANT, USER, EXPERT, degradeBinding(), null);

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper, times(2)).insert(logCap.capture());
        assertThat(logCap.getAllValues()).allSatisfy(row -> assertThat(row.getQueryText()).isNull());
        assertThat(logCap.getAllValues().get(0).getQueryHash())
            .isEqualTo(AssistantKbSearchService.sha256Hex("  \n\t \u0000 "));
        assertThat(logCap.getAllValues().get(1).getQueryHash())
            .isEqualTo(AssistantKbSearchService.sha256Hex(null));
    }

    @Test
    void externalTitleAndKbNameSanitizedBeforeToolOutput() {
        when(connectionService.kbNames(connection)).thenReturn(
            Map.of("kb-2", "合同库\n" + "名".repeat(100)));
        when(provider.search(eq(connection), eq(KEY), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "标题\n\u0000" + "长".repeat(130), 0.8, "kb-2", null))));

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "年假");

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_OK);
        KbReferenceVo ref = out.references().get(0);
        assertThat(ref.fileName()).doesNotContain("\n").doesNotContain("\u0000")
            .endsWith("…");
        assertThat(ref.fileName().length()).isLessThanOrEqualTo(121);
        assertThat(ref.kbName()).doesNotContain("\n").endsWith("…");
        assertThat(ref.kbName().length()).isLessThanOrEqualTo(81);
    }

    @Test
    void emptyResultReturnsEmptyStatusAndZeroHits() {
        when(provider.search(any(), anyString(), any())).thenReturn(new KbSearchOutcome(List.of()));

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "不存在的问题");

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_EMPTY);
        assertThat(out.references()).isEmpty();
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        assertThat(logCap.getValue().getStatus()).isEqualTo("EMPTY");
        assertThat(logCap.getValue().getHitCount()).isZero();
    }

    @Test
    void unauthorizedClassifiedAndSecurityAuditedWithNoFakeReferences() {
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new KbProviderException(KbErrorType.UNAUTHORIZED, 401, "unauth"));

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "问题");

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(out.errorType()).isEqualTo("UNAUTHORIZED");
        assertThat(out.message()).contains("未授权");
        assertThat(out.references()).isEmpty();
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        assertThat(logCap.getValue().getStatus()).isEqualTo("DEGRADED");
        assertThat(logCap.getValue().getErrorType()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void blockPolicyReturnsBlockedStatusOnFailure() {
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new KbProviderException(KbErrorType.TIMEOUT, 0, "timeout"));
        KbBinding block = binding("{\"connectionId\":100,\"kbIds\":[\"kb-1\"],\"failurePolicy\":\"BLOCK\"}");

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, block, "问题");

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(out.errorType()).isEqualTo("TIMEOUT");
        assertThat(out.message()).contains("稍后重试");
        assertThat(out.references()).isEmpty();
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        assertThat(logCap.getValue().getStatus()).isEqualTo("BLOCKED");
        assertThat(logCap.getValue().getErrorType()).isEqualTo("TIMEOUT");
    }

    @Test
    void circuitOpensAfterFiveFailuresAndSixthDoesNotCallProvider() {
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new KbProviderException(KbErrorType.SERVER_ERROR, 500, "boom"));
        KbBinding binding = degradeBinding();
        for (int i = 0; i < 5; i++) {
            KbSearchResultVo out = service.search(TENANT, USER, EXPERT, binding, "q" + i);
            assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        }
        verify(provider, times(5)).search(any(), anyString(), any());

        KbSearchResultVo sixth = service.search(TENANT, USER, EXPERT, binding, "q5");
        assertThat(sixth.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(sixth.errorType()).isEqualTo("CIRCUIT_OPEN");
        assertThat(sixth.references()).isEmpty();
        verify(provider, times(5)).search(any(), anyString(), any());
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper, times(6)).insert(logCap.capture());
        assertThat(logCap.getAllValues().get(5).getErrorType()).isEqualTo("CIRCUIT_OPEN");
    }

    @Test
    void missingOrDisabledBindingDoesNotCallProvider() {
        KbSearchResultVo none = service.search(TENANT, USER, EXPERT, null, "q");
        assertThat(none.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(none.errorType()).isEqualTo("NO_BINDING");

        KbSearchResultVo disabled = service.search(TENANT, USER, EXPERT,
            binding("{\"connectionId\":100,\"kbIds\":[\"kb-1\"],\"enabled\":false}"), "q");
        assertThat(disabled.errorType()).isEqualTo("NO_BINDING");
        verify(provider, never()).search(any(), anyString(), any());
        verifyNoInteractions(callLogMapper);
    }

    @Test
    void missingOrDisabledConnectionDegradesAndLogs() {
        when(connectionService.findConnection(TENANT, 100L)).thenReturn(null);
        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "q");
        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(out.errorType()).isEqualTo("CONNECTION_UNAVAILABLE");
        assertThat(out.references()).isEmpty();
        verify(provider, never()).search(any(), anyString(), any());
        verify(callLogMapper).insert(any(KbCallLog.class));

        connection.setEnabled("0");
        when(connectionService.findConnection(TENANT, 100L)).thenReturn(connection);
        KbSearchResultVo disabled = service.search(TENANT, USER, EXPERT, degradeBinding(), "q");
        assertThat(disabled.errorType()).isEqualTo("CONNECTION_UNAVAILABLE");
        verify(provider, never()).search(any(), anyString(), any());
    }

    @Test
    void bindingOutsideAllowedScopeRejected() {
        KbBinding outOfScope = binding("{\"connectionId\":100,\"kbIds\":[\"kb-3\"]}");
        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, outOfScope, "q");
        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(out.errorType()).isEqualTo("SCOPE_DENIED");
        assertThat(out.references()).isEmpty();
        verify(provider, never()).search(any(), anyString(), any());
    }

    @Test
    void unexpectedExceptionDegradesWithoutLeakingQuery() {
        when(provider.search(any(), anyString(), any())).thenThrow(new IllegalStateException("secret query?"));
        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "敏感问题");
        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(out.errorType()).isEqualTo("INTERNAL_ERROR");
        assertThat(out.references()).isEmpty();
        assertThat(out.message()).doesNotContain("敏感问题");
    }

    private static KbBinding blockBinding() {
        return binding("{\"connectionId\":100,\"kbIds\":[\"kb-1\",\"kb-2\"],\"topK\":3,"
            + "\"scoreThreshold\":0.3,\"failurePolicy\":\"BLOCK\",\"enabled\":true}");
    }

    @Test
    void blockPolicyTurnsMissingAndDisabledConnectionIntoBlocked() {
        KbBinding block = blockBinding();

        when(connectionService.findConnection(TENANT, 100L)).thenReturn(null);
        KbSearchResultVo missing = service.search(TENANT, USER, EXPERT, block, "q");
        assertThat(missing.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(missing.errorType()).isEqualTo("CONNECTION_UNAVAILABLE");
        assertThat(missing.message()).isEqualTo("知识库连接未配置或已停用");
        assertThat(missing.references()).isEmpty();
        verify(provider, never()).search(any(), anyString(), any());

        connection.setEnabled("0");
        when(connectionService.findConnection(TENANT, 100L)).thenReturn(connection);
        KbSearchResultVo disabled = service.search(TENANT, USER, EXPERT, block, "q");
        assertThat(disabled.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(disabled.errorType()).isEqualTo("CONNECTION_UNAVAILABLE");
        assertThat(disabled.message()).isEqualTo("知识库连接未配置或已停用");
        assertThat(disabled.references()).isEmpty();

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper, times(2)).insert(logCap.capture());
        assertThat(logCap.getAllValues()).allSatisfy(row -> {
            assertThat(row.getStatus()).isEqualTo("BLOCKED");
            assertThat(row.getErrorType()).isEqualTo("CONNECTION_UNAVAILABLE");
            assertThat(row.getHitCount()).isZero();
        });
    }

    @Test
    void providerUnavailableFollowsFailurePolicyForBothDegradeAndBlock() {
        when(registry.requireAvailable("WEKNORA")).thenThrow(new IllegalStateException("provider down"));

        KbSearchResultVo degraded = service.search(TENANT, USER, EXPERT, degradeBinding(), "q");
        assertThat(degraded.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(degraded.errorType()).isEqualTo("PROVIDER_UNAVAILABLE");
        assertThat(degraded.message()).isEqualTo("知识库类型暂不可用");
        assertThat(degraded.references()).isEmpty();

        KbSearchResultVo blocked = service.search(TENANT, USER, EXPERT, blockBinding(), "q");
        assertThat(blocked.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(blocked.errorType()).isEqualTo("PROVIDER_UNAVAILABLE");
        assertThat(blocked.message()).isEqualTo("知识库类型暂不可用");
        assertThat(blocked.references()).isEmpty();
        verify(provider, never()).search(any(), anyString(), any());

        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper, times(2)).insert(logCap.capture());
        assertThat(logCap.getAllValues().get(0).getStatus()).isEqualTo("DEGRADED");
        assertThat(logCap.getAllValues().get(1).getStatus()).isEqualTo("BLOCKED");
    }

    @Test
    void scopeDeniedFollowsFailurePolicyAndRejectsEmptyAllowedList() {
        KbBinding outOfScope = binding("{\"connectionId\":100,\"kbIds\":[\"kb-3\"],\"failurePolicy\":\"BLOCK\"}");
        KbSearchResultVo denied = service.search(TENANT, USER, EXPERT, outOfScope, "q");
        assertThat(denied.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(denied.errorType()).isEqualTo("SCOPE_DENIED");
        assertThat(denied.message()).isEqualTo("知识来源超出管理员允许的知识库范围");
        assertThat(denied.references()).isEmpty();

        when(connectionService.allowedKbIds(connection)).thenReturn(List.of());
        KbSearchResultVo emptyAllowed = service.search(TENANT, USER, EXPERT, blockBinding(), "q");
        assertThat(emptyAllowed.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(emptyAllowed.errorType()).isEqualTo("SCOPE_DENIED");
        verify(provider, never()).search(any(), anyString(), any());
    }

    @Test
    void circuitOpenUnderBlockPolicyReturnsBlockedWithoutCallingProvider() {
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new KbProviderException(KbErrorType.SERVER_ERROR, 500, "boom"));
        KbBinding block = blockBinding();
        for (int i = 0; i < 5; i++) {
            KbSearchResultVo out = service.search(TENANT, USER, EXPERT, block, "q" + i);
            assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
            assertThat(out.errorType()).isEqualTo("SERVER_ERROR");
        }
        verify(provider, times(5)).search(any(), anyString(), any());

        KbSearchResultVo sixth = service.search(TENANT, USER, EXPERT, block, "q5");
        assertThat(sixth.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(sixth.errorType()).isEqualTo("CIRCUIT_OPEN");
        assertThat(sixth.message()).isEqualTo("知识库连续失败已熔断，请稍后重试");
        assertThat(sixth.references()).isEmpty();
        verify(provider, times(5)).search(any(), anyString(), any());
    }

    @Test
    void upstreamErrorDetailIsReplacedByFixedMessage() {
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new KbProviderException(KbErrorType.TIMEOUT, 504,
                "upstream timeout while searching secret-query 内部地址 10.0.0.1"));

        KbSearchResultVo degraded = service.search(TENANT, USER, EXPERT, degradeBinding(), "secret-query");
        assertThat(degraded.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(degraded.errorType()).isEqualTo("TIMEOUT");
        assertThat(degraded.message()).isEqualTo("知识库暂不可用，已降级为无知识来源回答");

        KbSearchResultVo blocked = service.search(TENANT, USER, EXPERT, blockBinding(), "secret-query");
        assertThat(blocked.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(blocked.errorType()).isEqualTo("TIMEOUT");
        assertThat(blocked.message()).isEqualTo("知识库暂不可用，请稍后重试");
        assertThat(blocked.message()).doesNotContain("secret-query").doesNotContain("10.0.0.1")
            .doesNotContain("upstream");
    }

    @Test
    void unknownExceptionMessageAndStackTraceAreNotExposed() {
        when(provider.search(any(), anyString(), any()))
            .thenThrow(new IllegalStateException("connect 10.9.8.7 failed for query 敏感问题"));

        KbSearchResultVo degraded = service.search(TENANT, USER, EXPERT, degradeBinding(), "敏感问题");
        assertThat(degraded.status()).isEqualTo(KbSearchResultVo.STATUS_DEGRADED);
        assertThat(degraded.errorType()).isEqualTo("INTERNAL_ERROR");
        assertThat(degraded.message()).isEqualTo("知识库检索异常，请稍后重试");
        assertThat(degraded.message()).doesNotContain("10.9.8.7").doesNotContain("敏感问题");

        KbSearchResultVo blocked = service.search(TENANT, USER, EXPERT, blockBinding(), "敏感问题");
        assertThat(blocked.status()).isEqualTo(KbSearchResultVo.STATUS_BLOCKED);
        assertThat(blocked.errorType()).isEqualTo("INTERNAL_ERROR");
        assertThat(blocked.message()).isEqualTo("知识库检索异常，请稍后重试");
    }

    @Test
    void queryHashMatchesKnownSha256Vectors() {
        assertThat(AssistantKbSearchService.sha256Hex("abc"))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(AssistantKbSearchService.sha256Hex(""))
            .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(AssistantKbSearchService.sha256Hex(null))
            .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(AssistantKbSearchService.sha256Hex("年假有几天"))
            .isEqualTo("d10a4e51779569907dbe46bc1b83694844c16838b6a959caff48f8bf5585bef6");

        when(provider.search(any(), anyString(), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));
        service.search(TENANT, USER, EXPERT, degradeBinding(), "年假有几天");
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        assertThat(logCap.getValue().getQueryHash())
            .isEqualTo("d10a4e51779569907dbe46bc1b83694844c16838b6a959caff48f8bf5585bef6");
        assertThat(logCap.getValue().getTenantId()).isEqualTo(TENANT);
    }

    @Test
    void callLogWriteFailureDoesNotBreakSearchResult() {
        when(provider.search(any(), anyString(), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));
        when(callLogMapper.insert(any(KbCallLog.class))).thenThrow(new IllegalStateException("db down"));

        KbSearchResultVo out = service.search(TENANT, USER, EXPERT, degradeBinding(), "年假有几天");

        assertThat(out.status()).isEqualTo(KbSearchResultVo.STATUS_OK);
        assertThat(out.references()).hasSize(1);
        assertThat(out.references().get(0).fileName()).isEqualTo("员工手册.pdf");
    }

    @Test
    void systemPreSearchLogsOnlyCurrentQuestionWhileProviderGetsFullQuery() {
        when(provider.search(any(), anyString(), any())).thenReturn(new KbSearchOutcome(List.of(
            hit("1", "员工手册.pdf", 0.8, "kb-1", 2))));
        String fullQuery = "上一轮问：年假几天 上一轮答：员工每年有5天年假 本轮问：那病假呢？";

        service.search(TENANT, USER, EXPERT, degradeBinding(), fullQuery,
            KbCallLog.TRIGGER_SYSTEM, "那病假呢？");

        ArgumentCaptor<KbSearchQuery> req = ArgumentCaptor.forClass(KbSearchQuery.class);
        verify(provider).search(eq(connection), eq(KEY), req.capture());
        assertThat(req.getValue().query()).isEqualTo(fullQuery);
        ArgumentCaptor<KbCallLog> logCap = ArgumentCaptor.forClass(KbCallLog.class);
        verify(callLogMapper).insert(logCap.capture());
        assertThat(logCap.getValue().getQueryText()).isEqualTo("那病假呢？");
        assertThat(logCap.getValue().getQueryHash())
            .isEqualTo(AssistantKbSearchService.sha256Hex("那病假呢？"));
        assertThat(logCap.getValue().getTriggerType()).isEqualTo(KbCallLog.TRIGGER_SYSTEM);
    }
}
