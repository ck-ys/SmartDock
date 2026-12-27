import { describe, expect, it } from 'vitest';
import {
  collectPlanDirectory,
  planDirectoryKey,
  planOpenBus,
  planStatusLabel,
  planStepsSummary,
  requestPlanDetailOpen,
  type PlanDirectoryStep
} from './planDirectory';

const steps: PlanDirectoryStep[] = [
  { label: '查数据', state: 'done' },
  { label: '写报告', state: 'run' }
];

/** Q10-11：计划目录（所有回合计划按最新优先列出）+ 卡片点击事件总线 */
describe('planDirectory · 计划目录纯函数（Q10-11）', () => {
  it('收集全部回合计划，按最新在前排序；planId 稳定键，无标题兜底', () => {
    const items = collectPlanDirectory([
      { plan: { planId: 'p-old', title: '旧计划', steps, status: 'confirmed' } },
      { plan: null },
      { plan: { planId: 'p-new', title: ' 新计划 ', steps: [{ label: '第一步', state: 'pending' }], status: 'pending' } }
    ]);
    expect(items.map((p) => p.planId)).toEqual(['p-new', 'p-old']);
    expect(items[0].title).toBe('新计划');
    expect(items[0].key).toBe('id:p-new');
    expect(items[0].turnIndex).toBe(2);
    expect(items[0].status).toBe('pending');
    expect(items[1].steps).toHaveLength(2);
  });

  it('同一 planId 重复出现只保留最新一条；无 planId 用回合下标做键', () => {
    const items = collectPlanDirectory([
      { plan: { planId: 'dup', title: '第一次', steps, status: 'expired' } },
      { plan: { planId: 'dup', title: '第二次', steps, status: 'confirmed' } },
      { plan: { title: '无编号', steps, status: 'pending' } }
    ]);
    expect(items.map((p) => p.title)).toEqual(['无编号', '第二次']);
    expect(items[0].key).toBe('turn:2');
    expect(planDirectoryKey('', 5)).toBe('turn:5');
    expect(planDirectoryKey('abc', 5)).toBe('id:abc');
  });

  it('状态中文标签与步骤摘要（不出现内部英文状态码）', () => {
    expect(planStatusLabel('pending')).toBe('待确认');
    expect(planStatusLabel('confirmed')).toBe('已确认');
    expect(planStatusLabel('cancelled')).toBe('已取消');
    expect(planStatusLabel('adjusted')).toBe('已修改');
    expect(planStatusLabel('expired')).toBe('已失效');
    expect(planStatusLabel(undefined)).toBe('待确认');
    const items = collectPlanDirectory([{ plan: { planId: 'p1', title: '计划', steps, status: 'pending' } }]);
    expect(planStepsSummary(items[0])).toBe('共 2 步 · 已完成 1 步');
  });

  it('PlanCard 点击请求：planId 写入总线且 seq 递增（Workspace 监听后打开详情页签）', () => {
    const before = planOpenBus.state.seq;
    requestPlanDetailOpen('p-open');
    expect(planOpenBus.state.planId).toBe('p-open');
    expect(planOpenBus.state.seq).toBe(before + 1);
    requestPlanDetailOpen('');
    expect(planOpenBus.state.seq).toBe(before + 1);
  });
});
