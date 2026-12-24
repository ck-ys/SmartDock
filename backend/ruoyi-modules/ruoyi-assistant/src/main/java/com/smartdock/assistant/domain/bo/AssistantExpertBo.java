package com.smartdock.assistant.domain.bo;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * 专家新建 / 编辑入参（专家模式一期）。
 *
 * <p>{@code ownerId} / {@code sourceKind} / {@code version} / {@code publishStatus} / {@code builtin} /
 * {@code enabled} 不在入参里：这些字段一律由服务端按当前登录人与状态机写入，不信请求体。</p>
 *
 * <p>{@code color} 是头像颜色（表单上的 8 个预设色块，2026-12-22 前后端终审 R5 补上——此前界面能选、
 * 请求体不带、服务端恒写默认色）：只收 {@code #rrggbb}，为空 = 新建用默认色、编辑保留原色。</p>
 *
 * <p>{@code icon} 是专家图标（表情或 {@code lucide:<name>}）：null / 空串 = 无图标，写路径进
 * {@code AssistantFolderService.normalizeIcon} 校验；编辑是整值覆盖（空即清空）。</p>
 */
public record AssistantExpertBo(
    String name,
    String category,
    List<String> tags,
    List<String> quickPrompts,
    String description,
    String systemPrompt,
    Long modelConfigId,
    String thinkTier,
    String toolsMode,
    List<String> allowedTools,
    Boolean injectConventions,
    Integer lockVersion,
    String color,
    String icon,
    /** 知识来源绑定（冻结形状的 JSON 对象；null / JSON null = 无知识来源/清空；旧请求不带该字段按 null 兼容） */
    JsonNode kbBinding,
    /** 专家包来源标识（只读回显字段；服务端写入，不接收请求体篡改） */
    String packageId,
    /** 专家包来源版本（只读回显字段） */
    String packageVersion
) {
    /** 15 参兼容构造（package 字段缺省 null） */
    public AssistantExpertBo(
        String name,
        String category,
        List<String> tags,
        List<String> quickPrompts,
        String description,
        String systemPrompt,
        Long modelConfigId,
        String thinkTier,
        String toolsMode,
        List<String> allowedTools,
        Boolean injectConventions,
        Integer lockVersion,
        String color,
        String icon,
        JsonNode kbBinding
    ) {
        this(name, category, tags, quickPrompts, description, systemPrompt, modelConfigId,
            thinkTier, toolsMode, allowedTools, injectConventions, lockVersion, color, icon,
            kbBinding, null, null);
    }

    /** 旧 14 参兼容构造（kbBinding 缺省 null）：历史请求/单测无需一次性全改 */
    public AssistantExpertBo(
        String name,
        String category,
        List<String> tags,
        List<String> quickPrompts,
        String description,
        String systemPrompt,
        Long modelConfigId,
        String thinkTier,
        String toolsMode,
        List<String> allowedTools,
        Boolean injectConventions,
        Integer lockVersion,
        String color,
        String icon
    ) {
        this(name, category, tags, quickPrompts, description, systemPrompt, modelConfigId,
            thinkTier, toolsMode, allowedTools, injectConventions, lockVersion, color, icon, null);
    }
}
