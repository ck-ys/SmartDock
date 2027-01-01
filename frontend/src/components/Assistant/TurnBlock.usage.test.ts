/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import type { AguiHandlers, AguiRunInput } from '@/api/smartdock/assistant/types';
import TurnBlock from './TurnBlock.vue';
import turnBlockSource from './TurnBlock.vue?raw';
import { useAssistant } from './useAssistant';

const { startTurn } = vi.hoisted(() => ({ startTurn: vi.fn() }));

vi.mock('@/api/smartdock/assistant/aguiClient', () => ({ createAguiClient: () => ({ startTurn }) }));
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

let assistant: ReturnType<typeof useAssistant> | undefined;
let app: App | undefined;
let host: HTMLElement | undefined;

async function mount(costMeta: Record<string, unknown>) {
  startTurn.mockImplementation((_input: AguiRunInput, handlers: AguiHandlers) => {
    handlers.onTextDelta?.('a1', '助手回答正文');
    handlers.onCustom?.('cost_meta', costMeta);
    handlers.onFinished?.();
    return { stop: vi.fn(), done: Promise.resolve('finished') };
  });
  assistant = useAssistant({ ticker: () => () => undefined });
  assistant.state.gateDone = true;
  assistant.send('问一下');
  const turn = assistant.cur();
  if (!turn) throw new Error('回答回合未创建');

  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(TurnBlock, { turn, now: Date.now(), threadId: 't-usage', autoLoadDiffs: false }) });
  app.mount(host);
  await nextTick();
  return host;
}

async function openUsage(root: HTMLElement) {
  const button = root.querySelector<HTMLButtonElement>('.cost-host button');
  expect(button).not.toBeNull();
  button!.click();
  await nextTick();
  const popup = root.querySelector('.costpop');
  expect(popup).not.toBeNull();
  return { button: button!, popup: popup!, text: popup!.textContent ?? '' };
}

afterEach(() => {
  app?.unmount();
  assistant?.dispose();
  host?.remove();
  app = undefined;
  assistant = undefined;
  host = undefined;
  startTurn.mockReset();
});

describe('TurnBlock 回答用量', () => {
  it('标出估算用量，点开显示完整数字、输入输出和估算口径', async () => {
    const root = await mount({ tokens: 20706, estimated: true, inputTokens: 20450, outputTokens: 256, yuan: 0, credits: 0, source: 'NONE' });
    const { button, popup, text } = await openUsage(root);
    expect(button.textContent).toContain('用量约 2.1 万');
    expect(button.title).toBe('本回合估算用量（模型未回传用量）；点击看明细');
    expect(popup.getAttribute('aria-label')).toBe('本轮模型用量');
    expect(text).toContain('本轮模型用量');
    expect(text).toContain('扣费来源未扣费');
    expect(text).toContain('估算用量');
    expect(text).toContain('20,706 tokens（含上下文）');
    expect(text).toContain('输入 / 输出20,450 / 256');
    expect(text).toContain('模型未回传用量，数字按字数估算，仅供大概参考。');
    expect(text).not.toContain('套餐积分 1 积分 = 1 分钱');
    expect(text).not.toContain('折算金额');
  });

  it('显示模型回传的用量与汇总口径', async () => {
    const root = await mount({ tokens: 4820, estimated: false, inputTokens: 4800, outputTokens: 20 });
    const { button, popup, text } = await openUsage(root);
    expect(button.textContent).toContain('用量 4,820');
    expect(popup.querySelector('.cr span:first-child')?.textContent).toBe('扣费来源');
    expect(text).toContain('用量4,820 tokens（含上下文）');
    expect(text).toContain('用量为本回合各次模型调用合计（输入含上下文与知识库资料）。');
    expect(text).not.toContain('估算用量');
  });

  it('扣费时优先显示积分，并保留余额、折算金额及账本说明', async () => {
    const root = await mount({ tokens: 4820, credits: 12, walletYuan: 0.25, yuan: 0.37, source: 'PREPAID+WALLET' });
    const { button, popup, text } = await openUsage(root);
    expect(button.textContent).toContain('本轮消耗 12 积分');
    expect(popup.getAttribute('aria-label')).toBe('本轮扣费明细');
    expect(text).toContain('本轮扣费明细');
    expect(text).toContain('钱包余额¥0.2500');
    expect(text).toContain('折算金额¥0.3700');
    expect(text).toContain('套餐积分 1 积分 = 1 分钱');
  });

  it('兼容旧后端缺少新字段的用量帧', async () => {
    const root = await mount({ tokens: 4820 });
    const { button, text } = await openUsage(root);
    expect(button.textContent).toContain('用量 4,820');
    expect(text).toContain('4,820 tokens（含上下文）');
    expect(text).not.toContain('估算用量');
    expect(text).not.toContain('输入 / 输出');
  });

  it('估算标记必须为 true；有效拆分数字字符串归一后仍展示', async () => {
    const root = await mount({ tokens: 3000, estimated: 'true', inputTokens: '2800', outputTokens: 200 });
    const { button, text } = await openUsage(root);
    expect(button.textContent).toContain('用量 3,000');
    expect(text).toContain('输入 / 输出2,800 / 200');
  });

  it.each([0, -1, null])('用量为 %s 且无扣费时隐藏入口', async (tokens) => {
    const root = await mount({ tokens, credits: 0, source: 'NONE' });
    expect(root.querySelector('.foot')).not.toBeNull();
    expect(root.querySelector('.cost-host')).toBeNull();
    expect(root.querySelector('.fua-cost')).toBeNull();
    expect(root.querySelector('.foot')?.textContent).not.toContain('用量');
  });

  it('数字字符串归一后正常显示，不再出现用量约 0 或拆分矛盾', async () => {
    const root = await mount({
      tokens: '20706',
      estimated: true,
      inputTokens: '20450',
      outputTokens: '256',
      yuan: '0.0000',
      credits: 0,
      source: 'NONE'
    });
    const { button, text } = await openUsage(root);
    expect(button.textContent).toContain('用量约 2.1 万');
    expect(text).toContain('20,706 tokens（含上下文）');
    expect(text).toContain('输入 / 输出20,450 / 256');
    expect(text).not.toContain('用量约 0');
  });

  it('负数拆分不冒充零值展示', async () => {
    const root = await mount({ tokens: 200, estimated: false, inputTokens: -1, outputTokens: 201 });
    const { text } = await openUsage(root);
    expect(text).toContain('200 tokens（含上下文）');
    expect(text).not.toContain('输入 / 输出');
  });

  it('拆分与总量对不上时不展示', async () => {
    const root = await mount({ tokens: 3000, estimated: false, inputTokens: 2000, outputTokens: 500 });
    const { text } = await openUsage(root);
    expect(text).toContain('3,000 tokens（含上下文）');
    expect(text).not.toContain('输入 / 输出');
  });

  it('非法金额字符串不抛异常，按无金额展示', async () => {
    const root = await mount({ tokens: 4820, estimated: false, yuan: 'not-a-number', credits: 0, source: 'NONE' });
    const { text } = await openUsage(root);
    expect(text).toContain('4,820 tokens（含上下文）');
    expect(text).not.toContain('折算金额');
  });

  it('手机档弹层挂到整条尾行右边缘，桌面窄抽屉与手机档都不向左出屏', () => {
    const costHostCss = turnBlockSource.match(/\.cost-host\s*\{([^}]*)\}/)?.[1] ?? '';
    const costPopCss = turnBlockSource.match(/\.costpop\s*\{([^}]*)\}/)?.[1] ?? '';
    expect(costHostCss).not.toMatch(/position:\s*relative/);
    expect(costPopCss).toContain('position: absolute;');
    expect(costPopCss).toContain('right: 0;');
    expect(costPopCss).toContain('bottom: calc(100% + 6px);');
    expect(costPopCss).toContain('max-width: 100%;');
    expect(turnBlockSource).not.toMatch(/@media \(max-width: 640px\)\s*\{\s*\.cost-host/);
  });
});
