package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.domain.AiConfig;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * 派活工具运行时共享的父会话上下文（每个父 agent 装配时创建一个实例）。
 *
 * <p>为什么要可填的终集：{@code registerAll} 先按平台工具建工具，Provider/MCP 注册完才知道父会话
 * 实际可用工具全名终集；两条派活工具在 {@code registerAll} 内创建、保留本上下文引用，工厂在注册
 * 完成后调用 {@link #setParentRegisteredTools(Set)} 填终集，派活发生时再读 {@link #snapshot()}。
 * {@link #parentRegisteredTools} 用 volatile 引用替换，读侧永远看到完整集合。</p>
 */
public final class SubagentDispatchContext {

    private final String tenantId;
    private final Long userId;
    private final String fileTenantId;
    private final String parentThreadId;
    private final String parentRunId;
    private final int roleLevel;
    private final Set<String> activeScope;
    private final Map<String, String> toolGate;
    private final String autonomyLevel;
    private final boolean writeAllowed;
    private final AiConfig parentConfig;
    private final String parentThinkTier;
    private final boolean memoryOn;
    private final Path parentSessionDir;
    private final Path workspaceBase;
    private final ToolIdentity identity;

    private volatile Set<String> parentRegisteredTools = Set.of();

    public SubagentDispatchContext(String tenantId, Long userId, String fileTenantId,
                                   String parentThreadId, String parentRunId,
                                   int roleLevel, Set<String> activeScope, Map<String, String> toolGate,
                                   String autonomyLevel, boolean writeAllowed,
                                   AiConfig parentConfig, String parentThinkTier,
                                   boolean memoryOn, Path parentSessionDir, Path workspaceBase, ToolIdentity identity) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.fileTenantId = fileTenantId;
        this.parentThreadId = parentThreadId;
        this.parentRunId = parentRunId;
        this.roleLevel = roleLevel;
        this.activeScope = activeScope == null ? Set.of() : Set.copyOf(activeScope);
        this.toolGate = toolGate == null ? Map.of() : Map.copyOf(toolGate);
        this.autonomyLevel = autonomyLevel;
        this.writeAllowed = writeAllowed;
        this.parentConfig = parentConfig;
        this.parentThinkTier = parentThinkTier;
        this.memoryOn = memoryOn;
        this.parentSessionDir = parentSessionDir;
        this.workspaceBase = workspaceBase;
        this.identity = identity;
    }

    /** 工厂在 registerAll + Provider/MCP 注册（含只读裁剪）完成后回填父实际注册工具名终集 */
    public void setParentRegisteredTools(Set<String> registered) {
        this.parentRegisteredTools = registered == null ? Set.of() : Set.copyOf(registered);
    }

    public Set<String> parentRegisteredTools() {
        return parentRegisteredTools;
    }

    public String tenantId() {
        return tenantId;
    }

    public String parentThreadId() {
        return parentThreadId;
    }

    public Long userId() {
        return userId;
    }

    /** 派活时刻生成父会话快照（工具调用线程里执行；不读子线程 ThreadLocal） */
    public SubagentParentSnapshot snapshot() {
        return new SubagentParentSnapshot(tenantId, userId, fileTenantId, parentThreadId, parentRunId,
            roleLevel, activeScope, toolGate, parentRegisteredTools, autonomyLevel, writeAllowed,
            parentConfig, parentThinkTier, memoryOn, parentSessionDir, workspaceBase, identity);
    }
}
