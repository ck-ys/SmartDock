/** 模型倍率展示纯函数（2026-12-17 模型倍率板 Q1-1 / Q2-1）。 */
export interface ModelRateFields {
  free?: boolean | null;
  costKnown?: boolean | null;
  finalMultiplier?: number | string | null;
  /** 正成本舍入成 0.00 时为 true：显示「<0.01x」，与免费 0.00x 区分 */
  rateUnderflow?: boolean | null;
}

/**
 * 选择器/模型卡右侧最终倍率文案：
 * - 免费档固定 0.00x（即使厂商倍率不是 1 也仍是 0.00x）；
 * - 缺 CNY 价目（costKnown=false）或算不出显示「—」，绝不编 0；
 * - 正成本被舍成 0.00 显示「<0.01x」（不冒充免费 0.00x）；
 * - 其余显示两位小数 + x。
 */
export function formatFinalMultiplier(vo: ModelRateFields | null | undefined): string {
  if (!vo) {
    return '—';
  }
  if (vo.free === true) {
    return '0.00x';
  }
  const raw = vo.finalMultiplier;
  if (vo.costKnown === false || raw == null || (typeof raw === 'string' && raw.trim() === '')) {
    return '—';
  }
  const n = Number(raw);
  if (!Number.isFinite(n) || n < 0) {
    return '—';
  }
  if (vo.rateUnderflow === true) {
    return '<0.01x';
  }
  return `${n.toFixed(2)}x`;
}
