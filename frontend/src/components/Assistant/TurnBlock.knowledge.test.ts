/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import TurnBlock from './TurnBlock.vue';
import type { AssistantStep, AssistantTurn } from './useAssistant';
import type { KnowledgeReference, KnowledgeSearchStatus } from './knowledgeRefs';
import { renderMd } from './md';
import { turnFixture } from '@/views/dev/galleryFixtures';

/**
 * 外接知识库（二期之二 WP4-B）在 TurnBlock 的接线：
 * 来源卡渲染与 [n] 锚点、未知编号保留文本、降级 / 阻断 / 空结果提示、普通对话不受影响。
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
vi.mock('@/store/modules/user', () => ({ useUserStore: () => ({ userId: 'u-test', roles: [] }) }));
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

const SOURCES: KnowledgeReference[] = [
  {
    index: 1,
    fileName: '员工手册2026.pdf',
    snippet: '职工累计工作满 1 年不满 10 年的，年休假 5 天。',
    page: 12,
    kbName: '制度手册',
    score: 0.86,
    sourceUrl: 'https://kb.example.com/doc/1'
  },
  {
    index: 2,
    fileName: '考勤与休假制度.docx',
    snippet: '年休假申请需提前 3 个工作日在 OA 提交。',
    kbName: '制度手册',
    score: 0.79
  }
];

function knowledgeStep(over: Partial<AssistantStep> = {}): AssistantStep {
  return {
    id: 'ks-1',
    name: 'knowledge_search',
    verb: '查询知识库',
    argsText: JSON.stringify({ query: '员工年假有几天' }),
    brief: '',
    resultFull: JSON.stringify({
      tool: 'knowledge_search',
      status: 'OK',
      kbId: 'kb-secret',
      connectionUrl: 'http://10.0.0.1:18080',
      references: SOURCES
    }),
    status: 'ok',
    startedAt: 0,
    durMs: 412,
    seq: 1,
    ...over
  };
}

function makeTurn(over: Partial<AssistantTurn> = {}): AssistantTurn {
  const text = '按制度 [1]，年假 5 天；未知编号 [3] 不做死链。';
  return {
    ...turnFixture,
    phase: 'done',
    steps: [knowledgeStep()],
    thinkSegs: [],
    thinkText: '',
    thinkDone: true,
    thinkActive: false,
    durMs: 0,
    toolCalls: 1,
    textSegs: [{ id: 'tx-1', text, seq: 2, done: true }],
    bufText: '',
    shownLen: text.length,
    streamDone: true,
    answerHtml: renderMd(text),
    knowledgeSources: SOURCES,
    knowledgeStatus: 'OK',
    ...over
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(turn: AssistantTurn): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(TurnBlock, { turn, now: Date.now(), threadId: 't-kb' })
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

function text(root: HTMLElement): string {
  return (root.textContent ?? '').replace(/\s+/g, ' ');
}

beforeEach(() => {
  vi.clearAllMocks();
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('TurnBlock：知识库来源卡与引用', () => {
  it('OK：渲染来源卡（编号 / 文件名 / 页码 / 片段 / 知识库 / 相关度），正文 [1] 可点、未知 [3] 保留文本', async () => {
    const root = await mount(makeTurn());
    const t = text(root);
    expect(t).toContain('参考资料');
    expect(t).toContain('员工手册2026.pdf');
    expect(t).toContain('第 12 页');
    expect(t).toContain('相关度 0.86');
    expect(t).toContain('制度手册');
    expect(root.querySelectorAll('.ks-card').length).toBe(2);

    const ref1 = root.querySelector('.md .refn[data-ref="1"]');
    expect(ref1).toBeTruthy();
    expect(root.querySelector('.md .refn[data-ref="3"]')).toBeNull();
    expect(root.querySelector('.md')?.textContent).toContain('[3]');

    // 工具步骤显示「查询知识库」与条数，不暴露库 id / 连接地址
    expect(t).toContain('查询知识库');
    expect(t).toContain('找到 2 条资料');
    expect(t).not.toContain('kb-secret');
    expect(t).not.toContain('10.0.0.1');
  });

  it('DEGRADED：显示「知识库暂不可用」提示，不伪造来源卡', async () => {
    const root = await mount(
      makeTurn({
        knowledgeSources: [],
        knowledgeStatus: 'DEGRADED',
        steps: [knowledgeStep({ status: 'err', resultFull: JSON.stringify({ tool: 'knowledge_search', status: 'DEGRADED', message: '知识库暂不可用' }) })]
      })
    );
    const t = text(root);
    expect(t).toContain('知识库暂不可用');
    expect(root.querySelector('.kb-notice.degraded')).toBeTruthy();
    expect(root.querySelectorAll('.ks-card').length).toBe(0);
  });

  it('BLOCKED：显示阻断卡，隐藏通用错误卡，不伪造来源卡', async () => {
    const root = await mount(
      makeTurn({
        phase: 'error',
        knowledgeSources: [],
        knowledgeStatus: 'BLOCKED',
        errorMsg: '服务开小差了',
        steps: [knowledgeStep({ status: 'err', resultFull: JSON.stringify({ tool: 'knowledge_search', status: 'BLOCKED', message: 'BLOCKED' }) })]
      })
    );
    const t = text(root);
    expect(t).toContain('知识库不可用，本次未回答，请稍后重试');
    expect(root.querySelector('.kb-notice.blocked')).toBeTruthy();
    expect(t).not.toContain('服务开小差了');
    expect(root.querySelectorAll('.ks-card').length).toBe(0);
  });

  it('EMPTY：明说没找到、不伪造引用（[1] 保持纯文本）', async () => {
    const root = await mount(
      makeTurn({
        knowledgeSources: [],
        knowledgeStatus: 'EMPTY',
        steps: [knowledgeStep({ resultFull: JSON.stringify({ tool: 'knowledge_search', status: 'EMPTY', references: [] }) })]
      })
    );
    const t = text(root);
    expect(t).toContain('知识库里没有找到相关资料');
    expect(root.querySelector('.kb-empty')).toBeTruthy();
    expect(root.querySelectorAll('.ks-card').length).toBe(0);
    expect(root.querySelector('.md .refn')).toBeNull();
    expect(root.querySelector('.md')?.textContent).toContain('[1]');
  });

  it('普通对话（无知识库字段）不出现任何知识库提示 / 来源块', async () => {
    const root = await mount(
      makeTurn({
        knowledgeSources: undefined,
        knowledgeStatus: undefined,
        steps: [knowledgeStep({ name: 'query_my_todos', verb: '查待办', resultFull: '{"total":1}' })]
      })
    );
    expect(root.querySelector('.ks')).toBeNull();
    expect(root.querySelector('.kb-notice')).toBeNull();
    expect(root.querySelector('.kb-empty')).toBeNull();
  });
});

describe('TurnBlock：系统先查知识库（knowledge_pre_search）展示', () => {
  function preTurn(over: Partial<AssistantTurn> = {}): AssistantTurn {
    return makeTurn({
      steps: [],
      toolCalls: 0,
      knowledgePreSearch: true,
      ...over
    });
  }

  it('OK 且有引用：状态行「已查知识库 · 命中 N 条」+ 来源卡 + 尾注「本回答引用了知识库 N 条资料」', async () => {
    const root = await mount(preTurn({ knowledgeStatus: 'OK', knowledgeSources: SOURCES }));
    const t = text(root);
    expect(t).toContain('已查知识库 · 命中 2 条');
    expect(root.querySelector('.kb-presearch')?.textContent).toContain('已查知识库 · 命中 2 条');
    expect(root.querySelectorAll('.ks-card').length).toBe(2);
    expect(root.querySelector('.kb-footnote')?.textContent).toContain('本回答引用了知识库 2 条资料');
    expect(root.querySelector('.kb-notice')).toBeNull();
    expect(root.querySelector('.kb-empty')).toBeNull();
  });

  it('EMPTY：状态行「未命中相关资料」+ 通用知识尾注，不伪造来源卡', async () => {
    const root = await mount(preTurn({ knowledgeStatus: 'EMPTY', knowledgeSources: [] }));
    const t = text(root);
    expect(t).toContain('未命中相关资料');
    expect(root.querySelector('.kb-presearch')?.textContent).toContain('未命中相关资料');
    expect(root.querySelector('.kb-footnote')?.textContent).toContain(
      '知识库里没有找到相关资料，以下内容来自模型通用知识'
    );
    expect(root.querySelector('.kb-empty')).toBeNull();
    expect(root.querySelectorAll('.ks-card').length).toBe(0);
  });

  it('DEGRADED：状态行「知识库暂不可用」+ 通用知识尾注，不伪造来源卡', async () => {
    const root = await mount(preTurn({ knowledgeStatus: 'DEGRADED', knowledgeSources: [] }));
    const t = text(root);
    expect(t).toContain('知识库暂不可用');
    expect(root.querySelector('.kb-notice.degraded')).toBeTruthy();
    expect(root.querySelector('.kb-footnote')?.textContent).toContain(
      '知识库里没有找到相关资料，以下内容来自模型通用知识'
    );
    expect(root.querySelectorAll('.ks-card').length).toBe(0);
  });

  it('BLOCKED：沿用阻断拒绝卡、隐藏普通错误卡，不显示命中/尾注', async () => {
    const root = await mount(
      preTurn({
        phase: 'error',
        knowledgeStatus: 'BLOCKED',
        knowledgeSources: [],
        errorMsg: '服务开小差了'
      })
    );
    const t = text(root);
    expect(t).toContain('知识库不可用，本次未回答，请稍后重试');
    expect(text(root.querySelector('.tstat') as HTMLElement)).toContain('已停止 · 知识库不可用');
    expect(text(root.querySelector('.tstat') as HTMLElement)).not.toContain('没等到回答');
    expect(root.querySelector('.kb-notice.blocked')).toBeTruthy();
    expect(t).not.toContain('服务开小差了');
    expect(root.querySelector('.kb-footnote')).toBeNull();
    expect(root.querySelector('.kb-presearch')).toBeNull();
    expect(root.querySelectorAll('.ks-card').length).toBe(0);
  });

  it('模型自查流程（无 knowledgePreSearch）不显示系统先查专用状态行 / 尾注，原有文案不变', async () => {
    const okRoot = await mount(makeTurn());
    const okText = text(okRoot);
    expect(okRoot.querySelector('.kb-presearch')).toBeNull();
    expect(okRoot.querySelector('.kb-footnote')).toBeNull();
    expect(okText).not.toContain('已查知识库');
    expect(okText).not.toContain('本回答引用了知识库');
    expect(okText).toContain('查询知识库');
    expect(okText).toContain('找到 2 条资料');

    const emptyRoot = await mount(
      makeTurn({
        knowledgeSources: [],
        knowledgeStatus: 'EMPTY',
        steps: [knowledgeStep({ resultFull: JSON.stringify({ tool: 'knowledge_search', status: 'EMPTY', references: [] }) })]
      })
    );
    expect(emptyRoot.querySelector('.kb-empty')?.textContent).toContain('知识库里没有找到相关资料');
    expect(emptyRoot.querySelector('.kb-presearch')).toBeNull();
    expect(emptyRoot.querySelector('.kb-footnote')).toBeNull();
  });

  it('EMPTY / DEGRADED 且模型无正文（空回答）不显示通用知识尾注', async () => {
    const root = await mount(
      preTurn({
        knowledgeStatus: 'EMPTY',
        knowledgeSources: [],
        bufText: '',
        textSegs: [],
        shownLen: 0,
        answerHtml: ''
      })
    );
    expect(root.querySelector('.kb-footnote')).toBeNull();
  });
});
