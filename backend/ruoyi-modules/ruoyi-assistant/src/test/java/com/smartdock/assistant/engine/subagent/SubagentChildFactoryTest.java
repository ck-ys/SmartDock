package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.core.AssistantThinkingTierHolder;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.service.AssistantAttachmentService;
import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.CapabilityService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.assistant.support.SubagentRunStatus;
import com.smartdock.domain.AiConfig;
import com.smartdock.service.IAiConfigService;
import com.smartdock.service.IAiCreditService;
import com.smartdock.service.IAiModelPriceService;
import com.smartdock.service.IAiSearchService;
import com.smartdock.service.support.AiBillingResolver;
import com.smartdock.service.support.AiBillingService;
import com.smartdock.service.support.ProviderKeyPool;
import com.smartdock.service.support.TenantWalletService;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("local")
class SubagentChildFactoryTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String PARENT = "parent-thread";
    private static final String RUN_ID = "1234567890abcdef1234567890abcdef";

    @TempDir
    Path base;

    private AssistantModelFactory modelFactory;
    private IAiConfigService aiConfigService;
    private CapabilityService capabilityService;
    private AiBillingService aiBillingService;
    private AiConfig parentConfig;
    private Model stubModel;
    private SubagentChildFactory factory;

    @BeforeEach
    void setUp() {
        modelFactory = mock(AssistantModelFactory.class);
        aiConfigService = mock(IAiConfigService.class);
        capabilityService = mock(CapabilityService.class);
        aiBillingService = mock(AiBillingService.class);
        AssistantPiiFilter piiFilter = mock(AssistantPiiFilter.class);
        IAiCreditService creditService = mock(IAiCreditService.class);
        AiBillingResolver billingResolver = mock(AiBillingResolver.class);
        ProviderKeyPool providerKeyPool = mock(ProviderKeyPool.class);
        TenantWalletService tenantWalletService = mock(TenantWalletService.class);
        IAiModelPriceService modelPriceService = mock(IAiModelPriceService.class);
        AssistantCostLedger costLedger = new AssistantCostLedger();
        ConfigService configService = mock(ConfigService.class);
        AssistantAttachmentService attachmentService = mock(AssistantAttachmentService.class);
        AssistantWebSearchQuota webSearchQuota = mock(AssistantWebSearchQuota.class);
        AssistantUserQuotaService quotaService = mock(AssistantUserQuotaService.class);
        IAiSearchService searchService = mock(IAiSearchService.class);

        stubModel = mock(Model.class);
        when(modelFactory.buildModel(any(AiConfig.class), anyString())).thenReturn(stubModel);
        when(aiBillingService.isBillingOpen(anyString())).thenReturn(false);

        factory = new SubagentChildFactory(modelFactory, aiConfigService, capabilityService, piiFilter,
            creditService, billingResolver, providerKeyPool, aiBillingService, tenantWalletService,
            modelPriceService, costLedger, configService, attachmentService, webSearchQuota, quotaService,
            searchService);

        parentConfig = new AiConfig();
        parentConfig.setConfigId(1L);
        parentConfig.setTenantId(TENANT);
        parentConfig.setProvider("deepseek");
        parentConfig.setModelName("parent-model");
        parentConfig.setEnabled("1");
        parentConfig.setDelFlag("0");
        parentConfig.setContextWindow(8000);
        parentConfig.setMaxTokens(2000);
    }

    private static SubagentDefSnapshot def(String slug, String toolsMode, Set<String> allowed, Long modelConfigId,
                                           String thinkTier, boolean injectConventions) {
        return new SubagentDefSnapshot(10L, TENANT, slug, "探索者", "#2f5fd0", modelConfigId, thinkTier,
            "只做探索", toolsMode, allowed, "基础系统提示", injectConventions, true, true);
    }

    private SubagentParentSnapshot snapshot(boolean writeAllowed, Set<String> parentRegistered) {
        return new SubagentParentSnapshot(TENANT, USER, TENANT, PARENT, "prun-1", 2, Set.of("tenant"),
            Map.of(), parentRegistered, "balanced", writeAllowed, parentConfig, "fast", false,
            base, base, new ToolIdentity(USER, TENANT, 2, null));
    }

    private SubagentEventProjector projector(InMemorySubagentRunStore store, String runId) {
        SubagentRunRow row = store.insertRun(SubagentRunRow.builder()
            .tenantId(TENANT).userId(USER).parentThreadId(PARENT).parentRunId("prun-1")
            .subagentRunId(runId).defSlug("explore").defName("探索者")
            .status(SubagentRunStatus.RUNNING).latestAction("准备").cancelRequested(false)
            .ownerInstance("inst").lastHeartbeatAt(Instant.now()).startedAt(Instant.now()).seq(0L).build());
        return new SubagentEventProjector(row, store, path -> null);
    }

    @Test
    void createSelectsSafeIntersectionRegistersTodoAndAllowsOnlySelectedTools() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        SubagentEventProjector projector = projector(store, RUN_ID);
        Set<String> parentTools = Set.of("read_file", "grep_files", "glob_files", "list_files",
            "write_file", "edit_file", "web_search", "read_attachment",
            "ask_user", "execute", "submit_plan", "dispatch_subagent", "wait_subagents");
        SubagentChildBuilder.BuiltChild built = factory.create(snapshot(true, parentTools),
            def("explore", "all", Set.of(), null, "deep", true), RUN_ID, projector);

        assertNotNull(built.agent());
        assertEquals(SubagentKey.childKey(PARENT, RUN_ID), built.childKey());
        assertTrue(built.toolNames().containsAll(Set.of("read_file", "write_file", "edit_file", "list_files",
            "web_search", "grep_files", "glob_files", "read_attachment", "todo_write")));
        assertFalse(built.toolNames().contains("ask_user"));
        assertFalse(built.toolNames().contains("execute"));
        assertFalse(built.toolNames().contains("submit_plan"));
        assertFalse(built.toolNames().contains("dispatch_subagent"), "子体不得再派活（不可递归）");
        assertFalse(built.toolNames().contains("wait_subagents"));
        ReActAgent agent = built.agent();
        Toolkit toolkit = agent.getToolkit();
        assertTrue(toolkit.getToolNames().containsAll(built.toolNames()));
        assertTrue(agent.getPermissionContext().getAllowRules().keySet().containsAll(built.toolNames()),
            "每个子体工具都必须有 ALLOW 规则，不弹 HITL");
        assertTrue(agent.getPermissionContext().getDenyRules().isEmpty());
        assertEquals(Set.of(), agent.getPermissionContext().getAskRules().keySet());
        String sysPrompt = agent.getSysPrompt();
        assertTrue(sysPrompt.contains("基础系统提示"));
        assertTrue(sysPrompt.contains("【子智能体执行边界】"));
        assertTrue(sysPrompt.contains("这个会话的 50 MB 配额"), "普通子体配额文案按「这个会话」");
        assertFalse(sysPrompt.contains("subagents/explore/"), "边界文案不再写死旧相对路径 subagents/<slug>/");
    }

    @Test
    void readOnlyParentOmitsWriteToolsAndCustomModeIntersectsAllowed() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        Set<String> parentTools = Set.of("read_file", "write_file", "edit_file", "list_files", "web_search");
        SubagentChildBuilder.BuiltChild readOnly = factory.create(snapshot(false, parentTools),
            def("explore", "all", Set.of(), null, null, false), "run-readonly", projector(store, "run-readonly"));
        assertTrue(readOnly.toolNames().contains("read_file"));
        assertTrue(readOnly.toolNames().contains("list_files"));
        assertTrue(readOnly.toolNames().contains("todo_write"));
        assertFalse(readOnly.toolNames().contains("write_file"), "父权限档不允许写时子体不得拿写工具");
        assertFalse(readOnly.toolNames().contains("edit_file"));

        SubagentChildBuilder.BuiltChild custom = factory.create(snapshot(true, parentTools),
            def("explore", "custom", Set.of("read_file"), null, null, false), "run-custom",
            projector(store, "run-custom"));
        assertEquals(Set.of("read_file", "todo_write"), custom.toolNames());
    }

    @Test
    void thinkTierOverrideOnlyTouchesChildKeyAndConventionsAreInjectedUpTo4Kb() throws Exception {
        Path parentDir = base.resolve("parent-session");
        Files.createDirectories(parentDir);
        Files.writeString(parentDir.resolve("AGENTS.md"), "约定内容-ABC\n", StandardCharsets.UTF_8);
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-tier-" + "x".repeat(20);
        AssistantThinkingTierHolder.set(PARENT, "fast");
        SubagentParentSnapshot snap = new SubagentParentSnapshot(TENANT, USER, TENANT, PARENT, "prun", 2,
            Set.of("tenant"), Map.of(), Set.of("read_file"), "balanced", false, parentConfig, "fast", false,
            parentDir, base, new ToolIdentity(USER, TENANT, 2, null));
        SubagentChildBuilder.BuiltChild built = factory.create(snap,
            def("explore", "all", Set.of(), null, "deep", true), runId, projector(store, runId));
        String childKey = built.childKey();
        assertEquals("deep", AssistantThinkingTierHolder.get(childKey), "def.thinkTier 写到 childKey");
        assertEquals("fast", AssistantThinkingTierHolder.get(PARENT), "绝不能污染父 thread 档位");
        assertTrue(built.agent().getSysPrompt().contains("约定内容-ABC"));
        assertNotEquals("deep", AssistantThinkingTierHolder.get("unrelated-thread"),
            "子体档位覆写不得写进无关 thread");

        // 不注入约定时 systemPrompt 不含 AGENTS.md 内容；超过 4KB 也只截到 ≤4096 字节
        String bracket = "X".repeat(9000);
        Files.writeString(parentDir.resolve("AGENTS.md"), bracket, StandardCharsets.UTF_8);
        SubagentChildBuilder.BuiltChild noConv = factory.create(snap,
            def("explore", "all", Set.of(), null, null, false), "run-noconv", projector(store, "run-noconv"));
        assertFalse(noConv.agent().getSysPrompt().contains("父会话工作约定"));
        SubagentChildBuilder.BuiltChild capped = factory.create(snap,
            def("explore", "all", Set.of(), null, null, true), "run-capped", projector(store, "run-capped"));
        int idx = capped.agent().getSysPrompt().indexOf("父会话工作约定");
        assertTrue(idx > 0);
        String conventionsPart = capped.agent().getSysPrompt().substring(idx);
        assertTrue(conventionsPart.getBytes(StandardCharsets.UTF_8).length <= 4096 + 200,
            "AGENTS.md 注入体不得超过 4KB（外加标题说明）");
    }

    @Test
    void invalidPickedModelFallsBackToParentModelAndEmitsNoticeEvent() {
        InMemorySubagentRunStore store = new InMemorySubagentRunStore();
        String runId = "run-fallback";
        when(aiConfigService.resolveConfigById(TENANT, 99L))
            .thenThrow(new IllegalStateException("模型配置不可用"));
        SubagentEventProjector projector = projector(store, runId);
        SubagentChildBuilder.BuiltChild built = factory.create(snapshot(false, Set.of("read_file")),
            def("explore", "all", Set.of(), 99L, null, false), runId, projector);
        assertNotNull(built.agent());
        assertEquals("子智能体配置的模型不可用，已回退父会话模型", built.modelNote());
        List<SubagentEventRow> errors = store.eventsOfType(runId, "error");
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).payloadJson().contains("已回退父会话模型"));
        assertTrue(store.row(runId).latestAction().startsWith("提示："));
    }

    @Test
    void pickedModelMustBelongToTenantBeEnabledChatAndNotDeleted() {
        List<AiConfig> invalid = List.of(
            pickedConfig("other-tenant", "1", "0", "CHAT"),
            pickedConfig(TENANT, "0", "0", "CHAT"),
            pickedConfig(TENANT, "1", "1", "CHAT"),
            pickedConfig(TENANT, "1", "0", "EMBEDDING"));
        int i = 0;
        for (AiConfig cfg : invalid) {
            when(aiConfigService.resolveConfigById(TENANT, 99L)).thenReturn(cfg);
            SubagentChildBuilder.BuiltChild built = factory.create(snapshot(false, Set.of("read_file")),
                def("explore", "all", Set.of(), 99L, null, false), "run-invalid-" + (i++), null);
            assertEquals("子智能体配置的模型不可用，已回退父会话模型", built.modelNote(),
                "非法指定模型必须回退父模型: " + cfg.getTenantId() + "/" + cfg.getEnabled() + "/"
                    + cfg.getDelFlag() + "/" + cfg.getUseType());
        }

        AiConfig valid = pickedConfig(TENANT, "1", "0", "CHAT");
        when(aiConfigService.resolveConfigById(TENANT, 99L)).thenReturn(valid);
        SubagentChildBuilder.BuiltChild built = factory.create(snapshot(false, Set.of("read_file")),
            def("explore", "all", Set.of(), 99L, null, false), "run-valid", null);
        assertEquals("", built.modelNote(), "合法指定模型不回退");
        verify(modelFactory).buildModel(valid, built.childKey());
    }

    private static AiConfig pickedConfig(String tenantId, String enabled, String delFlag, String useType) {
        AiConfig cfg = new AiConfig();
        cfg.setConfigId(99L);
        cfg.setTenantId(tenantId);
        cfg.setProvider("deepseek");
        cfg.setModelName("picked-model");
        cfg.setEnabled(enabled);
        cfg.setDelFlag(delFlag);
        cfg.setUseType(useType);
        cfg.setContextWindow(8000);
        cfg.setMaxTokens(2000);
        return cfg;
    }

    @Test
    void promptsPureFunctionsHandleBoundaryAndConventions() {
        String composed = SubagentPrompts.compose("基础", "slug-a", "约定");
        assertTrue(composed.startsWith("基础\n\n【子智能体执行边界】"));
        assertTrue(composed.contains("这个会话的 50 MB 配额"), "默认（普通子体）配额文案按「这个会话」");
        assertFalse(composed.contains("subagents/slug-a/"), "边界文案不再写死旧相对路径");
        assertTrue(composed.contains("约定"));
        assertFalse(SubagentPrompts.compose("", "slug-a", null).contains("父会话工作约定"));
        assertTrue(SubagentPrompts.compose(null, "slug-a", null).contains("这个会话的 50 MB 配额"));
        assertFalse(SubagentPrompts.compose("b", "slug-a", null, true).contains("这个会话"), "项目子体不再说这个会话");
        assertTrue(SubagentPrompts.compose("b", "slug-a", null, true).contains("这个项目的 50 MB 配额"), "项目子体配额文案按「这个项目」");
        assertNull(SubagentPrompts.readConventions(null));
        assertNull(SubagentPrompts.readConventions(base.resolve("missing-dir")));

        String longText = "汉".repeat(2000); // 6000 bytes
        String truncated = SubagentPrompts.truncateToBytes(longText, 4096);
        assertTrue(truncated.getBytes(StandardCharsets.UTF_8).length <= 4096);
        assertEquals(0, truncated.length() % 1);
    }
}
