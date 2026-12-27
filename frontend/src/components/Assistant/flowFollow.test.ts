import { describe, expect, it } from 'vitest';
import { isWelcomeFlow, shouldStickToBottom } from './flowFollow';

describe('会话欢迎态与滚动跟随纯函数（工单5 M390-05）', () => {
  it('isWelcomeFlow：没有回合也没有排队才算欢迎态', () => {
    expect(isWelcomeFlow(0, 0)).toBe(true);
    expect(isWelcomeFlow(0, 1)).toBe(false);
    expect(isWelcomeFlow(1, 0)).toBe(false);
    expect(isWelcomeFlow(2, 0)).toBe(false);
  });

  it('shouldStickToBottom：欢迎态即使 follow=true 也不自动贴底（打开时停在顶部）', () => {
    expect(shouldStickToBottom({ follow: true, turnCount: 0, queueCount: 0 })).toBe(false);
    expect(shouldStickToBottom({ follow: false, turnCount: 0, queueCount: 0 })).toBe(false);
  });

  it('shouldStickToBottom：有消息后 follow=true 仍照常贴底；用户上翻（follow=false）不打扰', () => {
    expect(shouldStickToBottom({ follow: true, turnCount: 1, queueCount: 0 })).toBe(true);
    expect(shouldStickToBottom({ follow: true, turnCount: 0, queueCount: 1 })).toBe(true);
    expect(shouldStickToBottom({ follow: false, turnCount: 3, queueCount: 0 })).toBe(false);
  });
});
