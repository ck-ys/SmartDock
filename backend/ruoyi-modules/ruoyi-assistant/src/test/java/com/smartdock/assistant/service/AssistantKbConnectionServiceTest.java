package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.KbConnectionBo;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSearchQuery;
import com.smartdock.assistant.domain.gateway.kb.ProviderCapabilities;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbConnectionVo;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import com.smartdock.assistant.infrastructure.kb.KbSsrfGuard;
import com.smartdock.assistant.mapper.KbConnectionMapper;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import com.smartdock.assistant.support.KbConnectionTestTicketStore;
import com.smartdock.assistant.support.KbCredentialCipher;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.encrypt.core.EncryptorManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 连接服务单测（WP2）：密钥必填 / 留空沿用旧密文 / 掩码 / 私网确认 / 元数据拒绝 /
 * 测试连接四态 / 成员可读 VO 不含明文与密文 / allowedKbIds 存 config_json。
 */
@Tag("local")
class AssistantKbConnectionServiceTest {

    private static final String TENANT = "t1";
    private static final String KEY_PROP = "kbcredentialkey0123456789abcdef0";
    private static final String PLAIN = "sk-verysecret-abcd1234";

    private KbConnectionMapper mapper;
    private KbDocumentMapper documentMapper;
    private AssistantKbProviderRegistry registry;
    private KnowledgeProvider provider;
    private KbCredentialCipher cipher;
    private AssistantKbConnectionService service;

    @BeforeEach
    void setUp() {
        mapper = mock(KbConnectionMapper.class);
        documentMapper = mock(KbDocumentMapper.class);
        registry = mock(AssistantKbProviderRegistry.class);
        provider = mock(KnowledgeProvider.class);
        cipher = newCipher();
        when(registry.requireAvailable("WEKNORA")).thenReturn(provider);
        when(registry.displayName("WEKNORA")).thenReturn("WeKnora");
        when(mapper.insertConnection(any())).thenReturn(1);
        when(mapper.updateConnection(any())).thenReturn(1);
        service = new AssistantKbConnectionService(mapper, documentMapper, registry, cipher, new KbSsrfGuard());
    }

    private static KbCredentialCipher newCipher() {
        DefaultListableBeanFactory bf = new DefaultListableBeanFactory();
        bf.registerSingleton("encryptorManager", new EncryptorManager("com.no.such.pkg"));
        MockEnvironment env = new MockEnvironment();
        env.setProperty("smartdock.encrypt.kb-credential-key", KEY_PROP);
        return new KbCredentialCipher(bf.getBeanProvider(EncryptorManager.class), env);
    }

    private static KbConnectionBo bo(String baseUrl, String apiKey, Boolean allowPrivate,
                                     List<String> allowedKbIds, Map<String, String> kbNames) {
        return new KbConnectionBo("WEKNORA", "制度库", baseUrl, "ws-a", apiKey, allowPrivate,
            3000, true, allowedKbIds, kbNames);
    }

    private static KbConnection existingRow() {
        KbConnection row = new KbConnection();
        row.setId(100L);
        row.setTenantId(TENANT);
        row.setProvider("WEKNORA");
        row.setDisplayName("旧名称");
        row.setBaseUrl("http://8.8.8.8:18080");
        row.setWorkspaceRef("ws-old");
        row.setAuthType("API_KEY");
        row.setCredentialCiphertext("ENC_oldcipher");
        row.setCredentialMask("sk-****9999");
        row.setConfigJson("{\"allowedKbIds\":[\"kb-1\"],\"kbNames\":{\"kb-1\":\"制度库\"}}");
        row.setTimeoutMs(3000);
        row.setEnabled("1");
        row.setAllowPrivateNetwork("0");
        return row;
    }

    @Test
    void saveNewEncryptsKeyMasksItAndPersistsConfig() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);

        KbConnectionVo vo = service.saveConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080/", PLAIN, false, List.of("kb-1", "kb-1"), Map.of("kb-1", "制度库")));

        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).insertConnection(cap.capture());
        KbConnection saved = cap.getValue();
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getProvider()).isEqualTo("WEKNORA");
        assertThat(saved.getBaseUrl()).isEqualTo("http://8.8.8.8:18080");
        assertThat(saved.getCredentialCiphertext()).startsWith("ENC_").isNotEqualTo(PLAIN);
        assertThat(cipher.decrypt(saved.getCredentialCiphertext())).isEqualTo(PLAIN);
        assertThat(saved.getCredentialMask()).isEqualTo("sk-****1234");
        assertThat(saved.getConfigJson()).contains("\"allowedKbIds\":[\"kb-1\"]").contains("制度库");
        assertThat(saved.getTimeoutMs()).isEqualTo(3000);
        assertThat(saved.getEnabled()).isEqualTo("1");
        assertThat(saved.getAuthType()).isEqualTo("API_KEY");

        assertThat(vo.configured()).isTrue();
        assertThat(vo.credentialMask()).isEqualTo("sk-****1234");
        assertThat(vo.allowedKbIds()).containsExactly("kb-1");
        assertThat(vo.kbNames()).containsEntry("kb-1", "制度库");
        assertThat(vo.toString()).doesNotContain(PLAIN).doesNotContain("ENC_");
    }

    @Test
    void saveNewWithoutKeyRejected() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080", "  ", false, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("API Key");
        verify(mapper, never()).insertConnection(any());
    }

    @Test
    void saveUpdateWithBlankKeyKeepsOldCiphertextAndConfig() {
        KbConnection existing = existingRow();
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(existing);

        KbConnectionBo update = new KbConnectionBo("WEKNORA", "新名称", "http://8.8.8.8:18080", "ws-new",
            "", null, 4000, true, null, null);
        KbConnectionVo vo = service.saveConnection(TENANT, 8L, update);

        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        KbConnection saved = cap.getValue();
        assertThat(saved.getId()).isEqualTo(100L);
        assertThat(saved.getCredentialCiphertext()).isEqualTo("ENC_oldcipher");
        assertThat(saved.getCredentialMask()).isEqualTo("sk-****9999");
        assertThat(saved.getConfigJson()).contains("kb-1").contains("制度库");
        assertThat(saved.getDisplayName()).isEqualTo("新名称");
        assertThat(saved.getTimeoutMs()).isEqualTo(4000);
        assertThat(vo.configured()).isTrue();
        assertThat(vo.credentialMask()).isEqualTo("sk-****9999");
    }

    @Test
    void saveUpdateWithNewKeyReencryptsAndUpdatesMask() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(existingRow());
        String newKey = "sk-newkey-5678";
        service.saveConnection(TENANT, 8L, bo("http://8.8.8.8:18080", newKey, false,
            List.of("kb-2"), Map.of("kb-2", "合同库")));

        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        assertThat(cipher.decrypt(cap.getValue().getCredentialCiphertext())).isEqualTo(newKey);
        assertThat(cap.getValue().getCredentialMask()).isEqualTo("sk-****5678");
        assertThat(cap.getValue().getConfigJson()).contains("kb-2").contains("合同库")
            .doesNotContain("kb-1");
    }

    @Test
    void privateNetworkRequiresConfirmationAndIsAllowedWhenConfirmed() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L,
            bo("http://192.168.3.12:18080", PLAIN, false, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("PRIVATE_NETWORK_CONFIRM_REQUIRED");
        verify(mapper, never()).insertConnection(any());

        KbConnectionVo vo = service.saveConnection(TENANT, 7L,
            bo("http://192.168.3.12:18080", PLAIN, true, null, null));
        assertThat(vo.configured()).isTrue();
        assertThat(vo.allowPrivateNetwork()).isTrue();
        verify(mapper).insertConnection(any());
    }

    @Test
    void cloudMetadataAddressAlwaysBlocked() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L,
            bo("http://169.254.169.254", PLAIN, true, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("SSRF_BLOCKED");
    }

    @Test
    void unavailableProviderRejected() {
        when(registry.requireAvailable("RAGFLOW"))
            .thenThrow(new ServiceException("该知识库类型暂未支持：RAGFlow", 400));
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L,
            new KbConnectionBo("RAGFLOW", "x", "http://8.8.8.8", null, "k", false, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("暂未支持");
    }

    @Test
    void getConnectionReturnsEmptyStateOrMaskedVo() {
        when(mapper.selectByTenant(TENANT)).thenReturn(List.of());
        KbConnectionVo empty = service.getConnection(TENANT);
        assertThat(empty.configured()).isFalse();
        assertThat(empty.credentialMask()).isNull();

        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        row.setCredentialMask(cipher.mask(PLAIN));
        when(mapper.selectByTenant(TENANT)).thenReturn(List.of(row));
        KbConnectionVo vo = service.getConnection(TENANT);
        assertThat(vo.configured()).isTrue();
        assertThat(vo.credentialMask()).isEqualTo("sk-****1234");
        assertThat(vo.toString()).doesNotContain(PLAIN).doesNotContain("ENC_");
        assertThat(vo.allowedKbIds()).containsExactly("kb-1");
        assertThat(vo.kbNames()).containsEntry("kb-1", "制度库");
    }

    @Test
    void testConnectionUsesStoredKeyWhenBlankAndPersistsStatus() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        row.setCredentialMask(cipher.mask(PLAIN));
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.CONNECTED, "连接成功", 12L));

        KbTestResultVo result = service.testConnection(TENANT, 7L,
            new KbConnectionBo("WEKNORA", null, "http://8.8.8.8:18080", null, "", null, null, null, null, null));

        assertThat(result.status()).isEqualTo(KbTestResultVo.CONNECTED);
        ArgumentCaptor<String> keyCap = ArgumentCaptor.forClass(String.class);
        verify(provider).testConnection(any(), keyCap.capture());
        assertThat(keyCap.getValue()).isEqualTo(PLAIN);
        verify(mapper).updateTestStatus(eq(TENANT), eq(100L), eq("CONNECTED"), anyString());
    }

    @Test
    void testConnectionWithoutAnyKeyIsUnconfigured() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        KbTestResultVo result = service.testConnection(TENANT, 7L,
            new KbConnectionBo("WEKNORA", null, "http://8.8.8.8:18080", null, "", null, null, null, null, null));
        assertThat(result.status()).isEqualTo(KbTestResultVo.UNCONFIGURED);
        verify(provider, never()).testConnection(any(), anyString());
    }

    @Test
    void testConnectionMapsUnauthorizedAndRejectsPrivateWithoutConfirm() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.UNAUTHORIZED, "密钥无效或没有检索权限（HTTP 401）", 5L));
        KbTestResultVo result = service.testConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080", PLAIN, false, null, null));
        assertThat(result.status()).isEqualTo(KbTestResultVo.UNAUTHORIZED);

        assertThatThrownBy(() -> service.testConnection(TENANT, 7L,
            bo("http://192.168.3.12:18080", PLAIN, false, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("PRIVATE_NETWORK_CONFIRM_REQUIRED");
    }

    @Test
    void listKnowledgeBasesDecryptsKeyAndCallsProvider() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        when(mapper.selectEnabledByTenant(TENANT)).thenReturn(row);
        when(provider.listKnowledgeBases(any(), anyString()))
            .thenReturn(List.of(new KbKnowledgeBaseVo("kb-1", "制度库", 3)));

        List<KbKnowledgeBaseVo> kbs = service.listKnowledgeBases(TENANT, 7L);

        assertThat(kbs).hasSize(1);
        assertThat(kbs.get(0).name()).isEqualTo("制度库");
        ArgumentCaptor<String> keyCap = ArgumentCaptor.forClass(String.class);
        verify(provider).listKnowledgeBases(any(), keyCap.capture());
        assertThat(keyCap.getValue()).isEqualTo(PLAIN);
    }

    @Test
    void listKnowledgeBasesMapsSsrfRejectionTo400() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        when(mapper.selectEnabledByTenant(TENANT)).thenReturn(row);
        when(provider.listKnowledgeBases(any(), anyString()))
            .thenThrow(new com.smartdock.assistant.domain.gateway.kb.KbSsrfException(
                com.smartdock.assistant.domain.gateway.kb.KbSsrfException.Code.SSRF_BLOCKED,
                "知识库重定向到了受限地址"));

        assertThatThrownBy(() -> service.listKnowledgeBases(TENANT, 7L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("受限地址")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void listKnowledgeBasesWithoutConnectionRejected() {
        when(mapper.selectEnabledByTenant(TENANT)).thenReturn(null);
        assertThatThrownBy(() -> service.listKnowledgeBases(TENANT, 7L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("尚未配置知识库连接");
    }

    @Test
    void internalFindRequireAndAllowedHelpers() {
        KbConnection row = existingRow();
        when(mapper.selectByIdTenant(TENANT, 100L)).thenReturn(row);
        assertThat(service.findConnection(TENANT, 100L).getId()).isEqualTo(100L);
        assertThat(service.allowedKbIds(row)).containsExactly("kb-1");
        assertThat(service.kbNames(row)).containsEntry("kb-1", "制度库");
        when(mapper.selectByIdTenant(TENANT, 999L)).thenReturn(null);
        assertThat(service.findConnection(TENANT, 999L)).isNull();
        assertThatThrownBy(() -> service.requireEnabledConnection(TENANT, 999L))
            .isInstanceOf(ServiceException.class);
        when(mapper.selectEnabledByTenant(TENANT)).thenReturn(null);
        assertThatThrownBy(() -> service.requireEnabledConnection(TENANT))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void unsupportedProviderRejectedByRealRegistryWithoutFallbackOrPersistence() {
        KnowledgeProvider weknora = mock(KnowledgeProvider.class);
        when(weknora.type()).thenReturn("WEKNORA");
        when(weknora.capabilities())
            .thenReturn(new ProviderCapabilities(true, true, true, true, false, false));
        AssistantKbProviderRegistry realRegistry = new AssistantKbProviderRegistry(List.of(weknora));
        AssistantKbConnectionService realService =
            new AssistantKbConnectionService(mapper, documentMapper, realRegistry, cipher, new KbSsrfGuard());

        for (String providerType : List.of("RAGFLOW", "MAXKB", "LANGCHAIN_CHATCHAT", "QANYTHING", "unknown")) {
            KbConnectionBo request = new KbConnectionBo(providerType, "x", "http://8.8.8.8:18080", null,
                PLAIN, false, 3000, true, null, null);
            assertThatThrownBy(() -> realService.saveConnection(TENANT, 7L, request))
                .as("保存连接不得接受未适配类型 " + providerType)
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("暂未支持");
            assertThatThrownBy(() -> realService.testConnection(TENANT, 7L, request))
                .as("测试连接不得接受未适配类型 " + providerType)
                .isInstanceOf(ServiceException.class)
                .hasMessageContaining("暂未支持");
        }
        verify(mapper, never()).selectByTenantAndProvider(anyString(), anyString());
        verify(mapper, never()).insertConnection(any());
        verify(mapper, never()).updateConnection(any());
        verify(mapper, never()).updateTestStatus(anyString(), anyLong(), anyString(), anyString());
        verify(weknora, never()).testConnection(any(), anyString());

        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        KbConnectionVo defaulted = realService.saveConnection(TENANT, 7L,
            new KbConnectionBo("  ", "默认", "http://8.8.8.8:18080", null, PLAIN, false, 3000, true, null, null));
        assertThat(defaulted.provider()).isEqualTo("WEKNORA");
        verify(mapper).insertConnection(any());
    }

    @Test
    void connectionVoExposesMaskOnlyAndNoSecretOrCipherFields() throws Exception {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        KbConnectionVo vo = service.saveConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080", PLAIN, false, List.of("kb-1"), Map.of("kb-1", "制度库")));

        List<String> components = Arrays.stream(KbConnectionVo.class.getRecordComponents())
            .map(c -> c.getName()).toList();
        assertThat(components).contains("configured", "credentialMask", "allowedKbIds", "kbNames");
        for (String name : components) {
            String lower = name.toLowerCase(Locale.ROOT);
            assertThat(lower)
                .as("连接出参不得暴露密钥 / 密文字段: " + name)
                .doesNotContain("cipher")
                .doesNotContain("plain")
                .doesNotContain("secret")
                .doesNotContain("credentialcipher")
                .doesNotContain("encrypted")
                .doesNotContain("password")
                .doesNotContain("token")
                .doesNotContain("apikey");
        }
        String json = new ObjectMapper().writeValueAsString(vo);
        assertThat(json).contains("\"credentialMask\":\"sk-****1234\"");
        assertThat(json).doesNotContain(PLAIN).doesNotContain("ENC_")
            .doesNotContain("credentialCiphertext").doesNotContain("apiKey").doesNotContain("plainKey");
        assertThat(vo.toString()).doesNotContain(PLAIN).doesNotContain("ENC_");
    }

    @Test
    void findConnectionRejectsNullInputsAndScopesQueriesByTenant() {
        KbConnection otherTenant = existingRow();
        otherTenant.setId(200L);
        otherTenant.setTenantId("t2");
        when(mapper.selectByIdTenant("t2", 200L)).thenReturn(otherTenant);

        assertThat(service.findConnection("t2", 200L).getTenantId()).isEqualTo("t2");
        verify(mapper).selectByIdTenant("t2", 200L);

        assertThat(service.findConnection(null, 100L)).isNull();
        assertThat(service.findConnection(TENANT, null)).isNull();
        assertThat(service.findConnection(null, null)).isNull();
        assertThat(service.findConnectionByTenant(null)).isNull();
        verify(mapper, never()).selectByIdTenant(null, 100L);
        verify(mapper, never()).selectByIdTenant(eq(TENANT), eq((Long) null));
        verify(mapper, never()).selectEnabledByTenant(null);

        KbConnection disabled = existingRow();
        disabled.setId(300L);
        disabled.setEnabled("0");
        when(mapper.selectByIdTenant(TENANT, 300L)).thenReturn(disabled);
        assertThatThrownBy(() -> service.requireEnabledConnection(TENANT, 300L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不存在或已停用");
        assertThatThrownBy(() -> service.requireEnabledConnection(TENANT, (Long) null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("不存在或已停用");
    }

    @Test
    void saveUpdateClearsStaleTestStatusWhenConnectionConfigChangesButKeepsWhenOnlyAllowedListChanges() {
        KbConnection existing = existingRow();
        existing.setLastTestStatus("CONNECTED");
        existing.setLastTestAt(java.time.LocalDateTime.of(2026, 12, 23, 12, 0));
        existing.setLastTestMessage("连接成功");
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(existing);

        // 只改允许的库：连接参数未变，最近测试状态仍有效
        service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", "新名称",
            existing.getBaseUrl(), "ws-old", "", false, 3000, true,
            List.of("kb-2"), Map.of("kb-2", "合同库")));
        ArgumentCaptor<KbConnection> keepCap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(keepCap.capture());
        assertThat(keepCap.getValue().getLastTestStatus()).isEqualTo("CONNECTED");

        // 改地址：必须重新填 Key，旧测试结论失效并清空 last_test_*
        KbConnection existing2 = existingRow();
        existing2.setLastTestStatus("CONNECTED");
        existing2.setLastTestAt(java.time.LocalDateTime.of(2026, 12, 23, 12, 0));
        existing2.setLastTestMessage("连接成功");
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(existing2);
        service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", "新名称",
            "http://1.1.1.1:18080", "ws-old", "sk-new-origin", false, 3000, true, null, null));
        ArgumentCaptor<KbConnection> clearCap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper, org.mockito.Mockito.times(2)).updateConnection(clearCap.capture());
        KbConnection cleared = clearCap.getValue();
        assertThat(cleared.getLastTestStatus()).isNull();
        assertThat(cleared.getLastTestAt()).isNull();
        assertThat(cleared.getLastTestMessage()).isNull();
    }

    @Test
    void changingBaseUrlRejectsBlankKeyForSaveAndTest() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);

        assertThatThrownBy(() -> service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", null,
            "http://1.1.1.1:18080", null, "", false, 3000, true, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("重新填写 API Key");
        assertThatThrownBy(() -> service.testConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", null,
            "http://1.1.1.1:18080", null, "", false, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("重新填写 API Key");
        // 协议不同也算换目标，不能把旧 Key 从 http 发到 https 新地址
        assertThatThrownBy(() -> service.testConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", null,
            "https://8.8.8.8:18080", null, "", false, null, null, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("重新填写 API Key");
        verify(provider, never()).testConnection(any(), anyString());
        verify(mapper, never()).updateConnection(any());
        verify(mapper, never()).updateTestStatus(anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void sameOriginPathChangeKeepsStoredKey() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.CONNECTED, "连接成功", 12L));

        service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", null,
            "http://8.8.8.8:18080/weknora/", null, "", false, 3000, true, null, null));
        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        assertThat(cap.getValue().getBaseUrl()).isEqualTo("http://8.8.8.8:18080/weknora");
        assertThat(cap.getValue().getCredentialCiphertext()).isEqualTo(row.getCredentialCiphertext());

        assertThat(service.sameOrigin("http://8.8.8.8:18080", "http://8.8.8.8:18080/weknora")).isTrue();
        assertThat(service.sameOrigin("http://8.8.8.8:18080", "http://8.8.8.8:18081")).isFalse();
        assertThat(service.sameOrigin("http://8.8.8.8", "http://8.8.8.8:80")).isTrue();
        assertThat(service.sameOrigin("http://8.8.8.8", "https://8.8.8.8")).isFalse();
    }

    @Test
    void testConnectionDoesNotOverwriteStoredStatusWhenTestingDifferentConfig() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        row.setCredentialMask(cipher.mask(PLAIN));
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.CONNECTED, "连接成功", 12L));

        // 地址不同（显式带新 Key）/ 换新密钥 / 同源换工作空间：都只是「试测」，不能覆盖已保存连接的状态
        service.testConnection(TENANT, 7L, new KbConnectionBo("WEKNORA", null,
            "http://1.1.1.1:18080", null, "sk-other-host", null, null, null, null, null));
        service.testConnection(TENANT, 7L, new KbConnectionBo("WEKNORA", null,
            row.getBaseUrl(), null, "sk-other-key", null, null, null, null, null));
        service.testConnection(TENANT, 7L, new KbConnectionBo("WEKNORA", null,
            row.getBaseUrl(), "ws-other", "", null, null, null, null, null));
        verify(mapper, never()).updateTestStatus(anyString(), anyLong(), anyString(), anyString());

        // 与已保存配置一致（沿用旧密钥 / 旧工作空间）才回写状态
        service.testConnection(TENANT, 7L, new KbConnectionBo("WEKNORA", null,
            row.getBaseUrl(), null, "", false, 3000, null, null, null));
        verify(mapper).updateTestStatus(eq(TENANT), eq(100L), eq("CONNECTED"), anyString());
    }

    @Test
    void saveUpdateReportsConflictWhenRowDisappears() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(existingRow());
        when(mapper.updateConnection(any())).thenReturn(0);
        assertThatThrownBy(() -> service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA",
            "新名称", "http://8.8.8.8:18080", "ws-a", "", false, 3000, true, null, null)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
    }

    @Test
    void saveNewRecoversWhenConcurrentInsertHitsDuplicateKey() {
        KbConnection raced = existingRow();
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null, raced);
        when(mapper.insertConnection(any())).thenThrow(new DuplicateKeyException("duplicate key"));

        KbConnectionVo vo = service.saveConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080", PLAIN, false, List.of("kb-1"), Map.of("kb-1", "制度库")));

        assertThat(vo.configured()).isTrue();
        assertThat(vo.id()).isEqualTo(100L);
        verify(mapper, never()).updateTestStatus(anyString(), anyLong(), anyString(), anyString());
        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        assertThat(cap.getValue().getId()).isEqualTo(100L);
    }

    @Test
    void saveNewDuplicateKeyRecoveryPreservesRacedRowDefaults() {
        KbConnection raced = existingRow();
        raced.setDisplayName("先到名称");
        raced.setWorkspaceRef("ws-raced");
        raced.setTimeoutMs(7000);
        raced.setEnabled("0");
        raced.setAllowPrivateNetwork("1");
        raced.setConfigJson("{\"allowedKbIds\":[\"kb-keep\"],\"kbNames\":{\"kb-keep\":\"保留库\"}}");
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null, raced);
        when(mapper.insertConnection(any())).thenThrow(new DuplicateKeyException("duplicate key"));

        service.saveConnection(TENANT, 7L, new KbConnectionBo("WEKNORA", null,
            "http://8.8.8.8:18080", null, PLAIN, null, null, null, null, null));

        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        KbConnection saved = cap.getValue();
        assertThat(saved.getId()).isEqualTo(100L);
        assertThat(saved.getDisplayName()).isEqualTo("先到名称");
        assertThat(saved.getWorkspaceRef()).isEqualTo("ws-raced");
        assertThat(saved.getTimeoutMs()).isEqualTo(7000);
        assertThat(saved.getEnabled()).isEqualTo("0");
        assertThat(saved.getAllowPrivateNetwork()).isEqualTo("1");
        assertThat(saved.getConfigJson()).contains("kb-keep").contains("保留库");
        assertThat(cipher.decrypt(saved.getCredentialCiphertext())).isEqualTo(PLAIN);
    }

    @Test
    void saveUpdateRejectsAddressOrWorkspaceChangeWhenDocumentsExist() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(existingRow());
        when(documentMapper.countByTenantConnection(TENANT, 100L)).thenReturn(1L);

        assertThatThrownBy(() -> service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", "新名称",
            "http://1.1.1.1:18080", "ws-old", PLAIN, false, 3000, true, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("文档台账")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        assertThatThrownBy(() -> service.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", "新名称",
            "http://8.8.8.8:18080", "ws-new", PLAIN, false, 3000, true, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("文档台账");
        verify(mapper, never()).updateConnection(any());
    }

    @Test
    void saveConnectionRejectsOverlongOrQueryFragmentBaseUrl() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        String longUrl = "http://8.8.8.8/" + "a".repeat(500);
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L, bo(longUrl, PLAIN, false, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("500");
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080?x=1", PLAIN, false, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("查询参数");
        assertThatThrownBy(() -> service.saveConnection(TENANT, 7L,
            bo("http://8.8.8.8:18080#frag", PLAIN, false, null, null)))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("查询参数");
        verify(mapper, never()).insertConnection(any());
    }

    @Test
    void listKnowledgeBasesMapsProviderFailureTo502() {
        KbConnection conn = existingRow();
        conn.setCredentialCiphertext(cipher.encrypt(PLAIN));
        when(mapper.selectEnabledByTenant(TENANT)).thenReturn(conn);
        when(provider.listKnowledgeBases(any(), anyString()))
            .thenThrow(new KbProviderException(KbErrorType.SERVER_ERROR, 500, "上游异常"));

        assertThatThrownBy(() -> service.listKnowledgeBases(TENANT, 7L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("知识库服务调用失败")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(502));
    }


    @Test
    void testPassedThenSaveWithValidTicketKeepsConnectedStatus() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        row.setCredentialMask(cipher.mask(PLAIN));
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.CONNECTED, "连接成功", 12L));
        KbConnectionTestTicketStore store = mock(KbConnectionTestTicketStore.class);
        when(store.issue(eq(TENANT), eq(7L), anyString())).thenReturn("ticket-1");
        AssistantKbConnectionService svc = new AssistantKbConnectionService(
            mapper, documentMapper, registry, cipher, new KbSsrfGuard(), store);

        KbConnectionBo testBo = new KbConnectionBo("WEKNORA", null, "http://1.1.1.1:18080", "ws-new",
            "sk-new-key-1234", false, 3000, null, null, null);
        KbTestResultVo result = svc.testConnection(TENANT, 7L, testBo);
        assertThat(result.testTicket()).isEqualTo("ticket-1");
        ArgumentCaptor<String> fpCap = ArgumentCaptor.forClass(String.class);
        verify(store).issue(eq(TENANT), eq(7L), fpCap.capture());
        String fp = fpCap.getValue();

        when(store.matches(TENANT, 8L, fp, "ticket-1")).thenReturn(true);
        KbConnectionBo saveBo = new KbConnectionBo("WEKNORA", "新名称", "http://1.1.1.1:18080", "ws-new",
            "sk-new-key-1234", false, 3000, true, null, null, "ticket-1");
        KbConnectionVo vo = svc.saveConnection(TENANT, 8L, saveBo);

        assertThat(vo.lastTestStatus()).isEqualTo(KbTestResultVo.CONNECTED);
        assertThat(vo.lastTestMessage()).isEqualTo("连接成功");
        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        assertThat(cap.getValue().getLastTestStatus()).isEqualTo(KbTestResultVo.CONNECTED);
        assertThat(cap.getValue().getLastTestAt()).isNotNull();
    }

    @Test
    void saveWithChangedParamsOrForgedTicketClearsTestStatus() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        row.setCredentialMask(cipher.mask(PLAIN));
        row.setLastTestStatus(KbTestResultVo.CONNECTED);
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);
        KbConnectionTestTicketStore store = mock(KbConnectionTestTicketStore.class);
        String testedFp = AssistantKbConnectionService.fingerprint("WEKNORA", "http://1.1.1.1:18080",
            "ws-new", 3000, false, "sk-new-key-1234");
        when(store.matches(TENANT, 8L, testedFp, "ticket-1")).thenReturn(true);
        AssistantKbConnectionService svc = new AssistantKbConnectionService(
            mapper, documentMapper, registry, cipher, new KbSsrfGuard(), store);

        // 参数变化：测试凭据绑定的指纹与保存参数不一致 → 清空
        KbConnectionBo changed = new KbConnectionBo("WEKNORA", null, "http://1.1.1.1:18080", "ws-other",
            "sk-new-key-1234", false, 3000, true, null, null, "ticket-1");
        svc.saveConnection(TENANT, 8L, changed);
        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).updateConnection(cap.capture());
        assertThat(cap.getValue().getLastTestStatus()).isNull();

        // 伪造 / 过期凭据：即使参数一致也不保留
        when(store.matches(eq(TENANT), eq(8L), anyString(), eq("forged"))).thenReturn(false);
        KbConnection row2 = existingRow();
        row2.setCredentialCiphertext(cipher.encrypt(PLAIN));
        row2.setLastTestStatus(KbTestResultVo.CONNECTED);
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row2);
        svc.saveConnection(TENANT, 8L, new KbConnectionBo("WEKNORA", null, "http://8.8.8.8:18080",
            "ws-old", PLAIN, false, 3000, true, null, null, "forged"));
        ArgumentCaptor<KbConnection> cap2 = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper, org.mockito.Mockito.times(2)).updateConnection(cap2.capture());
        assertThat(cap2.getValue().getLastTestStatus()).isNull();
    }

    @Test
    void newConnectionWithValidTicketStartsConnected() {
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(null);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.CONNECTED, "连接成功", 9L));
        KbConnectionTestTicketStore store = mock(KbConnectionTestTicketStore.class);
        when(store.issue(eq(TENANT), eq(7L), anyString())).thenReturn("ticket-new");
        AssistantKbConnectionService svc = new AssistantKbConnectionService(
            mapper, documentMapper, registry, cipher, new KbSsrfGuard(), store);

        KbConnectionBo testBo = new KbConnectionBo("WEKNORA", "制度库", "http://8.8.8.8:18080", "ws-a",
            PLAIN, false, 3000, true, List.of("kb-1"), Map.of("kb-1", "制度库"));
        KbTestResultVo result = svc.testConnection(TENANT, 7L, testBo);
        assertThat(result.testTicket()).isEqualTo("ticket-new");
        when(store.matches(eq(TENANT), eq(7L), anyString(), eq("ticket-new"))).thenReturn(true);

        KbConnectionBo saveBo = new KbConnectionBo("WEKNORA", "制度库", "http://8.8.8.8:18080", "ws-a",
            PLAIN, false, 3000, true, List.of("kb-1"), Map.of("kb-1", "制度库"), "ticket-new");
        svc.saveConnection(TENANT, 7L, saveBo);
        ArgumentCaptor<KbConnection> cap = ArgumentCaptor.forClass(KbConnection.class);
        verify(mapper).insertConnection(cap.capture());
        assertThat(cap.getValue().getLastTestStatus()).isEqualTo(KbTestResultVo.CONNECTED);
    }

    @Test
    void failedTestDoesNotIssueTicket() {
        KbConnection row = existingRow();
        row.setCredentialCiphertext(cipher.encrypt(PLAIN));
        when(mapper.selectByTenantAndProvider(TENANT, "WEKNORA")).thenReturn(row);
        when(provider.testConnection(any(), anyString()))
            .thenReturn(new KbTestResultVo(KbTestResultVo.FAILED, "地址不通", 12L));
        KbConnectionTestTicketStore store = mock(KbConnectionTestTicketStore.class);
        AssistantKbConnectionService svc = new AssistantKbConnectionService(
            mapper, documentMapper, registry, cipher, new KbSsrfGuard(), store);
        KbTestResultVo result = svc.testConnection(TENANT, 7L, new KbConnectionBo("WEKNORA", null,
            "http://8.8.8.8:18080", null, "", null, null, null, null, null));
        assertThat(result.testTicket()).isNull();
        verify(store, never()).issue(anyString(), anyLong(), anyString());
    }
}
