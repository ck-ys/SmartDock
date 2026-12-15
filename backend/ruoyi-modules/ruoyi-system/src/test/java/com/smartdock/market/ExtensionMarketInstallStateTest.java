package com.smartdock.market;

import com.smartdock.market.domain.ExtensionCatalogRefresher;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionInstall;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.domain.vo.MarketCatalogVo;
import com.smartdock.market.domain.vo.MarketItemVo;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ExtensionMarketInstallStateTest（平台转向 B6，2026-12-14）：安装态 enabled 的落库语义与
 * 目录契约字段的布尔口径。
 *
 * <p>这张表最容易写反：{@code sys_extension_install.enabled} 对齐 RuoYi 的 0=启用 / 1=停用，
 * 而前端契约里的 {@code enabled} 是 true=启用 / false=停用。本类钉四件事：</p>
 * <ol>
 *   <li>技能包装完（处理器 enabledOnInstall=true）→ 安装行落 {@code "0"}；</li>
 *   <li>连接器装完、平台服务行是停用态（处理器 enabledOnInstall=false）→ 安装行落 {@code "1"}；</li>
 *   <li>停用 → {@code "1"}，再启用 → 回到 {@code "0"}（同一行往返，不是只测一个方向）；</li>
 *   <li>目录 VO 把 {@code "0"/"1"} 翻译成 true/false，未装为 null。</li>
 * </ol>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketInstallStateTest {

    private static final String TENANT = "000000";
    private static final long USER = 7L;

    private SysExtensionSourceMapper sourceMapper;
    private SysExtensionMapper extensionMapper;
    private SysExtensionInstallMapper installMapper;
    private MarketAccessChecker accessChecker;
    private ObjectProvider<ExtensionCatalogRefresher> refresher;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void buildMocks() {
        sourceMapper = mock(SysExtensionSourceMapper.class);
        extensionMapper = mock(SysExtensionMapper.class);
        installMapper = mock(SysExtensionInstallMapper.class);
        accessChecker = mock(MarketAccessChecker.class);
        refresher = mock(ObjectProvider.class);
        when(refresher.getIfAvailable()).thenReturn(null);
        when(accessChecker.hasSkillEditPermission()).thenReturn(true);
        when(accessChecker.isSuperAdmin(any())).thenReturn(true);
        when(accessChecker.hasMcpConfigPermission()).thenReturn(true);
        when(installMapper.updateById(any(SysExtensionInstall.class))).thenReturn(1);
    }

    private ExtensionMarketService service(ExtensionKindHandler... handlers) {
        return new ExtensionMarketService(sourceMapper, extensionMapper, installMapper,
            List.of(handlers), refresher, accessChecker);
    }

    private static SysExtension extension(String extKey, String kind) {
        SysExtension ext = new SysExtension();
        ext.setId(100L);
        ext.setSourceId(5L);
        ext.setExtKey(extKey);
        ext.setKind(kind);
        ext.setName(extKey);
        ext.setVersion("1.0.0");
        ext.setEnabled(SysExtension.ENABLED_YES);
        return ext;
    }

    private static SysExtensionSource source() {
        SysExtensionSource source = new SysExtensionSource();
        source.setId(5L);
        source.setSourceKey("official");
        source.setName("官方");
        return source;
    }

    /** 记录最后一次启停动作的假处理器；enabledOnInstall 按构造参数返回（模拟连接器以服务行为准）。 */
    private static final class RecordingHandler implements ExtensionKindHandler {

        private final String kind;
        private final boolean enabledOnInstall;
        private final String ref;
        private Boolean lastEnabled;
        private int installCalls;

        private RecordingHandler(String kind, boolean enabledOnInstall, String ref) {
            this.kind = kind;
            this.enabledOnInstall = enabledOnInstall;
            this.ref = ref;
        }

        @Override
        public String kind() {
            return kind;
        }

        @Override
        public String install(SysExtension ext, String tenantId, Long userId) {
            installCalls++;
            return ref;
        }

        @Override
        public boolean enabledOnInstall(String refId) {
            return enabledOnInstall;
        }

        @Override
        public void setEnabled(SysExtension ext, String tenantId, boolean enabled) {
            lastEnabled = enabled;
        }

        @Override
        public void uninstall(SysExtension ext, String tenantId) {
        }
    }

    @Test
    void 装完技能包_安装行enabled落0() {
        RecordingHandler handler = new RecordingHandler(SysExtension.KIND_SKILL_PACK, true, null);
        SysExtension ext = extension("pack-demo", SysExtension.KIND_SKILL_PACK);
        when(extensionMapper.selectOne(any())).thenReturn(ext);
        when(sourceMapper.selectById(5L)).thenReturn(source());
        when(installMapper.selectOne(any())).thenReturn(null);

        String message = service(handler).install("pack-demo", TENANT, USER);

        ArgumentCaptor<SysExtensionInstall> row = ArgumentCaptor.forClass(SysExtensionInstall.class);
        verify(installMapper).upsert(row.capture());
        assertEquals(SysExtensionInstall.ENABLED_YES, row.getValue().getEnabled(),
            "装完即启用：安装行必须落 0（不是 1）");
        assertEquals("0", row.getValue().getEnabled(), "安装表口径与 RuoYi 一致：0=启用");
        assertEquals(TENANT, row.getValue().getTenantId());
        assertEquals("pack-demo", row.getValue().getExtKey());
        assertEquals("已安装并生效", message);
        assertEquals(1, handler.installCalls);
    }

    @Test
    void 装完连接器_平台服务行停用_安装行enabled落1() {
        RecordingHandler handler = new RecordingHandler(SysExtension.KIND_CONNECTOR, false, "99");
        SysExtension ext = extension("conn-demo", SysExtension.KIND_CONNECTOR);
        when(extensionMapper.selectOne(any())).thenReturn(ext);
        when(sourceMapper.selectById(5L)).thenReturn(source());
        when(installMapper.selectOne(any())).thenReturn(null);

        String message = service(handler).install("conn-demo", TENANT, USER);

        ArgumentCaptor<SysExtensionInstall> row = ArgumentCaptor.forClass(SysExtensionInstall.class);
        verify(installMapper).upsert(row.capture());
        assertEquals(SysExtensionInstall.ENABLED_NO, row.getValue().getEnabled(),
            "连接器以平台服务行的启停为准：服务行停用时安装行必须落 1");
        assertEquals("1", row.getValue().getEnabled(), "安装表口径与 RuoYi 一致：1=停用");
        assertEquals(99L, row.getValue().getRefId(), "连接器安装行要记住 mcp_server 行 id");
        assertTrue(message.contains("停用"), "人话要说清当前是停用状态：" + message);
    }

    @Test
    void 停用把安装行翻到1_再启用回到0() {
        RecordingHandler handler = new RecordingHandler(SysExtension.KIND_SKILL_PACK, true, null);
        SysExtension ext = extension("pack-demo", SysExtension.KIND_SKILL_PACK);
        SysExtensionInstall installed = new SysExtensionInstall();
        installed.setId(200L);
        installed.setTenantId(TENANT);
        installed.setExtKey("pack-demo");
        installed.setKind(SysExtension.KIND_SKILL_PACK);
        installed.setVersion("1.0.0");
        installed.setEnabled(SysExtensionInstall.ENABLED_YES);
        when(installMapper.selectOne(any())).thenReturn(installed);
        when(extensionMapper.selectOne(any())).thenReturn(ext);

        ExtensionMarketService service = service(handler);
        assertEquals("已停用", service.toggle("pack-demo", false, TENANT, USER));
        assertEquals("1", installed.getEnabled(), "停用后安装行必须是 1");
        assertEquals(Boolean.FALSE, handler.lastEnabled, "处理器要收到 false（真正停掉副作用）");
        verify(installMapper).updateById(installed);

        assertEquals("已启用", service.toggle("pack-demo", true, TENANT, USER));
        assertEquals("0", installed.getEnabled(), "重新启用后安装行必须回到 0");
        assertEquals(Boolean.TRUE, handler.lastEnabled, "处理器要收到 true（恢复副作用）");
    }

    @Test
    void 目录契约_enabled是布尔_未装为null() {
        SysExtension enabledExt = extension("pack-enabled", SysExtension.KIND_SKILL_PACK);
        SysExtension disabledExt = extension("pack-disabled", SysExtension.KIND_SKILL_PACK);
        SysExtension uninstalledExt = extension("pack-uninstalled", SysExtension.KIND_SKILL_PACK);
        List<SysExtension> extensions = List.of(enabledExt, disabledExt, uninstalledExt);

        SysExtensionInstall enabledRow = new SysExtensionInstall();
        enabledRow.setExtKey("pack-enabled");
        enabledRow.setEnabled(SysExtensionInstall.ENABLED_YES);
        enabledRow.setVersion("1.0.0");
        SysExtensionInstall disabledRow = new SysExtensionInstall();
        disabledRow.setExtKey("pack-disabled");
        disabledRow.setEnabled(SysExtensionInstall.ENABLED_NO);
        disabledRow.setVersion("1.0.0");

        // catalog 对目录取两次（可用条目 + 来源计数），一次带 wrapper 一次不带
        when(extensionMapper.selectList(any())).thenReturn(extensions);
        when(extensionMapper.selectList(null)).thenReturn(extensions);
        when(sourceMapper.selectList(null)).thenReturn(List.of());
        when(installMapper.selectList(any())).thenReturn(List.of(enabledRow, disabledRow));

        MarketCatalogVo catalog = service().catalog(null, null, TENANT, USER);

        MarketItemVo enabledItem = item(catalog, "pack-enabled");
        MarketItemVo disabledItem = item(catalog, "pack-disabled");
        MarketItemVo uninstalledItem = item(catalog, "pack-uninstalled");

        assertEquals(Boolean.TRUE, enabledItem.getEnabled(), "安装行 0 → 契约 enabled=true");
        assertTrue(enabledItem.isInstalled());
        assertEquals(Boolean.FALSE, disabledItem.getEnabled(), "安装行 1 → 契约 enabled=false");
        assertTrue(disabledItem.isInstalled());
        assertNull(uninstalledItem.getEnabled(), "未装必须给 null，不能冒充 false（停用）");
        assertFalse(uninstalledItem.isInstalled());
    }

    private static MarketItemVo item(MarketCatalogVo catalog, String extKey) {
        return catalog.getItems().stream()
            .filter(i -> extKey.equals(i.getExtKey()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("目录里没有 " + extKey));
    }
}
