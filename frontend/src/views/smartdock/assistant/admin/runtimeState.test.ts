import { describe, expect, it } from 'vitest';
import { hardeningGroups, runtimeCountsText, runtimeStateView } from './runtimeState';

/**
 * 运行与存储页六态 / 加固分组 / 计数（板 B2，2026-12-12）。
 * 纯函数单测：不碰 DOM，页面只负责把标志传进来。
 */

describe('runtimeStateView 六态映射', () => {
  it('第一次加载且没数据 → 检测中（info）', () => {
    expect(runtimeStateView(null, { loading: true })).toEqual({ key: 'loading', tone: 'info', text: '正在检测…' });
  });

  it('读失败优先于其它状态；即使有旧数据也标读取失败', () => {
    const old = { enabled: true, ready: true, statusText: '可用' } as any;
    expect(runtimeStateView(null, { error: true })).toMatchObject({ key: 'error', tone: 'bad', text: '读取失败' });
    expect(runtimeStateView(old, { error: true, stale: true })).toMatchObject({ key: 'error', tone: 'bad' });
  });

  it('旧结论 → 「上次检测于 …」且是警告色；有旧数据没给短时间也不炸', () => {
    const rt = { enabled: true, ready: true, statusText: '运行正常' } as any;
    expect(runtimeStateView(rt, { stale: true, lastCheckShort: '12-12 13:05' })).toEqual({
      key: 'stale',
      tone: 'warn',
      text: '上次检测于 12-12 13:05'
    });
    expect(runtimeStateView(rt, { stale: true }).text).toBe('上次检测于 时间未知');
  });

  it('没打开优先于可用：enabled=false 时就算 ready 也显示没打开', () => {
    expect(runtimeStateView({ enabled: false, ready: true, statusText: '可用' } as any)).toMatchObject({
      key: 'disabled',
      tone: 'muted',
      text: '没打开'
    });
  });

  it('打开且 ready → 可用；打开但没 ready → 不可用（用后端 statusText，没给就兜底）', () => {
    expect(runtimeStateView({ enabled: true, ready: true, statusText: '运行正常' } as any)).toMatchObject({
      key: 'ready',
      tone: 'ok',
      text: '运行正常'
    });
    expect(runtimeStateView({ enabled: true, ready: false, statusText: '连不上沙箱服务' } as any)).toMatchObject({
      key: 'unavailable',
      tone: 'bad',
      text: '连不上沙箱服务'
    });
    expect(runtimeStateView({ enabled: true, ready: false, statusText: '' } as any).text).toBe('不可用');
  });

  it('没有数据且没在加载 → 还没检测过', () => {
    expect(runtimeStateView(undefined)).toMatchObject({ key: 'unavailable', tone: 'muted', text: '还没检测过' });
  });
});

describe('hardeningGroups 加固三态分组', () => {
  it('没测的一定进「没测」，不看 ok 真假；顺序为 没过 / 没测 / 已通过', () => {
    const groups = hardeningGroups([
      { key: 'a', label: 'A', ok: true, detail: '', measured: true },
      { key: 'b', label: 'B', ok: false, detail: '', measured: false },
      { key: 'c', label: 'C', ok: false, detail: '', measured: true }
    ]);
    expect(groups.map((g) => g.key)).toEqual(['bad', 'skip', 'ok']);
    expect(groups[0].rows.map((r) => r.key)).toEqual(['c']);
    expect(groups[1].rows.map((r) => r.key)).toEqual(['b']);
    expect(groups[2].rows.map((r) => r.key)).toEqual(['a']);
  });

  it('旧后端没下发 measured：按 ok 分组，不落进没测', () => {
    const groups = hardeningGroups([{ key: 'a', label: 'A', ok: false, detail: '' }]);
    expect(groups[0].rows).toHaveLength(1);
    expect(groups[1].rows).toHaveLength(0);
  });

  it('null / 空数组都给三组空行（页面可稳定渲染分组标题）', () => {
    expect(hardeningGroups(null).map((g) => g.rows.length)).toEqual([0, 0, 0]);
    expect(hardeningGroups([]).map((g) => g.rows.length)).toEqual([0, 0, 0]);
  });
});

describe('runtimeCountsText 状态头计数', () => {
  it('本地路线：检测 3 项 · 通过 2 · 未过 1 + 加固计数', () => {
    const rt = {
      steps: [
        { key: 'a', label: 'A', ok: true, detail: '', reason: null },
        { key: 'b', label: 'B', ok: true, detail: '', reason: null },
        { key: 'c', label: 'C', ok: false, detail: '', reason: 'x' }
      ],
      hardening: [
        { key: 'h1', label: '', ok: false, detail: '', measured: true },
        { key: 'h2', label: '', ok: false, detail: '', measured: false }
      ]
    } as any;
    expect(runtimeCountsText(rt, 'legacy')).toBe('检测 3 项 · 通过 2 · 未过 1 · 加固 2 条 · 未过 1 · 没测 1');
  });

  it('沙箱路线：数两栏行 + 缺件数；无失败时不写未过', () => {
    const rt = {
      steps: [],
      layers: [
        { key: 'host', rows: [{ key: 'r1', label: '', value: '', state: 'pass' }] },
        { key: 'process', rows: [{ key: 'r2', label: '', value: '', state: 'fail' }] }
      ],
      missing: { count: 2 },
      hardening: []
    } as any;
    expect(runtimeCountsText(rt, 'sandbox')).toBe('检测 2 项 · 未过 1 · 缺 2 样 · 加固 0 条');
    expect(runtimeCountsText({ ...rt, missing: null, layers: [{ key: 'host', rows: [] }] } as any, 'sandbox')).toBe(
      '检测 0 项 · 加固 0 条'
    );
  });

  it('没有数据返回空串（状态头不画计数行）', () => {
    expect(runtimeCountsText(null, 'legacy')).toBe('');
    expect(runtimeCountsText(undefined, 'sandbox')).toBe('');
  });
});
