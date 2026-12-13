import { describe, expect, it } from 'vitest';
import { applyPwdFlag, showDefaultPwdNotice, type PwdFlagTarget } from './pwdChangeFlag';

describe('默认密码软提示的显隐', () => {
  it('还在用默认密码、没点过不再提醒、强制门没开 → 显示', () => {
    expect(showDefaultPwdNotice({ defaultPwdPrompt: true })).toBe(true);
  });

  it('后端没带这个字段（旧版后端）→ 不显示', () => {
    expect(showDefaultPwdNotice({})).toBe(false);
    expect(showDefaultPwdNotice({ defaultPwdPrompt: false })).toBe(false);
  });

  it('点过「不再提醒」→ 不显示', () => {
    expect(showDefaultPwdNotice({ defaultPwdPrompt: true, defaultPwdDismissed: true })).toBe(false);
  });

  it('强制改密门同时开着 → 不显示（弹窗已盖住整页，不画重复的一条）', () => {
    expect(showDefaultPwdNotice({ defaultPwdPrompt: true, pwdChangeRequired: true })).toBe(false);
  });
});

describe('强制改密标记', () => {
  it('改密成功后把标记清成 false', () => {
    const store: PwdFlagTarget = { pwdChangeRequired: true };
    expect(applyPwdFlag(store, false)).toBe(false);
    expect(store.pwdChangeRequired).toBe(false);
  });

  it('标记可以再次置 true（管理员重置密码等场景）', () => {
    const store: PwdFlagTarget = {};
    expect(applyPwdFlag(store, true)).toBe(true);
    expect(store.pwdChangeRequired).toBe(true);
  });

  it('非 true 的入参一律按 false 处理，不把 truthy 字符串当打开', () => {
    const store: PwdFlagTarget = { pwdChangeRequired: true };
    expect(applyPwdFlag(store, 'yes' as any)).toBe(false);
    expect(store.pwdChangeRequired).toBe(false);
  });
});
