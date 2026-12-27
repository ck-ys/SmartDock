/**
 * 定时任务模板（2026-12-15 平台转向 Q6-1；2026-12-27 Q5 换平台通用四项）。
 *
 * 四条模板都不依赖任务 demo（不再挂任务模块依赖）；静态目录即页面展示与新建预填的唯一来源，
 * 与后端 GET /assistant/automations/templates（AutomationTemplateCatalog）逐字一致；
 * 页面暂不消费接口，后续要切回接口下发时两边可直接对齐。
 *
 * 规矩：每条 prompt 只承诺自动化真实具备的能力（只读查询 + 汇总 + 通知/会话），
 * 不写「同步到 xxx」「发给谁」这类没有的能力。
 */
export interface AutomationTemplate {
  key: string;
  title: string;
  desc: string;
  prompt: string;
  scheduleType: 'DAILY' | 'WEEKLY';
  scheduleTime: string;
  /** 1=一 … 7=日（仅 WEEKLY 用） */
  weekdays: number[];
}

export const AUTOMATION_TEMPLATES: AutomationTemplate[] = [
  {
    key: 'weekly',
    title: '写周报',
    desc: '每周五 17:00 把本周工作进展汇总成周报',
    prompt: '把这周的工作进展汇总成一段周报草稿：做了什么、哪些延期了、下周要关注什么。数据以工具返回为准，查不到的直说。',
    scheduleType: 'WEEKLY',
    scheduleTime: '17:00',
    weekdays: [5]
  },
  {
    key: 'digest',
    title: '每日工作摘要',
    desc: '每天 08:00 把昨天的工作进展和今天的重点汇总',
    prompt: '把昨天的工作进展和今天要关注的重点汇总成一段摘要，两三句话说清。数据以工具返回为准，查不到的直说。',
    scheduleType: 'DAILY',
    scheduleTime: '08:00',
    weekdays: []
  },
  {
    key: 'docsync',
    title: '文档同步',
    desc: '每周一 09:00 把上周变化整理成可归档的简报',
    prompt: '把上周的变化整理成一份简报文档（Markdown）：按主题分组、写清变化内容，可直接粘贴归档。数据以工具返回为准，查不到的直说。',
    scheduleType: 'WEEKLY',
    scheduleTime: '09:00',
    weekdays: [1]
  },
  {
    key: 'review',
    title: '每周回顾',
    desc: '每周五 18:00 回顾本周完成与没做完的事',
    prompt: '回顾这周完成和没做完的事：列出已完成的、没做完的及原因，并给下周排个优先级。数据以工具返回为准，查不到的直说。',
    scheduleType: 'WEEKLY',
    scheduleTime: '18:00',
    weekdays: [5]
  }
];

export function templateByKey(key: unknown, list: AutomationTemplate[] = AUTOMATION_TEMPLATES): AutomationTemplate | null {
  const k = String(key ?? '');
  return list.find((t) => t.key === k) ?? null;
}
