package org.dromara.test.assistant;

import com.smartdock.assistant.controller.WorkspaceUploadSizeFilter;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话文件上传的「先看大小再收请求体」门卫（多审 C 席 P2-7）。
 *
 * <p>不起 Spring 容器、不碰磁盘：拿 Spring 自带的 Mock 请求 / 响应 / 过滤器链，
 * 链尾挂一个只会做记号的小 Servlet——它被调用，就说明请求被放进去了。</p>
 *
 * <p>路径有两条来路：真实容器里走 {@code getServletPath()}；它为空时才兜底用 {@code getRequestURI()}
 * 去掉上下文路径。两条都要有用例钉住，改坏任何一条都得红。</p>
 */
@Tag("local")
class WorkspaceUploadSizeFilterTest {

    private static final String UPLOAD = "/assistant/workspace/file/upload";
    private static final long LIMIT = WorkspaceStore.DEFAULT_FILE_LIMIT + WorkspaceUploadSizeFilter.ENVELOPE_ALLOWANCE;

    /** 链尾的记号：真正干活的控制器在单测里就是它 */
    private static class MarkerServlet extends HttpServlet {
        private boolean reached;

        @Override
        protected void service(HttpServletRequest req, HttpServletResponse resp) {
            reached = true;
            resp.setStatus(200);
        }
    }

    private final WorkspaceUploadSizeFilter filter = new WorkspaceUploadSizeFilter();
    private final MarkerServlet marker = new MarkerServlet();

    private static MockHttpServletRequest post(String path, long contentLength) {
        // Mock 请求的 Content-Length 是按内容算的；这里要的是「声明多大」本身，所以直接报数
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path) {
            @Override
            public long getContentLengthLong() {
                return contentLength; // -1 = 没带 Content-Length（分块上传）
            }
        };
        request.setServletPath("");
        request.setContentType("multipart/form-data; boundary=x");
        return request;
    }

    private MockHttpServletResponse run(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain(marker));
        return response;
    }

    @Test
    void oversizeUploadIsRejectedBeforeTheBodyIsRead() throws Exception {
        MockHttpServletResponse response = run(post(UPLOAD, LIMIT + 1));

        assertFalse(marker.reached, "超限的请求不该走到控制器");
        assertEquals(413, response.getStatus());
        assertEquals("application/json", response.getContentType().split(";")[0]);
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"code\":413"), body);
        assertTrue(body.contains("单个文件最多 10 MB"), body);
        // 带上「这份大约有多大」：比上限多 64 KB 出头，向上取整说 11 MB（控制器那条老提示也有这个数）
        assertTrue(body.contains("这份大约有 11 MB"), body);
    }

    @Test
    void uploadAtTheLimitStillGoesThrough() throws Exception {
        MockHttpServletResponse response = run(post(UPLOAD, LIMIT));

        assertTrue(marker.reached);
        assertEquals(200, response.getStatus());
    }

    @Test
    void smallUploadGoesThrough() throws Exception {
        MockHttpServletResponse response = run(post(UPLOAD, 1024));

        assertTrue(marker.reached);
        assertEquals(200, response.getStatus());
    }

    @Test
    void servletPathBranchGuardsToo() throws Exception {
        // 真实容器里 DispatcherServlet 映射在根路径：路径走 getServletPath()，不走兜底的 getRequestURI()
        MockHttpServletRequest request = post("", LIMIT + 1);
        request.setServletPath(UPLOAD);

        MockHttpServletResponse response = run(request);

        assertFalse(marker.reached, "走 getServletPath() 的请求也要被挡");
        assertEquals(413, response.getStatus());
    }

    @Test
    void contextPathIsStrippedBeforeComparing() throws Exception {
        // 部署在子路径下（如 /smartdock）：requestURI 带着上下文路径，比较前要先去掉
        MockHttpServletRequest request = post("/smartdock" + UPLOAD, LIMIT + 1);
        request.setContextPath("/smartdock");

        MockHttpServletResponse response = run(request);

        assertFalse(marker.reached, "带上下文路径的请求也要被挡");
        assertEquals(413, response.getStatus());
    }

    @Test
    void missingContentLengthIsNotRejectedHere() throws Exception {
        // 分块上传没有声明大小：这个门卫放行，由控制器按真实字节数兜底
        assertEquals(200, run(post(UPLOAD, -1)).getStatus());
        assertTrue(marker.reached);
    }

    @Test
    void otherPathsAreNotGuarded() throws Exception {
        for (String path : new String[] {
            "/assistant/workspace/file/restore", "/resource/oss/upload",
            "/assistant/conversion/internal/1/complete"}) {
            MockHttpServletResponse response = run(post(path, LIMIT + 1));
            assertEquals(200, response.getStatus(), path + " 不归这个门卫管");
        }
        assertTrue(marker.reached);
    }

    @Test
    void nonPostToTheUploadPathIsNotGuarded() throws Exception {
        MockHttpServletRequest get = post(UPLOAD, LIMIT + 1);
        get.setMethod("GET");

        MockHttpServletResponse response = run(get);

        assertTrue(marker.reached);
        assertEquals(200, response.getStatus());
    }

    @Test
    void tenMegabytesPlusEnvelopeIsTheLine() {
        assertEquals(10L * 1024 * 1024 + 64L * 1024, LIMIT);
        assertTrue(WorkspaceUploadSizeFilter.exceeds(LIMIT + 1));
        assertFalse(WorkspaceUploadSizeFilter.exceeds(LIMIT));
        assertFalse(WorkspaceUploadSizeFilter.exceeds(-1));
    }

    @Test
    void aServerWideLimitBelowTheLineIsCalledOutAtStartup() {
        // J20 活体取证（2026-12-06，12 机器）：把容器的上传上限调到 1 MB、传 2 MB，连接直接被重置——
        // 容器（Undertow）在进任何 Servlet 过滤器之前就按自己的上限掐连接，这道门卫和控制器的人话都走不到。
        // 拦不了，只能在启动时把「两个上限倒挂」明说出来
        String warning = WorkspaceUploadSizeFilter.containerLimitWarning("1MB", "1MB");

        assertNotNull(warning);
        assertTrue(warning.contains("1 MB"), "要说出容器的上限是多少: " + warning);
        assertTrue(warning.contains("10 MB"), "要说出被压过的是哪个上限: " + warning);
        assertTrue(warning.contains("断开"), "要说清后果: " + warning);
        assertTrue(warning.contains("调到"), "要给出路: " + warning);
    }

    @Test
    void theDefaultLimitsProduceNoWarningAndTheEdgeIsExact() {
        long line = 10L * 1024 * 1024 + WorkspaceUploadSizeFilter.ENVELOPE_ALLOWANCE;
        // 默认配置 / 都不限：没问题
        assertNull(WorkspaceUploadSizeFilter.containerLimitWarning("500MB", "500MB"));
        assertNull(WorkspaceUploadSizeFilter.containerLimitWarning("-1", "-1"));
        // 只限了一头：拿小的那个比
        assertNull(WorkspaceUploadSizeFilter.containerLimitWarning("20MB", "-1"));
        String one = WorkspaceUploadSizeFilter.containerLimitWarning("1MB", "-1");
        assertNotNull(one);
        assertTrue(one.contains("不限"), "没限的那头要说「不限」，不能显示成一个怪数: " + one);
        // 写错了 / 空的：当不限，不告警（真正的闸在控制器和存储层）
        assertNull(WorkspaceUploadSizeFilter.containerLimitWarning("abc", ""));
        assertNull(WorkspaceUploadSizeFilter.containerLimitWarning(null, null));
        // 正好到线（10 MB ＋ 表单余量）：不告警；差一个字节：告警
        assertNull(WorkspaceUploadSizeFilter.containerLimitWarning(String.valueOf(line), String.valueOf(line)));
        assertNotNull(WorkspaceUploadSizeFilter.containerLimitWarning(String.valueOf(line - 1), String.valueOf(line)));
    }
}
