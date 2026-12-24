/**
 * 企业后台「智能体与专家」页签的纯函数层（专家模式二期 WP4）。
 *
 * 业务判定全部收在这里，组件只做渲染与请求：
 * - 专家状态筛选 / 计数（全部 / 待审核 / 已停用）；
 * - 行内操作按钮矩阵（按状态 + 权限 + 只读态）；
 * - 只读态与行内可写判定（全局权限 && row.canEdit）；
 * - 驳回原因校验、保存后是否补提交、文案常量。
 *
 * 接口权限以后端为准，前端只决定展示与是否发请求。
 */
import {
  canManageExperts,
  canReviewExperts,
  isBuiltinExpert,
  pendingExperts,
  type ExpertPublishStatus,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';
import type {
  SubagentDefVo,
  SubagentModelOptionVo
} from '@/api/smartdock/assistant/subagent';

/* ===== 文案常量（逐字对齐板面 Q4-1 / Q5-1 / Q8-1 与模拟图） ===== */

export const ADMIN_AGENTS_COPY = {
  topTip: '子智能体与专家集中在这里：查看全部、审核、编辑、启停；工作台「设置 → 子智能体」与「专家」页保留，两边同一份数据。',
  readonlyTip: '当前账号只读：可以查看清单与状态；审核、编辑、停用需要对应的管理权限，请回工作台处理。',
  readonlyExpertFooter: '当前账号只读：只展示清单与状态；审核 / 编辑 / 停用请回工作台「专家」页。',
  subagentTitle: '子智能体',
  subagentNote: '主助手做事途中派出去的辅助会话',
  subagentFooter: '后台只做轻治理：直接改模型 / 推理档 / 启用；名称、描述、工具范围与提示词请回工作台「设置 → 子智能体」。',
  subagentEmptyTitle: '还没有子智能体',
  subagentEmptyText: '内置的两个（通用执行 / 只读探索）已可用；需要更多请回工作台「设置 → 子智能体」新建。',
  expertTitle: '专家',
  expertNote: '同租户共享 · 审核通过后成员可见',
  expertFooter: '后台做治理：查看、审核、编辑、停用；新建与「我的专家」请回工作台「专家」页。',
  expertEmptyTitle: '还没有可用的专家',
  expertEmptyText: '审核通过的专家会出现在这里；新建与提交审核请回工作台「专家」页。',
  pendingTitle: '待审核',
  pendingNote: '通过后同租户共享；驳回必须写原因',
  errorText: '智能体与专家清单没读出来 · 请稍后重试；已加载的内容不会丢。',
  loadingText: '正在读取…',
  editDialogPrefix: '编辑专家 · ',
  editPendingNotice: '保存后会回到待审核，审核通过前大家暂时用不了这位专家',
  noPending: '没有待审核的专家',
  filterEmpty: '当前筛选下没有专家',
  editLoadError: '专家详情读取失败',
  viewLoadError: '专家详情读取失败',
  reviewsLoadError: '审核记录读取失败',
  approveError: '审核失败，请稍后重试',
  rejectError: '驳回失败，请稍后重试',
  toggleError: '启用状态保存失败，请稍后重试',
  saveError: '保存失败，请稍后重试',
  subagentDefsError: '子智能体清单读取失败',
  subagentOptionsError: '模型选项没读出来，模型下拉只显示继承默认。',
  expertsError: '专家清单读取失败'
} as const;

/* ===== 专家筛选与计数 ===== */

export type ExpertListFilter = 'all' | 'pending' | 'disabled';

export interface ExpertListFilterItem {
  key: ExpertListFilter;
  label: string;
  count: number;
}

/** 全部 = 全部状态（含草稿 / 待审核 / 共享 / 已驳回 / 已停用）；待审核 = pending；已停用 = disabled */
export function filterAgents(items: readonly ExpertVo[], filter: ExpertListFilter): ExpertVo[] {
  if (filter === 'pending') return items.filter((e) => e.publishStatus === 'pending');
  if (filter === 'disabled') return items.filter((e) => e.publishStatus === 'disabled');
  return [...items];
}

export function expertFilterCounts(items: readonly ExpertVo[]): Record<ExpertListFilter, number> {
  return {
    all: items.length,
    pending: filterAgents(items, 'pending').length,
    disabled: filterAgents(items, 'disabled').length
  };
}

export function expertFilterItems(items: readonly ExpertVo[]): ExpertListFilterItem[] {
  const counts = expertFilterCounts(items);
  return [
    { key: 'all', label: '全部', count: counts.all },
    { key: 'pending', label: '待审核', count: counts.pending },
    { key: 'disabled', label: '已停用', count: counts.disabled }
  ];
}

/** 待审核队列与页签角标共用的待审核数 */
export function pendingReviewCount(items: readonly ExpertVo[]): number {
  return pendingExperts(items).length;
}

/* ===== 展示口径 ===== */

/** 归属列：ownerName 优先；预置专家没有归属人时显示「预置」，其余空归属显示「—」 */
export function expertOwnerLabel(row: Pick<ExpertVo, 'ownerName' | 'builtin' | 'sourceKind'>): string {
  const owner = (row.ownerName ?? '').trim();
  if (owner) return owner;
  return isBuiltinExpert(row) ? '预置' : '—';
}

export type AgentStatusTone = 'ok' | 'warn' | 'bad' | 'muted';

/** 状态徽标色档（文字仍由 expertBadgeText 给出，不只靠颜色） */
export function expertStatusTone(status: ExpertPublishStatus): AgentStatusTone {
  switch (status) {
    case 'shared':
      return 'ok';
    case 'pending':
      return 'warn';
    case 'rejected':
      return 'bad';
    case 'disabled':
    case 'draft':
    default:
      return 'muted';
  }
}

export function subagentEnabledText(enabled: boolean): string {
  return enabled ? '已启用' : '已停用';
}

export function subagentEnabledTone(enabled: boolean): AgentStatusTone {
  return enabled ? 'ok' : 'muted';
}

/* ===== 权限与只读态 ===== */

/** 只读态 = 有 config 可见门，但既无 subagent:edit 也无 expert:review */
export function isAgentsReadOnly(permissions: readonly string[] | null | undefined): boolean {
  return !canManageExperts(permissions) && !canReviewExperts(permissions);
}

/** 专家行内可写 = 全局 subagent:edit && 后端回传的 row.canEdit（平台管理员后端会回 true） */
export function canEditExpertRow(row: Pick<ExpertVo, 'canEdit'>, canEditGlobal: boolean): boolean {
  return canEditGlobal && row.canEdit === true;
}

/* ===== 专家操作列（按状态 + 权限出按钮） ===== */

export type ExpertAdminAction =
  | 'view'
  | 'approve'
  | 'reject'
  | 'reviews'
  | 'edit'
  | 'disable'
  | 'enable'
  | 'goto-workbench';

export interface ExpertActionPerms {
  canEdit: boolean;
  canReview: boolean;
  readOnly: boolean;
}

/**
 * 行内操作矩阵（对齐模拟图）：
 * - 已共享：编辑 / 停用；已停用：编辑 / 重新启用；
 * - 待审核：通过 / 驳回 / 审核记录 / 编辑；已驳回：编辑；草稿：查看；
 * - 只读态：只留「去工作台处理 →」；无可用按钮时也回落到该链接（不摆落不到的按钮）。
 */
export function expertAdminActions(status: ExpertPublishStatus, perms: ExpertActionPerms): ExpertAdminAction[] {
  if (perms.readOnly) return ['goto-workbench'];
  const out: ExpertAdminAction[] = [];
  switch (status) {
    case 'shared':
      if (perms.canEdit) out.push('edit', 'disable');
      break;
    case 'disabled':
      if (perms.canEdit) out.push('edit', 'enable');
      break;
    case 'pending':
      if (perms.canReview) out.push('approve', 'reject', 'reviews');
      if (perms.canEdit) out.push('edit');
      break;
    case 'rejected':
      if (perms.canEdit) out.push('edit');
      break;
    case 'draft':
      out.push('view');
      break;
    default:
      out.push('view');
      break;
  }
  return out.length ? out : ['goto-workbench'];
}

export function expertActionLabel(action: ExpertAdminAction): string {
  switch (action) {
    case 'view':
      return '查看';
    case 'approve':
      return '通过';
    case 'reject':
      return '驳回';
    case 'reviews':
      return '审核记录';
    case 'edit':
      return '编辑';
    case 'disable':
      return '停用';
    case 'enable':
      return '重新启用';
    case 'goto-workbench':
      return '去工作台处理 →';
    default:
      return action;
  }
}

/** 待审核队列按钮顺序：查看 / 审核记录 / 驳回 / 通过；只读态或无审核权只留查看 / 去工作台处理 → */
export function pendingQueueActions(readOnly: boolean, canReview = true): ExpertAdminAction[] {
  return readOnly || !canReview ? ['view', 'goto-workbench'] : ['view', 'reviews', 'reject', 'approve'];
}

/* ===== 驳回与保存状态机 ===== */

export function validateRejectReason(raw: string): string {
  const reason = String(raw ?? '').trim();
  if (!reason) return '请填写驳回原因';
  if (reason.length > 500) return '驳回原因最多 500 个字';
  return '';
}

/** 保存后状态不是 pending 时，再调一次 submitExpert（与工作台 ExpertForm.onSave(true) 同口径） */
export function shouldSubmitAfterUpdate(status: ExpertPublishStatus | null | undefined): boolean {
  return status !== 'pending';
}

/* ===== 子智能体轻治理 ===== */

/** 模型下拉里当前值不在选项列表时，需要补一个兜底 option（与设置页一致） */
export function unlistedSubagentModel(
  def: Pick<SubagentDefVo, 'modelConfigId'>,
  models: readonly SubagentModelOptionVo[]
): boolean {
  const id = def.modelConfigId === null || def.modelConfigId === undefined ? '' : String(def.modelConfigId);
  if (!id) return false;
  return !models.some((m) => String(m.configId) === id);
}
