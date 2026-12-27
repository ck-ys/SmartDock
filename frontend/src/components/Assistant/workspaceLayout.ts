/**
 * 工作台壳层纯函数（Q10-07 / Q10-22 / Q10-25）：
 * 左栏拖宽夹取与键盘步进、手机抽屉 Tab 焦点圈定索引、窄屏自动收起判定。
 * 不碰 DOM、不读 localStorage——尺寸与开关状态由 AssistantWorkspace 持有。
 */

/** 左栏宽度与收起状态的本地持久化键（只存本机浏览器，不跟账号走） */
export const SIDE_WIDTH_STORAGE_KEY = 'smartdock.agent.sidebarWidth';
export const SIDE_COLLAPSED_STORAGE_KEY = 'smartdock.agent.sidebarCollapsed';

/** 左栏默认宽度与可拖拽最小宽度（ZCode 同口径：264px；Home 与 aria-valuemin 共用此边界） */
export const SIDE_DEFAULT_WIDTH = 264;
export const SIDE_MIN_WIDTH = 264;
export const SIDE_MAX_WIDTH = 480;
export const SIDE_KEY_STEP = 16;

/** 窗口变窄时自动收起阈值（对话区实际宽度，px）：右栏 < 480、左栏 < 360 */
export const AUTO_COLLAPSE_SIDE_PANE_BELOW = 480;
export const AUTO_COLLAPSE_SIDEBAR_BELOW = 360;

/** 左栏宽度夹到合法区间；非法输入回到默认宽度 */
export function clampSideWidth(px: number): number {
  if (!Number.isFinite(px)) {
    return SIDE_DEFAULT_WIDTH;
  }
  return Math.min(SIDE_MAX_WIDTH, Math.max(SIDE_MIN_WIDTH, Math.round(px)));
}

/** 拖宽：起点宽度 + 水平位移后夹取 */
export function dragSideWidth(startWidth: number, deltaX: number): number {
  if (!Number.isFinite(startWidth)) {
    return SIDE_DEFAULT_WIDTH;
  }
  return clampSideWidth(startWidth + (Number.isFinite(deltaX) ? deltaX : 0));
}

/** 键盘调宽：←/→ 步进 16，Home 回最小，End 到最大；其它键不处理 */
export function resizeSideWidthByKey(width: number, key: string): number | null {
  const current = clampSideWidth(width);
  if (key === 'ArrowLeft') {
    return clampSideWidth(current - SIDE_KEY_STEP);
  }
  if (key === 'ArrowRight') {
    return clampSideWidth(current + SIDE_KEY_STEP);
  }
  if (key === 'Home') {
    return SIDE_MIN_WIDTH;
  }
  if (key === 'End') {
    return SIDE_MAX_WIDTH;
  }
  return null;
}

/** 手机抽屉 Tab 圈定的下一个焦点下标：越界/无聚焦时从头（Shift 从尾）开始，循环 */
export function nextFocusIndex(activeIndex: number, count: number, shift: boolean): number {
  if (count <= 0) {
    return -1;
  }
  if (activeIndex < 0 || activeIndex >= count) {
    return shift ? count - 1 : 0;
  }
  return shift ? (activeIndex - 1 + count) % count : (activeIndex + 1) % count;
}

export function shouldAutoCollapseSidePane(conversationWidth: number): boolean {
  return conversationWidth < AUTO_COLLAPSE_SIDE_PANE_BELOW;
}

export function shouldAutoCollapseSidebar(conversationWidth: number): boolean {
  return conversationWidth < AUTO_COLLAPSE_SIDEBAR_BELOW;
}

export interface ResizeAutoCollapseInput {
  /** 主区（含会话 + 右栏）实际宽度，来自 mainRef.clientWidth；≤0 表示当前不可测（如子页隐藏） */
  mainWidth: number;
  sidePaneOpen: boolean;
  /** 右栏当前实际占位宽度（已受 max-width 约束） */
  sidePaneWidth: number;
  sidebarCollapsed: boolean;
  isMobile: boolean;
}

export interface ResizeAutoCollapseResult {
  collapseSidePane: boolean;
  collapseSidebar: boolean;
}

/**
 * 窗口 resize 时的自动收起判定（只收不放）：
 * - 只在窗口 resize 且主区可测时生效；手机档不套桌面分栏策略；
 * - 右栏打开且对话区（主区减右栏）< 480 → 收起右栏（只隐藏容器、不关页签，由宿主处理）；
 * - 右栏收起后对话区回到主区宽，若左栏仍展开且 < 360 → 收起左栏；
 * - 变宽不触发任何自动恢复（用户手动展开）。
 */
export function resolveResizeAutoCollapse(input: ResizeAutoCollapseInput): ResizeAutoCollapseResult {
  if (input.isMobile) {
    return { collapseSidePane: false, collapseSidebar: false };
  }
  const main = Number.isFinite(input.mainWidth) ? input.mainWidth : 0;
  if (main <= 0) {
    return { collapseSidePane: false, collapseSidebar: false };
  }
  const paneWidth = Math.max(0, Number.isFinite(input.sidePaneWidth) ? input.sidePaneWidth : 0);
  const chatWithPanes = input.sidePaneOpen ? Math.max(0, main - paneWidth) : main;
  const collapseSidePane = input.sidePaneOpen && shouldAutoCollapseSidePane(chatWithPanes);
  const chatAfterPane = collapseSidePane ? main : chatWithPanes;
  const collapseSidebar = !input.sidebarCollapsed && shouldAutoCollapseSidebar(chatAfterPane);
  return { collapseSidePane, collapseSidebar };
}
