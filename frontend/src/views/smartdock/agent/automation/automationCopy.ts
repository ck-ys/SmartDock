/**
 * 自动化卡片文案（Q5 · 2026-12-27 对齐 ZCode）：内置卡是平台通用「每日工作摘要」，不再写任务 demo 文案。
 *
 * 后端内置行（automation.builtin='1'）的 title / prompt 仍是旧 demo 文案（本工单后端只读，
 * 由后端席改 AutomationService.BUILTIN_TITLE / BUILTIN_PROMPT）；列表页展示统一走这里，
 * 后端补齐后两处自然一致。「只能开关，不能改提示词」的规则不变。
 */
export const BUILTIN_TITLE = '每日工作摘要';

export const BUILTIN_DESC =
  '每天 08:00 把昨天的工作进展和今天的重点汇总，推到通知和会话。只能开关，不能改提示词。';

export function automationTitle(row: { builtin?: string | null; title: string }): string {
  return row.builtin === '1' ? BUILTIN_TITLE : row.title;
}

export function automationDesc(row: { builtin?: string | null; prompt: string }): string {
  return row.builtin === '1' ? BUILTIN_DESC : row.prompt;
}
