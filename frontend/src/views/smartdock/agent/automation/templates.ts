/**
 * 定时任务模板（平台转向 Q6-1，2026-12-15）。
 *
 * 这里的静态目录只作**兜底或类型来源**：页面先读后端 GET /assistant/automations/templates
 * （每项带 requiredModules / available / disabledReason，模块未开不隐藏、标灰并说明原因）；
 * 读取失败或旧后端缺字段时再回退到本文件静态四卡并标为可用，避免整页空。
 *
 * 规矩：每条 prompt 只承诺自动化真实具备的能力（只读查询 + 汇总 + 通知/会话），
 * 不写「同步到 xxx」「发给谁」这类没有的能力；名字照板：写周报/查逾期/每日摘要/文档同步。
 */
import { DEFAULT_UNAVAILABLE_REASON } from '../availability';

export interface AutomationTemplate {
  key: string;
  title: string;
  desc: string;
  prompt: string;
  scheduleType: 'DAILY' | 'WEEKLY';
  scheduleTime: string;
  /** 1=一 … 7=日（仅 WEEKLY 用） */
  weekdays: number[];
  /** 依赖的业务模块 key（后端 AutomationTemplateVo.requiredModules；静态兜底=mission） */
  requiredModules: string[];
  /** 依赖模块都开着 = true；false 时页面标灰并显示 disabledReason */
  available: boolean;
  disabledReason: string;
}

export const AUTOMATION_TEMPLATES: AutomationTemplate[] = [
  {
    key: 'weekly',
    title: '写周报',
    desc: '每周五 17:00 汇总本周任务完成与延期，产出周报草稿',
    prompt: '把这周我名下任务的完成情况汇总成一段周报草稿：完成了什么、延期了什么、下周要盯什么。数据以工具返回为准，查不到的直说。',
    scheduleType: 'WEEKLY',
    scheduleTime: '17:00',
    weekdays: [5],
    requiredModules: ['mission'],
    available: true,
    disabledReason: ''
  },
  {
    key: 'overdue',
    title: '查逾期',
    desc: '每天 09:00 列出过了截止时间还没完成的任务',
    prompt: '把已经过了截止时间还没完成的任务列出来，按超期天数排序，标出每条的责任人；没有逾期的也明说一句「本周无逾期」。',
    scheduleType: 'DAILY',
    scheduleTime: '09:00',
    weekdays: [],
    requiredModules: ['mission'],
    available: true,
    disabledReason: ''
  },
  {
    key: 'digest',
    title: '每日摘要',
    desc: '每天 08:00 一段晨间摘要，今天到期和我负责的重点',
    prompt: '把今天到期和我负责的任务汇总成一段晨间摘要，两三句话说清今天的重点和要注意的截止时间。',
    scheduleType: 'DAILY',
    scheduleTime: '08:00',
    weekdays: [],
    requiredModules: ['mission'],
    available: true,
    disabledReason: ''
  },
  {
    key: 'docsync',
    title: '文档同步',
    desc: '每周一 09:00 把上周变化整理成可归档的简报文档',
    prompt: '把上周的任务进展整理成一份简报文档（Markdown）：按任务分组、写清状态变化，可直接粘贴归档。',
    scheduleType: 'WEEKLY',
    scheduleTime: '09:00',
    weekdays: [1],
    requiredModules: ['mission'],
    available: true,
    disabledReason: ''
  }
];

function asStringList(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter((v): v is string => typeof v === 'string' && v.trim() !== '').map((v) => v.trim());
}

function asWeekdays(raw: unknown): number[] {
  if (!Array.isArray(raw)) return [];
  return raw
    .map((v) => Number(v))
    .filter((v) => Number.isInteger(v) && v >= 1 && v <= 7);
}

function normalizeTemplate(row: unknown): AutomationTemplate | null {
  if (!row || typeof row !== 'object') return null;
  const raw = row as Partial<AutomationTemplate>;
  if (typeof raw.key !== 'string' || !raw.key.trim()) return null;
  const available = raw.available !== false;
  const rawReason = typeof raw.disabledReason === 'string' ? raw.disabledReason.trim() : '';
  return {
    key: raw.key.trim(),
    title: typeof raw.title === 'string' && raw.title.trim() ? raw.title.trim() : raw.key.trim(),
    desc: typeof raw.desc === 'string' ? raw.desc : '',
    prompt: typeof raw.prompt === 'string' ? raw.prompt : '',
    scheduleType: raw.scheduleType === 'WEEKLY' ? 'WEEKLY' : 'DAILY',
    scheduleTime: typeof raw.scheduleTime === 'string' && raw.scheduleTime ? raw.scheduleTime : '09:00',
    weekdays: asWeekdays(raw.weekdays),
    requiredModules: asStringList(raw.requiredModules),
    available,
    disabledReason: available ? '' : rawReason || DEFAULT_UNAVAILABLE_REASON
  };
}

/**
 * 接口响应归一化：
 * - 有效行保留 available / disabledReason / requiredModules（缺 available 的旧后端按可用）；
 * - 非数组、空数组或全部是坏行时回退静态 AUTOMATION_TEMPLATES，并强制标为可用。
 */
export function normalizeAutomationTemplates(raw: unknown): AutomationTemplate[] {
  const rows = Array.isArray(raw) ? raw.map(normalizeTemplate).filter((t): t is AutomationTemplate => t !== null) : [];
  if (rows.length > 0) return rows;
  return AUTOMATION_TEMPLATES.map((t) => ({
    ...t,
    weekdays: [...t.weekdays],
    requiredModules: [...t.requiredModules],
    available: true,
    disabledReason: ''
  }));
}

export function templateByKey(key: unknown, list: AutomationTemplate[] = AUTOMATION_TEMPLATES): AutomationTemplate | null {
  const k = String(key ?? '');
  return list.find((t) => t.key === k) ?? null;
}
