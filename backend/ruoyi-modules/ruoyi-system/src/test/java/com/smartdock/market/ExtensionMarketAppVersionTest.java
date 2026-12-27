package com.smartdock.market;

import com.smartdock.market.domain.ExtensionCatalogRefresher;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.domain.vo.MarketCatalogVo;
import com.smartdock.market.mapper.MarketChangelogMapper;
import com.smartdock.market.mapper.SysExtensionInstallMapper;
import com.smartdock.market.mapper.SysExtensionMapper;
import com.smartdock.market.mapper.SysExtensionSourceMapper;
import com.smartdock.market.service.ExtensionMarketService;
import com.smartdock.market.support.MarketAccessChecker;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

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
 * ExtensionMarketAppVersionTest（板 Q7 MKT-01）：市场版本号与更新日志页同一来源。
 *
 * <p>三种情况钉死：① 更新日志有已发布版本时 appVersion 与兼容判断都用它（不再用写死的 1.12.0）；
 * ② 没有已发布版本 / 查询失败时回退配置版本；③ 安装兼容判断同样走解析后的版本。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketAppVersionTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String CONFIG_FALLBACK = "1.12.0";
    private static final String PUBLISHED_LATEST = "v1.16.1";

    private SysExtensionSourceMapper sourceMapper;
    private SysExtensionMapper extensionMapper;
    private SysExtensionInstallMapper installMapper;
    private MarketAccessChecker accessChecker;
    private MarketChangelogMapper changelogMapper;
    private ExtensionKindHandler handler;
    private ObjectProvider<ExtensionCatalogRefresher> refresher;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        sourceMapper = mock(SysExtensionSourceMapper.class);
        extensionMapper = mock(SysExtensionMapper.class);
        installMapper = mock(SysExtensionInstallMapper.class);
        accessChecker = mock(MarketAccessChecker.class);
        changelogMapper = mock(MarketChangelogMapper.class);
        handler = mock(ExtensionKindHandler.class);
        refresher = mock(ObjectProvider.class);
        when(refresher.getIfAvailable()).thenReturn(null);
        when(accessChecker.hasSkillEditPermission()).thenReturn(true);
        when(accessChecker.isSuperAdmin(any())).thenReturn(false);
        when(accessChecker.hasMcpConfigPermission()).thenReturn(false);
    }

    private ExtensionMarketService service() {
        ExtensionMarketService service = new ExtensionMarketService(sourceMapper, extensionMapper, installMapper,
            List.of(handler), refresher, accessChecker, changelogMapper);
        ReflectionTestUtils.setField(service, "appVersion", CONFIG_FALLBACK);
        return service;
    }

    private SysExtensionSource officialSource() {
        SysExtensionSource source = new SysExtensionSource();
        source.setId(10L);
        source.setSourceKey("official");
        source.setName("官方");
        source.setKind(SysExtensionSource.KIND_OFFICIAL);
        source.setBuiltin("1");
        return source;
    }

    private SysExtension ext(String extKey, String minAppVersion) {
        SysExtension ext = new SysExtension();
        ext.setId(100L);
        ext.setSourceId(10L);
        ext.setExtKey(extKey);
        ext.setKind(SysExtension.KIND_SKILL_PACK);
        ext.setName(extKey);
        ext.setVersion("1.0.0");
        ext.setMinAppVersion(minAppVersion);
        ext.setEnabled(SysExtension.ENABLED_YES);
        return ext;
    }

    @Test
    void 目录版本号取更新日志最新已发布版本_兼容判断同源() {
        when(changelogMapper.selectLatestPublishedVersion()).thenReturn(PUBLISHED_LATEST);
        when(sourceMapper.selectList(any())).thenReturn(List.of(officialSource()));
        when(extensionMapper.selectList(any())).thenReturn(List.of(
            ext("fits", "1.16.1"), ext("too-new", "1.16.2")));
        when(installMapper.selectList(any())).thenReturn(List.of());

        MarketCatalogVo vo = service().catalog(null, null, TENANT, USER);

        assertEquals(PUBLISHED_LATEST, vo.getAppVersion(), "目录 appVersion 应等于更新日志页最新已发布版本");
        assertTrue(vo.getItems().get(0).isCompatible(), "最低要求 1.16.1 与当前 v1.16.1 兼容");
        assertFalse(vo.getItems().get(1).isCompatible(), "最低要求 1.16.2 高于当前 v1.16.1 不兼容");
        assertTrue(vo.getItems().get(1).getIncompatibleReason().contains("当前 v1.16.1"));
    }

    @Test
    void 没有已发布更新日志时回退配置版本() {
        when(changelogMapper.selectLatestPublishedVersion()).thenReturn(null);
        when(sourceMapper.selectList(any())).thenReturn(List.of(officialSource()));
        when(extensionMapper.selectList(any())).thenReturn(List.of(ext("fits", "1.12.0")));
        when(installMapper.selectList(any())).thenReturn(List.of());

        MarketCatalogVo vo = service().catalog(null, null, TENANT, USER);

        assertEquals(CONFIG_FALLBACK, vo.getAppVersion());
        assertTrue(vo.getItems().get(0).isCompatible(), "回退到 1.12.0 时 1.12.0 仍兼容");
    }

    @Test
    void 查询更新日志失败时回退配置版本不抛异常() {
        when(changelogMapper.selectLatestPublishedVersion()).thenThrow(new RuntimeException("db down"));
        when(sourceMapper.selectList(any())).thenReturn(List.of(officialSource()));
        when(extensionMapper.selectList(any())).thenReturn(List.of(ext("booster", "1.13.0")));
        when(installMapper.selectList(any())).thenReturn(List.of());

        MarketCatalogVo vo = service().catalog(null, null, TENANT, USER);

        assertEquals(CONFIG_FALLBACK, vo.getAppVersion());
        assertFalse(vo.getItems().get(0).isCompatible(), "回退版本 1.12.0 装不了要求 1.13.0 的扩展");
    }

    @Test
    void 安装兼容判断也用更新日志最新版本() {
        when(changelogMapper.selectLatestPublishedVersion()).thenReturn(PUBLISHED_LATEST);
        SysExtension tooNew = ext("too-new", "1.16.2");
        when(extensionMapper.selectOne(any())).thenReturn(tooNew);
        when(sourceMapper.selectById(10L)).thenReturn(officialSource());

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service().install("too-new", TENANT, USER));

        assertTrue(ex.getMessage().contains("v1.16.1"), "人话原因按更新日志版本报当前版本：" + ex.getMessage());
        verify(handler, never()).install(any(), any(), any());
    }
}
