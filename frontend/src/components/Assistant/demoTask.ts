/**
 * 演示「@点名任务问」现填任务名（2026-12-03，查漏板 G9 回修）。
 *
 * 板上 ★ 要的是「不依赖固定任务名」。12-01 的落地写死了「办公用品需求填报」——那条任务只有跑过
 * 第一幕「信息采集一条龙」才会被现场建出来，而第一幕只对发布人/管理员开放（memberSafe=false），
 * 成员账号永远造不出它、却看得到这一幕，点了一定问空。
 * 现在点那一幕时现查一条「你能看到的任务」（与输入框 @ 选择器同一个接口），把名字填进台词。
 */
import { mentionTasks } from '@/api/smartdock/assistant';

/** 台词里的占位符：点击时换成真实任务名 */
export const TASK_SLOT = '{task}';
/** 卡片悬停提示里占位符的显示词（预览不查接口，也不编一个假任务名） */
export const SLOT_PREVIEW = '你的一条任务';

/** 把每一步里的占位符换成任务名；返回新数组，不改剧本原件 */
export function fillTaskName(steps: string[], name: string): string[] {
  return steps.map((s) => s.split(TASK_SLOT).join(name));
}

/**
 * 取一条当前用户看得到的任务名（取第一条有名字的，与 @ 选择器主池同序）。
 * 没有任务 / 接口失败 → null，由调用方提示「先建一条」——不抛，点演示不该弹一堆红。
 */
export async function pickOwnTaskName(api: typeof mentionTasks = mentionTasks): Promise<string | null> {
  try {
    const res = (await api()) as unknown as { data?: unknown };
    const rows = (Array.isArray(res?.data) ? res.data : []) as Array<{ missionName?: string }>;
    const first = rows.map((r) => String(r?.missionName ?? '').trim()).find((n) => n);
    return first ?? null;
  } catch {
    return null;
  }
}
