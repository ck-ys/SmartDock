/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import { turnFixture, turnInterleavedFixture, turnLiveFixture } from '@/views/dev/galleryFixtures';
import { IC } from './icons';
import { filePanel } from './filePanel';

/**
 * 过程行时间线组件测试（2026-12-20 拍板 Q1–Q7，固定样本 = 画廊 15 项 + 9 步）：
 * - 15 项按事件先后穿插：思考 / 合并行 / 待办 / 正文 / 纯改文件 chips / 单步；
 * - 每行默认收着，点一行 1 次展开明细；失败组自动展开停在失败步骤；
 * - 运行中组行换成当前步骤写法（扫光 + 行差），底部保留「工作中」；
 * - 整轮收起只藏过程行，正文保留；思考仍单独点开；旧数据正文排最后。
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
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test', roles: [] }) }));
vi.mock('./mcpCatalog', () => ({ ensureMcpCatalog: vi.fn(), resetMcpCatalog: vi.fn(), mcpServerOf: () => '' }));
vi.mock('./favStore', () => ({
  initFavsStore: vi.fn(),
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(turn: AssistantTurn, opts: { threadId?: string; subagentMode?: boolean } = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: opts.threadId ?? 't-timeline',
        subagentMode: opts.subagentMode ?? false,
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

function txt(el: Element | null): string {
  return (el?.textContent ?? '').replace(/\s+/g, ' ').trim();
}

/** .tl 的直接子项分类（时间线条目本身，不含尾部 .proc-live） */
function tlKinds(root: HTMLElement): string[] {
  return Array.from(root.querySelector('.tl')!.children)
    .filter((el) => !el.classList.contains('proc-live'))
    .map((el) => {
      if (el.classList.contains('think')) return 'think';
      if (el.classList.contains('titem')) return 'group';
      if (el.classList.contains('trow')) return 'todo';
      if (el.classList.contains('bub')) return 'text';
      if (el.classList.contains('sr')) return 'subagent';
      if (el.classList.contains('tool') && el.classList.contains('prow-single')) return 'single';
      return 'other:' + el.className;
    });
}

function iconSvg(root: Element | null): string {
  return root?.querySelector('.prow-ic')?.innerHTML ?? '';
}

/** 图标字典里某图标的第一条 path d 值（jsdom 序列化后自闭合标签变 <path></path>，拿 path 数据对）。
 *  多审测试有效性 F11：查不到直接抛错——返回空串会让 toContain('') 恒真、图标名写错也静默通过。 */
function iconPath(name: string): string {
  const m = (IC[name] ?? '').match(/d="([^"]+)"/);
  if (!m) {
    throw new Error(`图标字典缺 ${name}`);
  }
  return m[1];
}

beforeEach(() => {
  vi.clearAllMocks();
  filePanel.state.hosted = false;
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
  filePanel.state.hosted = false;
  vi.restoreAllMocks();
});

describe('Q1–Q4/Q7：15 项固定样本按先后穿插（正文夹在过程行之间）', () => {
  it('Q9-04 时间线 13 项顺序与板面一致：思考并进工具组→待办→合并→正文→纯改文件→待办→思考并组→正文→单步→待办→合并→正文→单步读取', async () => {
    const root = await mount(turnInterleavedFixture);
    expect(tlKinds(root)).toEqual([
      'group',
      'todo',
      'group',
      'text',
      'group',
      'todo',
      'group',
      'text',
      'single',
      'todo',
      'group',
      'text',
      'single'
    ]);
    const items = Array.from(root.querySelector('.tl')!.children);
    // 1 合并 A（思考 1 并入组）：10 查 2 跑 4 改，铅笔图标，不带文件名
    expect(txt(items[0].querySelector('.prow-main'))).toBe('已查阅 10 项，已执行 2 命令，已修改 4 文件');
    expect(iconSvg(items[0])).toContain(iconPath('pencil'));
    expect(items[0].querySelector('.chips')).toBeNull();
    // 2 待办 2/7
    expect(txt(items[1].querySelector('.trow-cat'))).toBe('待办');
    expect(txt(items[1].querySelector('.trow-main'))).toContain('重出 21 张最佳方案 UI 图');
    expect(txt(items[1].querySelector('.trow-meta'))).toBe('2/7');
    // 3 合并 B：11 查 3 跑 1 改
    expect(txt(items[2].querySelector('.prow-main'))).toBe('已查阅 11 项，已执行 3 命令，已修改 1 文件');
    expect(items[2].querySelector('.chips')).toBeNull();
    // 4 正文 p1
    expect(txt(items[3])).toContain('先把改法定下来');
    // 5 纯改文件行：3 个文件名
    expect(txt(items[4].querySelector('.prow-main'))).toBe('已修改 3 文件');
    expect(Array.from(items[4].querySelectorAll('.fchip-n')).map((el) => txt(el))).toEqual([
      'guide-header.html',
      'guide-terms.html',
      'guide-best.html'
    ]);
    expect(items[4].querySelector('.fchip-more')).toBeNull();
    // 6 待办 4/7
    expect(txt(items[5].querySelector('.trow-meta'))).toBe('4/7');
    // 7 合并 D（思考 2 并入组）：3 查 3 跑 7 改
    expect(txt(items[6].querySelector('.prow-main'))).toBe('已查阅 3 项，已执行 3 命令，已修改 7 文件');
    // 8 正文 p2
    expect(txt(items[7])).toContain('正文已经全部换完');
    // 9 单步执行（Q9-01 保留命令目标）
    expect(txt(items[8].querySelector('.prow-main'))).toBe('已执行 node gate.cjs --mut break-anchor');
    // 10 待办 5/7
    expect(txt(items[9].querySelector('.trow-meta'))).toBe('5/7');
    // 11 合并 H：2 跑 1 改
    expect(txt(items[10].querySelector('.prow-main'))).toBe('已执行 2 命令，已修改 1 文件');
    // 12 正文 p3
    expect(txt(items[11])).toContain('检查已全部通过');
    // 13 单步「已读取 guide-1440-rev.png」
    expect(txt(items[12].querySelector('.prow-main'))).toBe('已读取');
    expect(txt(items[12].querySelector('.fchip-n'))).toBe('guide-1440-rev.png');
    expect(iconSvg(items[12])).toContain(iconPath('search'));
    // 不再有整轮统计行 / 中段折叠 / 另外 N 步
    expect(root.querySelector('.proc-stats')).toBeNull();
    expect(root.querySelector('.midfold')).toBeNull();
    expect(root.textContent).not.toContain('另外');
    expect(root.textContent).not.toContain('合计');
  });

  it('每段活默认各自收着（aria-expanded=false，不渲染明细）', async () => {
    const root = await mount(turnInterleavedFixture);
    expect(root.querySelectorAll('.prow-detail')).toHaveLength(0);
    const prows = Array.from(root.querySelectorAll('.titem > .prow')) as HTMLElement[];
    expect(prows).toHaveLength(5);
    for (const p of prows) {
      expect(p.getAttribute('aria-expanded')).toBe('false');
    }
  });

  it('点一行 1 次原地展开全部明细（16 步的 A 组 + 组内思考项），再点收回', async () => {
    const root = await mount(turnInterleavedFixture);
    const groupA = root.querySelectorAll('.titem')[0];
    const head = groupA.querySelector('.prow') as HTMLElement;
    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('true');
    const detail = groupA.querySelector('.prow-detail') as HTMLElement;
    expect(detail).toBeTruthy();
    // Q9-04：思考项是组内 button.kid.kthink；工具步仍 16 个
    expect(detail.querySelectorAll('.kid[data-step-id]')).toHaveLength(16);
    const thinkKid = detail.querySelector('.kid.kthink') as HTMLElement;
    expect(thinkKid.tagName).toBe('BUTTON');
    expect(thinkKid.getAttribute('aria-expanded')).toBe('false');
    expect(txt(thinkKid)).toContain('思考 持续了 6 秒');
    thinkKid.click();
    await flush();
    expect(thinkKid.getAttribute('aria-expanded')).toBe('true');
    expect(txt(detail.querySelector('.kid-det'))).toContain('先确认范围与要改的图，再逐节动手。');
    expect(txt(head.querySelector('.prow-main'))).toBe('已查阅 10 项，已执行 2 命令，已修改 4 文件');
    // 明细里第 1 步：已读取 + 文件 chip
    const first = detail.querySelector('.kid[data-step-id="a-r0"]') as HTMLElement;
    expect(txt(first.querySelector('.kv'))).toBe('已读取');
    expect(txt(first.querySelector('.fchip-n'))).toBe('guide.md');
    // 明细里执行步骤：terminal 图标 + 等宽命令
    const execKid = detail.querySelector('.kid code.kc');
    expect(txt(execKid)).toBe('node gate.cjs --vw 1440');
    // 再点收回
    head.click();
    await flush();
    expect(groupA.querySelector('.prow-detail')).toBeNull();
    expect(head.getAttribute('aria-expanded')).toBe('false');
  });

  it('纯改文件行 chips：桌面点文件名打开右栏预览且不触发展开；混合行不显示 chips', async () => {
    filePanel.state.hosted = true;
    const spy = vi.spyOn(filePanel, 'openSaved').mockImplementation(() => undefined);
    const root = await mount(turnInterleavedFixture);
    const pure = root.querySelectorAll('.titem')[2];
    const chip = pure.querySelector('.fchip-n') as HTMLElement;
    expect(chip.getAttribute('role')).toBe('link');
    expect(chip.getAttribute('tabindex')).toBe('0');
    chip.click();
    await flush();
    expect(spy).toHaveBeenCalledWith({ path: 'guide-header.html', version: null });
    expect(pure.querySelector('.prow-detail')).toBeNull();
    expect(pure.querySelector('.prow')!.getAttribute('aria-expanded')).toBe('false');
  });

  it('390 手机档：chips 只展示不绑定打开（无 role=link，点了不调右栏）', async () => {
    filePanel.state.hosted = true;
    const spy = vi.spyOn(filePanel, 'openSaved').mockImplementation(() => undefined);
    const orig = window.matchMedia;
    window.matchMedia = ((q: string) => ({
      matches: q.includes('max-width: 430px'),
      media: q,
      onchange: null,
      addListener: () => undefined,
      removeListener: () => undefined,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      dispatchEvent: () => false
    })) as unknown as typeof window.matchMedia;
    try {
      const root = await mount(turnInterleavedFixture);
      const chip = root.querySelectorAll('.titem')[2].querySelector('.fchip-n') as HTMLElement;
      expect(chip.getAttribute('role')).toBeNull();
      expect(chip.getAttribute('tabindex')).toBeNull();
      chip.click();
      await flush();
      expect(spy).not.toHaveBeenCalled();
    } finally {
      window.matchMedia = orig;
    }
  });

  it('整轮收起（点状态条）只藏过程行与思考/待办，3 段正文仍保留；再点恢复', async () => {
    const root = await mount(turnInterleavedFixture);
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(root.querySelectorAll('.bub')).toHaveLength(3);
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('1');
    expect(root.querySelectorAll('.think')).toHaveLength(0);
    expect(root.querySelectorAll('.prow')).toHaveLength(0);
    expect(root.querySelectorAll('.trow')).toHaveLength(0);
    expect(root.querySelectorAll('.prow-single')).toHaveLength(0);
    expect(root.querySelectorAll('.bub')).toHaveLength(3);
    expect(txt(root.querySelector('.bub'))).toContain('先把改法定下来');
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    // Q9-04：两段思考都并进了工具组，顶层不再有独立 .think
    expect(root.querySelectorAll('.think')).toHaveLength(0);
    expect(root.querySelectorAll('.titem')).toHaveLength(5);
  });

  it('思考行单独一行（无工具/正文断开时）：默认不展开正文，点「思考」标题才出内容（aria-expanded 联动）', async () => {
    const turn: AssistantTurn = {
      ...turnInterleavedFixture,
      steps: [],
      thinkSegs: [turnInterleavedFixture.thinkSegs[0]],
      thinkText: turnInterleavedFixture.thinkSegs[0].text,
      textSegs: [],
      toolCalls: 0,
      bufText: '',
      shownLen: 0,
      answerHtml: ''
    };
    const root = await mount(turn);
    expect(root.querySelectorAll('.think')).toHaveLength(1);
    expect(root.querySelectorAll('.tk-b')).toHaveLength(0);
    const head = root.querySelector('.tk-h') as HTMLElement;
    expect(head.getAttribute('role')).toBe('button');
    expect(head.getAttribute('aria-expanded')).toBe('false');
    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('true');
    expect(txt(root.querySelector('.tk-b'))).toBe('先确认范围与要改的图，再逐节动手。');
  });

  it('外部跳步骤（dcs-expand-row）：展开包含该步的组并定位到 .kid', async () => {
    const root = await mount(turnInterleavedFixture);
    root.querySelector('.dcs-turn')!.dispatchEvent(new CustomEvent('dcs-expand-row', { detail: { stepId: 'a-r0' } }));
    await flush();
    const groupA = root.querySelectorAll('.titem')[0];
    expect(groupA.querySelector('.prow')!.getAttribute('aria-expanded')).toBe('true');
    expect(groupA.querySelector('.kid[data-step-id="a-r0"]')).toBeTruthy();
  });
});

describe('Q5-1：失败行红字「N 步失败」+ 自动展开停在失败步骤', () => {
  it('9 步样例：含 2 步失败的混合组 → 默认自动展开，失败步骤标红，失败计入统计并单列「其中失败」', async () => {
    const root = await mount(turnFixture);
    const groups = root.querySelectorAll('.titem');
    const group = groups[1] as HTMLElement; // 第 1 组是查阅/执行组（思考并入），第 2 组是改文件组（含失败）
    expect(group).toBeTruthy();
    const head = group.querySelector('.prow') as HTMLElement;
    // 失败组默认已自动展开（Q5-1），用户可手动收起
    expect(head.getAttribute('aria-expanded')).toBe('true');
    const detail = group.querySelector('.prow-detail') as HTMLElement;
    expect(detail).toBeTruthy();
    // 改文件 4 步 + 末尾查询审计失败步：相邻普通工具并成一行（5 步），含 2 步失败
    expect(detail.querySelectorAll('.kid[data-step-id]')).toHaveLength(5);
    const failedKids = Array.from(detail.querySelectorAll('.kid.kfail')) as HTMLElement[];
    expect(failedKids.map((el) => el.getAttribute('data-step-id'))).toEqual(['s-5d', 's-6']);
    expect(txt(failedKids[0].querySelector('.kerr'))).toContain('磁盘配额已满');
    expect(txt(failedKids[1].querySelector('.kerr'))).toContain('权限不足');
    // 统计行（Q9-05）：失败写入不增加修改文件数（成功写去重后 weekly-report + meeting = 2 文件）；
    // 失败查阅计入「已查阅 1 项」，失败总数单列「其中失败 2」，不再另挂旧 .prow-fail
    expect(txt(head.querySelector('.prow-main'))).toBe('已查阅 1 项，已修改 2 文件，其中失败 2');
    expect(head.querySelector('.prow-fail')).toBeNull();
    // 混了查询步的组不是纯改文件行：不列文件名（Q3-1 只有纯改文件行才列）
    expect(head.querySelector('.chips')).toBeNull();
    // 另一组（非失败）保持收起
    const other = groups[0] as HTMLElement;
    expect(other.querySelector('.prow-detail')).toBeNull();
  });

  it('失败组用户手动收起后不被再次强开（相位变化触发 watch 重算也不强开）', async () => {
    const turn = reactive({ ...turnFixture });
    const root = await mount(turn);
    const head = root.querySelectorAll('.titem')[1].querySelector('.prow') as HTMLElement;
    expect(head.getAttribute('aria-expanded')).toBe('true');
    head.click();
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelector('.prow-detail')).toBeNull();
    // 真正触发 watch 重算（phase done → stopped 仍是终态）：一次性守卫应拦住二次强开
    turn.phase = 'stopped';
    await flush();
    expect(head.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelector('.prow-detail')).toBeNull();
  });

  it('多审 P2-2：历史回放挂载只自动展开不抢滚动；直播中转失败且失败行在视口内才滚动定位', async () => {
    const origScroll = Element.prototype.scrollIntoView;
    const origRect = Element.prototype.getBoundingClientRect;
    const scrollSpy = vi.fn();
    (Element.prototype as unknown as { scrollIntoView: unknown }).scrollIntoView = scrollSpy;
    (Element.prototype as unknown as { getBoundingClientRect: unknown }).getBoundingClientRect = () =>
      ({ top: 100, bottom: 140, left: 0, right: 100, width: 100, height: 40, x: 0, y: 100, toJSON: () => ({}) }) as DOMRect;
    try {
      const history = await mount(turnFixture);
      await flush();
      const failedGroup = history.querySelectorAll('.titem')[1] as HTMLElement;
      expect(failedGroup.querySelector('.prow')!.getAttribute('aria-expanded')).toBe('true');
      expect(scrollSpy).not.toHaveBeenCalled();
      app?.unmount();
      host?.remove();
      scrollSpy.mockClear();

      const lateStep: AssistantStep = {
        id: 'late-err',
        name: 'execute',
        verb: '执行命令',
        argsText: '{"command":"node x.cjs"}',
        brief: '',
        resultFull: '',
        status: 'run',
        startedAt: 0,
        durMs: 0,
        seq: 1
      };
      const liveTurn: AssistantTurn = reactive({
        ...turnFixture,
        phase: 'acting',
        steps: [lateStep],
        thinkSegs: [],
        thinkText: '',
        textSegs: [],
        bufText: '',
        shownLen: 0,
        answerHtml: '',
        toolCalls: 1
      });
      const liveRoot = await mount(liveTurn);
      expect(scrollSpy).not.toHaveBeenCalled();
      liveTurn.steps[0].status = 'err';
      liveTurn.steps[0].resultFull = '{"error":"boom"}';
      liveTurn.phase = 'done';
      await flush();
      expect(liveRoot.querySelector('.prow-single.st-err .s-det')).toBeTruthy();
      expect(scrollSpy).toHaveBeenCalled();
    } finally {
      (Element.prototype as unknown as { scrollIntoView: unknown }).scrollIntoView = origScroll;
      (Element.prototype as unknown as { getBoundingClientRect: unknown }).getBoundingClientRect = origRect;
    }
  });

  it('Q9-25：失败行在视口外（用户上滚阅读）时自动展开不抢滚动', async () => {
    const origScroll = Element.prototype.scrollIntoView;
    const origRect = Element.prototype.getBoundingClientRect;
    const scrollSpy = vi.fn();
    (Element.prototype as unknown as { scrollIntoView: unknown }).scrollIntoView = scrollSpy;
    // 视口外（top 远超窗口底部）
    (Element.prototype as unknown as { getBoundingClientRect: unknown }).getBoundingClientRect = () =>
      ({ top: 4000, bottom: 4040, left: 0, right: 100, width: 100, height: 40, x: 0, y: 4000, toJSON: () => ({}) }) as DOMRect;
    try {
      const liveStep: AssistantStep = {
        id: 'off-err',
        name: 'execute',
        verb: '执行命令',
        argsText: '{"command":"node x.cjs"}',
        brief: '',
        resultFull: '',
        status: 'run',
        startedAt: 0,
        durMs: 0,
        seq: 1
      };
      const liveTurn = reactive<AssistantTurn>({
        ...turnFixture,
        phase: 'acting',
        steps: [liveStep],
        thinkSegs: [],
        thinkText: '',
        textSegs: [],
        bufText: '',
        shownLen: 0,
        answerHtml: '',
        toolCalls: 1
      });
      await mount(liveTurn);
      liveTurn.steps[0].status = 'err';
      liveTurn.steps[0].resultFull = '{"error":"boom"}';
      liveTurn.phase = 'done';
      await flush();
      // 自动展开照常发生，但不滚走用户视口
      expect(host?.querySelector('.prow-single.st-err .s-det')).toBeTruthy();
      expect(scrollSpy).not.toHaveBeenCalled();
    } finally {
      (Element.prototype as unknown as { scrollIntoView: unknown }).scrollIntoView = origScroll;
      (Element.prototype as unknown as { getBoundingClientRect: unknown }).getBoundingClientRect = origRect;
    }
  });

  it('DSFlash D-07：失败 exec 的摘要与错误正文解析 stderr/退出码，不直出原始 JSON（原文留在调用详情）', async () => {
    const rawJson = JSON.stringify({
      stdout: '',
      stderr: 'cat: /workspace/missing.txt: No such file or directory',
      exitCode: 1
    });
    const execErr: AssistantStep = {
      id: 'exec-json-err',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'cat /workspace/missing.txt' }),
      brief: rawJson,
      resultFull: rawJson,
      status: 'err',
      startedAt: 0,
      durMs: 10,
      seq: 1
    };
    const turn: AssistantTurn = {
      ...turnFixture,
      phase: 'done',
      steps: [execErr],
      thinkSegs: [],
      thinkText: '',
      textSegs: [],
      bufText: '',
      shownLen: 0,
      streamDone: true,
      answerHtml: '',
      toolCalls: 1
    };
    const root = await mount(turn);
    const single = root.querySelector('.prow-single') as HTMLElement;
    // 失败行默认自动展开
    expect(single.classList.contains('is-open')).toBe(true);
    const why = txt(single.querySelector('.s-why'));
    expect(why).toContain('cat: /workspace/missing.txt');
    expect(why).not.toContain('{"stdout"');
    expect(single.querySelector('.failword')!.getAttribute('title')).toContain('退出码 1');
    const errText = txt(single.querySelector('.sd-err .sd-t'));
    expect(errText).toContain('cat: /workspace/missing.txt');
    expect(errText).toContain('退出码 1');
    expect(errText).not.toContain('{"stdout"');
    // 原始 JSON 仍保留在「查看调用详情」
    expect(txt(single.querySelector('.sd-raw pre'))).toContain('"exitCode":1');
  });

  it('全失败纯改文件组：不渲染空 chips，标题不退回「工具」', async () => {
    const failedEdit = (id: string, path: string, seq: number): AssistantStep => ({
      id,
      name: 'edit_file',
      verb: '编辑',
      argsText: JSON.stringify({ path }),
      brief: '',
      resultFull: JSON.stringify({ error: '权限不足' }),
      status: 'err',
      startedAt: 0,
      durMs: 10,
      seq
    });
    const turn: AssistantTurn = {
      ...turnFixture,
      phase: 'done',
      thinkSegs: [],
      thinkText: '',
      steps: [failedEdit('fe-1', 'a.ts', 1), failedEdit('fe-2', 'b.ts', 2)],
      textSegs: [],
      bufText: '',
      shownLen: 0,
      streamDone: true,
      answerHtml: '',
      toolCalls: 2
    };
    const root = await mount(turn);
    const head = root.querySelector('.prow') as HTMLElement;
    expect(txt(head.querySelector('.prow-main'))).toBe('已修改 0 文件，其中失败 2');
    expect(head.querySelector('.prow-fail')).toBeNull();
    expect(head.querySelector('.chips')).toBeNull();
  });
});

describe('Q6-1：干活进行中行换成当前步骤写法 + 扫光 + 底部工作中', () => {
  it('最下面运行中组行：扫光「修改 zh-CN.ts」+ 行差 +12 −3，无「已」无「· N 项」；底部保留工作中', async () => {
    const root = await mount(turnLiveFixture);
    const groups = root.querySelectorAll('.titem');
    const last = groups[groups.length - 1] as HTMLElement;
    const head = last.querySelector('.prow') as HTMLElement;
    expect(head.getAttribute('aria-expanded')).toBe('false');
    const shimmer = head.querySelector('.shimmer') as HTMLElement;
    expect(shimmer).toBeTruthy();
    expect(txt(shimmer)).toBe('修改 zh-CN.ts');
    expect(txt(head.querySelector('.prow-main'))).not.toContain('已');
    expect(txt(head)).not.toContain('项');
    expect(txt(head.querySelector('.kdiff .add'))).toBe('+12');
    expect(txt(head.querySelector('.kdiff .del'))).toBe('−3');
    expect(last.querySelector('.prow-detail')).toBeNull();
    const liveLine = root.querySelector('.proc-live') as HTMLElement;
    expect(liveLine).toBeTruthy();
    expect(txt(liveLine)).toMatch(/^工作中 \d+ 分 \d+ 秒$/);
    // 前面已完成的组仍是统计行（带「已」）
    const first = groups[0].querySelector('.prow-main');
    expect(txt(first)).toContain('已查阅 10 项');
  });

  it('运行中展开该组：行头切回统计（无「已」），明细里运行步仍显示', async () => {
    const root = await mount(turnLiveFixture);
    const groups = root.querySelectorAll('.titem');
    const last = groups[groups.length - 1] as HTMLElement;
    const head = last.querySelector('.prow') as HTMLElement;
    head.click();
    await flush();
    expect(last.querySelectorAll('.prow-detail .kid')).toHaveLength(3);
    expect(txt(head.querySelector('.prow-main'))).toBe('执行 2 命令，修改 1 文件');
    expect(txt(head)).not.toContain('已');
    expect(last.querySelector('.kid.st-run')).toBeTruthy();
  });

  it('运行中单步文件行也走当前步骤写法：扫光「修改 zh-CN.ts」+ 行差（不显示「已编辑」）', async () => {
    const runEdit: AssistantStep = {
      id: 'run-edit-1',
      name: 'edit_file',
      verb: '编辑',
      argsText: JSON.stringify({ path: 'zh-CN.ts', old_text: 'a\nb', new_text: 'a\nc\nd' }),
      brief: '',
      resultFull: '',
      status: 'run',
      startedAt: 0,
      durMs: 0,
      seq: 1
    };
    const turn: AssistantTurn = {
      ...turnFixture,
      phase: 'acting',
      steps: [runEdit],
      thinkSegs: [],
      thinkText: '',
      textSegs: [],
      bufText: '',
      shownLen: 0,
      streamDone: false,
      answerHtml: '',
      toolCalls: 1
    };
    const root = await mount(turn);
    const single = root.querySelector('.prow-single') as HTMLElement;
    expect(single).toBeTruthy();
    const sh = single.querySelector('.shimmer.prow-main') as HTMLElement;
    expect(sh).toBeTruthy();
    expect(txt(sh)).toBe('修改 zh-CN.ts');
    expect(txt(single.querySelector('.kdiff .add'))).toBe('+2');
    expect(txt(single.querySelector('.kdiff .del'))).toBe('−1');
    expect(txt(single)).not.toContain('已编辑');
  });
});

describe('Q3-1 手机档文件 chips：≤430px 只留 1 个文件名，其余折 +N', () => {
  it('390 宽度下纯改文件行显示 1 个 chip + 「+2」', async () => {
    const orig = window.matchMedia;
    (window as unknown as { matchMedia: unknown }).matchMedia = (q: string) => ({
      matches: q.includes('max-width: 430px'),
      media: q,
      onchange: null,
      addListener: () => undefined,
      removeListener: () => undefined,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      dispatchEvent: () => false
    });
    try {
      const root = await mount(turnInterleavedFixture);
      // 纯改文件组在 .titem 里仍排第 3（A/B/C/D/H）
      const pure = root.querySelectorAll('.titem')[2] as HTMLElement;
      expect(Array.from(pure.querySelectorAll('.fchip-n')).map((el) => txt(el))).toEqual(['guide-header.html']);
      expect(txt(pure.querySelector('.fchip-more'))).toBe('+2');
    } finally {
      (window as unknown as { matchMedia: unknown }).matchMedia = orig;
    }
  });
});

describe('多审 P1-1：非直播相位（停止/等待确认/历史）不再显示运行中', () => {
  it('单步执行成功画终端图标、失败画圆叉（DOM 行为，不只源码文本守卫）', async () => {
    const execOk: AssistantStep = {
      id: 'exec-ok-1',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node gate.cjs --all' }),
      brief: 'ok',
      resultFull: '{"ok":true}',
      status: 'ok',
      startedAt: 0,
      durMs: 10,
      seq: 1
    };
    const okRoot = await mount({ ...turnFixture, phase: 'done', steps: [execOk], thinkSegs: [], thinkText: '', textSegs: [], bufText: '', shownLen: 0, answerHtml: '', toolCalls: 1 });
    expect(iconSvg(okRoot.querySelector('.prow-single'))).toContain(iconPath('terminal'));

    app?.unmount();
    host?.remove();
    const execErr: AssistantStep = { ...execOk, id: 'exec-err-1', status: 'err', resultFull: '{"error":"boom"}' };
    const errRoot = await mount({ ...turnFixture, phase: 'done', steps: [execErr], thinkSegs: [], thinkText: '', textSegs: [], bufText: '', shownLen: 0, answerHtml: '', toolCalls: 1 });
    expect(iconSvg(errRoot.querySelector('.prow-single'))).toContain(iconPath('circle-x'));
    expect(iconSvg(errRoot.querySelector('.prow-single'))).not.toContain(iconPath('terminal'));
  });

  it('stopped 回合里 status=run 的组：无扫光无转圈，组行显示中性当前步骤 +「已停止」', async () => {
    const stopped: AssistantTurn = { ...turnLiveFixture, phase: 'stopped' };
    const root = await mount(stopped);
    expect(root.querySelector('.shimmer')).toBeNull();
    expect(root.querySelector('.spin')).toBeNull();
    const groups = root.querySelectorAll('.titem');
    const last = groups[groups.length - 1] as HTMLElement;
    const main = txt(last.querySelector('.prow-main'));
    expect(main).toBe('修改 zh-CN.ts');
    expect(main).not.toContain('已');
    expect(txt(last.querySelector('.prow-state'))).toBe('已停止');
  });

  it('waiting 回合的单步运行中命令：无转圈无扫光，显示中性「执行 <命令>」', async () => {
    const runExec: AssistantStep = {
      id: 'wait-exec-1',
      name: 'execute',
      verb: '执行命令',
      argsText: JSON.stringify({ command: 'node gate.cjs --all' }),
      brief: '',
      resultFull: '',
      status: 'run',
      startedAt: 0,
      durMs: 0,
      seq: 1
    };
    const turn: AssistantTurn = {
      ...turnFixture,
      phase: 'waiting',
      steps: [runExec],
      thinkSegs: [],
      thinkText: '',
      textSegs: [],
      bufText: '',
      shownLen: 0,
      streamDone: true,
      answerHtml: '',
      toolCalls: 1
    };
    const root = await mount(turn);
    expect(root.querySelector('.shimmer')).toBeNull();
    expect(root.querySelector('.spin')).toBeNull();
    const single = root.querySelector('.prow-single') as HTMLElement;
    expect(single).toBeTruthy();
    expect(txt(single.querySelector('.prow-main'))).toBe('执行 node gate.cjs --all');
    expect(txt(single.querySelector('.prow-state'))).toBe('等待中');
    expect(txt(single)).not.toContain('已执行');
  });
});

describe('旧数据兜底与子智能体行', () => {
  it('老数据没有 textSegs：正文合成一段排在所有过程行之后', async () => {
    const steps: AssistantStep[] = [
      { id: 'l1', name: 'read_file', verb: '读文件', argsText: '{"path":"a.md"}', brief: '', resultFull: '{"ok":true,"path":"a.md"}', status: 'ok', startedAt: 0, durMs: 1, seq: 1 },
      { id: 'l2', name: 'read_file', verb: '读文件', argsText: '{"path":"b.md"}', brief: '', resultFull: '{"ok":true,"path":"b.md"}', status: 'ok', startedAt: 0, durMs: 1, seq: 2 }
    ];
    const legacy: AssistantTurn = {
      ...turnFixture,
      phase: 'done',
      thinkSegs: [],
      thinkText: '',
      steps,
      textSegs: [],
      bufText: '老数据正文',
      shownLen: 5,
      streamDone: true,
      answerHtml: '<p>老数据正文</p>',
      toolCalls: 2
    };
    const root = await mount(legacy);
    expect(tlKinds(root)).toEqual(['group', 'text']);
    expect(txt(root.querySelector('.bub'))).toContain('老数据正文');
  });

  it('子智能体摘要行按 seq 进时间线，整轮收起时仍保留', async () => {
    const dispatch: AssistantStep = {
      id: 'd1',
      name: 'dispatch_subagent',
      verb: '派活',
      argsText: JSON.stringify({ name: '查数', task: '查一下本周新增' }),
      brief: '',
      resultFull: JSON.stringify({ status: 'DONE', runId: 'r1', name: '查数', resultSummary: '查到 12 条新增' }),
      status: 'ok',
      startedAt: 0,
      durMs: 1,
      seq: 2
    };
    const turn: AssistantTurn = {
      ...turnFixture,
      phase: 'done',
      thinkSegs: [],
      thinkText: '',
      steps: [dispatch],
      textSegs: [{ id: 'tx-1', text: '查到 12 条', seq: 3, done: true }],
      bufText: '查到 12 条',
      shownLen: 6,
      answerHtml: '<p>查到 12 条</p>',
      toolCalls: 1
    };
    const root = await mount(turn, { subagentMode: true });
    expect(tlKinds(root)).toEqual(['subagent', 'text']); // 排序按 seq：dispatch seq 2 在 text seq 3 前
    expect(root.querySelector('.sr')).toBeTruthy();
    // 多审 P2-6：整轮收起藏不了子智能体摘要 → 只有子智能体+正文时状态条不是可点的假按钮
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(stat.tagName).not.toBe('BUTTON');
    expect(stat.getAttribute('aria-expanded')).toBeNull();
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('0');
    expect(root.querySelector('.sr')).toBeTruthy();
    expect(root.querySelector('.bub')).toBeTruthy();
  });

  it('子智能体 + 普通过程行：状态条仍是按钮，收起藏普通过程行但保留子智能体摘要与正文', async () => {
    const dispatch: AssistantStep = {
      id: 'd2',
      name: 'dispatch_subagent',
      verb: '派活',
      argsText: JSON.stringify({ name: '查数', task: '查一下' }),
      brief: '',
      resultFull: JSON.stringify({ status: 'DONE', runId: 'r2', name: '查数', resultSummary: '查到 3 条' }),
      status: 'ok',
      startedAt: 0,
      durMs: 1,
      seq: 1
    };
    const read: AssistantStep = {
      id: 'rd-1',
      name: 'read_file',
      verb: '读文件',
      argsText: JSON.stringify({ path: 'a.md' }),
      brief: '',
      resultFull: '{"ok":true,"path":"a.md"}',
      status: 'ok',
      startedAt: 0,
      durMs: 1,
      seq: 2
    };
    const turn: AssistantTurn = {
      ...turnFixture,
      phase: 'done',
      thinkSegs: [],
      thinkText: '',
      steps: [dispatch, read],
      textSegs: [{ id: 'tx-1', text: '查到了', seq: 3, done: true }],
      bufText: '查到了',
      shownLen: 3,
      answerHtml: '<p>查到了</p>',
      toolCalls: 2
    };
    const root = await mount(turn, { subagentMode: true });
    const stat = root.querySelector('.tstat') as HTMLElement;
    expect(stat.tagName).toBe('BUTTON');
    stat.click();
    await flush();
    expect(root.querySelector('.dcs-turn')!.getAttribute('data-folded')).toBe('1');
    expect(root.querySelector('.sr')).toBeTruthy();
    expect(root.querySelector('.bub')).toBeTruthy();
    expect(root.querySelector('.prow-single')).toBeNull();
  });
});
