// @vitest-environment jsdom
/**
 * 子智能体轮询 composable（WP-E）：
 * - 线程切换重置 store 并重新拉目录；
 * - 有活跃子体时每 1000ms 轮询目录；全部终态后停；
 * - 打开的子体页签按 afterSeq 增量拉 events（seq 去重合并）；终态需连续稳定轮次才收口；
 * - 终态事件超过单页按 afterSeq 分页；失败不计入稳定轮次，refresh 重置 done 并重拉；
 * - 页面 hidden 暂停，恢复可见补一轮；
 * - 目录 / 事件失败静默保留旧数据，不弹窗、不抛未处理拒绝；详情失败最多尝试 5 次；
 * - 目录刷新保留已翻页的 ended，不让首屏剪掉多页页签；
 * - 卸载清理定时器与监听。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, defineComponent, h, nextTick, ref, type Ref } from 'vue';
import { getSubagentRunEvents, getSubagentRuns } from '@/api/smartdock/assistant/subagent';
import { useSubagentPolling, type SubagentPollingApi } from './useSubagentPolling';
import { subagentStore } from './subagentStore';
import { siderTabs } from './siderTabs';
import type { DirectoryVo, EventVo, EventsVo, RunVo } from './subagentTypes';

vi.mock('@/api/smartdock/assistant/subagent', () => ({
  getSubagentRuns: vi.fn(),
  getSubagentRunEvents: vi.fn()
}));

const runsMock = vi.mocked(getSubagentRuns);
const eventsMock = vi.mocked(getSubagentRunEvents);

function subRun(runId: string, over: Partial<RunVo> = {}): RunVo {
  return {
    runId,
    defId: 1,
    slug: 'general-purpose',
    name: `子体${runId}`,
    color: 'blue',
    parentThreadId: 't1',
    parentRunId: 'p1',
    status: 'running',
    taskText: `任务${runId}`,
    latestAction: '处理中',
    resultSummary: null,
    errorMessage: null,
    todoItems: [],
    editedFiles: [],
    startedAt: Date.now() - 3_000,
    endedAt: null,
    elapsedMs: 0,
    updatedAt: 1_000,
    ...over
  };
}

function dir(running: RunVo[], ended: RunVo[] = [], extra: Partial<DirectoryVo> = {}): DirectoryVo {
  return {
    running,
    ended,
    endedTotal: ended.length,
    hasMoreEnded: false,
    page: 1,
    pageSize: 20,
    detail: null,
    ...extra
  };
}

function ev(seq: number, type = 'text', payload: Record<string, unknown> = { delta: `t${seq}` }): EventVo {
  return { seq, type, payload, createdAt: 1_000 + seq };
}

function eventsResp(events: EventVo[], extra: Partial<EventsVo> = {}): EventsVo {
  return {
    events,
    nextSeq: events.length ? events[events.length - 1].seq : 0,
    status: 'running',
    done: false,
    ...extra
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

async function flush(n = 8) {
  for (let i = 0; i < n; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mountPoller(tid: Ref<string>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  let api!: SubagentPollingApi;
  const app = createApp(
    defineComponent({
      setup() {
        api = useSubagentPolling(tid);
        return () => h('div');
      }
    })
  );
  app.mount(host);
  await flush();
  return { host, app, api };
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date('2026-12-19T00:00:00Z'));
  runsMock.mockReset();
  eventsMock.mockReset();
  runsMock.mockResolvedValue(dir([]));
  eventsMock.mockResolvedValue(eventsResp([], { done: true }));
  subagentStore.reset();
  siderTabs.reset();
});

afterEach(() => {
  if (vi.isFakeTimers()) {
    vi.useRealTimers();
  }
  subagentStore.reset();
  siderTabs.reset();
  document.body.innerHTML = '';
});

describe('useSubagentPolling：线程切换、1000ms 轮询与终态停止', () => {
  it('挂载即拉目录（group=all），有活跃子体时每 1000ms 轮询；全部终态后停止', async () => {
    const tid = ref('t1');
    runsMock
      .mockResolvedValueOnce(dir([subRun('r1')]))
      .mockResolvedValueOnce(dir([], [subRun('r1', { status: 'completed', endedAt: Date.now(), elapsedMs: 3_000 })]));
    const { app, host } = await mountPoller(tid);
    try {
      expect(runsMock).toHaveBeenCalledTimes(1);
      expect(runsMock.mock.calls[0][0]).toMatchObject({ threadId: 't1', group: 'all', page: 1, pageSize: 20 });
      expect(subagentStore.state.threadId).toBe('t1');
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.loaded).toBe(true);

      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
      expect(subagentStore.state.running).toEqual([]);
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual(['r1']);
      expect(subagentStore.state.ended[0].status).toBe('completed');

      // 全部终态：不再轮询
      await vi.advanceTimersByTimeAsync(5000);
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('线程切换重置 store 和页签，重新拉新线程目录（旧线程数据不残留）', async () => {
    const tid = ref('t1');
    runsMock.mockResolvedValueOnce(dir([subRun('r1')])).mockResolvedValueOnce(dir([subRun('r2')]));
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('r1');
      siderTabs.showChild('r1', { label: '子体r1' });
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      expect(siderTabs.state.active).toBe('child:r1');

      tid.value = 't2';
      await flush();
      expect(subagentStore.state.threadId).toBe('t2');
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r2']);
      expect(subagentStore.state.openedRunIds).toEqual([]);
      expect(subagentStore.state.eventsByRun).toEqual({});
      expect(siderTabs.state.active).toBe('files');
      expect(runsMock.mock.calls[1][0]).toMatchObject({ threadId: 't2', group: 'all' });
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('卸载后清理定时器：不再继续轮询', async () => {
    const tid = ref('t1');
    runsMock.mockResolvedValue(dir([subRun('r1')]));
    const { app, host } = await mountPoller(tid);
    expect(runsMock).toHaveBeenCalledTimes(1);
    app.unmount();
    host.remove();
    await vi.advanceTimersByTimeAsync(4000);
    await flush();
    expect(runsMock).toHaveBeenCalledTimes(1);
  });
});

describe('useSubagentPolling：打开的只读子会话事件增量', () => {
  it('打开子体页签补拉详情与 events；后续轮询按 afterSeq 增量拉取、去重合并，终态两轮空响应后收口', async () => {
    const tid = ref('t1');
    let dirCalls = 0;
    let completed = false;
    runsMock.mockImplementation(async (params) => {
      if (params.runId === 'old') {
        return dir([], [], {
          detail: subRun('old', {
            name: '老任务',
            status: completed ? 'completed' : 'running',
            endedAt: completed ? Date.now() : null,
            elapsedMs: completed ? 3_000 : 0
          })
        });
      }
      dirCalls++;
      // 首轮目录为空（老 run 不在第一页）；打开页签后单查详情补入，下一轮目录带回它
      if (dirCalls === 1) {
        return dir([]);
      }
      if (!completed) {
        return dir([subRun('old', { name: '老任务', status: 'running' })]);
      }
      return dir([], [subRun('old', { name: '老任务', status: 'completed', endedAt: Date.now(), elapsedMs: 3_000 })]);
    });
    eventsMock
      .mockResolvedValueOnce(eventsResp([ev(1), ev(2)], { status: 'running', done: false }))
      .mockResolvedValueOnce(eventsResp([ev(2), ev(3)], { status: 'running', done: false }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }));
    const { app, host } = await mountPoller(tid);
    try {
      // 页签里打开一个不在当前列表里的老 run：fetchNewlyOpened 走单查详情
      subagentStore.openChildTab('old');
      await flush();
      expect(runsMock).toHaveBeenCalledWith({ threadId: 't1', runId: 'old' });
      expect(subagentStore.findRun('old')?.name).toBe('老任务');
      expect(eventsMock).toHaveBeenCalledWith('old', { threadId: 't1', afterSeq: 0, limit: 500 });
      expect(subagentStore.eventsOf('old').map((e) => e.seq)).toEqual([1, 2]);
      expect(subagentStore.state.eventsLastSeqByRun['old']).toBe(2);
      expect(subagentStore.state.eventsDoneByRun['old']).toBe(false);

      // 下一轮 1000ms：afterSeq=2 增量拉取；重复 seq 2 不重复、新 seq 3 合并，运行中不收口
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenLastCalledWith('old', { threadId: 't1', afterSeq: 2, limit: 500 });
      expect(subagentStore.eventsOf('old').map((e) => e.seq)).toEqual([1, 2, 3]);
      expect(subagentStore.state.eventsLastSeqByRun['old']).toBe(3);
      expect(subagentStore.state.eventsDoneByRun['old']).toBe(false);

      // 目录切到终态：第一轮空响应只算确认一次，不立即 done
      completed = true;
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(3);
      expect(subagentStore.state.eventsDoneByRun['old']).toBe(false);

      // 第二轮空响应才收口，之后不再轮询
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(4);
      expect(subagentStore.state.eventsDoneByRun['old']).toBe(true);
      await vi.advanceTimersByTimeAsync(3000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(4);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('事件拉取失败静默：保留已有事件，只记录 eventsErrorByRun，不抛错', async () => {
    const tid = ref('t1');
    runsMock.mockResolvedValue(dir([subRun('r1')]));
    eventsMock
      .mockResolvedValueOnce(eventsResp([ev(1)]))
      .mockRejectedValueOnce(new Error('网络断了'));
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('r1');
      await flush();
      expect(subagentStore.eventsOf('r1').map((e) => e.seq)).toEqual([1]);

      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(subagentStore.eventsOf('r1').map((e) => e.seq)).toEqual([1]);
      expect(subagentStore.state.eventsErrorByRun['r1']).toBe('事件加载失败');
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('useSubagentPolling：失败静默与 hidden 暂停', () => {
  it('目录请求失败：保留旧数据并写 loadError（目录页可重试），不抛未处理拒绝', async () => {
    const tid = ref('t1');
    runsMock.mockResolvedValueOnce(dir([subRun('r1')])).mockRejectedValueOnce(new Error('网关超时'));
    const { app, host } = await mountPoller(tid);
    try {
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      expect(subagentStore.state.loadError).toBe('网关超时');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('目录重试：retryDirectory() 先清掉旧错误并置为加载中，请求在飞时保持；再失败回到错误条、成功回到列表（Q7-2）', async () => {
    const tid = ref('t1');
    const retryReq = deferred<DirectoryVo>();
    runsMock.mockRejectedValueOnce(new Error('网关超时')).mockReturnValueOnce(retryReq.promise);
    const { api, app, host } = await mountPoller(tid);
    try {
      expect(subagentStore.state.loadError).toBe('网关超时');
      expect(subagentStore.state.loading).toBe(false);

      api.retryDirectory();
      await flush();
      // 请求还没回来时就该这样：旧错误条不能原样占着屏，让用户以为按钮没生效
      expect(subagentStore.state.loadError).toBe('');
      expect(subagentStore.state.loading).toBe(true);
      expect(runsMock).toHaveBeenCalledTimes(2);

      // 这次重试又失败：回到错误条，加载中收起
      retryReq.reject(new Error('网关超时'));
      await flush();
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.loadError).toBe('网关超时');

      // 再点一次重试、这次成功：列表出来，错误清空
      runsMock.mockResolvedValueOnce(dir([subRun('r1')]));
      api.retryDirectory();
      await flush();
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.loadError).toBe('');
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('普通 refresh() 不置 loading：它还被「唤醒轮询 / 停止后刷新 / 专家团状态变化」复用，在那里置 loading 会把「再显示」展开的条数收回去、列表为空时还会画「加载中」', async () => {
    const tid = ref('t1');
    const again = deferred<DirectoryVo>();
    runsMock.mockResolvedValueOnce(dir([])).mockReturnValueOnce(again.promise);
    const { api, app, host } = await mountPoller(tid);
    try {
      expect(subagentStore.state.loading).toBe(false);
      api.refresh();
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
      expect(subagentStore.state.loading).toBe(false);
      again.resolve(dir([]));
      await flush();
      expect(subagentStore.state.loading).toBe(false);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('错误条还在时走普通 refresh()：不置 loading、不清 loadError；请求成功回来错误才被新列表盖掉', async () => {
    const tid = ref('t1');
    const again = deferred<DirectoryVo>();
    runsMock.mockRejectedValueOnce(new Error('网关超时')).mockReturnValueOnce(again.promise);
    const { api, app, host } = await mountPoller(tid);
    try {
      expect(subagentStore.state.loadError).toBe('网关超时');
      api.refresh();
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.loadError).toBe('网关超时');
      again.resolve(dir([]));
      await flush();
      expect(subagentStore.state.loadError).toBe('');
      expect(subagentStore.state.loading).toBe(false);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('有运行中子体、错误条还在时走普通 refresh()：同样不置 loading、不清 loadError（直接调用 / 别名 / 条件调用都不能绕过）', async () => {
    const tid = ref('t1');
    const again = deferred<DirectoryVo>();
    runsMock
      .mockResolvedValueOnce(dir([subRun('r1')]))
      .mockRejectedValueOnce(new Error('网关超时'))
      .mockReturnValueOnce(again.promise);
    const { api, app, host } = await mountPoller(tid);
    try {
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(subagentStore.state.loadError).toBe('网关超时');
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      api.refresh();
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(3);
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.loadError).toBe('网关超时');
      again.resolve(dir([subRun('r1')]));
      await flush();
      expect(subagentStore.state.loadError).toBe('');
      expect(subagentStore.state.loading).toBe(false);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('没有线程、或组件已卸载时，retryDirectory() 不置加载中：这两种情况没有请求会来把它收回去', async () => {
    // ① 没有线程
    const noThread = await mountPoller(ref(''));
    try {
      expect(runsMock).not.toHaveBeenCalled();
      noThread.api.retryDirectory();
      await flush();
      expect(subagentStore.state.loading).toBe(false);
      expect(runsMock).not.toHaveBeenCalled();
    } finally {
      noThread.app.unmount();
      noThread.host.remove();
    }
    // ② 有线程但组件已卸载：线程还在，拦住它的只能是「已卸载」这一条（卸载不会清线程；守卫少了它，就会置一个永远收不回的加载中）
    const unmounted = await mountPoller(ref('t1'));
    expect(runsMock).toHaveBeenCalledTimes(1);
    expect(subagentStore.state.loading).toBe(false);
    unmounted.app.unmount();
    unmounted.host.remove();
    unmounted.api.retryDirectory();
    await flush();
    expect(subagentStore.state.loading).toBe(false);
    expect(runsMock).toHaveBeenCalledTimes(1);
  });

  it('请求还在飞时组件卸载：共享 store 的「加载中」跟着收起，不留下永远收不回的 true（终版补审回修）', async () => {
    const tid = ref('t1');
    const pending = deferred<DirectoryVo>();
    runsMock.mockReturnValueOnce(pending.promise);
    const { app, host } = await mountPoller(tid);
    expect(subagentStore.state.loading).toBe(true);
    app.unmount();
    host.remove();
    // 请求在卸载之后才回来：结果被丢弃（已卸载），但「加载中」不能停在 true（全站共用这一份 store，下一个挂载者会读到它）
    pending.resolve(dir([subRun('r1')]));
    await flush();
    expect(subagentStore.state.loading).toBe(false);
    expect(subagentStore.state.running).toEqual([]);
  });

  it('同线程卸载重挂：store 里已有缓存列表时不再置加载中（目录页不把旧列表换成加载块，终版补审回修）', async () => {
    const tid = ref('t1');
    const pending = deferred<DirectoryVo>();
    runsMock.mockResolvedValueOnce(dir([subRun('r1')])).mockReturnValueOnce(pending.promise);
    const first = await mountPoller(tid);
    expect(subagentStore.state.loaded).toBe(true);
    expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
    expect(subagentStore.state.loading).toBe(false);
    first.app.unmount();
    first.host.remove();
    // 同一线程重新挂载：右栏页签被复位到「文件」，store 里上一趟的列表还在、首轮目录请求还没回来
    const second = await mountPoller(tid);
    try {
      expect(runsMock).toHaveBeenCalledTimes(2);
      expect(subagentStore.state.loaded).toBe(true);
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
      pending.resolve(dir([subRun('r1')]));
      await flush();
      expect(subagentStore.state.loading).toBe(false);
      expect(subagentStore.state.running.map((r) => r.runId)).toEqual(['r1']);
    } finally {
      second.app.unmount();
      second.host.remove();
    }
  });

  it('页面 hidden 时暂停轮询；恢复可见后补拉一轮', async () => {
    let hidden = false;
    const original = Object.getOwnPropertyDescriptor(document, 'hidden');
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => hidden });
    const tid = ref('t1');
    runsMock.mockResolvedValue(dir([subRun('r1')]));
    const { app, host } = await mountPoller(tid);
    try {
      expect(runsMock).toHaveBeenCalledTimes(1);

      hidden = true;
      document.dispatchEvent(new Event('visibilitychange'));
      await vi.advanceTimersByTimeAsync(4000);
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(1);

      hidden = false;
      document.dispatchEvent(new Event('visibilitychange'));
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
    } finally {
      app.unmount();
      host.remove();
      if (original) {
        Object.defineProperty(document, 'hidden', original);
      } else {
        delete (document as unknown as { hidden?: boolean }).hidden;
      }
    }
  });
});

describe('useSubagentPolling：终态事件分页、错误恢复与 refresh', () => {
  it('终态 run 事件超过单页：首屏 500 条不 done，按 afterSeq 继续翻页；满页后两轮空响应才收口', async () => {
    const tid = ref('t1');
    const terminalRun = subRun('r1', { status: 'completed', endedAt: Date.now(), elapsedMs: 3_000 });
    runsMock.mockResolvedValue(dir([], [terminalRun], { endedTotal: 1 }));
    const page1 = Array.from({ length: 500 }, (_, i) => ev(i + 1));
    const page2 = Array.from({ length: 500 }, (_, i) => ev(i + 501));
    eventsMock
      .mockResolvedValueOnce(eventsResp(page1, { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp(page2, { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }));
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('r1');
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(1);
      expect(eventsMock).toHaveBeenNthCalledWith(1, 'r1', { threadId: 't1', afterSeq: 0, limit: 500 });
      expect(subagentStore.eventsOf('r1')).toHaveLength(500);
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(false);

      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(2);
      expect(eventsMock).toHaveBeenNthCalledWith(2, 'r1', { threadId: 't1', afterSeq: 500, limit: 500 });
      expect(subagentStore.eventsOf('r1')).toHaveLength(1000);
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(false);

      // 满页之后第一轮空响应只确认一次，不 done
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(3);
      expect(eventsMock).toHaveBeenNthCalledWith(3, 'r1', { threadId: 't1', afterSeq: 1000, limit: 500 });
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(false);

      // 第二轮空响应才收口，之后不再轮询
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(4);
      expect(eventsMock).toHaveBeenNthCalledWith(4, 'r1', { threadId: 't1', afterSeq: 1000, limit: 500 });
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(true);

      await vi.advanceTimersByTimeAsync(3000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(4);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('终态事件拉取报错不计入稳定轮次：仍保持待拉取，后续成功两轮空响应后收口', async () => {
    const tid = ref('t1');
    const terminalRun = subRun('r1', { status: 'completed', endedAt: Date.now(), elapsedMs: 3_000 });
    runsMock.mockResolvedValue(dir([], [terminalRun], { endedTotal: 1 }));
    eventsMock
      .mockRejectedValueOnce(new Error('网络断了'))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }));
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('r1');
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(1);
      expect(subagentStore.state.eventsStatusByRun['r1']).toBe('error');
      expect(subagentStore.state.eventsErrorByRun['r1']).toBe('事件加载失败');
      expect(subagentStore.state.eventsDoneByRun['r1']).not.toBe(true);

      // 第一次重试拿到空响应：若错误被误计入轮次，这里会直接 done=true
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(2);
      expect(subagentStore.state.eventsStatusByRun['r1']).toBe('ok');
      expect(subagentStore.state.eventsErrorByRun['r1']).toBe('');
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(false);

      // 第二次空响应才收口，之后不再拉取
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(3);
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(true);
      await vi.advanceTimersByTimeAsync(3000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(3);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('refresh() 清除 done 标记并重置稳定计数，重新按游标拉取并再次收口', async () => {
    const tid = ref('t1');
    const terminalRun = subRun('r1', { status: 'completed', endedAt: Date.now(), elapsedMs: 3_000 });
    runsMock.mockResolvedValue(dir([], [terminalRun], { endedTotal: 1 }));
    eventsMock
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([ev(1)], { status: 'completed' }))
      .mockResolvedValueOnce(eventsResp([], { status: 'completed' }));
    const { app, host, api } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('r1');
      await flush();
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(true);
      expect(eventsMock).toHaveBeenCalledTimes(2);

      api.refresh();
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(3);
      expect(eventsMock).toHaveBeenLastCalledWith('r1', { threadId: 't1', afterSeq: 0, limit: 500 });
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(false);
      expect(subagentStore.eventsOf('r1').map((e) => e.seq)).toEqual([1]);

      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(eventsMock).toHaveBeenCalledTimes(4);
      expect(eventsMock).toHaveBeenLastCalledWith('r1', { threadId: 't1', afterSeq: 1, limit: 500 });
      expect(subagentStore.state.eventsDoneByRun['r1']).toBe(true);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('useSubagentPolling：目录多页合并与详情重试', () => {
  it('目录翻页后刷新：prevEnded 与首屏合并，保留第 2 页已结束 run 及其打开页签', async () => {
    const tid = ref('t1');
    const page1 = Array.from({ length: 20 }, (_, i) =>
      subRun(`e${i + 1}`, { status: 'completed', endedAt: 1_000 + (20 - i), elapsedMs: 1_000 })
    );
    const page2 = [subRun('e21', { status: 'completed', endedAt: 500, elapsedMs: 1_000 })];
    runsMock.mockImplementation(async (params) => {
      if (params.group === 'ended') {
        return dir([], page2, { endedTotal: 21, hasMoreEnded: false, page: params.page ?? 2, pageSize: 20 });
      }
      return dir([], page1, { endedTotal: 21, hasMoreEnded: true, page: 1, pageSize: 20 });
    });
    eventsMock.mockResolvedValue(eventsResp([], { status: 'completed' }));
    const { app, host, api } = await mountPoller(tid);
    try {
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual(page1.map((r) => r.runId));

      await api.loadMoreEnded();
      await flush();
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual([...page1.map((r) => r.runId), 'e21']);

      subagentStore.openChildTab('e21');
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual(['e21']);

      api.refresh();
      await flush();
      // 首屏（page 1）里没有 e21，但 prevEnded 合并后仍在，页签不被 pruneDeadTabs 剪掉
      expect(subagentStore.state.ended).toHaveLength(21);
      expect(subagentStore.state.ended.map((r) => r.runId)).toContain('e21');
      expect(subagentStore.state.openedRunIds).toEqual(['e21']);
      expect(subagentStore.state.endedTotal).toBe(21);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('「再显示」请求失败：loadMoreEnded 正常结束不抛、写 loadError、保留已加载页；再点一次重发同一页（审查回修：目录「再显示」回调化）', async () => {
    const tid = ref('t1');
    const page1 = Array.from({ length: 20 }, (_, i) =>
      subRun(`e${i + 1}`, { status: 'completed', endedAt: 1_000 + (20 - i), elapsedMs: 1_000 })
    );
    const page2 = [subRun('e21', { status: 'completed', endedAt: 500, elapsedMs: 1_000 })];
    let failMore = true;
    runsMock.mockImplementation(async (params) => {
      if (params.group === 'ended') {
        if (failMore) {
          throw new Error('网关超时');
        }
        return dir([], page2, { endedTotal: 21, hasMoreEnded: false, page: params.page ?? 2, pageSize: 20 });
      }
      return dir([], page1, { endedTotal: 21, hasMoreEnded: true, page: 1, pageSize: 20 });
    });
    eventsMock.mockResolvedValue(eventsResp([], { status: 'completed' }));
    const { app, host, api } = await mountPoller(tid);
    try {
      // 宿主靠 Promise 完成来调 done 放开按钮：失败也必须「完成」，不能变成未处理的拒绝
      await expect(api.loadMoreEnded()).resolves.toBeUndefined();
      expect(subagentStore.state.loadError).toBe('网关超时');
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual(page1.map((r) => r.runId));

      failMore = false;
      await api.loadMoreEnded();
      await flush();
      // 失败那次不算翻过页：重试仍然请求第 2 页
      const morePages = runsMock.mock.calls.filter(([p]) => p.group === 'ended').map(([p]) => p.page);
      expect(morePages).toEqual([2, 2]);
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual([...page1.map((r) => r.runId), 'e21']);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('目录刷新后端删除已翻页 ended：总数变小后移除该 run 并剪掉打开页签（P2-05）', async () => {
    const tid = ref('t1');
    const page1 = Array.from({ length: 20 }, (_, i) =>
      subRun(`e${i + 1}`, { status: 'completed', endedAt: 1_000 + (20 - i), elapsedMs: 1_000 })
    );
    const page2 = [subRun('e21', { status: 'completed', endedAt: 500, elapsedMs: 1_000 })];
    let deleted = false;
    runsMock.mockImplementation(async (params) => {
      if (params.group === 'ended') {
        return dir([], page2, { endedTotal: 21, hasMoreEnded: false, page: params.page ?? 2, pageSize: 20 });
      }
      if (deleted) {
        return dir([], page1, { endedTotal: 20, hasMoreEnded: false, page: 1, pageSize: 20 });
      }
      return dir([], page1, { endedTotal: 21, hasMoreEnded: true, page: 1, pageSize: 20 });
    });
    eventsMock.mockResolvedValue(eventsResp([], { status: 'completed' }));
    const { app, host, api } = await mountPoller(tid);
    try {
      await api.loadMoreEnded();
      await flush();
      subagentStore.openChildTab('e21');
      await flush();
      expect(subagentStore.state.ended.map((r) => r.runId)).toContain('e21');
      expect(subagentStore.state.openedRunIds).toEqual(['e21']);

      deleted = true;
      api.refresh();
      await flush();
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual(page1.map((r) => r.runId));
      expect(subagentStore.state.ended.some((r) => r.runId === 'e21')).toBe(false);
      expect(subagentStore.state.openedRunIds).toEqual([]);
      expect(subagentStore.state.endedTotal).toBe(20);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('目录刷新删除中间已翻页 ended：按身份重拉已加载页，移除被删 run 且保留尾部 run（P2-05b）', async () => {
    const tid = ref('t1');
    const page1 = Array.from({ length: 20 }, (_, i) =>
      subRun(`e${i + 1}`, { status: 'completed', endedAt: 1_000 + (20 - i), elapsedMs: 1_000 })
    );
    const page2 = Array.from({ length: 5 }, (_, i) =>
      subRun(`e${i + 21}`, { status: 'completed', endedAt: 500 - i, elapsedMs: 1_000 })
    );
    let deleted = false;
    runsMock.mockImplementation(async (params) => {
      if (params.group === 'ended') {
        const rows = deleted ? page2.filter((r) => r.runId !== 'e22') : page2;
        return dir([], rows, {
          endedTotal: deleted ? 24 : 25,
          hasMoreEnded: false,
          page: params.page ?? 2,
          pageSize: 20
        });
      }
      return dir([], page1, {
        endedTotal: deleted ? 24 : 25,
        hasMoreEnded: true,
        page: 1,
        pageSize: 20
      });
    });
    eventsMock.mockResolvedValue(eventsResp([], { status: 'completed' }));
    const { app, host, api } = await mountPoller(tid);
    try {
      await api.loadMoreEnded();
      await flush();
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual([
        ...page1.map((r) => r.runId),
        ...page2.map((r) => r.runId)
      ]);

      subagentStore.openChildTab('e22');
      subagentStore.openChildTab('e25');
      await flush();

      deleted = true;
      api.refresh();
      await flush();
      expect(subagentStore.state.ended.map((r) => r.runId)).toEqual([
        ...page1.map((r) => r.runId),
        'e21',
        'e23',
        'e24',
        'e25'
      ]);
      expect(subagentStore.state.openedRunIds).toEqual(['e25']);
      expect(subagentStore.state.endedTotal).toBe(24);
      expect(subagentStore.state.hasMoreEnded).toBe(false);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('ensureRunDetail 连续失败最多尝试 5 次后停止轮询，不无限重试，并暴露非阻断错误状态', async () => {
    const tid = ref('t1');
    let detailCalls = 0;
    runsMock.mockImplementation(async (params) => {
      if (params.runId === 'old') {
        detailCalls++;
        throw new Error('详情超时');
      }
      throw new Error('目录超时');
    });
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('old');
      await flush();
      expect(detailCalls).toBe(1);
      expect(subagentStore.state.detailErrorByRun['old']).toBe('详情超时');
      expect(subagentStore.state.openedRunIds).toEqual(['old']);

      for (let i = 0; i < 4; i++) {
        await vi.advanceTimersByTimeAsync(1000);
        await flush();
      }
      expect(detailCalls).toBe(5);
      expect(subagentStore.state.detailErrorByRun['old']).toBe('详情超时');

      await vi.advanceTimersByTimeAsync(5000);
      await flush();
      expect(detailCalls).toBe(5);
      expect(runsMock.mock.calls.filter(([p]) => p.runId === 'old')).toHaveLength(5);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('ensureRunDetail 成功后重置失败计数并清除错误，新一轮失败仍可重试满 5 次', async () => {
    const tid = ref('t1');
    let detailCalls = 0;
    let directoryFails = true;
    runsMock.mockImplementation(async (params) => {
      if (params.runId === 'old') {
        detailCalls++;
        if (detailCalls === 5) {
          return dir([], [], { detail: subRun('old', { name: '老任务', status: 'running' }) });
        }
        throw new Error('详情超时');
      }
      if (directoryFails) {
        throw new Error('目录超时');
      }
      return dir([]);
    });
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('old');
      await flush();
      expect(detailCalls).toBe(1);
      expect(subagentStore.state.detailErrorByRun['old']).toBe('详情超时');

      // 先失败 4 次，第 5 次成功（目录一直失败，页签不被剪枝）
      for (let i = 0; i < 3; i++) {
        await vi.advanceTimersByTimeAsync(1000);
        await flush();
      }
      expect(detailCalls).toBe(4);
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(detailCalls).toBe(5);
      expect(subagentStore.findRun('old')?.name).toBe('老任务');
      expect(subagentStore.state.detailErrorByRun['old']).toBe('');

      // 目录恢复为空：首屏不含 old，applyDirectory 剪掉旧页签与旧 run
      directoryFails = false;
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual([]);
      expect(subagentStore.findRun('old')).toBeUndefined();

      // 再次打开同一 run：计数已归零，应重新获得 5 次尝试机会（若未重置会在第 1 次失败后停止）
      directoryFails = true;
      subagentStore.openChildTab('old');
      await flush();
      expect(detailCalls).toBe(6);
      for (let i = 0; i < 4; i++) {
        await vi.advanceTimersByTimeAsync(1000);
        await flush();
      }
      expect(detailCalls).toBe(10);
      expect(subagentStore.state.detailErrorByRun['old']).toBe('详情超时');
      await vi.advanceTimersByTimeAsync(5000);
      await flush();
      expect(detailCalls).toBe(10);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('useSubagentPolling：专家团 teamRunId 服务端过滤', () => {
  it('无过滤不传 teamRunId；切换过滤后带 teamRunId 重拉目录；翻页也带过滤', async () => {
    const tid = ref('t1');
    runsMock.mockResolvedValue(dir([subRun('r-team', { teamRunId: 'tr-1', status: 'completed', elapsedMs: 1_000 })], [], {
      endedTotal: 25,
      hasMoreEnded: true
    }));
    const { app, host, api } = await mountPoller(tid);
    try {
      expect(runsMock.mock.calls[0][0]).not.toHaveProperty('teamRunId');

      siderTabs.setTeamFilter('tr-1');
      await flush();
      const filteredCall = runsMock.mock.calls[runsMock.mock.calls.length - 1][0];
      expect(filteredCall).toMatchObject({ threadId: 't1', teamRunId: 'tr-1', group: 'all' });

      await api.loadMoreEnded();
      await flush();
      const pageCall = runsMock.mock.calls[runsMock.mock.calls.length - 1][0];
      expect(pageCall).toMatchObject({ threadId: 't1', teamRunId: 'tr-1', group: 'ended', page: 2 });
    } finally {
      app.unmount();
      host.remove();
    }
  });
});

describe('useSubagentPolling：并发竞态（N-01 / N-02）', () => {
  it('N-01：点开不在首屏的老 run，详情未回时目录轮询不剪掉刚打开的页签', async () => {
    const tid = ref('t1');
    const oldDetail = deferred<DirectoryVo>();
    const firstEnded = Array.from({ length: 20 }, (_, i) =>
      subRun(`e${i + 1}`, { status: 'completed', endedAt: 1_000 + i, elapsedMs: 1_000 })
    );
    runsMock.mockImplementation((params) => {
      if (params.runId === 'old') {
        return oldDetail.promise;
      }
      return Promise.resolve(dir([subRun('live')], firstEnded, { endedTotal: 30, hasMoreEnded: true }));
    });
    eventsMock.mockResolvedValue(eventsResp([], { done: true }));
    const { app, host } = await mountPoller(tid);
    try {
      subagentStore.openChildTab('old');
      await flush();
      expect(runsMock).toHaveBeenCalledWith({ threadId: 't1', runId: 'old' });
      expect(subagentStore.state.openedRunIds).toEqual(['old']);

      // 目录轮询先回来：old 不在首屏，但详情还在飞，页签不能被剪掉
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual(['old']);

      // 详情回来补进已结束列表，之后目录刷新仍保留
      oldDetail.resolve(dir([], [], { detail: subRun('old', { status: 'completed', endedAt: 1_000, elapsedMs: 1_000 }) }));
      await flush();
      expect(subagentStore.findRun('old')?.runId).toBe('old');
      await vi.advanceTimersByTimeAsync(1000);
      await flush();
      expect(subagentStore.state.openedRunIds).toEqual(['old']);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('N-02：旧线程迟到的目录请求收尾不清新线程的 inFlightDir，refresh 不会并发再发', async () => {
    const tid = ref('t1');
    const p1 = deferred<DirectoryVo>();
    const p2 = deferred<DirectoryVo>();
    const p3 = deferred<DirectoryVo>();
    let call = 0;
    runsMock.mockImplementation(() => {
      call++;
      if (call === 1) return p1.promise;
      if (call === 2) return p2.promise;
      return p3.promise;
    });
    const { app, host, api } = await mountPoller(tid);
    try {
      expect(runsMock).toHaveBeenCalledTimes(1);
      tid.value = 't2';
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
      p1.resolve(dir([]));
      await flush();
      api.refresh();
      await flush();
      expect(runsMock).toHaveBeenCalledTimes(2);
    } finally {
      app.unmount();
      host.remove();
    }
  });

  it('N-02：旧线程迟到的「再显示」收尾不清新线程的 inFlightMore，不会并发多发', async () => {
    const tid = ref('t1');
    const dirP2 = deferred<DirectoryVo>();
    const more1 = deferred<DirectoryVo>();
    const more2 = deferred<DirectoryVo>();
    let dirCalls = 0;
    let moreCalls = 0;
    runsMock.mockImplementation((params) => {
      if (params.group === 'ended') {
        moreCalls++;
        return moreCalls === 1 ? more1.promise : more2.promise;
      }
      dirCalls++;
      return dirCalls === 1 ? Promise.resolve(dir([])) : dirP2.promise;
    });
    const { app, host, api } = await mountPoller(tid);
    try {
      const firstLoad = api.loadMoreEnded();
      await flush();
      expect(moreCalls).toBe(1);

      tid.value = 't2';
      await flush();
      void api.loadMoreEnded();
      await flush();
      expect(moreCalls).toBe(2);

      more1.resolve(dir([], [], { endedTotal: 0, hasMoreEnded: false }));
      await firstLoad;
      await flush();
      void api.loadMoreEnded();
      await flush();
      expect(moreCalls).toBe(2);
    } finally {
      app.unmount();
      host.remove();
    }
  });
});
