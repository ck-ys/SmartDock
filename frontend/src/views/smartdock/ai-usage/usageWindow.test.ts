/**
 * Q5.7 AI 用量按人汇总：近 30 天窗口标注 + 与明细合计对账显示。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { AiUsageByOperatorRow } from '@/api/smartdock/ai/types';
import { resolveOperatorCallsTotal, resolveOperatorWindowLabel, usageReconcileText } from './usage';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

const ROWS: AiUsageByOperatorRow[] = [
  { operatorId: '1', operatorName: '管理员', calls: 412, tokens: 1000, costAmount: 1, costKnown: true },
  { operatorId: '2', operatorName: '张三', calls: 43, tokens: 100, costAmount: 1, costKnown: true },
  { operatorId: '3', operatorName: '王五', calls: 15, tokens: 100, costAmount: 1, costKnown: true },
  { operatorId: '4', operatorName: '演示账号', calls: 4, tokens: 100, costAmount: 1, costKnown: true }
];

describe('Q5.7 按人汇总窗口与合计', () => {
  it('默认标注近 30 天；后端新增 windowDays / 起止日期字段时按字段展示', () => {
    expect(resolveOperatorWindowLabel({})).toBe('近 30 天');
    expect(resolveOperatorWindowLabel(null)).toBe('近 30 天');
    expect(resolveOperatorWindowLabel({ windowDays: 7 })).toBe('近 7 天');
    expect(resolveOperatorWindowLabel({ days: 14 })).toBe('近 14 天');
    expect(resolveOperatorWindowLabel({ beginDate: '2026-12-01', endDate: '2026-12-30' })).toBe(
      '近 30 天（2026-12-01 ~ 2026-12-30）'
    );
  });

  it('合计优先用后端新增字段，缺省时按行累加', () => {
    expect(resolveOperatorCallsTotal({}, ROWS)).toBe(474);
    expect(resolveOperatorCallsTotal({ callsTotal: 500 }, ROWS)).toBe(500);
    expect(resolveOperatorCallsTotal({ totalCalls: 480 }, ROWS)).toBe(480);
    expect(resolveOperatorCallsTotal(null, null)).toBe(0);
  });
});

describe('Q5.7 按人合计与明细对账文案', () => {
  it('474 vs 476 展示两个数字并说明差 2 次', () => {
    expect(usageReconcileText(474, 476)).toBe('调用明细全部时间共 476 次（比近 30 天多 2 次）');
    expect(usageReconcileText(476, 476)).toBe('与调用明细合计 476 次一致');
    expect(usageReconcileText(476, 474)).toBe('调用明细全部时间共 474 次（比近 30 天少 2 次）');
  });

  it('明细有筛选时按当前筛选口径说；缺明细数时不显示', () => {
    expect(usageReconcileText(474, 476, true)).toBe('调用明细按当前筛选共 476 次');
    expect(usageReconcileText(474, null)).toBe('');
    expect(usageReconcileText(474, undefined)).toBe('');
  });

  it('页面接线：标题带窗口标注、显示合计与对账文案', () => {
    expect(page).toContain('resolveOperatorWindowLabel');
    expect(page).toContain('resolveOperatorCallsTotal');
    expect(page).toContain('usageReconcileText');
    expect(page).toContain('operatorWindowLabel');
    expect(page).toContain('operatorCallsTotal');
    expect(page).toContain('operatorReconcileText');
  });
});
