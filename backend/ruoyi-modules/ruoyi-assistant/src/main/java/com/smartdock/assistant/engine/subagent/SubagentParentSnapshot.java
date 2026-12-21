package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.domain.AiConfig;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * 父会话在派活时刻的不可变快照（执行计划 §5.1）：子体线程不读请求线程 ThreadLocal，
 * 所有身份/权限/模型/工具面信息在父请求线程里取好后显式传下去。
 *
 * <p>项目工作区批次（2026-12-20，Q2 / P1-4）：新增 {@code parentWorkspaceKey} 与
 * {@code parentProjectScope}——项目任务派子体时，子体目录挂到父项目的共享工作区下
 * （{@code <workspace>/subagents/<parentThreadId>/<slug>}），且子体配额计入项目总量、
 * 文案说「这个项目」；普通任务保持 {@code parentWorkspaceKey=parentThreadId}、
 * {@code parentProjectScope=false}（文案「这个会话」）。</p>
 *
 * <p>注意：{@code parentConfig} 是内存对象（含厂商密钥，绝不序列化/落库/进日志）；
 * {@code parentRegisteredTools} 是父会话 Provider/MCP 注册完成后的终集。</p>
 */
public record SubagentParentSnapshot(
    String tenantId,
    Long userId,
    String fileTenantId,
    String parentThreadId,
    /** 父工作区目录键（普通会话=parentThreadId；项目任务=folder.workspace_key） */
    String parentWorkspaceKey,
    /** true=父会话在项目共享工作区下（子体配额按项目 50MB 算，文案「这个项目」） */
    boolean parentProjectScope,
    String parentRunId,
    int roleLevel,
    Set<String> activeScope,
    Map<String, String> toolGate,
    Set<String> parentRegisteredTools,
    String autonomyLevel,
    boolean writeAllowed,
    AiConfig parentConfig,
    String parentThinkTier,
    boolean memoryOn,
    Path parentSessionDir,
    /** 工作区根（workspaceManager.getWorkspace()）；子体 store 必须基于它构建，禁对子目录用 baseOf 反推 */
    Path workspaceBase,
    ToolIdentity identity
) {
    public SubagentParentSnapshot {
        activeScope = activeScope == null ? Set.of() : Set.copyOf(activeScope);
        toolGate = toolGate == null ? Map.of() : Map.copyOf(toolGate);
        parentRegisteredTools = parentRegisteredTools == null ? Set.of() : Set.copyOf(parentRegisteredTools);
    }

    /**
     * 旧 17 参兼容构造（普通会话 / 旧测试）：{@code parentWorkspaceKey=parentThreadId}、
     * {@code parentProjectScope=false}。项目任务请用主构造传真实项目工作区键与标记。
     */
    public SubagentParentSnapshot(String tenantId, Long userId, String fileTenantId, String parentThreadId,
                                  String parentRunId, int roleLevel, Set<String> activeScope,
                                  Map<String, String> toolGate, Set<String> parentRegisteredTools,
                                  String autonomyLevel, boolean writeAllowed, AiConfig parentConfig,
                                  String parentThinkTier, boolean memoryOn, Path parentSessionDir,
                                  Path workspaceBase, ToolIdentity identity) {
        this(tenantId, userId, fileTenantId, parentThreadId, parentThreadId, false, parentRunId, roleLevel,
            activeScope, toolGate, parentRegisteredTools, autonomyLevel, writeAllowed, parentConfig,
            parentThinkTier, memoryOn, parentSessionDir, workspaceBase, identity);
    }

    public Long parentModelConfigId() {
        return parentConfig == null ? null : parentConfig.getConfigId();
    }
}
