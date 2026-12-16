// 处理主题样式（U-24 双主题版）
//
// 皮肤与主色全部由 theme-framed.scss 的 4 套令牌（data-skin × html.dark）声明，
// 本文件不再向 :root 写内联主色/强调色——内联值会压过样式表里的皮肤令牌，
// 旧实现（handleThemeStyle 算色阶 + 浅色写内联 acc）已随双主题批退役。
// 残留的色阶计算函数保留：页面里还有按品牌色算 hover 档的调用方。
import { isAgentPath } from '@/utils/workspaceNav';

export const DEFAULT_ACCENT = '#2f6feb';
export const DARK_STORAGE_KEY = 'useDarkKey';
export const SKIN_STORAGE_KEY = 'app-skin';
export const PALETTE_STORAGE_KEY = 'app-palette';
export const THEME_MODE_STORAGE_KEY = 'app-theme-mode';
export type AppSkin = 't1' | 't7';
/**
 * 色板轴（2026-12-15 ZCode 配色拍板 Q3-1）：工作台固定 ZCode 中性令牌，不再提供暖纸 / 冷灰切换。
 * 类型保留单一值 'zcode'；后端旧 warm / cool 值统一归一化成它。
 * 只作用于智能体工作台（/agent 及其子路由）；其它页面不挂 data-palette，见 paletteAttrFor。
 */
export type AppPalette = 'zcode';
/** 工作台外观主题三选一：跟随系统 / 浅色 / 深色，默认浅色（有意不照搬 ZCode 默认深色）。 */
export type ThemeMode = 'system' | 'light' | 'dark';

export const normalizeSkin = (v: unknown): AppSkin => (v === 't7' ? 't7' : 't1');

/** 读本机持久化的皮肤（t1/t7；缺失或非法一律回 t1） */
export const readStoredSkin = (): AppSkin => {
  try {
    return normalizeSkin(localStorage.getItem(SKIN_STORAGE_KEY));
  } catch {
    return 't1';
  }
};

/** 读写色板：所有历史值与非法值一律归一化为 ZCode 固定色板。 */
export const normalizePalette = (_v?: unknown): AppPalette => 'zcode';

export const readStoredPalette = (): AppPalette => {
  try {
    return normalizePalette(localStorage.getItem(PALETTE_STORAGE_KEY));
  } catch {
    return 'zcode';
  }
};

/** 读取本机主题偏好：新键优先；老用户只存过 useDarkKey 时按它迁移；都没有 = 浅色。 */
export const readStoredThemeMode = (): ThemeMode => {
  try {
    const mode = localStorage.getItem(THEME_MODE_STORAGE_KEY);
    if (mode === 'system' || mode === 'light' || mode === 'dark') return mode;
    return localStorage.getItem(DARK_STORAGE_KEY) === 'dark' ? 'dark' : 'light';
  } catch {
    return 'light';
  }
};

/** 系统当前是否偏好深色（node 环境无 window 时按浅色处理）。 */
export const systemPrefersDark = (): boolean => {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false;
  return window.matchMedia('(prefers-color-scheme: dark)').matches;
};

/** 把三选一偏好解析成实际明暗。 */
export const resolveDarkForMode = (mode: ThemeMode): boolean =>
  mode === 'dark' || (mode === 'system' && systemPrefersDark());

/** 监听系统明暗变化；返回解绑函数。 */
export const watchSystemTheme = (cb: (dark: boolean) => void): (() => void) => {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return () => {};
  const mq = window.matchMedia('(prefers-color-scheme: dark)');
  const handler = (e: MediaQueryListEvent) => cb(e.matches);
  if (typeof mq.addEventListener === 'function') {
    mq.addEventListener('change', handler);
    return () => mq.removeEventListener('change', handler);
  }
  return () => {};
};

/**
 * 色板只属于智能体工作台（平台转向 Q4 修订，2026-12-14）。
 *
 * 用户口径：配色只优化智能体工作台，其它页面（旧企业后台、登录页等）一律不动。
 * ZCode 色板令牌挂在 html[data-palette] 上——只有智能体路由才挂这个属性，其余页面不挂，
 * 样式表就回到升级前那一套原样令牌（theme-framed.scss 的 :root / html.dark）。
 * 纯函数，判据给导航同步与测试用。
 *
 * @param path 页面路径（不含查询串与哈希）
 * @param preference 用户的色板偏好
 * @returns 该往 html 上挂的属性值；null = 不挂
 */
export const paletteAttrFor = (path: string, _preference: AppPalette = 'zcode'): AppPalette | null => (isAgentPath(path) ? 'zcode' : null);

/**
 * 跨产品那一次导航的兜底时长。新页面进场钩子每次顶层换页都会来（2026-12-14 真机逐页实测：
 * 智能体 / 后台 / 登录 / 错误页共 10 次切换，过渡与钩子 9/9 触发，唯一没触发的是后台内部换页——顶层组件没换、不跨产品），
 * 所以这里只是保险：钩子迟迟不来（页面根节点不是单个元素、过渡被禁用）时过了这么久自己落地。
 * 取 2.5 秒而不是更短：淡出要等新页面的代码块加载，慢网下 460ms 都量到过，太短会让保险抢在过渡前面、把正在淡出的旧页面染色。
 */
export const ROUTE_PALETTE_FALLBACK_MS = 2500;

/** 当前页面在不在智能体工作台里：换色板时据此决定写不写属性（人在别的页面时只记偏好、不落到页面上） */
let routeOnAgent = false;
/** 跨产品那次导航压着的同步请求：等旧页面淡出、新页面进场前再落地（见 requestRoutePalette） */
let pendingRoute: { path: string; preference: AppPalette } | null = null;
let routePaletteTimer: ReturnType<typeof setTimeout> | null = null;

const writePaletteAttr = (attr: AppPalette | null) => {
  // 路由钩子每次导航都会走到这里；不起浏览器的环境（node 下拿真路由跑真守卫的用例）没有页面文档，
  // 没有根节点就没有属性可写——只记状态，不报错
  if (typeof document === 'undefined') return;
  if (attr) {
    document.documentElement.setAttribute('data-palette', attr);
  } else {
    document.documentElement.removeAttribute('data-palette');
  }
};

/** 应用色板：工作台里挂 html[data-palette='zcode']；不在工作台里不写属性。 */
export const applyPalette = (_preference: AppPalette = 'zcode') => {
  writePaletteAttr(routeOnAgent ? 'zcode' : null);
};

/** 立刻同步：首帧前（main.ts）与新页面进场前（App.vue 的 before-enter）调用——记下在不在工作台里，并按色板偏好重写属性 */
export const syncRoutePalette = (path: string, preference: AppPalette) => {
  if (routePaletteTimer) {
    clearTimeout(routePaletteTimer);
    routePaletteTimer = null;
  }
  pendingRoute = null;
  routeOnAgent = isAgentPath(path);
  writePaletteAttr(paletteAttrFor(path, preference));
};

/**
 * 导航后的同步请求（permission.ts 的 afterEach）。
 *
 * 同一个产品里换页：立刻同步（配色不会变，顺带把偏好更新到页面上）。
 * 跨产品（智能体 ↔ 旧后台 / 登录页）：先记下，等旧页面淡出、新页面进场前再由 flushRoutePalette 落地——
 * 属性挂在整站根节点上，立刻换的话，正在淡出的旧页面会先变一次色。
 * 兜底：进场钩子没来时，过了 ROUTE_PALETTE_FALLBACK_MS 自己落地，保证最终一定对。
 */
export const requestRoutePalette = (path: string, preference: AppPalette) => {
  if (isAgentPath(path) === routeOnAgent) {
    syncRoutePalette(path, preference);
    return;
  }
  if (routePaletteTimer) {
    clearTimeout(routePaletteTimer);
    routePaletteTimer = null;
  }
  const req = { path, preference };
  pendingRoute = req;
  routePaletteTimer = setTimeout(() => {
    routePaletteTimer = null;
    if (pendingRoute === req) syncRoutePalette(req.path, req.preference);
  }, ROUTE_PALETTE_FALLBACK_MS);
};

/** 新页面进场前调用（App.vue 的 before-enter）：把压着的跨产品同步落地；没有压着的就什么都不做 */
export const flushRoutePalette = (preference: AppPalette) => {
  if (!pendingRoute) return;
  syncRoutePalette(pendingRoute.path, preference);
};

/** 应用皮肤：html[data-skin]（样式表据此选 4 套令牌之一；写属性即生效，无需算色阶） */
export const applySkin = (skin: AppSkin) => {
  document.documentElement.setAttribute('data-skin', skin);
};

/** boot 早期应用皮肤：main.ts 模块求值阶段同步调用，赶在首帧前把 data-skin 挂上 html，
 *  避免刷新时先按 T1 渲染再跳 T7 的闪变 */
export const applyInitialSkin = () => {
  applySkin(readStoredSkin());
};

/**
 * 应用明暗：切换 html.dark 并持久化。
 *
 * 明暗与皮肤正交：深浅的全部色值（含 EP 主色阶梯）都在样式表按组合声明，
 * 这里只搬类名与存储，不写任何内联颜色。
 */
export const applyThemeMode = (dark: boolean) => {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  root.classList.toggle('dark', dark);
  // 清掉旧版本遗留的内联主色/强调色（若有）：它们会压过皮肤令牌
  root.style.removeProperty('--el-color-primary');
  root.style.removeProperty('--app-accent');
  for (let i = 1; i <= 9; i++) {
    root.style.removeProperty(`--el-color-primary-light-${i}`);
    root.style.removeProperty(`--el-color-primary-dark-${i}`);
  }
  try {
    localStorage.setItem(DARK_STORAGE_KEY, dark ? 'dark' : 'light');
  } catch {
    // 隐私模式下 localStorage 可能不可写，不阻断渲染
  }
};

// hex颜色转rgb颜色
export const hexToRgb = (str: string): string[] => {
  str = str.replace('#', '');
  const hexs = str.match(/../g);
  for (let i = 0; i < 3; i++) {
    if (hexs) {
      hexs[i] = String(parseInt(hexs[i], 16));
    }
  }
  return hexs ? hexs : [];
};

// rgb颜色转Hex颜色
export const rgbToHex = (r: string, g: string, b: string) => {
  const hexs = [Number(r).toString(16), Number(g).toString(16), Number(b).toString(16)];
  for (let i = 0; i < 3; i++) {
    if (hexs[i].length == 1) {
      hexs[i] = `0${hexs[i]}`;
    }
  }
  return `#${hexs.join('')}`;
};

// 变浅颜色值
export const getLightColor = (color: string, level: number): string => {
  const rgb = hexToRgb(color);
  for (let i = 0; i < 3; i++) {
    const s = (255 - Number(rgb[i])) * level + Number(rgb[i]);
    rgb[i] = String(Math.floor(s));
  }
  return rgbToHex(rgb[0], rgb[1], rgb[2]);
};

// 变深颜色值
export const getDarkColor = (color: string, level: number): string => {
  const rgb = hexToRgb(color);
  for (let i = 0; i < 3; i++) {
    rgb[i] = String(Math.floor(Number(rgb[i]) * (1 - level)));
  }
  return rgbToHex(rgb[0], rgb[1], rgb[2]);
};
