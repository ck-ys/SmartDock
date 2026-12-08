package org.dromara.test.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.controller.AssistantWorkspaceFileController;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.service.WorkspaceFileService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 写文件拍板板（2026-12-04）STEP 0 ⑤：文件接口的防线用例（板图 6-4 的七道关里落在接口层的六道）。
 *
 * <p>走真实的 Spring MVC 请求分发（standalone MockMvc，不开 Spring 容器）：断言的是真实 HTTP 状态码、
 * 响应头和响应体——不是 Service 抛了个什么异常。</p>
 * <ul>
 *   <li>① 会话归不归你：别的用户 / 别的租户 / 不认识的会话 → 一律 404（连存不存在都不告诉）；</li>
 *   <li>② 路径：..、绝对路径、指到留底目录 → 400，读不到任何东西；</li>
 *   <li>③ 留底目录：版本号只收正整数，不是整数 → 400，没有这一版 → 404；</li>
 *   <li>④ 截断：超大文件读内容最多 256 KB ＋「已截断」标记 ＋ 总字节数；</li>
 *   <li>⑤ 类型：白名单外的扩展名 → 400，类型头写死 ＋ nosniff；</li>
 *   <li>⑥ 缓存：每个响应都带 Cache-Control: private, no-store。</li>
 * </ul>
 *
 * <p>（⑦ 前端消毒在前端单测里钉。）</p>
 */
@Tag("local")
class WorkspaceFileEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROOT = "/assistant/workspace/file";
    private static final String TENANT = "000000";
    private static final Long OWNER = 1L;
    private static final Long STRANGER = 2L;
    private static final String THREAD = "th-own";

    /** 以 asUser / asTenant 的身份发请求；库里只有 OWNER 拥有 THREAD 这一个会话。登录租户恒为 TENANT（文件都在它下面） */
    private static MockMvc mvc(Path base, Long asUser, String asTenant) {
        return mvc(base, asUser, asTenant, null);
    }

    /** previewLimit != null 时给服务换一个右栏预览上限（模拟配置 assistant.workspace.preview-limit-bytes） */
    private static MockMvc mvc(Path base, Long asUser, String asTenant, Integer previewLimit) {
        AssistantConversationMapper mapper = Mockito.mock(AssistantConversationMapper.class);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(OWNER);
        Mockito.when(mapper.selectByThread(TENANT, THREAD)).thenReturn(own);
        WorkspaceFileService service = new WorkspaceFileService(mapper, base);
        if (previewLimit != null) {
            service.setPreviewLimitBytes(previewLimit);
        }
        AssistantWorkspaceFileController controller = new AssistantWorkspaceFileController(service) {
            @Override
            protected String tenantId() {
                return asTenant;
            }

            @Override
            protected Long userId() {
                return asUser;
            }
        };
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static WorkspaceStore seed(Path base) {
        return new WorkspaceStore(base, TENANT, OWNER, THREAD);
    }

    private static JsonNode body(MvcResult r) throws Exception {
        return JSON.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static MvcResult list(MockMvc m, String thread) throws Exception {
        return m.perform(get(ROOT + "/list").param("threadId", thread)).andReturn();
    }

    private static MvcResult content(MockMvc m, String path, String version) throws Exception {
        var req = get(ROOT + "/content").param("threadId", THREAD).param("path", path);
        if (version != null) {
            req = req.param("version", version);
        }
        return m.perform(req).andReturn();
    }

    private static MvcResult download(MockMvc m, String path, String version) throws Exception {
        var req = get(ROOT + "/download").param("threadId", THREAD).param("path", path);
        if (version != null) {
            req = req.param("version", version);
        }
        return m.perform(req).andReturn();
    }

    private static MvcResult versions(MockMvc m, String path) throws Exception {
        return m.perform(get(ROOT + "/versions").param("threadId", THREAD).param("path", path)).andReturn();
    }

    private static MvcResult restore(MockMvc m, String thread, String path, String version) throws Exception {
        return m.perform(post(ROOT + "/restore").contentType("application/json")
            .content("{\"threadId\":\"" + thread + "\",\"path\":\"" + path + "\",\"version\":\"" + version + "\"}"))
            .andReturn();
    }

    private static void assertSecurityHeaders(MockHttpServletResponse resp, String what) {
        assertEquals("nosniff", resp.getHeader("X-Content-Type-Options"), what + "：不许浏览器自己猜类型");
        assertEquals("private, no-store", resp.getHeader("Cache-Control"), what + "：不进任何缓存");
    }

    @Test
    void strangerTenantAndUnknownThreadAllGet404(@TempDir Path base) throws Exception {
        seed(base).write("secret.md", "别人的文件\n");
        MvcResult[] stranger = {
            list(mvc(base, STRANGER, TENANT), THREAD),
            content(mvc(base, STRANGER, TENANT), "secret.md", null),
            versions(mvc(base, STRANGER, TENANT), "secret.md"),
            download(mvc(base, STRANGER, TENANT), "secret.md", null),
            restore(mvc(base, STRANGER, TENANT), THREAD, "secret.md", "1"),
            list(mvc(base, OWNER, "999999"), THREAD),              // 同一个人、换租户身份
            list(mvc(base, OWNER, TENANT), "th-nobody")             // 不认识的会话
        };
        for (MvcResult r : stranger) {
            assertEquals(404, r.getResponse().getStatus(), "不是你的会话 → 404: " + r.getRequest().getRequestURI());
            assertEquals(404, body(r).path("code").asInt(), "响应体 code 同步");
            assertFalse(r.getResponse().getContentAsString().contains("secret"), "连文件名都不许漏");
        }
        // 本人照常能读——证明上面不是接口整体坏了
        assertEquals(200, list(mvc(base, OWNER, TENANT), THREAD).getResponse().getStatus());
    }

    @Test
    void traversalAbsoluteAndBackupPathsAreRejectedAs400(@TempDir Path base) throws Exception {
        seed(base).write("mine.md", "ok\n");
        Files.writeString(base.resolve("backup-outside.md"), "leak\n");
        MockMvc m = mvc(base, OWNER, TENANT);
        String[] bad = {
            "../mine.md", "/mine.md", "C:/mine.md", "C:\\mine.md", "a/../../mine.md",
            "../../backup/000000/1/th-own/mine.md", "..\\..\\backup\\x.md", "backup/../../../x.md",
            "./mine.md", "large_tool_results/x.md", "link/../../x.md"
        };
        for (String p : bad) {
            MvcResult r = content(m, p, null);
            assertEquals(400, r.getResponse().getStatus(), "path=" + p);
            assertFalse(r.getResponse().getContentAsString().contains("leak"), "读不到任何东西: " + p);
            MvcResult d = download(m, p, null);
            assertEquals(400, d.getResponse().getStatus(), "下载同样拒: " + p);
            MvcResult v = versions(m, p);
            assertEquals(400, v.getResponse().getStatus(), "列版本同样拒: " + p);
        }
        MvcResult r = restore(m, THREAD, "../mine.md", "1");
        assertEquals(400, r.getResponse().getStatus(), "恢复接口的 path 同样拒");
    }

    @Test
    void versionMustBeAPositiveInteger(@TempDir Path base) throws Exception {
        WorkspaceStore s = seed(base);
        s.write("a.md", "one\n");
        s.write("a.md", "two\n");
        MockMvc m = mvc(base, OWNER, TENANT);
        for (String v : new String[] {"abc", "1.5", "1e2", "0", "-1", "", " 1", "1 OR 1=1",
            "99999999999999999999999", "../../../backup/a.md", "%2e%2e"}) {
            MvcResult r = content(m, "a.md", v);
            assertEquals(400, r.getResponse().getStatus(), "version=" + v + " 不是正整数 → 400");
            MvcResult d = download(m, "a.md", v);
            assertEquals(400, d.getResponse().getStatus(), "下载 version=" + v + " → 400");
            MvcResult restore = restore(m, THREAD, "a.md", v);
            assertEquals(400, restore.getResponse().getStatus(), "恢复 version=" + v + " → 400");
        }
        assertEquals(404, content(m, "a.md", "99").getResponse().getStatus(), "没有这一版 → 404");
        assertEquals(404, download(m, "a.md", "99").getResponse().getStatus());
        assertEquals(404, restore(m, THREAD, "a.md", "99").getResponse().getStatus());
        // 留底里的文件只能按版本号取：借版本参数拼不出留底目录里的别的文件
        assertEquals(400, content(m, "a.md", "1/../b.md").getResponse().getStatus());
    }

    @Test
    void onlyWhitelistedExtensionsAreServed(@TempDir Path base) throws Exception {
        WorkspaceStore s = seed(base);
        Path dir = s.sessionDir();
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("page.html"), "<script>alert(1)</script>");
        Files.writeString(dir.resolve("logo.svg"), "<svg onload=\"alert(1)\"/>");
        Files.writeString(dir.resolve("run.js"), "alert(1)");
        Files.writeString(dir.resolve("noext"), "x");
        MockMvc m = mvc(base, OWNER, TENANT);

        for (String p : new String[] {"page.html", "logo.svg", "run.js", "noext"}) {
            assertEquals(400, content(m, p, null).getResponse().getStatus(), "读内容拒: " + p);
            assertEquals(400, download(m, p, null).getResponse().getStatus(), "下载拒: " + p);
            assertEquals(400, versions(m, p).getResponse().getStatus(), "列版本拒: " + p);
            assertEquals(400, restore(m, THREAD, p, "1").getResponse().getStatus(), "恢复拒: " + p);
        }
        MvcResult r = list(m, THREAD);
        assertEquals(200, r.getResponse().getStatus());
        List<String> listed = new ArrayList<>();
        body(r).path("data").path("files").forEach(f -> listed.add(f.path("path").asText()));
        assertEquals(List.of(), listed, "清单里不出现白名单外的文件");
    }

    @Test
    void hugeFileIsTruncatedAtDefaultLimitWithFlagAndTotalBytes(@TempDir Path base) throws Exception {
        // 板 STEP 5 验收原话（2026-12-06 上限从 256 KB 调到默认 1 MB、可配）：
        // 造一个 50 MB 的文件读内容 → 最多返回默认上限 ＋「已截断」标记
        Path dir = seed(base).sessionDir();
        byte[] big = new byte[50 * 1024 * 1024];
        Files.createDirectories(dir);
        Files.write(dir.resolve("big.txt"), big);

        MvcResult r = content(mvc(base, OWNER, TENANT), "big.txt", null);

        assertEquals(200, r.getResponse().getStatus());
        JsonNode data = body(r).path("data");
        assertTrue(data.path("truncated").asBoolean(), "带「已截断」标记");
        assertEquals(big.length, data.path("totalBytes").asLong(), "总字节数照实给");
        int got = data.path("content").asText().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(got <= 1024 * 1024, "返回内容不超过默认 1 MB，实际=" + got);
        assertTrue(got >= 1024 * 1024 - 4, "截断点贴着上限（不是少给）");
        assertEquals(50 * 1024 * 1024, download(mvc(base, OWNER, TENANT), "big.txt", null)
            .getResponse().getContentAsByteArray().length, "下载不截断，整份给");
    }

    @Test
    void downloadIsByteExactWithFixedContentType(@TempDir Path base) throws Exception {
        WorkspaceStore s = seed(base);
        byte[] payload = "第一行,中文\r\nsecond,\"quoted,comma\"\n".getBytes(StandardCharsets.UTF_8);
        Files.createDirectories(s.sessionDir());
        Files.write(s.sessionDir().resolve("报表 data.csv"), payload);
        s.write("notes.md", "# 标题\n正文 <b>不是粗体</b>\n");
        s.write("cfg.json", "{\"a\":1}");
        s.write("plain.txt", "纯文本\n");
        MockMvc m = mvc(base, OWNER, TENANT);

        MvcResult csv = download(m, "报表 data.csv", null);
        assertArrayEquals(payload, csv.getResponse().getContentAsByteArray(), "下载到的和服务器上的逐字节一致");
        assertTrue(csv.getResponse().getContentType().startsWith("text/csv"), "类型头按扩展名写死");
        String disposition = String.valueOf(csv.getResponse().getHeader("Content-Disposition"));
        assertTrue(disposition.contains("filename*=UTF-8''"), "中文文件名用 RFC 5987 编码: " + disposition);

        assertTrue(download(m, "notes.md", null).getResponse().getContentType().startsWith("text/markdown"));
        assertTrue(download(m, "cfg.json", null).getResponse().getContentType().startsWith("application/json"));
        assertTrue(download(m, "plain.txt", null).getResponse().getContentType().startsWith("text/plain"));
        assertArrayEquals("# 标题\n正文 <b>不是粗体</b>\n".getBytes(StandardCharsets.UTF_8),
            download(m, "notes.md", null).getResponse().getContentAsByteArray(), "多字节内容同样逐字节一致");
    }

    /**
     * 预览页重做 Q8-3（2026-12-07）：图片能上传、能下载、类型头是 image/*；
     * 但纯文本通道（content）不许把二进制当 UTF-8 吐出来。
     */
    @Test
    void anImageUploadsDownloadsAndNeverLeaksThroughTheTextChannel(@TempDir Path base) throws Exception {
        seed(base);
        MockMvc m = mvc(base, OWNER, TENANT);

        // 4 字节 PNG 魔数就够了：这里验的是通道与类型头，不是解码
        byte[] png = new byte[] {(byte) 0x89, 'P', 'N', 'G'};
        MvcResult up = upload(m, THREAD, "架构图.png", png);
        assertEquals(200, up.getResponse().getStatus(), "图片能上传: " + body(up));
        assertEquals("架构图.png", body(up).path("data").path("path").asText());

        MvcResult dl = download(m, "架构图.png", null);
        assertEquals(200, dl.getResponse().getStatus(), "图片能下载");
        assertTrue(dl.getResponse().getContentType().startsWith("image/png"),
            "图片类型头按扩展名写死: " + dl.getResponse().getContentType());
        assertArrayEquals(png, dl.getResponse().getContentAsByteArray(), "字节原样");

        // 图片的「内容」和文档一样只有元数据：正文必须是空的，绝不许把二进制当 UTF-8 吐出来
        MvcResult asText = content(m, "架构图.png", null);
        assertEquals(200, asText.getResponse().getStatus(), "图片内容接口回元数据");
        assertEquals("", body(asText).path("data").path("content").asText(), "图片正文必须为空（不吐二进制）");
        assertEquals(4, body(asText).path("data").path("bytes").asInt(), "字节数照实报");

        // 行数只对纯文本有意义：图片恒 0，不编一个数字出来
        MvcResult listed = list(m, THREAD);
        assertEquals(0, body(listed).path("data").path("files").get(0).path("lines").asInt(), "图片行数为 0");

        // SVG 有意不收（能带脚本）：走上传口也要拒
        assertEquals(400, upload(m, THREAD, "矢量.svg", new byte[] {1}).getResponse().getStatus(),
            "SVG 有意不收");
    }

    /**
     * W3c（运行环境板裁定 10，2026-12-08）：{@code .zip} 进压缩包——上传 / 下载 / 清单都认，类型头 application/zip；
     * 纯文本通道（content / restore）回空内容（右栏不按文本渲染）。{@code .py} 当纯文本：类型头是 text/plain，
     * <b>不许</b>落进 default 变成 text/html。
     */
    @Test
    void zipDownloadsAsAnArchiveAndPyServesAsPlainText(@TempDir Path base) throws Exception {
        seed(base);
        MockMvc m = mvc(base, OWNER, TENANT);

        byte[] zipBytes = {0x50, 0x4b, 0x03, 0x04, 0x00, 0x00};
        MvcResult up = upload(m, THREAD, "报表打包.zip", zipBytes);
        assertEquals(200, up.getResponse().getStatus(), ".zip 能上传: " + body(up));
        assertEquals("报表打包.zip", body(up).path("data").path("path").asText());

        MvcResult dl = download(m, "报表打包.zip", null);
        assertEquals(200, dl.getResponse().getStatus(), ".zip 能下载");
        assertTrue(dl.getResponse().getContentType().startsWith("application/zip"),
            ".zip 类型头 application/zip: " + dl.getResponse().getContentType());
        assertArrayEquals(zipBytes, dl.getResponse().getContentAsByteArray(), "字节原样");

        // 压缩包没有「文字内容」：content / restore 回元数据，正文必须为空
        MvcResult asText = content(m, "报表打包.zip", null);
        assertEquals(200, asText.getResponse().getStatus(), ".zip 内容接口回元数据");
        assertEquals("", body(asText).path("data").path("content").asText(), ".zip 正文必须为空（不吐二进制）");
        assertEquals(0, body(asText).path("data").path("lines").asInt(), ".zip 行数恒 0");

        MvcResult restored = restore(m, THREAD, "报表打包.zip", "1");
        assertEquals(200, restored.getResponse().getStatus(), ".zip 能恢复成某一版");
        assertEquals("", body(restored).path("data").path("content").asText(), ".zip 恢复同样不吐正文");

        // 文档速览不认压缩包：给一句「下载后解开自己看」的人话
        MvcResult info = docInfo(m, THREAD, "报表打包.zip");
        assertEquals(400, info.getResponse().getStatus(), "文档速览拒 .zip");
        assertTrue(body(info).path("msg").asText()
                .contains("报表打包.zip 是压缩包：文档速览只认 Excel / Word / PPT / PDF，压缩包下载后解开自己看"),
            body(info).toString());

        // .py 当纯文本：上传后类型头 text/plain（不许 text/html）、content 回得到正文
        MvcResult pyUp = upload(m, THREAD, "脚本.py", "print('你好')\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(200, pyUp.getResponse().getStatus(), ".py 能上传: " + body(pyUp));
        MvcResult pyDl = download(m, "脚本.py", null);
        assertTrue(pyDl.getResponse().getContentType().startsWith("text/plain"),
            ".py 类型头要落 default 的 text/plain，不许 text/html: " + pyDl.getResponse().getContentType());
        MvcResult pyText = content(m, "脚本.py", null);
        assertTrue(body(pyText).path("data").path("content").asText().contains("print('你好')"),
            ".py 当纯文本读: " + body(pyText));
    }

    @Test
    void everyResponseCarriesNosniffAndNoStore(@TempDir Path base) throws Exception {
        WorkspaceStore s = seed(base);
        s.write("a.md", "one\n");
        s.write("a.md", "two\n");
        MockMvc m = mvc(base, OWNER, TENANT);

        assertSecurityHeaders(list(m, THREAD).getResponse(), "列文件");
        assertSecurityHeaders(content(m, "a.md", null).getResponse(), "读内容");
        assertSecurityHeaders(content(m, "a.md", "1").getResponse(), "读旧版本");
        assertSecurityHeaders(versions(m, "a.md").getResponse(), "列版本");
        assertSecurityHeaders(download(m, "a.md", null).getResponse(), "下载");
        assertSecurityHeaders(restore(m, THREAD, "a.md", "1").getResponse(), "恢复");
        assertSecurityHeaders(list(m, "th-nobody").getResponse(), "404 响应");
        assertSecurityHeaders(content(m, "../a.md", null).getResponse(), "400 响应");
    }

    @Test
    void restoreBacksUpCurrentThenWritesTheOldVersionBack(@TempDir Path base) throws Exception {
        WorkspaceStore s = seed(base);
        s.write("a.md", "one\n");
        s.write("a.md", "two\n");
        MockMvc m = mvc(base, OWNER, TENANT);

        MvcResult r = restore(m, THREAD, "a.md", "1");

        assertEquals(200, r.getResponse().getStatus());
        JsonNode data = body(r).path("data");
        assertEquals("one\n", data.path("content").asText(), "恢复后当前内容 = 第 1 版");
        assertEquals(3, data.path("version").asInt(), "恢复 = 新的第 3 版");
        assertEquals("one\n", Files.readString(s.sessionDir().resolve("a.md")));
        MvcResult vs = versions(m, "a.md");
        assertEquals(3, body(vs).path("data").size(), "留底里多一版（恢复前的第 2 版）");
        assertTrue(body(vs).path("data").toString().contains("\"version\":2"), "第 2 版还能读到: " + body(vs).path("data"));
    }

    @Test
    void chineseAndSpacedNamesRoundTrip(@TempDir Path base) throws Exception {
        // 板上「没查的高风险区 ②」：文件名带中文、空格、圆括号时接口地址怎么传
        String name = "季度 数据(华东).md";
        seed(base).write(name, "# 华东\n");
        MockMvc m = mvc(base, OWNER, TENANT);

        MvcResult l = list(m, THREAD);
        assertEquals(name, body(l).path("data").path("files").get(0).path("path").asText(), "清单原样返回文件名");
        assertEquals(200, content(m, name, null).getResponse().getStatus(), "中文 + 空格 + 圆括号能读");
        assertEquals("# 华东\n", body(content(m, name, null)).path("data").path("content").asText());
        assertArrayEquals("# 华东\n".getBytes(StandardCharsets.UTF_8),
            download(m, name, null).getResponse().getContentAsByteArray(), "能下载");
    }

    @Test
    void readsTouchTheSessionFolderSoCleanupSeesTheAccess(@TempDir Path base) throws Exception {
        WorkspaceStore s = seed(base);
        s.write("a.md", "one\n");
        Files.setLastModifiedTime(s.sessionDir(), FileTime.from(Instant.now().minus(Duration.ofDays(20))));

        mvc(base, OWNER, TENANT).perform(get(ROOT + "/list").param("threadId", THREAD)).andReturn();

        long ageMs = System.currentTimeMillis() - Files.getLastModifiedTime(s.sessionDir()).toMillis();
        assertTrue(ageMs < Duration.ofMinutes(1).toMillis(), "读过之后会话文件夹算「刚访问」，实际差=" + ageMs + "ms");
    }

    @Test
    void threadIdItselfCannotBeUsedToWalkDirectories(@TempDir Path base) throws Exception {
        seed(base).write("a.md", "one\n");
        MockMvc m = mvc(base, OWNER, TENANT);
        // threadId 是请求参数：不合法的值要么 400 要么 404，不许因为它拼出会话文件夹外的路径
        for (String th : new String[] {"../../backup", "a/b", "..", "../" + THREAD, ""}) {
            MvcResult r = m.perform(get(ROOT + "/list").param("threadId", th)).andReturn();
            assertTrue(r.getResponse().getStatus() == 400 || r.getResponse().getStatus() == 404,
                "threadId=" + th + " → 400/404，实际=" + r.getResponse().getStatus());
            assertFalse(r.getResponse().getContentAsString().contains("a.md"), "不泄露别人的文件名");
        }
    }

    @Test
    void switchedTenantAdminSeesTheFilesWhereTheConversationRowLives(@TempDir Path base) throws Exception {
        // 多审二轮第 3 席 S3-1：超管切到别的租户后对话，会话行落在「当前切到的租户」下（与会话列表 / attach 同口径）。
        // 文件也归那个租户——同一会话的读 / 写 / 清理三处永远是同一个 <租户> 段。修之前写工具按登录租户落盘、
        // 这里也按登录租户找目录：租户 A 的占用统计里算着租户 B 的文件，将来的租户清理也找不到它们。
        // 文件租户必须跟着归属查询用的那个租户走：控制器里只剩 tenantId() 这一个来源（覆写它＝同时换了行和目录）
        String loginTenant = TENANT;
        String switchedTo = "000002";
        new WorkspaceStore(base, switchedTo, OWNER, THREAD).write("mine.md", "here\n");
        AssistantConversationMapper mapper = Mockito.mock(AssistantConversationMapper.class);
        AssistantConversation own = new AssistantConversation();
        own.setUserId(OWNER);
        Mockito.when(mapper.selectByThread(switchedTo, THREAD)).thenReturn(own);
        AssistantWorkspaceFileController controller = new AssistantWorkspaceFileController(
            new WorkspaceFileService(mapper, base)) {
            @Override
            protected String tenantId() {
                return switchedTo;    // TenantHelper.getTenantId()：动态优先
            }

            @Override
            protected Long userId() {
                return OWNER;
            }
        };
        MockMvc m = MockMvcBuilders.standaloneSetup(controller).build();

        MvcResult l = list(m, THREAD);
        assertEquals(200, l.getResponse().getStatus());
        List<String> listed = new ArrayList<>();
        body(l).path("data").path("files").forEach(f -> listed.add(f.path("path").asText()));
        assertEquals(List.of("mine.md"), listed, "切了租户也看得到自己这个会话的文件");
        assertEquals("here\n", body(content(m, "mine.md", null)).path("data").path("content").asText());
        assertArrayEquals("here\n".getBytes(StandardCharsets.UTF_8),
            download(m, "mine.md", null).getResponse().getContentAsByteArray(), "也下载得到");
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, loginTenant, OWNER, THREAD)),
            "登录租户名下不许长出这个会话的文件夹（文件只归会话行所在的租户）");
    }

    // ------------------------------------------------------------ STEP 3.3：上传 / 文档速览 / 确认卡预览（2026-12-06）

    /** 一张「部门费用明细」表：部门 / 金额（数字）/ 备注，1 行表头 ＋ 2 行数据 */
    private static byte[] feeXlsx() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            var sheet = wb.createSheet("费用");
            String[][] rows = {{"部门", "金额", "备注"}, {"华东", "15000", "差旅"}, {"华北", "25000", "培训"}};
            for (int r = 0; r < rows.length; r++) {
                var row = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    if (r > 0 && c == 1) {
                        row.createCell(c).setCellValue(Double.parseDouble(rows[r][c]));
                    } else {
                        row.createCell(c).setCellValue(rows[r][c]);
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static MvcResult upload(MockMvc m, String thread, String name, byte[] bytes) throws Exception {
        return m.perform(multipart(ROOT + "/upload")
            .file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
            .param("threadId", thread)).andReturn();
    }

    private static MvcResult docInfo(MockMvc m, String thread, String path) throws Exception {
        return m.perform(get(ROOT + "/doc-info").param("threadId", thread).param("path", path)).andReturn();
    }

    private static MvcResult docPreview(MockMvc m, String json) throws Exception {
        return m.perform(post(ROOT + "/doc-preview").contentType("application/json").content(json)).andReturn();
    }

    @Test
    void anOversizeUploadIsRefusedAndItsSizeIsRoundedUp(@TempDir Path base) throws Exception {
        // 前置过滤器只看得到带 Content-Length 的请求；分块上传 / 声明值撒谎的会走到控制器这里，由 file.getSize() 兜底。
        // 提示里「这份有多大」向上取整：刚超一点时说「这份有 10 MB」，跟在「单个文件最多 10 MB」后面读起来像没超
        long limit = WorkspaceStore.DEFAULT_FILE_LIMIT;
        MockMultipartFile justOver = new MockMultipartFile("file", "big.csv", "text/csv", new byte[] {1, 2, 3}) {
            @Override
            public long getSize() {
                return limit + 1; // 只改「声明的大小」
            }
        };

        MvcResult r = mvc(base, OWNER, TENANT)
            .perform(multipart(ROOT + "/upload").file(justOver).param("threadId", THREAD)).andReturn();

        assertEquals(400, r.getResponse().getStatus());
        String msg = body(r).get("msg").asText();
        assertTrue(msg.contains("单个文件最多 10 MB"), msg);
        assertTrue(msg.contains("这份有 11 MB"), "刚超 1 个字节也说 11 MB，不说 10 MB：" + msg);
        assertTrue(seed(base).list().isEmpty(), "超限的文件没进会话文件夹");
    }

    @Test
    void anUploadExactlyAtTheLimitIsAccepted(@TempDir Path base) throws Exception {
        // glm54 J18（2026-12-06）：判断是「大于才拒」。正好 10 MB 要收——把控制器里的 > 改成 >=，这条就红
        // （上一条只测了「超了拒」；存储层那一道由 WorkspaceStoreTest 的同名用例钉）
        long limit = WorkspaceStore.DEFAULT_FILE_LIMIT;
        byte[] edge = new byte[(int) limit];
        java.util.Arrays.fill(edge, (byte) 'a');

        MvcResult r = upload(mvc(base, OWNER, TENANT), THREAD, "正好十兆.txt", edge);

        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(limit, body(r).path("data").path("bytes").asLong(), "字节数一个不少: " + body(r).path("data"));
        assertEquals(limit, Files.size(seed(base).sessionDir().resolve("正好十兆.txt")), "盘上也是完整的 10 MB");
    }

    @Test
    void anUploadTheContainerAlreadyRefusedBecomesA400WithTheHumanMessage(@TempDir Path base) throws Exception {
        // glm54 J20（2026-12-06）：Spring 的 multipart 上限（全站 500 MB）拒掉的上传抛的是这个异常。
        // 这里让它从「读文件字节」那一步冒出来（替身只改 getBytes），钉住控制器把它翻成 400 ＋ 人话 ＋ 安全头，
        // 不落到全局处理器。容器在进过滤器之前就拒的那条路 MockMvc 走不到——同日在 12 上活体实测，
        // 那条路上连接直接被重置、这个处理器不会被调用：带大小的上传超限时，真实容器上先回人话的是
        // WorkspaceUploadSizeFilter（按声明的大小比会话单文件上限），那个门的测试在 WorkspaceUploadSizeFilterTest。
        MockMultipartFile refused = new MockMultipartFile("file", "巨表.xlsx", "application/octet-stream",
            new byte[] {1, 2, 3}) {
            @Override
            public byte[] getBytes() {
                throw new MaxUploadSizeExceededException(500L * 1024 * 1024);
            }
        };

        MvcResult r = mvc(base, OWNER, TENANT)
            .perform(multipart(ROOT + "/upload").file(refused).param("threadId", THREAD)).andReturn();

        assertEquals(400, r.getResponse().getStatus(), "不许变成 500");
        assertTrue(body(r).path("msg").asText().contains("单个文件最多 10 MB"), body(r).toString());
        assertSecurityHeaders(r.getResponse(), "容器拒了的上传");
        assertTrue(seed(base).list().isEmpty(), "什么都没进会话文件夹");
    }

    @Test
    void anUploadLandsInTheSessionFolderAsAnOriginal(@TempDir Path base) throws Exception {
        byte[] bytes = feeXlsx();
        MockMvc m = mvc(base, OWNER, TENANT);

        MvcResult r = upload(m, THREAD, "部门费用明细.xlsx", bytes);

        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        // glm54 J21（2026-12-06）：上传成功这一路回包的安全头原来没钉——类注释里「每个响应都带」对它是句空话
        assertSecurityHeaders(r.getResponse(), "上传成功");
        JsonNode data = body(r).path("data");
        assertEquals("部门费用明细.xlsx", data.path("path").asText(), data.toString());
        assertTrue(data.path("original").asBoolean(), "上传进来的标成原件（助手只读）: " + data);
        assertEquals(bytes.length, data.path("bytes").asInt(), data.toString());
        // 字节原样：下载回来一字节不差（不是「读出来再写一遍」）
        assertArrayEquals(bytes, download(m, "部门费用明细.xlsx", null).getResponse().getContentAsByteArray(),
            "上传的是副本，字节要一模一样");
        assertEquals(1, body(list(m, THREAD)).path("data").path("files").size(), "清单里能看到");
    }

    @Test
    void anUploadNameIsCleanedUpInsteadOfRefused(@TempDir Path base) throws Exception {
        // 用户电脑上的文件名不归我们管：不许出现的字符换成 _，太长就截断，不因为本地名字带 [ ] 就整次拒绝
        MockMvc m = mvc(base, OWNER, TENANT);
        MvcResult r = upload(m, THREAD, "2026 Q4 预算[最终].xlsx", feeXlsx());

        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals("2026 Q4 预算_最终_.xlsx", body(r).path("data").path("path").asText(),
            "不合法字符换成下划线，后缀保留: " + body(r).path("data"));
        // 长名字：前缀留下、后缀保住，落盘不失败
        String longName = "第".repeat(120) + ".xlsx";
        MvcResult longRun = upload(m, THREAD, longName, feeXlsx());
        assertEquals(200, longRun.getResponse().getStatus(), longRun.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String saved = body(longRun).path("data").path("path").asText();
        assertTrue(saved.endsWith(".xlsx"), saved);
        assertTrue(saved.length() <= 80, "每段最多 80 个字符: " + saved.length() + " | " + saved);
    }

    @Test
    void documentContentReturnsMetadataNotBytes(@TempDir Path base) throws Exception {
        // Q9-1（2026-12-06）：右栏点开文档要拿版本 / 字节 / 是否当前版，但正文不该是二进制。
        // 这里钉住：文档的 content 回 200 ＋ 空正文 ＋ 真元数据；不存在的版本照样 404。
        byte[] bytes = feeXlsx();
        MockMvc m = mvc(base, OWNER, TENANT);
        upload(m, THREAD, "部门费用明细.xlsx", bytes);

        MvcResult r = content(m, "部门费用明细.xlsx", null);
        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode data = body(r).path("data");
        assertEquals("", data.path("content").asText(), "文档不吐正文: " + data);
        assertFalse(data.path("truncated").asBoolean(), data.toString());
        assertEquals(bytes.length, data.path("totalBytes").asInt(), data.toString());
        assertEquals(bytes.length, data.path("bytes").asInt(), data.toString());
        assertEquals(0, data.path("lines").asInt(), "文档没有行数: " + data);
        assertEquals(1, data.path("version").asInt(), data.toString());
        assertEquals(1, data.path("totalVersions").asInt(), data.toString());
        assertTrue(data.path("current").asBoolean(), data.toString());
        assertTrue(data.path("original").asBoolean(), data.toString());

        assertEquals(404, content(m, "部门费用明细.xlsx", "9").getResponse().getStatus(), "没有这一版 → 404");
    }

    @Test
    void textPreviewLimitIsConfigurableAndClamped(@TempDir Path base) throws Exception {
        // 2026-12-06 用户拍板：右栏文本预览上限默认 1 MB、可配（1 KB–8 MB 之间）。
        // 这里钉住：配置值真的传到了读接口；过小的值向上夹到 1 KB，过大的值向下夹到 8 MB。
        seed(base).write("长文.txt", "0123456789\n".repeat(100)); // 1100 B
        seed(base).write("短文.txt", "0123456789\n".repeat(50));  // 550 B

        // 配成 2 KB：1100 B 的短文能完整读回
        JsonNode loose = body(content(mvc(base, OWNER, TENANT, 2048), "长文.txt", null)).path("data");
        assertFalse(loose.path("truncated").asBoolean(), "上限 2 KB 时 1100 B 不该截断: " + loose);
        assertEquals(1100, loose.path("bytes").asInt(), loose.toString());

        // 配成 1 KB（夹的下界）：1100 B 截断、550 B 完整
        MockMvc tight = mvc(base, OWNER, TENANT, 1);
        JsonNode big = body(content(tight, "长文.txt", null)).path("data");
        assertTrue(big.path("truncated").asBoolean(), "上限被夹到 1 KB，1100 B 要截断: " + big);
        assertTrue(big.path("bytes").asInt() <= 1024, big.toString());
        assertTrue(big.path("bytes").asInt() >= 1024 - 4, "截断点贴着 1 KB，不是少给: " + big);
        assertFalse(body(content(tight, "短文.txt", null)).path("data").path("truncated").asBoolean(),
            "550 B 在 1 KB 上限下完整返回");
    }

    @Test
    void anOversizePreviewSettingIsClampedDownToEightMb(@TempDir Path base) throws Exception {
        // glm54 J8（2026-12-06）：上面那条只夹了下半截。配得再大也只到 8 MB——用户拍板的上限。
        // 把 setPreviewLimitBytes 里的 min 拿掉，第一条就红（返回 9 MB 而不是 8 MB）
        final int eightMb = 8 * 1024 * 1024;
        byte[] nineMb = new byte[9 * 1024 * 1024];
        java.util.Arrays.fill(nineMb, (byte) 'a');
        Files.createDirectories(seed(base).sessionDir());
        Files.write(seed(base).sessionDir().resolve("九兆.txt"), nineMb);
        byte[] justUnder = new byte[eightMb - 16];
        java.util.Arrays.fill(justUnder, (byte) 'b');
        Files.write(seed(base).sessionDir().resolve("差一点.txt"), justUnder);

        MockMvc greedy = mvc(base, OWNER, TENANT, 64 * 1024 * 1024);
        JsonNode clamped = body(content(greedy, "九兆.txt", null)).path("data");
        assertTrue(clamped.path("truncated").asBoolean(), "配成 64 MB 也只给到 8 MB: " + clamped.path("bytes"));
        assertTrue(clamped.path("bytes").asInt() <= eightMb, "不超过 8 MB，实际=" + clamped.path("bytes").asInt());
        assertTrue(clamped.path("bytes").asInt() >= eightMb - 4, "截断点贴着 8 MB，不是少给: " + clamped.path("bytes").asInt());
        assertEquals(nineMb.length, clamped.path("totalBytes").asLong(), "总字节数照实给");

        // 恰好配成上限：8 MB 以内的完整返回（夹取不夹过头）
        assertFalse(body(content(mvc(base, OWNER, TENANT, eightMb), "差一点.txt", null)).path("data")
            .path("truncated").asBoolean(), "配成 8 MB 时，差一点的文件不该被截");
    }

    @Test
    void anUploadThatCannotBeAcceptedSaysWhy(@TempDir Path base) throws Exception {
        MockMvc m = mvc(base, OWNER, TENANT);

        MvcResult tooBig = upload(m, THREAD, "大表.xlsx", new byte[10 * 1024 * 1024 + 1]);
        assertEquals(400, tooBig.getResponse().getStatus(), "超过单文件上限 → 400");
        assertTrue(body(tooBig).path("msg").asText().contains("太大"), body(tooBig).toString());
        assertSecurityHeaders(tooBig.getResponse(), "上传超限的 400");

        // 包.zip 已进会话文件夹（W3c / 运行环境板裁定 10），样本换成 .rar（B.3：先只认 zip）
        MvcResult wrongType = upload(m, THREAD, "包.rar", new byte[] {1, 2, 3});
        assertEquals(400, wrongType.getResponse().getStatus(), "只收白名单里的类型（.rar 不收）");
        assertTrue(body(wrongType).path("msg").asText().contains("xlsx"), body(wrongType).toString());

        MvcResult escape = upload(m, THREAD, "../跑出去.md", "x".getBytes(StandardCharsets.UTF_8));
        assertEquals(400, escape.getResponse().getStatus(), "文件名里带 .. → 400");

        MvcResult stranger = upload(mvc(base, STRANGER, TENANT), THREAD, "x.md", "x".getBytes(StandardCharsets.UTF_8));
        assertEquals(404, stranger.getResponse().getStatus(), "别人的会话 → 404");
        assertFalse(Files.exists(base.resolve("跑出去.md")), "什么都没写到会话文件夹外面");
    }

    @Test
    void docInfoSaysWhatTheUploadedDocumentLooksLike(@TempDir Path base) throws Exception {
        MockMvc m = mvc(base, OWNER, TENANT);
        upload(m, THREAD, "部门费用明细.xlsx", feeXlsx());

        MvcResult r = docInfo(m, THREAD, "部门费用明细.xlsx");

        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode data = body(r).path("data");
        assertEquals("xlsx", data.path("format").asText(), data.toString());
        assertEquals("费用", data.path("sheets").get(0).path("name").asText(), data.toString());
        assertEquals(3, data.path("sheets").get(0).path("rows").asInt(), "chip 上要写「1 张工作表 · 3 行」: " + data);
        assertEquals(3, data.path("sheets").get(0).path("cols").asInt(), data.toString());
        assertEquals("部门", data.path("sheets").get(0).path("header").get(0).asText(), data.toString());
        assertEquals(404, docInfo(mvc(base, STRANGER, TENANT), THREAD, "部门费用明细.xlsx").getResponse().getStatus(),
            "别人的会话 → 404");
        assertEquals(400, docInfo(m, THREAD, "笔记.md").getResponse().getStatus(), "纯文本不走文档速览（读文字用 read_file）");
    }

    @Test
    void theConfirmCardPreviewComesFromTheSameToolThatWillRun(@TempDir Path base) throws Exception {
        MockMvc m = mvc(base, OWNER, TENANT);
        upload(m, THREAD, "部门费用明细.xlsx", feeXlsx());

        MvcResult r = docPreview(m, "{\"threadId\":\"" + THREAD + "\",\"action\":\"set_column\","
            + "\"path\":\"部门费用明细.xlsx\",\"outLabel\":\"万元\",\"column\":\"金额\",\"columnOp\":\"divide\","
            + "\"factor\":10000}");

        assertEquals(200, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode data = body(r).path("data");
        assertTrue(data.path("ok").asBoolean(), "先看一遍: " + data);
        assertEquals("部门费用明细-万元.xlsx", data.path("path").asText(), "卡上写明会另存成哪个文件: " + data);
        assertEquals("xlsx", data.path("doc").path("format").asText(), "新文件是什么样: " + data);
        assertTrue(data.path("preview").size() > 0, "前几行: " + data);
        assertEquals(1, body(list(m, THREAD)).path("data").path("files").size(), "先看不落盘：清单里还是只有一个文件");

        // 参数不对：照样 200，卡片照样能显示「做不了、为什么」
        MvcResult refused = docPreview(m, "{\"threadId\":\"" + THREAD + "\",\"action\":\"set_column\","
            + "\"path\":\"部门费用明细.xlsx\"}");
        assertFalse(body(refused).path("data").path("ok").asBoolean(), body(refused).toString());
        assertTrue(body(refused).path("data").path("message").asText().contains("column"),
            "话里说清缺什么: " + body(refused).path("data"));

        assertEquals(404, docPreview(mvc(base, STRANGER, TENANT), "{\"threadId\":\"" + THREAD + "\","
            + "\"action\":\"inspect\",\"path\":\"部门费用明细.xlsx\"}").getResponse().getStatus(),
            "别人的会话 → 404");
    }

    @Test
    void documentsAreDownloadedWithTheirOwnContentType(@TempDir Path base) throws Exception {
        MockMvc m = mvc(base, OWNER, TENANT);
        upload(m, THREAD, "部门费用明细.xlsx", feeXlsx());

        MvcResult r = download(m, "部门费用明细.xlsx", null);

        assertEquals(200, r.getResponse().getStatus());
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            r.getResponse().getContentType(), "类型头按扩展名写死（防线 ⑤）");
        assertTrue(r.getResponse().getHeader("Content-Disposition").startsWith("attachment;"),
            "文档一律当附件下载（不在浏览器里原地打开）: " + r.getResponse().getHeader("Content-Disposition"));
    }
}
