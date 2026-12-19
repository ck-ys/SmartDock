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
 * <p>注意：{@code parentConfig} 是内存对象（含厂商密钥，绝不序列化/落库/进日志）；
 * {@code parentRegisteredTools} 是父会话 Provider/MCP 注册完成后的终集。</p>
 */
public record SubagentParentSnapshot(
    String tenantId,
    Long userId,
    String fileTenantId,
    String parentThreadId,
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

    public Long parentModelConfigId() {
        return parentConfig == null ? null : parentConfig.getConfigId();
    }
}
