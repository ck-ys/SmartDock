// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, ref, type App } from 'vue';
import DocPreview from './DocPreview.vue';
import type { ConversionTaskVo } from '@/api/smartdock/assistant/conversion';

const api = vi.hoisted(() => vi.fn<(config: { method: string; url: string; params?: { path?: string } }) => Promise<{ data: unknown }>>());
vi.mock('@/utils/request', () => ({ default: api }));
vi.mock('./PdfViewer.vue', () => ({ default: { render: () => null } }));
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({ downloadWorkspaceFile: vi.fn() }));

const path = ref('汇报.pptx');
const host = document.createElement('div');
const firstId = '2138630000000000999';
const otherId = '2138630000000000998';
let app: App;
let status: ConversionTaskVo['status'];
let id: string | number;
const row = () => ({ id, status, sourcePath: path.value, createTime: 200, attempts: 1 });
const calls = (method: string) => api.mock.calls.map(([config]) => config).filter((c) => c.method === method);
async function flush() {
  await vi.advanceTimersByTimeAsync(0);
  await nextTick();
}
async function mount() {
  app = createApp({ render: () => h(DocPreview, { threadId: 'sample', path: path.value, ext: 'pptx' }) });
  app.mount(host);
  await flush();
}

describe('PPT 预览', () => {
  beforeEach(() => {
    path.value = '汇报.pptx';
    vi.useFakeTimers();
    status = 'QUEUED';
    id = firstId;
    api.mockReset().mockImplementation(async (config) => {
      if (config.method === 'get') return { data: [row()] };
      if (config.url?.endsWith('/retry')) {
        status = 'QUEUED';
        return { data: null };
      }
      return { data: { task: row(), reused: true } };
    });
  });
  afterEach(() => {
    app.unmount();
    vi.useRealTimers();
  });

  it.each(['FAILED', 'CANCELED', 'DONE'] as const)('从排队转成 %s 后立即停止查询', async (terminal) => {
    await mount();
    expect(host.textContent).toContain('排队中');
    status = terminal;
    await vi.advanceTimersByTimeAsync(2000);
    expect(calls('get')).toHaveLength(2);
    expect(host.textContent).not.toContain('排队中');
    await vi.advanceTimersByTimeAsync(4250);
    expect(calls('get')).toHaveLength(2);
  });

  it.each(['CANCELED', 'FAILED'] as const)('重新打开 %s 的任务不下单，手动重试才回队', async (terminal) => {
    status = terminal;
    await mount();
    expect(calls('post')).toHaveLength(0);
    const retry = host.querySelector('button');
    expect(retry?.textContent).toBe('重试');
    retry!.click();
    retry!.click();
    await flush();
    expect(calls('post').map((c) => c.url)).toEqual([`/assistant/conversion/${firstId}/retry`]);
    expect(host.textContent).toContain('排队中');
  });

  it.each([firstId, otherId, 42])('只跟踪当前任务，原样发送编号 %s', async (taskId) => {
    id = taskId;
    status = 'FAILED';
    await mount();
    api.mockResolvedValueOnce({ data: null }).mockResolvedValueOnce({ data: [
      { ...row(), id: taskId === firstId ? otherId : firstId, status: 'FAILED' }, { ...row(), status: 'RUNNING', id: String(taskId) }
    ] });
    host.querySelector('button')!.click();
    await flush();
    expect(calls('post').at(-1)?.url).toBe(`/assistant/conversion/${taskId}/retry`);
    expect(host.textContent).toContain('转换中');
  });

  it.each(['FAILED', 'CANCELED'] as const)('原任务已不在最近 50 条，重开 %s 仍只查这份文件，重试后也能跟踪', async (terminal) => {
    status = terminal;
    const recent = Array.from({ length: 50 }, (_, n) => ({ ...row(), id: n + 1, sourcePath: `其他${n}.pptx` }));
    api.mockImplementation(async (config) => {
      if (config.method === 'get') return { data: config.params?.path === path.value ? [row()] : recent };
      if (config.url.endsWith('/retry')) status = 'QUEUED';
      return { data: { task: row(), reused: true } };
    });
    await mount();
    expect(calls('post')).toHaveLength(0);
    host.querySelector('button')!.click();
    await flush();
    expect(host.textContent).toContain('排队中');
    status = 'FAILED';
    await vi.advanceTimersByTimeAsync(6250);
    expect(calls('get')).toHaveLength(3);
    expect(calls('get').every((c) => c.params?.path === path.value)).toBe(true);
    expect(calls('post').map((c) => c.url)).toEqual([`/assistant/conversion/${firstId}/retry`]);
    expect(host.querySelector('button')?.textContent).toBe('重试');
  });

  it('重开文件未查到状态时显示原错误，不把查询失败当成无任务下单', async () => {
    api.mockRejectedValueOnce({ response: { data: { msg: '暂时无法读取转换状态' } } });
    await mount();
    expect(host.textContent).toContain('暂时无法读取转换状态');
    expect(calls('post')).toHaveLength(0);
  });

  it('重试已受理但首次刷新断线，只补查原任务，读到终态后停查', async () => {
    status = 'FAILED';
    await mount();
    api.mockResolvedValueOnce({ data: null }).mockRejectedValueOnce(new Error('offline'));
    host.querySelector('button')!.click();
    await flush();
    status = 'CANCELED';
    await vi.advanceTimersByTimeAsync(6500);
    expect(calls('post')).toHaveLength(1);
    expect(calls('get')).toHaveLength(3);
    expect(host.textContent).toContain('取消');
    expect(host.textContent).not.toContain('正在打开');
  });

  it('重试后连续两次只返回另一件同名任务，结束等待且不重新下单', async () => {
    status = 'FAILED';
    await mount();
    api.mockResolvedValueOnce({ data: null }).mockResolvedValue({ data: [{ ...row(), id: otherId, status: 'RUNNING' }] });
    host.querySelector('button')!.click();
    await flush();
    await vi.advanceTimersByTimeAsync(6500);
    expect(calls('get')).toHaveLength(3);
    expect(calls('post')).toHaveLength(1);
    expect(host.textContent).not.toMatch(/正在打开|转换中/);
    expect(host.querySelector('.dp-note.warn')?.textContent).toBeTruthy();
  });

  it('重试时切换文件，旧请求回来不再查询或替换新预览', async () => {
    status = 'FAILED';
    await mount();
    let finish!: () => void;
    api.mockImplementationOnce(() => new Promise((resolve) => { finish = () => resolve({ data: null }); }));
    host.querySelector('button')!.click();
    path.value = '下一份.pptx';
    id = otherId;
    status = 'CANCELED';
    await flush();
    finish();
    await flush();
    expect(calls('get')).toHaveLength(2);
    expect(host.textContent).toContain('取消');
    expect(host.querySelector('button')?.textContent).toBe('重试');
  });
});
