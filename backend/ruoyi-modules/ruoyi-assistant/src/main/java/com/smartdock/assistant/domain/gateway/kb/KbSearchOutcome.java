package com.smartdock.assistant.domain.gateway.kb;

import java.util.List;

/**
 * 知识库检索响应：空数组就是 0 命中，不伪造任何片段或引用。
 */
public record KbSearchOutcome(List<KbSearchHit> hits) {

    public KbSearchOutcome {
        hits = hits == null ? List.of() : List.copyOf(hits);
    }
}
