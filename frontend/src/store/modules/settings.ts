import { defineStore } from 'pinia';
import defaultSettings from '@/settings';
import { useDynamicTitle } from '@/utils/dynamicTitle';
import { useStorage } from '@vueuse/core';
import { ref } from 'vue';
import { NavTypeEnum } from '@/enums/NavTypeEnum';
import { SideThemeEnum } from '@/enums/SideThemeEnum';
import {
  applyThemeMode,
  applySkin,
  applyPalette,
  DARK_STORAGE_KEY,
  DEFAULT_ACCENT,
  PALETTE_STORAGE_KEY,
  readStoredPalette,
  readStoredSkin,
  readStoredThemeMode,
  resolveDarkForMode,
  SKIN_STORAGE_KEY,
  THEME_MODE_STORAGE_KEY,
  watchSystemTheme,
  type AppPalette,
  type AppSkin,
  type ThemeMode
} from '@/utils/theme';

/**
 * 服务端色板偏好的口径（2026-12-15 ZCode 配色拍板 Q3-1）：
 * 工作台固定 ZCode，不再区分暖纸 / 冷灰；后端旧 warm / cool 值统一归一化成 ZCode，字段保留兼容。
 * followsTenant 仅为兼容旧调用保留：用户没显式填过值时算跟随。
 */
export function resolvePalettePreference(
  userPalette?: string | null,
  _tenantDefault?: string | null
): { palette: AppPalette; tenantPalette: AppPalette; followsTenant: boolean } {
  return { palette: 'zcode', tenantPalette: 'zcode', followsTenant: !userPalette };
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
  // 外观三选一（跟随系统 / 浅色 / 深色，默认浅色）：html.dark 与 localStorage 由 applyThemeMode 同步
  const themeMode = ref<ThemeMode>(readStoredThemeMode());
  const dark = ref<boolean>(resolveDarkForMode(themeMode.value));
  // 皮肤（U-24 双主题）：html[data-skin] 与 localStorage 都由 setSkin 同步；boot 时 main.ts 已先行应用过
  const skin = ref<AppSkin>(readStoredSkin());
  // 色板（固定 ZCode）：localStorage 由 setPalette 写入；html[data-palette] 只在智能体工作台里写，
  // 由 utils/theme.ts 的 applyPalette 按当前路由判断；boot 时 main.ts 先按地址同步一次
  const palette = ref<AppPalette>(readStoredPalette());
  /** 单位默认色板（兼容旧字段；固定 ZCode） */
  const tenantPalette = ref<AppPalette>('zcode');
  /** 兼容旧字段：固定 ZCode 后不再有实际切换意义 */
  const paletteFollowsTenant = ref<boolean>(true);
  const navType = ref<NavTypeEnum>(storageSetting.value.navType || NavTypeEnum.LEFT);
  const radiusBase = ref<number>(storageSetting.value.radiusBase ?? defaultSettings.radiusBase);

  const setTitle = (value: string) => {
    title.value = value;
    useDynamicTitle();
  };

  const persistThemeMode = (value: ThemeMode) => {
    try {
      localStorage.setItem(THEME_MODE_STORAGE_KEY, value);
    } catch {
      // 隐私模式下 localStorage 可能不可写，不阻断换主题
    }
  };

  /** 外观三选一（设置页唯一入口）：跟随系统时监听系统明暗变化 */
  const setThemeMode = (value: ThemeMode) => {
    themeMode.value = value;
    persistThemeMode(value);
    const resolved = resolveDarkForMode(value);
    dark.value = resolved;
    sideTheme.value = resolved ? SideThemeEnum.DARK : SideThemeEnum.LIGHT;
    applyThemeMode(resolved);
  };

  /** 切换明暗（兼容旧入口：导航栏按钮、旧外观抽屉）；会同时把偏好记为浅色 / 深色 */
  const setDark = (value: boolean) => {
    setThemeMode(value ? 'dark' : 'light');
  };

  const syncThemeFromStorage = () => {
    const next = readStoredThemeMode();
    const resolved = resolveDarkForMode(next);
    if (next === themeMode.value && resolved === dark.value) return;
    themeMode.value = next;
    dark.value = resolved;
    sideTheme.value = resolved ? SideThemeEnum.DARK : SideThemeEnum.LIGHT;
    applyThemeMode(resolved);
  };

  if (typeof window !== 'undefined') {
    watchSystemTheme((isDark) => {
      if (themeMode.value !== 'system') return;
      dark.value = isDark;
      sideTheme.value = isDark ? SideThemeEnum.DARK : SideThemeEnum.LIGHT;
      applyThemeMode(isDark);
    });
    // 多标签页同步：另一标签改了 app-theme-mode / 旧 useDarkKey，这里跟着切，避免旧标签写回覆盖
    window.addEventListener('storage', (e) => {
      if (e.key === THEME_MODE_STORAGE_KEY || e.key === DARK_STORAGE_KEY) syncThemeFromStorage();
    });
  }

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
   * 切换色板（底层写入；固定 ZCode，旧值一律归一化）。
   * 令牌在 theme-palettes.scss；只作用于智能体工作台——人在别的页面时这里只记偏好、不往页面上写（见 utils/theme.ts）。
   */
  const setPalette = (value: AppPalette = 'zcode') => {
    palette.value = 'zcode';
    applyPalette(value);
    try {
      localStorage.setItem(PALETTE_STORAGE_KEY, 'zcode');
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

  /** 显式选预设（兼容旧入口；固定 ZCode 后无实际切换） */
  const setPaletteChoice = (value: AppPalette) => {
    paletteFollowsTenant.value = false;
    setPalette(value);
  };

  /** 跟随单位默认（兼容旧入口；固定 ZCode） */
  const followTenantPalette = () => {
    paletteFollowsTenant.value = true;
    setPalette('zcode');
    clearStoredPalette();
  };

  /**
   * 登录后按服务端偏好定色板：无论服务端下发 warm / cool / 空，一律按 ZCode 渲染。
   * 只在服务端确实下发了字段时调用；认不出的值当没配。
   */
  const applyServerPalette = (userPalette?: string | null, tenantDefault?: string | null) => {
    const resolved = resolvePalettePreference(userPalette, tenantDefault);
    tenantPalette.value = resolved.tenantPalette;
    paletteFollowsTenant.value = resolved.followsTenant;
    setPalette(resolved.palette);
    if (resolved.followsTenant) {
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
    themeMode,
    dark,
    accent,
    skin,
    palette,
    tenantPalette,
    paletteFollowsTenant,
    navType,
    radiusBase,
    setTitle,
    setThemeMode,
    setDark,
    setSkin,
    setPalette,
    setPaletteChoice,
    followTenantPalette,
    applyServerPalette,
    setAccent
  };
});
