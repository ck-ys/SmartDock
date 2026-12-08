package org.dromara.common.encrypt.filter;

import com.smartdock.assistant.controller.ConverterTokenFilter;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.encrypt.properties.ApiDecryptProperties;
import org.dromara.common.encrypt.utils.EncryptUtils;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接口解密过滤器读请求体的上限（第三轮多审 dspro P1-1，2026-12-06）。
 *
 * <p>病根：{@link CryptoFilter} 排在所有过滤器的最前面（先后号已是整数最小值，没有比它更靠前的位置），
 * 而 PUT / POST 只要带了「加密钥匙」请求头，它就把<b>整个请求体</b>读进内存。加密用的公钥随前端一起公开发布，
 * 任何人都能造出一个过得了解密这一步的请求头——于是随便哪个地址（包括不存在的、不用登录的）都能让人先收满
 * 再说，上限只有 Web 容器的那 1 GB。把转换工人接口的令牌门卫挪到它前面也堵不住：换个地址照样打。
 * 所以修在根上：解密这条路的请求体本来都是几 KB 的小 JSON（改密码、加用户这类），给它一个上限。</p>
 *
 * <p>不起 Spring 容器：钥匙对在测试里现生成，请求体用「要多少给多少、顺便数数」的流——
 * 读了多少字节是这里唯一要盯的数。</p>
 */
@Tag("local")
class DecryptRequestBodyWrapperLimitTest {

    /** 加密请求体的上限（字节） */
    private static final long LIMIT = 1024L * 1024;
    private static final String HEADER = "encrypt-key";
    /** AES 钥匙必须 16 / 24 / 32 位 */
    private static final String AES_KEY = "0123456789abcdef";
    private static final String PROFILE_CALL = "/system/user/profile/updatePwd";
    private static final String WORKER_CALL = "/assistant/conversion/internal/7/complete";

    private final Map<String, String> keys = EncryptUtils.generateRsaKey();
    /** SpringUtil 里那个静态的 Bean 工厂：测试前来的是什么、走的时候还回去（同一个 JVM 里别的测试可能正用着） */
    private static final java.lang.reflect.Field FACTORY_FIELD = factoryField();
    private Object factoryBefore;

    static {
        if (FACTORY_FIELD == null) {
            throw new IllegalStateException("找不到 hutool SpringUtil.beanFactory：升级 hutool 后要跟着改这个测试");
        }
    }

    private static java.lang.reflect.Field factoryField() {
        try {
            java.lang.reflect.Field f = cn.hutool.extra.spring.SpringUtil.class.getDeclaredField("beanFactory");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    @org.junit.jupiter.api.BeforeEach
    void giveTheBeanHelperAnEmptyFactory() throws Exception {
        // CryptoFilter 进来先问一句「这个地址的方法上有没有 @ApiEncrypt」——它经 hutool 的 SpringUtil 拿路由表，
        // 而且这一句在它自己的 try 外面。单测没有容器：给 SpringUtil 一个空的 Bean 工厂，
        // 它去查路由表查不到（异常被过滤器自己接住）就当「没有注解」
        factoryBefore = FACTORY_FIELD.get(null);
        org.springframework.beans.factory.support.DefaultListableBeanFactory factory =
            new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        // 过滤器要先拿到「路由表」这个 Bean（拿的动作在它自己的 try 外面）；拿到以后查路由查不出东西（异常被它接住）
        factory.registerSingleton("requestMappingHandlerMapping",
            new org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping());
        FACTORY_FIELD.set(null, factory);
    }

    @org.junit.jupiter.api.AfterEach
    void putTheFactoryBack() throws Exception {
        FACTORY_FIELD.set(null, factoryBefore);
    }

    /** 链尾的记号：真正干活的控制器在单测里就是它 */
    private static class MarkerServlet extends HttpServlet {
        private boolean reached;
        private String seen;

        @Override
        protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            reached = true;
            seen = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            resp.setStatus(200);
        }
    }

    /** 要多少给多少的请求体流：固定字节，顺带数一共被读走多少 */
    private static class EndlessBody extends InputStream {
        final AtomicLong served = new AtomicLong();
        /** 最多给多少（不给上限的话，修之前那条路会一直读下去） */
        private final long cap;

        EndlessBody(long cap) {
            this.cap = cap;
        }

        @Override
        public int read() {
            if (served.incrementAndGet() > cap) {
                return -1;
            }
            return 'x';
        }

        @Override
        public int read(byte[] b, int off, int len) {
            long already = served.get();
            if (already >= cap) {
                return -1;
            }
            int n = (int) Math.min(len, cap - already);
            Arrays.fill(b, off, off + n, (byte) 'x');
            served.addAndGet(n);
            return n;
        }
    }

    private static ServletInputStream streamOf(InputStream in) {
        return new ServletInputStream() {
            @Override
            public int read() throws IOException {
                return in.read();
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return in.read(b, off, len);
            }

            @Override
            public boolean isFinished() {
                return false;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
            }
        };
    }

    private MockHttpServletRequest post(String path, long declaredLength, InputStream body, String keyHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path) {
            @Override
            public long getContentLengthLong() {
                return declaredLength; // -1 = 没带 Content-Length（分块发送）
            }

            @Override
            public ServletInputStream getInputStream() {
                return streamOf(body);
            }

            @Override
            public BufferedReader getReader() {
                return new BufferedReader(new InputStreamReader(streamOf(body), StandardCharsets.UTF_8));
            }
        };
        request.setContentType("application/json");
        if (keyHeader != null) {
            request.addHeader(HEADER, keyHeader);
        }
        return request;
    }

    private ApiDecryptProperties properties() {
        ApiDecryptProperties p = new ApiDecryptProperties();
        p.setPrivateKey(keys.get(EncryptUtils.PRIVATE_KEY));
        p.setHeaderFlag(HEADER);
        return p;
    }

    /** 造一个过得了解密的请求头：RSA 公钥加密「Base64 的 AES 钥匙」（和前端、和包装类的读法一一对应） */
    private String validHeader() {
        return EncryptUtils.encryptByRsa(EncryptUtils.encryptByBase64(AES_KEY), keys.get(EncryptUtils.PUBLIC_KEY));
    }

    private static byte[] encrypted(String plain, String aesKey) {
        return EncryptUtils.encryptByAes(plain, aesKey).getBytes(StandardCharsets.UTF_8);
    }

    private MockHttpServletResponse run(MockHttpServletRequest request, MarkerServlet marker) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new CryptoFilter(properties()).doFilter(request, response, new MockFilterChain(marker));
        return response;
    }

    @Test
    void aBodyDeclaredTooBigIsRefusedWithoutTouchingIt() throws Exception {
        // 声明的大小已经超了：钥匙都不用解、请求体一个字节不读，直接 413。
        // 请求头给的是过得了解密的（公钥是公开的，谁都能造），所以修之前这一条会一路走到「读请求体」踩上地雷
        InputStream landmine = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("声明就超限的请求，不该去读请求体");
            }
        };
        MarkerServlet marker = new MarkerServlet();

        MockHttpServletResponse response = run(post(PROFILE_CALL, LIMIT + 1, landmine, validHeader()), marker);

        assertEquals(413, response.getStatus(), "声明超限该回 413");
        assertFalse(marker.reached, "不该走到后面");
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"code\":413") && body.contains("1 MB"), body);
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    }

    @Test
    void aChunkedBodyIsReadOnlyUpToTheLimit() throws Exception {
        // 不带 Content-Length（分块发送）：只能边读边数。修之前是整包读完（这里给的 4 MB 全收）才去解密
        EndlessBody body = new EndlessBody(4 * LIMIT);
        MarkerServlet marker = new MarkerServlet();

        MockHttpServletResponse response = run(post(PROFILE_CALL, -1, body, validHeader()), marker);

        assertEquals(413, response.getStatus(), "读到上限就该停下回 413，不是把 4 MB 读完再报解密失败");
        assertFalse(marker.reached, "不该走到后面");
        assertTrue(body.served.get() <= LIMIT + 64 * 1024,
            "最多只能多读一小块就停下，实际读了 " + body.served.get() + " 字节");
    }

    /** 密文比上限小一点时，明文该有多长（密文是 Base64，比明文长三分之一；先按比例估，再逐段收短到放得下） */
    private int plainLengthJustUnderTheLimit() {
        int room = (int) LIMIT - 64;
        int len = room * 3 / 4 - 32;
        while (encrypted("x".repeat(len), AES_KEY).length > room) {
            len -= 16;
        }
        assertTrue(len >= room * 3 / 4 - 400, "估得太偏了：" + len);
        return len;
    }

    @Test
    void aBodyJustUnderTheLimitIsAccepted() throws Exception {
        // 密文大小贴着上限（差 64 字节以内）：正常解密放行，证明上限没有卡到贴线的请求
        String plain = "x".repeat(plainLengthJustUnderTheLimit());
        byte[] cipher = encrypted(plain, AES_KEY);
        assertTrue(cipher.length > LIMIT - 400, "这份密文该是贴着上限的：" + cipher.length);
        MarkerServlet marker = new MarkerServlet();

        MockHttpServletResponse response = run(post(PROFILE_CALL, -1, new ByteArrayInputStream(cipher), validHeader()), marker);

        assertEquals(200, response.getStatus());
        assertTrue(marker.reached);
        assertEquals(plain, marker.seen);
    }

    @Test
    void aNormalEncryptedRequestStillDecodes() throws Exception {
        String plain = "{\"oldPassword\":\"a\",\"newPassword\":\"b\"}";
        MarkerServlet marker = new MarkerServlet();

        MockHttpServletResponse response =
            run(post(PROFILE_CALL, -1, new ByteArrayInputStream(encrypted(plain, AES_KEY)), validHeader()), marker);

        assertEquals(200, response.getStatus());
        assertEquals(plain, marker.seen, "后面拿到的该是解密后的原文");
    }

    @Test
    void aRequestWithoutTheKeyHeaderIsNotTouched() throws Exception {
        // 普通请求（没带加密钥匙的请求头）不走解密这条路，请求体多大都和这个上限无关
        MarkerServlet marker = new MarkerServlet();
        byte[] raw = new byte[(int) LIMIT + 4096];
        Arrays.fill(raw, (byte) 'y');

        MockHttpServletResponse response = run(post(PROFILE_CALL, -1, new ByteArrayInputStream(raw), null), marker);

        assertEquals(200, response.getStatus());
        assertEquals(raw.length, marker.seen.length(), "原文原样交给后面");
    }

    @Test
    void onTheWorkerEndpointsAHugeBodyIsCutOffAtTheLimitEvenBeforeTheTokenIsChecked() throws Exception {
        // 真实链路的前两环就是「接口解密 → 令牌门卫」（解密排在最前，门卫挪不到它前面去）。
        // 工人接口 + 错令牌 + 4 MB 请求体 + 过得了 RSA 的钥匙头：解密那一环最多读到上限就停，不整包读。
        // 修之前：这一环把 4 MB 读完才报解密失败（异常直接冒出过滤器链）
        EndlessBody body = new EndlessBody(4 * LIMIT);
        MockHttpServletRequest request = post(WORKER_CALL, -1, body, validHeader());
        request.addHeader("X-Converter-Token", "wrong");
        MarkerServlet marker = new MarkerServlet();
        MockHttpServletResponse response = new MockHttpServletResponse();

        new CryptoFilter(properties()).doFilter(request, response,
            new MockFilterChain(marker, new ConverterTokenFilter("tok-123")));

        int status = response.getStatus();
        assertTrue(status == 401 || status == 413, "该是「令牌不对」或「请求体太大」，实际 " + status);
        assertFalse(marker.reached, "令牌不对，不该走到后面");
        assertTrue(body.served.get() <= LIMIT + 64 * 1024,
            "最多读到上限就停，实际读了 " + body.served.get() + " 字节");
    }

    @Test
    void theWrapperItselfStopsAtTheLimitWithAKnownReason() throws Exception {
        // 不经过过滤器、直接构造包装类：超限时抛的是「请求体太大」这一个明确的异常（过滤器靠它回 413），
        // 而不是解密失败之类的别的错
        EndlessBody body = new EndlessBody(2 * LIMIT);
        MockHttpServletRequest request = post(PROFILE_CALL, -1, body, validHeader());

        Exception thrown = null;
        try {
            new DecryptRequestBodyWrapper(request, keys.get(EncryptUtils.PRIVATE_KEY), HEADER);
        } catch (Exception e) {
            thrown = e;
        }

        assertTrue(thrown instanceof DecryptRequestBodyWrapper.BodyTooLargeException,
            "应抛 BodyTooLargeException，实际：" + thrown);
        assertTrue(body.served.get() <= LIMIT + 64 * 1024, "实际读了 " + body.served.get() + " 字节");
    }

    @Test
    void theLimitIsOneMegabyte() {
        // 上限写死在包装类里。改大了要一起改：ConverterTokenFilter 的注释（「最多读 1 MB」）和 design-decisions #24。
        // 413 那句人话里的数字跟着常量走，不用改
        assertEquals(1024 * 1024, DecryptRequestBodyWrapper.MAX_BODY_BYTES);
    }
}
