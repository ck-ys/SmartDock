/**
 * Q10-11 计划目录纯函数：
 * - 从会话回合里收集全部计划（最新在前、同 planId 去重），供右栏「计划」目录页签展示；
 * - 状态中文标签与步骤摘要（界面不直出内部英文状态码）；
 * - 卡片点击事件总线：PlanCard 不能直接拿到右栏状态，经此总线通知 Workspace 打开详情页签。
 */
import { reactive } from 'vue';

export type PlanStepState = 'pending' | 'run' | 'done' | 'edit';
export type PlanStatus = 'pending' | 'confirmed' | 'cancelled' | 'adjusted' | 'expired';

export interface PlanDirectoryStep {
  label: string;
  state: PlanStepState;
}

export interface PlanDirectoryItem {
  key: string;
  planId: string;
  title: string;
  steps: PlanDirectoryStep[];
  status: PlanStatus;
  turnIndex: number;
}

interface PlanSourceTurn {
  plan?: {
    planId?: string;
    title?: string;
    steps?: Array<{ label: string; state: PlanStepState }>;
    status?: PlanStatus;
  } | null;
}

const PLAN_STATUS_LABELS: Record<string, string> = {
  pending: '待确认',
  confirmed: '已确认',
  cancelled: '已取消',
  adjusted: '已修改',
  expired: '已失效'
};

export function planDirectoryKey(planId: string, turnIndex: number): string {
  const id = String(planId || '').trim();
  return id ? `id:${id}` : `turn:${turnIndex}`;
}

/** 状态中文标签；未知或缺失按待确认展示 */
export function planStatusLabel(status?: string): string {
  const key = String(status || '').trim();
  return (key && PLAN_STATUS_LABELS[key]) || '待确认';
}

/** 目录行步骤摘要：共 N 步 · 已完成 M 步 */
export function planStepsSummary(item: Pick<PlanDirectoryItem, 'steps'>): string {
  const steps = item.steps ?? [];
  const done = steps.filter((s) => s.state === 'done').length;
  return `共 ${steps.length} 步 · 已完成 ${done} 步`;
}

/** 收集会话全部计划，最新回合在前；同 planId 只留最新一条 */
export function collectPlanDirectory(turns: PlanSourceTurn[]): PlanDirectoryItem[] {
  const out: PlanDirectoryItem[] = [];
  const seen = new Set<string>();
  const list = Array.isArray(turns) ? turns : [];
  for (let i = list.length - 1; i >= 0; i -= 1) {
    const plan = list[i]?.plan;
    if (!plan) continue;
    const planId = String(plan.planId || '').trim();
    const key = planDirectoryKey(planId, i);
    if (planId) {
      if (seen.has(planId)) continue;
      seen.add(planId);
    }
    const steps: PlanDirectoryStep[] = Array.isArray(plan.steps)
      ? plan.steps.map((s) => ({
          label: String(s?.label ?? ''),
          state: (['pending', 'run', 'done', 'edit'] as const).includes(s?.state as PlanStepState)
            ? (s.state as PlanStepState)
            : 'pending'
        }))
      : [];
    const rawStatus = plan.status as string | undefined;
    const status: PlanStatus = (
      rawStatus === 'confirmed' ||
      rawStatus === 'cancelled' ||
      rawStatus === 'adjusted' ||
      rawStatus === 'expired' ||
      rawStatus === 'pending'
        ? rawStatus
        : 'pending'
    );
    out.push({
      key,
      planId,
      title: String(plan.title || '').trim(),
      steps,
      status,
      turnIndex: i
    });
  }
  return out;
}

/** PlanCard 点击 → Workspace 监听到 seq 变化后打开对应计划的右栏详情页签 */
export const planOpenBus = {
  state: reactive({
    planId: '',
    seq: 0
  })
};

export function requestPlanDetailOpen(planId: string): void {
  const id = String(planId || '').trim();
  if (!id) return;
  planOpenBus.state.planId = id;
  planOpenBus.state.seq += 1;
}
