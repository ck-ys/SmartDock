// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';

const subagentApi = vi.hoisted(() => ({
  getSubagentBehavior: vi.fn(),
  saveSubagentBehavior: vi.fn(),
  getSubagentDefs: vi.fn(),
  getSubagentOptions: vi.fn(),
  createSubagentDef: vi.fn(),
  updateSubagentDef: vi.fn(),
  toggleSubagentDef: vi.fn(),
  deleteSubagentDef: vi.fn(),
  overrideSubagentDef: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/subagent', () => subagentApi);

const assistantApi = vi.hoisted(() => ({
  getAssistantStatus: vi.fn()
}));
vi.mock('@/api/smartdock/assistant', () => assistantApi);

const ep = vi.hoisted(() => ({
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  ElMessageBox: { confirm: vi.fn() }
}));
vi.mock('element-plus', () => ep);

import SettingsBehaviorPanel from './SettingsBehaviorPanel.vue';

const BEHAVIOR = {
  alwaysBackground: true,
  canEdit: true,
  limits: { perTurn: 8, perSession: 40, cacheMinutes: 10, perDay: 20 }
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(SettingsBehaviorPanel, { scope: 'personal', scopeEpoch: 1, canEdit: true, ...props })
  });
  app.mount(host);
  await flush();
  return host;
}

beforeEach(() => {
  vi.clearAllMocks();
  subagentApi.getSubagentBehavior.mockResolvedValue({ ...BEHAVIOR, limits: { ...BEHAVIOR.limits } });
  subagentApi.saveSubagentBehavior.mockImplementation(async (data: { alwaysBackground: boolean }) => ({
    ...BEHAVIOR,
    alwaysBackground: data.alwaysBackground
  }));
  assistantApi.getAssistantStatus.mockResolvedValue({
    data: { websearchUsedToday: 3, websearchLimit: 20 }
  });
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('SettingsBehaviorPanel：后台开关与联网用量只读', () => {
  it('成员只读：展示开关状态与用量文案，开关禁用且不发保存请求', async () => {
    const root = await mount({ canEdit: false });
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('行为与工具');
    expect(text).toContain('只读');
    expect(root.querySelector('.bp-badge')).toBeNull();
    expect(root.querySelector('.bp-state-text')).toBeNull();
    expect(text).not.toContain('当前：开启');
    expect(text).toContain('子智能体总在后台运行');
    expect(text).toContain('开启时派活总在后台运行');
    expect(text).toContain('关闭时派活可同步等待');
    const sw = root.querySelector('.bp-switch') as HTMLButtonElement;
    expect(sw).not.toBeNull();
    expect(sw.disabled).toBe(true);
    expect(sw.getAttribute('aria-checked')).toBe('true');
    sw.click();
    await flush();
    expect(subagentApi.saveSubagentBehavior).not.toHaveBeenCalled();
  });

  it('管理员点开关：PUT saveSubagentBehavior；失败回滚并显示人话错误', async () => {
    const root = await mount();
    const sw = root.querySelector('.bp-switch') as HTMLButtonElement;
    sw.click();
    await flush();
    expect(subagentApi.saveSubagentBehavior).toHaveBeenCalledWith({ alwaysBackground: false });
    expect(sw.getAttribute('aria-checked')).toBe('false');
    expect(root.textContent).toContain('关闭');
    expect(root.textContent).toContain('派活可同步等待');

    subagentApi.saveSubagentBehavior.mockRejectedValueOnce(new Error('开关保存失败了'));
    sw.click();
    await flush();
    expect(subagentApi.saveSubagentBehavior).toHaveBeenLastCalledWith({ alwaysBackground: true });
    expect(sw.getAttribute('aria-checked')).toBe('false');
    expect(root.querySelector('.bp-save-error')?.textContent).toContain('开关保存失败了');
  });

  it('用量卡片：正数显示今日已用 / 每日上限 + 每回合 8 / 每会话 40 / 同问题 10 分钟复用 + 只读说明', async () => {
    const root = await mount();
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('联网搜索用量（只读）');
    expect(text).toContain('今日已用 3 / 每日上限 20');
    expect(text).toContain('每回合 8 次');
    expect(text).toContain('每会话 40 次');
    expect(text).toContain('同问题 10 分钟复用');
    expect(text).toContain('密钥与每日额度修改仍在企业后台，本页只读');
  });

  it('用量文案：-1 显示不限、0 显示未开放；limits 可由行为接口覆盖', async () => {
    assistantApi.getAssistantStatus.mockResolvedValueOnce({ data: { websearchUsedToday: 5, websearchLimit: -1 } });
    let root = await mount();
    expect((root.textContent ?? '').replace(/\s+/g, ' ')).toContain('今日已用 5 / 不限');
    app?.unmount();
    host?.remove();
    document.body.innerHTML = '';

    assistantApi.getAssistantStatus.mockResolvedValueOnce({ data: { websearchUsedToday: 0, websearchLimit: 0 } });
    root = await mount();
    expect((root.textContent ?? '').replace(/\s+/g, ' ')).toContain('今日已用 0 / 未开放');
    app?.unmount();
    host?.remove();
    document.body.innerHTML = '';

    subagentApi.getSubagentBehavior.mockResolvedValueOnce({
      alwaysBackground: true,
      canEdit: true,
      limits: { perTurn: 6, perSession: 30, cacheMinutes: 5, perDay: 50 }
    });
    assistantApi.getAssistantStatus.mockResolvedValueOnce({ data: { websearchUsedToday: 1, websearchLimit: 50 } });
    root = await mount();
    const text = (root.textContent ?? '').replace(/\s+/g, ' ');
    expect(text).toContain('每回合 6 次');
    expect(text).toContain('每会话 30 次');
    expect(text).toContain('同问题 5 分钟复用');
  });

  it('行为设置读取失败显示错误与重试；用量失败独立提示且不影响开关卡', async () => {
    subagentApi.getSubagentBehavior.mockRejectedValueOnce(new Error('行为接口挂了'));
    let root = await mount();
    expect(root.querySelector('.bp-error')?.textContent).toContain('行为接口挂了');
    subagentApi.getSubagentBehavior.mockResolvedValueOnce({ ...BEHAVIOR });
    (root.querySelector('.bp-retry') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.bp-switch')).not.toBeNull();
    app?.unmount();
    host?.remove();
    document.body.innerHTML = '';

    assistantApi.getAssistantStatus.mockRejectedValueOnce(new Error('状态接口挂了'));
    root = await mount();
    expect(root.querySelector('.bp-switch')).not.toBeNull();
    expect(root.querySelector('.bp-usage-error')?.textContent).toContain('状态接口挂了');
    assistantApi.getAssistantStatus.mockResolvedValueOnce({ data: { websearchUsedToday: 2, websearchLimit: 20 } });
    (root.querySelector('.bp-usage-retry') as HTMLButtonElement).click();
    await flush();
    expect((root.textContent ?? '').replace(/\s+/g, ' ')).toContain('今日已用 2 / 每日上限 20');
  });
});
