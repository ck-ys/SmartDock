import { describe, expect, it } from 'vitest';
import type { AssistantConversation } from '@/api/smartdock/assistant';
import {
  buildWorkspaceCommands,
  filterPaletteCommands,
  filterPaletteConversations,
  isPaletteShortcut,
  paletteShortcutLabel,
  type WorkspaceCommandInput
} from './agentPalette';

const input = (over: Partial<WorkspaceCommandInput> = {}): WorkspaceCommandInput => ({
  permissions: ['*:*:*'],
  roles: ['superadmin'],
  userId: '1',
  isOwner: false,
  mode: 'org',
  marketReady: true,
  ...over
});

const conv = (over: Partial<AssistantConversation> & { id: number | string }): AssistantConversation => ({
  id: over.id,
  threadId: `t-${over.id}`,
  title: `会话 ${over.id}`,
  lastMessageTime: '2026-12-21 10:00:00',
  status: 'ACTIVE',
  ...over
});

describe('Q7 Cmd/Ctrl+K 快捷键判定（纯函数）', () => {
  it('Ctrl+K / Cmd+K 命中；大小写都认；不依赖目标是不是输入框', () => {
    expect(isPaletteShortcut({ ctrlKey: true, key: 'k' })).toBe(true);
    expect(isPaletteShortcut({ metaKey: true, key: 'K' })).toBe(true);
    expect(isPaletteShortcut({ ctrlKey: true, key: 'K', shiftKey: false })).toBe(true);
  });

  it('不带修饰键 / 带 Alt / 带 Shift / 其它键都不命中', () => {
    expect(isPaletteShortcut({ key: 'k' })).toBe(false);
    expect(isPaletteShortcut({ ctrlKey: true, altKey: true, key: 'k' })).toBe(false);
    expect(isPaletteShortcut({ ctrlKey: true, shiftKey: true, key: 'k' })).toBe(false);
    expect(isPaletteShortcut({ ctrlKey: true, key: 'p' })).toBe(false);
    expect(isPaletteShortcut({ key: '' })).toBe(false);
  });

  it('快捷键显示文案按平台区分', () => {
    expect(paletteShortcutLabel(true)).toBe('⌘ K');
    expect(paletteShortcutLabel(false)).toBe('Ctrl K');
  });
});

describe('Q7 命令清单与权限过滤（纯函数）', () => {
  it('超管：五项顶层命令 + 设置全部分节跳转，路径落到 /agent/settings?s=', () => {
    const cmds = buildWorkspaceCommands(input());
    const keys = cmds.map((c) => c.key);
    for (const key of ['new-task', 'open-settings', 'automation', 'caps', 'market']) {
      expect(keys).toContain(key);
    }
    const byKey = Object.fromEntries(cmds.map((c) => [c.key, c]));
    expect(byKey['new-task'].action).toEqual({ type: 'new-task' });
    expect(byKey['open-settings'].action).toEqual({ type: 'route', to: '/agent/settings' });
    expect(byKey['automation'].action).toEqual({ type: 'route', to: '/agent/automation' });
    expect(byKey['caps'].action).toEqual({ type: 'route', to: '/agent/caps' });
    expect(byKey['market'].action).toEqual({ type: 'route', to: '/agent/market' });

    for (const section of ['general', 'appearance', 'memory', 'security', 'model', 'subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'runtime']) {
      expect(keys, section).toContain(`settings-${section}`);
    }
    expect(byKey['settings-general'].action).toEqual({ type: 'route', to: '/agent/settings' });
    expect(byKey['settings-appearance'].action).toEqual({ type: 'route', to: '/agent/settings?s=appearance' });
    expect(byKey['settings-model'].action).toEqual({ type: 'route', to: '/agent/settings?s=model' });
    expect(byKey['settings-runtime'].action).toEqual({ type: 'route', to: '/agent/settings?s=runtime' });
    expect(byKey['settings-appearance'].label).toBe('设置 · 外观');
  });

  it('无自动化 / 能力中心权限：这两项不出现，设置分节跳转仍可见（只读可见）', () => {
    const keys = buildWorkspaceCommands(input({ permissions: ['agentws:workspace:use'], roles: ['member'] })).map((c) => c.key);
    expect(keys).toContain('new-task');
    expect(keys).toContain('open-settings');
    expect(keys).toContain('market');
    expect(keys).toContain('settings-skills');
    expect(keys).not.toContain('automation');
    expect(keys).not.toContain('caps');
  });

  it('有对应权限才出现自动化 / 能力中心；演示账号（marketReady=false）不出现扩展市场', () => {
    const keys = buildWorkspaceCommands(
      input({
        permissions: ['smartdock:assistant:automation', 'smartdock:assistant:caps'],
        roles: ['member'],
        marketReady: false
      })
    ).map((c) => c.key);
    expect(keys).toContain('automation');
    expect(keys).toContain('caps');
    expect(keys).not.toContain('market');

    const superHiddenMarket = buildWorkspaceCommands(input({ marketReady: false })).map((c) => c.key);
    expect(superHiddenMarket).not.toContain('market');
  });
});

describe('Q7 命令 / 会话过滤（纯函数）', () => {
  const cmds = buildWorkspaceCommands(input());

  it('空关键词返回全部命令；关键词按标题 / 提示 / 名称匹配，大小写不敏感', () => {
    expect(filterPaletteCommands(cmds, '   ')).toHaveLength(cmds.length);
    const keys = (kw: string) => filterPaletteCommands(cmds, kw).map((c) => c.key);
    expect(keys('自动化')).toContain('automation');
    expect(keys('技能')).toContain('caps');
    expect(keys('技能')).toContain('settings-skills');
    expect(keys('设置')).toContain('open-settings');
    expect(keys('设置 · 外观')).toContain('settings-appearance');
    expect(keys('mcp')).toContain('caps');
    expect(keys('mcp')).toContain('settings-mcp');
    expect(keys('zzz-not-found')).toEqual([]);
  });

  it('会话按标题过滤（同时认兜底显示名），空关键词返回原列表', () => {
    const rows = [
      conv({ id: 1, title: '请用一句话回答：2+2 等于几' }),
      conv({ id: 2, title: '测试' }),
      conv({ id: 3, title: null, lastMessageTime: '2026-12-12 10:00:00' })
    ];
    expect(filterPaletteConversations(rows, '').map((r) => r.id)).toEqual([1, 2, 3]);
    expect(filterPaletteConversations(rows, '2+2').map((r) => r.id)).toEqual([1]);
    expect(filterPaletteConversations(rows, '测试').map((r) => r.id)).toEqual([2]);
    expect(filterPaletteConversations(rows, '未命名会话').map((r) => r.id)).toEqual([3]);
    expect(filterPaletteConversations(rows, '不存在')).toEqual([]);
  });
});
