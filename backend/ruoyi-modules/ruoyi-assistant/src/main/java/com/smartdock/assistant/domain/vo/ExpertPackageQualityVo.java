package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家包质量记录（板 Q7-1 / 执行计划 §5.3）：
 * 10 道验收题结果 + 7 项基础自检 + 版本更新记录。
 *
 * <p>数据源为 classpath {@code expert-packs/quality/<packageId>.json}：通过数 / 方法 / 日期与
 * 逐题明细（题干 + 要点，可折叠查看）一并暴露，原始文件仍由 {@code ExpertPackageQualityTest} 核对。</p>
 */
public record ExpertPackageQualityVo(
    int acceptancePassed,
    int acceptanceTotal,
    String acceptanceMethod,
    String acceptanceCheckedAt,
    List<ExpertPackageAcceptanceQuestionVo> acceptanceQuestions,
    int selfCheckPassed,
    int selfCheckTotal,
    String selfCheckCheckedAt,
    List<ExpertPackageSelfCheckVo> selfChecks,
    List<ExpertPackageUpdateRecordVo> updates
) {
    public ExpertPackageQualityVo {
        acceptanceQuestions = acceptanceQuestions == null ? List.of() : List.copyOf(acceptanceQuestions);
        selfChecks = selfChecks == null ? List.of() : List.copyOf(selfChecks);
        updates = updates == null ? List.of() : List.copyOf(updates);
    }
}
