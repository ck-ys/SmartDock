package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 定义表单选项（GET /assistant/subagent/defs/options）：
 * 可用 CHAT 模型清单 + 子体安全带内工具清单（不含 execute/doc_toolbox 等）。</p>
 */
public record AssistantSubagentOptionsVo(
    List<ModelOption> models,
    List<ToolOption> tools
) {

    /** 模型下拉项：configId 用于 model_config_id；label 供展示 */
    public record ModelOption(Long configId, String modelName, String provider, String label) {
    }

    /** 工具勾选项：name 与 allowedTools 同值；label/group 供展示 */
    public record ToolOption(String name, String label, String group) {
    }
}
