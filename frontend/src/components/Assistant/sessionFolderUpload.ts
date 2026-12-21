/**
 * 「选一个文件夹，只上传副本」的挑选规则（写文件总板 v1.2 Q13-1，2026-12-06）。
 *
 * <p>板上原文：「选的是你电脑上的文件夹；只上传副本：12 个文件 3.2 MB，原件不动；配额先摆出来：
 * 每会话最多 50 MB」，并且「相对路径最多 3 层、隐藏文件 / 符号链接跳过」。浏览器的文件夹选择给的是
 * {@code webkitRelativePath}（拿不到符号链接），所以这里只管：隐藏（任一段以点开头）、层级太深、
 * 类型不收、单个太大、加起来超过会话配额。</p>
 *
 * <p>纯函数：不碰文件、不发请求。真正的上限仍由后端再核一遍（这里只是先摆出来，别传完了才说放不下）。</p>
 */

/** 会话文件夹收的类型（与后端 {@code WorkspacePaths.SERVED_EXTENSIONS} 一致：纯文本 + 文档 + 图片 + 压缩包，W3c 起加 py / zip） */
export const SERVED_EXT = ['md', 'csv', 'json', 'txt', 'xlsx', 'docx', 'pptx', 'ppt', 'pdf', 'png', 'jpg', 'jpeg', 'py', 'zip'];

/** 类型不符时的人话，与后端 WorkspacePaths.SERVED_HINT 逐字一致（对账靠 servedExtGuard.test.ts） */
export const SERVED_HINT = '只支持纯文本（csv / json / md / py / txt）、文档（docx / pdf / ppt / pptx / xlsx）、图片（jpeg / jpg / png）和压缩包（zip）';

/** 会话文件夹 50 MB、单文件 10 MB（与后端 {@code WorkspaceStore} 的默认值一致） */
export const SESSION_MAX_BYTES = 50 * 1024 * 1024;
export const FILE_MAX_BYTES = 10 * 1024 * 1024;

/** 相对路径最多几层（板上 Q13-1） */
export const MAX_DEPTH = 3;

export interface PickedEntry {
  /** 相对路径（web 里是 file.webkitRelativePath；单文件选择时就是文件名） */
  relPath: string;
  size: number;
}

export interface Rejected {
  relPath: string;
  reason: string;
}

export interface UploadPlan<T extends PickedEntry = PickedEntry> {
  /** 要传的（已经拍平成文件名——会话文件夹里不建子目录） */
  files: string[];
  /** 要传的条目原对象（调用方拿它去真上传；只留文件名不够） */
  accepted: T[];
  rejected: Rejected[];
  totalBytes: number;
}

/** 拍平：只留文件名（会话文件夹不分目录，和上传接口一致） */
export function flattenName(relPath: string): string {
  const cut = Math.max(relPath.lastIndexOf('/'), relPath.lastIndexOf('\\'));
  return cut < 0 ? relPath : relPath.slice(cut + 1);
}

/**
 * 上传前把目录里挑出来的 File 包成「只有文件名」的新 File。
 * Chromium 会把目录选择的相对路径（webkitRelativePath）当作 multipart 的 filename 发给后端，
 * 后端 uploadName 拒带目录的名字（400「上传的文件名不能带目录（只传文件名，文件会落到本会话文件夹里）」）；新 File 不带相对路径，名字就是拍平后的文件名。
 */
export function asFlatFile(file: File, relPath?: string): File {
  const name = flattenName(relPath || file.name);
  const rel = (file as File & { webkitRelativePath?: string }).webkitRelativePath;
  if (file.name === name && !rel) {
    return file;
  }
  return new File([file], name, { type: file.type, lastModified: file.lastModified });
}

/** 会话文件夹上传前的类型 / 大小校验（Composer 胶囊 kind=folder 用；附件仍走 attachmentQueue.validateAttachmentFile） */
export function validateFolderUploadFile(file: { name: string; size: number }):
  | { ok: true }
  | { ok: false; kind: 'type' | 'oversize'; message: string } {
  const name = flattenName(file.name || '');
  const dot = name.lastIndexOf('.');
  const ext = dot <= 0 ? '' : name.slice(dot + 1).toLowerCase();
  if (!SERVED_EXT.includes(ext)) {
    return {
      ok: false,
      kind: 'type',
      message: ext ? `.${ext} 不是会话文件夹收的类型。${SERVED_HINT}` : '没有扩展名'
    };
  }
  if (file.size > FILE_MAX_BYTES) {
    return { ok: false, kind: 'oversize', message: '单个文件超过 10 MB' };
  }
  return { ok: true };
}

/**
 * 挑一遍：能传的进 {@link UploadPlan.files}，不传的带人话原因进 {@link UploadPlan.rejected}。
 * 顺序 = 隐藏 / 层级 / 类型 / 单个太大 / 拍平后同名 / 加起来超过会话配额；前面被拒的不会计入总量。
 */
/** limitBytes：这个会话还剩多少空间（已经放过文件时传剩余量；不传=整会话 50 MB）。
 *  真实上限仍由后端再核一遍，这里只是「先摆出来，别传完了才说放不下」。
 *  subject：这批文件放进「会话」还是「项目」（项目工作区的上传弹框）——跳过原因里照实说，别在项目弹框里讲「会话」。 */
export function planFolderUpload<T extends PickedEntry>(
  entries: T[],
  limitBytes: number = SESSION_MAX_BYTES,
  subject: '会话' | '项目' = '会话'
): UploadPlan<T> {
  const files: string[] = [];
  const accepted: T[] = [];
  const rejected: Rejected[] = [];
  let totalBytes = 0;
  /** 已经收下的文件名（不分大小写——盘上比路径就是这么比的）：会话文件夹不分目录，a/x.md 和 b/x.md 拍平后是同一个文件 */
  const taken = new Set<string>();
  for (const e of entries) {
    const rel = e.relPath || '';
    const segments = rel.split(/[\\/]/).filter((s) => s !== '');
    const name = flattenName(rel);
    if (segments.some((s) => s.startsWith('.'))) {
      rejected.push({ relPath: rel, reason: '隐藏文件（名字以点开头），跳过' });
      continue;
    }
    if (segments.length > MAX_DEPTH) {
      rejected.push({ relPath: rel, reason: `文件夹层级太深（最多 ${MAX_DEPTH} 层）` });
      continue;
    }
    const dot = name.lastIndexOf('.');
    const ext = dot <= 0 ? '' : name.slice(dot + 1).toLowerCase();
    if (!SERVED_EXT.includes(ext)) {
      rejected.push({
        relPath: rel,
        // 说成两句（主审验收 W3c 改）：第一句点名这个文件，第二句照搬后端那句 SERVED_HINT（逐字一致）。
        // 原先套「不在支持的 … 里」，后端那句开头是「只支持 …」，连起来读不通
        reason: ext ? `.${ext} 不是${subject}文件夹收的类型。${SERVED_HINT}` : '没有扩展名'
      });
      continue;
    }
    if (e.size > FILE_MAX_BYTES) {
      rejected.push({ relPath: rel, reason: '单个文件超过 10 MB' });
      continue;
    }
    // 两个都传的话，后传的会把先传的顶成「同一文件的第 2 版」——用户以为传了两份，其实只剩一份
    if (taken.has(name.toLowerCase())) {
      rejected.push({ relPath: rel, reason: `和另一个文件同名（${subject}文件夹不分目录，只留了先出现的那个）` });
      continue;
    }
    taken.add(name.toLowerCase());
    if (totalBytes + e.size > limitBytes) {
      rejected.push({
        relPath: rel,
        reason:
          limitBytes < SESSION_MAX_BYTES
            ? `这个${subject}的文件放不下了（每个${subject}最多 ${SESSION_MAX_BYTES / 1024 / 1024} MB，还剩 ${formatSize(limitBytes)}）`
            : `这个${subject}的文件放不下了（每个${subject}最多 50 MB）`
      });
      continue;
    }
    totalBytes += e.size;
    files.push(name);
    accepted.push(e);
  }
  return { files, accepted, rejected, totalBytes };
}

/** 结果一句话（传给 toast）：传了几个、跳了几个、为什么跳过（最多列 3 条原因） */
export function folderUploadSummary(plan: UploadPlan): string {
  if (plan.files.length === 0 && plan.rejected.length === 0) {
    return '这个文件夹里没有可传的文件';
  }
  const parts: string[] = [];
  if (plan.files.length > 0) {
    parts.push(`已传 ${plan.files.length} 个文件（${formatSize(plan.totalBytes)}）到本会话文件夹`);
  }
  if (plan.rejected.length > 0) {
    const reasons = Array.from(new Set(plan.rejected.map((r) => r.reason))).slice(0, 3);
    parts.push(`跳过 ${plan.rejected.length} 个：${reasons.join('；')}`);
  }
  return parts.join('；');
}

export function formatSize(bytes: number): string {
  if (bytes >= 1024 * 1024) {
    return `${(bytes / 1024 / 1024).toFixed(bytes >= 10 * 1024 * 1024 ? 0 : 1)} MB`;
  }
  if (bytes >= 1024) {
    return `${Math.round(bytes / 1024)} KB`;
  }
  return `${bytes} B`;
}
