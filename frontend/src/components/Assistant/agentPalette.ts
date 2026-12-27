/**
 * 工作台命令面板（Q7，2026-12-27）纯逻辑：
 * - Cmd/Ctrl+K 判定；
 * - 命令清单按当前账号权限生成（新任务 / 打开设置 / 自动化 / 能力中心 / 扩展市场 + 设置各分节）；
 * - 命令与会话标题过滤。
 * 面板组件（AgentCommandPalette.vue）只负责取数、渲染与跳转。
 */
import type { AssistantConversation } from '@/api/smartdock/assistant';
import { canSeeCaps } from '@/views/smartdock/agent/agentNav';
import { buildSettingsNavGroups, settingsSectionQuery } from '@/views/smartdock/agent/settingsNavGroups';
import { resolveRuntimeAccess, type SettingsActorInput, type SettingsSectionKey } from '@/views/smartdock/agent/settingsScope';
import { displayTitle } from '@/utils/assistantTitle';

export interface PaletteShortcutEvent {
  ctrlKey?: boolean;
  metaKey?: boolean;
  altKey?: boolean;
  shiftKey?: boolean;
  key: string;
}

/** Cmd/Ctrl+K 打开命令面板；Alt / Shift 组合不抢（不碰浏览器 DevTools 等快捷键） */
export function isPaletteShortcut(e: PaletteShortcutEvent): boolean {
  return !!(e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && String(e.key || '').toLowerCase() === 'k';
}

export function paletteShortcutLabel(isMac: boolean): string {
  return isMac ? '⌘ K' : 'Ctrl K';
}

export type PaletteCommandAction = { type: 'new-task' } | { type: 'route'; to: string };

export interface PaletteCommand {
  key: string;
  label: string;
  hint: string;
  /** IconSpan 字典里的名字 */
  icon: string;
  action: PaletteCommandAction;
  haystack: string;
}

export interface WorkspaceCommandInput extends SettingsActorInput {
  /** 扩展市场可见（演示账号关闭，与 AgentSideNav 同口径） */
  marketReady: boolean;
}

function settingsSectionPath(section: SettingsSectionKey): string {
  const qs = new URLSearchParams(settingsSectionQuery(section)).toString();
  return qs ? `/agent/settings?${qs}` : '/agent/settings';
}

/** 当前账号看得到的命令：没权限的入口不出现 */
export function buildWorkspaceCommands(input: WorkspaceCommandInput): PaletteCommand[] {
  const perms = input.permissions ?? [];
  const can = (p: string) => perms.includes('*:*:*') || perms.includes(p);
  const cmds: PaletteCommand[] = [];
  const push = (key: string, label: string, hint: string, icon: string, action: PaletteCommandAction) => {
    cmds.push({ key, label, hint, icon, action, haystack: `${label} ${hint} ${key}`.toLowerCase() });
  };

  push('new-task', '新任务', '新建一个会话', 'message-circle-plus', { type: 'new-task' });
  push('open-settings', '打开设置', '设置', 'settings', { type: 'route', to: '/agent/settings' });
  if (can('smartdock:assistant:automation')) {
    push('automation', '自动化', '定时任务', 'timer', { type: 'route', to: '/agent/automation' });
  }
  if (canSeeCaps(perms)) {
    push('caps', '能力中心', '技能 · 工具 · MCP', 'sparkles', { type: 'route', to: '/agent/caps' });
  }
  if (input.marketReady) {
    push('market', '扩展市场', '安装扩展', 'package', { type: 'route', to: '/agent/market' });
  }

  const runtimeAccess = resolveRuntimeAccess(input);
  const groups = buildSettingsNavGroups({ ...input, permissions: perms, runtimeAccess });
  for (const g of groups) {
    for (const it of g.items) {
      if (!it.section || it.to) {
        continue;
      }
      push(
        `settings-${it.section}`,
        `设置 · ${it.label}`,
        `设置 · ${g.label}`,
        it.icon,
        { type: 'route', to: settingsSectionPath(it.section) }
      );
    }
  }
  return cmds;
}

export function filterPaletteCommands(commands: readonly PaletteCommand[], keyword: string): PaletteCommand[] {
  const q = keyword.trim().toLowerCase();
  if (!q) {
    return commands.slice();
  }
  return commands.filter((c) => c.haystack.includes(q) || c.label.toLowerCase().includes(q));
}

/** 会话按标题过滤（同时认兜底显示名，与侧栏搜索同口径） */
export function filterPaletteConversations(
  rows: readonly AssistantConversation[],
  keyword: string
): AssistantConversation[] {
  const q = keyword.trim().toLowerCase();
  if (!q) {
    return rows.slice();
  }
  return rows.filter((c) => `${c.title ?? ''} ${displayTitle(c)}`.toLowerCase().includes(q));
}
