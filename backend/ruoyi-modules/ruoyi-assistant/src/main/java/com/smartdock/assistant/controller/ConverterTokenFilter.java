package com.smartdock.assistant.controller;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 转换工人接口的「先验令牌、再收请求体」门卫（2026-12-06 自抓）。
 *
 * <p>控制器方法体第一句就是查令牌，但轮到它的时候 Spring 已经把参数都准备好了——
 * 「交回 PDF」是 multipart（上限 500 MB），Web 容器（本仓是 Undertow）得把整个请求体收完、落到临时目录，
 * 才进方法体；心跳 / 失败是 JSON，底座的「可重复读」过滤器会先把请求体整个读进内存。
 * 这组地址又不在登录名单里（工人没有登录态）、公网经 nginx 就摸得到（nginx 限 100 MB），
 * 所以不带令牌的人也能让后端先收满 100 MB 再吃 401（12 机器实测，装门卫之前：80 MB 的请求体后端全收
 * （容器收包 82 MB）、写进临时文件（/tmp 涨 131 MB），收完才回；发 1 MB 停住，6 秒内一个字节都不回）。</p>
 *
 * <p>装上门卫后同一个脚本复测（2026-12-06 17:14，12 机器）：错令牌、不带令牌、路径里把 {@code i} 编成
 * {@code %69}（{@code /assistant/conversion/%69nternal/…}，路由照样认）三种写法都是 4–7 毫秒内回 401，
 * 后端只收到 0.2–0.3 MB（断开前已在途的数据），临时目录一个字节没涨；对的令牌两种路径写法照常进
 * （404「没有这件转换任务」）。证据在 {@code .workshop/tmp/20261206-fw12/tok-v5-before.out} /
 * {@code tok-v5-after.out}。</p>
 *
 * <p>本过滤器排在其余所有会读请求体的过滤器之前（{@link #ORDER}）：令牌不对直接 401，请求体不碰。
 * 唯一排在它前面、又会读请求体的是底座的接口解密过滤器（{@code CryptoFilter}，已经在链的最前，本过滤器挪不到它前面）：
 * 它按「请求头带没带加密钥匙」来分，带了就把请求体读进内存——而加密用的公钥是公开的，谁都能造。
 * 所以那条路另外加了上限：请求体最多读 1 MB 就回 413（{@code DecryptRequestBodyWrapper#MAX_BODY_BYTES}，
 * 第三轮多审 dspro P1-1，2026-12-06）。也就是说不带令牌的人最多让后端收 1 MB，不再是 100 MB。
 * 控制器里那道检查原样保留：这里万一没注册上，它还在。两边比对用的是同一份 {@link ConverterTokens}。</p>
 *
 * <p>路径判断宁宽不窄：解码后的路径里带着 {@value #INTERNAL_PATH} 这一段就归它管
 * （Spring 路由认的就是这条解码后的路径；多管到的只会是本来就不存在的地址）。</p>
 */
@Component
@Order(ConverterTokenFilter.ORDER)
public class ConverterTokenFilter extends OncePerRequestFilter {

    /**
     * 排在链路号（最前，日志里才有 traceId）、XSS 过滤器和接口解密过滤器之后，其余会读请求体的过滤器之前——
     * 后者（底座的「可重复读」等）都没标先后 = 排最后。接口解密那一个已经在最前、挪不动，
     * 它那条路读请求体有 1 MB 上限兜着（见类注释）。
     */
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 2;
    static final String INTERNAL_PATH = "/assistant/conversion/internal";
    static final String TOKEN_HEADER = "X-Converter-Token";

    private final String token;

    public ConverterTokenFilter(@Value("${SMARTDOCK_CONVERTER_TOKEN:}") String token) {
        this.token = ConverterTokens.normalize(token);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !pathOf(request).contains(INTERNAL_PATH);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String reason = ConverterTokens.rejectReason(token, request.getHeader(TOKEN_HEADER));
        if (reason == null) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader("X-Content-Type-Options", "nosniff");
        // 和控制器自己拒绝时的响应一个形状（工人只认 401，正文里的 code 便于排查）。原因句里没有引号和反斜杠
        response.getWriter().write("{\"ok\":false,\"code\":\"TOKEN\",\"message\":\"" + reason + "\"}");
    }

    /** 解码后的路径：真实容器里走 getServletPath()（+ getPathInfo()），为空才用 getRequestURI() 去掉上下文路径兜底 */
    static String pathOf(HttpServletRequest request) {
        String path = request.getServletPath();
        if (request.getPathInfo() != null) {
            path = (path == null ? "" : path) + request.getPathInfo();
        }
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI().substring(request.getContextPath().length());
        }
        return path;
    }
}
