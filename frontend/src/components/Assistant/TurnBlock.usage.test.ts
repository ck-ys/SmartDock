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

async function mount(costMeta: Record<string, unknown>, memory?: { injectedCount: number; injectedChars: number }) {
  startTurn.mockImplementation((_input: AguiRunInput, handlers: AguiHandlers) => {
    handlers.onTextDelta?.('a1', '助手回答正文');
    if (memory) handlers.onCustom?.('memory_turn', memory);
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

/** 主行把前缀、数值、单位拆成独立可读片段，断言各片段与无障碍标签 */
function expectUsageParts(button: HTMLElement, prefix: string, value: string, unit: string) {
  const prefixEl = button.querySelector('.cost-prefix');
  const valueEl = button.querySelector('.cost-value');
  const unitEl = button.querySelector('.cost-unit');
  if (prefix) {
    expect(prefixEl?.textContent).toBe(prefix);
  } else {
    expect(prefixEl).toBeNull();
  }
  expect(valueEl?.textContent).toBe(value);
  if (unit) {
    expect(unitEl?.textContent).toBe(unit);
  } else {
    expect(unitEl).toBeNull();
  }
  expect(button.getAttribute('aria-label')).toBe(`${[prefix, value, unit].filter(Boolean).join(' ')}，查看本轮明细`);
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
    expectUsageParts(button, '约', '2.1', '万 tokens');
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
    expectUsageParts(button, '', '4,820', 'tokens');
    expect(popup.querySelector('.cr span:first-child')?.textContent).toBe('扣费来源');
    expect(text).toContain('用量4,820 tokens（含上下文）');
    expect(text).toContain('用量为本回合各次模型调用合计（输入含上下文与知识库资料）。');
    expect(text).not.toContain('估算用量');
  });

  it('扣费时优先显示积分，并保留余额、折算金额及账本说明', async () => {
    const root = await mount({ tokens: 4820, credits: 12, walletYuan: 0.25, yuan: 0.37, source: 'PREPAID+WALLET' });
    const { button, popup, text } = await openUsage(root);
    expectUsageParts(button, '已扣', '12', '积分');
    expect(button.title).toBe('本轮扣费明细（账本流水为准）');
    expect(popup.getAttribute('aria-label')).toBe('本轮扣费明细');
    expect(text).toContain('本轮扣费明细');
    expect(text).toContain('扣费来源套餐积分 + 钱包余额（已开启「自动扣余额」）');
    expect(text).toContain('套餐积分12 积分');
    expect(text).toContain('钱包余额¥0.2500');
    expect(text).toContain('折算金额¥0.3700');
    expect(text).toContain('套餐积分 1 积分 = 1 分钱');
  });

  it('兼容旧后端缺少新字段的用量帧', async () => {
    const root = await mount({ tokens: 4820 });
    const { button, text } = await openUsage(root);
    expectUsageParts(button, '', '4,820', 'tokens');
    expect(text).toContain('4,820 tokens（含上下文）');
    expect(text).not.toContain('估算用量');
    expect(text).not.toContain('输入 / 输出');
  });

  it('估算标记必须为 true；有效拆分数字字符串归一后仍展示', async () => {
    const root = await mount({ tokens: 3000, estimated: 'true', inputTokens: '2800', outputTokens: 200 });
    const { button, text } = await openUsage(root);
    expectUsageParts(button, '', '3,000', 'tokens');
    expect(text).toContain('输入 / 输出2,800 / 200');
  });

  it.each([0, -1, null])('用量为 %s 且无扣费时隐藏入口', async (tokens) => {
    const root = await mount({ tokens, credits: 0, source: 'NONE' });
    expect(root.querySelector('.foot')).not.toBeNull();
    expect(root.querySelector('.cost-host')).toBeNull();
    expect(root.querySelector('.fua-cost')).toBeNull();
    expect(root.querySelector('.foot.has-cost')).toBeNull();
    expect(root.querySelector('.fua-time')).not.toBeNull();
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
    expectUsageParts(button, '约', '2.1', '万 tokens');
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

  it('纯钱包消耗显示已扣金额，明细保留来源与四位小数', async () => {
    const root = await mount({ tokens: 8420, credits: 0, walletYuan: 0.32, yuan: 0.32, source: 'WALLET' });
    const { button, popup, text } = await openUsage(root);
    expectUsageParts(button, '已扣', '¥0.32', '');
    expect(button.title).toBe('本轮扣费明细（账本流水为准）');
    expect(popup.getAttribute('aria-label')).toBe('本轮扣费明细');
    expect(text).toContain('扣费来源钱包余额');
    expect(text).toContain('钱包余额¥0.3200');
    expect(text).toContain('折算金额¥0.3200');
    expect(text).toContain('8,420 tokens（含上下文）');
  });

  it.each([
    [10, '¥10.00', '¥10.0000'],
    [0.1, '¥0.10', '¥0.1000'],
    [0.0036, '¥0.0036', '¥0.0036'],
    [12345.6789, '¥12,345.6789', '¥12345.6789']
  ])('钱包余额 %s 主行省略末尾零（%s），明细保留四位（%s）', async (walletYuan, mainValue, detailValue) => {
    const root = await mount({ tokens: 8420, credits: 0, walletYuan, yuan: walletYuan, source: 'WALLET' });
    const { button, text } = await openUsage(root);
    expectUsageParts(button, '已扣', mainValue, '');
    expect(text).toContain(`钱包余额${detailValue}`);
    expect(text).toContain(`折算金额${detailValue}`);
  });

  it('展开收起只用一个工作台向下小箭头，展开时向上，保留键盘与鼠标状态', async () => {
    const root = await mount({ tokens: 4820, estimated: false });
    const button = root.querySelector<HTMLButtonElement>('.fua-cost');
    expect(button).not.toBeNull();
    const arrow = button!.querySelector('.cost-arrow');
    expect(arrow).not.toBeNull();
    expect(arrow!.innerHTML).toContain('m6 9 6 6 6-6');
    expect(button!.querySelectorAll('.iswap')).toHaveLength(1);
    expect(button!.innerHTML).not.toContain('15.914 4');
    expect(button!.textContent).not.toContain('⌄');
    expect(button!.textContent).not.toContain('⚡');
    expect(button!.getAttribute('aria-expanded')).toBe('false');

    button!.click();
    await nextTick();
    expect(button!.getAttribute('aria-expanded')).toBe('true');
    expect(root.querySelector('.costpop')).not.toBeNull();

    button!.click();
    await nextTick();
    expect(button!.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelector('.costpop')).toBeNull();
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

  it('尾行保留点击高度、键盘焦点和展开反馈', () => {
    expect(turnBlockSource).toMatch(/\.fua-cost\s*\{[^}]*min-height: 32px;/);
    expect(turnBlockSource).toMatch(/\.fua-cost:focus-visible\s*\{[^}]*outline: 2px solid/);
    expect(turnBlockSource).toMatch(/\.fua-cost\[aria-expanded='true'\] \.cost-arrow\s*\{[^}]*rotate\(180deg\)/);
  });

  it('消耗、命中的记忆和时间在同一组，展开明细也不挤掉记忆提示', async () => {
    const root = await mount({ tokens: 4820 }, { injectedCount: 3, injectedChars: 120 });
    const meta = root.querySelector('.foot.has-cost .foot-meta');
    expect(meta?.querySelector('.cost-host + .fua-mem + .fua-time')).toBeTruthy();
    await openUsage(root);
    expect(meta?.querySelector('.fua-mem')?.textContent).toContain('参考 3 条记忆 · 约 120 字');
  });
});
