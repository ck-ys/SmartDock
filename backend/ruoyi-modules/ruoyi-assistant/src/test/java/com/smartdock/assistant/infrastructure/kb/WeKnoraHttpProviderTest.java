package com.smartdock.assistant.infrastructure.kb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.gateway.kb.KbDocumentStatus;
import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSearchHit;
import com.smartdock.assistant.domain.gateway.kb.KbSearchQuery;
import com.smartdock.assistant.domain.gateway.kb.KbSearchOutcome;
import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import com.smartdock.assistant.domain.gateway.kb.KbUploadFile;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * WeKnora HTTP 适配器契约测试（WP2，本地 HttpServer 假服务）：
 * 检索成功 / 空 / 401 / 403 / 5xx / 429 / 超时重试、列表、上传、解析失败、重复、删除、重试、
 * 响应体上限、重定向 SSRF 复核与 SSRF 拒绝。
 */
@Tag("local")
class WeKnoraHttpProviderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tempDir;

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private int start(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return server.getAddress().getPort();
    }

    private static KbConnection conn(int port, boolean allowPrivate) {
        KbConnection c = new KbConnection();
        c.setId(1L);
        c.setProvider("WEKNORA");
        c.setBaseUrl("http://127.0.0.1:" + port);
        c.setWorkspaceRef("ws-a");
        c.setAllowPrivateNetwork(allowPrivate ? "1" : "0");
        c.setTimeoutMs(3000);
        c.setEnabled("1");
        return c;
    }

    private static WeKnoraHttpProvider provider(long readTimeoutMs, int maxBodyBytes) {
        KbHttpClient client = new KbHttpClient(new KbSsrfGuard(), 500, readTimeoutMs, maxBodyBytes);
        return new WeKnoraHttpProvider(client);
    }

    private static void send(HttpExchange ex, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, body.length);
        ex.getResponseBody().write(body);
    }

    private record Captured(String method, String path, String query, Map<String, List<String>> headers,
                            String body) {
    }

    private static String firstHeader(Map<String, List<String>> headers, String name) {
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)
                && entry.getValue() != null && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }

    @Test
    void searchParsesHitsAndPageFromMetadata() throws Exception {
        AtomicReference<Captured> captured = new AtomicReference<>();
        int port = start(ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            captured.set(new Captured(ex.getRequestMethod(), ex.getRequestURI().getPath(),
                ex.getRequestURI().getQuery(), ex.getRequestHeaders(), body));
            send(ex, 200, "{\"success\":true,\"data\":["
                + "{\"id\":\"chunk-1\",\"content\":\"员工年假 10 天\",\"knowledge_id\":\"k1\","
                + "\"knowledge_title\":\"员工手册.pdf\",\"score\":0.87,\"knowledge_base_id\":\"kb-1\","
                + "\"metadata\":{\"page\":3}},"
                + "{\"id\":\"chunk-2\",\"content\":\"合同条款\",\"knowledge_id\":\"k2\","
                + "\"knowledge_title\":\"合同模板.docx\",\"score\":0.5,\"knowledge_base_id\":\"kb-2\","
                + "\"metadata\":{\"page_number\":\"7\"}},"
                + "{\"id\":\"chunk-3\",\"content\":\"说明\",\"knowledge_id\":\"k3\","
                + "\"knowledge_title\":\"说明.md\",\"score\":0.2,\"knowledge_base_id\":\"kb-1\","
                + "\"metadata\":{}}],\"meta\":{\"rerank\":{\"outcome\":\"ok\"}}}");
        });

        KbSearchOutcome resp = provider(3000, 5 * 1024 * 1024).search(conn(port, true), "sk-test-key",
            new KbSearchQuery("年假有几天", List.of("kb-1", "kb-2"), 5, 0.3));

        Captured c = captured.get();
        assertThat(c.method()).isEqualTo("POST");
        assertThat(c.path()).isEqualTo("/api/v1/knowledge-search");
        assertThat(firstHeader(c.headers(), "X-API-Key")).isEqualTo("sk-test-key");
        assertThat(firstHeader(c.headers(), "X-Tenant-Id")).isEqualTo("ws-a");
        JsonNode req = JSON.readTree(c.body());
        assertThat(req.path("query").asText()).isEqualTo("年假有几天");
        assertThat(req.path("knowledge_base_ids")).hasSize(2);
        assertThat(req.path("knowledge_base_ids").get(0).asText()).isEqualTo("kb-1");
        assertThat(req.path("match_count").asInt()).isEqualTo(5);

        assertThat(resp.hits()).hasSize(3);
        KbSearchHit h1 = resp.hits().get(0);
        assertThat(h1.id()).isEqualTo("chunk-1");
        assertThat(h1.content()).isEqualTo("员工年假 10 天");
        assertThat(h1.knowledgeId()).isEqualTo("k1");
        assertThat(h1.knowledgeTitle()).isEqualTo("员工手册.pdf");
        assertThat(h1.score()).isEqualTo(0.87);
        assertThat(h1.knowledgeBaseId()).isEqualTo("kb-1");
        assertThat(h1.page()).isEqualTo(3);
        assertThat(resp.hits().get(1).page()).isEqualTo(7);
        assertThat(resp.hits().get(2).page()).isNull();
    }

    @Test
    void searchEmptyArrayReturnsZeroHitsWithoutFabrication() throws Exception {
        int port = start(ex -> send(ex, 200, "{\"success\":true,\"data\":[],\"meta\":{}}"));
        KbSearchOutcome resp = provider(3000, 5 * 1024 * 1024)
            .search(conn(port, true), "sk-key", new KbSearchQuery("无结果", List.of("kb-1"), 5, 0.3));
        assertThat(resp.hits()).isEmpty();
    }

    @Test
    void search401And403AreUnauthorizedWithoutRetry() throws Exception {
        for (int status : new int[] {401, 403}) {
            AtomicInteger calls = new AtomicInteger();
            int port = start(ex -> {
                calls.incrementAndGet();
                send(ex, status, "{\"success\":false,\"error\":{\"code\":1001,\"message\":\"no\"}}");
            });
            assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
                .search(conn(port, true), "sk-key", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
                .isInstanceOf(KbProviderException.class)
                .satisfies(e -> {
                    assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.UNAUTHORIZED);
                    assertThat(((KbProviderException) e).httpStatus()).isEqualTo(status);
                });
            assertThat(calls.get()).as("401/403 不自动重试").isEqualTo(1);
            stop();
        }
    }

    @Test
    void search500RetriesOnceThenClassifiesServerError() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        int port = start(ex -> {
            calls.incrementAndGet();
            send(ex, 500, "{\"success\":false}");
        });
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
            .search(conn(port, true), "sk-key", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.SERVER_ERROR));
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void search500ThenSuccessRetriesOnceAndSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        int port = start(ex -> {
            if (calls.incrementAndGet() == 1) {
                send(ex, 503, "{\"success\":false}");
                return;
            }
            send(ex, 200, "{\"success\":true,\"data\":[{\"id\":\"c1\",\"content\":\"ok\","
                + "\"knowledge_id\":\"k1\",\"knowledge_title\":\"a.md\",\"score\":0.9,"
                + "\"knowledge_base_id\":\"kb-1\",\"metadata\":{}}]}");
        });
        KbSearchOutcome resp = provider(3000, 5 * 1024 * 1024)
            .search(conn(port, true), "sk-key", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3));
        assertThat(resp.hits()).hasSize(1);
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void search429ClassifiedRateLimited() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        int port = start(ex -> {
            calls.incrementAndGet();
            send(ex, 429, "{\"success\":false,\"error\":{\"code\":1006,\"message\":\"rate\"}}");
        });
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
            .search(conn(port, true), "sk-key", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.RATE_LIMITED));
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void searchTimeoutRetriedOnceAndClassifiedTimeout() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        int port = start(ex -> {
            calls.incrementAndGet();
            try {
                Thread.sleep(400L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            send(ex, 200, "{\"success\":true,\"data\":[]}");
        });
        assertThatThrownBy(() -> provider(150, 5 * 1024 * 1024)
            .search(conn(port, true), "sk-key", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.TIMEOUT));
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void invalidUrlAndSsrfTargetsRejectedBeforeNetwork() {
        WeKnoraHttpProvider p = provider(3000, 5 * 1024 * 1024);
        KbConnection ftp = conn(1, true);
        ftp.setBaseUrl("ftp://127.0.0.1");
        assertThatThrownBy(() -> p.search(ftp, "sk", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code()).isEqualTo(KbSsrfException.Code.INVALID_URL));

        KbConnection metadata = conn(1, true);
        metadata.setBaseUrl("http://169.254.169.254");
        assertThatThrownBy(() -> p.search(metadata, "sk", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code()).isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));

        KbConnection privateNoConfirm = conn(1, false);
        assertThatThrownBy(() -> p.search(privateNoConfirm, "sk", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code())
                .isEqualTo(KbSsrfException.Code.PRIVATE_NETWORK_CONFIRM_REQUIRED));
    }

    @Test
    void listKnowledgeBasesParsesData() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        int port = start(ex -> {
            path.set(ex.getRequestURI().getPath());
            send(ex, 200, "{\"success\":true,\"data\":["
                + "{\"id\":\"kb-1\",\"name\":\"制度库\",\"knowledge_count\":30,\"document_count\":12},"
                + "{\"id\":\"kb-2\",\"name\":\"合同库\",\"document_count\":7},"
                + "{\"id\":\"kb-3\",\"name\":\"无计数\"}],\"total\":3,\"page\":1,\"page_size\":20}");
        });
        List<KbKnowledgeBaseVo> kbs = provider(3000, 5 * 1024 * 1024).listKnowledgeBases(conn(port, true), "sk");
        assertThat(path.get()).isEqualTo("/api/v1/knowledge-bases");
        assertThat(kbs).extracting(KbKnowledgeBaseVo::id).containsExactly("kb-1", "kb-2", "kb-3");
        assertThat(kbs).extracting(KbKnowledgeBaseVo::name).containsExactly("制度库", "合同库", "无计数");
        // WeKnora 实际返回 knowledge_count；document_count 作兼容回退；两者都没有则 null
        assertThat(kbs.get(0).documentCount()).isEqualTo(30);
        assertThat(kbs.get(1).documentCount()).isEqualTo(7);
        assertThat(kbs.get(2).documentCount()).isNull();
    }

    @Test
    void uploadSendsMultipartFileAndFileName() throws Exception {
        AtomicReference<Captured> captured = new AtomicReference<>();
        int port = start(ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            captured.set(new Captured(ex.getRequestMethod(), ex.getRequestURI().getPath(), null,
                ex.getRequestHeaders(), body));
            send(ex, 200, "{\"success\":true,\"data\":{\"id\":\"doc-1\",\"parse_status\":\"pending\","
                + "\"file_name\":\"员工手册.pdf\"}}");
        });
        Path file = tempDir.resolve("员工手册.pdf");
        Files.writeString(file, "%PDF-1.7\nhello", StandardCharsets.UTF_8);
        KbDocumentStatus status = provider(3000, 5 * 1024 * 1024).uploadDocument(conn(port, true), "sk",
            "kb-1", new KbUploadFile("员工手册.pdf", "application/pdf", file, Files.size(file)));

        Captured c = captured.get();
        assertThat(c.method()).isEqualTo("POST");
        assertThat(c.path()).isEqualTo("/api/v1/knowledge-bases/kb-1/knowledge/file");
        assertThat(firstHeader(c.headers(), "Content-Type")).startsWith("multipart/form-data; boundary=");
        assertThat(c.body()).contains("name=\"file\"").contains("filename=\"员工手册.pdf\"")
            .contains("name=\"fileName\"").contains("name=\"process_config\"")
            .contains("\"summary_enabled\":false").contains("%PDF-1.7");
        assertThat(status.externalDocId()).isEqualTo("doc-1");
        assertThat(status.uploadStatus()).isEqualTo(KbDocumentStatus.PARSING);
        assertThat(status.fileName()).isEqualTo("员工手册.pdf");
    }

    @Test
    void uploadParseFailedReturnsFailedStatus() throws Exception {
        int port = start(ex -> send(ex, 200,
            "{\"success\":true,\"data\":{\"id\":\"doc-2\",\"parse_status\":\"failed\","
                + "\"error_message\":\"无法解析 PDF\"}}"));
        Path file = tempDir.resolve("bad.pdf");
        Files.writeString(file, "%PDF-1.7\nbad", StandardCharsets.UTF_8);
        KbDocumentStatus status = provider(3000, 5 * 1024 * 1024).uploadDocument(conn(port, true), "sk",
            "kb-1", new KbUploadFile("bad.pdf", "application/pdf", file, Files.size(file)));
        assertThat(status.externalDocId()).isEqualTo("doc-2");
        assertThat(status.uploadStatus()).isEqualTo(KbDocumentStatus.FAILED);
        assertThat(status.errorMessage()).contains("无法解析");
    }

    @Test
    void uploadDuplicate409ClassifiedConflict() throws Exception {
        int port = start(ex -> send(ex, 409, "{\"success\":false,\"error\":{\"code\":1005,\"message\":\"duplicate\"}}"));
        Path file = tempDir.resolve("dup.pdf");
        Files.writeString(file, "%PDF-1.7\ndup", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024).uploadDocument(conn(port, true), "sk",
            "kb-1", new KbUploadFile("dup.pdf", "application/pdf", file, Files.size(file))))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.CONFLICT));
    }

    @Test
    void listDocumentsParsesStatuses() throws Exception {
        AtomicReference<String> query = new AtomicReference<>();
        int port = start(ex -> {
            query.set(ex.getRequestURI().getQuery());
            send(ex, 200, "{\"success\":true,\"data\":["
                + "{\"id\":\"d1\",\"file_name\":\"a.pdf\",\"parse_status\":\"completed\"},"
                + "{\"id\":\"d2\",\"file_name\":\"b.pdf\",\"parse_status\":\"failed\",\"error_message\":\"坏文件\"},"
                + "{\"id\":\"d3\",\"file_name\":\"c.md\",\"parse_status\":\"processing\"}],\"total\":3}");
        });
        List<KbDocumentStatus> docs = provider(3000, 5 * 1024 * 1024)
            .listDocuments(conn(port, true), "sk", "kb-1", 2, 50);
        assertThat(query.get()).isEqualTo("page=2&page_size=50");
        assertThat(docs).extracting(KbDocumentStatus::uploadStatus)
            .containsExactly(KbDocumentStatus.READY, KbDocumentStatus.FAILED, KbDocumentStatus.PARSING);
        assertThat(docs.get(1).errorMessage()).isEqualTo("坏文件");
    }

    @Test
    void documentErrorMessageIsTruncatedBeforePersistence() throws Exception {
        String longError = "解析失败原因".repeat(400);
        int port = start(ex -> send(ex, 200, "{\"success\":true,\"data\":["
            + "{\"id\":\"d1\",\"file_name\":\"a.pdf\",\"parse_status\":\"failed\",\"error_message\":\""
            + longError + "\"}]}"));
        List<KbDocumentStatus> docs = provider(3000, 5 * 1024 * 1024)
            .listDocuments(conn(port, true), "sk", "kb-1", 1, 20);
        assertThat(docs).hasSize(1);
        String message = docs.get(0).errorMessage();
        assertThat(message).isNotNull().endsWith("…");
        assertThat(message.length()).isLessThanOrEqualTo(201);
        assertThat(message.length()).isLessThanOrEqualTo(1000);
    }

    @Test
    void getDocumentDetailReturnsStatus() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        int port = start(ex -> {
            path.set(ex.getRequestURI().getPath());
            send(ex, 200, "{\"success\":true,\"data\":{\"id\":\"d1\",\"file_name\":\"a.pdf\","
                + "\"parse_status\":\"processing\"}}");
        });
        KbDocumentStatus status = provider(3000, 5 * 1024 * 1024)
            .getDocument(conn(port, true), "sk", "d1");
        assertThat(path.get()).isEqualTo("/api/v1/knowledge/d1");
        assertThat(status.externalDocId()).isEqualTo("d1");
        assertThat(status.uploadStatus()).isEqualTo(KbDocumentStatus.PARSING);
    }

    @Test
    void deleteDocumentCallsDeleteAndFailureKeepsError() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        int port = start(ex -> {
            method.set(ex.getRequestMethod());
            path.set(ex.getRequestURI().getPath());
            send(ex, 200, "{\"success\":true,\"message\":\"Delete task submitted\",\"data\":{\"task_id\":\"t-1\"}}");
        });
        provider(3000, 5 * 1024 * 1024).deleteDocument(conn(port, true), "sk", "kb-1", "d1");
        assertThat(method.get()).isEqualTo("DELETE");
        assertThat(path.get()).isEqualTo("/api/v1/knowledge/d1");
        stop();

        AtomicInteger calls = new AtomicInteger();
        int port2 = start(ex -> {
            calls.incrementAndGet();
            send(ex, 500, "{\"success\":false}");
        });
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
            .deleteDocument(conn(port2, true), "sk", "kb-1", "d1"))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.SERVER_ERROR));
        assertThat(calls.get()).as("删除不是只读检索，不重试").isEqualTo(1);
    }

    @Test
    void deleteDocumentTreatsNotFoundAsIdempotentSuccess() throws Exception {
        int port404 = start(ex -> send(ex, 404,
            "{\"success\":false,\"error\":{\"code\":1003,\"message\":\"missing\"}}"));
        provider(3000, 5 * 1024 * 1024).deleteDocument(conn(port404, true), "sk", "kb-1", "d1");
        stop();

        int port200 = start(ex -> send(ex, 200,
            "{\"success\":false,\"error\":{\"code\":1003,\"message\":\"missing\"}}"));
        provider(3000, 5 * 1024 * 1024).deleteDocument(conn(port200, true), "sk", "kb-1", "d1");
    }

    @Test
    void deleteDocumentRedirectPreservesDeleteMethod() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> secondMethod = new AtomicReference<>();
        int port = start(ex -> {
            if (calls.incrementAndGet() == 1) {
                ex.getResponseHeaders().add("Location", "/api/v1/knowledge/d2");
                ex.sendResponseHeaders(302, -1);
            } else {
                secondMethod.set(ex.getRequestMethod());
                send(ex, 200, "{\"success\":true,\"data\":{}}");
            }
        });
        provider(3000, 5 * 1024 * 1024).deleteDocument(conn(port, true), "sk", "kb-1", "d1");
        assertThat(calls.get()).isEqualTo(2);
        assertThat(secondMethod.get()).as("302 重定向后 DELETE 不得被改写成 GET").isEqualTo("DELETE");
    }

    @Test
    void slowResponseBodyTimesOutWithinReadTimeout() throws Exception {
        int port = start(ex -> {
            ex.sendResponseHeaders(200, 0);
            ex.getResponseBody().write("{\"success\":true".getBytes(StandardCharsets.UTF_8));
            ex.getResponseBody().flush();
            try {
                Thread.sleep(700L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            try {
                ex.getResponseBody().write(",\"data\":[]}".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // 客户端已超时断开
            }
        });
        long beginNanos = System.nanoTime();
        assertThatThrownBy(() -> provider(200, 5 * 1024 * 1024)
            .listKnowledgeBases(conn(port, true), "sk"))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.TIMEOUT));
        long elapsedMs = (System.nanoTime() - beginNanos) / 1_000_000L;
        assertThat(elapsedMs).as("响应体卡住也必须在读取超时内返回").isLessThan(600L);
    }

    @Test
    void retryDocumentCallsReparseAnd404NotFound() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> method = new AtomicReference<>();
        int port = start(ex -> {
            method.set(ex.getRequestMethod());
            path.set(ex.getRequestURI().getPath());
            send(ex, 200, "{\"success\":true,\"message\":\"Reparse task submitted\",\"data\":{}}");
        });
        provider(3000, 5 * 1024 * 1024).retryDocument(conn(port, true), "sk", "kb-1", "d1");
        assertThat(method.get()).isEqualTo("POST");
        assertThat(path.get()).isEqualTo("/api/v1/knowledge/d1/reparse");
        stop();

        int port2 = start(ex -> send(ex, 404, "{\"success\":false,\"error\":{\"code\":1003,\"message\":\"missing\"}}"));
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
            .retryDocument(conn(port2, true), "sk", "kb-1", "d1"))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.NOT_FOUND));
    }

    @Test
    void responseBodyOverLimitRejected() throws Exception {
        String big = "x".repeat(200);
        int port = start(ex -> send(ex, 200, "{\"success\":true,\"data\":\"" + big + "\"}"));
        assertThatThrownBy(() -> provider(3000, 64)
            .search(conn(port, true), "sk", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType())
                .isEqualTo(KbErrorType.INVALID_RESPONSE));
    }

    @Test
    void redirectToMetadataIsBlockedBySsrfGuard() throws Exception {
        int port = start(ex -> {
            ex.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data/");
            ex.sendResponseHeaders(302, -1);
        });
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
            .search(conn(port, true), "sk", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbSsrfException.class)
            .satisfies(e -> assertThat(((KbSsrfException) e).code()).isEqualTo(KbSsrfException.Code.SSRF_BLOCKED));
    }

    @Test
    void successFalseBodyClassifiedByErrorCode() throws Exception {
        int port = start(ex -> send(ex, 200,
            "{\"success\":false,\"error\":{\"code\":1001,\"message\":\"unauthorized\"}}"));
        assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
            .search(conn(port, true), "sk", new KbSearchQuery("q", List.of("kb-1"), 5, 0.3)))
            .isInstanceOf(KbProviderException.class)
            .satisfies(e -> assertThat(((KbProviderException) e).errorType()).isEqualTo(KbErrorType.UNAUTHORIZED));
    }

    @Test
    void testConnectionMapsFourStates() throws Exception {
        int okPort = start(ex -> send(ex, 200, "{\"success\":true,\"data\":[]}"));
        KbTestResultVo ok = provider(3000, 5 * 1024 * 1024)
            .testConnection(conn(okPort, true), "sk");
        assertThat(ok.status()).isEqualTo(KbTestResultVo.CONNECTED);
        assertThat(ok.message()).isNotBlank();
        stop();

        int unauthorizedPort = start(ex -> send(ex, 401, "{\"success\":false}"));
        KbTestResultVo unauth = provider(3000, 5 * 1024 * 1024)
            .testConnection(conn(unauthorizedPort, true), "sk");
        assertThat(unauth.status()).isEqualTo(KbTestResultVo.UNAUTHORIZED);
        stop();

        int failPort = start(ex -> send(ex, 500, "{\"success\":false}"));
        KbTestResultVo fail = provider(3000, 5 * 1024 * 1024)
            .testConnection(conn(failPort, true), "sk");
        assertThat(fail.status()).isEqualTo(KbTestResultVo.FAILED);
        assertThat(fail.message()).isNotBlank();
    }

    @Test
    void testConnectionMapsRedirectSsrfRejectionToFailedResult() throws Exception {
        int port = start(ex -> {
            ex.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data/");
            ex.sendResponseHeaders(302, -1);
        });
        KbTestResultVo result = provider(3000, 5 * 1024 * 1024)
            .testConnection(conn(port, true), "sk");
        assertThat(result.status()).isEqualTo(KbTestResultVo.FAILED);
        assertThat(result.message()).contains("禁止访问");
    }

    @Test
    void crossOriginRedirectIsRejectedWithoutForwardingSecrets() throws Exception {
        AtomicInteger crossSeen = new AtomicInteger();
        HttpServer crossServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        crossServer.createContext("/", exchange -> {
            crossSeen.incrementAndGet();
            send(exchange, 200, "{\"success\":true,\"data\":[]}");
            exchange.close();
        });
        crossServer.setExecutor(Executors.newCachedThreadPool());
        crossServer.start();
        try {
            int crossPort = crossServer.getAddress().getPort();
            int port = start(ex -> {
                ex.getResponseHeaders().add("Location", "http://127.0.0.1:" + crossPort + "/api/v1/knowledge-bases");
                ex.sendResponseHeaders(302, -1);
            });
            assertThatThrownBy(() -> provider(3000, 5 * 1024 * 1024)
                .listKnowledgeBases(conn(port, true), "sk-secret"))
                .isInstanceOf(KbProviderException.class)
                .satisfies(e -> assertThat(((KbProviderException) e).errorType())
                    .isEqualTo(KbErrorType.INVALID_RESPONSE));
            assertThat(crossSeen.get()).as("跨源目标不得收到任何请求（含 X-API-Key / X-Tenant-Id）").isZero();
        } finally {
            crossServer.stop(0);
        }
    }

}
