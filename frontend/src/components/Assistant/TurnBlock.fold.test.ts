/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick, reactive, type App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn, ThinkSeg } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';

/**
 * 过程行时间线折叠（2026-12-20 拍板 Q1-1 取代 2026-12-15 Q9 的「干完 1 秒自动收起」）：
 * 1) 空过程不是假按钮：无 aria-expanded / title / 箭头，点击无反应；
 * 2) 默认展开（folded=false），点状态条只整轮收起过程行，正文保留；只有思考段时思考正文仍要单独点开；
 * 3) 干完不再自动收起；外部展开事件（统计面板跳步骤）把整轮展开。
 * 旧断言 `.proc-wrap` / `.tpeek` / `.fpeekrow` 随 Q1/Q5 结构替换删除：不再有整块折叠偷看行。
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

async function mount(turn: AssistantTurn, threadId = 't-fold'): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId,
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

describe('过程行时间线折叠头', () => {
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
    expect(root.querySelector('.tl')).toBeTruthy();
    expect(root.querySelector('.tl')!.textContent).not.toContain('工作中');
  });

  it('只有思考段时：默认不收起；点状态条整轮收起过程行，思考正文仍要单独点开；不显示「还有约 N 字」', async () => {
    const root = await mount(
      makeTurn({
        phase: 'done',
        steps: [],
        thinkSegs: [thinkSeg({ id: 'only-think', text: '规则：只有思考也要点开看正文', done: true, durMs: 2000 })],
        thinkText: '规则：只有思考也要点开看正文'
      })
    );
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    expect(root.textContent).not.toContain('还有约');
    expect(root.querySelector('.tk-more')).toBeNull();
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(stat.tagName).toBe('BUTTON');
    // 点状态条整轮收起：过程行藏起来，正文段仍保留
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('1');
    expect(root.querySelector('.think')).toBeNull();
    // 再点展开
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    // 点「已处理」不自动展开全部思考正文（ZCode 没有这种自动摊开）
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
        textSegs: [],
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
    const head = root.querySelector('.tk-t') as HTMLElement;
    expect(head).toBeTruthy();
    expect(head.textContent).toContain('思考');
    expect(head.textContent).not.toMatch(/\d+\s*秒/);
  });

  it('干完后不再自动收起（Q1-1）：phase 从 thinking 变 done 后仍展开，1 秒后也不变', async () => {
    vi.useFakeTimers();
    const turn = reactive(makeTurn({ phase: 'thinking', steps: [step()], thinkText: '', thinkSegs: [] }));
    const root = await mount(turn);
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    turn.phase = 'done';
    await flush();
    vi.advanceTimersByTime(400);
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    vi.advanceTimersByTime(2000);
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
  });

  it('键盘与焦点：状态条可聚焦；思考标题 Enter 展开正文；失败步骤标红、自动展开且行按钮可键盘聚焦', async () => {
    if (!(Element.prototype as unknown as { scrollIntoView?: unknown }).scrollIntoView) {
      (Element.prototype as unknown as { scrollIntoView: () => void }).scrollIntoView = () => undefined;
    }
    // 思考块开合按会话记忆（thinkOpenByThread 模块级）：用独立 threadId，避免前序用例的会话记忆串进来
    const live = await mount(
      makeTurn({
        phase: 'thinking',
        steps: [],
        thinkText: '运行中思考摘要',
        thinkSegs: [thinkSeg({ id: 'live-seg', text: '运行中思考摘要', done: false })]
      }),
      't-fold-kbd'
    );
    const tstat = live.querySelector('.tstat') as HTMLElement;
    expect(tstat.tagName).toBe('BUTTON');
    tstat.focus();
    expect(document.activeElement).toBe(tstat);
    const tkHead = live.querySelector('.tk-h') as HTMLElement;
    expect(tkHead.getAttribute('role')).toBe('button');
    expect(tkHead.getAttribute('tabindex')).toBe('0');
    tkHead.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await flush();
    expect(live.querySelector('.tk-b')).toBeTruthy();
    app?.unmount();
    host?.remove();
    const failed = await mount(
      makeTurn({ phase: 'done', steps: [step({ status: 'err', name: 'call_tool', verb: '调用工具' })], thinkText: '' }),
      't-fold-kbd-2'
    );
    const single = failed.querySelector('.prow-single.st-err') as HTMLElement | null;
    expect(single).toBeTruthy();
    // Q5-1：单步失败行也自动展开明细（停在失败这一步）
    expect(single!.querySelector('.s-det')).toBeTruthy();
    const prowBtn = single!.querySelector('.prow') as HTMLElement | null;
    expect(prowBtn?.tagName).toBe('BUTTON');
    prowBtn!.click();
    await flush();
    expect(single!.querySelector('.s-det')).toBeNull();
    prowBtn!.click();
    await flush();
    expect(single!.querySelector('.s-det')).toBeTruthy();
    const failword = single!.querySelector('.failword') as HTMLElement | null;
    expect(failword).toBeTruthy();
    expect(failword!.getAttribute('role')).toBe('button');
    expect(failword!.getAttribute('tabindex')).toBe('0');
  });

  it('外部展开事件（统计面板跳步骤 dcs-expand-steps）：收起态整轮展开且不会被定时器反收', async () => {
    vi.useFakeTimers();
    const turn = reactive(makeTurn({ phase: 'thinking', steps: [step()] }));
    const root = await mount(turn);
    turn.phase = 'done';
    await flush();
    // 先点状态条整轮收起（data-folded=1），否则「默认就是展开态」会让断言恒真（多审测试有效性 F6）
    (root.querySelector('.tstat') as HTMLElement).click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('1');
    vi.advanceTimersByTime(300);
    root.querySelector('.dcs-turn')!.dispatchEvent(new CustomEvent('dcs-expand-steps'));
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    expect(root.querySelector('.prow')).toBeTruthy();
    vi.advanceTimersByTime(1200);
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
  });

  it('展开态状态条不吸顶：tstat 规则里不得写 position: sticky（滚出回合时会浮在顶部盖住追问）', () => {
    const src = fs.readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), 'TurnBlock.vue'), 'utf8');
    const style = src.slice(src.indexOf('<style'));
    const stickyTstat = /[^{}]*\.tstat[^{}]*\{[^}]*position\s*:\s*sticky/s;
    expect(style).not.toMatch(stickyTstat);
  });
});
