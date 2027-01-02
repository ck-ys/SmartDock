/**
 * 首页建议卡的「换一批」轮换（2026-12-27 智能体工作台对齐 ZCode · Q1-1）。
 * 只轮换卡片池，不改布局：在「最近用过 ∪ 技能库」整份池子上按批（默认 4 张）顺延，
 * 末尾绕回开头，保证每一批都满 4 张且不重样。
 */
export interface HomeCardRow {
  id?: string;
}

/** 合并卡片池：已有 4 张（最近用过优先）在前，整份技能目录补足在后，按 id 去重保序 */
export function buildCardPool<T extends { id?: string }>(primary: T[], catalog: T[]): T[] {
  const out: T[] = [];
  const seen = new Set<string>();
  for (const row of [...primary, ...catalog]) {
    const key = row.id ?? '';
    if (key && seen.has(key)) continue;
    if (key) seen.add(key);
    out.push(row);
  }
  return out;
}

/** 取一批卡片：从 offset 开始顺延，末尾绕回开头；池子不足一批时按池子大小取 */
export function cardBatch<T>(pool: T[], offset: number, size = 4): T[] {
  if (!pool.length || size <= 0) return [];
  const n = Math.min(size, pool.length);
  const start = ((Math.trunc(offset) % pool.length) + pool.length) % pool.length;
  const out: T[] = [];
  for (let i = 0; i < n; i += 1) {
    out.push(pool[(start + i) % pool.length]);
  }
  return out;
}

/** 下一次「换一批」的起点（+size 后对池子长度取模） */
export function nextCardOffset(poolSize: number, offset: number, size = 4): number {
  if (poolSize <= 0) return 0;
  return (((offset + size) % poolSize) + poolSize) % poolSize;
}

/** 池子超过一批才有下一批可换（只有 4 张时不显示按钮，避免死按钮） */
export function hasNextCardBatch(poolSize: number, size = 4): boolean {
  return poolSize > size;
}

/**
 * Q5-1 推荐区同组可用靠前：稳定分区，可用（含缺 available 的旧数据）保持原顺序在前，
 * 暂不可用按原顺序移到末尾；不丢卡、不重卡，不影响技能库原排序。
 */
export function sortAvailableFirst<T extends { available?: boolean }>(rows: readonly T[]): T[] {
  const head: T[] = [];
  const tail: T[] = [];
  for (const row of rows) {
    if (row.available === false) tail.push(row);
    else head.push(row);
  }
  return [...head, ...tail];
}
