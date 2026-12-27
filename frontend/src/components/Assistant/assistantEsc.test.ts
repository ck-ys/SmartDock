import { describe, expect, it } from 'vitest';
import { resolveEscAction, type EscContext } from './assistantEsc';

const allLower = {
  pendingAsk: true,
  helpOpen: true,
  taskFilterOpen: true,
  moreOpen: true,
  taskMenuOpen: true,
  sessionMenuOpen: true,
  sideOpen: true,
  composerPopOpen: true,
  gateOpen: true,
  sending: true,
  inputFocused: true
} satisfies EscContext;

/** B3：Esc 分层优先级——重命名 → pendingAsk/help → 菜单/侧栏/输入区弹层 → gate → 无弹层且生成中 stop */
describe('resolveEscAction: Esc 分层优先级', () => {
  it('GLM54 P2-7 命令面板在最上层：打开时 Esc 只关面板，不落到重命名/菜单/停止', () => {
    expect(resolveEscAction({ ...allLower, paletteOpen: true })).toBe('palette');
    expect(resolveEscAction({ paletteOpen: true, sending: true, inputFocused: true })).toBe('palette');
  });

  it('重命名输入框优先：只取消重命名，不停生成也不关其它层', () => {
    expect(resolveEscAction({ ...allLower, renaming: true })).toBe('cancel-rename');
  });

  it('pending 确认卡优先于 help / 菜单 / gate / stop', () => {
    expect(resolveEscAction({ ...allLower, renaming: false })).toBe('pending-ask');
  });

  it('帮助层关闭优先于菜单 / gate / stop', () => {
    expect(resolveEscAction({ ...allLower, renaming: false, pendingAsk: false })).toBe('help');
  });

  it('Q10-02 状态胶囊浮层优先于 stop：按 Esc 先关浮层，不停止正在生成/暂停队列', () => {
    expect(resolveEscAction({ capsuleOpen: true, sending: true, inputFocused: true })).toBe('capsule');
    expect(resolveEscAction({ ...allLower, renaming: false, pendingAsk: false, helpOpen: false, capsuleOpen: true })).toBe('capsule');
  });

  it('Q10-02 顶栏 ⋯ 菜单打开且生成中：Esc 只关菜单，不落到 stop', () => {
    expect(resolveEscAction({ moreOpen: true, sending: true, inputFocused: false })).toBe('more-menu');
    expect(resolveEscAction({ moreOpen: true, sending: true, inputFocused: true })).toBe('more-menu');
  });

  it('Q10-26 查找条打开且生成中：Esc 先关查找条，不落到 stop；胶囊浮层仍高于查找条', () => {
    expect(resolveEscAction({ findOpen: true, sending: true, inputFocused: true })).toBe('find');
    expect(resolveEscAction({ ...allLower, renaming: false, pendingAsk: false, helpOpen: false, findOpen: true })).toBe('find');
    expect(resolveEscAction({ capsuleOpen: true, findOpen: true, sending: true })).toBe('capsule');
  });

  it('菜单/侧栏逐层：taskFilter → more → taskMenu → sessionMenu → side', () => {
    const base: EscContext = { renaming: false, pendingAsk: false, helpOpen: false, gateOpen: true, sending: true, inputFocused: true };
    expect(resolveEscAction({ ...base, taskFilterOpen: true, moreOpen: true, taskMenuOpen: true, sessionMenuOpen: true, sideOpen: true })).toBe('task-filter');
    expect(resolveEscAction({ ...base, moreOpen: true, taskMenuOpen: true, sessionMenuOpen: true, sideOpen: true })).toBe('more-menu');
    expect(resolveEscAction({ ...base, taskMenuOpen: true, sessionMenuOpen: true, sideOpen: true })).toBe('task-menu');
    expect(resolveEscAction({ ...base, sessionMenuOpen: true, sideOpen: true })).toBe('session-menu');
    expect(resolveEscAction({ ...base, sideOpen: true })).toBe('side');
  });

  it('输入区弹层（命令/组合/auto/ring 等）只关闭弹层，不停生成', () => {
    expect(resolveEscAction({ composerPopOpen: true, gateOpen: true, sending: true, inputFocused: true })).toBe('composer-pop');
  });

  it('gate 吞掉 Esc：不停止生成', () => {
    expect(resolveEscAction({ gateOpen: true, sending: true, inputFocused: true })).toBe('gate');
  });

  it('无任何弹层且生成中：即使焦点在输入框里，Esc 也停止生成（与按钮 title「Esc 同效」一致）', () => {
    expect(resolveEscAction({ sending: true, inputFocused: true })).toBe('stop');
    expect(resolveEscAction({ sending: true, inputFocused: false })).toBe('stop');
  });

  it('不在生成也无弹层：没有动作', () => {
    expect(resolveEscAction({})).toBe('none');
    expect(resolveEscAction({ sending: false, inputFocused: true })).toBe('none');
  });
});
