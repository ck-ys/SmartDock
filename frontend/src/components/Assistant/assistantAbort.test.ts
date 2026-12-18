import { describe, expect, it, vi } from 'vitest';
import {
  createInterruptGuard,
  interruptDialogCopy,
  interruptedReceipt,
  shouldConfirmInterrupt,
  type InterruptConfirmOptions,
  type InterruptGuardDeps
} from './assistantAbort';

/** B1 首批止血：生成中切会话/新建必须先确认；确认后只停一次并给「已中断」回执 */
describe('shouldConfirmInterrupt: 什么情况下需要确认', () => {
  it('没有在生成：切会话或新建都不确认', () => {
    expect(shouldConfirmInterrupt({ sending: false, currentThreadId: 't1', targetThreadId: 't2' })).toBe(false);
    expect(shouldConfirmInterrupt({ sending: false, currentThreadId: 't1' })).toBe(false);
  });

  it('生成中点当前正在生成的同一个会话：不确认也不停流', () => {
    expect(shouldConfirmInterrupt({ sending: true, currentThreadId: 't1', targetThreadId: 't1' })).toBe(false);
  });

  it('生成中切到别的会话或新建：必须先确认', () => {
    expect(shouldConfirmInterrupt({ sending: true, currentThreadId: 't1', targetThreadId: 't2' })).toBe(true);
    expect(shouldConfirmInterrupt({ sending: true, currentThreadId: 't1' })).toBe(true);
  });
});

describe('interruptDialogCopy / interruptedReceipt: 人话文案', () => {
  it('切换与新建都有标题、说明当前回答会停止、明确的确认/取消按钮', () => {
    for (const kind of ['switch', 'new'] as const) {
      const c = interruptDialogCopy(kind);
      expect(c.title.length).toBeGreaterThan(0);
      expect(c.message).toContain('当前回答');
      expect(c.message).toMatch(/停止/);
      expect(c.message).toMatch(/取消/);
      expect(c.confirmButtonText).toMatch(/^停止并/);
      expect(c.cancelButtonText).toContain('继续等待');
      expect(c.type).toBe('warning');
    }
    expect(interruptDialogCopy('switch').confirmButtonText).toContain('切换');
    expect(interruptDialogCopy('new').confirmButtonText).toContain('新建');
  });

  it('回执文案明确含「已中断」，并区分切换/新建', () => {
    expect(interruptedReceipt('switch')).toContain('已中断');
    expect(interruptedReceipt('switch')).toContain('切换');
    expect(interruptedReceipt('new')).toContain('已中断');
    expect(interruptedReceipt('new')).toContain('新会话');
  });
});

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeDeps(overrides: Partial<InterruptGuardDeps> = {}) {
  const state = { sending: true, threadId: 'old' };
  const confirm = vi.fn<(opts: InterruptConfirmOptions) => Promise<unknown>>(async () => true);
  const stop = vi.fn();
  const notify = vi.fn();
  const deps: InterruptGuardDeps = {
    getSending: () => state.sending,
    getThreadId: () => state.threadId,
    confirm,
    stop,
    notify,
    ...overrides
  };
  return {
    deps,
    state,
    confirm: deps.confirm as typeof confirm,
    stop: deps.stop as typeof stop,
    notify: deps.notify as typeof notify
  };
}

describe('createInterruptGuard: 宿主入口守卫', () => {
  it('生成中切到别的会话：先弹确认；确认后只 stop 一次并给「已中断」回执', async () => {
    const { deps, confirm, stop, notify } = makeDeps();
    const guard = createInterruptGuard(deps);
    const ok = await guard.proceed('switch', 'next');
    expect(ok).toBe(true);
    expect(confirm).toHaveBeenCalledTimes(1);
    const opts = confirm.mock.calls[0][0];
    expect(opts.title).toContain('切换');
    expect(opts.message).toContain('当前回答');
    expect(stop).toHaveBeenCalledTimes(1);
    expect(stop).toHaveBeenCalledWith(true);
    expect(notify).toHaveBeenCalledTimes(1);
    expect(notify.mock.calls[0][0]).toContain('已中断');
    expect(notify.mock.calls[0][0]).toContain('切换');
  });

  it('取消确认：返回 false，不 stop、不发回执（选中会话也不该被改）', async () => {
    const { deps, confirm, stop, notify } = makeDeps({
      confirm: vi.fn(async () => {
        throw new Error('cancel');
      })
    });
    const guard = createInterruptGuard(deps);
    const ok = await guard.proceed('switch', 'next');
    expect(ok).toBe(false);
    expect(confirm).toHaveBeenCalledTimes(1);
    expect(stop).not.toHaveBeenCalled();
    expect(notify).not.toHaveBeenCalled();
  });

  it('没在生成 / 点当前生成中的同一会话：直接放行，不弹确认不停止', async () => {
    const idle = makeDeps({ getSending: () => false });
    expect(await createInterruptGuard(idle.deps).proceed('switch', 'next')).toBe(true);
    expect(idle.confirm).not.toHaveBeenCalled();
    expect(idle.stop).not.toHaveBeenCalled();

    const same = makeDeps({ getThreadId: () => 'same' });
    expect(await createInterruptGuard(same.deps).proceed('switch', 'same')).toBe(true);
    expect(same.confirm).not.toHaveBeenCalled();
    expect(same.stop).not.toHaveBeenCalled();
  });

  it('确认框还开着时再次触发：并发第二次直接拒绝，不重复弹框/不重复 stop', async () => {
    const d = deferred<boolean>();
    const { deps, confirm, stop } = makeDeps({ confirm: vi.fn(() => d.promise) });
    const guard = createInterruptGuard(deps);
    const first = guard.proceed('new');
    expect(guard.pending).toBe(true);
    expect(await guard.proceed('new')).toBe(false);
    expect(confirm).toHaveBeenCalledTimes(1);
    d.resolve(true);
    expect(await first).toBe(true);
    expect(stop).toHaveBeenCalledTimes(1);
    expect(guard.pending).toBe(false);
  });

  it('确认期间回答已自然结束：不再 stop，也不谎报「已中断」', async () => {
    const d = deferred<boolean>();
    const { deps, state, stop, notify } = makeDeps({ confirm: vi.fn(() => d.promise) });
    const guard = createInterruptGuard(deps);
    const p = guard.proceed('switch', 'next');
    state.sending = false;
    d.resolve(true);
    expect(await p).toBe(true);
    expect(stop).not.toHaveBeenCalled();
    expect(notify).not.toHaveBeenCalled();
  });
});
