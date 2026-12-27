/**
 * 「用量与成本」页展示策略（状态文案 / 明细列默认隐藏 / 列宽预算）。
 */

export interface UsageStatusMeta {
  label: '成功' | '失败';
  tone: 'success' | 'danger';
}

/** 调用状态：后端 success='1' 成功，其余按失败展示 */
export function usageStatusMeta(success?: string | null): UsageStatusMeta {
  return String(success ?? '') === '1' ? { label: '成功', tone: 'success' } : { label: '失败', tone: 'danger' };
}

/** 明细表默认收起的低价值列（列设置里可随时打开） */
export const USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS = ['configId', 'billingMode', 'cachedPromptTokens', 'baseCost', 'serviceFee'] as const;

/** 明细列显隐：未被隐藏即显示 */
export function isUsageDetailColumnVisible(key: string, hidden: readonly string[]): boolean {
  return !hidden.includes(key);
}

/** 默认可见列的最小宽度合计（桌面 1440 内容宽约 1125px，预算不超过 1120px） */
export const USAGE_DETAIL_VISIBLE_WIDTHS = {
  createTime: 168,
  caller: 118,
  scene: 116,
  modelName: 120,
  promptTokens: 96,
  completionTokens: 96,
  latencyMs: 78,
  costAmount: 100,
  status: 78,
  errorMsg: 132
} as const;

/** 默认隐藏列的最小宽度（列设置全开时在表格容器内横滚，不做固定列遮挡） */
export const USAGE_DETAIL_HIDDEN_WIDTHS = {
  cachedPromptTokens: 96,
  configId: 118,
  billingMode: 110,
  baseCost: 105,
  serviceFee: 105
} as const;

export function usageDetailVisibleWidth(): number {
  return Object.values(USAGE_DETAIL_VISIBLE_WIDTHS).reduce((sum, width) => sum + width, 0);
}
