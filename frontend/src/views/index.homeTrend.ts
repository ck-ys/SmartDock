/**
 * Q7 方案 1：首页近 7 天趋势图几何（只改单列）。
 * 单列：按容器实测宽度重排坐标，限制桌面图高 192–224、手机约 160，避免整张 SVG 等比放大。
 * 双列（管理员带「引擎与任务」右栏）：保持基线 560×170 / 322×170 等比画布与旧留白，不随容器重排。
 * 纯函数：不读写 DOM / 全局状态，便于单测。
 */
export interface HomeTrendRow {
  statDate?: string;
  events?: number | string;
}

export interface HomeTrendTick {
  v: number;
  y: number;
}

export interface HomeTrendLabel {
  x: number;
  text: string;
  anchor: 'start' | 'middle' | 'end';
}

export interface HomeTrendChart {
  has: boolean;
  w: number;
  h: number;
  padL: number;
  padR: number;
  pts: string;
  ticks: HomeTrendTick[];
  labels: HomeTrendLabel[];
  endX: number;
  endY: number;
  last: number;
}

export const HOME_TREND_MOBILE_MAX_WIDTH = 768;
export const HOME_TREND_MOBILE_HEIGHT = 160;
export const HOME_TREND_DESKTOP_MIN = 192;
export const HOME_TREND_DESKTOP_MAX = 224;
/** 视口 ≤1100px 时样式把第一块 .ov-grid 折成单列（@media max-width: 1100px）；双列只在更宽的视口成立 */
export const HOME_TREND_SINGLE_COLUMN_MAX_WIDTH = 1100;

/** 桌面图高随容器宽度在 192–224 之间变化；手机固定约 160 */
export function homeTrendHeight(mobile: boolean, width: number): number {
  if (mobile) return HOME_TREND_MOBILE_HEIGHT;
  const scaled = Math.round(width * 0.16);
  return Math.min(HOME_TREND_DESKTOP_MAX, Math.max(HOME_TREND_DESKTOP_MIN, scaled));
}

export interface HomeTrendOptions {
  /** 单列时按容器实测宽度重排；双列忽略（沿用基线固定画布） */
  width: number;
  mobile: boolean;
  /** 默认 true（单列 Q7）；false = 双列基线等比画布（560/322 × 170、7.2 字宽留白） */
  responsive?: boolean;
}

export function buildHomeTrendChart(rows: readonly HomeTrendRow[], opts: HomeTrendOptions): HomeTrendChart {
  const vals = rows.map((r) => Number(r.events) || 0);
  const responsive = opts.responsive !== false;
  const w = responsive ? Math.max(200, Math.round(opts.width)) : opts.mobile ? 322 : 560;
  const h = responsive ? homeTrendHeight(opts.mobile, w) : 170;
  const padT = 16;
  const padB = responsive && !opts.mobile ? 26 : 24;
  const maxRaw = Math.max(1, ...vals);
  const step = maxRaw <= 10 ? 2 : maxRaw <= 50 ? 10 : maxRaw <= 200 ? 50 : 100;
  const max = Math.ceil(maxRaw / step) * step;
  /* 单列两侧留白按字数并在字体放大（约 16px）时仍保留余量；避免纵轴刻度或末值被裁切。
   * 双列沿用基线 7.2 单位/位与旧上下限，几何与字号缩放保持原样 */
  const charW = responsive ? 8.6 : 7.2;
  const tickChars = Math.max(...[0, max / 2, max].map((v) => String(Number(v.toFixed(2))).length));
  const padL = responsive ? Math.max(36, Math.ceil(tickChars * charW) + 12) : Math.max(34, Math.ceil(tickChars * charW) + 10);
  const last = vals.length ? vals[vals.length - 1] : 0;
  const endChars = String(last).length;
  const padR = responsive ? Math.max(56, Math.ceil(endChars * charW) + 14) : Math.max(52, Math.ceil(endChars * charW) + 14);
  const denom = Math.max(1, vals.length - 1);
  const x = (i: number) => padL + (i * (w - padL - padR)) / denom;
  const y = (v: number) => padT + (1 - v / max) * (h - padT - padB);
  const labelIdx = vals.length > 4 ? (responsive && w - padL - padR < 200 ? [0, 3, 6] : [0, 2, 4, 6]) : vals.map((_, i) => i);
  const lastIdx = responsive ? Math.max(0, vals.length - 1) : vals.length - 1;
  return {
    // 全 0 不画线：一条贴着底轴的平线看着像「有数据但没量」，其实是没数据
    has: vals.some((v) => v > 0),
    w,
    h,
    padL,
    padR,
    pts: vals.map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`).join(' '),
    ticks: [0, max / 2, max].map((v) => ({ v: Number(v.toFixed(2)), y: Number(y(v).toFixed(1)) })),
    labels: labelIdx
      .filter((i) => i < rows.length)
      .map((i) => ({
        x: Number(x(i).toFixed(1)),
        text: (rows[i]?.statDate || '').slice(5),
        anchor: i === 0 ? 'start' : i === rows.length - 1 ? 'end' : 'middle'
      })),
    endX: Number(x(lastIdx).toFixed(1)),
    endY: Number(y(responsive ? last : vals[vals.length - 1]).toFixed(1)),
    last
  };
}
