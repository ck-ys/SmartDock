/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive, type App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn, ThinkSeg } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';

/**
 * Q9（2026-12-15 设置与作用域拍板 Q9-1）折叠头行为测试。
 * 1) 空过程不是假按钮：无 aria-expanded / title / 箭头，点击无反应；
 * 2) 只有思考段时点状态条要真的展开并显示思考正文；
 * 3) done 后 1 秒内手动展开，自动收起定时器不能把用户展开的状态反收回去。
 */
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn() }),
    ElMessageBox: { ...actual.ElMessageBox, confirm: vi.fn(() => Promise.resolve()) }
  };
});
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(),
  restoreWorkspaceFile: vi.fn()
}));
vi.mock('@/api/smartdock/assistant', () => ({
  submitFeedback: vi.fn(),
  listConversations: vi.fn(),
  listMessages: vi.fn(),
  exportAssistantReport: vi.fn(),
  listAssistantFavorites: vi.fn(),
  addAssistantFavorite: vi.fn(),
  removeAssistantFavorite: vi.fn()
}));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test' }) }));
// 回合块自 Q2/Q7 起订阅作用域变化（initFavsScope / reloadFavs / resetMcpCatalog 是作用域接线，不是这里测的行为）：给空实现，断言范围不变
vi.mock('./mcpCatalog', () => ({
  ensureMcpCatalog: vi.fn(),
  resetMcpCatalog: vi.fn(),
  mcpServerOf: () => ''
}));
vi.mock('./favStore', () => ({
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

function thinkSeg(over: Partial<ThinkSeg> = {}): ThinkSeg {
  return {
    id: 'seg-1',
    text: '只有思考也要点得开',
    done: true,
    startedAt: 0,
    durMs: 1200,
    seq: 1,
    ...over
  };
}

function step(over: Partial<AssistantStep> = {}): AssistantStep {
  return {
    id: 'step-1',
    name: 'list_files',
    verb: 'list_files',
    argsText: '{}',
    brief: '列目录',
    resultFull: '{}',
    status: 'ok',
    startedAt: 0,
    durMs: 100,
    seq: 2,
    ...over
  };
}

function makeTurn(over: Partial<AssistantTurn>): AssistantTurn {
  return {
    ...turnFixture,
    steps: [],
    thinkSegs: [],
    thinkText: '',
    thinkDone: true,
    thinkActive: false,
    phase: 'done',
    durMs: 0,
    ...over
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(): Promise<void> {
  for (let i = 0; i < 6; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(turn: AssistantTurn): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: 't-fold',
        autoLoadDiffs: false
      })
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props, { slots }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
  vi.useRealTimers();
});

describe('Q9 回合过程折叠头', () => {
  it('空过程（无步骤、无思考）不是假按钮：没有 aria/title/箭头，点了也不变', async () => {
    const root = await mount(makeTurn({ phase: 'done', steps: [], thinkText: '', thinkSegs: [] }));
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(stat).toBeTruthy();
    expect(stat.tagName).not.toBe('BUTTON');
    expect(stat.getAttribute('aria-expanded')).toBeNull();
    expect(stat.getAttribute('title')).toBeNull();
    expect(stat.querySelector('.ts-fold')).toBeNull();
    const before = root.querySelector('.dcs-turn')!.getAttribute('data-folded');
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe(before);
    expect(root.querySelector('.proc-wrap')?.classList.contains('open')).toBe(false);
  });

  it('只有思考段时点状态条只展开过程区，思考正文仍要单独点开；不显示「还有约 N 字」', async () => {
    const root = await mount(
      makeTurn({
        phase: 'done',
        steps: [],
        thinkSegs: [thinkSeg({ id: 'only-think', text: '规则：只有思考也要点开看正文', done: true, durMs: 2000 })],
        thinkText: '规则：只有思考也要点开看正文'
      })
    );
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('1');
    expect(root.textContent).not.toContain('还有约');
    expect(root.querySelector('.tk-more')).toBeNull();
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(stat.tagName).toBe('BUTTON');
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    // 2026-12-17：点「已处理」不自动展开全部思考正文（ZCode 没有这种自动摊开）
    expect(root.querySelector('.proc-wrap')!.classList.contains('open')).toBe(true);
    expect(root.querySelector('.tk-b')).toBeNull();
    // 点思考标题行才显示正文
    const head = root.querySelector('.tk-h') as HTMLElement;
    expect(head).toBeTruthy();
    head.click();
    await flush();
    const body = root.querySelector('.tk-b') as HTMLElement | null;
    expect(body).toBeTruthy();
    expect(body!.textContent).toContain('规则：只有思考也要点开看正文');
  });

  it('只有思考段的 done 回合不算「没等到回答」', async () => {
    const root = await mount(
      makeTurn({
        phase: 'done',
        steps: [],
        toolCalls: 0,
        bufText: '',
        answerHtml: '',
        thinkSegs: [thinkSeg({ id: 'only-think-text', text: '只有思考段的正文', done: true, durMs: 2000 })],
        thinkText: '只有思考段的正文'
      })
    );
    expect(root.textContent).not.toContain('没等到回答');
    expect(root.querySelector('.ecard')).toBeNull();
  });

  it('运行中还没到任何步骤时状态条仍可点（live 也算过程）', async () => {
    const turn = makeTurn({ phase: 'thinking', steps: [], thinkText: '', thinkSegs: [] });
    const root = await mount(turn);
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(stat.tagName).toBe('BUTTON');
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('1');
  });

  it('历史回放 durMs=0 不回填假用时：只显示「思考」不带秒数', async () => {
    const root = await mount(
      makeTurn({
        phase: 'done',
        steps: [],
        thinkSegs: [thinkSeg({ id: 'hist-seg', text: '历史思考', done: true, startedAt: 0, durMs: 0 })],
        thinkText: '历史思考'
      })
    );
    (root.querySelector('.tstat') as HTMLElement).click();
    await flush();
    const head = root.querySelector('.tk-t') as HTMLElement;
    expect(head.textContent).toContain('思考');
    expect(head.textContent).not.toMatch(/\d+\s*秒/);
  });

  it('done 后 1 秒内手动展开，1 秒定时器不能反收回去', async () => {
    vi.useFakeTimers();
    const turn = reactive(makeTurn({ phase: 'thinking', steps: [step()], thinkText: '', thinkSegs: [] }));
    const root = await mount(turn);
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    turn.phase = 'done';
    await flush();
    vi.advanceTimersByTime(400);
    const stat = root.querySelector('.tstat') as HTMLElement;
    // 先折再展开 = 在这 1 秒窗口里用户手动选择了「展开」
    stat.click();
    await nextTick();
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    vi.advanceTimersByTime(1000);
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
  });

  it('键盘 Enter/Space 与焦点：可折叠头可聚焦，Enter 展开思考偷看行，Space 展开失败行', async () => {
    // jsdom 缺这两个布局 API；仅本用例触发 tpeek/fpeek 时需要
    if (!(Range.prototype as unknown as { getBoundingClientRect?: unknown }).getBoundingClientRect) {
      (Range.prototype as unknown as { getBoundingClientRect: () => DOMRect }).getBoundingClientRect = () =>
        ({ height: 0, top: 0, left: 0, right: 0, bottom: 0, width: 0, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect;
    }
    if (!(Element.prototype as unknown as { scrollIntoView?: unknown }).scrollIntoView) {
      (Element.prototype as unknown as { scrollIntoView: () => void }).scrollIntoView = () => undefined;
    }
    const live = await mount(makeTurn({ phase: 'thinking', steps: [], thinkText: '运行中思考摘要', thinkSegs: [] }));
    const tstat = live.querySelector('.tstat') as HTMLElement;
    expect(tstat.tagName).toBe('BUTTON');
    tstat.focus();
    expect(document.activeElement).toBe(tstat);
    tstat.click();
    await flush();
    const peek = live.querySelector('.tpeek') as HTMLElement | null;
    expect(peek).toBeTruthy();
    expect(peek!.getAttribute('role')).toBe('button');
    expect(peek!.getAttribute('tabindex')).toBe('0');
    peek!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await flush();
    expect(live.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    app?.unmount();
    host?.remove();
    const failed = await mount(
      makeTurn({ phase: 'done', steps: [step({ status: 'err', name: 'call_tool', verb: '调用工具' })], thinkText: '' })
    );
    const fpeek = failed.querySelector('.fpeekrow') as HTMLElement | null;
    expect(fpeek).toBeTruthy();
    expect(fpeek!.getAttribute('role')).toBe('button');
    expect(fpeek!.getAttribute('tabindex')).toBe('0');
    fpeek!.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', bubbles: true }));
    await flush();
    expect(failed.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
  });

  it('done 后 1 秒内响应外部展开事件（统计面板跳步骤）：也不被定时器反收', async () => {
    vi.useFakeTimers();
    const turn = reactive(makeTurn({ phase: 'thinking', steps: [step()] }));
    const root = await mount(turn);
    turn.phase = 'done';
    await flush();
    vi.advanceTimersByTime(300);
    root.querySelector('.dcs-turn')!.dispatchEvent(new CustomEvent('dcs-expand-steps'));
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    vi.advanceTimersByTime(1200);
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
  });
});
