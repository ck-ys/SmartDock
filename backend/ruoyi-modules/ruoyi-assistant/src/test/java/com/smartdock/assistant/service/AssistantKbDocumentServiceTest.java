package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.kb.KbDocumentStatus;
import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import com.smartdock.assistant.domain.gateway.kb.KbUploadFile;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.model.KbDocument;
import com.smartdock.assistant.domain.vo.KbDocumentListVo;
import com.smartdock.assistant.domain.vo.KbDocumentVo;
import com.smartdock.assistant.mapper.KbDocumentMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 文档服务单测（WP2）：类型 / MIME / 文件头三重校验、文件名净化、临时文件清理、SHA-256、
 * 重复提示、配额、上传台账与状态流转、重试、删除先外后内失败保留台账、列表合并外库状态与节流。
 */
@Tag("local")
class AssistantKbDocumentServiceTest {

    private static final String TENANT = "t1";
    private static final String KEY = "sk-key";

    private KbDocumentMapper documentMapper;
    private AssistantKbConnectionService connectionService;
    private AssistantKbProviderRegistry registry;
    private KnowledgeProvider provider;
    private AssistantKbDocumentService service;
    private KbConnection connection;

    @BeforeEach
    void setUp() {
        documentMapper = mock(KbDocumentMapper.class);
        connectionService = mock(AssistantKbConnectionService.class);
        registry = mock(AssistantKbProviderRegistry.class);
        provider = mock(KnowledgeProvider.class);
        service = new AssistantKbDocumentService(documentMapper, connectionService, registry);

        connection = new KbConnection();
        connection.setId(100L);
        connection.setTenantId(TENANT);
        connection.setProvider("WEKNORA");
        connection.setBaseUrl("http://8.8.8.8:18080");
        connection.setEnabled("1");
        connection.setAllowPrivateNetwork("0");
        when(connectionService.requireEnabledConnection(TENANT)).thenReturn(connection);
        when(connectionService.findConnectionByTenant(TENANT)).thenReturn(connection);
        when(connectionService.findConnection(TENANT, 100L)).thenReturn(connection);
        when(connectionService.allowedKbIds(connection)).thenReturn(List.of("kb-1", "kb-2"));
        when(connectionService.decryptCredential(connection)).thenReturn(KEY);
        when(registry.requireAvailable("WEKNORA")).thenReturn(provider);
        when(documentMapper.insertDocument(any())).thenReturn(1);
        when(documentMapper.updateUploadResult(anyString(), anyLong(), any(), anyString(), any(), anyLong()))
            .thenReturn(1);
        when(documentMapper.updateStatus(anyString(), anyLong(), anyString(), any(), anyLong())).thenReturn(1);
        when(documentMapper.countByTenant(TENANT)).thenReturn(0L);
        when(documentMapper.sumSizeByTenant(TENANT)).thenReturn(0L);
        when(documentMapper.selectByHash(eq(TENANT), eq(100L), eq("kb-1"), anyString())).thenReturn(List.of());
    }

    private static byte[] pdfBytes(String body) {
        return ("%PDF-1.7\n" + body).getBytes(StandardCharsets.UTF_8);
    }

    private static MultipartFile pdf(String name, String body) {
        return new MockMultipartFile("file", name, "application/pdf", pdfBytes(body));
    }

    private static String sha256(byte[] bytes) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static KbDocument doc(Long id, String status, String externalId) {
        KbDocument d = new KbDocument();
        d.setId(id);
        d.setTenantId(TENANT);
        d.setConnectionId(100L);
        d.setKbId("kb-1");
        d.setExternalDocId(externalId);
        d.setFileName("a.pdf");
        d.setMimeType("application/pdf");
        d.setSizeBytes(20L);
        d.setContentHash("hash-" + id);
        d.setUploadStatus(status);
        return d;
    }

    @Test
    void uploadValidPdfPersistsLedgerCallsProviderAndCleansTempFile() throws Exception {
        MultipartFile file = pdf("../../etc/员工手册.pdf", "hello");
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenReturn(new KbDocumentStatus("doc-1", "员工手册.pdf", KbDocumentStatus.PARSING, null));

        KbDocumentVo vo = service.upload(TENANT, 7L, "kb-1", file);

        ArgumentCaptor<KbDocument> ins = ArgumentCaptor.forClass(KbDocument.class);
        verify(documentMapper).insertDocument(ins.capture());
        KbDocument ledger = ins.getValue();
        assertThat(ledger.getId()).isNotNull();
        assertThat(ledger.getTenantId()).isEqualTo(TENANT);
        assertThat(ledger.getConnectionId()).isEqualTo(100L);
        assertThat(ledger.getKbId()).isEqualTo("kb-1");
        assertThat(ledger.getFileName()).isEqualTo("员工手册.pdf");
        assertThat(ledger.getMimeType()).isEqualTo("application/pdf");
        assertThat(ledger.getSizeBytes()).isEqualTo(pdfBytes("hello").length);
        assertThat(ledger.getContentHash()).isEqualTo(sha256(pdfBytes("hello")));
        assertThat(ledger.getUploadStatus()).isEqualTo(KbDocumentStatus.UPLOADING);
        assertThat(ledger.getCreateBy()).isEqualTo(7L);

        ArgumentCaptor<KbUploadFile> up = ArgumentCaptor.forClass(KbUploadFile.class);
        verify(provider).uploadDocument(any(), eq(KEY), eq("kb-1"), up.capture());
        assertThat(up.getValue().fileName()).isEqualTo("员工手册.pdf");
        assertThat(up.getValue().sizeBytes()).isEqualTo(pdfBytes("hello").length);
        assertThat(Files.exists(up.getValue().path())).as("临时文件必须在 finally 清理").isFalse();

        verify(documentMapper).updateUploadResult(eq(TENANT), eq(ledger.getId()), eq("doc-1"),
            eq(KbDocumentStatus.PARSING), isNull(), eq(7L));
        assertThat(vo.id()).isEqualTo(ledger.getId());
        assertThat(vo.externalDocId()).isEqualTo("doc-1");
        assertThat(vo.uploadStatus()).isEqualTo(KbDocumentStatus.PARSING);
    }

    @Test
    void uploadProviderParseFailedPersistsFailedStatus() {
        MultipartFile file = pdf("bad.pdf", "bad");
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenReturn(new KbDocumentStatus("doc-2", "bad.pdf", KbDocumentStatus.FAILED, "解析失败"));

        KbDocumentVo vo = service.upload(TENANT, 7L, "kb-1", file);

        verify(documentMapper).updateUploadResult(eq(TENANT), anyLong(), eq("doc-2"),
            eq(KbDocumentStatus.FAILED), eq("解析失败"), eq(7L));
        assertThat(vo.uploadStatus()).isEqualTo(KbDocumentStatus.FAILED);
        assertThat(vo.errorMessage()).isEqualTo("解析失败");
    }

    @Test
    void uploadProviderErrorKeepsFailedLedgerAndThrowsReadableError() {
        MultipartFile file = pdf("a.pdf", "hello");
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenThrow(new KbProviderException(KbErrorType.SERVER_ERROR, 500, "boom"));

        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", file))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("知识库服务");

        verify(documentMapper).insertDocument(any());
        verify(documentMapper).updateUploadResult(eq(TENANT), anyLong(), isNull(),
            eq(KbDocumentStatus.FAILED), anyString(), eq(7L));
    }

    @Test
    void uploadRejectsBadExtensionMimeMagicAndSize() {
        MultipartFile exe = new MockMultipartFile("file", "a.exe", "application/octet-stream",
            new byte[] {0x4D, 0x5A, 0, 0});
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", exe))
            .isInstanceOf(ServiceException.class);

        MultipartFile wrongMime = new MockMultipartFile("file", "a.pdf", "text/plain", pdfBytes("x"));
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", wrongMime))
            .isInstanceOf(ServiceException.class);

        MultipartFile fakeMagic = new MockMultipartFile("file", "a.pdf", "application/pdf",
            "not a pdf".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", fakeMagic))
            .isInstanceOf(ServiceException.class);

        service.maxFileBytes = 5;
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("大小");

        verify(documentMapper, never()).insertDocument(any());
        verify(provider, never()).uploadDocument(any(), anyString(), anyString(), any());
    }

    @Test
    void uploadRejectsDuplicateSameHashButAllowsReplacingFailedRow() throws Exception {
        KbDocument ready = doc(55L, KbDocumentStatus.READY, "old-doc");
        when(documentMapper.selectByHash(eq(TENANT), eq(100L), eq("kb-1"), eq(sha256(pdfBytes("hello")))))
            .thenReturn(List.of(ready));
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("已存在");
        verify(provider, never()).uploadDocument(any(), anyString(), anyString(), any());

        KbDocument failed = doc(56L, KbDocumentStatus.FAILED, null);
        when(documentMapper.selectByHash(eq(TENANT), eq(100L), eq("kb-1"), eq(sha256(pdfBytes("hello")))))
            .thenReturn(List.of(failed));
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenReturn(new KbDocumentStatus("doc-3", "a.pdf", KbDocumentStatus.PARSING, null));

        service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello"));

        verify(documentMapper).deleteByIdTenant(TENANT, 56L);
        verify(documentMapper).insertDocument(any());
        verify(provider).uploadDocument(any(), eq(KEY), eq("kb-1"), any());
    }

    @Test
    void uploadRejectsWhenDocumentCountOrTotalSizeQuotaExceeded() {
        when(documentMapper.countByTenant(TENANT)).thenReturn(500L);
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("上限");

        when(documentMapper.countByTenant(TENANT)).thenReturn(1L);
        when(documentMapper.sumSizeByTenant(TENANT)).thenReturn(5L * 1024 * 1024 * 1024);
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("容量");
        verify(documentMapper, never()).insertDocument(any());
    }

    @Test
    void uploadAllowsReplacingFailedRowWhenQuotaIsFull() throws Exception {
        KbDocument failed = doc(56L, KbDocumentStatus.FAILED, null);
        when(documentMapper.selectByHash(eq(TENANT), eq(100L), eq("kb-1"), eq(sha256(pdfBytes("hello")))))
            .thenReturn(List.of(failed));
        when(documentMapper.countByTenant(TENANT)).thenReturn(500L);
        when(documentMapper.sumSizeByTenant(TENANT)).thenReturn(5L * 1024 * 1024 * 1024);
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenReturn(new KbDocumentStatus("doc-new", "a.pdf", KbDocumentStatus.PARSING, null));

        service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello"));

        verify(documentMapper).deleteByIdTenant(TENANT, 56L);
        verify(documentMapper).insertDocument(any());
        verify(provider).uploadDocument(any(), eq(KEY), eq("kb-1"), any());
    }

    @Test
    void uploadRollsBackExternalDocumentWhenLedgerDeletedDuringUpload() throws Exception {
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenReturn(new KbDocumentStatus("doc-orphan", "a.pdf", KbDocumentStatus.PARSING, null));
        when(documentMapper.updateUploadResult(anyString(), anyLong(), any(), anyString(), any(), anyLong()))
            .thenReturn(0);

        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("回滚")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        verify(provider).deleteDocument(any(), eq(KEY), eq("kb-1"), eq("doc-orphan"));
    }

    @Test
    void uploadRequiresKbIdAndConnection() {
        assertThatThrownBy(() -> service.upload(TENANT, 7L, " ", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "k".repeat(129), pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("128");
        when(connectionService.requireEnabledConnection(TENANT))
            .thenThrow(new ServiceException("尚未配置知识库连接", 400));
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("尚未配置");
    }

    @Test
    void deleteCallsExternalFirstThenRemovesLedger() {
        KbDocument row = doc(1L, KbDocumentStatus.READY, "doc-1");
        when(documentMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row);

        service.delete(TENANT, 7L, 1L);

        InOrder order = inOrder(provider, documentMapper);
        order.verify(provider).deleteDocument(connection, KEY, "kb-1", "doc-1");
        order.verify(documentMapper).deleteByIdTenant(TENANT, 1L);
    }

    @Test
    void deleteKeepsLedgerWhenExternalDeleteFails() {
        KbDocument row = doc(1L, KbDocumentStatus.READY, "doc-1");
        when(documentMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row);
        org.mockito.Mockito.doThrow(new KbProviderException(KbErrorType.SERVER_ERROR, 500, "boom"))
            .when(provider).deleteDocument(any(), anyString(), anyString(), anyString());

        assertThatThrownBy(() -> service.delete(TENANT, 7L, 1L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("删除失败");
        verify(documentMapper, never()).deleteByIdTenant(anyString(), anyLong());
    }

    @Test
    void deleteWithoutExternalIdJustRemovesLedger() {
        KbDocument row = doc(2L, KbDocumentStatus.FAILED, null);
        when(documentMapper.selectByIdTenant(TENANT, 2L)).thenReturn(row);
        service.delete(TENANT, 7L, 2L);
        verify(provider, never()).deleteDocument(any(), anyString(), anyString(), anyString());
        verify(documentMapper).deleteByIdTenant(TENANT, 2L);
    }

    @Test
    void deleteRejectsDocumentStillUploading() {
        KbDocument row = doc(8L, KbDocumentStatus.UPLOADING, null);
        when(documentMapper.selectByIdTenant(TENANT, 8L)).thenReturn(row);
        assertThatThrownBy(() -> service.delete(TENANT, 7L, 8L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("正在上传")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        verify(provider, never()).deleteDocument(any(), anyString(), anyString(), anyString());
        verify(documentMapper, never()).deleteByIdTenant(anyString(), anyLong());
    }

    @Test
    void deleteMissingDocumentReturnsNotFound() {
        when(documentMapper.selectByIdTenant(TENANT, 99L)).thenReturn(null);
        assertThatThrownBy(() -> service.delete(TENANT, 7L, 99L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    @Test
    void retryFailedDocumentCallsReparseAndMovesToParsing() {
        KbDocument row = doc(3L, KbDocumentStatus.FAILED, "doc-3");
        row.setErrorMessage("坏文件");
        when(documentMapper.selectByIdTenant(TENANT, 3L)).thenReturn(row);

        KbDocumentVo vo = service.retry(TENANT, 7L, 3L);

        verify(provider).retryDocument(connection, KEY, "kb-1", "doc-3");
        verify(documentMapper).updateStatus(eq(TENANT), eq(3L), eq(KbDocumentStatus.PARSING), isNull(), eq(7L));
        assertThat(vo.uploadStatus()).isEqualTo(KbDocumentStatus.PARSING);
        assertThat(vo.errorMessage()).isNull();
    }

    @Test
    void retryRejectsNonFailedOrMissingExternalId() {
        when(documentMapper.selectByIdTenant(TENANT, 4L)).thenReturn(doc(4L, KbDocumentStatus.READY, "doc-4"));
        assertThatThrownBy(() -> service.retry(TENANT, 7L, 4L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("解析失败");

        when(documentMapper.selectByIdTenant(TENANT, 5L)).thenReturn(doc(5L, KbDocumentStatus.FAILED, null));
        assertThatThrownBy(() -> service.retry(TENANT, 7L, 5L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("重新上传");
        verify(provider, never()).retryDocument(any(), anyString(), anyString(), anyString());
    }

    @Test
    void listMergesExternalStatusesAndWritesBack() {
        KbDocument d1 = doc(1L, KbDocumentStatus.PARSING, "doc-1");
        KbDocument d2 = doc(2L, KbDocumentStatus.READY, "doc-2");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of(d1, d2));
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("doc-1", "a.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("doc-2", "a.pdf", KbDocumentStatus.FAILED, "坏了")));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.externalUnavailable()).isFalse();
        assertThat(out.externalMessage()).isNull();
        assertThat(out.items()).extracting(KbDocumentVo::uploadStatus)
            .containsExactly(KbDocumentStatus.READY, KbDocumentStatus.FAILED);
        assertThat(out.items()).allSatisfy(item -> {
            assertThat(item.origin()).isEqualTo("LOCAL");
            assertThat(item.readOnly()).isFalse();
        });
        assertThat(out.items().get(1).errorMessage()).isEqualTo("坏了");
        verify(documentMapper).updateStatus(TENANT, 1L, KbDocumentStatus.READY, null, 7L);
        verify(documentMapper).updateStatus(TENANT, 2L, KbDocumentStatus.FAILED, "坏了", 7L);

        // 每次列表都拉一次外库，保证外部文档与左栏计数同源（不再节流跳过）
        service.list(TENANT, 7L, "kb-1");
        verify(provider, times(2)).listDocuments(connection, KEY, "kb-1", 1, 100);
    }

    @Test
    void listRefreshesAllPagesBeyondFirstHundred() {
        KbDocument d1 = doc(1L, KbDocumentStatus.PARSING, "doc-1");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of(d1));
        List<KbDocumentStatus> page1 = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            page1.add(new KbDocumentStatus("other-" + i, "a.pdf", KbDocumentStatus.READY, null));
        }
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(page1);
        when(provider.listDocuments(connection, KEY, "kb-1", 2, 100))
            .thenReturn(List.of(new KbDocumentStatus("doc-1", "a.pdf", KbDocumentStatus.READY, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.items()).hasSize(101);
        assertThat(out.items().get(0).uploadStatus()).isEqualTo(KbDocumentStatus.READY);
        assertThat(out.items().get(0).origin()).isEqualTo("LOCAL");
        assertThat(out.items().stream().filter(v -> "EXTERNAL".equals(v.origin())).count()).isEqualTo(100);
        verify(provider).listDocuments(connection, KEY, "kb-1", 2, 100);
        verify(provider, never()).listDocuments(connection, KEY, "kb-1", 3, 100);
        verify(documentMapper).updateStatus(TENANT, 1L, KbDocumentStatus.READY, null, 7L);
    }

    @Test
    void listKeepsLedgerWhenExternalRefreshFails() {
        KbDocument d1 = doc(1L, KbDocumentStatus.PARSING, "doc-1");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of(d1));
        when(provider.listDocuments(any(), anyString(), anyString(), anyInt(), anyInt()))
            .thenThrow(new KbProviderException(KbErrorType.TIMEOUT, 0, "timeout"));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.externalUnavailable()).isTrue();
        assertThat(out.externalMessage()).isNotBlank();
        assertThat(out.items()).hasSize(1);
        assertThat(out.items().get(0).uploadStatus()).isEqualTo(KbDocumentStatus.PARSING);
        assertThat(out.items().get(0).origin()).isEqualTo("LOCAL");
        verify(documentMapper, never()).updateStatus(anyString(), anyLong(), anyString(), any(), anyLong());
    }

    @Test
    void listWithoutConnectionReturnsEmptyLedger() {
        when(connectionService.findConnectionByTenant(TENANT)).thenReturn(null);
        KbDocumentListVo out = service.list(TENANT, 7L, null);
        assertThat(out.items()).isEmpty();
        assertThat(out.externalUnavailable()).isFalse();
        assertThat(out.externalMessage()).isNull();
        verify(provider, never()).listDocuments(any(), anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    void listMergesExternalDocumentsIntoLocalRowsAndAppendsReadOnlyExternalRows() {
        KbDocument local = doc(1L, KbDocumentStatus.PARSING, "ext-1");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1"))
            .thenReturn(List.of(local));
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-1", "本地.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-2", null, "processing", null),
            new KbDocumentStatus("ext-3", "外部.pdf", "completed", null),
            new KbDocumentStatus("ext-4", "坏文件.pdf", "failed", "解析失败"),
            new KbDocumentStatus(" ", "忽略.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus(null, "忽略.pdf", KbDocumentStatus.READY, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.externalUnavailable()).isFalse();
        assertThat(out.externalMessage()).isNull();
        assertThat(out.items()).hasSize(4);

        KbDocumentVo localVo = out.items().get(0);
        assertThat(localVo.id()).isEqualTo(1L);
        assertThat(localVo.fileName()).isEqualTo("a.pdf");
        assertThat(localVo.origin()).isEqualTo("LOCAL");
        assertThat(localVo.readOnly()).isFalse();
        assertThat(localVo.uploadStatus()).isEqualTo(KbDocumentStatus.READY);

        KbDocumentVo ext2 = out.items().get(1);
        assertThat(ext2.id()).isNull();
        assertThat(ext2.connectionId()).isEqualTo(100L);
        assertThat(ext2.kbId()).isEqualTo("kb-1");
        assertThat(ext2.externalDocId()).isEqualTo("ext-2");
        assertThat(ext2.fileName()).isEqualTo("未命名文档");
        assertThat(ext2.mimeType()).isNull();
        assertThat(ext2.sizeBytes()).isNull();
        assertThat(ext2.uploadStatus()).isEqualTo(KbDocumentStatus.PARSING);
        assertThat(ext2.errorMessage()).isNull();
        assertThat(ext2.createTime()).isNull();
        assertThat(ext2.updateTime()).isNull();
        assertThat(ext2.origin()).isEqualTo("EXTERNAL");
        assertThat(ext2.readOnly()).isTrue();

        KbDocumentVo ext3 = out.items().get(2);
        assertThat(ext3.externalDocId()).isEqualTo("ext-3");
        assertThat(ext3.fileName()).isEqualTo("外部.pdf");
        assertThat(ext3.uploadStatus()).isEqualTo(KbDocumentStatus.READY);
        assertThat(ext3.origin()).isEqualTo("EXTERNAL");
        assertThat(ext3.readOnly()).isTrue();

        KbDocumentVo ext4 = out.items().get(3);
        assertThat(ext4.externalDocId()).isEqualTo("ext-4");
        assertThat(ext4.uploadStatus()).isEqualTo(KbDocumentStatus.FAILED);
        assertThat(ext4.errorMessage()).isEqualTo("解析失败");
        assertThat(ext4.origin()).isEqualTo("EXTERNAL");
        assertThat(ext4.readOnly()).isTrue();

        verify(documentMapper).updateStatus(TENANT, 1L, KbDocumentStatus.READY, null, 7L);
    }

    @Test
    void listReturnsExternalOnlyRowsWhenLocalLedgerIsEmpty() {
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of());
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-1", "外部一.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-2", "外部二.pdf", KbDocumentStatus.PARSING, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.externalUnavailable()).isFalse();
        assertThat(out.items()).hasSize(2);
        assertThat(out.items()).allSatisfy(item -> {
            assertThat(item.id()).isNull();
            assertThat(item.origin()).isEqualTo("EXTERNAL");
            assertThat(item.readOnly()).isTrue();
        });
        verify(provider).listDocuments(connection, KEY, "kb-1", 1, 100);
    }

    @Test
    void listDegradesToLocalRowsWhenProviderThrowsAnyRuntimeFailure() {
        KbDocument local = doc(1L, KbDocumentStatus.PARSING, "ext-1");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of(local));

        when(provider.listDocuments(any(), anyString(), anyString(), anyInt(), anyInt()))
            .thenThrow(new KbProviderException(KbErrorType.SERVER_ERROR, 500, "boom"));
        assertDegraded(service.list(TENANT, 7L, "kb-1"), 1);

        reset(provider);
        when(provider.listDocuments(any(), anyString(), anyString(), anyInt(), anyInt()))
            .thenThrow(new KbSsrfException(KbSsrfException.Code.SSRF_BLOCKED, "blocked"));
        assertDegraded(service.list(TENANT, 7L, "kb-1"), 1);

        reset(provider);
        when(provider.listDocuments(any(), anyString(), anyString(), anyInt(), anyInt()))
            .thenThrow(new IllegalStateException("boom"));
        assertDegraded(service.list(TENANT, 7L, "kb-1"), 1);

        verify(documentMapper, never()).updateStatus(anyString(), anyLong(), anyString(), any(), anyLong());
    }

    @Test
    void listDegradesWhenRegistryOrCredentialUnavailable() {
        KbDocument local = doc(1L, KbDocumentStatus.PARSING, "ext-1");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of(local));

        when(registry.requireAvailable("WEKNORA"))
            .thenThrow(new ServiceException("该知识库类型暂未支持：WeKnora", 400));
        assertDegraded(service.list(TENANT, 7L, "kb-1"), 1);

        reset(registry);
        when(registry.requireAvailable("WEKNORA")).thenReturn(provider);
        when(connectionService.decryptCredential(connection))
            .thenThrow(new ServiceException("知识库凭据密钥未配置", 500));
        assertDegraded(service.list(TENANT, 7L, "kb-1"), 1);
        verify(provider, never()).listDocuments(any(), anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    void listDegradesToEmptyItemsWhenNoLocalRowsAndExternalFails() {
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of());
        when(provider.listDocuments(any(), anyString(), anyString(), anyInt(), anyInt()))
            .thenThrow(new KbProviderException(KbErrorType.UNAUTHORIZED, 401, "unauthorized"));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.items()).isEmpty();
        assertThat(out.externalUnavailable()).isTrue();
        assertThat(out.externalMessage()).isNotBlank();
    }

    @Test
    void listStopsAtPaginationSafetyCapWhenProviderAlwaysReturnsFullPage() {
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of());
        when(provider.listDocuments(eq(connection), eq(KEY), eq("kb-1"), anyInt(), eq(100)))
            .thenAnswer(inv -> {
                int page = inv.getArgument(3);
                List<KbDocumentStatus> batch = new ArrayList<>(100);
                for (int i = 0; i < 100; i++) {
                    batch.add(new KbDocumentStatus("ext-" + page + "-" + i, "f" + i + ".pdf",
                        KbDocumentStatus.READY, null));
                }
                return batch;
            });

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        assertThat(out.items()).hasSize(1000);
        assertThat(out.externalUnavailable()).isFalse();
        verify(provider, times(10)).listDocuments(eq(connection), eq(KEY), eq("kb-1"), anyInt(), eq(100));
        verify(provider).listDocuments(connection, KEY, "kb-1", 10, 100);
        verify(provider, never()).listDocuments(connection, KEY, "kb-1", 11, 100);
    }

    @Test
    void listFiltersLocalLedgerAndExternalPullByKbId() {
        KbDocument local = doc(1L, KbDocumentStatus.READY, "ext-1");
        local.setKbId("kb-2");
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-2")).thenReturn(List.of(local));
        when(provider.listDocuments(connection, KEY, "kb-2", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-1", "b.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-kb2", "c.pdf", KbDocumentStatus.READY, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, "  kb-2  ");

        assertThat(out.items()).hasSize(2);
        assertThat(out.items()).allSatisfy(item -> assertThat(item.kbId()).isEqualTo("kb-2"));
        verify(documentMapper).selectByTenantConnectionKb(TENANT, 100L, "kb-2");
        verify(documentMapper, never()).selectByTenantConnection(anyString(), anyLong());
        verify(provider).listDocuments(connection, KEY, "kb-2", 1, 100);
        verify(provider, never()).listDocuments(any(), anyString(), eq("kb-1"), anyInt(), anyInt());
    }

    @Test
    void listRejectsKbIdOutsideAllowedScopeWithoutExternalCall() {
        KbDocumentListVo out = service.list(TENANT, 7L, "kb-other");

        assertThat(out.items()).isEmpty();
        assertThat(out.externalUnavailable()).isFalse();
        verify(documentMapper, never()).selectByTenantConnectionKb(anyString(), anyLong(), eq("kb-other"));
        verify(provider, never()).listDocuments(any(), anyString(), anyString(), anyInt(), anyInt());
    }

    @Test
    void listWithoutKbIdDropsLocalRowsFromKbsNotAllowed() {
        KbDocument allowed = doc(1L, KbDocumentStatus.READY, "ext-1");
        KbDocument notAllowed = doc(2L, KbDocumentStatus.READY, "ext-old");
        notAllowed.setKbId("kb-old");
        when(documentMapper.selectByTenantConnection(TENANT, 100L)).thenReturn(List.of(allowed, notAllowed));
        when(connectionService.allowedKbIds(connection)).thenReturn(List.of("kb-1"));
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-1", "a.pdf", KbDocumentStatus.READY, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, null);

        assertThat(out.items()).hasSize(1);
        assertThat(out.items().get(0).kbId()).isEqualTo("kb-1");
        verify(provider, never()).listDocuments(any(), anyString(), eq("kb-old"), anyInt(), anyInt());
    }

    @Test
    void listWithoutKbIdPullsEachAllowedKbAndMerges() {
        KbDocument local = doc(1L, KbDocumentStatus.READY, "ext-kb1");
        when(documentMapper.selectByTenantConnection(TENANT, 100L)).thenReturn(List.of(local));
        when(connectionService.allowedKbIds(connection)).thenReturn(List.of("kb-1", "kb-2"));
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-kb1", "a.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-kb1-only", "x.pdf", KbDocumentStatus.READY, null)));
        when(provider.listDocuments(connection, KEY, "kb-2", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-kb2", "b.pdf", KbDocumentStatus.READY, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, null);

        assertThat(out.externalUnavailable()).isFalse();
        assertThat(out.items()).hasSize(3);
        assertThat(out.items()).extracting(KbDocumentVo::origin)
            .containsExactly("LOCAL", "EXTERNAL", "EXTERNAL");
        assertThat(out.items()).extracting(KbDocumentVo::kbId)
            .containsExactly("kb-1", "kb-1", "kb-2");
        verify(provider).listDocuments(connection, KEY, "kb-1", 1, 100);
        verify(provider).listDocuments(connection, KEY, "kb-2", 1, 100);
    }

    @Test
    void listCountsLocalAndExternalRowsFromSingleSource() {
        KbDocument d1 = doc(1L, KbDocumentStatus.READY, "ext-1");
        KbDocument d2 = doc(2L, KbDocumentStatus.READY, null);
        when(documentMapper.selectByTenantConnectionKb(TENANT, 100L, "kb-1")).thenReturn(List.of(d1, d2));
        when(provider.listDocuments(connection, KEY, "kb-1", 1, 100)).thenReturn(List.of(
            new KbDocumentStatus("ext-1", "a.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-1", "a.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-2", "b.pdf", KbDocumentStatus.READY, null),
            new KbDocumentStatus("ext-3", "c.pdf", KbDocumentStatus.READY, null)));

        KbDocumentListVo out = service.list(TENANT, 7L, "kb-1");

        long localCount = out.items().stream().filter(v -> "LOCAL".equals(v.origin())).count();
        long externalCount = out.items().stream().filter(v -> "EXTERNAL".equals(v.origin())).count();
        assertThat(localCount).isEqualTo(2);
        assertThat(externalCount).isEqualTo(2);
        assertThat(out.items()).hasSize(4);
        assertThat(out.items().stream().filter(v -> "EXTERNAL".equals(v.origin()))
            .map(KbDocumentVo::externalDocId)).containsExactly("ext-2", "ext-3");
    }

    private static void assertDegraded(KbDocumentListVo out, int expectedLocalRows) {
        assertThat(out.externalUnavailable()).isTrue();
        assertThat(out.externalMessage()).contains("暂不可用");
        assertThat(out.items()).hasSize(expectedLocalRows);
        assertThat(out.items()).allSatisfy(item -> {
            assertThat(item.origin()).isEqualTo("LOCAL");
            assertThat(item.readOnly()).isFalse();
        });
    }

    @Test
    void uploadTempFileCleanedOnFailureToo() {
        MultipartFile file = pdf("a.pdf", "hello");
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenThrow(new KbProviderException(KbErrorType.TIMEOUT, 0, "timeout"));
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", file))
            .isInstanceOf(ServiceException.class);
        ArgumentCaptor<KbUploadFile> up = ArgumentCaptor.forClass(KbUploadFile.class);
        verify(provider).uploadDocument(any(), eq(KEY), eq("kb-1"), up.capture());
        Path p = up.getValue().path();
        assertThat(Files.exists(p)).isFalse();
    }

    @Test
    void retryRejectsRowFromAnotherTenantAndStopsWhenConnectionMissingOrDisabled() {
        KbDocument row = doc(3L, KbDocumentStatus.FAILED, "doc-3");
        when(documentMapper.selectByIdTenant(TENANT, 3L)).thenReturn(row);
        when(documentMapper.selectByIdTenant("t2", 3L)).thenReturn(null);

        assertThatThrownBy(() -> service.retry("t2", 7L, 3L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        verify(documentMapper).selectByIdTenant("t2", 3L);
        verify(provider, never()).retryDocument(any(), anyString(), anyString(), anyString());

        when(connectionService.findConnection(TENANT, 100L)).thenReturn(null);
        assertThatThrownBy(() -> service.retry(TENANT, 7L, 3L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("连接不存在或已停用");

        KbConnection disabled = new KbConnection();
        disabled.setId(100L);
        disabled.setEnabled("0");
        when(connectionService.findConnection(TENANT, 100L)).thenReturn(disabled);
        assertThatThrownBy(() -> service.retry(TENANT, 7L, 3L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("连接不存在或已停用");
        verify(provider, never()).retryDocument(any(), anyString(), anyString(), anyString());
        verify(documentMapper, never()).updateStatus(anyString(), anyLong(), anyString(), any(), anyLong());
    }

    @Test
    void deleteRejectsRowFromAnotherTenantAndKeepsLedgerWhenConnectionMissing() {
        KbDocument row = doc(1L, KbDocumentStatus.READY, "doc-1");
        when(documentMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row);
        when(documentMapper.selectByIdTenant("t2", 1L)).thenReturn(null);

        assertThatThrownBy(() -> service.delete("t2", 7L, 1L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        verify(documentMapper).selectByIdTenant("t2", 1L);
        verify(documentMapper, never()).deleteByIdTenant(anyString(), anyLong());
        verify(provider, never()).deleteDocument(any(), anyString(), anyString(), anyString());

        when(connectionService.findConnection(TENANT, 100L)).thenReturn(null);
        assertThatThrownBy(() -> service.delete(TENANT, 7L, 1L))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("知识库连接不存在，删除失败");
        verify(provider, never()).deleteDocument(any(), anyString(), anyString(), anyString());
        verify(documentMapper, never()).deleteByIdTenant(anyString(), anyLong());
    }

    @Test
    void uploadReplacingFailedRowWithExternalIdDeletesRemoteFirst() throws Exception {
        KbDocument failed = doc(56L, KbDocumentStatus.FAILED, "old-doc");
        byte[] body = pdfBytes("hello");
        try {
            when(documentMapper.selectByHash(eq(TENANT), eq(100L), eq("kb-1"), eq(sha256(body))))
                .thenReturn(List.of(failed));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        when(provider.uploadDocument(any(), eq(KEY), eq("kb-1"), any()))
            .thenReturn(new KbDocumentStatus("doc-new", "a.pdf", KbDocumentStatus.PARSING, null));

        service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello"));

        InOrder order = inOrder(provider, documentMapper);
        order.verify(provider).deleteDocument(connection, KEY, "kb-1", "old-doc");
        order.verify(documentMapper).deleteByIdTenant(TENANT, 56L);
        order.verify(documentMapper).insertDocument(any());
    }

    @Test
    void uploadDecryptsBeforeInsertSoDecryptFailureLeavesNoLedger() throws Exception {
        when(connectionService.decryptCredential(connection)).thenThrow(new ServiceException("知识库凭据密钥未配置", 500));
        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", pdf("a.pdf", "hello")))
            .isInstanceOf(ServiceException.class);
        verify(documentMapper, never()).insertDocument(any());
        verify(provider, never()).uploadDocument(any(), anyString(), anyString(), any());
    }

    @Test
    void uploadRejectsOversizeByDeclaredSizeBeforeReadingStreamOrWritingLedger() throws Exception {
        MultipartFile huge = mock(MultipartFile.class);
        when(huge.isEmpty()).thenReturn(false);
        when(huge.getOriginalFilename()).thenReturn("a.pdf");
        when(huge.getContentType()).thenReturn("application/pdf");
        when(huge.getSize()).thenReturn(1000L);
        service.maxFileBytes = 10;

        assertThatThrownBy(() -> service.upload(TENANT, 7L, "kb-1", huge))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("大小");
        verify(huge, never()).getInputStream();
        verify(documentMapper, never()).insertDocument(any());
        verify(provider, never()).uploadDocument(any(), anyString(), anyString(), any());
    }

}
