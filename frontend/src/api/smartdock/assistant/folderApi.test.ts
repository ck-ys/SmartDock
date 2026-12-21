/**
 * 项目工作区 F1：接口层（契约 §3.1–§3.10 / §5.1）。
 * 守：folder.ts 的路径 / 方法 / 入参 / 出参字段与后端 VO 逐字段一致；全部走 utils/request（不裸 axios）；
 * AssistantConversation 加 folderId / lastRunStatus；createDraftConversation 可选 folderId 兼容旧调用；
 * workspaceFile 上传可选 folderId + 带进度封装复用 xhrUpload。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

vi.mock('@/utils/request', () => ({
  default: vi.fn(),
  globalHeaders: vi.fn(() => ({ Authorization: 'Bearer test-token', clientid: 'test-client' })),
  download: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u1', tenantId: '000000' }) }));
vi.mock('@/utils/scopeContext', () => ({
  getActiveScope: () => 'personal',
  buildScopeHeaders: (scope: string, tenantId: string) => ({ 'X-Active-Scope': scope, 'X-Active-Tenant': tenantId }),
  resolveActiveTenantForRequest: (input: { defaultTenantId?: unknown }) => String(input?.defaultTenantId ?? ''),
  readSelectedTenantMirror: () => ''
}));
vi.mock('@/components/Assistant/attachmentQueue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/components/Assistant/attachmentQueue')>();
  return { ...actual, xhrUpload: vi.fn() };
});

import request from '@/utils/request';
import { UPLOAD_TIMEOUT_MS, xhrUpload } from '@/components/Assistant/attachmentQueue';
import {
  archiveFolder,
  getFolderInfo,
  listFolders,
  listFolderTasks,
  pinFolder,
  renameFolder,
  updateFolderIcon
} from './folder';
import { createDraftConversation, createFolderTask, listConversations } from './index';
import { uploadWorkspaceFile, uploadWorkspaceFileWithProgress } from './workspaceFile';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const REPO = path.resolve(HERE, '../../../../..');
const readHere = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const readRepo = (rel: string) => fs.readFileSync(path.resolve(REPO, rel), 'utf8');

const req = request as unknown as ReturnType<typeof vi.fn>;
const xhr = xhrUpload as unknown as ReturnType<typeof vi.fn>;

function folderVo(partial: Record<string, unknown> = {}) {
  return {
    id: 123,
    name: '周会材料',
    icon: 'lucide:hammer',
    pinned: true,
    archived: false,
    taskCount: 2,
    updatedAt: '2026-12-19 10:00:00',
    ...partial
  };
}

function fileVo(partial: Record<string, unknown> = {}) {
  return {
    path: 'a.md',
    name: 'a.md',
    ext: 'md',
    bytes: 7,
    lines: 1,
    version: 1,
    modifiedAt: 1,
    ...partial
  };
}

function makeFile(name = 'a.md'): File {
  return new File(['# hello'], name, { type: 'text/markdown' });
}

beforeEach(() => {
  req.mockReset();
  xhr.mockReset();
  req.mockResolvedValue({ code: 200, data: null });
});

describe('folder.ts：项目接口契约（§3.1–§3.6）', () => {
  it('listFolders：GET /assistant/folder/list?includeArchived，缺省 false', async () => {
    req.mockResolvedValueOnce({ code: 200, data: [folderVo()] });
    const rows = await listFolders();
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/list',
        method: 'get',
        params: { includeArchived: false }
      })
    );
    expect(rows).toHaveLength(1);
    expect(rows[0].icon).toBe('lucide:hammer');
    expect(rows[0].taskCount).toBe(2);

    req.mockResolvedValueOnce({ code: 200, data: [] });
    await listFolders(true);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({ url: '/assistant/folder/list', method: 'get', params: { includeArchived: true } })
    );
  });

  it('getFolderInfo：GET /assistant/folder/info?folderId', async () => {
    const info = {
      id: 123,
      name: '周会材料',
      icon: null,
      locationLabel: '项目文件夹',
      fileCount: 3,
      totalBytes: 12700,
      updatedAt: '2026-12-19 10:00:00'
    };
    req.mockResolvedValueOnce({ code: 200, data: info });
    const got = await getFolderInfo(123);
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/info',
        method: 'get',
        params: { folderId: 123 }
      })
    );
    expect(got).toEqual(info);
  });

  it('listFolderTasks：GET /assistant/folder/tasks，默认 limit=5 / offset=0', async () => {
    const task = {
      id: 456,
      threadId: 't-xxx',
      title: '整理周会纪要',
      lastMessageTime: '2026-12-19 10:00:00',
      running: false,
      lastRunStatus: 'SUCCESS',
      archived: false,
      folderId: 123
    };
    req.mockResolvedValueOnce({ code: 200, data: [task] });
    const rows = await listFolderTasks(123);
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/tasks',
        method: 'get',
        params: { folderId: 123, limit: 5, offset: 0 }
      })
    );
    expect(rows[0].threadId).toBe('t-xxx');

    req.mockResolvedValueOnce({ code: 200, data: [] });
    await listFolderTasks('123', 10, 20);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/tasks',
        method: 'get',
        params: { folderId: '123', limit: 10, offset: 20 }
      })
    );
  });

  it('renameFolder：POST /assistant/folder/rename {folderId,name} 返回项目行', async () => {
    req.mockResolvedValueOnce({ code: 200, data: folderVo({ name: '周会材料 2' }) });
    const got = await renameFolder(123, '周会材料 2');
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/rename',
        method: 'post',
        data: { folderId: 123, name: '周会材料 2' }
      })
    );
    expect(got.name).toBe('周会材料 2');
  });

  it('pinFolder / archiveFolder：POST 对应端点，字段 pinned / archived', async () => {
    await pinFolder(123, true);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({ url: '/assistant/folder/pin', method: 'post', data: { folderId: 123, pinned: true } })
    );
    await pinFolder(123, false);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({ url: '/assistant/folder/pin', method: 'post', data: { folderId: 123, pinned: false } })
    );
    await archiveFolder(123, true);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/archive',
        method: 'post',
        data: { folderId: 123, archived: true }
      })
    );
    await archiveFolder(123, false);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/archive',
        method: 'post',
        data: { folderId: 123, archived: false }
      })
    );
  });

  it('updateFolderIcon：POST /assistant/folder/icon {folderId,icon}；null 原样传（恢复默认）', async () => {
    req.mockResolvedValueOnce({ code: 200, data: folderVo({ icon: '🚀' }) });
    const got = await updateFolderIcon(123, '🚀');
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/icon',
        method: 'post',
        data: { folderId: 123, icon: '🚀' }
      })
    );
    expect(got.icon).toBe('🚀');

    req.mockResolvedValueOnce({ code: 200, data: folderVo({ icon: null }) });
    await updateFolderIcon(123, null);
    expect(req).toHaveBeenLastCalledWith(
      expect.objectContaining({
        url: '/assistant/folder/icon',
        method: 'post',
        data: { folderId: 123, icon: null }
      })
    );
  });

  it('全部走 utils/request，不裸用 axios', () => {
    const src = readHere('folder.ts');
    expect(src).toContain("import request from '@/utils/request';");
    expect(src).not.toMatch(/from ['"]axios['"]/);
    expect(src).not.toContain('axios(');
  });
});

describe('folder.ts：类型与后端 VO 字段逐字一致', () => {
  function javaFields(fileName: string): string[] {
    const src = readRepo(
      `backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/domain/vo/${fileName}`
    );
    return Array.from(src.matchAll(/private\s+(?!static)[\w<>]+\s+(\w+);/g)).map((m) => m[1]);
  }

  function tsInterfaceBlock(interfaceName: string): string {
    const src = readHere('folder.ts');
    const start = src.indexOf(`export interface ${interfaceName}`);
    expect(start, `${interfaceName} 必须导出`).toBeGreaterThanOrEqual(0);
    const end = src.indexOf('}', start);
    return src.slice(start, end);
  }

  it('AssistantFolderVo 与后端字段一致（含 icon 可空）', () => {
    const fields = javaFields('AssistantFolderVo.java');
    expect(fields).toEqual(
      expect.arrayContaining(['id', 'name', 'icon', 'pinned', 'archived', 'taskCount', 'updatedAt'])
    );
    const block = tsInterfaceBlock('AssistantFolderVo');
    for (const f of fields) {
      expect(block, `缺字段 ${f}`).toMatch(new RegExp(`\\b${f}\\??:`));
    }
    expect(block).toMatch(/icon\?: string \| null/);
  });

  it('AssistantFolderInfoVo 与后端字段一致', () => {
    const fields = javaFields('AssistantFolderInfoVo.java');
    expect(fields).toEqual(
      expect.arrayContaining(['id', 'name', 'icon', 'locationLabel', 'fileCount', 'totalBytes', 'updatedAt'])
    );
    const block = tsInterfaceBlock('AssistantFolderInfoVo');
    for (const f of fields) {
      expect(block, `缺字段 ${f}`).toMatch(new RegExp(`\\b${f}\\??:`));
    }
    expect(block).toMatch(/icon\?: string \| null/);
  });

  it('AssistantFolderTaskVo 与后端字段一致（含 lastRunStatus 三态 + null）', () => {
    const fields = javaFields('AssistantFolderTaskVo.java');
    expect(fields).toEqual(
      expect.arrayContaining([
        'id',
        'threadId',
        'title',
        'lastMessageTime',
        'running',
        'lastRunStatus',
        'archived',
        'folderId'
      ])
    );
    const block = tsInterfaceBlock('AssistantFolderTaskVo');
    for (const f of fields) {
      expect(block, `缺字段 ${f}`).toMatch(new RegExp(`\\b${f}\\??:`));
    }
    expect(block).toContain("'RUNNING' | 'SUCCESS' | 'FAILED' | null");
  });
});

describe('index.ts：AssistantConversation 新字段与可选 folderId 入参', () => {
  it('AssistantConversation 加 folderId / lastRunStatus，保留 folderTask', () => {
    const src = readHere('index.ts');
    const start = src.indexOf('export interface AssistantConversation');
    const block = src.slice(start, src.indexOf('}', start));
    expect(block).toMatch(/folderId\?: number \| string \| null;/);
    expect(block).toMatch(/lastRunStatus\?: 'RUNNING' \| 'SUCCESS' \| 'FAILED' \| null;/);
    expect(block).toContain('folderTask?: string;');
  });

  it('createDraftConversation(threadId) 旧调用请求体保持 { threadId }；带 folderId 时透传字符串', async () => {
    req.mockResolvedValue({ code: 200, data: { id: 1, threadId: 't1', folderId: 123 } });
    await createDraftConversation('t1');
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/conversation/draft',
        method: 'post',
        headers: { 'X-Thread-Id': 't1' },
        data: { threadId: 't1' }
      })
    );

    req.mockClear();
    await createDraftConversation('t2', 123);
    expect(req.mock.calls[0][0].data).toEqual({ threadId: 't2', folderId: '123' });
    await createDraftConversation('t3', '456');
    expect(req.mock.calls[1][0].data).toEqual({ threadId: 't3', folderId: '456' });
    await createDraftConversation('t4', null);
    expect(req.mock.calls[2][0].data).toEqual({ threadId: 't4' });
  });

  it('createFolderTask 旧签名与请求体保持不变（folderTaskWiring 守卫依赖）', async () => {
    const src = readHere('index.ts');
    expect(src).toContain('export function createFolderTask(threadId: string, name: string)');
    expect(src).toContain('data: { threadId, name }');
    req.mockResolvedValue({ code: 200, data: { id: 2, threadId: 't1', name: '周会材料' } });
    await createFolderTask('t1', '周会材料');
    expect(req).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/assistant/conversation/folder-task',
        method: 'post',
        headers: { 'X-Thread-Id': 't1' },
        data: { threadId: 't1', name: '周会材料' }
      })
    );
  });

  it('createFolderTask 标静默：创建失败的提示只由调用方弹一次', async () => {
    // 2026-12-20 真机（stage4/live/review-live-12.mjs）：没标静默时，请求封装自己弹一条「后端接口连接异常」，
    // 调用方 onUploadConfirm 又弹一条「项目创建失败，请稍后再试」——同一个失败两种说法叠在页面顶上。
    // 标静默后全局不弹，只留调用方那一条（内容是后端原话或中文兜底）
    req.mockResolvedValue({ code: 200, data: { id: 2, threadId: 't1', name: '周会材料' } });
    await createFolderTask('t1', '周会材料');
    const cfg = req.mock.calls[req.mock.calls.length - 1][0];
    expect(cfg.url).toBe('/assistant/conversation/folder-task');
    expect(cfg.custom).toEqual({ silent: true });
  });

  it('listConversations 可按项目过滤（契约 §3.8）：folderId 作为查询参数原样透传；不传时请求保持原样', async () => {
    req.mockResolvedValue({ code: 200, rows: [], total: 0 });
    await listConversations({ pageNum: 1, pageSize: 50, status: 'ALL', folderId: 123 });
    expect(req.mock.calls[0][0]).toEqual(
      expect.objectContaining({
        url: '/assistant/conversation/list',
        method: 'get',
        params: { pageNum: 1, pageSize: 50, status: 'ALL', folderId: 123 }
      })
    );
    await listConversations({ pageNum: 1, pageSize: 50 });
    expect(req.mock.calls[1][0].params).toEqual({ pageNum: 1, pageSize: 50 });
  });
});

describe('workspaceFile.ts：上传可选 folderId 与带进度封装', () => {
  it('uploadWorkspaceFile：不传 folderId 时不带该字段；传了按字符串放进表单', async () => {
    req.mockResolvedValue({ code: 200, data: fileVo() });
    await uploadWorkspaceFile('t1', makeFile());
    let cfg = req.mock.calls.at(-1)![0];
    expect(cfg.url).toBe('/assistant/workspace/file/upload');
    expect(cfg.method).toBe('post');
    expect(cfg.headers).toEqual({ repeatSubmit: false });
    let fd = cfg.data as FormData;
    expect(fd.get('threadId')).toBe('t1');
    expect(fd.get('folderId')).toBeNull();
    expect(fd.get('file')).toBeTruthy();

    req.mockClear();
    await uploadWorkspaceFile('t1', makeFile(), 77);
    cfg = req.mock.calls.at(-1)![0];
    fd = cfg.data as FormData;
    expect(fd.get('folderId')).toBe('77');

    await uploadWorkspaceFile('t1', makeFile(), '');
    fd = req.mock.calls.at(-1)![0].data as FormData;
    expect(fd.get('folderId')).toBeNull();
  });

  it('uploadWorkspaceFileWithProgress：复用 xhrUpload + 同源请求头，表单带 folderId，解析 R<WorkspaceFileVo>', async () => {
    xhr.mockResolvedValueOnce({
      status: 200,
      responseText: JSON.stringify({ code: 200, msg: 'ok', data: fileVo() })
    });
    const onProgress = vi.fn();
    const signal = new AbortController().signal;
    const vo = await uploadWorkspaceFileWithProgress('t1', makeFile(), onProgress, signal, 77);
    expect(vo.path).toBe('a.md');

    expect(xhr).toHaveBeenCalledTimes(1);
    const args = xhr.mock.calls[0][0];
    expect(String(args.url).endsWith('/assistant/workspace/file/upload')).toBe(true);
    expect(args.headers.Authorization).toBe('Bearer test-token');
    expect(args.headers.clientid).toBe('test-client');
    expect(args.headers['X-Thread-Id']).toBe('t1');
    expect(args.headers['X-Active-Scope']).toBe('personal');
    expect(args.headers['X-Active-Tenant']).toBe('000000');
    expect(args.timeoutMs).toBe(UPLOAD_TIMEOUT_MS);
    expect(args.onProgress).toBe(onProgress);
    expect(args.signal).toBe(signal);
    const fd = args.body as FormData;
    expect(fd.get('threadId')).toBe('t1');
    expect(fd.get('folderId')).toBe('77');
    expect(fd.get('file')).toBeTruthy();
  });

  it('uploadWorkspaceFileWithProgress：不传 folderId 不带该字段；非 200 / 非 JSON 给出可读错误', async () => {
    xhr.mockResolvedValueOnce({
      status: 200,
      responseText: JSON.stringify({ code: 200, msg: 'ok', data: fileVo() })
    });
    await uploadWorkspaceFileWithProgress('t1', makeFile(), vi.fn());
    expect((xhr.mock.calls[0][0].body as FormData).get('folderId')).toBeNull();

    xhr.mockResolvedValueOnce({
      status: 413,
      responseText: JSON.stringify({ code: 413, msg: '文件太大：单个文件最多 10 MB' })
    });
    await expect(uploadWorkspaceFileWithProgress('t1', makeFile(), vi.fn())).rejects.toMatchObject({
      status: 413,
      msg: '文件太大：单个文件最多 10 MB'
    });

    xhr.mockResolvedValueOnce({
      status: 500,
      responseText: JSON.stringify({ code: 500, msg: '项目已归档（只读回放），请先恢复项目后再操作' })
    });
    await expect(uploadWorkspaceFileWithProgress('t1', makeFile(), vi.fn())).rejects.toMatchObject({
      status: 500,
      msg: '项目已归档（只读回放），请先恢复项目后再操作'
    });

    xhr.mockResolvedValueOnce({ status: 200, responseText: 'not-json' });
    await expect(uploadWorkspaceFileWithProgress('t1', makeFile(), vi.fn())).rejects.toMatchObject({
      msg: '上传返回异常，请重试'
    });
  });

  it('上传进度封装不另写一套 XMLHttpRequest，也不裸用 axios', () => {
    const src = readHere('workspaceFile.ts');
    expect(src).toContain("from '@/components/Assistant/attachmentQueue'");
    expect(src).toContain('xhrUpload({');
    expect(src).toContain('UPLOAD_TIMEOUT_MS');
    expect(src).not.toContain('new XMLHttpRequest');
    expect(src).not.toMatch(/from ['"]axios['"]/);
    expect(src).not.toContain('axios(');
  });
});
