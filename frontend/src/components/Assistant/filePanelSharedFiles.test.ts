/**
 * 项目工作区 F7（FE-3，2026-12-20）：文件面板共享文件标题与上传批次视图（node 环境）。
 * - 项目任务显示「共享文件 <项目名> · N 个」；无项目名只显示「共享文件」；
 * - 上传批次在 uploading / queued（按上传中展示）/ failed 时展示；失败列表带原因，只有 failed 且有失败项可重试。
 */
import { describe, expect, it, vi } from 'vitest';

// FilePanel.vue 的组件依赖图会经 request.ts → router → layout 在加载时碰 window/document；
// node 环境只测纯函数，把路由模块挡掉（不改变被测函数行为）
vi.mock('@/router', () => ({
  default: { push: vi.fn(), replace: vi.fn(), currentRoute: { value: { path: '/' } } }
}));

import { filePanelUploadModel, sharedFilesTitle } from './FilePanel.vue';

describe('FilePanel 共享文件标题 sharedFilesTitle', () => {
  it('有项目名：共享文件 <项目名> · N 个', () => {
    expect(sharedFilesTitle('项目 A', 3)).toBe('共享文件 项目 A · 3 个');
    expect(sharedFilesTitle('  周报  ', 0)).toBe('共享文件 周报 · 0 个');
  });

  it('无项目名（空 / 空白 / null / undefined）只显示「共享文件」', () => {
    expect(sharedFilesTitle('', 3)).toBe('共享文件');
    expect(sharedFilesTitle('   ', 3)).toBe('共享文件');
    expect(sharedFilesTitle(null, 3)).toBe('共享文件');
    expect(sharedFilesTitle(undefined, 0)).toBe('共享文件');
  });

  it('负数 / 非法文件数按 0 显示', () => {
    expect(sharedFilesTitle('项目 A', -2)).toBe('共享文件 项目 A · 0 个');
    expect(sharedFilesTitle('项目 A', Number.NaN)).toBe('共享文件 项目 A · 0 个');
  });
});

describe('FilePanel 上传批次视图 filePanelUploadModel', () => {
  it('uploading：带当前文件名 / 百分比 / 进度数，失败条目可先看到但不可重试', () => {
    const m = filePanelUploadModel({
      status: 'uploading',
      done: 1,
      total: 3,
      percent: 42,
      currentName: 'docs/a.pdf',
      failures: [{ name: 'b.png', reason: '网络错误' }]
    });
    expect(m).toEqual({
      status: 'uploading',
      percent: 42,
      currentName: 'docs/a.pdf',
      done: 1,
      total: 3,
      failures: [{ name: 'b.png', reason: '网络错误' }],
      canRetry: false
    });
  });

  it('failed：失败列表带原因，canRetry=true', () => {
    const m = filePanelUploadModel({
      status: 'failed',
      done: 1,
      total: 3,
      percent: 33,
      currentName: '',
      failures: [{ name: 'b.png', reason: '' }]
    });
    expect(m?.status).toBe('failed');
    expect(m?.failures).toEqual([{ name: 'b.png', reason: '上传失败' }]);
    expect(m?.canRetry).toBe(true);
  });

  it('done / 空 → 不展示；queued 与 uploading（done=0）视图完全一致；failed 但没有失败项不可重试', () => {
    expect(filePanelUploadModel({ status: 'done', done: 3, total: 3, percent: 100 })).toBeNull();
    const queued = filePanelUploadModel({ status: 'queued', done: 0, total: 3, percent: 0 });
    expect(queued).toEqual({
      status: 'uploading',
      percent: 0,
      currentName: '',
      done: 0,
      total: 3,
      failures: [],
      canRetry: false
    });
    expect(queued).toEqual(filePanelUploadModel({ status: 'uploading', done: 0, total: 3, percent: 0 }));
    expect(filePanelUploadModel(null)).toBeNull();
    expect(filePanelUploadModel(undefined)).toBeNull();
    const noFail = filePanelUploadModel({ status: 'failed', done: 3, total: 3, percent: 100, failures: [] });
    expect(noFail?.canRetry).toBe(false);
  });

  it('queued 带已有进度（重试重排）：与同字段 uploading 视图完全一致', () => {
    const base = { done: 1, total: 3, percent: 33, currentName: 'docs/a.pdf', failures: [] };
    const queued = filePanelUploadModel({ ...base, status: 'queued' });
    expect(queued).toEqual(filePanelUploadModel({ ...base, status: 'uploading' }));
    expect(queued?.status).toBe('uploading');
    expect(queued?.done).toBe(1);
    expect(queued?.total).toBe(3);
  });

  it('百分比夹在 0–100', () => {
    expect(filePanelUploadModel({ status: 'uploading', percent: 250 })?.percent).toBe(100);
    expect(filePanelUploadModel({ status: 'uploading', percent: -1 })?.percent).toBe(0);
  });
});
