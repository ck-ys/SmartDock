/**
 * 首页四张建议卡的中文短句与线性图标（2026-12-25 设计板 Q4；2026-12-26 5 套主题补全；
 * 2026-12-27 Q1-1 起 5 套主题统一走这里，原版主题不再露出技能原文；
 * 2026-12-27 展示说明改由后端统一下发 summary，前端只保留图标对照）。
 * 技能目录里部分内置技能（xlsx / pptx / docx 等）描述是 SKILL.md 英文原文；优先展示后端下发的
 * summary（中文一句话摘要），没有 summary 时回落到技能自己的说明（去掉「用户说…时」触发词前缀，
 * 英文原文给中文兜底并截短）。点卡/悬停预填仍走真实技能名与说明（prefill.ts），不改变技能本身。
 */
import { skillDesc } from './prefill';

export interface HomeCardView {
  icon: string;
  title: string;
  desc: string;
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

/** 未收录且说明是英文原文（SKILL.md 常见写法）时的中文兜底：卡片上不露出整段英文 */
const FALLBACK_DESC = '让助手按这个技能帮你做';

/** 展示说明：后端 summary 优先；没有 summary 时回落技能自己的说明并做中文兜底 */
function cardDescOf(skill: { desc?: string; summary?: string }): string {
  const summary = (skill.summary || '').trim();
  if (summary) return summary;
  const raw = skillDesc(skill.desc || '');
  if (!raw) return '';
  return /use this skill/i.test(raw) || !/[\u3400-\u9fff]/.test(raw) ? FALLBACK_DESC : raw;
}

export function homeCardView(skill: { id?: string; name?: string; desc?: string; summary?: string }): HomeCardView {
  const title = (skill.name || '').trim() || '未命名技能';
  const icon = (skill.id && ICONS[skill.id]) || ICONS[title] || 'sparkles';
  const summary = (skill.summary || '').trim();
  return {
    icon,
    title,
    desc: summary || shorten(cardDescOf(skill))
  };
}

/** 技能入口卡展示说明（含原版主题）：优先用后端下发的 summary，空时回落到技能自己的说明 */
export function homeCardDesc(skill: { id?: string; name?: string; desc?: string; summary?: string }): string {
  return cardDescOf(skill);
}
