/**
 * 自动化「因模块关闭暂停」的前端口径（平台转向 STEP 3 · B2 联动）。
 *
 * 后端事实：引用了已关模块的自动化只在**到点那一刻**被标 pausedByModule（enabled 不变、
 * 排程跳过）；模块重开后由每分钟一次的扫描清标记。此前前端对这两个字段零消费——
 * 卡片照常显示「下次 …」、筛进「进行中」，用户看不出它到点其实不会跑。
 */
import { describe, expect, it } from 'vitest';
import type { AutomationRow } from '@/api/smartdock/assistant/automation';
import {
  badgeOf,
  blockedModule,
  canRunNow,
  isModulePaused,
  matchesAutomationFilter,
  resumePending,
  scheduleLine
} from './pauseState';

function row(over: Partial<AutomationRow> = {}): AutomationRow {
  return {
    id: 1,
    title: '每周汇总重点客户',
    prompt: 'p',
    scheduleType: 'DAILY',
    scheduleTime: '09:00',
    weekdays: null,
    scheduleText: '每天 09:00',
    enabled: '1',
    builtin: '0',
    nextRunAt: '2026-12-15 09:00',
    lastRunAt: null,
    lastStatus: null,
    consecutiveFailures: 0,
    runCount: 0,
    successCount: 0,
    canEdit: true,
    canToggle: true,
    ...over
  };
}

/** 只关了任务中心 */
const missionClosed = (key: string) => key !== 'mission';
const allOpen = () => true;
const allClosed = () => false;

describe('isModulePaused / blockedModule', () => {
  it('isModulePaused 只认后端的标记', () => {
    expect(isModulePaused(row({ pausedByModule: 'mission' }))).toBe(true);
    expect(isModulePaused(row())).toBe(false);
    expect(isModulePaused(row({ enabled: '0' }))).toBe(false);
  });
  it('后端标了、模块还关着：就是那个模块', () => {
    expect(blockedModule(row({ pausedByModule: 'mission', usedModules: ['mission', 'profile'] }), missionClosed)).toBe('mission');
  });
  it('后端还没标（要到点才标），但用过的模块里有现在关着的：前端自己判出来', () => {
    expect(blockedModule(row({ usedModules: ['profile', 'mission'] }), missionClosed)).toBe('mission');
  });
  it('用过的模块都开着：没被挡住', () => {
    expect(blockedModule(row({ usedModules: ['profile'] }), missionClosed)).toBeNull();
    expect(blockedModule(row(), allOpen)).toBeNull();
  });
  it('模块目录里没有的 key 按关着算（ isEnabled 对未知 key 就是 false）', () => {
    const storeLike = (k: string) => k === 'profile' || k === 'billing';
    expect(blockedModule(row({ usedModules: ['something_new'] }), storeLike)).toBe('something_new');
  });
});

describe('resumePending · 模块重开后等扫描清标记', () => {
  it('标着暂停、模块已重开 = 恢复中', () => {
    expect(resumePending(row({ pausedByModule: 'mission' }), allOpen)).toBe(true);
  });
  it('模块还关着 / 没标 = 不在恢复中', () => {
    expect(resumePending(row({ pausedByModule: 'mission' }), missionClosed)).toBe(false);
    expect(resumePending(row(), allOpen)).toBe(false);
  });
});

describe('scheduleLine · 卡片「下次」那一行', () => {
  it('模块还关着：说清是哪个模块、去哪开', () => {
    expect(scheduleLine(row({ pausedByModule: 'mission' }), missionClosed)).toEqual({
      text: '已暂停 · 任务中心未开启',
      title: '下次到点不会运行；在「业务模块」里打开「任务中心」后自动恢复',
      warn: true
    });
  });
  it('后端还没标、模块已关：同一句（不能等到点才改口）', () => {
    expect(scheduleLine(row({ usedModules: ['mission'] }), missionClosed).text).toBe('已暂停 · 任务中心未开启');
  });
  it('模块已重开、扫描还没轮到：如实说是恢复中，不写「下次」', () => {
    expect(scheduleLine(row({ pausedByModule: 'mission' }), allOpen)).toEqual({
      text: '任务中心已重开，一分钟内自动恢复',
      title: '系统每分钟检查一次；点「立即运行」可以马上继续',
      warn: false
    });
  });
  it('用户自己关的：只写「已暂停」', () => {
    expect(scheduleLine(row({ enabled: '0', nextRunAt: null }), allOpen)).toEqual({ text: '已暂停', title: '', warn: false });
  });
  it('正常排程：下次时间照旧', () => {
    expect(scheduleLine(row(), allOpen)).toEqual({ text: '下次 2026-12-15 09:00', title: '', warn: false });
  });
  it('开着但还没算出下次：不编时间', () => {
    expect(scheduleLine(row({ nextRunAt: null }), allOpen).text).toBe('');
  });
  it('不认识的模块 key：原样显示 key，不炸也不写空', () => {
    expect(scheduleLine(row({ pausedByModule: 'something_new' }), allClosed).text).toBe('已暂停 · something_new未开启');
  });
});

describe('matchesAutomationFilter · 五筛选与暂停口径', () => {
  const marked = row({ pausedByModule: 'mission' });
  const derived = row({ usedModules: ['mission'] });
  it('被模块挡住的不算「进行中」（标没标都一样）', () => {
    expect(matchesAutomationFilter(marked, 'ENABLED', missionClosed)).toBe(false);
    expect(matchesAutomationFilter(derived, 'ENABLED', missionClosed)).toBe(false);
    expect(matchesAutomationFilter(row(), 'ENABLED', missionClosed)).toBe(true);
  });
  it('模块重开后恢复算「进行中」', () => {
    expect(matchesAutomationFilter(marked, 'ENABLED', allOpen)).toBe(true);
  });
  it('被模块挡住的算「已暂停」（和用户自己关的同一档）', () => {
    expect(matchesAutomationFilter(marked, 'PAUSED', missionClosed)).toBe(true);
    expect(matchesAutomationFilter(derived, 'PAUSED', missionClosed)).toBe(true);
    expect(matchesAutomationFilter(row({ enabled: '0' }), 'PAUSED', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row(), 'PAUSED', allOpen)).toBe(false);
  });
  it('其余三档照旧，内置项只在「全部」里', () => {
    expect(matchesAutomationFilter(marked, 'ALL', missionClosed)).toBe(true);
    expect(matchesAutomationFilter(row({ lastStatus: 'SUCCESS' }), 'SUCCESS', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row({ lastStatus: 'FAILED' }), 'FAILED', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row({ builtin: '1' }), 'PAUSED', allOpen)).toBe(false);
  });
});

describe('badgeOf · 状态徽标', () => {
  it('被模块挡住的是「已暂停」，不是「还没跑过」', () => {
    expect(badgeOf(row({ usedModules: ['mission'] }), missionClosed)).toEqual({ text: '已暂停', cls: 'st-paused' });
  });
  it('模块重开后按最近一次运行结果走', () => {
    expect(badgeOf(row({ pausedByModule: 'mission', lastStatus: 'SUCCESS' }), allOpen)).toEqual({ text: '已完成', cls: 'st-ok' });
    expect(badgeOf(row({ pausedByModule: 'mission' }), allOpen)).toEqual({ text: '还没跑过', cls: 'st-none' });
  });
});

describe('canRunNow · 「立即运行」要不要拦', () => {
  it('模块还关着：拦住并说明去哪开（后端也会拒，这里提前把话说清楚）', () => {
    expect(canRunNow(row({ usedModules: ['billing'] }), (k) => k !== 'billing')).toEqual({
      ok: false,
      reason: '「账户与账单」模块未开启，打开后才能运行'
    });
  });
  it('模块已重开：放行（后端会顺手清掉暂停标记）', () => {
    expect(canRunNow(row({ pausedByModule: 'billing' }), allOpen)).toEqual({ ok: true, reason: '' });
  });
  it('没被模块挡住的：照常', () => {
    expect(canRunNow(row(), allClosed).ok).toBe(true);
  });
});
