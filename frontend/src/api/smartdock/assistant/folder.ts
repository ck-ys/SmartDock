/**
 * 项目（文件工作区）API 封装（项目工作区契约 v1.1 §3.1–§3.6，2026-12-20）。
 *
 * 统一返回 R<T>（HTTP 200 + {code, msg, data}），全部走 @/utils/request；
 * 全部 silent，错误人话由调用方展示。类型字段与后端 AssistantFolderVo /
 * AssistantFolderInfoVo / AssistantFolderTaskVo 逐字段一致（后端 Date 按全局
 * Jackson 配置序列化为 yyyy-MM-dd HH:mm:ss 字符串；title / lastMessageTime 可能为空）。
 */
import request from '@/utils/request';

const ROOT = '/assistant/folder';

/** 项目列表 / 改名 / 改图标出参（后端 AssistantFolderVo） */
export interface AssistantFolderVo {
  id: number | string;
  name: string;
  /** 图标；null 表示默认文件夹图标（emoji 或 lucide:<name>） */
  icon?: string | null;
  pinned: boolean;
  archived: boolean;
  /** 项目任务数（含归档任务，不含草稿 / 已删） */
  taskCount: number;
  /** 更新时间（yyyy-MM-dd HH:mm:ss；取 update_time，为空回落 create_time） */
  updatedAt: string;
}

/** 项目信息卡出参（后端 AssistantFolderInfoVo；文件数 / 总字节来自真实工作区扫描） */
export interface AssistantFolderInfoVo {
  id: number | string;
  name: string;
  icon?: string | null;
  /** 磁盘位置文案（固定「项目文件夹」） */
  locationLabel: string;
  /** 可见文件数（与文件面板同口径：不含留底 / 子体 / 系统目录） */
  fileCount: number;
  /** 可见文件总字节数 */
  totalBytes: number;
  updatedAt: string;
}

/** 项目任务行出参（后端 AssistantFolderTaskVo；id 为会话主键，threadId 为任务号） */
export interface AssistantFolderTaskVo {
  id: number | string;
  threadId: string;
  /** 会话标题（历史残片清理后可能为空） */
  title: string | null;
  /** 最后消息时间（新任务可能为空） */
  lastMessageTime: string | null;
  /** 是否正在生成（与 lastRunStatus 同源） */
  running?: boolean;
  /** 最新 run 派生状态：RUNNING / SUCCESS / FAILED / null（无 run 记录） */
  lastRunStatus?: 'RUNNING' | 'SUCCESS' | 'FAILED' | null;
  archived: boolean;
  folderId: number | string;
}

/** 项目列表（置顶优先 → 更新时间倒序）；includeArchived 缺省 false 只列未归档 */
export function listFolders(includeArchived = false): Promise<AssistantFolderVo[]> {
  return request({
    url: `${ROOT}/list`,
    method: 'get',
    params: { includeArchived },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? []) as AssistantFolderVo[]);
}

/** 项目信息卡（文件数 / 总字节来自真实工作区扫描；读取失败报错，不回假 0） */
export function getFolderInfo(folderId: number | string): Promise<AssistantFolderInfoVo> {
  return request({
    url: `${ROOT}/info`,
    method: 'get',
    params: { folderId },
    custom: { silent: true }
  }).then((r: any) => r?.data as AssistantFolderInfoVo);
}

/** 项目任务列表（含归档任务；limit 默认 5、封顶 100；offset 默认 0） */
export function listFolderTasks(
  folderId: number | string,
  limit = 5,
  offset = 0
): Promise<AssistantFolderTaskVo[]> {
  return request({
    url: `${ROOT}/tasks`,
    method: 'get',
    params: { folderId, limit, offset },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? []) as AssistantFolderTaskVo[]);
}

/** 重命名项目（允许重名；trim 后 1-60 字） */
export function renameFolder(folderId: number | string, name: string): Promise<AssistantFolderVo> {
  return request({
    url: `${ROOT}/rename`,
    method: 'post',
    data: { folderId, name },
    custom: { silent: true }
  }).then((r: any) => r?.data as AssistantFolderVo);
}

/** 置顶 / 取消置顶 */
export function pinFolder(folderId: number | string, pinned: boolean): Promise<void> {
  return request({
    url: `${ROOT}/pin`,
    method: 'post',
    data: { folderId, pinned },
    custom: { silent: true }
  }).then(() => undefined);
}

/** 软归档 / 恢复项目（不物理删、不删共享文件） */
export function archiveFolder(folderId: number | string, archived: boolean): Promise<void> {
  return request({
    url: `${ROOT}/archive`,
    method: 'post',
    data: { folderId, archived },
    custom: { silent: true }
  }).then(() => undefined);
}

/** 更改项目图标（null / "" 恢复默认；非法值由后端 400 人话拒绝） */
export function updateFolderIcon(folderId: number | string, icon: string | null): Promise<AssistantFolderVo> {
  return request({
    url: `${ROOT}/icon`,
    method: 'post',
    data: { folderId, icon },
    custom: { silent: true }
  }).then((r: any) => r?.data as AssistantFolderVo);
}
