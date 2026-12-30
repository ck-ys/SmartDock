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
  capsBadgeOf,
  capsNextOf,
  matchesAutomationFilter,
  moduleOpenOf,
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

describe('blockedModule', () => {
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
  it('其余三档照旧，内置项按自身状态归入筛选（不再被排除）', () => {
    expect(matchesAutomationFilter(marked, 'ALL', missionClosed)).toBe(true);
    expect(matchesAutomationFilter(row({ lastStatus: 'SUCCESS' }), 'SUCCESS', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row({ lastStatus: 'FAILED' }), 'FAILED', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row({ builtin: '1', lastStatus: 'SUCCESS' }), 'SUCCESS', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row({ builtin: '1', lastStatus: 'SUCCESS' }), 'ENABLED', allOpen)).toBe(false);
    expect(matchesAutomationFilter(row({ builtin: '1', enabled: '0' }), 'PAUSED', allOpen)).toBe(true);
    expect(matchesAutomationFilter(row({ builtin: '1', lastStatus: 'FAILED' }), 'FAILED', allOpen)).toBe(true);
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
  it('关闭后徽标一律「已暂停」：内置任务跑过（lastStatus=SUCCESS）也不例外', () => {
    expect(badgeOf(row({ builtin: '1', enabled: '0', lastStatus: 'SUCCESS' }), allOpen)).toEqual({ text: '已暂停', cls: 'st-paused' });
    expect(badgeOf(row({ builtin: '0', enabled: '0', lastStatus: 'FAILED' }), allOpen)).toEqual({ text: '已暂停', cls: 'st-paused' });
  });
  it('一个任务只归一个状态筛选：进行中 / 已完成 / 已暂停 / 失败 两两互斥', () => {
    const keys = ['ENABLED', 'SUCCESS', 'PAUSED', 'FAILED'] as const;
    const samples = [
      row({ builtin: '1', enabled: '1', lastStatus: 'SUCCESS' }),
      row({ builtin: '1', enabled: '0', lastStatus: 'SUCCESS' }),
      row({ builtin: '0', enabled: '0', lastStatus: 'FAILED' }),
      row({ builtin: '0', enabled: '1', lastStatus: 'FAILED' }),
      row({ builtin: '0', enabled: '1', lastStatus: 'SUCCESS' }),
      row({ builtin: '0', enabled: '1', lastStatus: 'RUNNING' }),
      row({ builtin: '1', enabled: '1', lastStatus: null }),
      row({ enabled: '1', pausedByModule: 'mission', lastStatus: 'SUCCESS' })
    ];
    for (const r of samples) {
      const hit = keys.filter((k) => matchesAutomationFilter(r, k, missionClosed));
      expect(hit.length, JSON.stringify(r)).toBeLessThanOrEqual(1);
      const badge = badgeOf(r, missionClosed).text;
      const expectedFilter: Record<string, string[]> = {
        已暂停: ['PAUSED'],
        已完成: ['SUCCESS'],
        失败: ['FAILED'],
        运行中: ['ENABLED'],
        错过: ['ENABLED'],
        还没跑过: ['ENABLED']
      };
      expect(hit).toEqual(expectedFilter[badge]);
      if (r.enabled !== '1' || r.pausedByModule) {
        expect(matchesAutomationFilter(r, 'PAUSED', missionClosed)).toBe(true);
        expect(badgeOf(r, missionClosed).text).toBe('已暂停');
      }
    }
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

describe('moduleOpenOf · 模块目录没读到时不等于「模块全关」', () => {
  /** 目录读到了的样子：列出的 key 开着，其余关着 */
  const loadedStore = (openKeys: string[]) => ({ loaded: true, isEnabled: (k: string) => openKeys.includes(k) });
  it('目录没读到（首屏 / 接口失败）：不知道模块开没开，一律按开着算', () => {
    const notLoaded = { loaded: false, isEnabled: () => false };
    expect(moduleOpenOf(notLoaded)('mission')).toBe(true);
    expect(moduleOpenOf(notLoaded)('something_new')).toBe(true);
  });
  it('目录读到了：按目录现判（目录里没有的 key 还是算关着）', () => {
    const open = moduleOpenOf(loadedStore(['profile']));
    expect(open('profile')).toBe(true);
    expect(open('mission')).toBe(false);
  });
  it('端到端：目录没读到时，用到模块的自动化照写「下次」、「立即运行」不拦、仍算进行中', () => {
    const derived = row({ usedModules: ['mission'] });
    const open = moduleOpenOf({ loaded: false, isEnabled: () => false });
    expect(scheduleLine(derived, open)).toEqual({ text: '下次 2026-12-15 09:00', title: '', warn: false });
    expect(canRunNow(derived, open).ok).toBe(true);
    expect(matchesAutomationFilter(derived, 'ENABLED', open)).toBe(true);
    expect(badgeOf(derived, open).text).not.toBe('已暂停');
  });
  it('同一个目录从没读到变成读到、模块确实关着：结论跟着变', () => {
    const store = { loaded: false, isEnabled: (k: string) => k === 'profile' };
    const open = moduleOpenOf(store);
    const derived = row({ usedModules: ['mission'] });
    expect(scheduleLine(derived, open).warn).toBe(false);
    store.loaded = true;
    expect(scheduleLine(derived, open)).toEqual({
      text: '已暂停 · 任务中心未开启',
      title: '下次到点不会运行；在「业务模块」里打开「任务中心」后自动恢复',
      warn: true
    });
    expect(canRunNow(derived, open).ok).toBe(false);
  });
});

describe('capsBadgeOf / capsNextOf · 能力中心「自动化」节的那一行', () => {
  const next = '2026-12-21 09:00';
  it('被模块挡住：徽标写「已暂停」，那一行说清哪个模块没开、要提醒注意', () => {
    const derived = row({ usedModules: ['mission'], nextRunAt: next });
    expect(capsBadgeOf(derived, missionClosed)).toEqual({ text: '已暂停', cls: 'off' });
    expect(capsNextOf(derived, missionClosed)).toEqual({
      text: '已暂停 · 任务中心未开启',
      title: '下次到点不会运行；在「业务模块」里打开「任务中心」后自动恢复',
      warn: true
    });
  });
  it('没被挡住：照旧「开着 · 下次 …」', () => {
    expect(capsBadgeOf(row({ nextRunAt: next }), missionClosed)).toEqual({ text: '开着', cls: 'on' });
    expect(capsNextOf(row({ nextRunAt: next }), missionClosed)).toEqual({ text: `下次 ${next}`, title: '', warn: false });
  });
  it('用户自己停的：徽标「停着」，那一行不再写「未排期」', () => {
    expect(capsBadgeOf(row({ enabled: '0', nextRunAt: null }), allOpen)).toEqual({ text: '停着', cls: 'off' });
    expect(capsNextOf(row({ enabled: '0', nextRunAt: null }), allOpen).text).toBe('已暂停');
  });
  it('开着但没排期文案：内置项写「内置任务」、其余写「未排期」', () => {
    expect(capsNextOf(row({ builtin: '1', nextRunAt: null }), allOpen).text).toBe('内置任务');
    expect(capsNextOf(row({ nextRunAt: null }), allOpen).text).toBe('未排期');
  });
  it('目录没读到：按没被挡住显示', () => {
    const open = moduleOpenOf({ loaded: false, isEnabled: () => false });
    const derived = row({ usedModules: ['mission'], nextRunAt: next });
    expect(capsBadgeOf(derived, open)).toEqual({ text: '开着', cls: 'on' });
    expect(capsNextOf(derived, open).warn).toBe(false);
  });
});
