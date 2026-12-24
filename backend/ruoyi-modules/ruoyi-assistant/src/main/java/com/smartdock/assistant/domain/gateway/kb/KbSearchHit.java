package com.smartdock.assistant.domain.gateway.kb;

/**
 * 知识库检索命中片段（WeKnora SearchResult 的统一投影）。
 *
 * <p>{@code page} 只在 metadata / source_locators 里真实带页码时才有值，取不到为 null（不编页码）。</p>
 */
public record KbSearchHit(
    String id,
    String content,
    String knowledgeId,
    String knowledgeTitle,
    Double score,
    String knowledgeBaseId,
    Integer page
) {
}
