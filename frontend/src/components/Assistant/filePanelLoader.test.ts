import { describe, expect, it } from 'vitest';
import { createFileContentLoader } from './filePanelLoader';
import type { FileContentTarget } from './filePanelLoader';
import type { WorkspaceFileContentVo, WorkspaceFileVersionVo } from '@/api/smartdock/assistant/workspaceFile';

/**
 * 写文件落地二轮多审（2026-12-05）第 2 席 S2-2：文件栏「内容 / 版本」加载器的状态口径。
 *
 * 面板的正文区是「错误 > 正在读取 > 内容」的优先级，而且「即将写入」和「已落盘」共用同一个正文区。
 * 宿主带的旧错误 / 旧的「正在读取」要是没清，就会盖住确认卡「查看全部内容」要显示的全文；
 * 换了文件，上一个文件的行数 / 按钮也不该留在底栏上。
 *
 * 纯逻辑：拉内容的函数和报错函数都由测试给，不碰浏览器、不发请求。
 */
function contentOf(path: string): WorkspaceFileContentVo {
  return {
    path,
    name: path,
    ext: 'md',
    content: `# ${path}`,
    truncated: false,
    totalBytes: 20,
    lines: 2,
    bytes: 20,
    version: 1,
    totalVersions: 1,
    current: true,
    writtenAt: Date.now()
  };
}

type Pending = { resolve: () => void; reject: (e: unknown) => void };

function harness() {
  let pending: Pending[] = [];
  const loader = createFileContentLoader({
    fetch: (threadId, path, version) =>
      new Promise<{ content: WorkspaceFileContentVo; versions: WorkspaceFileVersionVo[] }>((resolve, reject) => {
        pending.push({
          resolve: () => resolve({ content: { ...contentOf(path), name: `${threadId}:${path}:${version ?? 'cur'}` }, versions: [{ version: 1, writtenAt: 1, bytes: 20, lines: 2 }] }),
          reject
        });
      }),
    errorMessage: async (e, fallback) => (e instanceof Error ? e.message : fallback)
  });
  return {
    ...loader,
    /** 让排着队的请求全部成功回来 */
    settle: () => {
      const queue = pending;
      pending = [];
      for (const p of queue) p.resolve();
    },
    /** 让最早排队的那个请求失败（其余的还留着） */
    fail: (e: unknown) => {
      pending.shift()?.reject(e);
    },
    queued: () => pending.length
  };
}

const saved = (path: string, version: number | null = null): FileContentTarget => ({ threadId: 't1', mode: 'saved', path, version });
const preview = (path: string): FileContentTarget => ({ threadId: 't1', mode: 'pending', path, version: null });

describe('文件栏内容加载：多审二轮（2026-12-05，第 2 席 S2-2）', () => {
  it('上一个文件读取失败，接着点确认卡「查看全部内容」：旧的「读取失败」不许留在面板上', async () => {
    const h = harness();
    const first = h.load(saved('a.md'));
    h.fail(new Error('读取失败，请稍后再试'));
    await first;
    expect(h.error.value).toBe('读取失败，请稍后再试');

    await h.load(preview('a.md'));

    expect(h.error.value).toBe('');
    expect(h.loading.value).toBe(false);
    expect(h.content.value).toBeNull();
  });

  it('上一个文件还在读取中就切到「查看全部内容」：不显示「正在读取」；旧请求回来了也不改变什么', async () => {
    const h = harness();
    const first = h.load(saved('a.md'));
    expect(h.loading.value).toBe(true);

    await h.load(preview('a.md'));
    expect(h.loading.value).toBe(false);

    h.settle();
    await first;
    expect(h.loading.value, '旧请求收尾时不许把「正在读取」重新点着').toBe(false);
    expect(h.content.value, '旧请求的内容不许盖到「即将写入」上').toBeNull();
  });

  it('换了一个文件：上一个文件的内容立刻清掉（底栏的行数 / 按钮不跟着上一个文件走）', async () => {
    const h = harness();
    const a = h.load(saved('a.md'));
    h.settle();
    await a;
    expect(h.content.value?.path).toBe('a.md');

    const b = h.load(saved('b.md'));
    expect(h.loading.value).toBe(true);
    expect(h.content.value, '换了文件：上一个文件的内容不许留在面板里').toBeNull();
    expect(h.versions.value).toEqual([]);

    h.fail(new Error('b 读不出来'));
    await b;
    expect(h.content.value).toBeNull();
    expect(h.error.value).toBe('b 读不出来');
  });

  it('同一个文件又被写了一次（同一个会话 / 路径 / 版本）：重拉期间旧内容留着，不闪一下空屏', async () => {
    const h = harness();
    const first = h.load(saved('a.md', 2));
    h.settle();
    await first;

    const again = h.load(saved('a.md', 2));
    expect(h.content.value?.path, '重拉期间还显示原来的内容').toBe('a.md');

    h.settle();
    await again;
    expect(h.loading.value).toBe(false);
  });

  it('迟到的失败不盖到新文件上；迟到的收尾不抹掉还在转的「正在读取」（序号口径不变）', async () => {
    const h = harness();
    const a = h.load(saved('a.md'));
    const b = h.load(saved('b.md'));

    h.fail(new Error('a 读不出来'));
    await a;
    expect(h.error.value).toBe('');
    expect(h.loading.value, 'b 还在读取').toBe(true);

    h.settle();
    await b;
    expect(h.loading.value).toBe(false);
    expect(h.content.value?.path).toBe('b.md');
  });
});
