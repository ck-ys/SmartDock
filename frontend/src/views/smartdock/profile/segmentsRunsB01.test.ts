/**
 * @vitest-environment jsdom
 *
 * B01-1 画像分群 · 运行记录读取归属回归（真实组件挂载 + 源码接线守卫）
 *
 * 覆盖：切组 / 关闭 / 同组重开 / A→B→A / 原地重读，迟到成功与失败不得抢占
 * 当前组的状态或错误；失败只显示本组「〈组名〉的运行记录读取失败」与「重新读取」；
 * 成功空态沿用原规则；运行记录请求的全局弹错静默但保留 401。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { isSilentCode } from '@/utils/requestSilent';

interface RunRow {
  runId: string;
  source: string;
  segmentId: string;
  triggerType: string;
  status: string;
  totalCandidates: number;
  memberCount: number;
  startedAt: string;
  finishedAt: string;
}

interface SegmentCard {
  segmentId: string;
  tenantId: string;
  source: string;
  segmentCode: string;
  segmentName: string;
  segmentType: string;
  status: string;
  refreshMode: string;
  ruleConfig: string;
  description: string;
  memberCount: number;
  lastEvalTime: string;
  lastRunStatus: string;
  builtin: string;
  revision: number;
}

interface Deferred<T> {
  promise: Promise<T>;
  resolve: (value: T) => void;
  reject: (reason?: unknown) => void;
}

function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

const mocks = vi.hoisted(() => ({
  listProfileSources: vi.fn(),
  listSegments: vi.fn(),
  listDimensions: vi.fn(),
  listSegmentRuns: vi.fn(),
  createSegment: vi.fn(),
  deleteSegment: vi.fn(),
  evaluateSegment: vi.fn(),
  getSegmentExportCount: vi.fn(),
  importSegmentMembers: vi.fn(),
  pageSegmentMembers: vi.fn(),
  previewSegment: vi.fn(),
  reachItems: vi.fn(),
  reachPreview: vi.fn(),
  reachRecords: vi.fn(),
  reachRetry: vi.fn(),
  reachSend: vi.fn(),
  updateSegment: vi.fn(),
  download: vi.fn()
}));

vi.mock('@/api/smartdock/core/profile', () => ({
  listProfileSources: (...args: unknown[]) => mocks.listProfileSources(...args),
  listSegments: (...args: unknown[]) => mocks.listSegments(...args),
  listDimensions: (...args: unknown[]) => mocks.listDimensions(...args),
  listSegmentRuns: (...args: unknown[]) => mocks.listSegmentRuns(...args),
  createSegment: (...args: unknown[]) => mocks.createSegment(...args),
  deleteSegment: (...args: unknown[]) => mocks.deleteSegment(...args),
  evaluateSegment: (...args: unknown[]) => mocks.evaluateSegment(...args),
  getSegmentExportCount: (...args: unknown[]) => mocks.getSegmentExportCount(...args),
  importSegmentMembers: (...args: unknown[]) => mocks.importSegmentMembers(...args),
  pageSegmentMembers: (...args: unknown[]) => mocks.pageSegmentMembers(...args),
  previewSegment: (...args: unknown[]) => mocks.previewSegment(...args),
  reachItems: (...args: unknown[]) => mocks.reachItems(...args),
  reachPreview: (...args: unknown[]) => mocks.reachPreview(...args),
  reachRecords: (...args: unknown[]) => mocks.reachRecords(...args),
  reachRetry: (...args: unknown[]) => mocks.reachRetry(...args),
  reachSend: (...args: unknown[]) => mocks.reachSend(...args),
  updateSegment: (...args: unknown[]) => mocks.updateSegment(...args)
}));

vi.mock('@/utils/request', () => ({
  download: (...args: unknown[]) => mocks.download(...args)
}));

vi.mock('@/utils/chart-theme', () => ({
  useChartTokens: () => ({
    value: {
      accent: '#2563eb',
      ink: '#233142',
      muted: '#546274',
      faint: '#637285',
      rule: '#e5e7eb',
      border: '#dce2e7',
      surface: '#ffffff',
      success: '#1e7b4f',
      warning: '#92400e',
      danger: '#c4242a',
      series: ['#2563eb', '#546274', '#a9b6c4'],
      ramp: ['#2563eb']
    }
  })
}));

vi.mock('vue-echarts', async () => {
  const { defineComponent, h: render } = await import('vue');
  return {
    default: defineComponent({
      name: 'VChartStub',
      props: { option: { type: Object, default: null } },
      setup(props) {
        return () =>
          render('div', {
            class: 'chart-stub',
            'data-series': JSON.stringify(props.option?.series?.[0]?.data ?? null),
            'data-xaxis': JSON.stringify(props.option?.xAxis?.data ?? null)
          });
      }
    })
  };
});

vi.mock('echarts/core', () => ({ use: vi.fn() }));
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }));
vi.mock('echarts/charts', () => ({ LineChart: {} }));
vi.mock('echarts/components', () => ({ GridComponent: {}, TooltipComponent: {} }));
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: Object.assign(vi.fn(), { success: vi.fn(), warning: vi.fn(), error: vi.fn() }),
    ElMessageBox: { confirm: vi.fn() }
  };
});

import { createMemoryHistory, createRouter } from 'vue-router';
import Segments from './segments.vue';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (file: string) => fs.readFileSync(path.join(HERE, file), 'utf8').replace(/\r\n/g, '\n');

const GROUP_A = '新入职同事';
const GROUP_B = '培训跟进组';

function group(id: string, name: string): SegmentCard {
  return {
    segmentId: id,
    tenantId: 't-demo',
    source: 'dcs',
    segmentCode: `code-${id}`,
    segmentName: name,
    segmentType: 'DYNAMIC',
    status: 'ENABLED',
    refreshMode: 'OFF',
    ruleConfig: '{"match":"ALL","conditions":[]}',
    description: '',
    memberCount: 4,
    lastEvalTime: '2027-01-01 10:30',
    lastRunStatus: 'DONE',
    builtin: '0',
    revision: 1
  };
}

function makeRuns(segmentId: string, tag: string, rows: Array<[number, number, string]>): RunRow[] {
  return rows.map(([candidates, hits, time], index) => ({
    runId: `run-${tag}-${index}`,
    source: 'dcs',
    segmentId,
    triggerType: 'MANUAL',
    status: 'DONE',
    totalCandidates: candidates,
    memberCount: hits,
    startedAt: `2027-01-01 ${time}`,
    finishedAt: `2027-01-01 ${time}`
  }));
}

const A_PREV = makeRuns('seg-a', 'a-prev', [
  [37, 12, '11:00'],
  [31, 10, '10:00']
]);
const A_OLD = makeRuns('seg-a', 'a-old', [
  [47, 13, '12:00'],
  [37, 12, '11:00']
]);
const A_FRESH = makeRuns('seg-a', 'a-fresh', [
  [11, 2, '12:10'],
  [7, 1, '10:10']
]);
const B_SUCCESS = makeRuns('seg-b', 'b-ok', [
  [19, 4, '10:30'],
  [8, 3, '09:30']
]);
const B_RETRY = makeRuns('seg-b', 'b-retry', [
  [8, 3, '10:40'],
  [5, 2, '09:40']
]);

interface RunJob {
  segmentId: string;
  deferred: Deferred<RunRow[]>;
}

let jobs: RunJob[] = [];
let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
  await new Promise((resolve) => setTimeout(resolve, 60));
  await nextTick();
}

async function waitFor(check: () => boolean, label: string, timeout = 1500): Promise<void> {
  const start = Date.now();
  while (!check()) {
    if (Date.now() - start > timeout) throw new Error(`等待超时：${label}`);
    await new Promise((resolve) => setTimeout(resolve, 15));
    await nextTick();
  }
}

function cardByName(name: string): HTMLElement {
  const cards = Array.from(document.querySelectorAll<HTMLElement>('.segment-card'));
  const card = cards.find((el) => (el.querySelector('.segment-name')?.textContent ?? '').trim() === name);
  if (!card) throw new Error(`找不到分群卡片：${name}`);
  return card;
}

function clickButton(root: ParentNode, text: string): void {
  const buttons = Array.from(root.querySelectorAll<HTMLButtonElement>('button'));
  const button = buttons.find((el) => (el.textContent ?? '').trim() === text);
  if (!button) throw new Error(`找不到按钮：${text}（现有：${buttons.map((b) => (b.textContent ?? '').trim()).join(' / ')}）`);
  button.click();
}

function currentDrawer(): HTMLElement | null {
  const drawers = Array.from(document.querySelectorAll<HTMLElement>('.el-drawer'));
  return (
    drawers.find((el) => {
      const title = (el.querySelector('.el-drawer__title')?.textContent ?? '').trim();
      if (!title.startsWith('运行记录 · ')) return false;
      const overlay = el.closest<HTMLElement>('.el-overlay');
      return !overlay || overlay.style.display !== 'none';
    }) ?? null
  );
}

function drawerTitle(): string {
  const drawer = currentDrawer();
  if (!drawer) return '';
  return (drawer.querySelector('.el-drawer__title')?.textContent ?? '').trim();
}

function drawerText(): string {
  return (currentDrawer()?.textContent ?? '').trim();
}

function runRows(): Array<[string, string]> {
  const drawer = currentDrawer();
  if (!drawer) return [];
  const headerCells = Array.from(drawer.querySelectorAll('.el-table__header-wrapper thead th')).map((th) => (th.textContent ?? '').trim());
  const candidateIndex = headerCells.indexOf('候选数');
  const hitIndex = headerCells.indexOf('命中数');
  const rows = Array.from(drawer.querySelectorAll('.el-table__body-wrapper tbody tr.el-table__row'));
  return rows.map((tr) => {
    const cells = Array.from(tr.querySelectorAll('td')).map((td) => (td.textContent ?? '').trim());
    return [cells[candidateIndex >= 0 ? candidateIndex : 2] ?? '', cells[hitIndex >= 0 ? hitIndex : 3] ?? ''] as [string, string];
  });
}

function chartData(): { series: number[] | null; xAxis: string[] | null } | null {
  const chart = currentDrawer()?.querySelector('.run-trend-chart');
  if (!chart) return null;
  return {
    series: JSON.parse(chart.getAttribute('data-series') ?? 'null'),
    xAxis: JSON.parse(chart.getAttribute('data-xaxis') ?? 'null')
  };
}

function retryButton(): HTMLButtonElement | null {
  const drawer = currentDrawer();
  if (!drawer) return null;
  return Array.from(drawer.querySelectorAll<HTMLButtonElement>('button')).find((b) => (b.textContent ?? '').trim() === '重新读取') ?? null;
}

function emptyStateVisible(): boolean {
  const drawer = currentDrawer();
  if (!drawer) return false;
  const empty = drawer.querySelector('.el-empty');
  return !!empty && (empty.textContent ?? '').includes('还没有运行记录');
}

function loadingMaskVisible(): boolean {
  const drawer = currentDrawer();
  if (!drawer) return false;
  const masks = Array.from(drawer.querySelectorAll<HTMLElement>('.el-loading-mask'));
  return masks.some((mask) => {
    const style = getComputedStyle(mask);
    return style.display !== 'none' && style.visibility !== 'hidden';
  });
}

async function openRuns(name: string): Promise<RunJob> {
  const before = jobs.length;
  clickButton(cardByName(name), '运行记录');
  await flush();
  if (jobs.length !== before + 1) throw new Error(`打开「${name}」应新增 1 个读取请求，实际 ${jobs.length - before}`);
  await waitFor(() => currentDrawer() !== null && drawerTitle() === `运行记录 · ${name}`, `抽屉标题「运行记录 · ${name}」`);
  await waitFor(() => {
    const drawer = currentDrawer();
    return !!drawer && !!drawer.querySelector('.el-table');
  }, '运行记录抽屉内容挂载');
  await flush();
  return jobs[jobs.length - 1];
}

async function closeDrawer(): Promise<void> {
  const drawer = currentDrawer();
  if (!drawer) throw new Error('没有打开的运行记录抽屉');
  const close = drawer.querySelector<HTMLButtonElement>('.el-drawer__close-btn');
  if (!close) throw new Error('找不到抽屉关闭按钮');
  close.click();
  await flush(4);
  await waitFor(() => currentDrawer() === null, '运行记录抽屉关闭');
  await flush();
}

async function resolveRuns(job: RunJob, runs: RunRow[], expectedRows = runs.length): Promise<void> {
  job.deferred.resolve(runs);
  await flush();
  if (expectedRows > 0) {
    await waitFor(() => runRows().length === expectedRows, `表格渲染 ${expectedRows} 行`);
  }
}

async function rejectRuns(job: RunJob): Promise<void> {
  job.deferred.reject(new Error('样本读取失败'));
  await flush();
  await waitFor(() => drawerText().includes('运行记录读取失败'), '失败提示显示');
}

async function mount(): Promise<void> {
  host = document.createElement('div');
  document.body.appendChild(host);
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: { render: () => null } }]
  });
  app = createApp({ render: () => h(Segments) });
  app.config.warnHandler = () => {};
  app.directive('hasPermi', { mounted() {}, updated() {} });
  app.use(router);
  await router.push('/');
  await router.isReady();
  app.mount(host);
  await flush(20);
}

beforeEach(() => {
  jobs = [];
  (globalThis as any).ResizeObserver = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  };
  if (!window.matchMedia) {
    (window as any).matchMedia = () => ({ matches: false, addEventListener() {}, removeEventListener() {} });
  }
  if (!(globalThis as any).IntersectionObserver) {
    (globalThis as any).IntersectionObserver = class {
      observe() {}
      unobserve() {}
      disconnect() {}
    };
  }
  vi.clearAllMocks();
  mocks.listProfileSources.mockResolvedValue({ subjectSources: [{ source: 'dcs', subjects: 2 }], eventSources: [] });
  mocks.listSegments.mockResolvedValue([group('seg-a', GROUP_A), group('seg-b', GROUP_B)]);
  mocks.listDimensions.mockResolvedValue([]);
  mocks.listSegmentRuns.mockImplementation((segmentId: string) => {
    const job: RunJob = { segmentId, deferred: deferred<RunRow[]>() };
    jobs.push(job);
    return job.deferred.promise;
  });
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('B01-1 运行记录：读取归属与失败原地重读', () => {
  it('切组：B 先成功返回 19/4，A 的 47/13 迟到不得覆盖 B 的表格与趋势', async () => {
    await mount();
    const a = await openRuns(GROUP_A);
    await closeDrawer();
    const b = await openRuns(GROUP_B);
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();

    await resolveRuns(b, B_SUCCESS);
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);
    expect(chartData()).toEqual({ series: [3, 4], xAxis: ['01-01 09:30', '01-01 10:30'] });

    a.deferred.resolve(A_OLD);
    await flush();
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);
    expect(chartData()).toEqual({ series: [3, 4], xAxis: ['01-01 09:30', '01-01 10:30'] });
  });

  it('切组失败：先看到 A 的 37/12，B 读取失败只显示本组失败与「重新读取」，旧表格与趋势清空，重读得到 8/3', async () => {
    await mount();
    const a = await openRuns(GROUP_A);
    await resolveRuns(a, A_PREV);
    expect(runRows()).toEqual([
      ['37', '12'],
      ['31', '10']
    ]);
    expect(chartData()?.series).toEqual([10, 12]);
    await closeDrawer();

    const b1 = await openRuns(GROUP_B);
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    await waitFor(() => loadingMaskVisible(), '切组后加载指示显示');

    await rejectRuns(b1);
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    expect(emptyStateVisible()).toBe(false);
    await waitFor(() => !loadingMaskVisible(), '失败后加载指示收起');
    expect(loadingMaskVisible()).toBe(false);
    expect(drawerText()).toContain(`${GROUP_B}的运行记录读取失败`);
    expect(drawerText()).not.toContain(`${GROUP_A}的运行记录读取失败`);
    expect(retryButton()).not.toBeNull();

    const beforeRetry = jobs.length;
    clickButton(currentDrawer() as HTMLElement, '重新读取');
    await flush();
    expect(jobs.length).toBe(beforeRetry + 1);
    expect(jobs[jobs.length - 1].segmentId).toBe('seg-b');
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    await waitFor(() => loadingMaskVisible(), '重读中加载指示显示');
    expect(loadingMaskVisible()).toBe(true);
    // 连点不产生第二次在途读取：读取中入口不可点击（已隐藏或禁用）
    const retryAgain = retryButton();
    if (retryAgain && !retryAgain.disabled) retryAgain.click();
    await flush();
    expect(jobs.length).toBe(beforeRetry + 1);

    await resolveRuns(jobs[jobs.length - 1], B_RETRY);
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([
      ['8', '3'],
      ['5', '2']
    ]);
    expect(chartData()?.series).toEqual([2, 3]);
    await waitFor(() => !loadingMaskVisible(), '重读完成后加载指示收起');
    expect(drawerText()).not.toContain('运行记录读取失败');
    expect(retryButton()).toBeNull();
  });

  it.each([{ code: 403 }, { response: { status: 403 } }])('失去查看权限时清空运行记录，由请求层提示权限问题 %j', async (error) => {
    await mount();
    const group = await openRuns(GROUP_A);
    group.deferred.reject(error);
    await flush();
    await waitFor(() => currentDrawer() === null, '无权查看时退出抽屉');
    expect(jobs).toHaveLength(1);
  });

  it('旧组失败晚到不得给新组显示错误', async () => {
    await mount();
    const a = await openRuns(GROUP_A);
    await closeDrawer();
    const b = await openRuns(GROUP_B);
    await resolveRuns(b, B_SUCCESS);
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);

    a.deferred.reject(new Error('旧组读取失败'));
    await flush();
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);
    expect(drawerText()).not.toContain('运行记录读取失败');
    expect(retryButton()).toBeNull();
    expect(chartData()?.series).toEqual([3, 4]);
  });

  it('新组已失败时旧组迟到失败不得抢占新组错误与重读入口', async () => {
    await mount();
    const a = await openRuns(GROUP_A);
    await closeDrawer();
    const b = await openRuns(GROUP_B);
    await rejectRuns(b);
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(drawerText()).toContain(`${GROUP_B}的运行记录读取失败`);
    expect(retryButton()).not.toBeNull();

    a.deferred.reject(new Error('旧组读取失败'));
    await flush();
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(drawerText()).toContain(`${GROUP_B}的运行记录读取失败`);
    expect(drawerText()).not.toContain(`${GROUP_A}的运行记录读取失败`);
    expect(retryButton()).not.toBeNull();
  });

  it('同组重开：新读 19/4 先返回，关闭前的旧读 47/13 迟到不得覆盖或改写趋势', async () => {
    await mount();
    const old = await openRuns(GROUP_A);
    await closeDrawer();
    const fresh = await openRuns(GROUP_A);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    await resolveRuns(
      fresh,
      B_SUCCESS.map((r) => ({ ...r, segmentId: 'seg-a' }))
    );
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);
    old.deferred.resolve(A_OLD);
    await flush();
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);
    expect(chartData()?.series).toEqual([3, 4]);
  });

  it('A→B→A：A 新读 11/2 先返回，B 与 A 的旧读先后晚到仍显示 A 新读', async () => {
    await mount();
    const aOld = await openRuns(GROUP_A);
    await closeDrawer();
    const bOld = await openRuns(GROUP_B);
    await closeDrawer();
    const aFresh = await openRuns(GROUP_A);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    await waitFor(() => loadingMaskVisible(), 'A 重开加载指示显示');
    expect(loadingMaskVisible()).toBe(true);
    await resolveRuns(aFresh, A_FRESH);
    expect(runRows()).toEqual([
      ['11', '2'],
      ['7', '1']
    ]);
    expect(chartData()?.series).toEqual([1, 2]);

    bOld.deferred.resolve(B_SUCCESS);
    await flush();
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_A}`);
    expect(runRows()).toEqual([
      ['11', '2'],
      ['7', '1']
    ]);
    aOld.deferred.resolve(A_OLD);
    await flush();
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_A}`);
    expect(runRows()).toEqual([
      ['11', '2'],
      ['7', '1']
    ]);
    expect(chartData()?.series).toEqual([1, 2]);
  });

  it('等待与关闭：切组后清表清趋势并保持加载，旧请求结束不得提前收起加载；关闭作废旧读', async () => {
    await mount();
    const a0 = await openRuns(GROUP_A);
    await closeDrawer();
    const a1 = await openRuns(GROUP_A);
    await resolveRuns(a1, A_PREV);
    expect(runRows()).toEqual([
      ['37', '12'],
      ['31', '10']
    ]);
    await closeDrawer();

    const b = await openRuns(GROUP_B);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    await waitFor(() => loadingMaskVisible(), 'B 读取中加载指示显示');
    a0.deferred.resolve(A_OLD);
    await flush();
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    await waitFor(() => loadingMaskVisible(), '切组后加载指示保持');
    await resolveRuns(b, B_SUCCESS);
    expect(runRows()).toEqual([
      ['19', '4'],
      ['8', '3']
    ]);
    await waitFor(() => !loadingMaskVisible(), '匹配组完成后加载指示收起');
    expect(loadingMaskVisible()).toBe(false);

    // 关闭作废：重新打开后旧读结果不得出现
    await closeDrawer();
    const c = await openRuns(GROUP_B);
    expect(runRows()).toEqual([]);
    c.deferred.resolve([]);
    await flush();
    await waitFor(() => emptyStateVisible(), '成功空态显示');
    expect(chartData()).toBeNull();
  });

  it('成功空态沿用原规则：B 读取中不出现空态与旧数字，成功返回 0 条后才显示「还没有运行记录」', async () => {
    await mount();
    const a = await openRuns(GROUP_A);
    await resolveRuns(a, A_PREV);
    await closeDrawer();

    const b = await openRuns(GROUP_B);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    expect(emptyStateVisible()).toBe(false);
    b.deferred.resolve([]);
    await flush();
    await waitFor(() => emptyStateVisible(), '成功空态显示');
    expect(drawerTitle()).toBe(`运行记录 · ${GROUP_B}`);
    expect(runRows()).toEqual([]);
    expect(chartData()).toBeNull();
    expect(emptyStateVisible()).toBe(true);
    expect(drawerText()).not.toContain('运行记录读取失败');
    expect(retryButton()).toBeNull();
    await waitFor(() => !loadingMaskVisible(), '空态加载指示收起');
    expect(loadingMaskVisible()).toBe(false);
  });
});

describe('B01-1 接线守卫：运行记录请求的全局弹错静默但保留 401', () => {
  const apiSource = read('../../../api/smartdock/core/profile.ts');

  it('listSegmentRuns 带 silentCodes 且不吞 401（401 仍走统一重登）', () => {
    const fn = apiSource.slice(apiSource.indexOf('export const listSegmentRuns'));
    const match = fn.match(/custom:\s*\{\s*silentCodes:\s*\[([^\]]*)\]/);
    expect(match, 'listSegmentRuns 应带 custom.silentCodes').not.toBeNull();
    const codes = match![1]
      .split(',')
      .map((part) => Number(part.trim()))
      .filter((n) => Number.isFinite(n));
    expect(codes.length).toBeGreaterThan(0);
    expect(codes).not.toContain(401);
    expect(isSilentCode({ silentCodes: codes }, 401)).toBe(false);
    expect(isSilentCode({ silentCodes: codes }, 403)).toBe(false);
    expect(isSilentCode({ silentCodes: codes }, 500)).toBe(true);
    expect(fn.slice(0, match!.index)).not.toMatch(/silent:\s*true/);
    expect(apiSource).not.toMatch(/export const listSegmentRuns[\s\S]{0,200}silent:\s*true/);
  });

  it('运行记录失败文案按本组名称拼接，并提供「重新读取」入口', () => {
    const src = read('segments.vue');
    const tpl = src.slice(src.indexOf('<template>'), src.indexOf('<script'));
    expect(tpl).toContain('的运行记录读取失败');
    expect(tpl).toContain('重新读取');
    expect(tpl).toMatch(/v-if="runError"/);
    expect(tpl).toContain('@click="retryRuns"');
  });
});
