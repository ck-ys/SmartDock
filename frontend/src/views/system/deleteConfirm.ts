/**
 * OPS-01 删除确认文案纯函数（系统 / 监控页共用）。
 *
 * 规则：单条写名称，取不到名称才退回编号；多条列出前 3 个名字，其余用「等 N 项」收尾。
 */
export const DELETE_CONFIRM_MAX_NAMES = 3;

export interface DeleteConfirmTarget {
  id?: string | number | null;
  name?: string | number | null;
}

const targetLabel = (target: DeleteConfirmTarget): string => {
  const name = String(target.name ?? '').trim();
  if (name) return `「${name}」`;
  return `编号「${target.id ?? ''}」`;
};

export const buildDeleteConfirmMessage = (entityLabel: string, targets: DeleteConfirmTarget[]): string => {
  const list = targets ?? [];
  if (!list.length) return `是否确认删除${entityLabel}？`;
  const shown = list.slice(0, DELETE_CONFIRM_MAX_NAMES).map(targetLabel).join('、');
  const suffix = list.length > DELETE_CONFIRM_MAX_NAMES ? `等 ${list.length} 项` : '';
  return `是否确认删除${entityLabel}${shown}${suffix}？`;
};
