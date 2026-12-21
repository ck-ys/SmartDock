package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.core.AssistantThinkingTierHolder;
import com.smartdock.assistant.engine.core.ThinkingTierModelDecorator;
import com.smartdock.assistant.engine.security.AssistantPiiModelDecorator;
import com.smartdock.assistant.engine.tools.AttachmentTools;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WebSearchTools;
import com.smartdock.assistant.engine.tools.WorkspaceReadTools;
import com.smartdock.assistant.engine.tools.WorkspaceWriteTools;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.infrastructure.AssistantWebSearchQuota;
import com.smartdock.assistant.infrastructure.BillingModelDecorator;
import com.smartdock.assistant.service.AssistantAttachmentService;
import com.smartdock.assistant.service.AssistantCostLedger;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.CapabilityService;
import com.smartdock.assistant.support.AssistantPiiFilter;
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
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.service.ConfigService;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 子体装配工厂（执行计划 §5.1）：复用 AgentScope 2.1 {@link ReActAgent} + {@link Toolkit}，
 * 不挂 Harness / SubagentsMiddleware / SubAgentTool；子体独立 in-memory 状态，不挂 PlanGate /
 * SkillGate / ToolGuard / Compaction / HITL 中间件——权限规则全部 ALLOW，工具面由安全交集严格裁剪。
 *
 * <p>模型链：{@code ThinkingTier(childKey, def.thinkTier 覆写不污染父 thread) → PII → Billing}；
 * 计费用父租户/父用户、sceneTag 只拼 runId 后 8 位、isolatedFromRunCost 不碰父 costLedger/run，
 * 用量经 {@code usageObserver} 旁路累计到 {@link SubagentUsageCollector}。</p>
 *
 * <p>工作区：{@code WorkspaceStore.forSubagent(...)} 子目录作用域 store，threadId=childKey；
 * read/write/list/attachment/web_search 工具全部复用既有实现，仅注入作用域 store/childKey/父 thread 锚。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubagentChildFactory implements SubagentChildBuilder {

    private final AssistantModelFactory modelFactory;
    private final IAiConfigService aiConfigService;
    private final CapabilityService capabilityService;
    private final AssistantPiiFilter piiFilter;
    private final IAiCreditService creditService;
    private final AiBillingResolver billingResolver;
    private final ProviderKeyPool providerKeyPool;
    private final AiBillingService aiBillingService;
    private final TenantWalletService tenantWalletService;
    private final IAiModelPriceService modelPriceService;
    private final AssistantCostLedger costLedger;
    private final ConfigService configService;
    private final AssistantAttachmentService attachmentService;
    private final AssistantWebSearchQuota webSearchQuota;
    private final AssistantUserQuotaService quotaService;
    private final IAiSearchService searchService;

    @Override
    public BuiltChild create(SubagentParentSnapshot snapshot, SubagentDefSnapshot def, String runId,
                             SubagentEventProjector projector) {
        if (snapshot == null || def == null) {
            throw new IllegalArgumentException("子体装配缺少父会话快照或定义");
        }
        if (runId == null || runId.isBlank()) {
            throw new IllegalArgumentException("子体装配缺少 runId");
        }
        if (!WorkspacePaths.isValidSubagentSlug(def.slug())) {
            throw new IllegalArgumentException("子智能体 slug 非法: " + def.slug());
        }
        ToolIdentity identity = snapshot.identity();
        if (identity == null) {
            throw new IllegalStateException("父会话身份快照缺失，无法装配子体工具");
        }
        if (snapshot.workspaceBase() == null) {
            throw new IllegalStateException("父会话工作区根缺失，无法装配子体工作区");
        }
        String childKey = SubagentKey.childKey(snapshot.parentThreadId(), runId);
        SubagentKey.requireSceneBudget(runId, childKey);

        // ---------- 模型：指定行校验失败静默回退父模型并留事件说明 ----------
        String modelNote = "";
        AiConfig chosen = snapshot.parentConfig();
        Model rawModel = null;
        if (def.modelConfigId() != null) {
            try {
                AiConfig picked = resolvePickedConfig(snapshot, def.modelConfigId());
                rawModel = modelFactory.buildModel(picked, childKey);
                chosen = picked;
            } catch (RuntimeException e) {
                log.warn("[Subagent] 指定模型不可用，回退父会话模型 tenant={} run={} configId={}: {}",
                    snapshot.tenantId(), runId, def.modelConfigId(), e.getMessage());
                modelNote = "子智能体配置的模型不可用，已回退父会话模型";
                chosen = snapshot.parentConfig();
                rawModel = null;
            }
        }
        if (chosen == null) {
            throw new IllegalStateException("父会话模型配置缺失，无法装配子体");
        }
        if (rawModel == null) {
            rawModel = modelFactory.buildModel(chosen, childKey);
        }
        if (projector != null && !modelNote.isEmpty()) {
            projector.projectNotice(modelNote);
        }

        // 档位只写 childKey，绝不污染父 thread；指定 thinkTier 优先，否则继承父快照，非法值归一 balanced
        String tier = def.thinkTier() != null && !def.thinkTier().isBlank()
            ? AssistantThinkingTierHolder.normalize(def.thinkTier())
            : AssistantThinkingTierHolder.normalize(snapshot.parentThinkTier());
        AssistantThinkingTierHolder.set(childKey, tier);
        CapabilityService.CapabilityVo capability = null;
        if (capabilityService != null) {
            try {
                capability = capabilityService.matchCapability(snapshot.tenantId(),
                    chosen.getProvider(), chosen.getModelName());
            } catch (RuntimeException e) {
                log.debug("[Subagent] 能力目录匹配失败，按无能力处理 run={}: {}", runId, e.getMessage());
            }
        }
        Model innermost = new ThinkingTierModelDecorator(rawModel, childKey, capability);
        Model withPii = new AssistantPiiModelDecorator(innermost, piiFilter, snapshot.tenantId());
        SubagentUsageCollector usage = new SubagentUsageCollector();
        BillingModelDecorator billing = new BillingModelDecorator(
            withPii, chosen, snapshot.userId(), aiBillingService, tenantWalletService,
            modelPriceService, costLedger, childKey)
            .sceneTag(SubagentKey.sceneTag(runId))
            .isolatedFromRunCost(true)
            .usageObserver(usage::accept)
            .creditService(creditService)
            .billingResolver(billingResolver)
            .quotaService(quotaService)
            .keyPool(providerKeyPool);
        Model model = billing;

        // ---------- 工具：父实际注册 ∩ 安全带 ∩ def 模式，写工具再受父权限档门控 ----------
        WorkspaceStore childStore = WorkspaceStore.forSubagent(snapshot.workspaceBase(),
            snapshot.fileTenantId(), snapshot.userId(), snapshot.parentWorkspaceKey(), snapshot.parentThreadId(),
            def.slug(), childKey, snapshot.parentProjectScope());
        Set<String> selected = SubagentToolSelection.select(snapshot.parentRegisteredTools(),
            def.toolsMode(), def.allowedTools(), snapshot.writeAllowed());
        Toolkit toolkit = new Toolkit();
        registerSelectedTools(toolkit, selected, snapshot, childStore, childKey);
        // 子体专用 todo_write：只写自己的 run.todo_items + todo 事件，不写父会话
        toolkit.registerTool(new SubagentTodoTools(projector));
        Set<String> toolNames = new LinkedHashSet<>(toolkit.getToolNames());
        if (toolNames.isEmpty()) {
            toolNames.add("todo_write");
        }

        PermissionContextState.Builder pb = PermissionContextState.builder();
        for (String name : toolNames) {
            pb.addAllowRule(name, new PermissionRule(name, "", PermissionBehavior.ALLOW, "smartdock-assistant"));
        }
        String sysPrompt = buildSysPrompt(snapshot, def);
        String shortRunId = runId.length() > 8 ? runId.substring(0, 8) : runId;
        ReActAgent agent = ReActAgent.builder()
            .name("subagent-" + def.slug() + "-" + shortRunId)
            .sysPrompt(sysPrompt)
            .model(model)
            .toolkit(toolkit)
            .stateStore(new InMemoryAgentStateStore())
            .permissionContext(pb.build())
            .build();
        return new BuiltChild(agent, usage, Set.copyOf(toolNames), modelNote, childKey, projector);
    }

    @Override
    public Flux<Event> stream(BuiltChild child, String task, RuntimeContext ctx) {
        if (child == null || child.agent() == null) {
            return Flux.error(new IllegalStateException("子智能体尚未装配，无法执行"));
        }
        RuntimeContext effectiveCtx = ctx == null ? RuntimeContext.empty() : ctx;
        String text = task == null ? "" : task.trim();
        Msg userMsg = Msg.builderForRole(MsgRole.USER).textContent(text).build();
        return child.agent().stream(List.of(userMsg), StreamOptions.defaults(), effectiveCtx);
    }

    /** 系统提示词拼装（def.systemPrompt + 固定边界 + 可选父会话 AGENTS.md ≤4KB） */
    static String buildSysPrompt(SubagentParentSnapshot snapshot, SubagentDefSnapshot def) {
        String conventions = def.injectConventions()
            ? SubagentPrompts.readConventions(snapshot.parentSessionDir()) : null;
        return SubagentPrompts.compose(def.systemPrompt(), def.slug(), conventions,
            snapshot.parentProjectScope());
    }

    private AiConfig resolvePickedConfig(SubagentParentSnapshot snapshot, Long configId) {
        if (aiConfigService == null) {
            throw new IllegalStateException("模型配置服务未接入");
        }
        AiConfig picked = aiConfigService.resolveConfigById(snapshot.tenantId(), configId);
        if (picked == null
            || !configId.equals(picked.getConfigId())
            || !snapshot.tenantId().equals(picked.getTenantId())
            || !"1".equals(picked.getEnabled())
            || "1".equals(picked.getDelFlag())
            || !"CHAT".equals(picked.getUseType())) {
            throw new IllegalStateException("子智能体指定模型配置不属于本租户或不可用");
        }
        return picked;
    }

    private void registerSelectedTools(Toolkit toolkit, Set<String> selected,
                                       SubagentParentSnapshot snapshot, WorkspaceStore childStore,
                                       String childKey) {
        if (selected == null || selected.isEmpty()) {
            return;
        }
        ToolIdentity identity = snapshot.identity();
        WorkspaceReadTools readTools = null;
        WorkspaceWriteTools writeTools = null;
        for (String name : selected) {
            switch (name) {
                case "read_file", "grep_files", "glob_files" -> {
                    if (readTools == null) {
                        readTools = new WorkspaceReadTools(childStore);
                    }
                    switch (name) {
                        case "read_file" -> toolkit.registerTool(new WorkspaceReadTools.ReadFileOnly(readTools));
                        case "grep_files" -> toolkit.registerTool(new WorkspaceReadTools.GrepFilesOnly(readTools));
                        default -> toolkit.registerTool(new WorkspaceReadTools.GlobFilesOnly(readTools));
                    }
                }
                case "write_file", "edit_file", "list_files" -> {
                    if (writeTools == null) {
                        // 先读后改账本按 childKey 记（与子体 read_file 同一个 threadId）；
                        // actionLedger 传 null：子体写操作不写父会话审计账本
                        writeTools = new WorkspaceWriteTools(identity, childStore, null, childKey);
                    }
                    switch (name) {
                        case "write_file" -> toolkit.registerTool(new WorkspaceWriteTools.WriteFileOnly(writeTools));
                        case "edit_file" -> toolkit.registerTool(new WorkspaceWriteTools.EditFileOnly(writeTools));
                        default -> toolkit.registerTool(new WorkspaceWriteTools.ListFilesOnly(writeTools));
                    }
                }
                case "read_attachment" -> toolkit.registerTool(new AttachmentTools(identity,
                    snapshot.parentThreadId(), attachmentService));
                case "web_search" -> {
                    // 配额/缓存按父 thread/run 锚共享：子体 RuntimeContext 带
                    // smartdock.parentThreadId / smartdock.parentRunId（runner 构造）
                    WebSearchTools web = new WebSearchTools(identity, configService, piiFilter,
                        webSearchQuota, quotaService).ledgerTenantId(snapshot.tenantId());
                    if (searchService != null) {
                        web.searchService(searchService);
                    }
                    toolkit.registerTool(web);
                }
                default -> log.warn("[Subagent] 安全集合外的工具被忽略: {}", name);
            }
        }
    }
}
