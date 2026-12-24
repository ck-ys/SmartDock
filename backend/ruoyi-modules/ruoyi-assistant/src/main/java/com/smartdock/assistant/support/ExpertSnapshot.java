package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.model.KbBinding;

import java.util.List;

/**
 * 专家发布快照（published_snapshot 校验通过后的不可变视图）。
 *
 * <p>固定字段集与服务端约定一致：不含 tenant / owner / 审计字段 / 任何凭据；
 * 根会话装配只消费本记录，不读实时定义行。</p>
 */
public record ExpertSnapshot(
    String slug,
    String name,
    String color,
    String description,
    String category,
    List<String> tags,
    List<String> quickPrompts,
    Long modelConfigId,
    String thinkTier,
    String toolsMode,
    List<String> allowedTools,
    String systemPrompt,
    String injectConventions,
    String icon,
    /** 知识来源绑定（可选；旧快照无该键 = null；不含地址/密钥/token） */
    KbBinding kbBinding
) {

    public ExpertSnapshot {
        tags = tags == null ? List.of() : List.copyOf(tags);
        quickPrompts = quickPrompts == null ? List.of() : List.copyOf(quickPrompts);
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
    }

    /** 旧 14 参兼容构造（无知识来源绑定）：历史测试/调用方零改动 */
    public ExpertSnapshot(
        String slug,
        String name,
        String color,
        String description,
        String category,
        List<String> tags,
        List<String> quickPrompts,
        Long modelConfigId,
        String thinkTier,
        String toolsMode,
        List<String> allowedTools,
        String systemPrompt,
        String injectConventions,
        String icon
    ) {
        this(slug, name, color, description, category, tags, quickPrompts, modelConfigId,
            thinkTier, toolsMode, allowedTools, systemPrompt, injectConventions, icon, null);
    }
}
