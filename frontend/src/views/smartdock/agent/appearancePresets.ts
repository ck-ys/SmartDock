/**
 * 智能体工作台外观主题 5 套（2026-12-26 超级计划 C3）。
 *
 * 原版 · 浅色 / 原版 · 深色 / 方案一 · 原版优化 / 方案二 · 纸墨暖白 / 方案三 · 冷白极简。
 * 只作用于智能体工作台（/agent 及其子路由）；只存本机浏览器，不写入账号。
 * 这里只放选项数据与文案，设置页负责摆。
 */
import type { WorkbenchTheme } from '@/utils/theme';

export interface WorkbenchThemeOption {
  value: WorkbenchTheme;
  label: string;
  /** 无障碍 / 测试用说明，不强制渲染成可见正文 */
  desc: string;
  /** 缩略色槽：外框 / 画布 / 卡片。只做展示，不参与渲染 */
  preview: { shell: string; bg: string; card: string };
}

/** 顺序即主题卡顺序；色值抄各套主题主视觉（超级计划 C3） */
export const WORKBENCH_THEME_OPTIONS: readonly WorkbenchThemeOption[] = [
  {
    value: 'orig-light',
    label: '原版 · 浅色',
    desc: '改版前的冷灰白浅色，工作台默认外观',
    preview: { shell: '#ececee', bg: '#f8f8f8', card: '#ffffff' }
  },
  {
    value: 'orig-dark',
    label: '原版 · 深色',
    desc: '改版前的冷灰白深色',
    preview: { shell: '#2b2b2b', bg: '#161616', card: '#2b2b2b' }
  },
  {
    value: 'scheme-1',
    label: '方案一 · 原版优化',
    desc: '冷灰底配柔和分类色，保留原版版面',
    preview: { shell: '#edf0f6', bg: '#f3f5f9', card: '#ffffff' }
  },
  {
    value: 'scheme-2',
    label: '方案二 · 纸墨暖白',
    desc: '暖纸底配墨色字，紧凑居中版式',
    preview: { shell: '#efebe4', bg: '#f6f4ef', card: '#ffffff' }
  },
  {
    value: 'scheme-3',
    label: '方案三 · 冷白极简',
    desc: '纯白细线，卡片并排、专家列表呈现',
    preview: { shell: '#fbfbfb', bg: '#ffffff', card: '#ffffff' }
  }
];

export function workbenchThemeOptionOf(theme: WorkbenchTheme): WorkbenchThemeOption {
  return WORKBENCH_THEME_OPTIONS.find((o) => o.value === theme) ?? WORKBENCH_THEME_OPTIONS[0];
}
