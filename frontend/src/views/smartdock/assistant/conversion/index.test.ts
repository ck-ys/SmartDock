import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App, type InjectionKey, type PropType, type VNodeChild } from 'vue';
import Page from './index.vue';
import type { ConversionAdminVo } from '@/api/smartdock/assistant/conversion';

/**
 * 文档转换管理页（第三轮多审 hy4fh P2-1 ＋ 二轮遗留「取消没有二次确认」，2026-12-06）。
 *
 * ① 「暂停 / 恢复接单」走的是静默通道（request 层不弹红条）——失败时页面必须自己说一声；
 *    之前 catch 是空的，按钮转一下圈就没了，管理员以为已经暂停、其实还在接单。
 * ② 「取消」排队中的任务要先问一句：手滑点下去没有后悔药。
 *
 * 真挂载页面本身（createApp），Element Plus 的按钮 / 表格换成最简替身：
 * 按钮原样可点，表格替身把每一行的单元格画出来（真 el-table 在 jsdom 里不渲染行）。
 *
 * @vitest-environment jsdom
 */

const api = vi.hoisted(() => ({
  overview: vi.fn(),
  setPaused: vi.fn(),
  retry: vi.fn(),
  cancel: vi.fn()
}));
const ui = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  confirm: vi.fn()
}));

/**
 * Element Plus 的替身：按钮原样可点；表格替身把每一行的单元格画出来（真 el-table 在 jsdom 里不渲染行）。
 * 本仓的模板会自动把 `<el-button>` 编成「从 element-plus 里 import { ElButton }」，所以替身只能从这里给，
 * 不能靠 app.component 全局注册。
 */
vi.mock('element-plus', async () => {
  const { defineComponent, h, inject, provide, reactive } = await import('vue');
  type Cell = (p: { row: unknown }) => VNodeChild[];
  const tableKey: InjectionKey<{ columns: Array<{ cell?: Cell }> }> = Symbol('stub-table');

  const StubButton = defineComponent({
    props: { disabled: Boolean, loading: Boolean },
    setup: (props, { slots }) => () =>
      h('button', { class: 'stub-btn', disabled: props.disabled, 'data-loading': props.loading ? '' : undefined }, slots.default?.())
  });

  const StubTable = defineComponent({
    inheritAttrs: false,
    props: { data: { type: Array as PropType<unknown[]>, default: () => [] } },
    setup(props, { slots }) {
      const columns = reactive<Array<{ cell?: Cell }>>([]);
      provide(tableKey, { columns });
      return () =>
        h(
          'div',
          { class: 'stub-table' },
          (slots.default?.() ?? []).concat(
            props.data.map((row) =>
              h(
                'div',
                { class: 'stub-row' },
                columns.map((c) => h('span', { class: 'stub-cell' }, c.cell ? c.cell({ row }) : []))
              )
            )
          )
        );
    }
  });

  const StubColumn = defineComponent({
    inheritAttrs: false,
    props: { label: String },
    setup(props, { slots }) {
      const table = inject(tableKey, null);
      if (table) {
        table.columns.push({ cell: slots.default });
      }
      return () => null;
    }
  });

  return {
    ElMessage: { success: ui.success, error: ui.error, warning: vi.fn() },
    ElMessageBox: { confirm: ui.confirm },
    ElButton: StubButton,
    ElTable: StubTable,
    ElTableColumn: StubColumn
  };
});
vi.mock('@/api/smartdock/assistant/conversion', () => ({
  getConversionOverview: api.overview,
  setConversionPaused: api.setPaused,
  adminRetryConversion: api.retry,
  adminCancelConversion: api.cancel
}));

function overview(paused: boolean): ConversionAdminVo {
  return {
    enabled: true,
    paused,
    status: paused ? 'PAUSED' : 'RUNNING',
    statusText: paused ? '已暂停' : '运行中',
    queueHealthy: true,
    provider: 'Redis Stream',
    queued: 1,
    oldestQueuedSeconds: 3,
    doneToday: 0,
    failedToday: 1,
    deadLetters: 0,
    avgDurationMs: 0,
    p95DurationMs: 0,
    workers: [],
    tasks: [
      {
        id: 9,
        userId: 7,
        sourcePath: 'a/月度汇报.pptx',
        sourceName: '月度汇报.pptx',
        sourceBytes: 100,
        targetFormat: 'pdf',
        status: 'QUEUED',
        statusText: '排队中',
        resultPath: null,
        resultBytes: null,
        durationMs: null,
        errorCode: null,
        errorMessage: null,
        attempts: 0,
        maxAttempts: 3,
        createTime: 1,
        startedAt: null,
        finishedAt: null
      },
      {
        id: 8,
        userId: 7,
        sourcePath: 'a/旧版.pptx',
        sourceName: '旧版.pptx',
        sourceBytes: 100,
        targetFormat: 'pdf',
        status: 'FAILED',
        statusText: '失败',
        resultPath: null,
        resultBytes: null,
        durationMs: null,
        errorCode: 'X',
        errorMessage: '转换失败',
        attempts: 3,
        maxAttempts: 3,
        createTime: 1,
        startedAt: 1,
        finishedAt: 2
      }
    ]
  } as unknown as ConversionAdminVo;
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(rounds = 8): Promise<void> {
  for (let i = 0; i < rounds; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(paused = false): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(Page, {}) });
  app.directive('hasPermi', {});
  app.mount(host);
  await flush();
  return host;
}

function button(root: HTMLElement, text: string): HTMLButtonElement {
  const found = Array.from(root.querySelectorAll<HTMLButtonElement>('button.stub-btn')).find((b) => b.textContent?.trim() === text);
  if (!found) {
    throw new Error('页面上没有按钮「' + text + '」，现有：' + Array.from(root.querySelectorAll('button.stub-btn')).map((b) => b.textContent?.trim()).join(' / '));
  }
  return found;
}

async function click(el: HTMLElement): Promise<void> {
  el.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  await flush();
}

describe('文档转换管理页：暂停 / 取消', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    for (const f of [api.overview, api.setPaused, api.retry, api.cancel, ui.success, ui.error, ui.confirm]) {
      f.mockReset();
    }
    api.overview.mockResolvedValue(overview(false));
    api.retry.mockResolvedValue(undefined);
    api.cancel.mockResolvedValue(undefined);
    document.body.innerHTML = '';
  });

  afterEach(() => {
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
    vi.useRealTimers();
  });

  it('暂停成功：说一声，并且是带着「暂停」去的', async () => {
    api.setPaused.mockResolvedValue(undefined);
    const root = await mount();

    await click(button(root, '暂停接单'));

    expect(api.setPaused).toHaveBeenCalledTimes(1);
    expect(api.setPaused).toHaveBeenCalledWith(true);
    expect(ui.success).toHaveBeenCalledWith('已暂停接单');
  });

  it('暂停失败：页面上要有一句提示（静默通道不弹红条，得页面自己说）', async () => {
    api.setPaused.mockRejectedValue({ response: { status: 500, data: { msg: '数据库暂时连不上' } } });
    const root = await mount();

    await click(button(root, '暂停接单'));

    expect(api.setPaused).toHaveBeenCalledWith(true);
    expect(ui.success).not.toHaveBeenCalled();
    expect(ui.error).toHaveBeenCalledTimes(1);
    expect(ui.error.mock.calls[0][0]).toContain('数据库暂时连不上');
  });

  it('暂停失败、后端没留话：也要有一句兜底的提示，按钮恢复可点', async () => {
    api.setPaused.mockRejectedValue(new Error('Network Error'));
    const root = await mount();

    const btn = button(root, '暂停接单');
    await click(btn);

    expect(ui.error).toHaveBeenCalledTimes(1);
    expect(typeof ui.error.mock.calls[0][0]).toBe('string');
    expect((ui.error.mock.calls[0][0] as string).length).toBeGreaterThan(4);
    expect(btn.disabled, '失败后按钮不该一直转圈').toBe(false);
  });

  it('点「取消」排队中的任务：先问一句，同意了才真的取消', async () => {
    ui.confirm.mockResolvedValue('confirm');
    const root = await mount();

    await click(button(root, '取消'));

    expect(ui.confirm).toHaveBeenCalledTimes(1);
    expect(api.cancel).toHaveBeenCalledWith(9);
    expect(ui.success).toHaveBeenCalledWith('已取消');
  });

  it('确认框里点了「先不取消」：什么都不发生', async () => {
    ui.confirm.mockRejectedValue('cancel');
    const root = await mount();

    await click(button(root, '取消'));

    expect(ui.confirm).toHaveBeenCalledTimes(1);
    expect(api.cancel).not.toHaveBeenCalled();
    expect(ui.success).not.toHaveBeenCalled();
  });
});
