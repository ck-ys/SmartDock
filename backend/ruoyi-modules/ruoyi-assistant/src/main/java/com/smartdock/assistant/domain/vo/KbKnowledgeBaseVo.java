package com.smartdock.assistant.domain.vo;

/**
 * 知识库条目出参（列库用）：只返回 id / 名称 / 文档数量等非敏感字段。
 */
public record KbKnowledgeBaseVo(
    String id,
    String name,
    Integer documentCount
) {
}
