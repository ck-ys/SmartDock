/**
 * 工作台外观主题三选一（2026-12-15 ZCode 配色拍板 Q3-1）。
 *
 * 工作台固定 ZCode 中性令牌，不再提供暖纸 / 冷灰色板卡；外观只保留「跟随系统 / 浅色 / 深色」。
 * 这里只放选项数据与文案，设置页负责摆。
 */
import type { ThemeMode } from '@/utils/theme';

export interface ThemeModeOption {
  value: ThemeMode;
  label: string;
  desc: string;
  /** 缩略色槽：外框 / 画布 / 卡片。只做展示，不参与渲染 */
  preview: { shell: string; bg: string; card: string };
}

/** 顺序即按钮顺序；色值抄 ZCode 亮 / 暗令牌（system 用亮色示意） */
export const THEME_MODE_OPTIONS: readonly ThemeModeOption[] = [
  {
    value: 'system',
    label: '跟随系统',
    desc: '跟随系统外观自动切换浅色 / 深色',
    preview: { shell: '#efebe4', bg: '#f6f4ef', card: '#ffffff' }
  },
  {
    value: 'light',
    label: '浅色',
    desc: '浅色：外框 #efebe4 / 画布 #f6f4ef / 卡片 #ffffff',
    preview: { shell: '#efebe4', bg: '#f6f4ef', card: '#ffffff' }
  },
  {
    value: 'dark',
    label: '深色',
    desc: '深色：外框 #171614 / 画布 #111110 / 卡片 #1c1b19',
    preview: { shell: '#171614', bg: '#111110', card: '#1c1b19' }
  }
];

export function themeModeOptionOf(mode: ThemeMode): ThemeModeOption {
  return THEME_MODE_OPTIONS.find((o) => o.value === mode) ?? THEME_MODE_OPTIONS[1];
}
