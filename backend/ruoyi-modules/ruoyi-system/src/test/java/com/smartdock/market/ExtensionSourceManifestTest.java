package com.smartdock.market;

import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.domain.bo.ExtensionSourceAddBo;
import com.smartdock.market.mapper.SysExtensionInstallMapper;
import com.smartdock.market.mapper.SysExtensionMapper;
import com.smartdock.market.mapper.SysExtensionSourceMapper;
import com.smartdock.market.service.ExtensionMarketService;
import com.smartdock.market.support.ExtensionManifestValidator;
import com.smartdock.market.support.MarketAccessChecker;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ExtensionSourceManifestTest（平台转向 B6，Mockito）：自定义源清单校验 + 删源保留已安装。
 *
 * <p>钉住：清单超 200KB 拒、kind 不在三值拒、ext_key 非法拒、合法通过；官方源拒删；
 * 删自定义源后安装行仍在（纯逻辑层面：服务不调 install mapper 的任何 delete——
 * 「删源保留已安装」是本线验收门禁，删了就红）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionSourceManifestTest {

    private static final Long SUPER_ADMIN = 1L;

    private SysExtensionSourceMapper sourceMapper;
    private SysExtensionMapper extensionMapper;
    private SysExtensionInstallMapper installMapper;
    private ExtensionMarketService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void buildService() {
        sourceMapper = mock(SysExtensionSourceMapper.class);
        extensionMapper = mock(SysExtensionMapper.class);
        installMapper = mock(SysExtensionInstallMapper.class);
        MarketAccessChecker accessChecker = mock(MarketAccessChecker.class);
        when(accessChecker.isSuperAdmin(any())).thenReturn(true);
        ObjectProvider<com.smartdock.market.domain.ExtensionCatalogRefresher> refresher = mock(ObjectProvider.class);
        when(refresher.getIfAvailable()).thenReturn(null);
        service = new ExtensionMarketService(sourceMapper, extensionMapper, installMapper,
            List.of(), refresher, accessChecker);
    }

    private static String legalManifest() {
        return """
            {"extensions":[{"extKey":"pack-demo","kind":"SKILL_PACK","name":"演示包","summary":"一句话",
            "version":"1.0.0","minAppVersion":"1.12.0","tags":["演示"],
            "payload":{"skills":[{"skillId":"demo-skill","displayName":"演示技能",
            "description":"一句话说明","minRole":"member","body":"# 演示正文"}]}}]}""";
    }

    @Test
    void 合法清单通过并拿到条目() {
        List<SysExtension> out = ExtensionManifestValidator.parseManifest(legalManifest());
        assertEquals(1, out.size());
        assertEquals("pack-demo", out.get(0).getExtKey());
        assertEquals(SysExtension.KIND_SKILL_PACK, out.get(0).getKind());
        assertEquals("1.12.0", out.get(0).getMinAppVersion());
        assertTrue(out.get(0).getPayload().contains("demo-skill"), "载荷原文要进 payload 字段");
    }

    @Test
    void 超过200KB的清单拒绝() {
        StringBuilder fat = new StringBuilder("{\"extensions\":[");
        fat.append("{\"extKey\":\"pack-fat\",\"kind\":\"THEME\",\"name\":\"胖\",\"version\":\"1.0.0\",")
            .append("\"payload\":{\"palette\":\"warm\"},\"changelog\":\"");
        fat.append("x".repeat(ExtensionManifestValidator.MAX_MANIFEST_BYTES));
        fat.append("\"}]}");
        ServiceException e = assertThrows(ServiceException.class,
            () -> ExtensionManifestValidator.parseManifest(fat.toString()));
        assertTrue(e.getMessage().contains("清单太大"));
    }

    @Test
    void kind不在三值拒绝() {
        String bad = """
            {"extensions":[{"extKey":"pack-x","kind":"MODULE","name":"业务模块混进来了","version":"1.0.0",
            "payload":{"palette":"warm"}}]}""";
        ServiceException e = assertThrows(ServiceException.class,
            () -> ExtensionManifestValidator.parseManifest(bad));
        assertTrue(e.getMessage().contains("SKILL_PACK / CONNECTOR / THEME"), e.getMessage());
    }

    @Test
    void extKey非法拒绝() {
        String bad = """
            {"extensions":[{"extKey":"Bad_Key 带大写空格","kind":"THEME","name":"x","version":"1.0.0",
            "payload":{"palette":"warm"}}]}""";
        assertThrows(ServiceException.class, () -> ExtensionManifestValidator.parseManifest(bad));
    }

    @Test
    void 官方源拒绝删除() {
        SysExtensionSource official = new SysExtensionSource();
        official.setId(10L);
        official.setSourceKey("official");
        official.setKind(SysExtensionSource.KIND_OFFICIAL);
        official.setBuiltin("1");
        when(sourceMapper.selectById(10L)).thenReturn(official);
        ServiceException e = assertThrows(ServiceException.class,
            () -> service.deleteSource(10L, SUPER_ADMIN));
        assertTrue(e.getMessage().contains("官方来源不能删除"));
        verify(sourceMapper, never()).deleteById(10L);
    }

    @Test
    void 不存在的来源拒绝删除() {
        when(sourceMapper.selectById(99L)).thenReturn(null);
        assertThrows(ServiceException.class, () -> service.deleteSource(99L, SUPER_ADMIN));
    }

    @Test
    void 删自定义源_安装行仍在_不调安装表的删除() {
        // 「删源保留已安装」是本线验收门禁：删来源只删来源行，安装行与租户里已装的数据原样保留
        SysExtensionSource custom = new SysExtensionSource();
        custom.setId(11L);
        custom.setSourceKey("custom-abc");
        custom.setKind(SysExtensionSource.KIND_CUSTOM);
        custom.setBuiltin("0");
        when(sourceMapper.selectById(11L)).thenReturn(custom);
        when(sourceMapper.selectById(SUPER_ADMIN)).thenReturn(null);

        String message = service.deleteSource(11L, SUPER_ADMIN);

        assertTrue(message.contains("保留"), "人话要说清「已装的保留」：" + message);
        verify(sourceMapper).deleteById(11L);
        verify(installMapper, never()).delete(any());
        verify(installMapper, never()).deleteById(any());
        verify(installMapper, never()).deleteBatchIds(any());
    }

    @Test
    void 非超管_来源管理一律拒绝() {
        MarketAccessChecker checker = mock(MarketAccessChecker.class);
        when(checker.isSuperAdmin(any())).thenReturn(false);
        ObjectProvider<com.smartdock.market.domain.ExtensionCatalogRefresher> refresher =
            mock(ObjectProvider.class);
        ExtensionMarketService plain = new ExtensionMarketService(sourceMapper, extensionMapper,
            installMapper, List.of(), refresher, checker);
        ServiceException e = assertThrows(ServiceException.class,
            () -> plain.addSource(new ExtensionSourceAddBo(), 2L));
        assertTrue(e.getMessage().contains("平台管理员"));
    }

    // ------------------------------------------------------------------
    // R1-1：连接器清单里的凭据面（地址里的账号口令 / 查询参数 / 请求头）
    // ------------------------------------------------------------------

    private static String connectorManifest(String url, String extraPayload) {
        return """
            {"extensions":[{"extKey":"conn-demo","kind":"CONNECTOR","name":"演示连接器",
            "version":"1.0.0","payload":{"serverName":"demo_mcp","displayName":"演示",
            "transportType":"STREAMABLE_HTTP","url":"%s","readOnly":true%s}}]}""".formatted(url, extraPayload);
    }

    @Test
    void 连接器地址带账号口令_拒绝且不回显口令() {
        String token = "fake-token-r1b1";
        ServiceException e = assertThrows(ServiceException.class,
            () -> ExtensionManifestValidator.parseManifest(
                connectorManifest("https://alice:" + token + "@mcp.example.com/mcp", "")));
        assertTrue(e.getMessage().contains("账号或令牌"), e.getMessage());
        assertFalse(e.getMessage().contains(token), "报错信息不能回显地址里的口令：" + e.getMessage());
    }

    @Test
    void 连接器地址带查询参数_拒绝且不回显参数值() {
        for (String url : List.of("https://mcp.example.com/mcp?key=abc",
            "https://mcp.example.com/mcp?api-version=1")) {
            ServiceException e = assertThrows(ServiceException.class,
                () -> ExtensionManifestValidator.parseManifest(connectorManifest(url, "")));
            assertTrue(e.getMessage().contains("查询参数"), e.getMessage());
            assertFalse(e.getMessage().contains("key=abc") || e.getMessage().contains("api-version=1"),
                "报错信息不能回显带参数的完整地址：" + e.getMessage());
        }
    }

    @Test
    void 清单里写请求头_拒绝() {
        String secret = "Bearer fake-r1b1";
        ServiceException e = assertThrows(ServiceException.class,
            () -> ExtensionManifestValidator.parseManifest(connectorManifest(
                "https://mcp.example.com/mcp", ",\"headers\":{\"Authorization\":\"" + secret + "\"}")));
        assertTrue(e.getMessage().contains("请求头"), e.getMessage());
        assertFalse(e.getMessage().contains(secret), "报错信息不能回显清单里的请求头密钥：" + e.getMessage());
    }

    @Test
    void 正常连接器地址_仍然通过() {
        List<SysExtension> out = ExtensionManifestValidator.parseManifest(
            connectorManifest("https://mcp.example.com/mcp", ""));
        assertEquals(1, out.size());
        assertEquals(SysExtension.KIND_CONNECTOR, out.get(0).getKind());
    }
}
