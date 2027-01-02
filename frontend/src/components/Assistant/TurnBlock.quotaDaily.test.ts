/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantTurn } from './useAssistant';
import { turnFixture } from '@/views/dev/galleryFixtures';

const userState = vi.hoisted(() => ({ roles: [] as string[] }));

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>();
  return {
    ...actual,
    ElMessage: Object.assign(vi.fn(), { success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }),
    ElMessageBox: { ...actual.ElMessageBox, confirm: vi.fn(() => Promise.resolve()) }
  };
});
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  getWorkspaceFileContent: vi.fn(),
  listWorkspaceFileVersions: vi.fn(),
  restoreWorkspaceFile: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/blockedCapability', () => ({
  reportBlockedCapabilityNeed: vi.fn()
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
vi.mock('@/store/modules/user', () => ({ useUserStore: () => userState }));
vi.mock('./mcpCatalog', () => ({
  ensureMcpCatalog: vi.fn(),
  resetMcpCatalog: vi.fn(),
  mcpServerOf: () => ''
}));
vi.mock('./favStore', () => ({
  initFavsStore: vi.fn(),
  initFavsScope: vi.fn(),
  reloadFavs: vi.fn(),
  useFavs: () => ({ has: () => false, add: () => false, remove: () => false })
}));

function quotaTurn(over: Partial<AssistantTurn> = {}): AssistantTurn {
  return {
    ...turnFixture,
    id: 'turn-quota-daily',
    question: '请用大白话解释高血压是什么、为什么需要长期管理',
    phase: 'error',
    bufText: '',
    shownLen: 0,
    answerHtml: '',
    textSegs: [],
    steps: [],
    toolCalls: 0,
    thinkSegs: [],
    thinkText: '',
    thinkDone: true,
    thinkActive: false,
    errorMsg: '这个模型今天的免费次数已用完，明天恢复',
    errorCode: 'quota_daily',
    issueCode: 'quota_daily',
    issueDetail: 'OpenRouter 429 free-models-per-day',
    durMs: 0,
    ...over
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

type Emitted = Record<string, unknown[][]>;

async function mount(
  turn: AssistantTurn,
  props: Record<string, unknown> = {}
): Promise<{ root: HTMLElement; emitted: Emitted }> {
  host = document.createElement('div');
  document.body.appendChild(host);
  const emitted: Emitted = {};
  const on = (name: string) => (...args: unknown[]) => {
    (emitted[name] ||= []).push(args);
  };
  app = createApp({
    render: () =>
      h(TurnBlock, {
        turn,
        now: Date.now(),
        threadId: 't-quota-daily',
        autoLoadDiffs: false,
        onResendRun: on('resend-run'),
        onOpenModelPicker: on('open-model-picker'),
        onRetryWithDefault: on('retry-with-default'),
        ...props
      })
  });
  app.component('el-popover', {
    name: 'ElPopover',
    setup(_props: unknown, { slots }: { slots: { default?: () => unknown } }) {
      return () => h('div', slots.default ? slots.default() : []);
    }
  });
  app.mount(host);
  await flush();
  return { root: host, emitted };
}

function buttonByText(root: HTMLElement, text: string): HTMLButtonElement | undefined {
  return Array.from(root.querySelectorAll('button')).find((b) => (b.textContent || '').trim() === text) as
    | HTMLButtonElement
    | undefined;
}

beforeEach(() => {
  userState.roles = [];
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('Q4 当天免费额度用完提示卡（TurnBlock）', () => {
  it('error + issueCode=quota_daily 空回答出三行卡：状态行/原因/等 60 秒没用/出路 + 两枚必备按钮', async () => {
    const { root } = await mount(quotaTurn());
    const stat = root.querySelector('.tstat .ts-t');
    expect(stat?.textContent).toContain('没等到回答 · 免费次数已用完');

    const card = root.querySelector('.ecard');
    expect(card).toBeTruthy();
    const text = (card?.textContent || '').replace(/\s+/g, ' ');
    expect(text).toContain('这轮没等到回答：这个模型今天的免费次数已用完（明天恢复）');
    expect(text).toContain('为什么等没用：这不是请求太快，等 60 秒再点还是失败');
    expect(text).toContain('出路：先');
    expect(text).toContain('换一个模型');
    expect(text).toContain('选好后再点');
    expect(text).not.toContain('选个别的模型');
    expect(text).not.toContain('每天 50 次');
    expect(text).not.toContain('明天 08:00');

    expect(buttonByText(root, '换一个模型')).toBeTruthy();
    expect(buttonByText(root, '再问一次')).toBeTruthy();
    // 未传入 canUseDefaultModel/currentIsDefault → 条件按钮默认不显示
    expect(buttonByText(root, '用默认模型再问一次')).toBeUndefined();
    // 普通错误卡不叠加
    expect(root.querySelectorAll('.ecard').length).toBe(1);
  });

  it('条件按钮：默认可用且当前非默认时显示；当前是默认或默认不可用时不显示', async () => {
    const shown = await mount(quotaTurn(), { canUseDefaultModel: true, currentIsDefault: false });
    expect(buttonByText(shown.root, '用默认模型再问一次')).toBeTruthy();
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    const isDefault = await mount(quotaTurn(), { canUseDefaultModel: true, currentIsDefault: true });
    expect(buttonByText(isDefault.root, '用默认模型再问一次')).toBeUndefined();
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    const unavailable = await mount(quotaTurn(), { canUseDefaultModel: false, currentIsDefault: false });
    expect(buttonByText(unavailable.root, '用默认模型再问一次')).toBeUndefined();
  });

  it('点「换一个模型」只 emit 打开选择器，不 emit resend-run', async () => {
    const { root, emitted } = await mount(quotaTurn());
    buttonByText(root, '换一个模型')?.click();
    await flush();
    expect(emitted['open-model-picker']?.length).toBe(1);
    expect(emitted['resend-run']).toBeUndefined();
  });

  it('点「再问一次」emit resend-run(原问题)；点「用默认模型再问一次」emit retry-with-default(原问题)', async () => {
    const { root, emitted } = await mount(quotaTurn(), { canUseDefaultModel: true, currentIsDefault: false });
    const q = '请用大白话解释高血压是什么、为什么需要长期管理';
    buttonByText(root, '再问一次')?.click();
    await flush();
    expect(emitted['resend-run']).toEqual([[q]]);

    buttonByText(root, '用默认模型再问一次')?.click();
    await flush();
    expect(emitted['retry-with-default']).toEqual([[q]]);
  });

  it('发送中（threadBusy）禁用「再问一次」', async () => {
    const { root } = await mount(quotaTurn(), { threadBusy: true });
    expect(buttonByText(root, '再问一次')?.disabled).toBe(true);
  });

  it('管理员才见「查看服务商原文」折叠行；普通用户不渲染', async () => {
    const plain = await mount(quotaTurn());
    expect(plain.root.querySelector('details.ec-detail')).toBeNull();
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    userState.roles = ['superadmin'];
    const admin = await mount(quotaTurn());
    const details = admin.root.querySelector('details.ec-detail');
    expect(details).toBeTruthy();
    expect(details?.textContent).toContain('查看服务商原文');
    expect(details?.textContent).toContain('OpenRouter 429 free-models-per-day');
  });

  it('回归：普通错误卡、旧 quota 三行卡、done 空回答 quota_daily 仍按原口径', async () => {
    const plainError = await mount(
      quotaTurn({
        issueCode: undefined,
        errorCode: '',
        errorMsg: '连接已断开，内容可能不完整',
        errorDetail: '',
        issueDetail: null
      })
    );
    expect(plainError.root.querySelector('.ec-qd')).toBeNull();
    expect(plainError.root.querySelector('.ec-quota')).toBeNull();
    expect(plainError.root.querySelector('.ecard')?.textContent).toContain('连接已断开，内容可能不完整');
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    const oldQuota = await mount(
      quotaTurn({
        issueCode: 'quota',
        errorCode: '',
        errorMsg: '',
        issueDetail: null
      })
    );
    expect(oldQuota.root.querySelector('.ec-quota')).toBeTruthy();
    expect(oldQuota.root.querySelector('.ec-quota')?.textContent).toContain('找谁：');
    expect(oldQuota.root.querySelector('.ec-qd')).toBeNull();
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
    document.body.innerHTML = '';

    const doneQuotaDaily = await mount(quotaTurn({ phase: 'done', errorMsg: '', errorCode: '' }));
    expect(doneQuotaDaily.root.querySelector('.ec-qd')).toBeTruthy();
    expect(doneQuotaDaily.root.querySelector('.tstat .ts-t')?.textContent).toContain('没等到回答 · 免费次数已用完');
  });
});
