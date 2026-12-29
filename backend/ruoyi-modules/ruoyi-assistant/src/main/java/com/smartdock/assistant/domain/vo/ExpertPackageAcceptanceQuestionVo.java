package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家包质量记录里的单道验收题明细（板 Q7-1）：
 * 让用户在详情 / 更新预览里展开看到「验收题 10/10」具体验收了哪些题与要点。
 */
public record ExpertPackageAcceptanceQuestionVo(
    String id,
    String question,
    List<String> points,
    boolean covered
) {
    public ExpertPackageAcceptanceQuestionVo {
        points = points == null ? List.of() : List.copyOf(points);
    }
}
