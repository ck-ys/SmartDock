package com.smartdock.assistant.domain.gateway.kb;

import java.util.List;

/**
 * 知识库检索请求（冻结契约）：只含 query / kbIds / topK / scoreThreshold；
 * 不含 tenantId / connectionId / 凭据——范围由服务端按专家快照注入，模型不能指定连接或库 id。
 */
public record KbSearchQuery(
    String query,
    List<String> kbIds,
    int topK,
    Double scoreThreshold
) {
    public KbSearchQuery {
        kbIds = kbIds == null ? List.of() : List.copyOf(kbIds);
    }
}
