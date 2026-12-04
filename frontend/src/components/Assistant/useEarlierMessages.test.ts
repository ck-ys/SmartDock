import { describe, expect, it, vi } from 'vitest';
import { useAssistantToasts } from './toastStore';
import { useEarlierMessages, type HistoryRow } from './useEarlierMessages';

// node 环境无 window：真 request 模块一加载就报错；用例全部走注入的 fetchEarlier
vi.mock('@/api/smartdock/assistant', () => ({ listMessages: vi.fn() }));

const PAGE = 100;
/** 造一页历史：id 从 from 起递增 */
const rows = (n: number, from = 5000): HistoryRow[] =>
  Array.from({ length: n }, (_, i) => ({ id: from + i, role: i % 2 ? 'assistant' : 'user', content: 'm' + i }));
const lastToast = () => useAssistantToasts().toasts.value.at(-1)?.text;
const flush = () => new Promise((r) => setTimeout(r, 0));

/** 假宿主：记下重放 / 前插 / 请求，其余按需覆盖。
 *  fetchImpl 只管「回什么」，记账统一在外层；earliestHistoryId 照真实现写——
 *  取最近一次重放的首行 id，会话号对不上或首行没 id 一律 null。 */
function makeDeps(over: Record<string, unknown> = {}) {
  const calls = { rebuild: [] as unknown[][], prepend: [] as unknown[][], fetch: [] as unknown[][] };
  const state = { threadId: 't1', sending: false, queue: [] as unknown[] };
  const deps = {
    state,
    hasVolatilePlanState: () => false,
    rebuildFromHistory: (...a: unknown[]) => void calls.rebuild.push(a),
    earliestHistoryId: (convId?: string | null) => {
      const last = calls.rebuild.at(-1);
      if (!last || last[3] !== convId) {
        return null;
      }
      const id = (last[0] as HistoryRow[])[0]?.id;
      return id === undefined || id === null || id === '' ? null : id;
    },
    prependEarlierHistory: (...a: unknown[]) => void calls.prepend.push(a),
    fetchEarlier: async (...a: unknown[]) => {
      calls.fetch.push(a);
      return (over.fetchImpl as ((...a: unknown[]) => unknown) | undefined)?.(...a) ?? { data: [] };
    },
    ...Object.fromEntries(Object.entries(over).filter(([k]) => k !== 'fetchImpl'))
  };
  return { deps, calls, state };
}

/** 拉取桩：探测（limit=1）回 1 条=还有更早；翻页回 full */
const fetchImplDefault =
  (full: unknown[] = []) =>
  async (_c: unknown, o: { limit: number }) => ({ data: o.limit === 1 ? rows(1) : full });
/** 拉取桩：翻页挂起，等测试放行（探测照常回 1 条） */
function fetchImplPended() {
  let release: (v: unknown) => void = () => {};
  const impl = (_c: unknown, o: { limit: number }) =>
    o.limit === 1 ? Promise.resolve({ data: rows(1) }) : new Promise((r) => (release = r));
  return { impl, release: (v: unknown) => release(v) };
}
const pageFetches = (calls: { fetch: unknown[][] }) => calls.fetch.filter((c) => (c[1] as { limit: number }).limit === PAGE);

describe('useEarlierMessages「加载更早的消息」（G11；两轮多审的守卫逐条钉住）', () => {
  it('首屏满 100 条 → 可能还有更早，先探 1 条；探测回空就收起入口（恰好 100 条不出空按钮）', async () => {
    const { deps, calls } = makeDeps({ fetchImpl: async () => ({ data: [] }) });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    expect(e.hasEarlier.value).toBe(true);
    expect(calls.rebuild[0][3]).toBe('77'); // 重放按会话号记游标
    expect(calls.fetch[0]).toEqual([77, { limit: 1, beforeId: 5000 }]);
    await flush();
    expect(e.hasEarlier.value).toBe(false);
  });

  it('探测回「还有」→ 入口保持显示', async () => {
    const { deps } = makeDeps({ fetchImpl: fetchImplDefault() });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    expect(e.hasEarlier.value).toBe(true);
  });

  it('首屏不足 100 条 → 不显示入口，也不探测', async () => {
    const { deps, calls } = makeDeps();
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(50), 't1', [], 77);
    await flush();
    expect(e.hasEarlier.value).toBe(false);
    expect(calls.fetch).toHaveLength(0);
  });

  it('空会话也回放并把游标复位（保 threadId 的老口径不变）', () => {
    const { deps, calls } = makeDeps();
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    e.applyHistory([], 't9', [], 78);
    expect(calls.rebuild[1][0]).toEqual([]);
    expect(calls.rebuild[1][1]).toBe('t9');
    expect(e.hasEarlier.value).toBe(false);
  });

  it('探测晚归时会话已切走 → 不动当前判断（旧会话的探测结果作废）', async () => {
    let resolveFirst: (v: unknown) => void = () => {};
    const { deps } = makeDeps({
      fetchImpl: (convId: number) =>
        new Promise((r) => {
          if (convId === 1) {
            resolveFirst = r;
          } else {
            r({ data: rows(1) });
          }
        })
    });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 5000), 't1', [], 1);
    e.applyHistory(rows(PAGE, 9000), 't2', [], 2);
    await flush();
    expect(e.hasEarlier.value).toBe(true); // 会话 2 探测到还有更早
    resolveFirst({ data: [] }); // 会话 1 的探测这时才回来
    await flush();
    expect(e.hasEarlier.value).toBe(true);
  });

  it('探测晚归时已开了新会话（游标已清、历史镜像还没换）→ 入口不许被点亮', async () => {
    // 变异验红补的用例：这一刻「最早一条 id」还等于发起探测时的值，只有会话号这一道能挡
    let resolveFirst: (v: unknown) => void = () => {};
    const { deps } = makeDeps({ fetchImpl: () => new Promise((r) => (resolveFirst = r)) });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 5000), 't1', [], 1);
    e.resetEarlierState();
    expect(e.hasEarlier.value).toBe(false);
    resolveFirst({ data: rows(1) });
    await flush();
    expect(e.hasEarlier.value).toBe(false);
  });

  it('回答生成中点「加载更早」→ 提示稍后，不发请求', async () => {
    const { deps, calls, state } = makeDeps();
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    state.sending = true;
    await e.loadEarlier();
    expect(pageFetches(calls)).toHaveLength(0);
    expect(lastToast()).toContain('回答生成中');
  });

  it('有排队消息或待回答的计划卡 → 提示先处理，不发请求（翻页会把它们清掉）', async () => {
    const a = makeDeps();
    const ea = useEarlierMessages(a.deps);
    ea.applyHistory(rows(PAGE), 't1', [], 77);
    a.state.queue.push({ q: 'x' });
    await ea.loadEarlier();
    expect(pageFetches(a.calls)).toHaveLength(0);
    expect(lastToast()).toContain('先把计划卡处理完');

    const b = makeDeps({ hasVolatilePlanState: () => true });
    const eb = useEarlierMessages(b.deps);
    eb.applyHistory(rows(PAGE), 't1', [], 77);
    await eb.loadEarlier();
    expect(pageFetches(b.calls)).toHaveLength(0);
    expect(lastToast()).toContain('先把计划卡处理完');
  });

  it('正常翻一页 → 前插重放（带上原会话的问题行），满页继续显示入口', async () => {
    const { deps, calls } = makeDeps({ fetchImpl: fetchImplDefault(rows(PAGE, 4900)) });
    const e = useEarlierMessages(deps);
    const issues = [{ runId: 'r1' }];
    e.applyHistory(rows(PAGE), 't1', issues as never, 77);
    await flush();
    await e.loadEarlier();
    expect(calls.fetch.at(-1)).toEqual([77, { limit: PAGE, beforeId: 5000 }]);
    expect(calls.prepend).toHaveLength(1);
    expect((calls.prepend[0][0] as HistoryRow[]).length).toBe(PAGE);
    // lastIssues 经 ref 存过（拿到的是响应式代理），比内容不比引用
    expect(calls.prepend[0][1]).toEqual(issues);
    expect(e.hasEarlier.value).toBe(true);
  });

  it('翻到不满一页 → 收起入口', async () => {
    const { deps } = makeDeps({ fetchImpl: fetchImplDefault(rows(30, 4970)) });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    expect(e.hasEarlier.value).toBe(false);
  });

  it('翻空 → 收起入口并提示「没有更早的消息了」', async () => {
    const { deps } = makeDeps({ fetchImpl: fetchImplDefault([]) });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    expect(e.hasEarlier.value).toBe(false);
    expect(lastToast()).toBe('没有更早的消息了');
  });

  it('请求在途时切了会话 → 这一页丢弃并提示，不前插（防串会话）', async () => {
    const pend = fetchImplPended();
    const { deps, calls, state } = makeDeps({ fetchImpl: pend.impl });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    const p = e.loadEarlier();
    expect(e.earlierBusy.value).toBe(true);
    state.threadId = 't2';
    pend.release({ data: rows(PAGE, 4900) });
    await p;
    expect(calls.prepend).toHaveLength(0);
    expect(lastToast()).toContain('会话状态已变化');
    expect(e.earlierBusy.value).toBe(false);
  });

  it('请求在途时又开始生成 → 同样丢弃', async () => {
    const pend = fetchImplPended();
    const { deps, calls, state } = makeDeps({ fetchImpl: pend.impl });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    const p = e.loadEarlier();
    state.sending = true;
    pend.release({ data: rows(PAGE, 4900) });
    await p;
    expect(calls.prepend).toHaveLength(0);
  });

  it('请求失败 → 提示稍后再试，按钮恢复可点', async () => {
    const { deps } = makeDeps({
      fetchImpl: (_c: unknown, o: { limit: number }) => (o.limit === 1 ? Promise.resolve({ data: rows(1) }) : Promise.reject(new Error('500')))
    });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    expect(e.earlierBusy.value).toBe(false);
    expect(lastToast()).toBe('更早的消息加载失败，稍后再试');
  });

  it('在途时连点 → 第二次直接忽略，只发一个请求', async () => {
    const pend = fetchImplPended();
    const { deps, calls } = makeDeps({ fetchImpl: pend.impl });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [], 77);
    await flush();
    const p1 = e.loadEarlier();
    const p2 = e.loadEarlier();
    pend.release({ data: rows(30, 4970) });
    await Promise.all([p1, p2]);
    expect(pageFetches(calls)).toHaveLength(1);
  });

  it('游标为空（新会话 / 没有历史 id）→ 什么都不做', async () => {
    const a = makeDeps();
    const ea = useEarlierMessages(a.deps);
    await ea.loadEarlier(); // 从没回放过：会话号为空
    ea.applyHistory(
      rows(PAGE).map((r) => ({ ...r, id: undefined })),
      't1',
      [],
      77
    );
    await ea.loadEarlier(); // 有会话号但首行没 id
    expect(a.calls.fetch).toHaveLength(0);

    const b = makeDeps({ earliestHistoryId: () => null });
    const eb = useEarlierMessages(b.deps);
    eb.applyHistory(rows(PAGE), 't1', [], 77);
    await eb.loadEarlier();
    expect(b.calls.fetch).toHaveLength(1); // 只有首屏那一次探测
    expect(pageFetches(b.calls)).toHaveLength(0);
  });

  it('resetEarlierState：新会话 / 分支 / 切单位时清游标', () => {
    const { deps } = makeDeps();
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE), 't1', [{ runId: 'r1' }] as never, 77);
    e.resetEarlierState();
    expect(e.curConvId.value).toBeNull();
    expect(e.hasEarlier.value).toBe(false);
    expect(e.lastIssues.value).toEqual([]);
  });
});

/** 更贴近真宿主的假件：真维护一份历史镜像（重放=整份替换、前插=并到前部），
 *  「最早一条 id」取镜像首行——上面的 makeDeps 只记调用，看不见重放后镜像里到底有几条。
 *  2026-12-03 实验库量测抓到的竞态用它复现：清单里再点一次当前会话 → 宿主重拉尾部并整体重放，
 *  在途/已翻出的「更早」页被静默冲掉（1000 条会话，抽屉与工作台同病）。 */
function makeMirrorDeps(over: Record<string, unknown> = {}) {
  const hist = { rows: [] as HistoryRow[], convId: null as string | null };
  const state = { threadId: 't1', sending: false, queue: [] as unknown[] };
  const deps = {
    state,
    hasVolatilePlanState: () => false,
    rebuildFromHistory: (list: HistoryRow[], _tid: unknown, _issues: unknown, convId: string | null | undefined) => {
      hist.rows = list.slice();
      hist.convId = convId ?? null;
    },
    earliestHistoryId: (convId?: string | null) => (convId != null && hist.convId === convId ? hist.rows[0]?.id ?? null : null),
    prependEarlierHistory: (older: HistoryRow[]) => {
      hist.rows = [...older, ...hist.rows];
    },
    fetchEarlier: async (...a: unknown[]) => (over.fetchImpl as ((...a: unknown[]) => unknown) | undefined)?.(...a) ?? { data: [] },
    ...Object.fromEntries(Object.entries(over).filter(([k]) => k !== 'fetchImpl'))
  };
  return { deps, state, hist };
}
/** 尾部 900..999，更早一页 800..899；探测回「还有」 */
const OLDER = rows(PAGE, 800);
const fetchOlder = async (_c: unknown, o: { limit: number }) => ({ data: o.limit === 1 ? rows(1) : OLDER });

describe('useEarlierMessages · 同一会话重开不冲掉已翻出的更早页（2026-12-03 量测抓到的竞态）', () => {
  it('翻出一页后再点一次当前会话（宿主重拉尾部重放）→ 更早页并回去，画面仍是 200 条', async () => {
    const { deps, hist } = makeMirrorDeps({ fetchImpl: fetchOlder });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    expect(hist.rows).toHaveLength(200);
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    expect(hist.rows).toHaveLength(200);
    expect(hist.rows[0]?.id).toBe(800);
    expect(hist.rows.at(-1)?.id).toBe(999);
    expect(e.hasEarlier.value).toBe(true);
  });

  it('重开时尾部已前移（远端来了新消息）→ 新尾部照常显示，接在已翻出的旧页后面', async () => {
    const { deps, hist } = makeMirrorDeps({ fetchImpl: fetchOlder });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    e.applyHistory(rows(PAGE, 950), 't1', [], 77); // 新尾部 950..1049
    const ids = hist.rows.map((r) => r.id);
    expect(ids).toHaveLength(200);
    expect(new Set(ids).size).toBe(200);
    expect(ids.slice(0, 100)).toEqual(OLDER.map((r) => r.id));
    expect(ids.at(-1)).toBe(1049);
  });

  it('翻页在途时同一会话重开（尾部先落地）→ 这一页照常前插', async () => {
    const pend = fetchImplPended();
    const { deps, hist } = makeMirrorDeps({ fetchImpl: pend.impl });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    await flush();
    const p = e.loadEarlier();
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    pend.release({ data: OLDER });
    await p;
    expect(hist.rows).toHaveLength(200);
    expect(lastToast()).not.toContain('已丢弃');
  });

  it('换了会话 → 旧会话翻出的页不跟过来', async () => {
    const { deps, hist } = makeMirrorDeps({ fetchImpl: fetchOlder });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    e.applyHistory(rows(PAGE, 5000), 't2', [], 78);
    expect(hist.rows).toHaveLength(100);
    expect(hist.rows[0]?.id).toBe(5000);
  });

  it('resetEarlierState（新会话/分支）之后再打开 → 从尾部开始，不并回旧页', async () => {
    const { deps, hist } = makeMirrorDeps({ fetchImpl: fetchOlder });
    const e = useEarlierMessages(deps);
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    await flush();
    await e.loadEarlier();
    e.resetEarlierState();
    e.applyHistory(rows(PAGE, 900), 't1', [], 77);
    expect(hist.rows).toHaveLength(100);
  });
});
