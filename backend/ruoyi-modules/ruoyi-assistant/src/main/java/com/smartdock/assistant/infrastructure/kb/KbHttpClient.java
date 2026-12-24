package com.smartdock.assistant.infrastructure.kb;

import com.smartdock.assistant.domain.gateway.kb.KbErrorType;
import com.smartdock.assistant.domain.gateway.kb.KbProviderException;
import com.smartdock.assistant.domain.model.KbConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 知识库出站 HTTP 客户端（WP2）。
 *
 * <p>固定口径：连接超时 3 秒 / 读取超时 5 秒（连接配置的 timeout_ms 更小时取更小值）；
 * 响应体上限 5 MB（超限按 {@code INVALID_RESPONSE} 拒绝）；不自动跟随重定向——手工逐跳跟随，
 * 每一跳都过 {@link KbSsrfGuard} 复核，且只允许同源（同协议同主机同端口）重定向——
 * 跨源或 https→http 降级一律拒绝，避免把 {@code X-API-Key} / {@code X-Tenant-Id} 带给第三方；
 * 鉴权头由调用方传入明文，不落日志、不进异常消息。只做单次请求，重试策略由适配器决定。</p>
 */
@Component
public class KbHttpClient {

    public static final long DEFAULT_CONNECT_TIMEOUT_MS = 3_000L;
    public static final long DEFAULT_READ_TIMEOUT_MS = 5_000L;
    public static final int DEFAULT_MAX_BODY_BYTES = 5 * 1024 * 1024;
    private static final int MAX_REDIRECT_HOPS = 3;
    private static final Set<Integer> REDIRECT_STATUS = Set.of(301, 302, 303, 307, 308);
    /** 响应体读取放到虚拟线程，确保读取超时同时约束响应头与响应体 */
    private static final ExecutorService BODY_READERS = new ThreadPoolExecutor(
        0, Integer.MAX_VALUE, 60L, TimeUnit.SECONDS, new SynchronousQueue<>(),
        Thread.ofVirtual().name("kb-body-reader-", 0).factory());

    private final KbSsrfGuard ssrfGuard;
    private final long connectTimeoutMs;
    private final long readTimeoutMs;
    private final int maxBodyBytes;
    private final HttpClient httpClient;

    @Autowired
    public KbHttpClient(KbSsrfGuard ssrfGuard) {
        this(ssrfGuard, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS, DEFAULT_MAX_BODY_BYTES);
    }

    KbHttpClient(KbSsrfGuard ssrfGuard, long connectTimeoutMs, long readTimeoutMs, int maxBodyBytes) {
        this.ssrfGuard = ssrfGuard;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.maxBodyBytes = maxBodyBytes;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(connectTimeoutMs))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    /** 原始响应（HTTP 错误状态不抛异常，由适配器统一分类） */
    public record Response(int status, String body, String contentType) {
    }

    /**
     * 发起一次请求（含逐跳重定向复核；不含重试）。
     *
     * @param method         GET / POST / DELETE
     * @param path           以 {@code /} 开头的路径（可带查询串）
     * @param bodyPublisher  请求体，可为 null
     * @param contentType    请求 Content-Type，可为 null
     */
    public Response execute(KbConnection conn, String plainKey, String method, String path,
                            HttpRequest.BodyPublisher bodyPublisher, String contentType) {
        boolean allowPrivate = "1".equals(conn.getAllowPrivateNetwork());
        String baseUrl = KbSsrfGuard.normalizeBaseUrl(conn.getBaseUrl());
        URI baseUri = ssrfGuard.validate(baseUrl, allowPrivate);
        String targetUrl = baseUri.toString() + (path == null ? "" : path);
        URI currentUri = ssrfGuard.validate(targetUrl, allowPrivate);

        long requestTimeoutMs = readTimeoutMs;
        Integer connTimeout = conn.getTimeoutMs();
        if (connTimeout != null && connTimeout > 0 && connTimeout < requestTimeoutMs) {
            requestTimeoutMs = connTimeout;
        }

        String currentMethod = method;
        HttpRequest.BodyPublisher currentBody = bodyPublisher;
        for (int hop = 0; hop <= MAX_REDIRECT_HOPS; hop++) {
            long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(requestTimeoutMs);
            HttpRequest request = buildRequest(currentUri, plainKey, conn.getWorkspaceRef(),
                currentMethod, currentBody, contentType, requestTimeoutMs);
            HttpResponse<InputStream> response;
            CompletableFuture<HttpResponse<InputStream>> sendFuture =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
            try {
                long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
                response = sendFuture.get(remainingMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                sendFuture.cancel(true);
                throw new KbProviderException(KbErrorType.TIMEOUT, 0, "知识库请求超时");
            } catch (InterruptedException e) {
                sendFuture.cancel(true);
                Thread.currentThread().interrupt();
                throw new KbProviderException(KbErrorType.NETWORK, 0, "知识库请求被中断");
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof HttpTimeoutException) {
                    throw new KbProviderException(KbErrorType.TIMEOUT, 0, "知识库请求超时");
                }
                throw new KbProviderException(KbErrorType.NETWORK, 0, "知识库网络不可达");
            }

            int status = response.statusCode();
            if (REDIRECT_STATUS.contains(status)) {
                String location = response.headers().firstValue("Location").orElse(null);
                closeQuietly(response.body());
                if (location == null || location.isBlank()) {
                    throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status, "知识库重定向缺少 Location");
                }
                if (hop == MAX_REDIRECT_HOPS) {
                    throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status, "知识库重定向次数过多");
                }
                URI nextUri;
                try {
                    nextUri = currentUri.resolve(location.trim());
                } catch (IllegalArgumentException e) {
                    throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status, "知识库重定向地址非法");
                }
                // 每一跳都按同一 SSRF 规则复核（云元数据 / link-local 永远拒绝）
                URI validatedNext = ssrfGuard.validate(nextUri.toString(), allowPrivate);
                if (!sameOrigin(baseUri, validatedNext)) {
                    throw new KbProviderException(KbErrorType.INVALID_RESPONSE, status,
                        "知识库重定向不允许跨源或协议降级");
                }
                currentUri = validatedNext;
                // 303 一律改 GET；301/302 只对 POST 做浏览器式改写，DELETE/PUT 必须保留方法，避免「删除变查询」
                if (status == 303 || ((status == 301 || status == 302)
                    && "POST".equalsIgnoreCase(currentMethod))) {
                    currentMethod = "GET";
                    currentBody = null;
                }
                continue;
            }

            String body = readBoundedWithDeadline(response.body(), deadlineNanos);
            String responseType = response.headers().firstValue("Content-Type").orElse("");
            return new Response(status, body, responseType);
        }
        throw new KbProviderException(KbErrorType.INVALID_RESPONSE, 0, "知识库重定向次数过多");
    }

    private static boolean sameOrigin(URI base, URI next) {
        return base.getScheme() != null && base.getScheme().equalsIgnoreCase(next.getScheme())
            && base.getHost() != null && base.getHost().equalsIgnoreCase(next.getHost())
            && effectivePort(base) == effectivePort(next);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() > 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private HttpRequest buildRequest(URI uri, String plainKey, String workspaceRef, String method,
                                     HttpRequest.BodyPublisher body, String contentType,
                                     long requestTimeoutMs) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofMillis(requestTimeoutMs))
            .header("Accept", "application/json");
        if (plainKey != null && !plainKey.isBlank()) {
            builder.header("X-API-Key", plainKey);
        }
        if (workspaceRef != null && !workspaceRef.isBlank()) {
            builder.header("X-Tenant-Id", workspaceRef);
        }
        if (contentType != null && !contentType.isBlank()) {
            builder.header("Content-Type", contentType);
        }
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : body);
        return builder.build();
    }

    /** 读取响应体同样受请求总时限约束（HttpRequest.timeout 只覆盖到收到响应头） */
    private String readBoundedWithDeadline(InputStream in, long deadlineNanos) {
        CompletableFuture<String> bodyFuture = CompletableFuture.supplyAsync(() -> readBounded(in), BODY_READERS);
        try {
            long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
            return bodyFuture.get(remainingMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            bodyFuture.cancel(true);
            closeQuietly(in);
            throw new KbProviderException(KbErrorType.TIMEOUT, 0, "知识库请求超时");
        } catch (InterruptedException e) {
            bodyFuture.cancel(true);
            closeQuietly(in);
            Thread.currentThread().interrupt();
            throw new KbProviderException(KbErrorType.NETWORK, 0, "知识库请求被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof KbProviderException pe) {
                throw pe;
            }
            throw new KbProviderException(KbErrorType.NETWORK, 0, "读取知识库响应失败");
        }
    }

    private String readBounded(InputStream rawStream) {
        try (InputStream in = rawStream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBodyBytes) {
                    throw new KbProviderException(KbErrorType.INVALID_RESPONSE, 0,
                        "知识库响应体超过大小上限");
                }
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new KbProviderException(KbErrorType.NETWORK, 0, "读取知识库响应失败");
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (IOException ignored) {
            // 重定向响应体无需读取
        }
    }
}
