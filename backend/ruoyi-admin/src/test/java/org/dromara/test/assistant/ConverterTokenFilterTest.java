package org.dromara.test.assistant;

import com.smartdock.assistant.controller.ConverterTokenFilter;
import com.smartdock.assistant.controller.WorkspaceUploadSizeFilter;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.encrypt.config.ApiDecryptAutoConfiguration;
import org.dromara.common.encrypt.properties.ApiDecryptProperties;
import org.dromara.common.web.config.FilterConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.OrderUtils;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 转换工人接口的「先验令牌、再收请求体」门卫（2026-12-06 自抓）。
 *
 * <p>病根：控制器方法体第一句才查令牌，可轮到它时 Spring 已经把参数准备好了——「交回 PDF」的
 * multipart（上限 500 MB）整个收完落了盘，心跳 / 失败的 JSON 被底座「可重复读」过滤器整个读进了内存。
 * 这组地址又不在登录名单里、公网经 nginx 摸得到（nginx 限 100 MB）：不带令牌的人也能让后端先收满再吃 401。</p>
 *
 * <p>不起 Spring 容器：拿 Spring 自带的 Mock 请求 / 过滤器链，链尾挂一个只会做记号的小 Servlet——
 * 它被调用就说明请求被放进去了；请求体三个读口全改成「一碰就报错」的诱饵，门卫读了请求体测试当场失败。</p>
 */
@Tag("local")
class ConverterTokenFilterTest {

    private static final String TOKEN = "tok-123";
    private static final String ROOT = "/assistant/conversion/internal";
    /** 工人协议的五个地址（方法 + 路径），和 AssistantConversionInternalController 一一对应 */
    private static final String[][] WORKER_CALLS = {
        {"GET", ROOT + "/claim"}, {"POST", ROOT + "/heartbeat"}, {"GET", ROOT + "/7/source"},
        {"POST", ROOT + "/7/complete"}, {"POST", ROOT + "/7/fail"}};

    /** 链尾的记号：真正干活的控制器和「会读请求体」的过滤器在单测里就是它 */
    private static class MarkerServlet extends HttpServlet {
        private boolean reached;

        @Override
        protected void service(HttpServletRequest req, HttpServletResponse resp) {
            reached = true;
            resp.setStatus(200);
        }
    }

    private final MarkerServlet marker = new MarkerServlet();

    private static MockHttpServletRequest call(String method, String path, String header) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path) {
            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("门卫不该去读请求体");
            }

            @Override
            public BufferedReader getReader() {
                throw new AssertionError("门卫不该去读请求体");
            }

            @Override
            public String getParameter(String name) {
                throw new AssertionError("门卫不该去解析参数（表单参数会读请求体）");
            }
        };
        request.setContentType("multipart/form-data; boundary=x");
        if (header != null) {
            request.addHeader("X-Converter-Token", header);
        }
        return request;
    }

    private MockHttpServletResponse run(ConverterTokenFilter filter, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain(marker));
        return response;
    }

    @Test
    void wrongOrMissingTokenOnAnyWorkerEndpointIsRefusedWithoutReadingTheBody() throws Exception {
        ConverterTokenFilter filter = new ConverterTokenFilter(TOKEN);
        List<String> problems = new ArrayList<>();
        for (String[] call : WORKER_CALLS) {
            // 大小写不同也算不对：配置值不会因为「看着差不多」被放过
            for (String header : new String[] {null, "", "wrong", "TOK-123"}) {
                MockHttpServletResponse response = run(filter, call(call[0], call[1], header));
                String tag = call[0] + " " + call[1] + " 请求头令牌=[" + header + "]";
                if (response.getStatus() != 401) {
                    problems.add(tag + " 回了 " + response.getStatus());
                }
                String body = response.getContentAsString(StandardCharsets.UTF_8);
                if (!body.contains("\"code\":\"TOKEN\"") || !body.contains("令牌不对")) {
                    problems.add(tag + " 正文不对：" + body);
                }
                if (!"nosniff".equals(response.getHeader("X-Content-Type-Options"))) {
                    problems.add(tag + " 少防嗅探头");
                }
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
        assertFalse(marker.reached, "令牌不对的请求不该走到后面（后面才有会读请求体的过滤器）");
    }

    @Test
    void theRightTokenGoesThroughToTheRestOfTheChain() throws Exception {
        // 配置值前后带空白 = 规整后一样认（和控制器同一个规整）
        ConverterTokenFilter filter = new ConverterTokenFilter("  tok-123  ");
        for (String[] call : WORKER_CALLS) {
            assertEquals(200, run(filter, call(call[0], call[1], TOKEN)).getStatus(), call[1]);
        }
        assertTrue(marker.reached);
    }

    @Test
    void whenNoTokenIsConfiguredNobodyGetsInEvenWithAnEmptyHeader() throws Exception {
        for (String configured : new String[] {null, "", "   "}) {
            ConverterTokenFilter filter = new ConverterTokenFilter(configured);
            for (String header : new String[] {null, "", "anything"}) {
                MockHttpServletResponse response =
                    run(filter, call("POST", ROOT + "/7/complete", header));
                String tag = "配置=[" + configured + "] 请求头=[" + header + "]";
                assertEquals(401, response.getStatus(), "没配令牌就不许放行：" + tag);
                assertTrue(response.getContentAsString(StandardCharsets.UTF_8).contains("没有配置令牌"), tag);
            }
        }
        assertFalse(marker.reached);
    }

    @Test
    void anythingThatIsNotTheWorkerProtocolIsNotGuarded() throws Exception {
        ConverterTokenFilter filter = new ConverterTokenFilter(TOKEN);
        // 网页侧的转换接口、会话文件上传口都不带工人令牌，不能被这个门卫误伤
        for (String[] other : new String[][] {
            {"POST", "/assistant/conversion/tasks"}, {"GET", "/assistant/conversion/tasks"},
            {"POST", "/assistant/conversion/7/cancel"}, {"POST", "/assistant/conversion/7/retry"},
            {"POST", "/assistant/workspace/file/upload"}, {"GET", "/assistant/workspace/file/list"}}) {
            MockHttpServletResponse response = run(filter, call(other[0], other[1], null));
            assertEquals(200, response.getStatus(), other[1] + " 不归这个门卫管");
        }
        assertTrue(marker.reached);
    }

    @Test
    void anEncodedAddressCannotSlipPastBecauseTheDecodedPathIsWhatMatters() throws Exception {
        // 真实容器里 getRequestURI() 是原样的（%69 没解码）、getServletPath() 是解码后的——Spring 路由认后者。
        // 只看原样地址的话，把 internal 写成 %69nternal 就绕过去了
        MockHttpServletRequest request = call("GET", "/assistant/conversion/%69nternal/claim", null);
        request.setServletPath(ROOT + "/claim");

        assertEquals(401, run(new ConverterTokenFilter(TOKEN), request).getStatus());
        assertFalse(marker.reached);
    }

    @Test
    void aContextPathOrAServletPrefixDoesNotHideTheAddress() throws Exception {
        ConverterTokenFilter filter = new ConverterTokenFilter(TOKEN);
        // 部署在子路径下：requestURI 带着上下文路径，servletPath 为空
        MockHttpServletRequest underContext = call("POST", "/smartdock" + ROOT + "/7/fail", null);
        underContext.setContextPath("/smartdock");
        assertEquals(401, run(filter, underContext).getStatus(), "带上下文路径的也要挡");
        // DispatcherServlet 挂了前缀：servletPath 只有前缀，真正的路径在 pathInfo 里
        MockHttpServletRequest prefixed = call("POST", "/api" + ROOT + "/heartbeat", null);
        prefixed.setServletPath("/api");
        prefixed.setPathInfo(ROOT + "/heartbeat");
        assertEquals(401, run(filter, prefixed).getStatus(), "挂了前缀的也要挡");
        assertFalse(marker.reached);
    }

    @Test
    void theRefusalLooksExactlyLikeTheControllersOwn() throws Exception {
        // 工人只认 401；正文和控制器自己拒绝时一个形状（{"ok":false,"code":"TOKEN","message":…}），排查时不用记两套
        MockHttpServletResponse response =
            run(new ConverterTokenFilter(TOKEN), call("GET", ROOT + "/claim", "wrong"));

        assertEquals(401, response.getStatus());
        assertEquals("application/json", response.getContentType().split(";")[0]);
        assertEquals("{\"ok\":false,\"code\":\"TOKEN\",\"message\":\"令牌不对\"}",
            response.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void itRunsBeforeAnyFilterThatReadsTheBody() throws Exception {
        // 没标先后 = 排最后（Spring Boot 对没标先后的过滤器就是按这个值排的）
        int mine = OrderUtils.getOrder(ConverterTokenFilter.class, Ordered.LOWEST_PRECEDENCE);
        // ① 链路号过滤器排最前（日志里才有 traceId，它不读请求体）——门卫排在它后面
        assertTrue(mine > FilterRegistrationBean.HIGHEST_PRECEDENCE, "不该抢在链路号过滤器前面：" + mine);
        // ② 底座「可重复读」过滤器会把 JSON 请求体整个读进内存；它没标先后 = 默认值 = 排最后。门卫必须比它靠前，
        // 否则「先验令牌」又变成「先读进内存再验」
        FilterRegistration repeatable = FilterConfig.class.getMethod("repeatableFilter")
            .getAnnotation(FilterRegistration.class);
        assertTrue(mine < repeatable.order(),
            "门卫的先后（" + mine + "）必须小于「可重复读」过滤器的（" + repeatable.order() + "）");
        // ③ 上传口的 413 门卫只看声明的大小、不读请求体；它排在门卫后面
        int upload = OrderUtils.getOrder(WorkspaceUploadSizeFilter.class, Ordered.LOWEST_PRECEDENCE);
        assertTrue(mine < upload, "门卫的先后（" + mine + "）必须小于上传门卫的（" + upload + "）");
        // ④ 全仓只有一个「排在门卫前面、又会读请求体」的过滤器：接口解密（第三轮多审 dspro P1-1）。
        //    它的先后号已经是整数最小值，门卫排不到它前面去；所以改成给它的读取设上限——
        //    DecryptRequestBodyWrapperLimitTest 钉着「最多读到 1 MB 就停」。这里钉的是「确实只有它一个」：
        //    顺序一变这里就红，提醒把 ConverterTokenFilter 的注释、design-decisions #24 一起改
        FilterRegistration crypto = ApiDecryptAutoConfiguration.class
            .getMethod("cryptoFilter", ApiDecryptProperties.class).getAnnotation(FilterRegistration.class);
        assertEquals(FilterRegistrationBean.HIGHEST_PRECEDENCE, crypto.order(), "接口解密过滤器的先后变了");
        assertTrue(crypto.order() < mine, "接口解密排在门卫前面是已知事实（靠读取上限兜住）；它挪到门卫后面了的话，改注释");
    }
}
