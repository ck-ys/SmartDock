import { defineStore } from 'pinia';
import defaultSettings from '@/settings';
import { useDynamicTitle } from '@/utils/dynamicTitle';
import { useStorage } from '@vueuse/core';
import { ref } from 'vue';
import { NavTypeEnum } from '@/enums/NavTypeEnum';
import { SideThemeEnum } from '@/enums/SideThemeEnum';
import { applyThemeMode, applySkin, applyPalette, DARK_STORAGE_KEY, DEFAULT_ACCENT, PALETTE_STORAGE_KEY, readStoredPalette, readStoredSkin, SKIN_STORAGE_KEY, type AppPalette, type AppSkin } from '@/utils/theme';

/**
 * 服务端色板偏好的口径（平台转向 Q4）：用户选择 → 单位默认 → 包默认暖纸。
 * 空 / 认不出的用户选择算「没选过」，此时 followsTenant = true（设置页的「跟随单位默认」据此标当前）。
 */
export function resolvePalettePreference(
  userPalette?: string | null,
  tenantDefault?: string | null
): { palette: AppPalette; tenantPalette: AppPalette; followsTenant: boolean } {
  const pick = (value?: string | null): AppPalette | null => (value === 'warm' || value === 'cool' ? value : null);
  const tenantPalette = pick(tenantDefault) ?? 'warm';
  const user = pick(userPalette);
  return { palette: user ?? tenantPalette, tenantPalette, followsTenant: user === null };
}

export const useSettingsStore = defineStore('setting', () => {
  const storageSetting = useStorage<LayoutSetting>('layout-setting', {
    tagsView: defaultSettings.tagsView,
    tagsIcon: defaultSettings.tagsIcon,
    fixedHeader: defaultSettings.fixedHeader,
    sidebarLogo: defaultSettings.sidebarLogo,
    dynamicTitle: defaultSettings.dynamicTitle,
    sideTheme: defaultSettings.sideTheme,
    theme: defaultSettings.theme,
    accent: defaultSettings.accent,
    navType: defaultSettings.navType,
    radiusBase: defaultSettings.radiusBase
  });
  const title = ref<string>(defaultSettings.title);
  const theme = ref<string>(defaultSettings.theme);
  const sideTheme = ref<string>(defaultSettings.sideTheme);
  const showSettings = ref<boolean>(defaultSettings.showSettings);
  const tagsView = ref<boolean>(storageSetting.value.tagsView);
  const tagsIcon = ref<boolean>(storageSetting.value.tagsIcon);
  const fixedHeader = ref<boolean>(storageSetting.value.fixedHeader);
  const sidebarLogo = ref<boolean>(storageSetting.value.sidebarLogo);
  const dynamicTitle = ref<boolean>(storageSetting.value.dynamicTitle);
  const animationEnable = ref<boolean>(defaultSettings.animationEnable);
  const accent = ref<string>(storageSetting.value.accent || defaultSettings.accent || DEFAULT_ACCENT);
  // 单一状态源：html.dark 与 localStorage 都由 applyThemeMode 同步，避免 useDark 与 store 各写一份
  const dark = ref<boolean>(readInitialDark());
  // 皮肤（U-24 双主题）：html[data-skin] 与 localStorage 都由 setSkin 同步；boot 时 main.ts 已先行应用过
  const skin = ref<AppSkin>(readStoredSkin());
  // 色板（平台转向 Q4）：localStorage 由 setPalette 写入（跟随单位默认时清掉）；html[data-palette] 只在智能体工作台里写，
  // 由 utils/theme.ts 的 applyPalette 按当前路由判断；boot 时 main.ts 先按地址同步一次
  const palette = ref<AppPalette>(readStoredPalette());
  /** 单位默认色板（登录时由服务端下发；「跟随单位默认」用它回填本机） */
  const tenantPalette = ref<AppPalette>('warm');
  /** 当前色板是不是「跟随单位默认」（false = 用户显式选过预设） */
  const paletteFollowsTenant = ref<boolean>(true);
  const navType = ref<NavTypeEnum>(storageSetting.value.navType || NavTypeEnum.LEFT);
  const radiusBase = ref<number>(storageSetting.value.radiusBase ?? defaultSettings.radiusBase);

  function readInitialDark(): boolean {
    try {
      return localStorage.getItem(DARK_STORAGE_KEY) === 'dark';
    } catch {
      return false;
    }
  }

  const setTitle = (value: string) => {
    title.value = value;
    useDynamicTitle();
  };

  /** 切换明暗（唯一入口：导航栏按钮、外观抽屉、启动时都走这里）；皮肤与之正交，互不清对方状态 */
  const setDark = (value: boolean) => {
    dark.value = value;
    sideTheme.value = value ? SideThemeEnum.DARK : SideThemeEnum.LIGHT;
    applyThemeMode(value);
  };

  /** 切换皮肤（唯一入口：外观抽屉两卡选择器）；令牌全在 theme-framed.scss，写 data-skin 即全站换色 */
  const setSkin = (value: AppSkin) => {
    skin.value = value;
    applySkin(value);
    try {
      localStorage.setItem(SKIN_STORAGE_KEY, value);
    } catch {
      // 隐私模式下 localStorage 可能不可写，不阻断换肤
    }
  };

  /** 兼容保留：双主题后强调色由皮肤令牌固定（acc 逐值来自 themes.mjs），不再写内联覆盖 */
  const setAccent = (value: string) => {
    accent.value = value || DEFAULT_ACCENT;
  };

  /**
   * 切换色板（底层写入：预设卡、服务端偏好、跟随默认都走它）。
   * 令牌在 theme-palettes.scss；只作用于智能体工作台——人在别的页面时这里只记偏好、不往页面上写（见 utils/theme.ts）。
   */
  const setPalette = (value: AppPalette) => {
    palette.value = value;
    applyPalette(value);
    try {
      localStorage.setItem(PALETTE_STORAGE_KEY, value);
    } catch {
      // 隐私模式下 localStorage 可能不可写，不阻断换色板
    }
  };

  /** 清掉本机缓存的色板偏好：下次冷启动按包默认画，登录后仍由服务端偏好覆盖 */
  const clearStoredPalette = () => {
    try {
      localStorage.removeItem(PALETTE_STORAGE_KEY);
    } catch {
      // 隐私模式下 localStorage 可能不可写，不阻断
    }
  };

  /** 显式选预设（设置页三张卡）：从此不再跟随单位默认 */
  const setPaletteChoice = (value: AppPalette) => {
    paletteFollowsTenant.value = false;
    setPalette(value);
  };

  /**
   * 跟随单位默认：本地回到单位默认并清掉本机缓存。
   * 服务端清空个人选择由调用方发 updateThemePalette('')（后端把空串归一成 null）。
   */
  const followTenantPalette = () => {
    paletteFollowsTenant.value = true;
    setPalette(tenantPalette.value);
    clearStoredPalette();
  };

  /**
   * 登录后按服务端偏好定色板（平台转向 Q4）：用户选择 → 租户默认 → 包默认暖纸。
   * 只在服务端确实下发了字段时调用；认不出的值当没配。
   */
  const applyServerPalette = (userPalette?: string | null, tenantDefault?: string | null) => {
    const resolved = resolvePalettePreference(userPalette, tenantDefault);
    tenantPalette.value = resolved.tenantPalette;
    paletteFollowsTenant.value = resolved.followsTenant;
    setPalette(resolved.palette);
    if (resolved.followsTenant) {
      // 跟随单位默认：本机不缓存一份「看起来选过」的色板
      clearStoredPalette();
    }
  };

  return {
    title,
    theme,
    sideTheme,
    showSettings,
    tagsView,
    tagsIcon,
    fixedHeader,
    sidebarLogo,
    dynamicTitle,
    animationEnable,
    dark,
    accent,
    skin,
    palette,
    tenantPalette,
    paletteFollowsTenant,
    navType,
    radiusBase,
    setTitle,
    setDark,
    setSkin,
    setPalette,
    setPaletteChoice,
    followTenantPalette,
    applyServerPalette,
    setAccent
  };
});
