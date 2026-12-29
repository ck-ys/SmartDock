import { describe, expect, it } from 'vitest';
import { IC } from '@/components/Assistant/icons';
import { SETUP_COPY, SETUP_MODES, setupModeCopy, setupTitle } from './setupCopy';

describe('首启向导文案', () => {
  it('三张卡的卡头图标都是图标字典里有的名字（名字写错页面上就是一块空白，构建和别的测试都不报）', () => {
    expect(SETUP_MODES.map((c) => c.icon)).toEqual(['user', 'briefcase', 'layers']);
    for (const card of SETUP_MODES) {
      expect(Object.hasOwn(IC, card.icon)).toBe(true);
    }
  });
  it('三种形态各一张卡，顺序为单人部署 / 团队部署 / 组织部署', () => {
    expect(SETUP_MODES.map((c) => c.mode)).toEqual(['solo', 'shared', 'org']);
    expect(SETUP_MODES.map((c) => c.shortLabel)).toEqual(['单人部署', '团队部署', '组织部署']);
  });

  it('每张卡都有标题 / 标签 / 说明 / 初始化说明 / 按钮文字，且没有空串', () => {
    for (const card of SETUP_MODES) {
      const fields = [card.title, card.tag, card.desc, card.init, card.keepBadge, card.keepText, card.switchText, card.successText];
      for (const value of fields) {
        expect(value.trim().length).toBeGreaterThan(0);
      }
    }
  });

  it('标题随形态变，使用设计稿的「使用规模：已选 X」句式', () => {
    expect(setupTitle('solo')).toBe('使用规模：已选 单人部署');
    expect(setupTitle('shared')).toBe('使用规模：已选 团队部署');
    expect(setupTitle('org')).toBe('使用规模：已选 组织部署');
  });

  it('按形态取卡：未知形态回落 Solo，不抛错', () => {
    expect(setupModeCopy('shared').title).toBe('一个团队一起用');
    expect(setupModeCopy('nope' as any).mode).toBe('solo');
  });

  it('底部两段小字与三步行都不为空', () => {
    expect(SETUP_COPY.kicker.trim().length).toBeGreaterThan(0);
    expect(SETUP_COPY.lede.trim().length).toBeGreaterThan(0);
    expect(SETUP_COPY.hint.trim().length).toBeGreaterThan(0);
    expect(SETUP_COPY.footerNote.trim().length).toBeGreaterThan(0);
    expect(SETUP_COPY.steps).toHaveLength(3);
    expect(SETUP_COPY.steps.every((s) => s.trim().length > 0)).toBe(true);
    expect(SETUP_COPY.stepsHint.trim().length).toBeGreaterThan(0);
  });

  it('Shared 向导文案指向「企业后台 → 用户管理」，不再出现不存在的「成员与租户」页/成员页', () => {
    const allCopy = [
      SETUP_COPY.lede,
      SETUP_COPY.footerNote,
      ...SETUP_MODES.flatMap((card) => [card.title, card.tag, card.desc, card.init])
    ].join('\n');
    expect(allCopy).not.toContain('成员与租户');
    expect(allCopy).not.toContain('成员页');
    expect(allCopy).not.toContain('小团队');
    expect(allCopy).toContain('企业后台');
    expect(allCopy).toContain('用户管理');
  });
});
