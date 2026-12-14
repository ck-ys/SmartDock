/**
 * F4「待审文件」收件箱纯函数（页面只负责摆，逻辑集中在这里，全部可单测）。
 * 口径来自工单 F4 §4：列表查询 / 驳回理由校验 / 通过提示 / 类别与大小展示 / 顶部提示条。
 */

/** 待审列表固定按 PENDING 查（这个页面只收待审） */
export interface PendingQuery {
  status: 'PENDING';
  pageNum: number;
  pageSize: number;
}

export function buildPendingQuery(pageNum: number, pageSize: number): PendingQuery {
  return { status: 'PENDING', pageNum, pageSize };
}

/** 驳回理由边界：去首尾空格后 2–500 字；返回错误文案，合法返回空串 */
export function validateRejectReason(reason: string): string {
  const text = (reason ?? '').trim();
  if (text.length < 2) return '理由至少 2 个字';
  if (text.length > 500) return '理由最多 500 个字';
  return '';
}

export interface ApproveResultLike {
  success: unknown[];
  conflict: unknown[];
}

export interface ApproveToast {
  kind: 'success' | 'warning';
  text: string;
}

/** 通过结果 → 提示：单条通过被并发抢走（conflict 且 success 为空）时提示已被别人处理 */
export function approveToastText(result: ApproveResultLike): ApproveToast {
  const hasSuccess = Array.isArray(result?.success) && result.success.length > 0;
  const hasConflict = Array.isArray(result?.conflict) && result.conflict.length > 0;
  if (!hasSuccess && hasConflict) {
    return { kind: 'warning', text: '这个文件已被别人处理' };
  }
  return { kind: 'success', text: '已通过，上传人现在可以下载了' };
}

const CATEGORY_LABEL: Record<string, string> = {
  IMAGE: '图片',
  VIDEO: '视频',
  AUDIO: '音频',
  DOCUMENT: '文档',
  TEXT: '文本',
  ARCHIVE: '压缩包',
  OTHER: '其他'
};

/** 文件类别 → 中文；未知值原样返回 */
export function categoryLabel(cat: string): string {
  return CATEGORY_LABEL[cat] || cat;
}

/** 文件大小：820 B / 340 KB / 1.2 MB / 1.25 GB（整数收掉 .0，小档保留 1 位小数） */
export function formatSize(bytes?: number | null): string {
  if (bytes === null || bytes === undefined || Number.isNaN(Number(bytes))) return '—';
  const size = Number(bytes);
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${trimZero((size / 1024).toFixed(1))} KB`;
  if (size < 1024 * 1024 * 1024) return `${trimZero((size / 1024 / 1024).toFixed(1))} MB`;
  return `${trimZero((size / 1024 / 1024 / 1024).toFixed(2))} GB`;
}

function trimZero(value: string): string {
  return String(Number(value));
}

export const REJECT_QUICK: string[] = ['文件内容与业务无关', '包含敏感信息', '请补充说明后重新上传'];

export const EMPTY_HINT = '被拦下的上传会出现在这里';

export interface InboxBannerInput {
  moduleLoaded: boolean;
  moduleOpen: boolean;
  canEdit: boolean;
  fullPageReachable: boolean;
}

export interface InboxBannerAction {
  label: string;
  to: string;
}

export interface InboxBanner {
  text: string;
  action?: InboxBannerAction;
}

const CLOSED_TEXT =
  '文件安全模块已关闭：上传 / 下载的审查闸仍然生效，这里只保留通过 / 驳回；检测记录、统计与配置要打开模块后查看。';
const OPEN_TEXT = '文件安全模块已打开：完整的审核中心在「文件安全 → 文件审核」，这里是最小收件箱。';

/**
 * 完整审核页的真实路由（菜单「文件审核」挂在「风控中心」目录下）。
 * 与 `src/utils/workspaceNav.ts` 的 `MODULE_PATH_PREFIXES` 对应：改菜单路径时两处一起改。
 */
export const FILE_REVIEW_PAGE_PATH = '/risk/file-review';

/**
 * 顶部提示条：
 * - 目录没读出来（moduleLoaded=false）→ 不显示（返回 null），免得说错模块状态
 * - 关着 → 说明 + 能开关的人给「去开启」
 * - 开着 → 说明 + 完整页路由存在时给「去完整页面」
 */
export function inboxBanner(input: InboxBannerInput): InboxBanner | null {
  if (!input.moduleLoaded) return null;
  if (input.moduleOpen) {
    return input.fullPageReachable
      ? { text: OPEN_TEXT, action: { label: '去完整页面', to: FILE_REVIEW_PAGE_PATH } }
      : { text: OPEN_TEXT };
  }
  return input.canEdit
    ? { text: CLOSED_TEXT, action: { label: '去开启', to: '/agent/modules' } }
    : { text: CLOSED_TEXT };
}
