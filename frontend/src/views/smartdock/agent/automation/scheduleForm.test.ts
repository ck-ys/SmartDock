/**
 * 自动化自定义间隔（Q5）纯函数 + 接线守卫。
 *
 * 口径：
 * - 调度在「每天 / 每周」之外补「每 N 分钟 / 小时 / 天 / 周 / 月 / 年」，间隔 1–200；
 * - 间隔类型提交 scheduleType（MINUTE/HOUR/DAY/WEEK/MONTH/YEAR）+ scheduleInterval（1–200 整数），
 *   不带 weekdays；每天 / 每周照旧；
 * - 校验非法即拒组包，不静默降级；
 * - 提交结构就是 api 的 AutomationPayload（已含 scheduleInterval），不再做类型放宽；
 * - 编辑页预览带 id，后端沿用原节奏锚点，预览与保存后一致。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  INTERVAL_MAX,
  INTERVAL_MIN,
  SCHEDULE_OPTIONS,
  intervalError,
  isIntervalType,
  supportsWeekdays,
  normalizeInterval,
  normalizeScheduleType,
  scheduleFromRow,
  toSchedulePayload,
  unitLabelOf
} from './scheduleForm';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const edit = fs.readFileSync(path.join(HERE, 'edit.vue'), 'utf8');
const api = fs.readFileSync(path.join(HERE, '../../../../api/smartdock/assistant/automation.ts'), 'utf8');

describe('自定义间隔校验（1–200）', () => {
  it('边界 1 与 200 以及 1–200 内整数都通过', () => {
    for (const v of [1, 2, 15, 199, 200, '15']) {
      expect(intervalError(v), `值 ${String(v)} 应通过`).toBe('');
    }
    expect(INTERVAL_MIN).toBe(1);
    expect(INTERVAL_MAX).toBe(200);
  });

  it('0 / 201 / 负数 / 小数 / 空 / 非数字都拒，并给出人话原因', () => {
    expect(intervalError(0)).toBe('间隔填 1–200');
    expect(intervalError(201)).toBe('间隔填 1–200');
    expect(intervalError(-1)).toBe('间隔填 1–200');
    expect(intervalError(1.5)).toBe('间隔要填整数');
    expect(intervalError(null)).toBe('填一个 1–200 的间隔');
    expect(intervalError('')).toBe('填一个 1–200 的间隔');
    expect(intervalError('abc')).toBe('填一个 1–200 的间隔');
    expect(intervalError(undefined)).toBe('填一个 1–200 的间隔');
  });

  it('normalizeInterval 只收合法值，其余回 null', () => {
    expect(normalizeInterval(200)).toBe(200);
    expect(normalizeInterval('20')).toBe(20);
    expect(normalizeInterval(0)).toBeNull();
    expect(normalizeInterval(201)).toBeNull();
    expect(normalizeInterval(1.5)).toBeNull();
    expect(normalizeInterval(null)).toBeNull();
  });
});

describe('调度选项：每天 / 每周 + 六种间隔单位', () => {
  it('选项与单位标签（间隔 1–200 可选）', () => {
    expect(SCHEDULE_OPTIONS.map((o) => o.value)).toEqual([
      'DAILY',
      'WEEKLY',
      'MINUTE',
      'HOUR',
      'DAY',
      'WEEK',
      'MONTH',
      'YEAR'
    ]);
    expect(SCHEDULE_OPTIONS.slice(0, 2).map((o) => o.label)).toEqual(['每天', '每周']);
    expect(SCHEDULE_OPTIONS.slice(2).map((o) => o.label)).toEqual([
      '每 N 分钟',
      '每 N 小时',
      '每 N 天',
      '每 N 周',
      '每 N 月',
      '每 N 年'
    ]);
    for (const t of ['MINUTE', 'HOUR', 'DAY', 'WEEK', 'MONTH', 'YEAR']) {
      expect(isIntervalType(t), t).toBe(true);
    }
    expect(isIntervalType('DAILY')).toBe(false);
    expect(isIntervalType('WEEKLY')).toBe(false);
    expect(isIntervalType(null)).toBe(false);
    expect(unitLabelOf('MINUTE')).toBe('分钟');
    expect(unitLabelOf('HOUR')).toBe('小时');
    expect(unitLabelOf('DAY')).toBe('天');
    expect(unitLabelOf('WEEK')).toBe('周');
    expect(unitLabelOf('MONTH')).toBe('月');
    expect(unitLabelOf('YEAR')).toBe('年');
    expect(unitLabelOf('DAILY')).toBe('');
  });

  it('normalizeScheduleType：大小写 / 未知值（含旧 BUILTIN）落到每天', () => {
    expect(normalizeScheduleType('WEEKLY')).toBe('WEEKLY');
    expect(normalizeScheduleType('month')).toBe('MONTH');
    expect(normalizeScheduleType('MINUTE')).toBe('MINUTE');
    expect(normalizeScheduleType('BUILTIN')).toBe('DAILY');
    expect(normalizeScheduleType(null)).toBe('DAILY');
    expect(normalizeScheduleType('')).toBe('DAILY');
  });
});

describe('提交结构与回填', () => {
  it('DAILY / WEEKLY 不带间隔；WEEKLY 带排序去重后的 weekdays', () => {
    expect(toSchedulePayload({ scheduleType: 'DAILY', scheduleTime: '09:00', weekdays: [3], scheduleInterval: 5 })).toEqual({
      scheduleType: 'DAILY',
      scheduleTime: '09:00'
    });
    expect(
      toSchedulePayload({ scheduleType: 'WEEKLY', scheduleTime: '17:00', weekdays: [5, 1, 5], scheduleInterval: null })
    ).toEqual({ scheduleType: 'WEEKLY', scheduleTime: '17:00', weekdays: '1,5' });
  });

  it('非周间隔类型提交 scheduleInterval 不带 weekdays；每 N 周（WEEK）同时带 weekdays', () => {
    for (const [type, n] of [
      ['MINUTE', 5],
      ['HOUR', 2],
      ['DAY', 3],
      ['MONTH', 6],
      ['YEAR', 1]
    ] as const) {
      const out = toSchedulePayload({ scheduleType: type, scheduleTime: '09:30', weekdays: [2], scheduleInterval: n });
      expect(out).toEqual({ scheduleType: type, scheduleTime: '09:30', scheduleInterval: n });
      expect('weekdays' in out).toBe(false);
    }
    expect(toSchedulePayload({ scheduleType: 'WEEK', scheduleTime: '09:30', weekdays: [5, 1, 5], scheduleInterval: 2 })).toEqual({
      scheduleType: 'WEEK',
      scheduleTime: '09:30',
      scheduleInterval: 2,
      weekdays: '1,5'
    });
    expect(supportsWeekdays('WEEKLY')).toBe(true);
    expect(supportsWeekdays('WEEK')).toBe(true);
    expect(supportsWeekdays('DAY')).toBe(false);
    expect(supportsWeekdays('DAILY')).toBe(false);
  });

  it('WEEK 空周几拒绝组包；回填 WEEK 行保留接口下发的周几列表', () => {
    expect(() => toSchedulePayload({ scheduleType: 'WEEK', scheduleTime: '09:30', weekdays: [], scheduleInterval: 2 })).toThrow('至少选一天');
    expect(scheduleFromRow({ scheduleType: 'WEEK', scheduleTime: '09:00', weekdays: '3,5', scheduleInterval: 2 })).toEqual({
      scheduleType: 'WEEK',
      scheduleTime: '09:00',
      weekdays: [3, 5],
      scheduleInterval: 2
    });
  });

  it('edit.vue 对 WEEKLY 与 WEEK 都渲染周几 chips 并做非空校验', () => {
    expect(edit).toContain('supportsWeekdays(form.scheduleType)');
    expect(edit).not.toMatch(/v-if="form\.scheduleType === 'WEEKLY'" class="day-chips"/);
    expect(edit).toMatch(/supportsWeekdays\(form\.scheduleType\) && form\.weekdays\.length === 0/);
  });

  it('间隔类型缺合法间隔时拒绝组包（不静默降级）', () => {
    expect(() =>
      toSchedulePayload({ scheduleType: 'MINUTE', scheduleTime: '09:00', weekdays: [], scheduleInterval: 0 })
    ).toThrow();
    expect(() =>
      toSchedulePayload({ scheduleType: 'HOUR', scheduleTime: '09:00', weekdays: [], scheduleInterval: null })
    ).toThrow();
    expect(() =>
      toSchedulePayload({ scheduleType: 'YEAR', scheduleTime: '09:00', weekdays: [], scheduleInterval: 201 })
    ).toThrow();
  });

  it('回填：旧 DAILY/WEEKLY 行照旧；新间隔行取 scheduleInterval（缺省 1）', () => {
    expect(scheduleFromRow({ scheduleType: 'WEEKLY', scheduleTime: '17:00', weekdays: '5,1' })).toEqual({
      scheduleType: 'WEEKLY',
      scheduleTime: '17:00',
      weekdays: [5, 1],
      scheduleInterval: 1
    });
    expect(scheduleFromRow({ scheduleType: 'MINUTE', scheduleTime: '09:15', weekdays: null, scheduleInterval: 15 })).toEqual({
      scheduleType: 'MINUTE',
      scheduleTime: '09:15',
      weekdays: [1],
      scheduleInterval: 15
    });
    expect(scheduleFromRow({ scheduleType: 'MONTH', scheduleTime: null, weekdays: null })).toEqual({
      scheduleType: 'MONTH',
      scheduleTime: '09:00',
      weekdays: [1],
      scheduleInterval: 1
    });
    expect(scheduleFromRow({ scheduleType: 'BUILTIN', scheduleTime: '08:00', weekdays: null }).scheduleType).toBe('DAILY');
  });

  it('api 提交结构与行类型都带间隔字段，预览参数带 id（前后端同口径）', () => {
    const payload = api.slice(api.indexOf('export interface AutomationPayload'), api.indexOf('/** 平台转向 Q6-1'));
    expect(payload).toContain('scheduleType: AutomationScheduleType;');
    expect(payload).toContain('scheduleInterval?: number;');
    const row = api.slice(api.indexOf('export interface AutomationRow'), api.indexOf('export interface AutomationRunRow'));
    expect(row).toContain('scheduleInterval?: number | null;');
    expect(api).toMatch(/export function previewSchedule\(params: \{[\s\S]*?id\?: number \| string;/);
  });
});

describe('编辑页接线守卫（Q5 间隔）', () => {
  it('调度下拉走 SCHEDULE_OPTIONS，间隔输入只在间隔类型出现，范围读常量', () => {
    expect(edit).toContain('SCHEDULE_OPTIONS');
    expect(edit).toContain('v-model="form.scheduleType"');
    expect(edit).toContain('v-for="opt in SCHEDULE_OPTIONS"');
    expect(edit).toContain('v-if="isIntervalType(form.scheduleType)"');
    expect(edit).toContain('v-model="form.scheduleInterval"');
    expect(edit).toContain(':min="INTERVAL_MIN"');
    expect(edit).toContain(':max="INTERVAL_MAX"');
    expect(edit).toContain('unitLabelOf(form.scheduleType)');
  });

  it('校验 1–200 挡在保存按钮前，提交与回填都走纯函数，预览带 id', () => {
    expect(edit).toContain('intervalError(form.scheduleInterval)');
    expect(edit).toContain('toSchedulePayload(');
    expect(edit).toContain('const payload: AutomationPayload = {');
    expect(edit).not.toContain('asAutomationPayload(');
    expect(edit).toContain('scheduleFromRow(');
    expect(edit).toContain('scheduleInterval: 1');
    expect(edit).toContain('previewSchedule({ ...params, id: isNew.value ? undefined : id.value })');
  });

  it('旧的每天 / 每周两段按钮已由下拉接管，预览响应间隔变化', () => {
    expect(edit).not.toContain('class="seg"');
    expect(edit).not.toContain('setType(');
    expect(edit).toContain('form.scheduleInterval');
    expect(edit).toMatch(/watch\([\s\S]{0,160}form\.scheduleInterval/);
  });
});
