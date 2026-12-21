/**
 * 项目工作区 F1（契约 §5.2）：项目文件夹上传状态机。
 * 纯状态机 + 注入上传函数（不碰网络）；守：串行上传 / 进度累计 / 跳过清单 /
 * 失败原因人话 / 只重试失败项 / 最小化恢复 / 取消（dismiss）/ 按 folderId 键控。
 */
import { describe, expect, it, vi } from 'vitest';
import {
  createFolderUploadStore,
  folderUploadFailureReason,
  folderUploadKey,
  type FolderUploadEntry,
  type FolderUploadJob
} from './folderUploadStore';

function entry(relPath: string, size: number): FolderUploadEntry {
  const name = relPath.split(/[\\/]/).pop() || relPath;
  const file = new File([new Uint8Array(Math.min(size, 8))], name, { type: 'text/markdown' });
  return { relPath, size, file };
}

function deferred<T = void>() {
  let resolve!: (value?: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = (value) => res(value as T);
    reject = rej;
  });
  return { promise, resolve, reject };
}

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
  }
}

describe('folderUploadStore：键控与基本字段', () => {
  it('按 folderId 键控（同项目不同任务共用一个批次），没有 folderId 时按 threadId', () => {
    expect(folderUploadKey(123, 't1')).toBe('f:123');
    expect(folderUploadKey('123', 't2')).toBe('f:123');
    expect(folderUploadKey(null, 't1')).toBe('t:t1');
    expect(folderUploadKey('', 't9')).toBe('t:t9');

    const store = createFolderUploadStore({ upload: async () => undefined });
    void store.startUpload({ folderId: 123, folderName: '周会材料', threadId: 't1', files: [entry('说明.md', 10)] });
    expect(store.getBatch(123, 't2')).toBe(store.getBatch(123, 't1'));
    expect(store.getBatch(null, 't1')).toBeUndefined();
    expect(store.current?.folderId).toBe(123);
    expect(store.current?.folderName).toBe('周会材料');
    expect(store.current?.threadId).toBe('t1');
  });

  it('多个项目同时启动：全局串行，后启动的先 queued，前一个结束后才开始', async () => {
    const jobs: string[] = [];
    const gates = new Map<string, ReturnType<typeof deferred>>();
    const store = createFolderUploadStore({
      upload: (job) => {
        jobs.push(job.name);
        const gate = deferred();
        gates.set(job.name, gate);
        return gate.promise;
      }
    });
    const first = store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    const second = store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    expect(store.getBatch(1, 't1')?.status).toBe('uploading');
    expect(store.getBatch(2, 't2')?.status).toBe('queued');
    expect(jobs).toEqual(['a.md']);

    gates.get('a.md')?.resolve();
    await first;
    await flush();
    expect(store.getBatch(1, 't1')?.status).toBe('done');
    expect(store.getBatch(2, 't2')?.status).toBe('uploading');
    expect(jobs).toEqual(['a.md', 'b.md']);

    gates.get('b.md')?.resolve();
    await second;
    expect(store.getBatch(2, 't2')?.status).toBe('done');
    expect(store.activeKey).toBe('f:2');
  });

  it('dismiss 排队的批次：直接移除，不阻塞前一个在传批次', async () => {
    const jobs: string[] = [];
    let releaseA!: () => void;
    const store = createFolderUploadStore({
      upload: (job) => {
        jobs.push(job.name);
        return new Promise<void>((resolve) => {
          releaseA = resolve;
        });
      }
    });
    const first = store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    const second = store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    expect(store.getBatch(2, 't2')?.status).toBe('queued');

    store.dismiss('f:2');
    await second;
    expect(store.getBatch(2, 't2')).toBeUndefined();
    expect(jobs).toEqual(['a.md']);

    releaseA();
    await first;
    expect(store.getBatch(1, 't1')?.status).toBe('done');
    expect(jobs).toEqual(['a.md']);
  });

  it('连续选多个项目：各占一个批次，default active 指向最后启动的', async () => {
    const store = createFolderUploadStore({ upload: async () => undefined });
    await store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    await store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 20)] });
    expect(Object.keys(store.batches).sort()).toEqual(['f:1', 'f:2']);
    expect(store.activeKey).toBe('f:2');
    expect(store.getBatch(1, 't1')?.status).toBe('done');
    expect(store.getBatch(2, 't2')?.status).toBe('done');
  });
});

describe('folderUploadStore：串行上传与进度累计', () => {
  it('按顺序逐个上传，进度按上传事件累计；完成后状态 done、percent 100；回调一次', async () => {
    const jobs: FolderUploadJob[] = [];
    const gates: Array<ReturnType<typeof deferred>> = [];
    const settled: unknown[] = [];
    const store = createFolderUploadStore({
      upload: (job) => {
        jobs.push(job);
        const gate = deferred();
        gates.push(gate);
        return gate.promise;
      }
    });

    const run = store.startUpload({
      folderId: 123,
      folderName: '周会材料',
      threadId: 't1',
      files: [entry('子目录/一.md', 1000), entry('二.md', 1000)],
      onSettled: (b) => settled.push({ status: b.status, done: b.done, failed: b.failed, percent: b.percent })
    });

    // 启动即进入 uploading，第一个文件已发出
    expect(store.current?.status).toBe('uploading');
    expect(store.current?.total).toBe(2);
    expect(store.current?.bytesTotal).toBe(2000);
    expect(store.current?.currentName).toBe('一.md');
    expect(store.current?.percent).toBe(0);
    expect(jobs).toHaveLength(1);
    expect(jobs[0].threadId).toBe('t1');
    expect(jobs[0].folderId).toBe(123);
    expect(jobs[0].name).toBe('一.md');

    // 第一个文件传到一半：500/2000 = 25%
    jobs[0].onProgress(50);
    expect(store.current?.bytesDone).toBe(500);
    expect(store.current?.percent).toBe(25);

    gates[0].resolve();
    await flush();
    expect(store.current?.done).toBe(1);
    expect(store.current?.bytesDone).toBe(1000);
    expect(store.current?.percent).toBe(50);
    expect(store.current?.currentName).toBe('二.md');
    expect(jobs).toHaveLength(2);

    // 第二个文件只走事件进度，还没完成
    jobs[1].onProgress(50);
    expect(store.current?.bytesDone).toBe(1500);
    expect(store.current?.percent).toBe(75);
    // 事件进度封顶 99 不会提前显示 100
    jobs[1].onProgress(100);
    expect(store.current?.percent).toBe(99);
    expect(store.current?.bytesDone).toBe(2000);

    gates[1].resolve();
    await run;
    expect(store.current?.status).toBe('done');
    expect(store.current?.done).toBe(2);
    expect(store.current?.failed).toBe(0);
    expect(store.current?.bytesDone).toBe(2000);
    expect(store.current?.percent).toBe(100);
    expect(store.current?.currentName).toBe('');
    expect(settled).toEqual([{ status: 'done', done: 2, failed: 0, percent: 100 }]);
  });

  it('跳过项进 skippedList（隐藏文件 / 不支持类型），不进上传队列也不显示假成功', async () => {
    const uploaded: string[] = [];
    const store = createFolderUploadStore({
      upload: async (job) => {
        uploaded.push(job.name);
      }
    });
    await store.startUpload({
      folderId: 9,
      threadId: 't9',
      files: [entry('.env', 10), entry('恶意.exe', 10), entry('正常.md', 30)]
    });
    const batch = store.getBatch(9, 't9')!;
    expect(uploaded).toEqual(['正常.md']);
    expect(batch.total).toBe(1);
    expect(batch.done).toBe(1);
    expect(batch.skipped).toBe(2);
    expect(batch.skippedList.map((s) => s.name)).toEqual(['.env', '恶意.exe']);
    expect(batch.skippedList[0].reason).toContain('隐藏文件');
    expect(batch.skippedList[1].reason).toContain('.exe');
    expect(batch.status).toBe('done');
  });

  it('全跳过：不发任何上传请求，状态 done，total 0、skipped 记数，完成回调不触发', async () => {
    const upload = vi.fn(async () => undefined);
    const onSettled = vi.fn();
    const store = createFolderUploadStore({ upload });
    const batch = await store.startUpload({
      folderId: 10,
      threadId: 't10',
      files: [entry('.git/config.md', 10)],
      onSettled
    });
    expect(upload).not.toHaveBeenCalled();
    expect(batch.status).toBe('done');
    expect(batch.total).toBe(0);
    expect(batch.skipped).toBe(1);
    expect(batch.percent).toBe(0);
    expect(onSettled).not.toHaveBeenCalled();
  });
});

describe('folderUploadStore：失败原因归一与只重试失败项', () => {
  it('失败原因归一成人话：网络 / 413 / 500 / 后端 msg', () => {
    expect(folderUploadFailureReason(new TypeError('Network Error'))).toBe('网络异常，请检查网络后重试');
    expect(folderUploadFailureReason({ status: 413, msg: '' })).toBe('文件超过大小限制');
    expect(folderUploadFailureReason({ status: 413, msg: '文件太大：单个文件最多 10 MB' })).toBe(
      '文件太大：单个文件最多 10 MB'
    );
    expect(folderUploadFailureReason({ status: 500, msg: '' })).toBe('上传失败，请稍后重试');
    expect(folderUploadFailureReason({ status: 500, msg: '项目已归档（只读回放），请先恢复项目后再操作' })).toBe(
      '项目已归档（只读回放），请先恢复项目后再操作'
    );
  });

  it('部分失败：成功项保留、失败清单带原因；retryFailed 只重传失败项，成功项不重传', async () => {
    const calls: string[] = [];
    let failB = true;
    let failC = true;
    const settledCount: number[] = [];
    const store = createFolderUploadStore({
      upload: async (job) => {
        calls.push(job.name);
        job.onProgress(100);
        if (job.name === 'b.md' && failB) {
          throw { status: 500, msg: '项目已归档（只读回放），请先恢复项目后再操作' };
        }
        if (job.name === 'c.md' && failC) {
          throw new TypeError('Network Error');
        }
      }
    });

    await store.startUpload({
      folderId: 7,
      threadId: 't7',
      files: [entry('a.md', 100), entry('b.md', 100), entry('c.md', 100)],
      onSettled: () => settledCount.push(1)
    });

    const batch = store.getBatch(7, 't7')!;
    expect(calls).toEqual(['a.md', 'b.md', 'c.md']);
    expect(batch.status).toBe('failed');
    expect(batch.total).toBe(3);
    expect(batch.done).toBe(1);
    expect(batch.failed).toBe(2);
    expect(batch.bytesTotal).toBe(300);
    expect(batch.bytesDone).toBe(100);
    expect(batch.percent).toBe(33);
    expect(batch.failures).toEqual([
      { name: 'b.md', reason: '项目已归档（只读回放），请先恢复项目后再操作' },
      { name: 'c.md', reason: '网络异常，请检查网络后重试' }
    ]);
    expect(settledCount).toHaveLength(1);

    // 重试：只传 b、c，不重传 a
    calls.length = 0;
    failB = false;
    failC = false;
    await store.retryFailed();
    expect(calls).toEqual(['b.md', 'c.md']);
    const after = store.getBatch(7, 't7')!;
    expect(after.status).toBe('done');
    expect(after.total).toBe(3);
    expect(after.done).toBe(3);
    expect(after.failed).toBe(0);
    expect(after.failures).toEqual([]);
    expect(after.bytesDone).toBe(300);
    expect(after.percent).toBe(100);
    expect(settledCount).toHaveLength(2);
  });

  it('重试后仍失败：失败清单换成新一批，成功计数保持累计', async () => {
    let attempts = 0;
    const store = createFolderUploadStore({
      upload: async (job) => {
        if (job.name === 'b.md') {
          attempts++;
          throw { status: 500, msg: `第 ${attempts} 次失败` };
        }
      }
    });
    await store.startUpload({ folderId: 8, threadId: 't8', files: [entry('a.md', 10), entry('b.md', 10)] });
    expect(store.getBatch(8, 't8')!.failures).toEqual([{ name: 'b.md', reason: '第 1 次失败' }]);
    await store.retryFailed(store.activeKey!);
    const after = store.getBatch(8, 't8')!;
    expect(after.status).toBe('failed');
    expect(after.done).toBe(1);
    expect(after.failed).toBe(1);
    expect(after.failures).toEqual([{ name: 'b.md', reason: '第 2 次失败' }]);
  });
});

describe('folderUploadStore：最小化 / 恢复 / 取消', () => {
  it('minimize / restore 作用于指定或当前批次，不影响别的项目批次', async () => {
    const store = createFolderUploadStore({ upload: async () => undefined });
    await store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    await store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    expect(store.current?.minimized).toBe(false);
    store.minimize();
    expect(store.getBatch(2, 't2')?.minimized).toBe(true);
    expect(store.getBatch(1, 't1')?.minimized).toBe(false);
    store.minimize('f:1');
    expect(store.getBatch(1, 't1')?.minimized).toBe(true);
    store.restore();
    expect(store.getBatch(2, 't2')?.minimized).toBe(false);
    expect(store.getBatch(1, 't1')?.minimized).toBe(true);
  });

  it('dismiss：中止在途上传并清掉该批次；后续返回不再改状态', async () => {
    const signals: AbortSignal[] = [];
    let failJob!: (reason?: unknown) => void;
    const store = createFolderUploadStore({
      upload: (job) => {
        signals.push(job.signal);
        return new Promise((_, reject) => {
          failJob = reject;
        });
      }
    });
    const run = store.startUpload({ folderId: 11, threadId: 't11', files: [entry('a.md', 10), entry('b.md', 10)] });
    expect(signals).toHaveLength(1);
    expect(signals[0].aborted).toBe(false);

    store.dismiss();
    expect(signals[0].aborted).toBe(true);
    expect(store.current).toBeNull();
    expect(store.batches).toEqual({});

    failJob({ code: 'ABORT_ERR', msg: '上传已取消' });
    await run;
    expect(store.current).toBeNull();
    expect(signals).toHaveLength(1);
  });

  it('dismiss 当前批次后 activeKey 回落到剩下批次', async () => {
    const store = createFolderUploadStore({ upload: async () => undefined });
    await store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    await store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    store.dismiss('f:2');
    expect(store.activeKey).toBe('f:1');
    expect(store.current?.folderId).toBe(1);
    store.dismiss();
    expect(store.activeKey).toBeNull();
    expect(store.current).toBeNull();
  });

  it('onSettled 是 async 回调且被拒：不冒未处理 rejection，后面的批次照常开始', async () => {
    const unhandled: unknown[] = [];
    const onUnhandled = (reason: unknown) => unhandled.push(reason);
    process.on('unhandledRejection', onUnhandled);
    try {
      const jobs: string[] = [];
      const store = createFolderUploadStore({
        upload: async (job) => {
          jobs.push(job.name);
        }
      });
      const first = store.startUpload({
        folderId: 1,
        threadId: 't1',
        files: [entry('a.md', 10)],
        // 宿主的刷新回调：异步、且会失败
        onSettled: async () => {
          throw new Error('刷新列表失败');
        }
      });
      await first;
      await store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
      // 等一拍宏任务，让可能存在的未处理 rejection 冒出来
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(store.getBatch(1, 't1')?.status).toBe('done');
      expect(store.getBatch(2, 't2')?.status).toBe('done');
      expect(jobs).toEqual(['a.md', 'b.md']);
      expect(unhandled).toEqual([]);
    } finally {
      process.off('unhandledRejection', onUnhandled);
    }
  });
});

/**
 * 第二轮审查回修（2026-12-20，语义审查席查出、主代理亲读代码确认）：
 *   · 同一项目上一批还在传又发起一批，原先直接中止上一批——它没传完的文件既不再传也不提示；
 *   · 换账号 / 切作用域时没有「全部作废」的入口；
 *   · 关掉后来打开的弹框后，之前最小化的在传批次没有入口回到它的进度胶囊。
 */
describe('folderUploadStore：同项目批次排队、全部作废、回到进度胶囊', () => {
  /** 造一个上传函数：传到 gateName 那个文件就卡住，等 gate 放开 */
  function gatedUpload(names: string[], signals: AbortSignal[], gateName: string, gate: Promise<void>) {
    return async (job: FolderUploadJob) => {
      names.push(job.name);
      signals.push(job.signal);
      if (job.name === gateName) {
        await gate;
      }
    };
  }

  /** 等一个承诺，最多 1 秒：兑现了返回 resolved，没兑现返回 pending——「排在后面的批次有没有被放行」用断言说话，不靠整条测试超时 */
  function settledWithin(p: Promise<unknown>): Promise<string> {
    return Promise.race([
      p.then(
        () => 'resolved',
        () => 'rejected'
      ),
      new Promise<string>((r) => setTimeout(() => r('pending'), 1000))
    ]);
  }

  it('同一项目上一批还在传时又发起一批：不掐掉上一批，排在它后面；两批的文件都传完、各自结算一次', async () => {
    const names: string[] = [];
    const signals: AbortSignal[] = [];
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload(names, signals, 'a1.md', gate.promise) });
    const settled: string[] = [];
    const first = store.startUpload({
      folderId: 7,
      threadId: 't1',
      files: [entry('a1.md', 10), entry('a2.md', 10)],
      onSettled: (b) => settled.push(`甲：成功 ${b.done} / 失败 ${b.failed}`)
    });
    expect(names).toEqual(['a1.md']);
    const second = store.startUpload({
      folderId: 7,
      threadId: 't2',
      files: [entry('b1.md', 10)],
      onSettled: (b) => settled.push(`乙：成功 ${b.done} / 失败 ${b.failed}`)
    });
    // 乙在等：甲没被中止、乙的文件还没开始传、状态表里仍是甲的批次
    expect(signals).toHaveLength(1);
    expect(signals[0].aborted).toBe(false);
    expect(store.getBatch(7)?.total).toBe(2);
    expect(store.getBatch(7)?.status).toBe('uploading');

    gate.resolve();
    await first;
    // 乙必须被放行并跑完：甲传完却没放行乙的话，这里等到的是「还在等」
    expect(await settledWithin(second)).toBe('resolved');
    expect(names).toEqual(['a1.md', 'a2.md', 'b1.md']);
    expect(signals[0].aborted).toBe(false);
    expect(settled).toEqual(['甲：成功 2 / 失败 0', '乙：成功 1 / 失败 0']);
    expect(store.getBatch(7)?.status).toBe('done');
    expect(store.getBatch(7)?.threadId).toBe('t2');
  });

  it('同一项目连着发起三批：按先后顺序一批传完再传下一批，三批的文件都传完、各结算一次', async () => {
    const names: string[] = [];
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload(names, [], 'a1.md', gate.promise) });
    const settled: string[] = [];
    const onSettled =
      (tag: string) =>
      (b: { done: number; failed: number }) =>
        settled.push(`${tag}：成功 ${b.done} / 失败 ${b.failed}`);
    const first = store.startUpload({ folderId: 8, threadId: 't1', files: [entry('a1.md', 10), entry('a2.md', 10)], onSettled: onSettled('甲') });
    const second = store.startUpload({ folderId: 8, threadId: 't2', files: [entry('b1.md', 10)], onSettled: onSettled('乙') });
    const third = store.startUpload({ folderId: 8, threadId: 't3', files: [entry('c1.md', 10)], onSettled: onSettled('丙') });
    expect(names).toEqual(['a1.md']);
    gate.resolve();
    await first;
    expect(await settledWithin(second)).toBe('resolved');
    expect(await settledWithin(third)).toBe('resolved');
    expect(names).toEqual(['a1.md', 'a2.md', 'b1.md', 'c1.md']);
    expect(settled).toEqual(['甲：成功 2 / 失败 0', '乙：成功 1 / 失败 0', '丙：成功 1 / 失败 0']);
  });

  it('排在后面等的时候这一轮作废（换了账号 / 作用域）：不再开始、不建批次、不结算；上一批被一并中止', async () => {
    const names: string[] = [];
    const signals: AbortSignal[] = [];
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload(names, signals, 'a1.md', gate.promise) });
    let settledCount = 0;
    const first = store.startUpload({
      folderId: 7,
      threadId: 't1',
      files: [entry('a1.md', 10), entry('a2.md', 10)],
      onSettled: () => {
        settledCount += 1;
      }
    });
    let gone = false;
    const second = store.startUpload({
      folderId: 7,
      threadId: 't2',
      files: [entry('b1.md', 10)],
      abandoned: () => gone,
      onSettled: () => {
        settledCount += 1;
      }
    });
    // 换账号：全部作废
    gone = true;
    store.dismissAll();
    expect(signals[0].aborted).toBe(true);
    expect(store.batches).toEqual({});
    gate.resolve();
    await first;
    // 乙要被放行并就此结束（不建批次）：上一批被作废后却一直不放行乙的话，这里等到的是「还在等」
    expect(await settledWithin(second)).toBe('resolved');
    expect(names).toEqual(['a1.md']);
    expect(store.batches).toEqual({});
    expect(settledCount).toBe(0);
  });

  it('dismissAll：所有批次一并作废——在途的中止、还没轮到的不传、状态表清空', async () => {
    const names: string[] = [];
    const signals: AbortSignal[] = [];
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload(names, signals, 'a.md', gate.promise) });
    const first = store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    const second = store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    expect(names).toEqual(['a.md']);
    store.dismissAll();
    expect(signals[0].aborted).toBe(true);
    expect(store.batches).toEqual({});
    expect(store.current).toBeNull();
    expect(store.activeKey).toBeNull();
    gate.resolve();
    await first;
    expect(await settledWithin(second)).toBe('resolved');
    await flush();
    expect(names).toEqual(['a.md']);
  });

  it('resumeMinimizedInflight：有「最小化且还在传」的批次就把它设为当前批次并返回 true；没有就返回 false、不动当前批次', async () => {
    const names: string[] = [];
    const signals: AbortSignal[] = [];
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload(names, signals, 'a.md', gate.promise) });
    void store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    void store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    store.minimize('f:1');
    expect(store.current?.folderId).toBe(2);
    expect(store.resumeMinimizedInflight()).toBe(true);
    expect(store.current?.folderId).toBe(1);
    // 在传但没最小化：不算（弹框正开着显示它的进度）
    store.restore('f:1');
    expect(store.resumeMinimizedInflight()).toBe(false);
    expect(store.current?.folderId).toBe(1);
    store.dismissAll();
    expect(store.resumeMinimizedInflight()).toBe(false);
    expect(store.current).toBeNull();
    gate.resolve();
    await flush(20);
  });

  it('排着队（等别的项目传完）且最小化的批次也算「还在传」：同样能回到它的进度胶囊', async () => {
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload([], [], 'a.md', gate.promise) });
    void store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    void store.startUpload({ folderId: 2, threadId: 't2', files: [entry('b.md', 10)] });
    expect(store.getBatch(2)?.status).toBe('queued');
    store.minimize('f:2');
    // 「排队等轮到」从用户看就是已经在传：关掉别的弹框后要能回到它的胶囊
    expect(store.resumeMinimizedInflight()).toBe(true);
    expect(store.current?.folderId).toBe(2);
    store.dismissAll();
    gate.resolve();
    await flush(20);
  });

  it('重试还在排队（等别的项目传完）时又往同一项目发起上传：排在重试后面，重试的那次不会被挤掉', async () => {
    const names: string[] = [];
    const gate = deferred<void>();
    let aTries = 0;
    const store = createFolderUploadStore({
      upload: async (job) => {
        names.push(job.name);
        if (job.name === 'hold.md') {
          await gate;
        }
        if (job.name === 'a.md' && (aTries += 1) === 1) {
          throw new Error('第一次故意失败');
        }
      }
    });
    const first = store.startUpload({ folderId: 1, threadId: 't1', files: [entry('a.md', 10)] });
    expect(names).toEqual(['a.md']);
    expect((await first).status).toBe('failed');
    // 另一个项目占着上传队列
    const holding = store.startUpload({ folderId: 2, threadId: 't2', files: [entry('hold.md', 10)] });
    expect(store.getBatch(1)?.status).toBe('failed');
    void store.retryFailed('f:1');
    expect(store.getBatch(1)?.status).toBe('queued');
    // 重试排队期间，又往项目 1 传一批
    const again = store.startUpload({ folderId: 1, threadId: 't3', files: [entry('b.md', 10)] });
    expect(store.getBatch(1)?.threadId).toBe('t1');
    gate.resolve();
    await holding;
    // 重试先跑（a.md 第二次成功），然后才轮到新的一批；不排队的话重试会被新批次顶掉、a.md 永远补不上
    expect(await settledWithin(again)).toBe('resolved');
    await flush(20);
    expect(names).toEqual(['a.md', 'hold.md', 'a.md', 'b.md']);
    expect(store.getBatch(1)?.status).toBe('done');
    expect(store.getBatch(1)?.threadId).toBe('t3');
  });

  it('作废单个还没轮到开传的批次：排在它后面的同项目批次被放行、接着上，不一直干等', async () => {
    const names: string[] = [];
    const gate = deferred<void>();
    const store = createFolderUploadStore({ upload: gatedUpload(names, [], 'hold.md', gate.promise) });
    const holding = store.startUpload({ folderId: 9, threadId: 't0', files: [entry('hold.md', 10)] });
    const first = store.startUpload({ folderId: 1, threadId: 't1', files: [entry('x.md', 10)] });
    expect(store.getBatch(1)?.status).toBe('queued');
    const second = store.startUpload({ folderId: 1, threadId: 't3', files: [entry('y.md', 10)] });
    store.dismiss('f:1');
    // 甲还没轮到开传就被作废：乙要被放行、建好自己的批次去排队，而不是一直等一个已经作废的甲
    await flush(20);
    expect(store.getBatch(1)?.threadId).toBe('t3');
    expect(store.getBatch(1)?.status).toBe('queued');
    expect(names).toEqual(['hold.md']);
    gate.resolve();
    await holding;
    await first;
    expect(await settledWithin(second)).toBe('resolved');
    expect(names).toEqual(['hold.md', 'y.md']);
    expect(store.getBatch(1)?.status).toBe('done');
  });
});
