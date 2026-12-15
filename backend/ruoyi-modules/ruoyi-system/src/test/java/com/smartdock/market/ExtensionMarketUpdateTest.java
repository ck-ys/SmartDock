package com.smartdock.market;

import com.smartdock.market.domain.ExtensionCatalogRefresher;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionInstall;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.mapper.SysExtensionInstallMapper;
import com.smartdock.market.mapper.SysExtensionMapper;
import com.smartdock.market.mapper.SysExtensionSourceMapper;
import com.smartdock.market.service.ExtensionMarketService;
import com.smartdock.market.support.MarketAccessChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ExtensionMarketUpdateTest（平台转向 B6，Mockito）：点「更新」对已配置内容的保护。
 *
 * <p>R1-6：连接器更新只切安装行版本，绝不回写服务行地址、不改启停。R1-8：技能包 /
 * 主题在安装行停用时，更新完要再关一次（新进包的技能也按停用处理）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketUpdateTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;

    private SysExtensionSourceMapper sourceMapper;
    private SysExtensionMapper extensionMapper;
    private SysExtensionInstallMapper installMapper;
    private MarketAccessChecker accessChecker;
    private ExtensionKindHandler handler;
    private ExtensionMarketService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        sourceMapper = mock(SysExtensionSourceMapper.class);
        extensionMapper = mock(SysExtensionMapper.class);
        installMapper = mock(SysExtensionInstallMapper.class);
        accessChecker = mock(MarketAccessChecker.class);
        when(accessChecker.hasSkillEditPermission()).thenReturn(true);
        when(accessChecker.hasMcpConfigPermission()).thenReturn(true);
        when(accessChecker.isSuperAdmin(any())).thenReturn(true);
        handler = mock(ExtensionKindHandler.class);
        ObjectProvider<ExtensionCatalogRefresher> refresher = mock(ObjectProvider.class);
        when(refresher.getIfAvailable()).thenReturn(null);
        service = new ExtensionMarketService(sourceMapper, extensionMapper, installMapper,
            List.of(handler), refresher, accessChecker);
        ReflectionTestUtils.setField(service, "appVersion", "1.12.0");
    }

    @Test
    void 连接器更新_不回写服务行地址也不改启停_只升安装行版本() {
        when(handler.kind()).thenReturn(SysExtension.KIND_CONNECTOR);
        when(extensionMapper.selectOne(any())).thenReturn(connector("1.1.0"));
        when(installMapper.selectOne(any())).thenReturn(install("connector-docs-search",
            SysExtension.KIND_CONNECTOR, "1.0.0", SysExtensionInstall.ENABLED_YES));
        when(sourceMapper.selectById(10L)).thenReturn(officialSource());

        String message = service.update("connector-docs-search", TENANT, USER);

        verify(handler, never()).install(any(), any(), any());
        verify(handler, never()).setEnabled(any(), any(), eq(false));
        ArgumentCaptor<SysExtensionInstall> row = ArgumentCaptor.forClass(SysExtensionInstall.class);
        verify(installMapper).upsert(row.capture());
        assertEquals("1.1.0", row.getValue().getVersion(), "安装行升到来源里的最新版本");
        assertEquals(888L, row.getValue().getRefId(), "引用 id 保持已装行，不新建服务行");
        assertTrue(message.contains("地址和钥匙保持不变"), "人话要说清管理员配好的东西没被动：" + message);
    }

    @Test
    void 更新时安装行停用_更新完再关一次() {
        when(handler.kind()).thenReturn(SysExtension.KIND_SKILL_PACK);
        when(extensionMapper.selectOne(any())).thenReturn(skillPack("1.1.0"));
        when(installMapper.selectOne(any())).thenReturn(install("meeting-notes-pack",
            SysExtension.KIND_SKILL_PACK, "1.0.0", SysExtensionInstall.ENABLED_NO));
        when(sourceMapper.selectById(10L)).thenReturn(officialSource());

        service.update("meeting-notes-pack", TENANT, USER);

        verify(handler).install(any(), any(), any());
        verify(handler).setEnabled(any(), eq(TENANT), eq(false));
    }

    @Test
    void 更新时安装行启用_不额外关() {
        when(handler.kind()).thenReturn(SysExtension.KIND_SKILL_PACK);
        when(extensionMapper.selectOne(any())).thenReturn(skillPack("1.1.0"));
        when(installMapper.selectOne(any())).thenReturn(install("meeting-notes-pack",
            SysExtension.KIND_SKILL_PACK, "1.0.0", SysExtensionInstall.ENABLED_YES));
        when(sourceMapper.selectById(10L)).thenReturn(officialSource());

        service.update("meeting-notes-pack", TENANT, USER);

        verify(handler, never()).setEnabled(any(), any(), eq(false));
    }

    private static SysExtension connector(String version) {
        SysExtension ext = new SysExtension();
        ext.setId(100L);
        ext.setSourceId(10L);
        ext.setExtKey("connector-docs-search");
        ext.setKind(SysExtension.KIND_CONNECTOR);
        ext.setName("文档检索连接器");
        ext.setVersion(version);
        ext.setEnabled(SysExtension.ENABLED_YES);
        ext.setPayload("""
            {"serverName":"docs_search_demo","transportType":"STREAMABLE_HTTP",
            "url":"http://127.0.0.1:8080/mcp","readOnly":true}""");
        return ext;
    }

    private static SysExtensionInstall install(String extKey, String kind, String version, String enabled) {
        SysExtensionInstall inst = new SysExtensionInstall();
        inst.setId(900L);
        inst.setTenantId(TENANT);
        inst.setExtKey(extKey);
        inst.setKind(kind);
        inst.setVersion(version);
        inst.setEnabled(enabled);
        inst.setRefId(888L);
        return inst;
    }

    private static SysExtension skillPack(String version) {
        SysExtension ext = new SysExtension();
        ext.setId(101L);
        ext.setSourceId(10L);
        ext.setExtKey("meeting-notes-pack");
        ext.setKind(SysExtension.KIND_SKILL_PACK);
        ext.setName("会议纪要包");
        ext.setVersion(version);
        ext.setEnabled(SysExtension.ENABLED_YES);
        ext.setPayload("""
            {"skills":[{"skillId":"meeting-minutes","displayName":"会议纪要整理",
            "description":"一句话说明","minRole":"member","body":"# 正文"}]}""");
        return ext;
    }

    private static SysExtensionSource officialSource() {
        SysExtensionSource source = new SysExtensionSource();
        source.setId(10L);
        source.setSourceKey("official");
        source.setKind(SysExtensionSource.KIND_OFFICIAL);
        source.setBuiltin("1");
        return source;
    }
}
