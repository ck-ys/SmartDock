package com.smartdock.assistant.infrastructure.kb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartdock.assistant.domain.gateway.kb.KbDocumentStatus;
import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.gateway.kb.KbSearchHit;
import com.smartdock.assistant.domain.gateway.kb.KbSearchQuery;
import com.smartdock.assistant.domain.gateway.kb.KbSearchOutcome;
import com.smartdock.assistant.domain.gateway.kb.KbSsrfException;
import com.smartdock.assistant.domain.gateway.kb.KbUploadFile;
import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.gateway.kb.ProviderCapabilities;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.KbKnowledgeBaseVo;
import com.smartdock.assistant.domain.vo.KbTestResultVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * WeKnora（v0.9.1）知识库适配器（WP2）。
 *
 * <p>只调官方 REST 接口：{@code POST /api/v1/knowledge-search}（只取检索片段，不调问答 / chat）、
 * {@code GET /api/v1/knowledge-bases}、上传 / 列文档 / 详情 / 删除 / 重试解析。鉴权头
 * {@code X-API-Key}，可选 {@code X-Tenant-ID}（取自连接 workspace_ref）。检索仅在
 * TIMEOUT / RATE_LIMITED / SERVER_ERROR / NETWORK 时自动重试 1 次；401/403 不重试并分类
 * {@code UNAUTHORIZED}；其它写操作不重试。</p>
 */
@Slf4j
@Component
public class WeKnoraHttpProvider implements KnowledgeProvider {

    public static final String TYPE = "WEKNORA";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_ERROR_MESSAGE_LENGTH = 200;
    private static final String[] PAGE_KEYS = {"page", "page_number", "pageNumber", "page_num", "pageNo"};

    private final KbHttpClient httpClient;

    public WeKnoraHttpProvider(KbHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(true, true, true, true, false, false);
    }

    @Override
    public KbTestResultVo testConnection(KbConnection conn, String plainKey) {
        long start = System.currentTimeMillis();
        try {
            listKnowledgeBases(conn, plainKey);
            long cost = System.currentTimeMillis() - start;
            return KbTestResultVo.connected("连接成功", cost);
        } catch (KbProviderException e) {
            long cost = System.currentTimeMillis() - start;
            if (e.errorType() == KbErrorType.UNAUTHORIZED) {
                return KbTestResultVo.unauthorized("鉴权失败：API Key 无效或没有权限", cost);
            }
            return KbTestResultVo.failed(readableMessage(e), cost);
        } catch (KbSsrfException e) {
            long cost = System.currentTimeMillis() - start;
            String message = e.getMessage();
            return KbTestResultVo.failed(message == null || message.isBlank()
                ? "服务地址校验未通过" : truncate(message), cost);
        }
    }

    @Override
    public List<KbKnowledgeBaseVo> listKnowledgeBases(KbConnection conn, String plainKey) {
        KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "GET",
            "/api/v1/knowledge-bases", null, null);
        JsonNode root = parseSuccess(resp);
        List<KbKnowledgeBaseVo> result = new ArrayList<>();
        JsonNode data = root.get("data");
        if (data != null && data.isArray()) {
            for (JsonNode item : data) {
                String id = textOrNull(item, "id");
                if (id == null || id.isBlank()) {
                    continue;
                }
                String name = textOrNull(item, "name");
                Integer count = null;
                // WeKnora 实际返回 knowledge_count；document_count 作兼容回退
                JsonNode countNode = item.get("knowledge_count");
                if (countNode == null || !countNode.isNumber()) {
                    countNode = item.get("document_count");
                }
                if (countNode != null && countNode.isNumber()) {
                    count = countNode.asInt();
                }
                result.add(new KbKnowledgeBaseVo(id, name == null ? id : name, count));
            }
        }
        return result;
    }

    @Override
    public KbSearchOutcome search(KbConnection conn, String plainKey, KbSearchQuery request) {
        ObjectNode payload = JSON.createObjectNode();
        payload.put("query", request.query() == null ? "" : request.query());
        ArrayNode ids = payload.putArray("knowledge_base_ids");
        for (String kbId : request.kbIds()) {
            ids.add(kbId);
        }
        payload.put("match_count", request.topK());
        String body = payload.toString();

        KbProviderException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "POST",
                    "/api/v1/knowledge-search",
                    HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8), "application/json");
                JsonNode root = parseSuccess(resp);
                List<KbSearchHit> hits = new ArrayList<>();
                JsonNode data = root.get("data");
                if (data != null && data.isArray()) {
                    for (JsonNode item : data) {
                        hits.add(new KbSearchHit(
                            textOrNull(item, "id"),
                            textOrNull(item, "content"),
                            textOrNull(item, "knowledge_id"),
                            textOrNull(item, "knowledge_title"),
                            numberOrNull(item, "score"),
                            textOrNull(item, "knowledge_base_id"),
                            extractPage(item)));
                    }
                }
                return new KbSearchOutcome(hits);
            } catch (KbProviderException e) {
                last = e;
                if (attempt == 0 && isSearchRetryable(e.errorType())) {
                    continue;
                }
                throw e;
            }
        }
        throw last == null ? new KbProviderException(KbErrorType.UNKNOWN, 0, "知识库检索失败") : last;
    }

    @Override
    public List<KbDocumentStatus> listDocuments(KbConnection conn, String plainKey, String kbId,
                                                int page, int size) {
        String path = "/api/v1/knowledge-bases/" + encodeSegment(kbId) + "/knowledge?page="
            + Math.max(1, page) + "&page_size=" + Math.max(1, size);
        KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "GET", path, null, null);
        JsonNode root = parseSuccess(resp);
        List<KbDocumentStatus> result = new ArrayList<>();
        JsonNode data = root.get("data");
        if (data != null && data.isArray()) {
            for (JsonNode item : data) {
                result.add(toDocumentStatus(item, null));
            }
        }
        return result;
    }

    @Override
    public KbDocumentStatus uploadDocument(KbConnection conn, String plainKey, String kbId,
                                           KbUploadFile file) {
        String path = "/api/v1/knowledge-bases/" + encodeSegment(kbId) + "/knowledge/file";
        String boundary = "----SmartDockKb" + UUID.randomUUID().toString().replace("-", "");
        String safeName = file.fileName() == null ? "file"
            : file.fileName().replace("\"", "'").replace("\r", "").replace("\n", "");
        String mime = file.mimeType() == null || file.mimeType().isBlank()
            ? "application/octet-stream" : file.mimeType();
        String head = "--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\n"
            + "Content-Type: " + mime + "\r\n\r\n";
        // 关闭外库自动摘要：小模型 CPU 摘要很慢且可能长时间停在 finalizing，影响台账状态闭环
        String tail = "\r\n--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"fileName\"\r\n\r\n"
            + safeName + "\r\n"
            + "--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"process_config\"\r\n\r\n"
            + "{\"summary_enabled\":false}\r\n"
            + "--" + boundary + "--\r\n";
        HttpRequest.BodyPublisher publisher;
        try {
            publisher = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofByteArray(head.getBytes(StandardCharsets.UTF_8)),
                HttpRequest.BodyPublishers.ofFile(file.path()),
                HttpRequest.BodyPublishers.ofByteArray(tail.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new KbProviderException(KbErrorType.BAD_REQUEST, 0, "待上传文件不可读");
        }
        KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "POST", path, publisher,
            "multipart/form-data; boundary=" + boundary);
        JsonNode root = parseSuccess(resp);
        JsonNode data = root.path("data");
        KbDocumentStatus status = toDocumentStatus(data, file.fileName());
        log.debug("WeKnora upload finished kbId={} status={}", kbId, status.uploadStatus());
        return status;
    }

    /** 文档详情（GET /api/v1/knowledge/{id}），供状态刷新 */
    public KbDocumentStatus getDocument(KbConnection conn, String plainKey, String externalDocId) {
        KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "GET",
            "/api/v1/knowledge/" + encodeSegment(externalDocId), null, null);
        JsonNode root = parseSuccess(resp);
        return toDocumentStatus(root.path("data"), null);
    }

    @Override
    public void deleteDocument(KbConnection conn, String plainKey, String kbId, String externalDocId) {
        try {
            KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "DELETE",
                "/api/v1/knowledge/" + encodeSegment(externalDocId), null, null);
            // 404 / success=false code=1003 由 parseSuccess 抛 NOT_FOUND，必须放在 try 内才能走幂等分支
            JsonNode root = parseSuccess(resp);
            String taskId = textOrNull(root.path("data"), "task_id");
            log.debug("WeKnora delete submitted kbId={} taskId={}", kbId, taskId);
        } catch (KbProviderException e) {
            if (e.errorType() == KbErrorType.NOT_FOUND) {
                // 外部已不存在：按幂等删除处理，允许继续删本地台账
                return;
            }
            throw e;
        }
    }

    @Override
    public void retryDocument(KbConnection conn, String plainKey, String kbId, String externalDocId) {
        KbHttpClient.Response resp = httpClient.execute(conn, plainKey, "POST",
            "/api/v1/knowledge/" + encodeSegment(externalDocId) + "/reparse", null, null);
        parseSuccess(resp);
    }

    private static boolean isSearchRetryable(KbErrorType type) {
        return type == KbErrorType.TIMEOUT
            || type == KbErrorType.RATE_LIMITED
            || type == KbErrorType.SERVER_ERROR
            || type == KbErrorType.NETWORK;
    }

    private static KbDocumentStatus toDocumentStatus(JsonNode data, String fallbackFileName) {
        String id = textOrNull(data, "id");
        String fileName = textOrNull(data, "file_name");
        if (fileName == null) {
            fileName = fallbackFileName;
        }
        String parseStatus = textOrNull(data, "parse_status");
        String errorMessage = textOrNull(data, "error_message");
        if (errorMessage != null) {
            // 外部错误文案长度不可信，写 kb_document.error_message varchar(1000) 前统一按展示口径截断
            errorMessage = truncate(errorMessage);
        }
        return new KbDocumentStatus(id, fileName, KbDocumentStatus.normalizeParseStatus(parseStatus),
            errorMessage);
    }

    /** 状态码 + 业务体统一分类；401/403 → UNAUTHORIZED，不重试 */
    private static JsonNode parseSuccess(KbHttpClient.Response resp) {
        int status = resp.status();
        if (status == 401 || status == 403) {
            throw new KbProviderException(KbErrorType.UNAUTHORIZED, status, "知识库鉴权失败（" + status + "）");
        }
        if (status == 429) {
            throw new KbProviderException(KbErrorType.RATE_LIMITED, status, "知识库限流（429）");
        }
        if (status >= 500) {
            throw new KbProviderException(KbErrorType.SERVER_ERROR, status, "知识库服务异常（" + status + "）");
        }
        if (status == 404) {
            throw new KbProviderException(KbErrorType.NOT_FOUND, status, "知识库资源不存在（404）");
        }
        if (status == 409) {
            throw new KbProviderException(KbErrorType.CONFLICT, status, "知识库资源冲突（409）");
        }
        if (status >= 400) {
            throw new KbProviderException(KbErrorType.BAD_REQUEST, status, "知识库请求被拒绝（" + status + "）");
        }
        if (status < 200 || status >= 300) {
            throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status, "知识库返回非预期状态");
        }
        JsonNode root;
        try {
            root = JSON.readTree(resp.body());
        } catch (Exception e) {
            throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status, "知识库响应不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status, "知识库响应结构非法");
        }
        if (root.has("success") && !root.path("success").asBoolean(true)) {
            int code = root.path("error").path("code").asInt(0);
            String message = root.path("error").path("message").asText("");
            KbErrorType type = mapErrorCode(code);
            String readable = message.isBlank() ? "知识库返回失败" : "知识库返回失败：" + truncate(message);
            throw new KbProviderException(type, status, readable);
        }
        return root;
    }

    private static KbErrorType mapErrorCode(int code) {
        return switch (code) {
            case 1001, 1002 -> KbErrorType.UNAUTHORIZED;
            case 1003 -> KbErrorType.NOT_FOUND;
            case 1005 -> KbErrorType.CONFLICT;
            case 1006 -> KbErrorType.RATE_LIMITED;
            case 1007, 1008 -> KbErrorType.SERVER_ERROR;
            case 1000, 1010 -> KbErrorType.BAD_REQUEST;
            default -> KbErrorType.UNKNOWN;
        };
    }

    private static String readableMessage(KbProviderException e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            return "知识库连接失败";
        }
        return truncate(message);
    }

    private static String truncate(String value) {
        if (value.length() <= MAX_ERROR_MESSAGE_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_ERROR_MESSAGE_LENGTH) + "…";
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.asText();
    }

    private static Double numberOrNull(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            return null;
        }
        return value.asDouble();
    }

    private static Integer extractPage(JsonNode hit) {
        Integer fromMeta = findPage(hit.get("metadata"));
        if (fromMeta != null) {
            return fromMeta;
        }
        Integer fromTop = findPage(hit);
        if (fromTop != null) {
            return fromTop;
        }
        JsonNode locators = hit.get("source_locators");
        if (locators != null && locators.isArray()) {
            for (JsonNode locator : locators) {
                Integer fromLocator = findPage(locator);
                if (fromLocator != null) {
                    return fromLocator;
                }
            }
        }
        return null;
    }

    private static Integer findPage(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        for (String key : PAGE_KEYS) {
            JsonNode value = node.get(key);
            if (value == null || value.isNull()) {
                continue;
            }
            if (value.isNumber()) {
                double d = value.asDouble();
                if (d >= 1 && d == Math.floor(d)) {
                    return (int) d;
                }
            } else if (value.isTextual()) {
                try {
                    int parsed = Integer.parseInt(value.asText().trim());
                    if (parsed >= 1) {
                        return parsed;
                    }
                } catch (NumberFormatException ignored) {
                    // 非数字页码不采信
                }
            }
        }
        return null;
    }

    private static String encodeSegment(String value) {
        if (value == null) {
            return "";
        }
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
