import { describe, expect, it } from 'vitest';
import type { AssistantConversation } from '@/api/smartdock/assistant';
import {
  CONV_MENU_WIDTH,
  LONG_PRESS_MS,
  clampConvMenuPosition,
  convMenuItems
} from './conversationMenu';

describe('conversationMenu · 会话右键/长按菜单纯逻辑（Q10-18）', () => {
  it('菜单位置夹在视口内（四周留 4px），越界时贴边', () => {
    const pos = clampConvMenuPosition(500, 400, 1000, 800);
    expect(pos.left).toBeGreaterThanOrEqual(4);
    expect(pos.top).toBeGreaterThanOrEqual(4);
    expect(pos.left + CONV_MENU_WIDTH).toBeLessThanOrEqual(996);
    expect(clampConvMenuPosition(999, 799, 1000, 800).left).toBeLessThanOrEqual(1000 - CONV_MENU_WIDTH - 4);
    expect(clampConvMenuPosition(-20, -10, 1000, 800)).toEqual({ left: 4, top: 4 });
    expect(clampConvMenuPosition(0, 0, 320, 240)).toEqual({ left: 4, top: 4 });
  });

  it('菜单项固定五项：置顶/取消置顶 → 重命名 → 标为未读 → 归档 → 删除', () => {
    expect(convMenuItems(false).map((x) => x.label)).toEqual(['置顶', '重命名', '标为未读', '归档', '删除']);
    expect(convMenuItems(true).map((x) => x.label)).toEqual(['取消置顶', '重命名', '标为未读', '归档', '删除']);
    expect(convMenuItems(false).map((x) => x.key)).toEqual(['pin', 'rename', 'unread', 'archive', 'delete']);
  });

  it('长按计时阈值是正数（触摸长按触发菜单）', () => {
    expect(LONG_PRESS_MS).toBeGreaterThanOrEqual(300);
    expect(LONG_PRESS_MS).toBeLessThanOrEqual(900);
  });
});
