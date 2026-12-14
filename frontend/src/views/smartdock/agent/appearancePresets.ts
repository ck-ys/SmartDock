/**
 * 色板三预设（平台转向 Q4；2026-12-14 修订后从旧后台「外观」抽屉搬进智能体设置页）。
 *
 * 预设 = 色板 × 明暗 的组合：点一张卡同时定两样；v1 只开三个，冷灰暗令牌齐全但不上预设。
 * 色板只作用于智能体工作台——旧企业后台、登录页等其它页面保持升级前的原样（见 utils/theme.ts 的 paletteAttrFor）。
 * 这里只放数据与纯映射，设置页负责摆。
 */
import type { AppPalette } from '@/utils/theme';

export type PalettePreset = 'warm-light' | 'warm-dark' | 'cool-light';

export interface PresetOption {
  value: PalettePreset;
  label: string;
  desc: string;
  /** 缩略图三个色槽：侧栏 / 画布 / 强调色。只做展示，不参与渲染 */
  preview: { shell: string; bg: string; accent: string };
}

/** 顺序即卡片顺序；缩略图色值抄 theme-palettes.scss（暖纸两组）与 theme-framed.scss :root（冷灰亮） */
export const PRESET_OPTIONS: readonly PresetOption[] = [
  {
    value: 'warm-light',
    label: '暖纸亮',
    desc: '默认；纸底墨字',
    preview: { shell: '#faf9f5', bg: '#f5f4ed', accent: '#b5552f' }
  },
  {
    value: 'warm-dark',
    label: '暖纸暗',
    desc: '夜间长看',
    preview: { shell: '#1c1c1a', bg: '#141413', accent: '#d97757' }
  },
  {
    value: 'cool-light',
    label: '冷灰亮',
    desc: '接近升级前的观感',
    preview: { shell: '#1e2a38', bg: '#fafafa', accent: '#2f6feb' }
  }
];

/** 当前命中哪个预设；色板 × 明暗手动组合出来的「冷灰暗」不在三预设里，返回空串（不标「当前」） */
export function presetOf(palette: AppPalette, dark: boolean): PalettePreset | '' {
  if (palette === 'warm') return dark ? 'warm-dark' : 'warm-light';
  return dark ? '' : 'cool-light';
}

export function presetToPalette(preset: PalettePreset): AppPalette {
  return preset.startsWith('warm') ? 'warm' : 'cool';
}

export function presetIsDark(preset: PalettePreset): boolean {
  return preset.endsWith('dark');
}
