package com.smartdock.market;

import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionInstall;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.domain.vo.MarketCatalogVo;
import com.smartdock.market.domain.vo.MarketDetailVo;
import com.smartdock.market.domain.vo.MarketItemVo;
import com.smartdock.market.domain.vo.MarketSourceVo;
import com.smartdock.market.mapper.SysExtensionInstallMapper;
import com.smartdock.market.mapper.SysExtensionMapper;
import com.smartdock.market.mapper.SysExtensionSourceMapper;
import com.smartdock.market.service.ExtensionMarketService;
import com.smartdock.market.support.MarketAccessChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ExtensionCatalogAssemblerTest（平台转向 B6，Mockito mapper）：目录拼装与搜索口径。
 *
 * <p>钉住目录卡片的五种状态（未装 / 已装无更新 / 已装有更新 / 不兼容 / 无权限）、
 * 搜索命中与不命中、以及本线专属口径：市场表里没有业务模块，搜「画像」必然为空。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionCatalogAssemblerTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;

    private SysExtensionSourceMapper sourceMapper;
    private SysExtensionMapper extensionMapper;
    private SysExtensionInstallMapper installMapper;
    private MarketAccessChecker accessChecker;
    private ExtensionMarketService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void buildService() {
        sourceMapper = mock(SysExtensionSourceMapper.class);
        extensionMapper = mock(SysExtensionMapper.class);
        installMapper = mock(SysExtensionInstallMapper.class);
        accessChecker = mock(MarketAccessChecker.class);
        ObjectProvider<com.smartdock.market.domain.ExtensionCatalogRefresher> refresher = mock(ObjectProvider.class);
        when(refresher.getIfAvailable()).thenReturn(null);
        when(accessChecker.hasSkillEditPermission()).thenReturn(true);
        when(accessChecker.hasMcpConfigPermission()).thenReturn(false);
        when(accessChecker.isSuperAdmin(any())).thenReturn(false);
        service = new ExtensionMarketService(sourceMapper, extensionMapper, installMapper,
            List.of(), refresher, accessChecker);
        setAppVersion("1.12.0");
    }

    private void setAppVersion(String version) {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "appVersion", version);
    }

    private SysExtensionSource source(long id, String key, String name) {
        SysExtensionSource s = new SysExtensionSource();
        s.setId(id);
        s.setSourceKey(key);
        s.setName(name);
        s.setKind(SysExtensionSource.KIND_OFFICIAL);
        s.setBuiltin("1");
        return s;
    }

    private SysExtension ext(String extKey, String kind, String name, String version, String minApp, String tags) {
        SysExtension e = new SysExtension();
        e.setId(100L);
        e.setSourceId(10L);
        e.setExtKey(extKey);
        e.setKind(kind);
        e.setName(name);
        e.setSummary(name + "的摘要");
        e.setVersion(version);
        e.setMinAppVersion(minApp);
        e.setTags(tags);
        e.setEnabled(SysExtension.ENABLED_YES);
        return e;
    }

    private SysExtensionInstall install(String extKey, String version) {
        return install(extKey, version, SysExtensionInstall.ENABLED_YES);
    }

    private SysExtensionInstall install(String extKey, String version, String enabled) {
        SysExtensionInstall i = new SysExtensionInstall();
        i.setId(900L);
        i.setTenantId(TENANT);
        i.setExtKey(extKey);
        i.setKind(SysExtension.KIND_SKILL_PACK);
        i.setVersion(version);
        i.setEnabled(enabled);
        return i;
    }

    private void givenCatalog(List<SysExtension> extensions, List<SysExtensionSource> sources,
                              List<SysExtensionInstall> installs) {
        when(extensionMapper.selectList(any())).thenReturn(extensions);
        when(sourceMapper.selectList(any())).thenReturn(sources);
        when(sourceMapper.selectById(10L)).thenReturn(sources.isEmpty() ? null : sources.get(0));
        when(installMapper.selectList(any())).thenReturn(installs);
    }

    @Test
    void 未装条目_installed为假_有技能编辑权限即可装() {
        givenCatalog(List.of(ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.1.0", null, "会议")),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        MarketCatalogVo vo = service.catalog(null, null, TENANT, USER);
        assertEquals(1, vo.getItems().size());
        assertEquals("1.12.0", vo.getAppVersion());
        MarketItemVo item = vo.getItems().get(0);
        assertFalse(item.isInstalled());
        assertNull(item.getInstalledVersion());
        assertFalse(item.isUpdateAvailable());
        assertTrue(item.isCompatible());
        assertTrue(item.isCanInstall());
        assertNull(item.getPermissionHint());
        assertEquals("official", item.getSourceKey());
        assertEquals("SmartDock 官方", item.getSourceName());
    }

    @Test
    void 已装同版_无更新标记() {
        givenCatalog(List.of(ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.1.0", null, null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of(install("pack-a", "1.1.0")));
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertTrue(item.isInstalled());
        assertEquals("1.1.0", item.getInstalledVersion());
        assertFalse(item.isUpdateAvailable());
    }

    @Test
    void 已装停用_enabled为假_不再按字符串真值判断() {
        givenCatalog(List.of(ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.1.0", null, null)),
            List.of(source(10L, "official", "SmartDock 官方")),
            List.of(install("pack-a", "1.1.0", SysExtensionInstall.ENABLED_NO)));
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertEquals(Boolean.FALSE, item.getEnabled(), "安装行 enabled=1（停用）→ 布尔 false；字符串时 \"1\" 也是真值");
    }

    @Test
    void 未装_enabled为null() {
        givenCatalog(List.of(ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.1.0", null, null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertNull(item.getEnabled(), "未装时启停态为空，前端不能当成已启用");
    }

    @Test
    void 已装旧版_有更新标记() {
        givenCatalog(List.of(ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.2.0", null, null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of(install("pack-a", "1.0.0")));
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertTrue(item.isUpdateAvailable(), "1.0.0 < 1.2.0 应标记有更新");
    }

    @Test
    void 不兼容_标记并给人话原因含两侧版本号() {
        givenCatalog(List.of(ext("pack-future", SysExtension.KIND_THEME, "未来主题", "1.0.0", "1.99.0", null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertFalse(item.isCompatible());
        assertTrue(item.getIncompatibleReason().contains("1.99.0") && item.getIncompatibleReason().contains("1.12.0"),
            "原因要说清需要什么/当前是什么：" + item.getIncompatibleReason());
        assertFalse(item.isCanInstall());
    }

    @Test
    void 可管理信号_只看写权限_不看兼容性() {
        when(accessChecker.hasSkillEditPermission()).thenReturn(false);
        givenCatalog(List.of(ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.0.0", null, null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        MarketItemVo noPermission = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertFalse(noPermission.isCanInstall(), "没权限不能装");
        assertFalse(noPermission.isCanManage(), "没权限也不能管已装项");

        when(accessChecker.hasSkillEditPermission()).thenReturn(true);
        givenCatalog(List.of(ext("pack-future", SysExtension.KIND_THEME, "未来主题", "1.0.0", "1.99.0", null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        MarketItemVo incompatible = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertFalse(incompatible.isCanInstall(), "不兼容不能装");
        assertTrue(incompatible.isCanManage(), "已装项即使不兼容也要能卸载/管理");
    }

    @Test
    void 连接器_非超管无权限_canInstall为假并给提示() {
        SysExtension connector = ext("conn-a", SysExtension.KIND_CONNECTOR, "文档检索连接器", "1.0.0", null, null);
        when(accessChecker.hasMcpConfigPermission()).thenReturn(false);
        when(accessChecker.isSuperAdmin(any())).thenReturn(false);
        givenCatalog(List.of(connector), List.of(source(10L, "official", "SmartDock 官方")), List.of());
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertFalse(item.isCanInstall());
        assertEquals("连接器由平台管理员安装", item.getPermissionHint());
    }

    @Test
    void 搜索命中名称与标签_不命中为空() {
        givenCatalog(List.of(
                ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.0.0", null, "会议,纪要"),
                ext("pack-b", SysExtension.KIND_THEME, "冷灰主题", "1.0.0", null, "主题,外观")),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        assertEquals(1, service.catalog("会议", null, TENANT, USER).getItems().size(), "按名称命中");
        assertEquals(1, service.catalog("外观", null, TENANT, USER).getItems().size(), "按标签命中");
        assertTrue(service.catalog("ZZZ-不存在", null, TENANT, USER).getItems().isEmpty(), "不命中 = 空列表");
    }

    @Test
    void 搜画像_必然为空_业务模块不在市场() {
        givenCatalog(List.of(
                ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.0.0", null, "会议"),
                ext("pack-b", SysExtension.KIND_THEME, "冷灰主题", "1.0.0", null, "主题")),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        assertTrue(service.catalog("画像", null, TENANT, USER).getItems().isEmpty(),
            "市场只卖扩展；搜业务模块名必然为空");
    }

    @Test
    void kind过滤_只留指定类别() {
        givenCatalog(List.of(
                ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.0.0", null, null),
                ext("pack-b", SysExtension.KIND_THEME, "冷灰主题", "1.0.0", null, null)),
            List.of(source(10L, "official", "SmartDock 官方")), List.of());
        List<MarketItemVo> themes = service.catalog(null, SysExtension.KIND_THEME, TENANT, USER).getItems();
        assertEquals(1, themes.size());
        assertEquals(SysExtension.KIND_THEME, themes.get(0).getKind());
    }

    @Test
    void 来源已删_仍渲染已装条目并标sourceMissing() {
        SysExtension orphan = ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.1.0", null, null);
        givenCatalog(List.of(orphan), List.of(), List.of(install("pack-a", "1.0.0")));
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertEquals(Boolean.TRUE, item.getSourceMissing());
        assertTrue(item.isInstalled());
        assertFalse(item.isUpdateAvailable(), "来源已删不能更新");
    }

    @Test
    void 来源已删且未装_不能安装并提示来源已删除() {
        SysExtension orphan = ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.1.0", null, null);
        givenCatalog(List.of(orphan), List.of(), List.of());
        MarketItemVo item = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertFalse(item.isCanInstall(), "来源没了就没有可装的清单，别等点了安装才报错");
        assertEquals("来源已删除，不能再安装", item.getPermissionHint());
    }

    @Test
    void 目录条目整体不在_按安装行兜底渲染ghost() {
        givenCatalog(List.of(), List.of(), List.of(install("pack-lost", "1.0.0")));
        MarketItemVo ghost = service.catalog(null, null, TENANT, USER).getItems().get(0);
        assertTrue(ghost.isInstalled());
        assertEquals(Boolean.TRUE, ghost.getSourceMissing());
        assertFalse(ghost.isCanInstall());
        assertTrue(ghost.getPermissionHint() != null);
        assertTrue(ghost.getName().contains("pack-lost"), "兜底渲染拿不到名字，用 extKey 顶上");
    }

    @Test
    void 来源清单_逐条转vo() {
        when(sourceMapper.selectList(any())).thenReturn(List.of(
            source(10L, "official", "SmartDock 官方"),
            source(11L, "custom-abc", "公司内部源")));
        when(sourceMapper.selectById(Mockito.anyLong())).thenReturn(null);
        when(extensionMapper.selectList(any())).thenReturn(List.of());
        var sources = service.sources();
        assertEquals(2, sources.size());
        assertEquals("official", sources.get(0).getSourceKey());
        assertEquals(Boolean.TRUE, sources.get(0).getBuiltin());
        assertEquals("custom-abc", sources.get(1).getSourceKey());
    }

    @Test
    void 来源VO带条目数与更新时间_官方为真_自定义为假() {
        SysExtensionSource official = source(10L, "official", "SmartDock 官方");
        official.setUpdateTime(new Date(1_700_000_000_000L));
        SysExtensionSource custom = source(11L, "custom-abc", "公司内部源");
        custom.setKind(SysExtensionSource.KIND_CUSTOM);
        custom.setBuiltin("0");
        custom.setUpdateTime(new Date(1_700_000_001_000L));

        SysExtension available = ext("pack-a", SysExtension.KIND_SKILL_PACK, "会议纪要包", "1.0.0", null, null);
        SysExtension withdrawn = ext("pack-old", SysExtension.KIND_SKILL_PACK, "旧包", "1.0.0", null, null);
        withdrawn.setEnabled(SysExtension.ENABLED_NO);
        SysExtension customExt = ext("theme-x", SysExtension.KIND_THEME, "冷灰主题", "1.0.0", null, null);
        customExt.setSourceId(11L);

        when(sourceMapper.selectList(any())).thenReturn(List.of(official, custom));
        when(sourceMapper.selectById(10L)).thenReturn(official);
        when(sourceMapper.selectById(11L)).thenReturn(custom);
        when(extensionMapper.selectList(any()))
            .thenReturn(List.of(available, customExt), List.of(available, withdrawn, customExt));
        when(installMapper.selectList(any())).thenReturn(List.of());

        MarketCatalogVo catalog = service.catalog(null, null, TENANT, USER);
        MarketSourceVo officialVo = catalog.getSources().get(0);
        assertEquals(Boolean.TRUE, officialVo.getBuiltin(), "官方源 builtin 为真");
        assertEquals(2, officialVo.getExtensionCount(), "条目数含已下架");
        assertEquals(official.getUpdateTime(), officialVo.getUpdatedAt());
        assertEquals(2, catalog.getItems().size(), "目录条目只列上架的");

        MarketSourceVo customVo = catalog.getSources().get(1);
        assertEquals(Boolean.FALSE, customVo.getBuiltin(), "自定义源 builtin 为假");
        assertEquals(1, customVo.getExtensionCount());

        List<MarketSourceVo> sources = service.sources();
        assertEquals(2, sources.get(0).getExtensionCount(), "来源清单出口也要填条目数");
        assertEquals(custom.getUpdateTime(), sources.get(1).getUpdatedAt());
    }

    @Test
    void 详情载荷摘要_连接器地址只给协议与主机() {
        SysExtension connector = ext("connector-docs-search", SysExtension.KIND_CONNECTOR,
            "文档检索连接器", "1.0.0", null, null);
        connector.setPayload("""
            {"serverName":"docs_search_demo","transportType":"STREAMABLE_HTTP",
            "url":"https://mcp.example.com/mcp","readOnly":true}""");
        when(extensionMapper.selectOne(any())).thenReturn(connector);
        when(sourceMapper.selectById(10L)).thenReturn(source(10L, "official", "SmartDock 官方"));
        when(installMapper.selectList(any())).thenReturn(List.of());

        MarketDetailVo detail = service.detail("connector-docs-search", TENANT, USER);

        assertEquals("https://mcp.example.com", detail.getPayloadSummary().getUrl(),
            "详情只给主机，不给带路径的完整地址");
    }
}
