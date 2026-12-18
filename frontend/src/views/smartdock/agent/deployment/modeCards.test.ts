import { describe, expect, it } from 'vitest';
import { MODE_CARDS, MODE_ORDER, nextMode, prevMode } from './modeCards';

describe('部署形态卡片与升降级', () => {
  it('顺序固定为 Solo → Shared → Org', () => {
    expect(MODE_ORDER).toEqual(['solo', 'shared', 'org']);
    expect(Object.keys(MODE_CARDS)).toEqual(MODE_ORDER);
  });

  it('nextMode：solo→shared→org，Org 之后为空', () => {
    expect(nextMode('solo')).toBe('shared');
    expect(nextMode('shared')).toBe('org');
    expect(nextMode('org')).toBeNull();
  });

  it('prevMode：org→shared→solo，Solo 之前为空', () => {
    expect(prevMode('org')).toBe('shared');
    expect(prevMode('shared')).toBe('solo');
    expect(prevMode('solo')).toBeNull();
  });

  it('每张卡的标题 / 人话 / 初始化 / 升降说明都不为空', () => {
    for (const mode of MODE_ORDER) {
      const card = MODE_CARDS[mode];
      expect(card.mode).toBe(mode);
      expect(card.shortLabel).toMatch(/^(Solo|Shared|Org)$/);
      for (const field of [card.title, card.human, card.init, card.upgradeNote, card.downgradeNote] as string[]) {
        expect(field.trim().length).toBeGreaterThan(0);
      }
    }
  });

  it('Shared 口径指向「企业后台 → 用户管理」，不再出现不存在的「成员与租户」页/成员页', () => {
    const allCopy = MODE_ORDER.flatMap((mode) => {
      const card = MODE_CARDS[mode];
      return [card.title, card.human, card.init, card.upgradeNote, card.downgradeNote];
    }).join('\n');
    expect(allCopy).not.toContain('成员与租户');
    expect(allCopy).not.toContain('成员页');
    expect(allCopy).toContain('企业后台');
    expect(allCopy).toContain('用户管理');
  });
});
