package com.smartdock.assistant.controller;

import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 会话文件上传的「先看大小、再收请求体」门卫（多审 C 席 P2-7，2026-12-06）。
 *
 * <p>Spring 的 multipart 上限是全站共用的（默认 500 MB），而会话文件夹单文件只收 10 MB；
 * 等控制器里 {@code file.getSize()} 去判的时候，请求体已经整个收完了。浏览器上传必带
 * {@code Content-Length}，所以在过滤器里先比一下声明的大小：超了直接回 413，一个字节的文件内容都不读。</p>
 *
 * <p><b>这道门只在「容器上限 ≥ 会话单文件上限」时管用</b>（2026-12-06 在 12 机器上活体实测，J20）：
 * Web 容器（本仓是 Undertow）对带 {@code Content-Length} 的 multipart 请求，在<b>进任何 Servlet 过滤器之前</b>
 * 就按它自己的上限（{@code spring.servlet.multipart.max-request-size}）比声明的大小，超了直接掐断连接——
 * 浏览器只看到「连接被重置」，这个门卫、控制器里「容器拒了就翻成人话」的处理器都走不到。
 * 把容器上限调到 10 MB 以下时就是这样；所以启动时会核一下两个上限，倒挂就在日志里明说
 * （{@link #containerLimitWarning}）。默认配置（500 MB）下 10–500 MB 的上传走得到这里。</p>
 *
 * <p><b>这句提示送不送得到，看客户端怎么连</b>（同日在 12 上实测，默认配置传 11 MB）：经前端网关（nginx 先把
 * 请求体收完再转）的浏览器上传拿得到 413 ＋ 人话；绕过网关直连后端端口时，命令行客户端（curl）也拿得到，
 * 但浏览器的上传只看到「网络错误」（net::ERR_FAILED）——回 413 时不读请求体，按现象推断是对方还没发完
 * 连接就关了（这一步没有抓包验证）。本仓的部署都经网关，前端也先在浏览器里按上限筛过一遍。</p>
 *
 * <p>这里只是提前挡，不是唯一的闸：没带 Content-Length（分块上传，超了容器上限同样是断开连接，
 * 浏览器不这么传）或声明值撒谎的，仍由控制器 {@code file.getSize()} 和存储层按真实字节数兜底。
 * 只管 {@code POST /assistant/workspace/file/upload} 这一个地址，别的上传口（附件、OSS）各有各的上限，不归它管。</p>
 */
@Component
public class WorkspaceUploadSizeFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceUploadSizeFilter.class);

    public static final String UPLOAD_PATH = "/assistant/workspace/file/upload";
    /** 文件外面那层 multipart 表单（threadId 字段 + 分界线 + 请求头）留的余量 */
    public static final long ENVELOPE_ALLOWANCE = 64L * 1024;
    private static final String TOO_BIG_HEAD = "文件太大：单个文件最多 "
        + (WorkspaceStore.DEFAULT_FILE_LIMIT >> 20) + " MB，这份大约有 ";
    private static final String TOO_BIG_TAIL = " MB（把文件拆小一点再传，或者只传要处理的那几张表）";

    /**
     * 容器自己的上传上限（yml 的 {@code spring.servlet.multipart}；-1 = 不限）。只用来在启动时核有没有倒挂，
     * 原样接字符串、自己解析：不依赖配置绑定，写不了也不影响启动。
     */
    @Value("${spring.servlet.multipart.max-file-size:-1}")
    private String multipartFileMax = "-1";
    @Value("${spring.servlet.multipart.max-request-size:-1}")
    private String multipartRequestMax = "-1";

    @Override
    protected void initFilterBean() {
        String warning = containerLimitWarning(multipartFileMax, multipartRequestMax);
        if (warning != null) {
            log.warn("[WorkspaceUpload] {}", warning);
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        boolean uploadCall = "POST".equalsIgnoreCase(request.getMethod())
            && UPLOAD_PATH.equals(pathOf(request));
        return !uploadCall;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long declared = request.getContentLengthLong();
        if (exceeds(declared)) {
            response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader("X-Content-Type-Options", "nosniff");
            // 向上取整：刚超一点时说「大约有 11 MB」，说成「大约有 10 MB」读起来像没超。
            // 这几句人话里没有引号和反斜杠，直接拼即可
            response.getWriter().write("{\"code\":413,\"msg\":\"" + TOO_BIG_HEAD
                + ((declared + (1L << 20) - 1) >> 20) + TOO_BIG_TAIL + "\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    /** 声明的请求体大小是否已经超过「单文件上限 + 表单余量」；-1 = 没声明，放行交给后面的真实字节数判 */
    public static boolean exceeds(long declaredContentLength) {
        return declaredContentLength > WorkspaceStore.DEFAULT_FILE_LIMIT + ENVELOPE_ALLOWANCE;
    }

    /**
     * 容器上限比这里的门槛还低时要说的那句（{@code null} = 没倒挂）。
     * 纯函数：数字都算好了才拼话，单测不用起容器。
     *
     * @param fileMax    {@code spring.servlet.multipart.max-file-size} 原文（如 {@code 500MB}；-1 = 不限）
     * @param requestMax {@code spring.servlet.multipart.max-request-size} 原文
     */
    public static String containerLimitWarning(String fileMax, String requestMax) {
        long file = bytesOf(fileMax);
        long request = bytesOf(requestMax);
        long line = WorkspaceStore.DEFAULT_FILE_LIMIT + ENVELOPE_ALLOWANCE;
        if (Math.min(file, request) >= line) {
            return null;
        }
        return "容器的上传上限（spring.servlet.multipart，单个文件 " + limitText(file) + "、整个请求 "
            + limitText(request) + "）比会话单文件上限（" + (WorkspaceStore.DEFAULT_FILE_LIMIT >> 20)
            + " MB）还小：超过容器上限的上传会被容器在进过滤器之前直接断开，用户只看到「网络错误」，"
            + "拿不到「文件太大」的提示。要给用户提示，把这两个上限调到 " + mbOf(line) + " MB 以上";
    }

    /** 上限的字节数；不限 / 写错了 / 不认识 = {@link Long#MAX_VALUE}（真正的闸在控制器和存储层） */
    private static long bytesOf(String raw) {
        try {
            long bytes = DataSize.parse(raw == null ? "-1" : raw.trim()).toBytes();
            return bytes > 0 ? bytes : Long.MAX_VALUE;
        } catch (RuntimeException e) {
            return Long.MAX_VALUE;
        }
    }

    private static String limitText(long bytes) {
        return bytes == Long.MAX_VALUE ? "不限" : mbOf(bytes) + " MB";
    }

    private static long mbOf(long bytes) {
        return (bytes + (1L << 20) - 1) >> 20;
    }

    private static String pathOf(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI().substring(request.getContextPath().length());
        }
        return path;
    }
}
