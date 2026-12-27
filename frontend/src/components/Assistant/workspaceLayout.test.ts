import { describe, expect, it } from 'vitest';
import {
  AUTO_COLLAPSE_SIDEBAR_BELOW,
  AUTO_COLLAPSE_SIDE_PANE_BELOW,
  SIDE_DEFAULT_WIDTH,
  SIDE_KEY_STEP,
  SIDE_MAX_WIDTH,
  SIDE_MIN_WIDTH,
  clampSideWidth,
  dragSideWidth,
  nextFocusIndex,
  resizeSideWidthByKey,
  resolveResizeAutoCollapse
} from './workspaceLayout';

/** Q10-07：左栏可拖宽（264 默认/最小，夹取上限） */
describe('workspaceLayout · 左栏宽度夹取与键盘步进（Q10-07）', () => {
  it('默认/最小同为 264，上限 480', () => {
    expect(SIDE_DEFAULT_WIDTH).toBe(264);
    expect(SIDE_MIN_WIDTH).toBe(264);
    expect(SIDE_MAX_WIDTH).toBe(480);
    expect(clampSideWidth(300)).toBe(300);
    expect(clampSideWidth(100)).toBe(264);
    expect(clampSideWidth(9999)).toBe(480);
    expect(clampSideWidth(Number.NaN)).toBe(264);
  });

  it('拖拽位移后夹取，非法位移回起点宽度', () => {
    expect(dragSideWidth(264, 50)).toBe(314);
    expect(dragSideWidth(264, -100)).toBe(264);
    expect(dragSideWidth(450, 100)).toBe(480);
    expect(dragSideWidth(300, Number.NaN)).toBe(300);
  });

  it('键盘：←/→ 步进 16，Home 回最小，End 到最大，其它键不处理', () => {
    expect(SIDE_KEY_STEP).toBe(16);
    expect(resizeSideWidthByKey(300, 'ArrowRight')).toBe(316);
    expect(resizeSideWidthByKey(300, 'ArrowLeft')).toBe(284);
    expect(resizeSideWidthByKey(SIDE_MIN_WIDTH, 'ArrowLeft')).toBe(SIDE_MIN_WIDTH);
    expect(resizeSideWidthByKey(470, 'ArrowRight')).toBe(SIDE_MAX_WIDTH);
    expect(resizeSideWidthByKey(400, 'Home')).toBe(SIDE_MIN_WIDTH);
    expect(resizeSideWidthByKey(300, 'End')).toBe(SIDE_MAX_WIDTH);
    expect(resizeSideWidthByKey(300, 'a')).toBeNull();
  });
});

/** Q10-22：手机抽屉 Tab 焦点圈定 */
describe('workspaceLayout · 焦点圈定下标（Q10-22）', () => {
  it('正序到末尾回第一项；Shift+Tab 到第一项回最后一项', () => {
    expect(nextFocusIndex(-1, 3, false)).toBe(0);
    expect(nextFocusIndex(-1, 3, true)).toBe(2);
    expect(nextFocusIndex(0, 3, false)).toBe(1);
    expect(nextFocusIndex(2, 3, false)).toBe(0);
    expect(nextFocusIndex(2, 3, true)).toBe(1);
    expect(nextFocusIndex(0, 3, true)).toBe(2);
    expect(nextFocusIndex(5, 3, false)).toBe(0);
    expect(nextFocusIndex(5, 3, true)).toBe(2);
  });

  it('没有可聚焦项返回 -1', () => {
    expect(nextFocusIndex(0, 0, false)).toBe(-1);
    expect(nextFocusIndex(-1, -2, true)).toBe(-1);
  });
});

/** Q10-25：窗口变窄自动收起（只收不放） */
describe('workspaceLayout · 窄屏自动收起判定（Q10-25）', () => {
  it('阈值：右栏 <480、左栏 <360', () => {
    expect(AUTO_COLLAPSE_SIDE_PANE_BELOW).toBe(480);
    expect(AUTO_COLLAPSE_SIDEBAR_BELOW).toBe(360);
  });

  it('右栏打开且对话区（主区 - 右栏）< 480 → 收起右栏；右栏收起后主区够宽则不收左栏', () => {
    const r = resolveResizeAutoCollapse({
      mainWidth: 900,
      sidePaneOpen: true,
      sidePaneWidth: 430,
      sidebarCollapsed: false,
      isMobile: false
    });
    expect(r).toEqual({ collapseSidePane: true, collapseSidebar: false });
  });

  it('右栏打开且对话区刚好 480 → 不收', () => {
    const r = resolveResizeAutoCollapse({
      mainWidth: 880,
      sidePaneOpen: true,
      sidePaneWidth: 400,
      sidebarCollapsed: false,
      isMobile: false
    });
    expect(r).toEqual({ collapseSidePane: false, collapseSidebar: false });
  });

  it('未开右栏且主区 < 360 → 收起左栏；刚好 360 不收', () => {
    expect(
      resolveResizeAutoCollapse({ mainWidth: 359, sidePaneOpen: false, sidePaneWidth: 0, sidebarCollapsed: false, isMobile: false })
    ).toEqual({ collapseSidePane: false, collapseSidebar: true });
    expect(
      resolveResizeAutoCollapse({ mainWidth: 360, sidePaneOpen: false, sidePaneWidth: 0, sidebarCollapsed: false, isMobile: false })
    ).toEqual({ collapseSidePane: false, collapseSidebar: false });
  });

  it('左栏已收起不再重复触发；且不提供自动恢复（由宿主不重置代替）', () => {
    expect(
      resolveResizeAutoCollapse({ mainWidth: 300, sidePaneOpen: false, sidePaneWidth: 0, sidebarCollapsed: true, isMobile: false })
    ).toEqual({ collapseSidePane: false, collapseSidebar: false });
  });

  it('窗口放大（宽度充足）不收起任何面板', () => {
    expect(
      resolveResizeAutoCollapse({ mainWidth: 1400, sidePaneOpen: true, sidePaneWidth: 400, sidebarCollapsed: false, isMobile: false })
    ).toEqual({ collapseSidePane: false, collapseSidebar: false });
  });

  it('手机档或主区不可测（宽 ≤0，例如子页隐藏）不触发', () => {
    expect(
      resolveResizeAutoCollapse({ mainWidth: 300, sidePaneOpen: true, sidePaneWidth: 200, sidebarCollapsed: false, isMobile: true })
    ).toEqual({ collapseSidePane: false, collapseSidebar: false });
    expect(
      resolveResizeAutoCollapse({ mainWidth: 0, sidePaneOpen: true, sidePaneWidth: 200, sidebarCollapsed: false, isMobile: false })
    ).toEqual({ collapseSidePane: false, collapseSidebar: false });
  });
});
