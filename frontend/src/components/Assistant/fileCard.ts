/**
 * 文件卡的纯函数（写文件拍板板 Q9-1 / Q13-1，2026-12-04）。
 *
 * 行数 / 大小 / 第几版一律来自工具返回，不编数字；副标题「新建 / 修改 N 次」按版本号推，
 * 时间用统一的相对时间（刚刚 / N 分钟前）。
 */
import { relTime } from './time';

export interface FileResult {
  path: string;
  name?: string;
  bytes?: number;
  lines?: number;
  version?: number;
  backup?: boolean;
  /** 最后修改时间（epoch 毫秒，工具返回里的真值） */
  modifiedAt?: number;
  message?: string;
}

/** 行数：按换行数；末尾没换行也算一行；空内容 0 行 */
export function countLines(text: string): number {
  if (!text) {
    return 0;
  }
  let n = 0;
  for (let i = 0; i < text.length; i++) {
    if (text.charCodeAt(i) === 10) {
      n++;
    }
  }
  return text.endsWith('\n') ? n : n + 1;
}

/** 大小：B / KB / MB，一位小数 */
export function formatBytes(bytes: number): string {
  const n = Math.max(0, Number(bytes) || 0);
  if (n < 1024) {
    return `${Math.round(n)} B`;
  }
  const kb = n / 1024;
  if (kb < 1024) {
    return `${kb.toFixed(1)} KB`;
  }
  return `${(kb / 1024).toFixed(1)} MB`;
}

/** 扩展名（小写，不带点） */
export function extOf(path: string): string {
  const name = path.split('/').pop() ?? path;
  const dot = name.lastIndexOf('.');
  return dot <= 0 ? '' : name.slice(dot + 1).toLowerCase();
}

/** 角标：md → MD */
export function fileBadge(ext: string): string {
  return (ext || '').toUpperCase();
}

/** 副标题：第 1 版「新建」，之后「修改 N 次」 */
export function fileSubline(version: number, lines: number, bytes: number, writtenAt?: number, now = Date.now()): string {
  const head = version > 1 ? `修改 ${version - 1} 次` : '新建';
  const when = relTime(writtenAt, now);
  // 行数是纯文本文件的概念：文档（xlsx / docx / pptx / pdf）的结果行数为 0，
  // 写「0 行」是假数字（写文件总板 v1.2 Q1-2，2026-12-06）
  const lineText = lines > 0 ? `${lines} 行` : '';
  return [head, lineText, formatBytes(bytes), when].filter(Boolean).join(' · ');
}

/** 文档「长什么样」一行（写文件总板 v1.2 Q1-2 / Q9-1）：几张表 · 第一张几行几列 / 几段 / 几页。
 *  形状由后端文档引擎算（doc-info / 确认卡预览），这里只负责排版；算不出来给空串，不瞎编数字 */
export function docShapeLine(
  d:
    | {
        sheets?: Array<{ rows?: number; cols?: number }> | null;
        paragraphs?: number;
        slides?: number;
        pages?: number;
        note?: string | null;
      }
    | null
    | undefined
): string {
  if (!d) {
    return '';
  }
  const sheets = d.sheets ?? [];
  if (sheets.length > 0) {
    const first = sheets[0];
    const extra = sheets.length > 1 ? `（共 ${sheets.length} 张表）` : '';
    return `${sheets.length} 张工作表 · ${first.rows ?? 0} 行 × ${first.cols ?? 0} 列${extra}`;
  }
  if (d.paragraphs) return `${d.paragraphs} 段`;
  if (d.slides) return `${d.slides} 页幻灯片`;
  if (d.pages) return `${d.pages} 页`;
  return '';
}

/** 会话文件夹里的文档（写文件总板 v1.2 Q13-1；.ppt 随上传白名单一起放行） */
export const DOC_EXTS = ['xlsx', 'docx', 'pptx', 'ppt', 'pdf'];

export function isDocPath(path: string): boolean {
  return DOC_EXTS.includes(extOf(path));
}

/** 会话文件夹里的图片（预览页重做 Q8-3，2026-12-07）：与后端 WorkspacePaths.IMAGE_EXTENSIONS 同一份；
 *  svg 有意不收（能带脚本），所以这里也认不出它 */
export const IMAGE_EXTS = ['png', 'jpg', 'jpeg'];

export function isImagePath(path: string): boolean {
  return IMAGE_EXTS.includes(extOf(path));
}

/** 会话文件夹里的压缩包（W3c / 运行环境板裁定 10，2026-12-08）：与后端 WorkspacePaths.ARCHIVE_EXTENSIONS 同一份（先只认 zip） */
export const ARCHIVE_EXTS = ['zip'];

export function isZipPath(path: string): boolean {
  return ARCHIVE_EXTS.includes(extOf(path));
}

/** 压缩包在预览区只给这一句人话 ＋ 下载按钮（不取文本、不渲染字节） */
export const ARCHIVE_PREVIEW_HINT = '压缩包不能在这里预览，下载后解开看';

/** 预览标题：超过 shown 行说「前 N 行」，否则「全文」 */
export function previewHead(total: number, shown: number): string {
  return total > shown ? `预览 · 前 ${shown} 行（共 ${total} 行）` : `预览 · 全文（共 ${total} 行）`;
}

/** 改文件预览的差异行：一行一条，前面带 − / ＋。
 *  确认卡的「查看全部内容」把这份差异行原样交给右栏（FilePanelPending.content）——右栏不做「应用替换」：
 *  这里没有文件全文，在差异行上替换会把删掉的那行也改成新值（第二轮多审代 m4 席 P1-1） */
export function editDiffLines(oldText: string, newText: string): string[] {
  const minus = (oldText || '').split('\n').map((line) => `- ${line}`);
  const plus = (newText || '').split('\n').map((line) => `+ ${line}`);
  return [...minus, ...plus];
}

/** 工具返回 → 文件卡数据；不是写文件的结果（ok:false / 人话串 / 别的 JSON）返回 null */
export function parseFileResult(resultFull: unknown): FileResult | null {
  let value: unknown = resultFull;
  for (let i = 0; i < 2 && typeof value === 'string'; i++) {
    const text = value.trim();
    if (!text.startsWith('{') && !text.startsWith('"')) {
      return null;
    }
    try {
      value = JSON.parse(text);
    } catch {
      return null;
    }
  }
  if (!value || typeof value !== 'object') {
    return null;
  }
  const obj = value as Record<string, unknown>;
  if (obj.ok !== true || typeof obj.path !== 'string' || !obj.path) {
    return null;
  }
  return {
    path: obj.path,
    name: typeof obj.name === 'string' ? obj.name : undefined,
    bytes: typeof obj.bytes === 'number' ? obj.bytes : undefined,
    lines: typeof obj.lines === 'number' ? obj.lines : undefined,
    version: typeof obj.version === 'number' ? obj.version : undefined,
    backup: obj.backup === true,
    modifiedAt: typeof obj.modifiedAt === 'number' ? obj.modifiedAt : undefined,
    message: typeof obj.message === 'string' ? obj.message : undefined
  };
}
