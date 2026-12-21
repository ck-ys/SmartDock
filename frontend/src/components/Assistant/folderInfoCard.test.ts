/**
 * 项目工作区 F3（FE-3，2026-12-20）：项目信息卡纯逻辑（node 环境）。
 * - 320px 宽、悬停约 300ms 延迟且可取消；
 * - 读取中显示「读取中…」、失败显示原因（缺省「读取失败」）、成功给真数；
 * - 没数据时绝不渲染假 0；定位优先右侧，放不下翻左侧。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  INFO_CARD_WIDTH,
  INFO_HIDE_DELAY_MS,
  INFO_HOVER_DELAY_MS,
  buildInfoCardModel,
  computeInfoCardPosition,
  createDelayedOpen,
  rectsIntersect
} from './FolderInfoCard.vue';

const NOW = Date.parse('2026-12-20T12:00:00+08:00');

describe('FolderInfoCard 常量', () => {
  it('宽 320px、悬停延迟 300ms', () => {
    expect(INFO_CARD_WIDTH).toBe(320);
    expect(INFO_HOVER_DELAY_MS).toBe(300);
    expect(INFO_HIDE_DELAY_MS).toBeGreaterThan(0);
  });
});

describe('FolderInfoCard 300ms 延迟与取消', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('schedule 后 299ms 不触发，300ms 触发一次', () => {
    const fn = vi.fn();
    const d = createDelayedOpen();
    d.schedule(fn);
    expect(d.pending).toBe(true);
    vi.advanceTimersByTime(299);
    expect(fn).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1);
    expect(fn).toHaveBeenCalledTimes(1);
    expect(d.pending).toBe(false);
  });

  it('触发前 cancel → 永不触发；重复 schedule 只保留最后一次', () => {
    const a = vi.fn();
    const b = vi.fn();
    const d = createDelayedOpen(300);
    d.schedule(a);
    vi.advanceTimersByTime(200);
    d.cancel();
    vi.advanceTimersByTime(500);
    expect(a).not.toHaveBeenCalled();
    expect(d.pending).toBe(false);

    d.schedule(a);
    vi.advanceTimersByTime(200);
    d.schedule(b);
    vi.advanceTimersByTime(300);
    expect(a).not.toHaveBeenCalled();
    expect(b).toHaveBeenCalledTimes(1);
  });
});

describe('FolderInfoCard 文案模型（不画假 0）', () => {
  const info = {
    id: 'f1',
    name: '项目 A',
    icon: null,
    locationLabel: '项目文件夹',
    fileCount: 7,
    totalBytes: 2048,
    updatedAt: '2026-12-20 11:58:00'
  };

  it('没数据且在读取 → 读取中（不是 0 个文件）', () => {
    expect(buildInfoCardModel({ info: null, loading: true, error: null })).toEqual({ kind: 'loading' });
    expect(buildInfoCardModel({})).toEqual({ kind: 'loading' });
  });

  it('失败 → 显示具体原因；原因为空且不在读取 → 兜底「读取失败」', () => {
    expect(buildInfoCardModel({ info: null, loading: false, error: '项目不存在或无权访问' })).toEqual({
      kind: 'error',
      text: '项目不存在或无权访问'
    });
    expect(buildInfoCardModel({ info: null, loading: false, error: '   ' })).toEqual({
      kind: 'error',
      text: '读取失败'
    });
    expect(buildInfoCardModel({ info: null, loading: false, error: null })).toEqual({
      kind: 'error',
      text: '读取失败'
    });
  });

  it('有数据 → 真数：文件数 / 总大小（formatSize）/ 更新时间（relTime）', () => {
    const m = buildInfoCardModel({ info, loading: false, error: null, now: NOW });
    expect(m.kind).toBe('ready');
    if (m.kind === 'ready') {
      expect(m.fileCount).toBe(7);
      expect(m.sizeText).toBe('2 KB');
      expect(m.updatedText).toBe('2 分钟前');
      expect(m.locationText).toBe('项目文件夹');
    }
  });

  it('locationLabel 为空回落「项目文件夹」；有缓存数据时即使 error 非空也优先报错', () => {
    const m = buildInfoCardModel({ info: { ...info, locationLabel: '' }, loading: false, error: null, now: NOW });
    expect(m.kind === 'ready' && m.locationText).toBe('项目文件夹');
    expect(buildInfoCardModel({ info, error: '读取失败' })).toEqual({ kind: 'error', text: '读取失败' });
  });
});

describe('FolderInfoCard 定位（fixed，放不下翻边）', () => {
  const viewport = { width: 1440, height: 900 };
  const anchor = { left: 100, top: 200, right: 340, bottom: 232 };

  it('默认贴项目行右侧', () => {
    const pos = computeInfoCardPosition(anchor, viewport);
    expect(pos.left).toBe(340 + 8);
    expect(pos.top).toBe(200);
  });

  it('右侧放不下翻到左侧', () => {
    const nearRight = { left: 1100, top: 200, right: 1340, bottom: 232 };
    const pos = computeInfoCardPosition(nearRight, viewport);
    expect(pos.left).toBe(1100 - 8 - INFO_CARD_WIDTH);
  });

  it('底部放不下上移夹在视口内', () => {
    const low = { left: 100, top: 860, right: 340, bottom: 892 };
    const pos = computeInfoCardPosition(low, viewport);
    expect(pos.top).toBe(900 - 8 - 190);
    expect(pos.top).toBeGreaterThanOrEqual(8);
  });
});

describe('FolderInfoCard 避开输入区（计划 F3：不遮挡输入区）', () => {
  const viewport = { width: 1440, height: 900 };
  const size = { width: INFO_CARD_WIDTH, height: 100 };
  const anchor = { left: 100, top: 700, right: 340, bottom: 732 };
  /** 输入框整块：横跨主栏、贴底 */
  const composer = { left: 360, top: 760, right: 1200, bottom: 880 };
  const cardAt = (pos: { left: number; top: number }) => ({
    left: pos.left,
    top: pos.top,
    right: pos.left + size.width,
    bottom: pos.top + size.height
  });

  it('rectsIntersect：相交 / 完全包含 为真，贴边与相离为假', () => {
    expect(rectsIntersect({ left: 0, top: 0, right: 10, bottom: 10 }, { left: 5, top: 5, right: 15, bottom: 15 })).toBe(true);
    expect(rectsIntersect({ left: 0, top: 0, right: 10, bottom: 10 }, { left: 2, top: 2, right: 4, bottom: 4 })).toBe(true);
    expect(rectsIntersect({ left: 0, top: 0, right: 10, bottom: 10 }, { left: 10, top: 0, right: 20, bottom: 10 })).toBe(false);
    expect(rectsIntersect({ left: 0, top: 0, right: 10, bottom: 10 }, { left: 0, top: 10, right: 10, bottom: 20 })).toBe(false);
    expect(rectsIntersect({ left: 0, top: 0, right: 10, bottom: 10 }, { left: 50, top: 50, right: 60, bottom: 60 })).toBe(false);
  });

  it('默认位置压到输入框 → 改放输入框上方（上 / 下都放得下时取离项目行近的一侧）', () => {
    const pos = computeInfoCardPosition(anchor, viewport, size, composer);
    // 默认 top=700 → 卡片 700..800 压到输入框 760..880
    expect(rectsIntersect(cardAt({ left: 348, top: 700 }), composer)).toBe(true);
    // 上方候选 760-8-100=652（离 700 差 48）；下方候选 880+8=888 放不下（888+100>892）→ 取上方
    expect(pos).toEqual({ left: 348, top: 652 });
    expect(rectsIntersect(cardAt(pos), composer)).toBe(false);
  });

  it('上方放不下 → 放输入框下方；下方也放不下才保持默认位置', () => {
    const tall = { left: 360, top: 400, right: 1200, bottom: 880 };
    const pos = computeInfoCardPosition(anchor, viewport, size, tall);
    // 上方 400-8-100=292 放得下（292..392）；下方 880+8=888 放不下 → 取上方 292
    expect(pos.top).toBe(292);

    const squeezed = { left: 360, top: 120, right: 1200, bottom: 880 };
    // 上方 120-8-100=12 放得下；下方 888 放不下
    expect(computeInfoCardPosition(anchor, viewport, size, squeezed).top).toBe(12);

    const huge = { left: 360, top: 60, right: 1200, bottom: 880 };
    // 上方 60-8-100 为负、下方 888 放不下 → 都不行，保持默认 700
    expect(computeInfoCardPosition(anchor, viewport, size, huge).top).toBe(700);
  });

  it('默认位置没压到输入框 → 位置不变；avoid 传空 → 与老逻辑完全一致', () => {
    const high = { left: 100, top: 200, right: 340, bottom: 232 };
    expect(computeInfoCardPosition(high, viewport, size, composer)).toEqual({ left: 348, top: 200 });
    expect(computeInfoCardPosition(anchor, viewport, size, null)).toEqual({ left: 348, top: 700 });
    expect(computeInfoCardPosition(anchor, viewport, size)).toEqual({ left: 348, top: 700 });
    // 与输入框只在左右方向重叠不算压到：输入框在项目行下方的另一段
    const far = { left: 360, top: 200, right: 1200, bottom: 300 };
    expect(computeInfoCardPosition(anchor, viewport, size, far).top).toBe(700);
  });
});
