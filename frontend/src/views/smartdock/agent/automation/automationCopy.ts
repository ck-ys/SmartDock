/**
 * 自动化卡片文案（Q5 · 2026-12-27 对齐 ZCode）：内置卡是平台通用「每日工作摘要」，不再写任务 demo 文案。
 *
 * 后端内置行（automation.builtin='1'）的 title / prompt 已同步为
 * AssistantAutomationService.BUILTIN_TITLE / BUILTIN_PROMPT，存量旧文案行在读取时自动回写；
 * 列表页展示统一走这里，与后端两处一致。「只能开关，不能改提示词」的规则不变。
 */
export const BUILTIN_TITLE = '每日工作摘要';

const BUILTIN_SUMMARY = '每天 08:00 把昨天的工作进展和今天的重点汇总，推到通知和会话。';
export const BUILTIN_DESC = `${BUILTIN_SUMMARY}只能开关，不能改提示词。`;

export function automationTitle(row: { builtin?: string | null; title: string }): string {
  return row.builtin === '1' ? BUILTIN_TITLE : row.title;
}

export function automationDesc(row: { builtin?: string | null; prompt: string; canToggle?: boolean }): string {
  if (row.builtin !== '1') return row.prompt;
  return row.canToggle === false ? `${BUILTIN_SUMMARY}由管理员开关，不能改提示词。` : BUILTIN_DESC;
}
