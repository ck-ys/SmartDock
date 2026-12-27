/**
 * Q10-18 会话行右键/长按菜单纯逻辑：定位夹边、菜单项、长按阈值。
 * 动作本身复用工作台既有处理函数（置顶 / 重命名 / 归档 / 删除），本模块不碰请求与 Vue。
 */
export const CONV_MENU_WIDTH = 132;
/** 五项菜单估算高度：5 × 32 + 上下内边距 8 ≈ 168，留一点余量 */
export const CONV_MENU_HEIGHT = 180;
/** 触摸长按触发菜单的时长（毫秒） */
export const LONG_PRESS_MS = 500;

export type ConvMenuAction = 'pin' | 'rename' | 'unread' | 'archive' | 'delete';

export interface ConvMenuItem {
  key: ConvMenuAction;
  label: string;
}

export interface ConvMenuPosition {
  left: number;
  top: number;
}

/** 以点击/长按坐标为准，把菜单夹在视口内（四周留 4px），避免贴边被裁 */
export function clampConvMenuPosition(
  x: number,
  y: number,
  vw: number,
  vh: number,
  width: number = CONV_MENU_WIDTH,
  height: number = CONV_MENU_HEIGHT
): ConvMenuPosition {
  const maxLeft = Math.max(4, vw - width - 4);
  const maxTop = Math.max(4, vh - height - 4);
  const px = Number.isFinite(x) ? x : 4;
  const py = Number.isFinite(y) ? y : 4;
  return {
    left: Math.max(4, Math.min(px, maxLeft)),
    top: Math.max(4, Math.min(py, maxTop))
  };
}

export function convMenuItems(pinned: boolean): ConvMenuItem[] {
  return [
    { key: 'pin', label: pinned ? '取消置顶' : '置顶' },
    { key: 'rename', label: '重命名' },
    { key: 'unread', label: '标为未读' },
    { key: 'archive', label: '归档' },
    { key: 'delete', label: '删除' }
  ];
}
