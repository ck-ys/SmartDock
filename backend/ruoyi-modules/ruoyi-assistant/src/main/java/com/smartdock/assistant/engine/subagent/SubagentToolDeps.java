package com.smartdock.assistant.engine.subagent;

/**
 * 主助手工具注册时注入的派活依赖包（ToolRegistry.ToolDeps 末位扩展；旧构造点传 null，
 * 工具调用时返回 ERROR 而不炸现有测试/装配）。
 */
public record SubagentToolDeps(
    SubagentDispatcher dispatcher,
    SubagentDefCatalog defCatalog,
    SubagentDispatchContext context
) {
}
