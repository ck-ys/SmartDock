/**
 * 自动化调度表单口径（Q5 · 2026-12-27 对齐 ZCode）：每天 / 每周之外补
 * 「每 N 分钟 / 小时 / 天 / 周 / 月 / 年」（间隔 1–200）。
 *
 * 前后端同一口径：scheduleType 扩为 DAILY / WEEKLY / MINUTE / HOUR / DAY / WEEK / MONTH / YEAR，
 * 间隔类型再带 scheduleInterval（1–200 的整数）；scheduleTime 是运行时刻，分钟 / 小时类型兼作格子起点
 * （如「每 15 分钟 09:05 起」）。提交结构见 api 的 AutomationPayload（已含 scheduleInterval）。
 */
import type { AutomationRow } from '@/api/smartdock/assistant/automation';

export type IntervalScheduleType = 'MINUTE' | 'HOUR' | 'DAY' | 'WEEK' | 'MONTH' | 'YEAR';

export type ScheduleKind = 'DAILY' | 'WEEKLY' | IntervalScheduleType;

export const INTERVAL_MIN = 1;
export const INTERVAL_MAX = 200;

export interface ScheduleOption {
  value: ScheduleKind;
  label: string;
  /** 间隔单位（分钟 / 小时 / …）；每天 / 每周为空串 */
  unit: string;
}

/** 调度下拉选项：每天 / 每周 + 六种间隔单位 */
export const SCHEDULE_OPTIONS: ScheduleOption[] = [
  { value: 'DAILY', label: '每天', unit: '' },
  { value: 'WEEKLY', label: '每周', unit: '' },
  { value: 'MINUTE', label: '每 N 分钟', unit: '分钟' },
  { value: 'HOUR', label: '每 N 小时', unit: '小时' },
  { value: 'DAY', label: '每 N 天', unit: '天' },
  { value: 'WEEK', label: '每 N 周', unit: '周' },
  { value: 'MONTH', label: '每 N 月', unit: '月' },
  { value: 'YEAR', label: '每 N 年', unit: '年' }
];

const INTERVAL_TYPES = new Set<string>(['MINUTE', 'HOUR', 'DAY', 'WEEK', 'MONTH', 'YEAR']);

export function isIntervalType(type: string | null | undefined): type is IntervalScheduleType {
  return typeof type === 'string' && INTERVAL_TYPES.has(type);
}

/** 需要选周几的调度类型：每周 + 每 N 周 */
export function supportsWeekdays(type: string): boolean {
  return type === 'WEEKLY' || type === 'WEEK';
}

export function unitLabelOf(type: string): string {
  return SCHEDULE_OPTIONS.find((o) => o.value === type)?.unit ?? '';
}

/** 调度类型归一：认得的八种原样（大写）；未知 / 旧值（BUILTIN / 空）落到每天 */
export function normalizeScheduleType(raw: unknown): ScheduleKind {
  const t = typeof raw === 'string' ? raw.trim().toUpperCase() : '';
  return SCHEDULE_OPTIONS.some((o) => o.value === t) ? (t as ScheduleKind) : 'DAILY';
}

/** 间隔校验：合法返回 ''；否则返回人话原因。只对间隔类型调用（每天 / 每周不带间隔）。 */
export function intervalError(raw: unknown): string {
  const value = typeof raw === 'string' && raw.trim() !== '' ? Number(raw) : raw;
  if (value == null || value === '' || typeof value !== 'number' || !Number.isFinite(value)) {
    return '填一个 1–200 的间隔';
  }
  if (!Number.isInteger(value)) return '间隔要填整数';
  if (value < INTERVAL_MIN || value > INTERVAL_MAX) return `间隔填 ${INTERVAL_MIN}–${INTERVAL_MAX}`;
  return '';
}

export function normalizeInterval(raw: unknown): number | null {
  if (intervalError(raw) !== '') return null;
  return Number(raw);
}

export interface SchedulePayloadPart {
  scheduleType: ScheduleKind;
  scheduleTime: string;
  weekdays?: string;
  scheduleInterval?: number;
}

/** 组排序去重后的周几串；没有合法周几时抛错，不静默漏字段 */
function weekdayList(weekdays: number[]): string {
  const list = [...new Set(weekdays)]
    .filter((d) => Number.isInteger(d) && d >= 1 && d <= 7)
    .sort((a, b) => a - b);
  if (!list.length) throw new Error('至少选一天');
  return list.join(',');
}

/**
 * 组调度提交字段（纯函数）：
 * - WEEKLY / WEEK 带排序去重后的 weekdays；其余类型不带；
 * - 六种间隔类型带 scheduleInterval（必须先过 1–200 校验，非法直接抛错，不静默降级）。
 */
export function toSchedulePayload(input: {
  scheduleType: ScheduleKind;
  scheduleTime: string;
  weekdays: number[];
  scheduleInterval?: number | string | null;
}): SchedulePayloadPart {
  const type = normalizeScheduleType(input.scheduleType);
  const out: SchedulePayloadPart = {
    scheduleType: type,
    scheduleTime: input.scheduleTime
  };
  if (supportsWeekdays(type)) {
    out.weekdays = weekdayList(input.weekdays || []);
  }
  if (isIntervalType(type)) {
    const err = intervalError(input.scheduleInterval);
    if (err !== '') throw new Error(err);
    out.scheduleInterval = Number(input.scheduleInterval);
  }
  return out;
}

export interface ScheduleFormState {
  scheduleType: ScheduleKind;
  scheduleTime: string;
  weekdays: number[];
  scheduleInterval: number;
}

/** 接口行 → 调度表单：旧 DAILY/WEEKLY 照旧；新间隔行取 scheduleInterval（旧响应缺字段按 1） */
export function scheduleFromRow(row: {
  scheduleType?: string | null;
  scheduleTime?: string | null;
  weekdays?: string | null;
  scheduleInterval?: number | null;
}): ScheduleFormState {
  const type = normalizeScheduleType(row.scheduleType);
  const weekdays = (row.weekdays || '1')
    .split(',')
    .map((v) => Number(v))
    .filter((v) => Number.isInteger(v) && v >= 1 && v <= 7);
  return {
    scheduleType: type,
    scheduleTime: row.scheduleTime || '09:00',
    weekdays: weekdays.length ? weekdays : [1],
    scheduleInterval: isIntervalType(type) ? normalizeInterval(row.scheduleInterval) ?? INTERVAL_MIN : INTERVAL_MIN
  };
}

