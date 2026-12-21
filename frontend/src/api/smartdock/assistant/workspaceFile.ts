/**
 * 会话文件接口（写文件拍板板 Q9 / Q14，2026-12-04）。
 *
 * 类型定义放这个文件（不改 api/smartdock/assistant/types.ts——那个文件有别的窗口在改）。
 * 请求统一带 custom.silent：文件栏自己显示错误，不弹全局红色提示。
 */
import request, { globalHeaders } from '@/utils/request';
import { useUserStore } from '@/store/modules/user';
import {
  buildScopeHeaders,
  getActiveScope,
  readSelectedTenantMirror,
  resolveActiveTenantForRequest
} from '@/utils/scopeContext';
import { UPLOAD_TIMEOUT_MS, xhrUpload } from '@/components/Assistant/attachmentQueue';
import { threadHeaders } from './threadHeaders';

export interface WorkspaceFileVo {
  path: string;
  name: string;
  ext: string;
  bytes: number;
  lines: number;
  version: number;
  modifiedAt: number;
  /** 是不是上传的原件（写文件总板 v1.2 Q1-2：原件对助手只读，只另存、不改它）。
   *  旧后端不带这个字段时按 false 处理（不显示「原件」角标，不瞎说） */
  original?: boolean;
}

export interface WorkspaceFileContentVo {
  path: string;
  name: string;
  ext: string;
  content: string;
  truncated: boolean;
  totalBytes: number;
  lines: number;
  bytes: number;
  version: number;
  totalVersions: number;
  current: boolean;
  writtenAt: number;
  /** 是不是上传的原件（与 WorkspaceFileVo.original 同义；旧后端不带时按 false 处理） */
  original?: boolean;
}

export interface WorkspaceFileVersionVo {
  version: number;
  writtenAt: number;
  bytes: number;
  lines: number;
}

/** 管理页「会话文件」页签的数据（写文件 Q8）：五行全部来自后端现算，不写死。
 *  basePath 只有超级管理员拿得到（多审回修 S2-02）：租户管理员看到的是 null，页面显示「—」 */
export interface WorkspaceAdminInfoVo {
  basePath: string | null;
  retentionDays: number;
  sessionQuotaMb: number;
  userQuotaMb: number;
  backupVersions: number;
  usedBytes: number;
  sessionDirs: number;
  oldestAccessedAt: number;
}

/** 目录清单一行（运行环境与文档工具链板 R6-1，2026-12-08）：计数含嵌套；createdAt 是毫秒字符串 */
export interface WorkspaceDirVo {
  path: string;
  files: number;
  dirs: number;
  /** 是不是助手写文件时自动建的（用户上传不建目录） */
  createdByAssistant: boolean;
  createdAt: string;
}

/** 清单端点回包（R6-1 起从「文件数组」改成两段——files 每行字段一个不少，老形状另有兼容映射） */
export interface WorkspaceFileListVo {
  files: WorkspaceFileVo[];
  dirs: WorkspaceDirVo[];
}

const ROOT = '/assistant/workspace/file';

function q(threadId: string, path?: string, version?: number | null): Record<string, string> {
  const params: Record<string, string> = { threadId };
  if (path) {
    params.path = path;
  }
  if (version != null) {
    params.version = String(version);
  }
  return params;
}

/** 清单端点回包两种形状归一：R6-1 起是 {files, dirs}；老后端/兼容路径直接是数组 */
function asListVo(data: any): WorkspaceFileListVo {
  if (Array.isArray(data)) {
    return { files: data as WorkspaceFileVo[], dirs: [] };
  }
  return { files: (data?.files ?? []) as WorkspaceFileVo[], dirs: (data?.dirs ?? []) as WorkspaceDirVo[] };
}

export function listWorkspaceFiles(threadId: string): Promise<WorkspaceFileVo[]> {
  return request({
    url: `${ROOT}/list`,
    method: 'get',
    params: q(threadId),
    custom: { silent: true }
  }).then((r: any) => asListVo(r?.data).files);
}

/** 清单 ＋ 目录（R6-1）：文件栏树形渲染用；老形状的数组也认（dirs 空） */
export function listWorkspaceFilesWithDirs(threadId: string): Promise<WorkspaceFileListVo> {
  return request({
    url: `${ROOT}/list`,
    method: 'get',
    params: q(threadId),
    custom: { silent: true }
  }).then((r: any) => asListVo(r?.data));
}

export function getWorkspaceFileContent(
  threadId: string,
  path: string,
  version?: number | null
): Promise<WorkspaceFileContentVo> {
  return request({
    url: `${ROOT}/content`,
    method: 'get',
    params: q(threadId, path, version),
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceFileContentVo);
}

export function listWorkspaceFileVersions(threadId: string, path: string): Promise<WorkspaceFileVersionVo[]> {
  return request({
    url: `${ROOT}/versions`,
    method: 'get',
    params: q(threadId, path),
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? []) as WorkspaceFileVersionVo[]);
}

export function restoreWorkspaceFile(
  threadId: string,
  path: string,
  version: number,
  expectedVersion?: number
): Promise<WorkspaceFileContentVo> {
  return request({
    url: `${ROOT}/restore`,
    method: 'post',
    data: {
      threadId,
      path,
      version: String(version),
      ...(expectedVersion === undefined ? {} : { expectedVersion: String(expectedVersion) })
    },
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceFileContentVo);
}

/** 下载整份文件（blob）；调用方用 file-saver 落盘（登录态在请求头里，不能用 <a href> 直下） */
export function downloadWorkspaceFile(threadId: string, path: string, version?: number | null): Promise<Blob> {
  return request({
    url: `${ROOT}/download`,
    method: 'get',
    params: q(threadId, path, version),
    responseType: 'blob',
    custom: { silent: true }
  }) as unknown as Promise<Blob>;
}

/** 管理页「会话文件」页签（perm=smartdock:assistant:config） */
export function getWorkspaceAdminInfo(): Promise<WorkspaceAdminInfoVo> {
  return request({
    url: '/assistant/admin/workspace',
    method: 'get',
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceAdminInfoVo);
}

// ===== 写文件总板 v1.2（2026-12-05）Q13-1 / Q9-1：上传副本进会话文件夹、文档形状、确认卡先看一遍 =====

/** 一份文档「长什么样」（后端 WorkspaceDocInfoVo）：形状由文档引擎算，前端不猜 */
export interface WorkspaceDocSheetVo {
  name: string;
  rows: number;
  cols: number;
  header: string[];
}

export interface WorkspaceDocInfoVo {
  path: string;
  /** xlsx / docx / pptx / pdf */
  format: string;
  sheets: WorkspaceDocSheetVo[];
  paragraphs: number;
  slides: number;
  pages: number;
  /** 算不出形状时的说明（比如整本太大），正常为 null */
  note?: string | null;
}

/** 确认卡「先看一遍」的结果：后端用同一个 doc_toolbox 只算不落盘（WorkspaceDocTools.plan 的输出） */
export interface WorkspaceDocPlanVo {
  ok: boolean;
  action: string;
  source?: string;
  /** 会另存成哪个文件（只读动作没有） */
  path?: string;
  summary?: string;
  preview?: string[];
  changed?: number;
  skipped?: number;
  doc?: WorkspaceDocInfoVo | null;
  note?: string;
}

/** 上传表单：threadId + file，可选 folderId（项目工作区契约 §3.10：与 threadId 同传） */
function uploadForm(threadId: string, file: File, folderId?: number | string | null): FormData {
  const fd = new FormData();
  fd.append('threadId', threadId);
  if (folderId != null && String(folderId).trim() !== '') {
    fd.append('folderId', String(folderId));
  }
  fd.append('file', file);
  return fd;
}

/** 带进度的 XHR 上传请求头：与 Composer 的 uploadWorkspaceWithProgress 同源（token + clientid + 会话粘性 + 作用域/租户） */
function uploadXhrHeaders(threadId: string): Record<string, string> {
  const headers: Record<string, string> = { ...globalHeaders(), ...threadHeaders(threadId) };
  try {
    const userStore = useUserStore();
    const activeTenant = resolveActiveTenantForRequest({
      defaultTenantId: userStore.tenantId,
      mirrorTenantId: readSelectedTenantMirror(String(userStore.userId ?? ''))
    });
    Object.assign(headers, buildScopeHeaders(getActiveScope(), activeTenant));
  } catch {
    Object.assign(headers, buildScopeHeaders(getActiveScope(), ''));
  }
  return headers;
}

/** 上传进会话文件夹（只传副本；单个 10 MB、每会话 50 MB 由后端再核一遍）。
 *  文件名走原样：后端会清洗不合法字符、拒绝带目录的名字（见 WorkspacePaths.uploadName）。
 *  repeatSubmit:false —— 请求封装的「防重复提交」闸拿请求体字符串比对，而 FormData 转字符串永远是 "{}"：
 *  排队传多个文件时，第二个起会被当成重复提交拦在浏览器里（主审 2026-12-08 真上传抓到：选三个只传上一个）。
 *  不同的文件不是重复提交，这一处不查；闸本身不动，别处照常（回归测试见 workspaceFile.repeatSubmit.test.ts）。
 *  项目工作区（2026-12-20 契约 §3.10）：可选 folderId（字符串形式雪花 id），不传保持旧行为。 */
export function uploadWorkspaceFile(
  threadId: string,
  file: File,
  folderId?: number | string | null
): Promise<WorkspaceFileVo> {
  return request({
    url: `${ROOT}/upload`,
    method: 'post',
    data: uploadForm(threadId, file, folderId),
    headers: { repeatSubmit: false },
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceFileVo);
}

/** 带进度的会话文件夹上传（项目上传弹框 / 批量上传用）：复用 attachmentQueue.xhrUpload
 *  （带超时与取消），请求头与表单同 uploadWorkspaceFile；不另写一套 XMLHttpRequest。
 *  可选 folderId 透传给后端建项目草稿 / 补挂（契约 §3.10）。 */
export function uploadWorkspaceFileWithProgress(
  threadId: string,
  file: File,
  onProgress?: (percent: number) => void,
  signal?: AbortSignal,
  folderId?: number | string | null
): Promise<WorkspaceFileVo> {
  return xhrUpload({
    url: import.meta.env.VITE_APP_BASE_API + `${ROOT}/upload`,
    headers: uploadXhrHeaders(threadId),
    body: uploadForm(threadId, file, folderId),
    timeoutMs: UPLOAD_TIMEOUT_MS,
    signal,
    onProgress
  }).then(({ status, responseText }) => {
    let json: any;
    try {
      json = JSON.parse(responseText || '{}');
    } catch {
      throw { status, msg: '上传返回异常，请重试' };
    }
    if (status >= 200 && status < 300 && json?.code === 200) {
      return (json.data ?? {}) as WorkspaceFileVo;
    }
    throw { status, msg: json?.msg || '上传失败，请稍后重试' };
  });
}

/** 文档的形状（附件卡片上那行字用）；算不出来时 note 说原因，不报错 */
export function getWorkspaceDocInfo(threadId: string, path: string): Promise<WorkspaceDocInfoVo> {
  return request({
    url: `${ROOT}/doc-info`,
    method: 'get',
    params: q(threadId, path),
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceDocInfoVo);
}

/** 确认卡「先看一遍」：入参就是 doc_toolbox 的工具入参（后端只算不落盘）。
 *  工具入参是 snake_case（out_label / column_op / old_text…），后端 BO 是 camelCase——这里做一次映射 */
export function previewWorkspaceDoc(
  threadId: string,
  args: Record<string, unknown>
): Promise<WorkspaceDocPlanVo> {
  const snakeToCamel: Record<string, string> = {
    out_label: 'outLabel',
    column_op: 'columnOp',
    new_header: 'newHeader',
    old_text: 'oldText',
    new_text: 'newText',
    max_chars: 'maxChars',
    first_row_is_data: 'firstRowIsData'
  };
  const data: Record<string, unknown> = { threadId };
  for (const [k, v] of Object.entries(args ?? {})) {
    if (v === undefined || v === null || v === '') {
      continue;
    }
    data[snakeToCamel[k] ?? k] = v;
  }
  return request({
    url: `${ROOT}/doc-preview`,
    method: 'post',
    data,
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceDocPlanVo);
}

// ===== 会话文件整理（沙箱板 Q1-1，2026-12-17 契约 §1.2）=====
// 新建文件夹 / 重命名 / 移动 / 软删除进回收站 / 回收站列表 / 恢复。全部 silent，
// 错误人话由调用方从 response.data.msg 取（fileOrganize.organizeErrorMessage 同口径）。

/** 回收站条目（后端 WorkspaceTrashItemVo，字段逐字一致） */
export interface WorkspaceTrashItemVo {
  trashId: string;
  originalPath: string;
  name: string;
  isDir: boolean;
  sizeBytes: number;
  deletedAt: number;
  expiresAt: number;
}

/** 新建文件夹：path 是相对会话根目录的路径（如「归档/2026」）；返回刷新后的清单与目录 */
export function mkdirWorkspaceFolder(threadId: string, path: string): Promise<WorkspaceFileListVo> {
  return request({
    url: `${ROOT}/mkdir`,
    method: 'post',
    data: { threadId, path },
    custom: { silent: true }
  }).then((r: any) => asListVo(r?.data));
}

/** 重命名：newName 只能是单段名字 */
export function renameWorkspaceFile(threadId: string, path: string, newName: string): Promise<WorkspaceFileListVo> {
  return request({
    url: `${ROOT}/rename`,
    method: 'post',
    data: { threadId, path, newName },
    custom: { silent: true }
  }).then((r: any) => asListVo(r?.data));
}

/** 移动：targetDir 为空串表示会话根目录 */
export function moveWorkspaceFile(threadId: string, path: string, targetDir: string): Promise<WorkspaceFileListVo> {
  return request({
    url: `${ROOT}/move`,
    method: 'post',
    data: { threadId, path, targetDir },
    custom: { silent: true }
  }).then((r: any) => asListVo(r?.data));
}

/** 软删除：移入回收站（文件或目录整棵，30 天内可恢复），返回回收站条目 */
export function deleteWorkspaceFile(threadId: string, path: string): Promise<WorkspaceTrashItemVo> {
  return request({
    url: `${ROOT}/delete`,
    method: 'post',
    data: { threadId, path },
    custom: { silent: true }
  }).then((r: any) => r?.data as WorkspaceTrashItemVo);
}

/** 回收站列表（按删除时间倒序） */
export function listWorkspaceTrash(threadId: string): Promise<WorkspaceTrashItemVo[]> {
  return request({
    url: `${ROOT}/trash`,
    method: 'get',
    params: { threadId },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? []) as WorkspaceTrashItemVo[]);
}

/** 从回收站恢复到原位置；原位置被占用 / 过期项由后端 400 人话错误 */
export function restoreWorkspaceTrash(threadId: string, trashId: string): Promise<WorkspaceFileListVo> {
  return request({
    url: `${ROOT}/trash/restore`,
    method: 'post',
    data: { threadId, trashId },
    custom: { silent: true }
  }).then((r: any) => asListVo(r?.data));
}
