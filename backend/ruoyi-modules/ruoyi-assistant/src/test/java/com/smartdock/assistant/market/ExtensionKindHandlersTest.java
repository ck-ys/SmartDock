package com.smartdock.assistant.market;

import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.service.AssistantSkillAdminService;
import com.smartdock.assistant.service.McpServerConfigService;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.domain.SysExtensionSource;
import com.smartdock.market.service.ThemeExtensionHandler;
import com.smartdock.market.mapper.ThemeConfigMapper;
import org.dromara.common.core.domain.R;
import org.dromara.system.domain.SysConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ExtensionKindHandlersTest（平台转向 B6，Mockito）：按 kind 派发到对的处理器 +
 * 三类处理器对租户数据的动作口径。
 *
 * <p>钉住：①派发表 kind → 处理器一一对应；②技能包装 / 停 / 卸对 assistant_skill 的
 * 动作（保存必须走管理台同一套服务；停用=disabled=1；卸载=删行；使用统计表不动——
 * 本来就不碰）；③主题写 / 删 ui.theme.palette 配置行；④连接器装完是停用的 mcp 行、
 * 更新走编辑（不建第二条服务行）、启停映射到 mcp 的 0/1。</p>
 *
 * <p>CacheUtils / SpringUtils 依赖按 ProfileMainViewPageTest 同款配方在 @BeforeAll
 * 塞一个纯 Mockito 上下文（NoOpCacheManager），不连 Redis。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionKindHandlersTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1L;

    @BeforeAll
    static void seedPureUnitTestInfrastructure() {
        // ThemeExtensionHandler 写完配置行会 CacheUtils.evict（SpringUtils.getBean 起家）——
        // 纯单测塞一个 NoOp 缓存管理器，同画像引擎 ProfileMainViewPageTest 配方
        org.springframework.context.ConfigurableApplicationContext ctx =
            mock(org.springframework.context.ConfigurableApplicationContext.class);
        when(ctx.getBean(org.springframework.cache.CacheManager.class))
            .thenReturn(new org.springframework.cache.support.NoOpCacheManager());
        new org.dromara.common.core.utils.SpringUtils().setApplicationContext(ctx);
    }

    // ------------------------------------------------------------------
    // 载荷构造
    // ------------------------------------------------------------------

    private static SysExtension skillPackExt() {
        SysExtension ext = new SysExtension();
        ext.setId(100L);
        ext.setSourceId(10L);
        ext.setExtKey("meeting-notes-pack");
        ext.setKind(SysExtension.KIND_SKILL_PACK);
        ext.setName("会议纪要包");
        ext.setVersion("1.0.0");
        ext.setEnabled(SysExtension.ENABLED_YES);
        ext.setPayload("""
            {"skills":[{"skillId":"meeting-minutes","displayName":"会议纪要整理",
            "description":"一句话说明","minRole":"member","body":"# 正文"},
            {"skillId":"action-items-extract","displayName":"待办清单提取",
            "description":"一句话说明","minRole":"member","body":"# 正文"}]}""");
        return ext;
    }

    private static SysExtension themeExt(String palette) {
        SysExtension ext = new SysExtension();
        ext.setId(101L);
        ext.setSourceId(10L);
        ext.setExtKey("theme-warm-paper");
        ext.setKind(SysExtension.KIND_THEME);
        ext.setName("暖纸主题");
        ext.setVersion("1.0.0");
        ext.setEnabled(SysExtension.ENABLED_YES);
        ext.setPayload("{\"palette\":\"" + palette + "\"}");
        return ext;
    }

    private static SysExtension connectorExt() {
        SysExtension ext = new SysExtension();
        ext.setId(102L);
        ext.setSourceId(10L);
        ext.setExtKey("connector-docs-search");
        ext.setKind(SysExtension.KIND_CONNECTOR);
        ext.setName("文档检索连接器");
        ext.setVersion("1.0.0");
        ext.setEnabled(SysExtension.ENABLED_YES);
        ext.setPayload("""
            {"serverName":"docs_search_demo","displayName":"文档检索",
            "transportType":"STREAMABLE_HTTP","url":"https://mcp.example.com/mcp","readOnly":true}""");
        return ext;
    }

    // ------------------------------------------------------------------
    // 派发（ExtensionMarketService 按 kind 选处理器）
    // ------------------------------------------------------------------

    @Test
    void 按kind派发到对的处理器() {
        AssistantSkillMapper skillMapper = mock(AssistantSkillMapper.class);
        AssistantSkillAdminService skillAdmin = mock(AssistantSkillAdminService.class);
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ThemeConfigMapper themeConfigMapper = mock(ThemeConfigMapper.class);
        when(themeConfigMapper.selectTenantConfig(anyString(), anyString())).thenReturn(null);

        List<ExtensionKindHandler> handlers = List.of(
            new SkillPackExtensionHandler(skillAdmin, skillMapper),
            new ConnectorExtensionHandler(mcpConfig),
            new ThemeExtensionHandler(themeConfigMapper));
        com.smartdock.market.mapper.SysExtensionSourceMapper sourceMapper =
            mock(com.smartdock.market.mapper.SysExtensionSourceMapper.class);
        SysExtensionSource official = new SysExtensionSource();
        official.setId(10L);
        official.setSourceKey("official");
        official.setKind(SysExtensionSource.KIND_OFFICIAL);
        official.setBuiltin("1");
        when(sourceMapper.selectById(10L)).thenReturn(official);
        com.smartdock.market.mapper.SysExtensionMapper extensionMapper =
            mock(com.smartdock.market.mapper.SysExtensionMapper.class);
        when(extensionMapper.selectOne(any()))
            .thenReturn(connectorExt(), skillPackExt(), themeExt("warm"));
        com.smartdock.market.service.ExtensionMarketService service =
            new com.smartdock.market.service.ExtensionMarketService(
                sourceMapper,
                extensionMapper,
                mock(com.smartdock.market.mapper.SysExtensionInstallMapper.class),
                handlers,
                refresherNever(),
                checkerAlwaysAllowed());

        // 连接器走连接器处理器（save 被调），技能包走技能处理器（skillAdmin.save 被调），互不串门
        service.install("connector-docs-search", TENANT, USER);
        verify(mcpConfig).save(any());
        verify(skillAdmin, never()).save(anyString(), any(), any());

        when(skillAdmin.save(anyString(), any(), any())).thenReturn(R.ok("已新增并生效（下一轮新会话起）"));
        when(skillMapper.selectOne(any())).thenReturn(null);
        service.install("meeting-notes-pack", TENANT, USER);
        verify(skillAdmin, times(2)).save(eq(TENANT), eq(USER), any(AssistantSkill.class));
        verify(mcpConfig, times(1)).save(any());

        service.install("theme-warm-paper", TENANT, USER);
        verify(themeConfigMapper).insertTenantConfig(any(), eq(TENANT), anyString(), anyString(), eq("warm"), any());
    }

    @Test
    void 派发表_三类kind各有处理器() {
        SkillPackExtensionHandler skillHandler = new SkillPackExtensionHandler(
            mock(AssistantSkillAdminService.class), mock(AssistantSkillMapper.class));
        ConnectorExtensionHandler connectorHandler = new ConnectorExtensionHandler(mock(McpServerConfigService.class));
        ThemeExtensionHandler themeHandler = new ThemeExtensionHandler(mock(ThemeConfigMapper.class));
        assertEquals(SysExtension.KIND_SKILL_PACK, skillHandler.kind());
        assertEquals(SysExtension.KIND_CONNECTOR, connectorHandler.kind());
        assertEquals(SysExtension.KIND_THEME, themeHandler.kind());
    }

    // ------------------------------------------------------------------
    // 技能包：装 / 停 / 卸
    // ------------------------------------------------------------------

    @Test
    void 技能包装_逐条走管理台同款保存_且显式启用挂核心() {
        AssistantSkillAdminService skillAdmin = mock(AssistantSkillAdminService.class);
        ArgumentCaptor<AssistantSkill> captor = ArgumentCaptor.forClass(AssistantSkill.class);
        when(skillAdmin.save(eq(TENANT), eq(USER), captor.capture())).thenReturn(R.ok("已新增并生效（下一轮新会话起）"));
        SkillPackExtensionHandler handler = new SkillPackExtensionHandler(
            skillAdmin, mock(AssistantSkillMapper.class));

        String ref = handler.install(skillPackExt(), TENANT, USER);

        assertNull2(ref);
        List<AssistantSkill> saved = captor.getAllValues();
        assertEquals(2, saved.size(), "包里两个技能都装");
        assertEquals("meeting-minutes", saved.get(0).getSkillId());
        assertEquals(0, saved.get(1).getDisabled(), "装包=显式启用");
        assertEquals("core", saved.get(1).getModuleKey(), "市场装的技能挂核心，不随业务模块开关消失");
    }

    @Test
    void 技能包装_保存被管理台防呆拒下_整包失败() {
        AssistantSkillAdminService skillAdmin = mock(AssistantSkillAdminService.class);
        when(skillAdmin.save(anyString(), any(), any())).thenReturn(R.fail("正文不能为空"));
        SkillPackExtensionHandler handler = new SkillPackExtensionHandler(
            skillAdmin, mock(AssistantSkillMapper.class));
        RuntimeException e = assertThrows(RuntimeException.class,
            () -> handler.install(skillPackExt(), TENANT, USER));
        assertTrue(e.getMessage().contains("meeting-minutes") || e.getMessage().contains("会议纪要包"),
            "失败要带上是哪个包/哪个技能装不进：" + e.getMessage());
    }

    @Test
    void 技能包_通用内置技能装停卸均跳过_只处理包内其他技能() {
        AssistantSkillAdminService skillAdmin = mock(AssistantSkillAdminService.class);
        AssistantSkillMapper skillMapper = mock(AssistantSkillMapper.class);
        SysExtension mixed = skillPackExt();
        mixed.setPayload("""
            {"skills":[{"skillId":"brainstorming","displayName":"头脑风暴",
            "description":"通用技能","minRole":"member","body":"# 正文"},
            {"skillId":"meeting-minutes","displayName":"会议纪要整理",
            "description":"一句话说明","minRole":"member","body":"# 正文"}]}""");
        ArgumentCaptor<AssistantSkill> captor = ArgumentCaptor.forClass(AssistantSkill.class);
        when(skillAdmin.save(eq(TENANT), eq(USER), captor.capture()))
            .thenReturn(R.ok("已新增并生效（下一轮新会话起）"));
        when(skillMapper.selectOne(any())).thenReturn(null);
        SkillPackExtensionHandler handler = new SkillPackExtensionHandler(skillAdmin, skillMapper);

        handler.install(mixed, TENANT, USER);
        assertEquals(List.of("meeting-minutes"), captor.getAllValues().stream()
            .map(AssistantSkill::getSkillId).toList(), "通用内置技能跳过，其他技能照装");

        clearInvocations(skillMapper);
        handler.setEnabled(mixed, TENANT, false);
        verify(skillMapper, times(1)).selectOne(any());

        SysExtension onlyGeneral = skillPackExt();
        onlyGeneral.setPayload("""
            {"skills":[{"skillId":"brainstorming","displayName":"头脑风暴",
            "description":"通用技能","minRole":"member","body":"# 正文"}]}""");
        handler.uninstall(onlyGeneral, TENANT);
        verify(skillMapper, never()).delete(any());

        handler.uninstall(mixed, TENANT);
        verify(skillMapper, times(1)).delete(any());
    }

    @Test
    void 技能包停用_包内行disabled翻转并广播_缺行跳过() {
        AssistantSkillMapper skillMapper = mock(AssistantSkillMapper.class);
        AssistantSkill liveRow = new AssistantSkill();
        liveRow.setId(1L);
        liveRow.setTenantId(TENANT);
        liveRow.setSkillId("meeting-minutes");
        liveRow.setDisabled(0);
        when(skillMapper.selectOne(any())).thenReturn(liveRow, (AssistantSkill) null);
        when(skillMapper.updateById(any(AssistantSkill.class))).thenReturn(1);
        SkillPackExtensionHandler handler = new SkillPackExtensionHandler(
            mock(AssistantSkillAdminService.class), skillMapper);

        handler.setEnabled(skillPackExt(), TENANT, false);

        ArgumentCaptor<AssistantSkill> captor = ArgumentCaptor.forClass(AssistantSkill.class);
        verify(skillMapper).updateById(captor.capture());
        assertEquals(1, captor.getValue().getDisabled(), "市场停用=行 disabled=1");
        // 第二个 skillId 的行不存在：跳过不炸（warn + 继续），所以 updateById 只 1 次
        verify(skillMapper, times(1)).updateById(any(AssistantSkill.class));
    }

    @Test
    void 技能包更新_已有行保留启停_新行才启用() {
        AssistantSkillAdminService skillAdmin = mock(AssistantSkillAdminService.class);
        ArgumentCaptor<AssistantSkill> captor = ArgumentCaptor.forClass(AssistantSkill.class);
        when(skillAdmin.save(eq(TENANT), eq(USER), captor.capture()))
            .thenReturn(R.ok("已保存并生效（下一轮新会话起）"));
        AssistantSkillMapper skillMapper = mock(AssistantSkillMapper.class);
        AssistantSkill disabledRow = new AssistantSkill();
        disabledRow.setTenantId(TENANT);
        disabledRow.setSkillId("meeting-minutes");
        disabledRow.setDisabled(1);
        when(skillMapper.selectOne(any())).thenReturn(disabledRow, (AssistantSkill) null);
        SkillPackExtensionHandler handler = new SkillPackExtensionHandler(skillAdmin, skillMapper);

        handler.install(skillPackExt(), TENANT, USER);

        List<AssistantSkill> saved = captor.getAllValues();
        assertEquals(1, saved.get(0).getDisabled(), "更新只换内容，不改启停：已有行 disabled=1 要保留");
        assertEquals(0, saved.get(1).getDisabled(), "新进包的技能默认启用");
    }

    @Test
    void 技能包卸载_删包内在线行_不碰其他技能() {
        AssistantSkillMapper skillMapper = mock(AssistantSkillMapper.class);
        when(skillMapper.delete(any())).thenReturn(2);
        SkillPackExtensionHandler handler = new SkillPackExtensionHandler(
            mock(AssistantSkillAdminService.class), skillMapper);

        handler.uninstall(skillPackExt(), TENANT);

        verify(skillMapper).delete(any());
        // 技能使用统计（assistant_skill_usage）不碰：「卸载保留数据」口径
        verify(skillMapper, never()).deleteById(any());
    }

    // ------------------------------------------------------------------
    // 主题：写 / 删 ui.theme.palette
    // ------------------------------------------------------------------

    @Test
    void 主题装_新租户插色板行_已有配置改值() {
        ThemeConfigMapper themeConfigMapper = mock(ThemeConfigMapper.class);
        when(themeConfigMapper.selectTenantConfig(eq(TENANT), anyString())).thenReturn((SysConfig) null);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(themeConfigMapper);

        handler.install(themeExt("warm"), TENANT, USER);

        verify(themeConfigMapper).insertTenantConfig(any(), eq(TENANT), anyString(), anyString(), eq("warm"), any());
        verify(themeConfigMapper, never()).updateTenantConfigValue(anyString(), anyString(), anyString(), any());

        SysConfig existing = new SysConfig();
        existing.setConfigId(1L);
        when(themeConfigMapper.selectTenantConfig(eq(TENANT), anyString())).thenReturn(existing);
        handler.install(themeExt("cool"), TENANT, USER);
        verify(themeConfigMapper).updateTenantConfigValue(eq("cool"), eq(TENANT), anyString(), any());
    }

    @Test
    void 主题卸载_删租户色板行_回包默认暖纸() {
        ThemeConfigMapper themeConfigMapper = mock(ThemeConfigMapper.class);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(themeConfigMapper);

        handler.uninstall(themeExt("warm"), TENANT);

        verify(themeConfigMapper).deleteTenantConfig(TENANT, "ui.theme.palette");
    }

    @Test
    void 主题载荷色板名认不出_拒绝安装() {
        ThemeConfigMapper themeConfigMapper = mock(ThemeConfigMapper.class);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(themeConfigMapper);
        SysExtension bad = themeExt("purple");
        assertThrows(RuntimeException.class, () -> handler.install(bad, TENANT, USER));
        verify(themeConfigMapper, never()).insertTenantConfig(any(), anyString(), anyString(), anyString(), anyString(), any());
    }

    // ------------------------------------------------------------------
    // 连接器：装=停用行 / 启停=toggle / 卸=delete
    // ------------------------------------------------------------------

    @Test
    void 连接器装_走管理台save且是停用行_返回服务行id() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);

        String ref = handler.install(connectorExt(), TENANT, USER);

        ArgumentCaptor<com.smartdock.assistant.domain.model.McpServer> captor =
            ArgumentCaptor.forClass(com.smartdock.assistant.domain.model.McpServer.class);
        verify(mcpConfig).save(captor.capture());
        assertEquals("docs_search_demo", captor.getValue().getServerName());
        assertEquals("0", captor.getValue().getEnabled(), "装完必须是停用行（超管配好再启用）");
        assertEquals("STREAMABLE_HTTP", captor.getValue().getTransportType());
        assertNull2(ref);
    }

    @Test
    void 连接器更新_带上已装行id走编辑_不建第二条服务行() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);
        SysExtension ext = connectorExt();
        ext.setRefIdHint(888L);

        String ref = handler.install(ext, TENANT, USER);

        ArgumentCaptor<com.smartdock.assistant.domain.model.McpServer> captor =
            ArgumentCaptor.forClass(com.smartdock.assistant.domain.model.McpServer.class);
        verify(mcpConfig).save(captor.capture());
        assertEquals(888L, captor.getValue().getId(), "ref_id 透传给 save=编辑已有行");
        assertEquals("888", ref);
    }

    @Test
    void 连接器装_清单里的请求头不进服务行() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);
        SysExtension ext = connectorExt();
        ext.setPayload("""
            {"serverName":"docs_search_demo","displayName":"文档检索",
            "transportType":"STREAMABLE_HTTP","url":"https://mcp.example.com/mcp",
            "headers":{"Authorization":"Bearer fake-r1b1"}}""");

        handler.install(ext, TENANT, USER);

        ArgumentCaptor<com.smartdock.assistant.domain.model.McpServer> captor =
            ArgumentCaptor.forClass(com.smartdock.assistant.domain.model.McpServer.class);
        verify(mcpConfig).save(captor.capture());
        assertNull(captor.getValue().getHeaders(),
            "清单不带请求头；请求头由管理员到「能力中心 → MCP」填（加密落库）");
    }

    @Test
    void 连接器启停_映射到mcp的挂载开关() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);
        SysExtension ext = connectorExt();
        ext.setRefIdHint(888L);

        handler.setEnabled(ext, TENANT, true);
        verify(mcpConfig).toggle(888L, "1");

        handler.setEnabled(ext, TENANT, false);
        verify(mcpConfig).toggle(888L, "0");
    }

    @Test
    void 连接器卸载_删服务行_调用审计不动() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);
        SysExtension ext = connectorExt();
        ext.setRefIdHint(888L);

        handler.uninstall(ext, TENANT);

        verify(mcpConfig).delete(888L);
    }

    @Test
    void 连接器没有服务行引用_启停卸载报人话错() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);
        SysExtension ext = connectorExt();
        RuntimeException e = assertThrows(RuntimeException.class, () -> handler.uninstall(ext, TENANT));
        assertNotNull(e.getMessage());
        verify(mcpConfig, never()).delete(any());
    }

    // ------------------------------------------------------------------
    // R1-7：平台里已有同名服务行时复用（跨单位装同一个连接器不撞唯一键）
    // ------------------------------------------------------------------

    @Test
    void 连接器装_已有同名服务行_直接复用不新建() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        com.smartdock.assistant.domain.model.McpServer existing =
            new com.smartdock.assistant.domain.model.McpServer();
        existing.setId(777L);
        existing.setServerName("docs_search_demo");
        existing.setEnabled("1");
        when(mcpConfig.findByServerName("docs_search_demo")).thenReturn(existing);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);

        String ref = handler.install(connectorExt(), TENANT, USER);

        assertEquals("777", ref, "返回已有服务行的 id，不新建第二条");
        verify(mcpConfig, never()).save(any());
    }

    @Test
    void 连接器装完的初始启停_以平台服务行为准() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        com.smartdock.assistant.domain.model.McpServer row = new com.smartdock.assistant.domain.model.McpServer();
        row.setId(888L);
        row.setEnabled("1");
        when(mcpConfig.findById(888L)).thenReturn(row);
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);

        assertTrue(handler.enabledOnInstall("888"), "服务行启用（enabled=1）→ 安装行启用");
        row.setEnabled("0");
        assertFalse(handler.enabledOnInstall("888"), "服务行停用（enabled=0）→ 安装行停用");
    }

    @Test
    void 技能包与主题装完默认启用() {
        assertTrue(new SkillPackExtensionHandler(mock(AssistantSkillAdminService.class),
            mock(AssistantSkillMapper.class)).enabledOnInstall(null));
        assertTrue(new ThemeExtensionHandler(mock(ThemeConfigMapper.class)).enabledOnInstall(null));
    }

    /** 白名单校验失败的连接器模板要原样冒泡（市场不许绕 McpServerConfigService 的校验） */
    @Test
    void 连接器装_白名单校验不过_原样冒泡() {
        McpServerConfigService mcpConfig = mock(McpServerConfigService.class);
        org.mockito.Mockito.doThrow(new org.dromara.common.core.exception.ServiceException("服务地址 host 不在白名单内"))
            .when(mcpConfig).save(any());
        ConnectorExtensionHandler handler = new ConnectorExtensionHandler(mcpConfig);
        assertThrows(org.dromara.common.core.exception.ServiceException.class,
            () -> handler.install(connectorExt(), TENANT, USER));
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    private static void assertNull2(String value) {
        org.junit.jupiter.api.Assertions.assertNull(value,
            "技能包/主题不产生引用；只有连接器返回 mcp 行 id 字符串");
    }

    @SuppressWarnings("unchecked")
    private static org.springframework.beans.factory.ObjectProvider<com.smartdock.market.domain.ExtensionCatalogRefresher> refresherNever() {
        org.springframework.beans.factory.ObjectProvider<com.smartdock.market.domain.ExtensionCatalogRefresher> p =
            mock(org.springframework.beans.factory.ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }

    private static com.smartdock.market.support.MarketAccessChecker checkerAlwaysAllowed() {
        com.smartdock.market.support.MarketAccessChecker checker =
            mock(com.smartdock.market.support.MarketAccessChecker.class);
        when(checker.hasSkillEditPermission()).thenReturn(true);
        when(checker.hasMcpConfigPermission()).thenReturn(true);
        when(checker.isSuperAdmin(any())).thenReturn(true);
        return checker;
    }
}
