/**
 * 会话文件整理纯函数（沙箱板 Q1-1，2026-12-17）。
 *
 * 前端先拦下明显不合法的输入（空路径、绝对路径、..、重命名带斜杠、移进自己/子目录），
 * 再交给后端接口；回收站到期文案、删除影响范围与操作错误归一也在这里，
 * 方便单测钉住口径，FilePanel 只做展示与发请求。
 */

/** 运行中（或操作进行中）整理按钮的禁用 title（沙箱板 Q1-1 / 契约 §1.1） */
export const ORGANIZE_BUSY_TITLE = '助手正在运行，结束前不能整理文件';

/** 删除确认必须写明的话（沙箱板 Q1-1：移入回收站，30 天内可恢复） */
export const DELETE_CONFIRM_HINT = '移入回收站，30 天内可恢复';

export const TRASH_RETENTION_DAYS = 30;
export const TRASH_DAY_MS = 24 * 60 * 60 * 1000;

export type PathCheck = { ok: true; path: string } | { ok: false; message: string };
export type RenameCheck = { ok: true; name: string } | { ok: false; message: string };
export type MoveCheck =
  | { ok: true; targetDir: string; newPath: string }
  | { ok: false; message: string };

/** 单段名字（文件 / 文件夹名）非法字符：路径分隔符和目录跳转 */
function normalizeDirInput(input: string): PathCheck {
  const raw = (input ?? '').trim().replace(/\\/g, '/');
  if (!raw) {
    return { ok: false, message: '请输入文件夹路径（例如：归档/2026）' };
  }
  if (raw.startsWith('/') || /^[A-Za-z]:/.test(raw)) {
    return { ok: false, message: '请使用相对路径（不要以 / 或盘符开头）' };
  }
  const trimmed = raw.replace(/\/+$/, '');
  if (!trimmed) {
    return { ok: false, message: '请输入文件夹路径（例如：归档/2026）' };
  }
  const segs = trimmed.split('/');
  if (segs.some((s) => s === '')) {
    return { ok: false, message: '路径里不能出现空的目录名' };
  }
  if (segs.some((s) => s === '.' || s === '..')) {
    return { ok: false, message: '路径不能包含 . 或 ..' };
  }
  if (segs.some((s) => !s.trim())) {
    return { ok: false, message: '目录名不能为空白' };
  }
  return { ok: true, path: segs.join('/') };
}

/** 新建文件夹：相对会话根目录的路径（「归档/2026」），返回归一化后的路径 */
export function validateNewFolderPath(input: string): PathCheck {
  return normalizeDirInput(input);
}

/** 重命名：只允许单段名字（不含 /、\\、..） */
export function validateRenameName(input: string): RenameCheck {
  const name = (input ?? '').trim();
  if (!name) {
    return { ok: false, message: '请输入新名字' };
  }
  if (name.includes('/') || name.includes('\\')) {
    return { ok: false, message: '新名字只能是一段，不能包含 /' };
  }
  if (name === '.' || name === '..' || name.includes('..')) {
    return { ok: false, message: '新名字不能是 . 或 ..，也不能包含 ..' };
  }
  return { ok: true, name };
}

export function baseNameOf(path: string): string {
  const clean = (path ?? '').replace(/\/+$/, '');
  return clean.split('/').pop() ?? clean;
}

export function dirNameOf(path: string): string {
  const clean = (path ?? '').replace(/\/+$/, '');
  const slash = clean.lastIndexOf('/');
  return slash > 0 ? clean.slice(0, slash) : '';
}

/** 重命名后的完整路径：所在目录不变，只换最后一段 */
export function renamedPath(path: string, newName: string): string {
  const dir = dirNameOf(path);
  return dir ? `${dir}/${newName}` : newName;
}

/**
 * 移动：目标目录留空 = 会话根目录；不能移进自己或自己的子目录；
 * 已在目标目录（路径不变）也算空操作，先拦下免得白跑一趟请求。
 */
export function validateMoveTarget(path: string, targetDirInput: string): MoveCheck {
  const rawTarget = (targetDirInput ?? '').trim();
  let targetDir = '';
  if (rawTarget) {
    const checked = validateNewFolderPath(rawTarget);
    if (checked.ok === false) {
      return checked;
    }
    targetDir = checked.path;
  }
  const cleanPath = (path ?? '').replace(/\/+$/, '');
  if (!cleanPath) {
    return { ok: false, message: '要移动的文件路径为空' };
  }
  if (targetDir && (targetDir === cleanPath || targetDir.startsWith(`${cleanPath}/`))) {
    return { ok: false, message: '不能移动到它自己或自己的子目录里' };
  }
  const name = baseNameOf(cleanPath);
  const newPath = targetDir ? `${targetDir}/${name}` : name;
  if (newPath === cleanPath) {
    return { ok: false, message: '已经在这个目录里了，不用移动' };
  }
  return { ok: true, targetDir, newPath };
}

/** 某个目录下（不含自身）的所有文件路径；同前缀的另一个目录不算 */
export function descendantPaths(paths: string[], root: string): string[] {
  const clean = (root ?? '').replace(/\/+$/, '');
  if (!clean) {
    return [];
  }
  const prefix = `${clean}/`;
  const out: string[] = [];
  const seen = new Set<string>();
  for (const p of paths ?? []) {
    if (typeof p === 'string' && p.startsWith(prefix) && !seen.has(p)) {
      seen.add(p);
      out.push(p);
    }
  }
  return out;
}

/** 删除 path（文件或目录整棵）是否影响 filePath：自身或位于其下 */
export function isPathAffectedByDelete(filePath: string, deletedPath: string): boolean {
  const p = (filePath ?? '').replace(/\/+$/, '');
  const root = (deletedPath ?? '').replace(/\/+$/, '');
  if (!p || !root) {
    return false;
  }
  return p === root || p.startsWith(`${root}/`);
}

/** 回收站剩余可恢复天数：向上取整；已过期或时间非法返回 0 */
export function trashRemainingDays(expiresAt: number, now: number = Date.now()): number {
  const ms = Number(expiresAt) - Number(now);
  if (!Number.isFinite(ms) || ms <= 0) {
    return 0;
  }
  return Math.ceil(ms / TRASH_DAY_MS);
}

export function isTrashExpired(expiresAt: number, now: number = Date.now()): boolean {
  return trashRemainingDays(expiresAt, now) <= 0;
}

export function trashExpiryText(expiresAt: number, now: number = Date.now()): string {
  const days = trashRemainingDays(expiresAt, now);
  return days > 0 ? `还剩 ${days} 天可恢复` : '已过期，不能恢复';
}

/** 删除 / 到期时间按北京时间展示（项目固定 GMT+8；不依赖浏览器本地时区） */
export function formatTrashTime(ms: number): string {
  if (!Number.isFinite(ms) || ms <= 0) {
    return '—';
  }
  const d = new Date(ms + 8 * 3600_000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}`;
}

/**
 * 整理操作错误归一：优先取后端 HTTP 错误体 response.data.msg（与 fileErrorMessage 同口径），
 * 其次业务错误（BusinessError）自带的后端人话；axios 英文 / 空白 / 断网一律用兜底文案。
 */
export function organizeErrorMessage(e: unknown, fallback: string): string {
  const err = e as
    | {
        response?: { data?: { msg?: unknown } };
        msg?: unknown;
        message?: unknown;
        name?: unknown;
      }
    | null
    | undefined;
  const backendMsg = err?.response?.data?.msg;
  if (typeof backendMsg === 'string' && backendMsg.trim()) {
    return backendMsg.trim();
  }
  if (typeof err?.msg === 'string' && err.msg.trim()) {
    return err.msg.trim();
  }
  if (err?.name === 'BusinessError' && typeof err?.message === 'string' && err.message.trim()) {
    return err.message.trim();
  }
  return fallback;
}
