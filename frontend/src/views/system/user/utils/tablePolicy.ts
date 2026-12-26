/**
 * 用户管理页列表策略（列宽预算 / 状态文案 / 行内更多操作）。
 * 纯函数，不碰浏览器对象，node 环境可直接单测。
 */

export interface UserStatusMeta {
  label: string;
  tone: 'success' | 'muted';
}

/** 状态文案：0 正常 / 1 停用（与 sys_normal_disable 字典一致，未知值回退占位） */
export function userStatusMeta(status?: string | number | null): UserStatusMeta {
  const value = String(status ?? '');
  if (value === '0') return { label: '正常', tone: 'success' };
  if (value === '1') return { label: '停用', tone: 'muted' };
  return { label: '—', tone: 'muted' };
}

export interface UserColumnVisibility {
  userId: boolean;
  userName: boolean;
  nickName: boolean;
  deptName: boolean;
  roleNames: boolean;
  phonenumber: boolean;
  userLevel: boolean;
  status: boolean;
  createTime: boolean;
}

/**
 * 默认列显隐：编号 / 创建时间 / 级别为低价值列，默认收起（列设置里可随时开回）；
 * 部门 / 角色在 <1440 视口收起，给表格留出核心列与操作列的保底宽度。
 */
export function defaultUserColumnVisibility(viewportWidth: number): UserColumnVisibility {
  const wide = !(Number(viewportWidth) < 1440);
  return {
    userId: false,
    userName: true,
    nickName: true,
    deptName: wide,
    roleNames: wide,
    phonenumber: true,
    userLevel: false,
    status: true,
    createTime: false
  };
}

/**
 * 1440 桌面默认可见列的最小宽度合计（含左侧部门树时表格可用宽约 920px）：
 * 合计不超过 920px，避免出现横向滚动与固定列叠压；操作列只留编辑 / 删除 + 「更多」。
 */
export const USER_DEFAULT_COLUMN_MIN_WIDTHS = {
  selection: 46,
  userName: 96,
  nickName: 96,
  deptName: 170,
  roleNames: 110,
  phonenumber: 112,
  status: 110,
  action: 160
} as const;

export function userDefaultColumnsWidth(): number {
  return Object.values(USER_DEFAULT_COLUMN_MIN_WIDTHS).reduce((sum, width) => sum + width, 0);
}

export interface UserRowMoreFlags {
  protectedUser: boolean;
  /** 与模板逐条对齐的四个下拉项各自的显示条件 */
  canAuthRole: boolean;
  canTransfer: boolean;
  canResetPwd: boolean;
  canCleanup: boolean;
}

/** 操作列「更多」是否还有可见项（直接按钮为编辑 / 删除）；受保护账号只在可转交时显示 */
export function hasUserRowMoreActions(flags: UserRowMoreFlags): boolean {
  if (flags.canTransfer) return true;
  if (flags.protectedUser) return false;
  return flags.canAuthRole || flags.canResetPwd || flags.canCleanup;
}
