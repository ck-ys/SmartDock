/**
 * 首页四张建议卡的中文短句与线性图标（2026-12-25 设计板 Q4；2026-12-26 5 套主题补全；
 * 2026-12-27 展示说明改由后端统一下发 summary，前端只保留图标对照）。
 * - 经典浅色 / 经典深色：保留改版前（df8f7d1d）的名称 / 说明与名称首字字母图标；
 * - 方案一 / 二 / 三：优先展示后端下发的 summary（中文一句话摘要），没有 summary 时回落到
 *   技能自己的说明并截短；点卡/悬停预填仍走真实技能名与说明（prefill.ts），不改变技能本身。
 */
import { skillDesc } from './prefill';

export interface HomeCardView {
  icon: string;
  title: string;
  desc: string;
}

/**
 * 原版（orig-light / orig-dark）走改版前卡片原样，方案一 / 二 / 三走中文短句。
 * 默认主题是经典浅色：缺失 / 未知值按原版处理（与 C1 normalizeWorkbenchTheme 的兜底一致）。
 */
export function isOriginalWorkbenchTheme(theme: string | null | undefined): boolean {
  return theme !== 'scheme-1' && theme !== 'scheme-2' && theme !== 'scheme-3';
}

/** key 同时接受 skill id 与 skills 表展示名：目录换 id 或改中文名时至少命中一边。 */
const ICONS: Record<string, string> = {
  'create-mission': 'square-check',
  创建任务: 'square-check',
  xlsx: 'grid',
  '表格（Excel）': 'grid',
  'writing-skills': 'pencil',
  编写技能: 'pencil',
  'writing-plans': 'menu',
  写实施计划: 'menu',
  'weekly-report': 'file-text',
  写周报: 'file-text',
  urgency: 'message',
  催办话术: 'message',
  pptx: 'presentation',
  '演示文稿（PPT）': 'presentation',
  docx: 'file-text',
  '文档（Word）': 'file-text',
  'meeting-minutes': 'clipboard',
  会议纪要: 'clipboard',
  'data-analysis': 'chart',
  问数据: 'chart'
};

/** 中文优先截短：超过 max 个字符折到两行内也能读清（英文兜底原文截断）。 */
function shorten(text: string, max = 26): string {
  const s = (text || '').trim();
  if (s.length <= max) return s;
  return `${s.slice(0, max)}…`;
}

export function homeCardView(skill: { id?: string; name?: string; desc?: string; summary?: string }): HomeCardView {
  const title = (skill.name || '').trim() || '未命名技能';
  const icon = (skill.id && ICONS[skill.id]) || ICONS[title] || 'sparkles';
  const summary = (skill.summary || '').trim();
  return {
    icon,
    title,
    desc: summary || shorten(skillDesc(skill.desc || ''))
  };
}

/** 技能入口卡展示说明（含原版主题）：优先用后端下发的 summary，空时回落到技能自己的说明 */
export function homeCardDesc(skill: { id?: string; name?: string; desc?: string; summary?: string }): string {
  const summary = (skill?.summary || '').trim();
  return summary || skillDesc(skill?.desc || '') || '';
}
