export const FAB_SIZE_DESKTOP = 56;
export const FAB_SIZE_MOBILE = 60;
export const FAB_EDGE_OFFSET = 24;
export const FAB_CONTENT_GAP = 16;

/**
 * 工单5 BALL-01：悬浮球固定右下会压住表格最后一行右侧 / 390 右缘按钮。
 * 壳层内容区末尾预留「球位 + 安全间距」：滚到底时最后一行底边在球顶之上。
 * 球位口径与壳层令牌 --app-fab-yield 一致：桌面 56+24=80，手机 60+24=84(+safe)。
 */
export function fabOccupiedHeight(mobile: boolean): number {
  return (mobile ? FAB_SIZE_MOBILE : FAB_SIZE_DESKTOP) + FAB_EDGE_OFFSET;
}

/** 内容区底部要留出的高度 = 球位 + 16px 安全间距（桌面 96 / 手机 100） */
export function fabReserveHeight(mobile: boolean, gap = FAB_CONTENT_GAP): number {
  return fabOccupiedHeight(mobile) + gap;
}

/**
 * 哪些页面需要留白：悬浮球在 /ai/assistant*（含会话页与管理页）和 /agent 隐藏
 * （口径同 components/Assistant/index.vue 的 v-show），这些页面不留多余空白。
 */
export function needsFabReserve(path: string): boolean {
  const bare = String(path || '').split(/[?#]/)[0] || '';
  const p = bare.startsWith('/') ? bare : `/${bare}`;
  if (p === '/agent' || p.startsWith('/agent/')) return false;
  return !p.startsWith('/ai/assistant');
}
