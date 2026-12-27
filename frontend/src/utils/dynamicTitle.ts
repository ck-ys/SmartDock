import defaultSettings from '@/settings';
import { useSettingsStore } from '@/store/modules/settings';

/**
 * 标签页标题（工单5 N-07）：格式固定为 `<页面标题> - SmartDock`，从 route.meta.title / 菜单名取；
 * 取不到页面名（空串 / null）或与站点名相同时回退站点名本身。
 */
export function formatPageTitle(pageTitle: string | null | undefined, appTitle: string): string {
  const page = String(pageTitle ?? '').trim();
  const app = String(appTitle ?? '').trim() || 'SmartDock';
  if (!page || page === app) return app;
  return `${page} - ${app}`;
}

function resolveAppTitle(): string {
  const configured = String(import.meta.env.VITE_APP_TITLE || defaultSettings.title || '').trim();
  return configured || 'SmartDock';
}

/**
 * 动态修改标题（工单5 N-07）：旧实现受设置项 dynamicTitle 控制，默认 false 且本地缓存写死了 false，
 * 结果所有页面都只显示 SmartDock。现在固定跟随页面标题；没有 document（单测 node 环境）时直接返回。
 * 调用方可显式传当前页面标题；不传时读 settingsStore.title（beforeEach setTitle 同步过）。
 */
export const useDynamicTitle = (pageTitle?: string | null) => {
  if (typeof document === 'undefined') return;
  const settingsStore = useSettingsStore();
  const page = pageTitle !== undefined ? pageTitle : (settingsStore.title as string | undefined);
  document.title = formatPageTitle(page, resolveAppTitle());
};
