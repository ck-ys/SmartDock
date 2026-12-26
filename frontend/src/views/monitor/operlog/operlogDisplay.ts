/**
 * 操作日志页展示策略（状态文案 / 列默认显隐 / 桌面列宽预算）。
 */

export interface OperlogStatusMeta {
  label: string;
  tone: 'success' | 'danger' | 'muted';
}

/** 操作状态：0 成功 / 1 失败（sys_common_status 字典同口径），兼容数字与字符串 */
export function operlogStatusMeta(status?: string | number | null): OperlogStatusMeta {
  const value = String(status ?? '');
  if (value === '0') return { label: '成功', tone: 'success' };
  if (value === '1') return { label: '失败', tone: 'danger' };
  return { label: '未知', tone: 'muted' };
}

export interface OperlogColumnVisibility {
  logId: boolean;
  title: boolean;
  businessType: boolean;
  operName: boolean;
  deptName: boolean;
  operIp: boolean;
  status: boolean;
  operTime: boolean;
  costTime: boolean;
}

/** 默认列显隐：日志编号为低价值列默认收起（列设置里可开回），其余核心列默认可见 */
export function defaultOperlogColumnVisibility(): OperlogColumnVisibility {
  return {
    logId: false,
    title: true,
    businessType: true,
    operName: true,
    deptName: true,
    operIp: true,
    status: true,
    operTime: true,
    costTime: true
  };
}

/**
 * 1440 桌面默认可见列的最小宽度合计（日志编号列默认收起，可在列设置里开回）。
 * 列宽合计不超过 1120px，去掉固定操作列后不再压住「消耗时间」。
 */
export const OPERLOG_COLUMN_WIDTHS = {
  selection: 46,
  title: 120,
  businessType: 96,
  operName: 100,
  deptName: 115,
  operIp: 126,
  status: 88,
  operTime: 165,
  costTime: 105,
  action: 72
} as const;

export function operlogDefaultTableWidth(): number {
  return Object.values(OPERLOG_COLUMN_WIDTHS).reduce((sum, width) => sum + width, 0);
}
