// @vitest-environment jsdom
/**
 * 会话文件整理 6 个接口（沙箱板 Q1-1，契约 §1.2）：
 * 方法 / 地址 / 请求体 / silent 标记 / 取 r?.data，全部用真请求封装 + 假 adapter 断言。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/router', () => ({ default: { currentRoute: { value: { fullPath: '/' } } } }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ logout: async () => undefined, userId: '1' }) }));
vi.mock('@/lang', () => ({ getLanguage: () => 'zh_CN' }));
vi.mock('element-plus/es', () => {
  const ElMessage = Object.assign(vi.fn(), { error: vi.fn(), warning: vi.fn(), success: vi.fn() });
  return {
    ElMessage,
    ElMessageBox: { confirm: vi.fn() },
    ElNotification: { error: vi.fn() },
    ElLoading: { service: () => ({ close: () => undefined }) }
  };
});
vi.mock('file-saver', () => ({ default: { saveAs: () => undefined } }));

import type { AxiosResponse, InternalAxiosRequestConfig } from 'axios';
import request from '@/utils/request';
import {
  deleteWorkspaceFile,
  listWorkspaceTrash,
  mkdirWorkspaceFolder,
  moveWorkspaceFile,
  renameWorkspaceFile,
  restoreWorkspaceTrash,
  type WorkspaceTrashItemVo
} from './workspaceFile';

interface SentCall {
  url?: string;
  method?: string;
  body: unknown;
  params?: Record<string, unknown>;
  silent?: boolean;
}

let sent: SentCall[] = [];
let nextPayload: unknown = {};

const LIST_VO = {
  files: [
    { path: 'notes/a.md', name: 'a.md', ext: 'md', bytes: 10, lines: 2, version: 1, modifiedAt: 1 }
  ],
  dirs: [{ path: 'notes', files: 1, dirs: 0, createdByAssistant: false, createdAt: '1' }]
};

const TRASH_ITEM: WorkspaceTrashItemVo = {
  trashId: 'trash-1',
  originalPath: 'notes/a.md',
  name: 'a.md',
  isDir: false,
  sizeBytes: 1200,
  deletedAt: 1765970000000,
  expiresAt: 1768562000000
};

function parseBody(raw: unknown): unknown {
  if (typeof raw === 'string') {
    try {
      return JSON.parse(raw);
    } catch {
      return raw;
    }
  }
  return raw;
}

beforeEach(() => {
  sent = [];
  nextPayload = LIST_VO;
  sessionStorage.clear();
  (request.defaults as any).adapter = async (config: InternalAxiosRequestConfig): Promise<AxiosResponse> => {
    sent.push({
      url: config.url,
      method: (config.method ?? '').toLowerCase(),
      body: parseBody(config.data),
      params: config.params as Record<string, unknown> | undefined,
      silent: (config as any).custom?.silent === true
    });
    return {
      data: { code: 200, msg: 'ok', data: nextPayload },
      status: 200,
      statusText: 'OK',
      headers: {},
      config,
      request: {} as any,
      code: 200,
      msg: 'ok',
      rows: {},
      total: 0
    };
  };
});

describe('文件整理 API（契约 §1.2）', () => {
  it('mkdir：POST /mkdir，body {threadId,path}，silent=true，返回 r.data（列表形状）', async () => {
    const res = await mkdirWorkspaceFolder('t1', '归档/2026');
    expect(res).toEqual(LIST_VO);
    expect(sent).toEqual([
      {
        url: '/assistant/workspace/file/mkdir',
        method: 'post',
        body: { threadId: 't1', path: '归档/2026' },
        params: undefined,
        silent: true
      }
    ]);
  });

  it('rename：POST /rename，body {threadId,path,newName}', async () => {
    const res = await renameWorkspaceFile('t1', 'notes/a.md', 'b.md');
    expect(res).toEqual(LIST_VO);
    expect(sent[0]).toMatchObject({
      url: '/assistant/workspace/file/rename',
      method: 'post',
      body: { threadId: 't1', path: 'notes/a.md', newName: 'b.md' },
      silent: true
    });
  });

  it('move：POST /move，body {threadId,path,targetDir}（空串照传）', async () => {
    const res = await moveWorkspaceFile('t1', 'notes/a.md', '');
    expect(res).toEqual(LIST_VO);
    expect(sent[0]).toMatchObject({
      url: '/assistant/workspace/file/move',
      method: 'post',
      body: { threadId: 't1', path: 'notes/a.md', targetDir: '' },
      silent: true
    });
  });

  it('delete：POST /delete，body {threadId,path}，返回回收站条目 Vo', async () => {
    nextPayload = TRASH_ITEM;
    const res = await deleteWorkspaceFile('t1', 'notes/a.md');
    expect(res).toEqual(TRASH_ITEM);
    expect(sent[0]).toMatchObject({
      url: '/assistant/workspace/file/delete',
      method: 'post',
      body: { threadId: 't1', path: 'notes/a.md' },
      silent: true
    });
  });

  it('trash 列表：GET /trash?threadId=...，返回数组', async () => {
    nextPayload = [TRASH_ITEM];
    const res = await listWorkspaceTrash('t1');
    expect(res).toEqual([TRASH_ITEM]);
    // 请求封装在进 adapter 前会把 params 拼到 URL 上
    expect(sent[0]).toMatchObject({
      url: '/assistant/workspace/file/trash?threadId=t1',
      method: 'get',
      silent: true
    });
  });

  it('trash 列表缺 data 时返回空数组（不炸）', async () => {
    nextPayload = undefined;
    const res = await listWorkspaceTrash('t1');
    expect(res).toEqual([]);
  });

  it('trash 恢复：POST /trash/restore，body {threadId,trashId}，返回列表形状', async () => {
    const res = await restoreWorkspaceTrash('t1', 'trash-1');
    expect(res).toEqual(LIST_VO);
    expect(sent[0]).toMatchObject({
      url: '/assistant/workspace/file/trash/restore',
      method: 'post',
      body: { threadId: 't1', trashId: 'trash-1' },
      silent: true
    });
  });

  it('列表端点兼容老形状（直接数组）', async () => {
    nextPayload = LIST_VO.files;
    const res = await mkdirWorkspaceFolder('t1', 'x');
    expect(res).toEqual({ files: LIST_VO.files, dirs: [] });
  });
});
