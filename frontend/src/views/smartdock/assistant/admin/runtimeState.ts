import type { RuntimeHardeningVo, RuntimeVo } from '@/api/smartdock/assistant/runtime';

/**
 * 运行与存储页的六态映射（板 B2「健康优先」，2026-12-12）。
 *
 * 只做纯函数：页面传进加载 / 读失败 / 旧结论三个标志，这里回状态键、色调与人话。
 * 优先级按用户最需要先知道的顺序：读失败 > 旧结论 > 没打开 > 可用 > 不可用；
 * 第一次加载没有数据时是「检测中」，从没测过是「还没检测过」。
 */
export type RuntimeStateKey = 'loading' | 'error' | 'stale' | 'disabled' | 'ready' | 'unavailable';

export interface RuntimeStateInput {
  loading?: boolean;
  error?: boolean;
  stale?: boolean;
  /** 旧结论时标签里的短时间（月-日 时:分） */
  lastCheckShort?: string;
}

export interface RuntimeStateView {
  key: RuntimeStateKey;
  tone: 'ok' | 'warn' | 'bad' | 'muted' | 'info';
  text: string;
}

export function runtimeStateView(rt: RuntimeVo | null | undefined, o: RuntimeStateInput = {}): RuntimeStateView {
  if (o.loading && !rt) return { key: 'loading', tone: 'info', text: '正在检测…' };
  if (o.error) return { key: 'error', tone: 'bad', text: '读取失败' };
  if (!rt) return { key: 'unavailable', tone: 'muted', text: '还没检测过' };
  if (o.stale) return { key: 'stale', tone: 'warn', text: `上次检测于 ${o.lastCheckShort || '时间未知'}` };
  if (!rt.enabled) return { key: 'disabled', tone: 'muted', text: '没打开' };
  if (rt.ready) return { key: 'ready', tone: 'ok', text: rt.statusText || '运行正常' };
  return { key: 'unavailable', tone: 'bad', text: rt.statusText || '不可用' };
}

export interface HardeningGroup {
  key: 'bad' | 'skip' | 'ok';
  label: string;
  rows: RuntimeHardeningVo[];
}

/**
 * 加固清单三态分组（板 B2）：没过 / 没测 / 已通过。
 * measured === false 一律进「没测」，不看 ok——不许把没测的算成通过或失败（裁定 1）。
 */
export function hardeningGroups(list: RuntimeHardeningVo[] | null | undefined): HardeningGroup[] {
  const bad: RuntimeHardeningVo[] = [];
  const skip: RuntimeHardeningVo[] = [];
  const ok: RuntimeHardeningVo[] = [];
  for (const h of list ?? []) {
    if (h.measured === false) skip.push(h);
    else if (h.ok) ok.push(h);
    else bad.push(h);
  }
  return [
    { key: 'bad', label: '没通过的', rows: bad },
    { key: 'skip', label: '没测的', rows: skip },
    { key: 'ok', label: '已通过的', rows: ok }
  ];
}

/**
 * 状态头第二行计数：几句话把「检测几项 / 通过几项 / 未过几项 / 加固几条」说清。
 * 两条路线各算各的：sandbox 数两栏行，legacy 数三步；加固两边同一套。
 */
export function runtimeCountsText(rt: RuntimeVo | null | undefined, mode: 'sandbox' | 'legacy'): string {
  if (!rt) return '';
  const hard = rt.hardening ?? [];
  const hardBad = hard.filter((h) => h.measured !== false && !h.ok).length;
  const hardSkip = hard.filter((h) => h.measured === false).length;
  const hardText = [`加固 ${hard.length} 条`, hardBad ? `未过 ${hardBad}` : '', hardSkip ? `没测 ${hardSkip}` : '']
    .filter(Boolean)
    .join(' · ');

  if (mode === 'sandbox') {
    const rows = (rt.layers ?? []).flatMap((l) => l.rows ?? []);
    const bad = rows.filter((r) => r.state === 'fail').length;
    const miss = rt.missing?.count ?? 0;
    return [`检测 ${rows.length} 项`, bad ? `未过 ${bad}` : '', miss ? `缺 ${miss} 样` : '', hardText]
      .filter(Boolean)
      .join(' · ');
  }
  const steps = rt.steps ?? [];
  const bad = steps.filter((s) => !s.ok).length;
  return [`检测 ${steps.length} 项`, `通过 ${steps.length - bad}`, bad ? `未过 ${bad}` : '', hardText]
    .filter(Boolean)
    .join(' · ');
}
