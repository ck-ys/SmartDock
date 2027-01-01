package com.smartdock.assistant.controller;

import com.smartdock.assistant.engine.conversion.ConversionException;
import com.smartdock.assistant.service.AssistantConversionService;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 转换两个控制器的门卫逻辑（多审 C 席 P2-5 / P2-6 / P2-8，2026-12-06；glm54 P1-1 令牌四口）。
 *
 * <p>不起容器：service 全用假件。验四件事——工人四个口的令牌不对一律 401 且 service 一眼不看
 * （走真实的 Spring MVC 分发，钉住 {@code @ExceptionHandler} 那条 401 通路）；交回时先看声明的大小、
 * 不够格的不去读内容；内部下载口带防嗅探头；网页下单没带请求体 / 关键字段时回人话而不是 500。</p>
 *
 * <p>令牌在这里是第二道（方法体第一句）。第一道是 {@link ConverterTokenFilter}——它排在其余读请求体的
 * 过滤器之前（接口解密那一个除外：它在链的最前、挪不动，那条路读请求体有 1 MB 上限），测试在 ruoyi-admin
 * 的 ConverterTokenFilterTest / DecryptRequestBodyWrapperLimitTest。</p>
 */
@Tag("local")
class AssistantConversionControllersUnitTest {

    private static final String TOKEN = "tok";
    private static final String TOKEN_HEADER = "X-Converter-Token";
    private static final String ROOT = "/assistant/conversion/internal";
    /** 工人交回的那份「PDF」内容（workerCalls 和阳性对照共用同一份字节） */
    private static final byte[] PDF_BYTES = "%PDF-1.4\nhello".getBytes(StandardCharsets.ISO_8859_1);
    private static final long LIMIT = 200L * 1024 * 1024;

    private final AssistantConversionService service = mock(AssistantConversionService.class);
    private final AssistantConversionInternalController internal =
        new AssistantConversionInternalController(service, TOKEN);

    /** 只报大小、不给内容：真去读字节就当场判负 */
    private static MultipartFile declaredSizeOnly(long size) {
        return new MultipartFile() {
            @Override
            public String getName() {
                return "file";
            }

            @Override
            public String getOriginalFilename() {
                return "a.pdf";
            }

            @Override
            public String getContentType() {
                return "application/pdf";
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public long getSize() {
                return size;
            }

            @Override
            public byte[] getBytes() {
                throw new AssertionError("超限的交回不该去读内容");
            }

            @Override
            public InputStream getInputStream() {
                throw new AssertionError("超限的交回不该去读内容");
            }

            @Override
            public void transferTo(File dest) {
                throw new AssertionError("超限的交回不该去读内容");
            }
        };
    }

    @Test
    void oversizedCompletionIsRejectedWithoutReadingTheBytes() throws Exception {
        when(service.maxResultBytes(7L)).thenReturn(LIMIT);
        when(service.rejectOversized(7L, "w-1"))
            .thenReturn(new AssistantConversionService.CompleteResult(false, "FAILED"));

        Map<String, Object> body = internal.complete(TOKEN, 7L, "w-1", null, declaredSizeOnly(LIMIT + 1));

        assertEquals(false, body.get("ok"));
        assertEquals("FAILED", body.get("status"));
        verify(service, never()).complete(anyLong(), anyString(), any());
    }

    @Test
    void aResultTooBigForTheSessionFolderIsRefusedWithoutReadingTheBytes() throws Exception {
        // glm54 P2-8：上限跟着会话文件夹走（默认 10 MB），不是写死的 200 MB。
        // 声明 20 MB 的交回：在 200 MB 以内、在会话上限之外——同样不读内容、直接拒。
        // 修之前控制器比的是 200 MB，这份会被整份读进堆，再由存储层拒掉
        when(service.maxResultBytes(7L)).thenReturn(10L * 1024 * 1024);
        when(service.rejectOversized(7L, "w-1")).thenReturn(new AssistantConversionService.CompleteResult(false, "FAILED"));

        Map<String, Object> body = internal.complete(TOKEN, 7L, "w-1", null, declaredSizeOnly(20L * 1024 * 1024));

        assertEquals(false, body.get("ok"));
        assertEquals("FAILED", body.get("status"));
        verify(service).rejectOversized(7L, "w-1");
        verify(service, never()).complete(anyLong(), anyString(), any());
    }

    @Test
    void completionWithinTheLimitIsHandedToTheService() throws Exception {
        byte[] pdf = "%PDF-1.4\nhello".getBytes(StandardCharsets.UTF_8);
        when(service.maxResultBytes(7L)).thenReturn(LIMIT);
        when(service.complete(7L, "w-1", pdf))
            .thenReturn(new AssistantConversionService.CompleteResult(true, "DONE"));

        Map<String, Object> body = internal.complete(TOKEN, 7L, "w-1", null,
            new MockMultipartFile("file", "a.pdf", "application/pdf", pdf));

        assertEquals(true, body.get("ok"));
        assertEquals("DONE", body.get("status"));
    }

    private MockMvc mvc(String token) {
        return MockMvcBuilders.standaloneSetup(new AssistantConversionInternalController(service, token)).build();
    }

    /** 真工人发的五个调用：地址、参数、请求体都照协议来；令牌由参数给（null = 不带这个请求头） */
    private static List<MockHttpServletRequestBuilder> workerCalls(String token) {
        MockMultipartFile pdf = new MockMultipartFile("file", "a.pdf", "application/pdf", PDF_BYTES);
        List<MockHttpServletRequestBuilder> calls = new ArrayList<>();
        calls.add(withToken(get(ROOT + "/claim").param("workerId", "w-1").param("wait", "1").param("leaseAware", "true"), token));
        calls.add(withToken(post(ROOT + "/heartbeat").contentType(MediaType.APPLICATION_JSON_VALUE)
            .content("{\"workerId\":\"w-1\"}"), token));
        calls.add(withToken(get(ROOT + "/7/source").param("workerId", "w-1"), token));
        calls.add(withToken(multipart(ROOT + "/7/complete").file(pdf).param("workerId", "w-1"), token));
        calls.add(withToken(post(ROOT + "/7/fail").contentType(MediaType.APPLICATION_JSON_VALUE)
            .content("{\"workerId\":\"w-1\",\"code\":\"X\",\"message\":\"m\"}"), token));
        return calls;
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder call, String token) {
        return token == null ? call : call.header(TOKEN_HEADER, token);
    }

    private static String bodyOf(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** workerCalls() 里五个调用的名字，按同样顺序——报问题时用 */
    private static final String[] CALL_NAMES = {"GET claim", "POST heartbeat", "GET source", "POST complete", "POST fail"};

    /**
     * 五个调用挨个发一遍，回来必须是「401 + 正文里有 TOKEN 和那句原因」；返回不对的清单（空 = 全对）。
     * 每个口单独记：哪个口没回 401、回的是什么，一口气全报出来；一个口往里走到抛异常也不打断后面的口
     * （令牌没拦住时请求会往里走，后面的假件没准备就会抛——那同样是「没回 401」）。
     */
    private List<String> refusalsThatLookWrong(String configuredToken, String sentToken, String reason) throws Exception {
        MockMvc m = mvc(configuredToken);
        List<MockHttpServletRequestBuilder> calls = workerCalls(sentToken);
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < calls.size(); i++) {
            String name = CALL_NAMES[i];
            MvcResult r;
            try {
                r = m.perform(calls.get(i)).andReturn();
            } catch (Exception e) {
                problems.add(name + "：没回 401，请求往里走到了 " + e.getClass().getSimpleName());
                continue;
            }
            String body = bodyOf(r);
            if (r.getResponse().getStatus() != 401) {
                problems.add(name + "：回了 " + r.getResponse().getStatus());
            }
            if (!body.contains("\"ok\":false") || !body.contains("\"code\":\"TOKEN\"") || !body.contains(reason)) {
                problems.add(name + "：正文不对 " + body);
            }
        }
        return problems;
    }

    @Test
    void everyWorkerEndpointAnswers401AndNeverTouchesTheServiceWhenTheTokenIsWrong() throws Exception {
        List<String> problems = refusalsThatLookWrong(TOKEN, "wrong", "令牌不对");

        assertTrue(problems.isEmpty(), String.join("\n", problems));
        verifyNoInteractions(service);
    }

    @Test
    void aMissingTokenHeaderIsRefusedJustTheSame() throws Exception {
        List<String> problems = refusalsThatLookWrong(TOKEN, null, "令牌不对");

        assertTrue(problems.isEmpty(), String.join("\n", problems));
        verifyNoInteractions(service);
    }

    @Test
    void withNoTokenConfiguredNobodyGetsInNotEvenWithAnEmptyHeader() throws Exception {
        // 没配令牌（环境变量缺失）时不做「空令牌也能进」的降级：请求头不带、带空的，一律 401 且说明是没配。
        // 两种请求头都发一遍再一起判（第一种就红的话，第二种等于没测）
        List<String> problems = new ArrayList<>();
        for (String sent : new String[] {null, ""}) {
            for (String p : refusalsThatLookWrong("", sent, "没有配置令牌")) {
                problems.add("请求头=[" + sent + "] " + p);
            }
        }
        assertTrue(problems.isEmpty(), String.join("\n", problems));
        verifyNoInteractions(service);
    }

    @Test
    void theRightTokenReachesTheServiceOnEveryEndpoint(@TempDir Path dir) throws Exception {
        // 阳性对照：上面几条 401 的用例，地址 / 参数 / 请求体必须真能走到方法体——
        // 否则 401 可能是别的原因碰巧凑出来的
        byte[] pptxBytes = "PK\u0003\u0004fake".getBytes(StandardCharsets.ISO_8859_1);
        Path source = Files.write(dir.resolve("a.pptx"), pptxBytes);
        when(service.claim("w-1")).thenReturn(null);
        doAnswer(inv -> {
            Thread.sleep(20);
            return null;
        }).when(service).awaitPulse(any());
        when(service.sourceOf(7L, "w-1")).thenReturn(source);
        when(service.maxResultBytes(7L)).thenReturn(LIMIT);
        when(service.complete(7L, "w-1", PDF_BYTES)).thenReturn(new AssistantConversionService.CompleteResult(true, "DONE"));
        when(service.fail(7L, "w-1", "X", "m")).thenReturn("FAILED");

        List<MvcResult> results = new ArrayList<>();
        for (MockHttpServletRequestBuilder call : workerCalls(TOKEN)) {
            results.add(mvc(TOKEN).perform(call).andReturn());
        }

        for (MvcResult r : results) {
            assertEquals(200, r.getResponse().getStatus(), r.getRequest().getRequestURI());
        }
        assertTrue(bodyOf(results.get(0)).contains("\"task\""), "领活：没活也回 task 字段");
        assertTrue(bodyOf(results.get(1)).contains("\"ok\":true"), "心跳");
        assertArrayEquals(pptxBytes, results.get(2).getResponse().getContentAsByteArray(), "原文件字节原样流出去");
        assertTrue(bodyOf(results.get(3)).contains("\"status\":\"DONE\""), "交回");
        assertTrue(bodyOf(results.get(4)).contains("\"status\":\"FAILED\""), "失败上报");
        verify(service, atLeastOnce()).claim("w-1");
        verify(service).heartbeat("w-1", null, null, null, null, null, null, null, null);
        verify(service).complete(7L, "w-1", PDF_BYTES);
        verify(service).fail(7L, "w-1", "X", "m");
    }

    @Test
    void completionExactlyAtTheLimitIsAccepted() throws Exception {
        // 边界钉在「大于」上：恰好等于上限的要收，多 1 个字节才拒（上面两条老的只钉了「多 1 个」那一侧）
        when(service.maxResultBytes(7L)).thenReturn(LIMIT);
        // 万一边界判错了会走到「拒收」那条：也摆好结果，让测试红在断言上（而不是红在一句空指针上）
        when(service.rejectOversized(7L, "w-1")).thenReturn(new AssistantConversionService.CompleteResult(false, "FAILED"));
        when(service.complete(7L, "w-1", PDF_BYTES)).thenReturn(new AssistantConversionService.CompleteResult(true, "DONE"));
        MultipartFile exactlyAtLimit = new MockMultipartFile("file", "a.pdf", "application/pdf", PDF_BYTES) {
            @Override
            public long getSize() {
                return LIMIT; // 只改「声明的大小」，内容还是那份假 PDF
            }
        };

        Map<String, Object> body = internal.complete(TOKEN, 7L, "w-1", null, exactlyAtLimit);

        assertEquals(true, body.get("ok"), "恰好等于上限不该被拒");
        assertEquals("DONE", body.get("status"));
        verify(service, never()).rejectOversized(anyLong(), anyString());
    }

    @Test
    void wrongTokenIsRejectedBeforeAnythingElse() {
        // 故意用一个「一看就超限」的大小：令牌不对时，连「超不超限」都不该去看，更不能读内容
        when(service.maxResultBytes(7L)).thenReturn(LIMIT);
        RuntimeException e = assertThrows(RuntimeException.class,
            () -> internal.complete("wrong", 7L, "w-1", null, declaredSizeOnly(LIMIT + 1)));
        assertEquals("令牌不对", e.getMessage());
        verify(service, never()).rejectOversized(anyLong(), anyString());
        verify(service, never()).complete(anyLong(), anyString(), any());
    }

    @Test
    void sourceDownloadCarriesNosniffAndTheDocumentType(@TempDir Path dir) throws Exception {
        byte[] pptx = "PK\u0003\u0004fake".getBytes(StandardCharsets.ISO_8859_1);
        Path file = dir.resolve("季度汇报.pptx");
        Files.write(file, pptx);
        when(service.sourceOf(7L, "w-1")).thenReturn(file);
        MockHttpServletResponse response = new MockHttpServletResponse();

        internal.source(TOKEN, 7L, "w-1", null, response);

        assertEquals(200, response.getStatus());
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation",
            response.getContentType());
        assertEquals(pptx.length, response.getContentLength());
        assertArrayEquals(pptx, response.getContentAsByteArray());
    }

    @Test
    void submitWithoutBodyOrWithoutTheKeyFieldsSaysSo() {
        AssistantConversionController userSide = new AssistantConversionController(service);

        for (AssistantConversionController.SubmitBo bad : new AssistantConversionController.SubmitBo[] {
            null,
            new AssistantConversionController.SubmitBo(null, "a.pptx", "pdf"),
            new AssistantConversionController.SubmitBo("  ", "a.pptx", "pdf"),
            new AssistantConversionController.SubmitBo("t-1", null, "pdf"),
            new AssistantConversionController.SubmitBo("t-1", " ", "pdf")}) {
            ConversionException e = assertThrows(ConversionException.class, () -> userSide.submit(bad));
            assertEquals("PARAM", e.code());
            assertTrue(e.getMessage().contains("请指定要转换的文件"));
        }
        verify(service, never()).submitView(any(), any(), any(), any(), any());
    }

    @Test
    void submitLetsAnEmptyBodyReachTheMethodAtTheSpringLevel() throws Exception {
        // 病根在 Spring 这一层：@RequestBody 默认必填，没带请求体时 Spring 直接回 400，
        // 方法体里的人话根本没机会说。所以除了方法体，参数上的注解本身也要钉住
        // （@RequestBody 标在参数上，要用 MethodParameter 取，从 Method 上取永远是 null）
        MethodParameter body = new MethodParameter(AssistantConversionController.class
            .getMethod("submit", AssistantConversionController.SubmitBo.class), 0);

        assertFalse(body.getParameterAnnotation(RequestBody.class).required());
    }

    @Test
    void claimWithNothingToDoAnswersTaskNullInsteadOfBlowingUp() throws Exception {
        // 长轮询等到头也没活：协议规定回 {"task":null}。Map.of 不收 null 值——这行以前每次空等到头
        // 都抛空指针，工人每轮换回一个 500（2026-12-06 在 12 机器的后端日志里抓到，每分钟好几条）
        when(service.claim("w-1")).thenReturn(null);
        doAnswer(inv -> {
            Thread.sleep(50);
            return null;
        }).when(service).awaitPulse(any());

        Map<String, Object> body = internal.claim(TOKEN, "w-1", 1, true);

        assertTrue(body.containsKey("task"));
        assertNull(body.get("task"));
    }

    /**
     * 第三轮多审 B4（2026-12-06）：管理页四个口只认超级管理员。
     *
     * <p>菜单上的权限串现在只授给超管那一个角色，但接口层原来只看权限串——哪天有人把
     * {@code smartdock:conversion:view / manage} 授给别的角色，租户管理员就进得来，能看全站的转换任务、
     * 能替所有人暂停接单。这里的 Javadoc 和总板 Q15 写的都是「只有超管」，所以方法体自己也认一次。</p>
     *
     * <p>这里不装门卫（{@code @SaCheckPermission} 是注解，不起容器不生效），直接验方法体：
     * 不是超管，四个口一口都调不通、service 一眼不看；是超管，照常放行。</p>
     */
    @Test
    void theAdminEndpointsOnlyAnswerTheSuperAdmin() {
        com.smartdock.assistant.support.PlatformAdminResolver platformAdminResolver =
            mock(com.smartdock.assistant.support.PlatformAdminResolver.class);
        AssistantConversionAdminController admin = new AssistantConversionAdminController(service, platformAdminResolver);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(7L);
            when(platformAdminResolver.isPlatformAdmin(7L)).thenReturn(false);
            for (Map.Entry<String, Runnable> call : adminCalls(admin).entrySet()) {
                ServiceException refused = assertThrows(ServiceException.class, call.getValue()::run,
                    "不是平台管理员就得拒：" + call.getKey());
                assertEquals(403, refused.getCode(), "回 403（越权），不是 500：" + call.getKey());
            }
            verifyNoInteractions(service);

            when(platformAdminResolver.isPlatformAdmin(7L)).thenReturn(true);
            admin.overview();

            verify(service).adminView();
        }
    }

    /** 管理页四个口各调一次（名字 → 怎么调），报问题时说得出是哪个口 */
    private static Map<String, Runnable> adminCalls(AssistantConversionAdminController admin) {
        AssistantConversionAdminController.PauseBo pause = new AssistantConversionAdminController.PauseBo();
        pause.setPaused(true);
        return Map.of(
            "看总览", admin::overview,
            "暂停接单", () -> admin.pause(pause),
            "重试", () -> admin.retry(9L),
            "取消", () -> admin.cancel(9L));
    }
}
