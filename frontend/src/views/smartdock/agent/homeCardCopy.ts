/**
 * 首页四张建议卡的中文短句与线性图标（2026-12-25 设计板 Q4；2026-12-26 5 套主题补全）。
 * - 经典浅色 / 经典深色：保留改版前（df8f7d1d）的名称 / 说明与名称首字字母图标，不套中文短句；
 * - 方案一 / 二 / 三：用这里的中文短句与线性图标。
 * 技能目录里部分内置技能（xlsx / pptx / docx 等）描述是 SKILL.md 英文原文，直接摆上卡会被截断成半句；
 * 这里只做「展示层短句」，点卡/悬停预填仍走真实技能名与说明（prefill.ts），不改变技能本身。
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

interface CardCopy {
  icon: string;
  title?: string;
  desc: string;
}

/** key 同时接受 skill id 与 skills 表展示名：目录换 id 或改中文名时至少命中一边。 */
const COPY: Record<string, CardCopy> = {
  'create-mission': { icon: 'square-check', title: '创建任务', desc: '把零散请求变成清晰待办' },
  创建任务: { icon: 'square-check', desc: '把零散请求变成清晰待办' },
  xlsx: { icon: 'grid', title: '表格（Excel）', desc: '从数据到可下载的表格' },
  '表格（Excel）': { icon: 'grid', desc: '从数据到可下载的表格' },
  'writing-skills': { icon: 'pencil', title: '编写技能', desc: '把重复做法沉淀成技能' },
  编写技能: { icon: 'pencil', desc: '把重复做法沉淀成技能' },
  'writing-plans': { icon: 'menu', title: '写实施计划', desc: '把目标拆成可执行步骤' },
  写实施计划: { icon: 'menu', desc: '把目标拆成可执行步骤' },
  'weekly-report': { icon: 'file-text', title: '写周报', desc: '把一周进展整理成稿' },
  写周报: { icon: 'file-text', desc: '把一周进展整理成稿' },
  urgency: { icon: 'message', title: '催办话术', desc: '写一条有依据、不施压的提醒' },
  催办话术: { icon: 'message', desc: '写一条有依据、不施压的提醒' },
  pptx: { icon: 'presentation', title: '演示文稿（PPT）', desc: '把想法整理成一套幻灯片' },
  '演示文稿（PPT）': { icon: 'presentation', desc: '把想法整理成一套幻灯片' },
  docx: { icon: 'file-text', title: '文档（Word）', desc: '把内容整理成可下载的文档' },
  '文档（Word）': { icon: 'file-text', desc: '把内容整理成可下载的文档' },
  'meeting-minutes': { icon: 'clipboard', title: '会议纪要', desc: '把会议内容整理成结论与待办' },
  会议纪要: { icon: 'clipboard', desc: '把会议内容整理成结论与待办' },
  'data-analysis': { icon: 'chart', title: '问数据', desc: '用一句话查清业务数据' },
  问数据: { icon: 'chart', desc: '用一句话查清业务数据' }
};

/** 中文优先截短：超过 max 个字符折到两行内也能读清（英文兜底原文截断）。 */
function shorten(text: string, max = 26): string {
  const s = (text || '').trim();
  if (s.length <= max) return s;
  return `${s.slice(0, max)}…`;
}

export function homeCardView(skill: { id?: string; name?: string; desc?: string }): HomeCardView {
  const title = (skill.name || '').trim() || '未命名技能';
  const hit = (skill.id && COPY[skill.id]) || COPY[title];
  const fallback = shorten(skillDesc(skill.desc || ''));
  return {
    icon: hit?.icon || 'sparkles',
    title: hit?.title || title,
    desc: hit?.desc || fallback
  };
}

/** 技能入口卡展示说明（含原版主题）：内置技能目录是英文原文，这里统一给中文短句 */
export function homeCardDesc(skill: { id?: string; name?: string; desc?: string }): string {
  const hit = COPY[String(skill?.id || '')] || COPY[String(skill?.name || '')];
  return hit?.desc || skill?.desc || '';
}
