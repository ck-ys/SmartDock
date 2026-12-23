package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 内置通用技能分组（list 返回全量 16 个与总数；前端首屏展示 4 个，更多去技能库）。
 */
public record ExpertPackageBuiltinSkillsVo(int total, List<ExpertPackageGeneralSkillVo> items) {
}
