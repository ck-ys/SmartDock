import { beforeEach, describe, expect, it } from 'vitest';
import {
  clampPanelWidth,
  createFilePanelState,
  FILE_PANEL_WIDTH_KEY,
  FP_WIDTH_DEFAULT,
  FP_WIDTH_MAX,
  FP_WIDTH_MIN
} from './filePanel';

/**
 * 写文件总板 v1.2 Q9-1（2026-12-06）：右栏可拖宽、宽度会记住。
 *
 * 宽度规则：最窄 240（ZCode 同款下限）、最宽 720 且不超过窗口 60%（给对话留地方）；
 * 拖动中只改内存，松手才写 localStorage；存储坏掉（隐私模式 / 手改坏了）一律退回默认 400。
 *
 * @vitest-environment jsdom
 */
describe('右栏宽度：夹区间', () => {
  it('下限 240、上限 720（小窗口再按 60% 收）', () => {
    expect(FP_WIDTH_MIN).toBe(240);
    expect(FP_WIDTH_MAX).toBe(720);
    expect(clampPanelWidth(100, 1440)).toBe(240);
    expect(clampPanelWidth(2000, 1440)).toBe(720);
    expect(clampPanelWidth(700, 1024)).toBe(614);
    expect(clampPanelWidth(480, 1024)).toBe(480);
  });

  it('没给数 / 给了坏数：退回默认 400', () => {
    expect(FP_WIDTH_DEFAULT).toBe(400);
    expect(clampPanelWidth(Number.NaN, 1440)).toBe(400);
    expect(clampPanelWidth(Infinity, 1440)).toBe(400);
  });
});

describe('右栏宽度：记住', () => {
  beforeEach(() => {
    localStorage.clear();
    // jsdom 默认 1024 宽；这里按常见桌面 1440 算，断言才好写死
    Object.defineProperty(window, 'innerWidth', { value: 1440, configurable: true });
  });

  it('拖动中只改内存，松手（persist=true）才落 localStorage', () => {
    const p = createFilePanelState();
    p.setWidth(480);
    expect(p.state.width).toBe(480);
    expect(localStorage.getItem(FILE_PANEL_WIDTH_KEY), '拖动中不该写存储').toBeNull();

    p.setWidth(520, true);
    expect(localStorage.getItem(FILE_PANEL_WIDTH_KEY)).toBe(String(520));
  });

  it('拖到越界也被夹住再存（不会把 9999 记下来）', () => {
    const p = createFilePanelState();
    p.setWidth(9999, true);
    expect(p.state.width).toBe(720);
    expect(localStorage.getItem(FILE_PANEL_WIDTH_KEY)).toBe('720');
  });

  it('存储里是坏值：新开一个状态退回默认 400，不把面板撑坏', () => {
    localStorage.setItem(FILE_PANEL_WIDTH_KEY, 'abc');
    const p = createFilePanelState();
    expect(p.state.width).toBe(400);
  });

  it('拖动中标记 resizing（宿主据此停掉让位动画），松手复位', () => {
    const p = createFilePanelState();
    expect(p.state.resizing).toBe(false);
    p.setResizing(true);
    expect(p.state.resizing).toBe(true);
    p.setResizing(false);
    expect(p.state.resizing).toBe(false);
  });
});
