package com.smartdock.assistant.engine.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 沙箱客户端的纯函数部分（运行环境与工具链板 R16-2 / R13，2026-12-09）。
 *
 * <p>不连网：只测能离线验的规则——镜像 digest 形状、事实 / 工具自检的 JSON 解析、
 * 本地目录到宿主机路径的换算与三条防线、连不上的话怎么翻成人话。
 * 真正发请求的部分由 12 上的活体验收覆盖（STEP 3 验收）。</p>
 */
@Tag("local")
class OpenSandboxClientTest {

    private static final String HEX64 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String IMAGE = "sha256:" + HEX64;

    // ------------------------------------------------------------------
    // 镜像必须按 digest 钉死
    // ------------------------------------------------------------------

    @Test
    void digestShapesAreAccepted() {
        assertTrue(OpenSandboxClient.pinned(IMAGE));
        assertTrue(OpenSandboxClient.pinned("smartdock-tools@sha256:" + HEX64));
        assertTrue(OpenSandboxClient.pinned("registry.example.com:5000/tools@sha256:" + HEX64));
    }

    @Test
    void tagsAndShortHexAreRejected() {
        assertFalse(OpenSandboxClient.pinned("smartdock-tools:1.0"));
        assertFalse(OpenSandboxClient.pinned("sha256:abc123"));
        assertFalse(OpenSandboxClient.pinned("sha256:" + HEX64.toUpperCase()), "只认小写十六进制");
        assertFalse(OpenSandboxClient.pinned("sha256:" + HEX64 + "0"), "多了两位也不行");
        assertFalse(OpenSandboxClient.pinned(""));
        assertFalse(OpenSandboxClient.pinned(null));
    }

    // ------------------------------------------------------------------
    // 事实脚本 / 工具自检的 JSON 解析
    // ------------------------------------------------------------------

    @Test
    void parseFactsReadsTheLastJsonLineAndIgnoresNoise() {
        String stdout = "warning: something\n"
            + "{\"uid\":\"65534\",\"net\":[\"lo\"],\"memoryMaxBytes\":805306368,\"pidsMax\":128,"
            + "\"capEff\":\"0000000000000000\",\"rootMountOpts\":\"ro,relatime\"}\n";
        SandboxRunner.Facts f = OpenSandboxClient.parseFacts(stdout);
        assertNotNull(f);
        assertEquals("65534", f.uid());
        assertEquals(List.of("lo"), f.net());
        assertEquals(805306368L, f.memoryMaxBytes());
        assertEquals(128, f.pidsMax());
        assertEquals("0000000000000000", f.capEff());
        assertEquals(Boolean.TRUE, f.rootReadOnly());
    }

    @Test
    void rootReadOnlyLooksAtTheMountFlag() {
        // 2026-12-09 在 12 上实测抓到的假绿：/ 挂的是 rw，但沙箱是非 root，往 / 写当然写不进；
        // 用「写得进写不进」量只读，会把 rw 误报成只读。只认挂载表里的 ro 标志。
        assertEquals(Boolean.FALSE, OpenSandboxClient.rootReadOnly("rw,seclabel,relatime"));
        assertEquals(Boolean.TRUE, OpenSandboxClient.rootReadOnly("ro,seclabel,relatime"));
        assertEquals(Boolean.FALSE, OpenSandboxClient.rootReadOnly("rw"));
        assertEquals(Boolean.FALSE, OpenSandboxClient.rootReadOnly("rw,relatime,errors=remount-ro"),
            "errors=remount-ro 是 ext4 的出错重挂策略，不代表根现在是只读");
        assertNull(OpenSandboxClient.rootReadOnly(null), "读不到挂载表＝没量到，不许冒充只读");
        assertNull(OpenSandboxClient.rootReadOnly("  "));
    }

    @Test
    void parseFactsReturnsNullWhenThereIsNoJson() {
        assertNull(OpenSandboxClient.parseFacts("python3: not found\n"));
        assertNull(OpenSandboxClient.parseFacts(null));
        assertNull(OpenSandboxClient.parseFacts("{broken json"));
    }

    @Test
    void parseFactsKeepsMissingFieldsAsNullInsteadOfInventingThem() {
        SandboxRunner.Facts f = OpenSandboxClient.parseFacts("{\"uid\":\"0\"}");
        assertNotNull(f);
        assertEquals("0", f.uid());
        assertTrue(f.net().isEmpty());
        assertNull(f.memoryMaxBytes());
        assertNull(f.pidsMax());
        assertNull(f.capEff());
        assertNull(f.rootReadOnly(), "没报挂载方式就是没量到，不许默认成 false 或 true");
    }

    @Test
    void parseToolsSplitsPresentAndMissing() {
        List<SandboxRunner.Missing> missing = new ArrayList<>();
        List<String> ready = new ArrayList<>();
        OpenSandboxClient.parseTools("noise\n"
            + "{\"items\":[{\"key\":\"python\",\"label\":\"Python\",\"present\":true},"
            + "{\"key\":\"pandas\",\"label\":\"pandas\",\"present\":false,\"impact\":\"读表格会失败\"}]}\n",
            missing, ready);
        assertEquals(List.of("Python"), ready);
        assertEquals(1, missing.size());
        assertEquals("pandas", missing.get(0).key());
        assertEquals("pandas", missing.get(0).label());
        assertEquals("读表格会失败", missing.get(0).impact());
    }

    @Test
    void parseToolsWithoutJsonReportsNothingInsteadOfAllMissing() {
        List<SandboxRunner.Missing> missing = new ArrayList<>();
        List<String> ready = new ArrayList<>();
        OpenSandboxClient.parseTools("不是 JSON", missing, ready);
        assertTrue(missing.isEmpty(), "解析不出来就不冒充「全缺」");
        assertTrue(ready.isEmpty());
    }

    @Test
    void lastJsonLineSkipsTrailingNonJsonLines() {
        JsonNode node = OpenSandboxClient.lastJsonLine("{\"a\":1}\ntrailing text\n");
        assertNotNull(node);
        assertEquals(1, node.path("a").asInt());
    }

    // ------------------------------------------------------------------
    // 本地目录 → 宿主机路径（三条防线里的前两条）
    // ------------------------------------------------------------------

    @Test
    void hostPathOfMapsUnderTheConfiguredHostWorkspace(@TempDir Path backendRoot) throws Exception {
        Path localRoot = backendRoot.toAbsolutePath().normalize();
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE,
            localRoot, "/srv/workspace");
        Path host = client.hostPathOf(localRoot.resolve("tmp").resolve("exec-abc123"));
        assertEquals(Path.of("/srv/workspace/tmp/exec-abc123"), host);
    }

    @Test
    void hostPathOfRefusesDirectoriesOutsideTheRoot(@TempDir Path backendRoot, @TempDir Path other) {
        Path localRoot = backendRoot.toAbsolutePath().normalize();
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE,
            localRoot, "/srv/workspace");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.hostPathOf(other));
        assertEquals("HOST_PATH", e.code());
    }

    @Test
    void hostPathOfRefusesTheRootItself(@TempDir Path backendRoot) {
        Path localRoot = backendRoot.toAbsolutePath().normalize();
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE,
            localRoot, "/srv/workspace");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.hostPathOf(localRoot));
        assertEquals("HOST_PATH", e.code());
    }

    @Test
    void hostPathOfSaysWhatToConfigureWhenTheHostPathIsMissing(@TempDir Path backendRoot) {
        Path localRoot = backendRoot.toAbsolutePath().normalize();
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE, localRoot, "");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.hostPathOf(localRoot.resolve("tmp").resolve("exec-abc123")));
        assertEquals("HOST_WORKSPACE_UNSET", e.code());
        assertTrue(e.getMessage().contains("SMARTDOCK_RUNTIME_SANDBOX_HOST_WORKSPACE")
            || e.getMessage().contains("sandbox-host-workspace"), e.getMessage());
    }

    @Test
    void hostPathOfRefusesASiblingWhoseNameSharesTheRootPrefix(@TempDir Path parent) throws Exception {
        Path localRoot = Files.createDirectories(parent.resolve("ws"));
        Path sibling = Files.createDirectories(parent.resolve("ws-evil"));
        // hostWorkspace 用 /srv 这种宽根：哪一道防线先拦住不重要，行为上必须拒绝兄弟目录
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE,
            localRoot, "/srv");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.hostPathOf(sibling));
        assertEquals("HOST_PATH", e.code(), "字符串前缀不是路径段：ws-evil 不在 ws 下面");
    }

    @Test
    void hostPathOfRefusesWhenTheBackendHasNoWorkspaceRoot(@TempDir Path dir) {
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", IMAGE,
            null, "/srv/workspace");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.hostPathOf(dir));
        assertEquals("HOST_WORKSPACE_UNSET", e.code());
    }

    // ------------------------------------------------------------------
    // 没配全时不许发请求
    // ------------------------------------------------------------------

    @Test
    void runWithoutAKeyFailsBeforeTouchingTheNetwork(@TempDir Path backendRoot) {
        OpenSandboxClient client = new OpenSandboxClient("", "", IMAGE,
            backendRoot.toAbsolutePath().normalize(), "/srv/workspace");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.run(backendRoot, "abc123", "echo hi", 10, null));
        assertEquals("NOT_CONFIGURED", e.code());
        assertFalse(client.configured());
    }

    @Test
    void runWithATagImageFailsBeforeTouchingTheNetwork(@TempDir Path backendRoot) {
        OpenSandboxClient client = new OpenSandboxClient("http://127.0.0.1:8080", "k", "smartdock-tools:1.0",
            backendRoot.toAbsolutePath().normalize(), "/srv/workspace");
        SandboxRunner.SandboxRunException e = assertThrows(SandboxRunner.SandboxRunException.class,
            () -> client.run(backendRoot, "abc123", "echo hi", 10, null));
        assertEquals("IMAGE_NOT_PINNED", e.code());
    }

    // ------------------------------------------------------------------
    // 「连不上」翻成人话
    // ------------------------------------------------------------------

    @Test
    void connectWordsTranslateTheCommonFailuresAndKeepTheOriginal() {
        String refused = OpenSandboxClient.connectWords(new ConnectException("Connection refused"));
        assertTrue(refused.contains("连接被拒绝"), refused);
        assertTrue(refused.contains("Connection refused"), "原文也要留：" + refused);

        String timeout = OpenSandboxClient.connectWords(new HttpTimeoutException("request timed out"));
        assertTrue(timeout.contains("没回话"), timeout);

        ConnectException dnsEx = new ConnectException("boom");
        dnsEx.initCause(new UnknownHostException("sandbox-server"));
        String dns = OpenSandboxClient.connectWords(dnsEx);
        assertTrue(dns.contains("地址解析不出来"), "顺着 cause 链找根因：" + dns);

        String unknown = OpenSandboxClient.connectWords(new IllegalStateException("别的东西坏了"));
        assertEquals("别的东西坏了", unknown);
    }
}
