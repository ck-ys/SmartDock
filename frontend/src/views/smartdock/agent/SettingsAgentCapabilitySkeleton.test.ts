/**
 * @vitest-environment jsdom
 *
 * Q1 方案 1（WS-01 / WS-02 / WS-03）：
 * - 空列表 / 搜索无结果时，工具栏与空态里的「注册外部服务」「新建技能」「导入技能」都能打开表单抽屉
 *   （列表组件保持挂载：v-show 而非 v-if）
 * - MCP 空列表引导卡：管理员看到主按钮，成员只读只看到只读说明、没有主按钮
 * - totalCount === 0 时隐藏「0 / 0 项」计数与底部「共 0 个 · 0 个已启用」，有数据照旧
 * - 六态都在：加载中 / 失败可重试 / 搜索无结果 / 成员只读
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';

const api = vi.hoisted(() => ({
  getAssistantSkillCatalog: vi.fn(),
  getAssistantSkillDetailView: vi.fn(),
  getAssistantToolCatalog: vi.fn(),
  listAssistantSkillsAdmin: vi.fn(),
  listAssistantMcpMembers: vi.fn(),
  listAssistantMcpServers: vi.fn(),
  pageAssistantActionAudit: vi.fn(),
  pageAssistantMcpCallLog: vi.fn(),
  getAssistantSkillLibraryAvailable: vi.fn(),
  getAssistantSkillLibrarySources: vi.fn(),
  getAssistantSkillSelfInstallPolicy: vi.fn(),
  listExpertPackages: vi.fn()
}));

vi.mock('@/api/smartdock/assistant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant')>();
  return {
    ...actual,
    getAssistantSkillCatalog: (...a: unknown[]) => api.getAssistantSkillCatalog(...a),
    getAssistantSkillDetailView: (...a: unknown[]) => api.getAssistantSkillDetailView(...a),
    getAssistantToolCatalog: (...a: unknown[]) => api.getAssistantToolCatalog(...a),
    listAssistantSkillsAdmin: (...a: unknown[]) => api.listAssistantSkillsAdmin(...a),
    listAssistantMcpMembers: (...a: unknown[]) => api.listAssistantMcpMembers(...a),
    listAssistantMcpServers: (...a: unknown[]) => api.listAssistantMcpServers(...a),
    pageAssistantActionAudit: (...a: unknown[]) => api.pageAssistantActionAudit(...a),
    pageAssistantMcpCallLog: (...a: unknown[]) => api.pageAssistantMcpCallLog(...a)
  };
});

vi.mock('@/api/smartdock/assistant/skillLibrary', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/skillLibrary')>();
  return {
    ...actual,
    getAssistantSkillLibraryAvailable: (...a: unknown[]) => api.getAssistantSkillLibraryAvailable(...a),
    getAssistantSkillLibrarySources: (...a: unknown[]) => api.getAssistantSkillLibrarySources(...a),
    getAssistantSkillSelfInstallPolicy: (...a: unknown[]) => api.getAssistantSkillSelfInstallPolicy(...a)
  };
});

vi.mock('@/api/smartdock/assistant/expertPackage', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expertPackage')>();
  return {
    ...actual,
    listExpertPackages: (...a: unknown[]) => api.listExpertPackages(...a)
  };
});

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return {
    ...actual,
    useRoute: () => ({ query: {} as Record<string, string>, path: '/agent/settings' })
  };
});

import { useUserStore } from '@/store/modules/user';
import SettingsAgentCapabilitySkeleton from './SettingsAgentCapabilitySkeleton.vue';

const CATALOG = Array.from({ length: 2 }, (_, i) => ({
  id: `skill-${i + 1}`,
  name: `技能${i + 1}`,
  desc: `说明${i + 1}`,
  minRole: 'member',
  available: true,
  disabledReason: '',
  moduleKey: 'core'
}));

const MCP_SERVERS = [
  { id: '11', serverName: 'weather_demo', displayName: '天气查询', enabled: '1', transportType: 'STREAMABLE_HTTP', url: 'https://example.invalid/mcp' }
];

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

function resetApi(): void {
  api.getAssistantSkillCatalog.mockResolvedValue(CATALOG);
  api.getAssistantSkillDetailView.mockResolvedValue(null);
  api.getAssistantToolCatalog.mockResolvedValue([]);
  api.listAssistantSkillsAdmin.mockResolvedValue([]);
  api.listAssistantMcpMembers.mockResolvedValue([]);
  api.listAssistantMcpServers.mockResolvedValue(MCP_SERVERS);
  api.pageAssistantActionAudit.mockResolvedValue({ rows: [], total: 0 });
  api.pageAssistantMcpCallLog.mockResolvedValue({ rows: [], total: 0 });
  api.getAssistantSkillLibraryAvailable.mockResolvedValue([]);
  api.getAssistantSkillLibrarySources.mockResolvedValue([]);
  api.getAssistantSkillSelfInstallPolicy.mockResolvedValue({
    allowSelfInstall: true,
    allowedSourceIds: [],
    disableExternalImport: false
  });
  api.listExpertPackages.mockResolvedValue({
    builtinSkills: { total: 0, items: [] },
    recommendedPackages: [],
    installedPackages: []
  });
}

async function mount(section: 'skills' | 'tools' | 'mcp'): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(SettingsAgentCapabilitySkeleton, { section, scope: 'company', scopeEpoch: 1 }) });
  app.mount(host);
  await flush();
  return host;
}

function buttonByText(root: ParentNode, text: string): HTMLButtonElement | null {
  const list = Array.from(root.querySelectorAll<HTMLButtonElement>('button'));
  return list.find((b) => (b.textContent ?? '').replace(/\s+/g, '').trim() === text.replace(/\s+/g, '').trim()) ?? null;
}

function bodyPlaceholder(fragment: string): Element | null {
  return document.body.querySelector(`[placeholder*="${fragment}"]`);
}

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  vi.clearAllMocks();
});

beforeEach(() => {
  setActivePinia(createPinia());
  const store = useUserStore();
  store.permissions = ['*:*:*'];
  store.roles = ['superadmin'];
  resetApi();
});

describe('Q1 设置能力清单：空列表 / 搜索无结果时按钮能开表单', () => {
  it('技能为空时点「新建技能」「导入技能」都能打开对应表单抽屉', async () => {
    api.getAssistantSkillCatalog.mockResolvedValue([]);
    const root = await mount('skills');
    const createBtn = buttonByText(root, '新建技能');
    const importBtn = buttonByText(root, '导入技能');
    expect(createBtn).not.toBeNull();
    expect(importBtn).not.toBeNull();

    createBtn!.click();
    await flush();
    expect(bodyPlaceholder('小写英文 / 数字 / 中划线，如 weekly-report')).not.toBeNull();
    expect(document.body.textContent ?? '').toContain('正文（≤ 2 万字）');
  });

  it('技能为空时「导入技能」也能打开导入表单抽屉', async () => {
    api.getAssistantSkillCatalog.mockResolvedValue([]);
    const root = await mount('skills');
    const importBtn = buttonByText(root, '导入技能');
    expect(importBtn).not.toBeNull();
    importBtn!.click();
    await flush();
    expect(bodyPlaceholder('粘贴 SKILL.md 或声明式清单 JSON')).not.toBeNull();
    expect(document.body.textContent ?? '').toContain('SKILL.md 正文 / 声明式清单（≤ 200KB）');
  });

  it('技能搜索无结果时显示「没有匹配」，同时「新建技能」照常能打开表单', async () => {
    const root = await mount('skills');
    const input = root.querySelector<HTMLInputElement>('.sk-search input');
    expect(input).not.toBeNull();
    input!.value = '不存在的关键词';
    input!.dispatchEvent(new Event('input', { bubbles: true }));
    await flush();
    expect(root.textContent ?? '').toContain('没有匹配「不存在的关键词」的技能。');

    const createBtn = buttonByText(root, '新建技能');
    expect(createBtn).not.toBeNull();
    createBtn!.click();
    await flush();
    expect(bodyPlaceholder('写清什么时候用、分几步做、注意什么')).not.toBeNull();
  });

  it('MCP 搜索无结果时显示「没有匹配」，同时工具栏「注册外部服务」照常能打开表单', async () => {
    const root = await mount('mcp');
    const input = root.querySelector<HTMLInputElement>('.sk-search input');
    expect(input).not.toBeNull();
    input!.value = '不存在的服务';
    input!.dispatchEvent(new Event('input', { bubbles: true }));
    await flush();
    expect(root.textContent ?? '').toContain('没有匹配「不存在的服务」的MCP。');

    const registerBtn = buttonByText(root, '注册外部服务');
    expect(registerBtn).not.toBeNull();
    registerBtn!.click();
    await flush();
    expect(bodyPlaceholder('如 weather_demo')).not.toBeNull();
  });
});

describe('Q1 MCP 空列表引导卡与成员只读', () => {
  it('管理员空列表：引导卡有标题/说明/主按钮，点主按钮打开注册表单；计数与底部合计不显示', async () => {
    api.listAssistantMcpServers.mockResolvedValue([]);
    const root = await mount('mcp');
    const text = root.textContent ?? '';
    expect(text).toContain('还没有连接外部服务');
    expect(text).toContain('连上之后，助手就能用这个服务提供的工具，比如查单位资料、调企业系统。由管理员统一注册，注册后全单位可用。');
    expect(root.querySelector('.sk-count')).toBeNull();
    expect(root.querySelector('.sk-foot')).toBeNull();
    expect(text).not.toContain('0 / 0 项');
    expect(text).not.toContain('共 0 个');

    const guide = root.querySelector('.sk-guide');
    expect(guide).not.toBeNull();
    // WS-03：空列表只留引导卡一处主按钮，工具栏不再重复出现「注册外部服务」
    expect(root.querySelector('.sk-bar')?.textContent ?? '').not.toContain('注册外部服务');
    expect([...root.querySelectorAll('button')].filter((b) => (b.textContent ?? '').trim() === '注册外部服务')).toHaveLength(1);
    const guideBtn = buttonByText(guide!, '注册外部服务');
    expect(guideBtn).not.toBeNull();
    guideBtn!.click();
    await flush();
    expect(bodyPlaceholder('如 weather_demo')).not.toBeNull();
  });

  it('成员只读空列表：只看到只读说明，不显示引导卡主按钮与工具栏注册按钮', async () => {
    useUserStore().permissions = [];
    useUserStore().roles = ['member'];
    api.listAssistantMcpMembers.mockResolvedValue([]);
    const root = await mount('mcp');
    const text = root.textContent ?? '';
    expect(text).toContain('平台还没有开放外部服务给你。');
    expect(root.querySelector('.sk-guide')).toBeNull();
    expect(buttonByText(root, '注册外部服务')).toBeNull();
    expect(root.querySelector('.sk-count')).toBeNull();
    expect(root.querySelector('.sk-foot')).toBeNull();
  });

  it('MCP 有数据时照旧显示计数与底部合计，不显示引导卡', async () => {
    const root = await mount('mcp');
    const text = root.textContent ?? '';
    expect(root.querySelector('.sk-count')?.textContent?.trim()).toBe('1 / 1 项');
    expect(root.querySelector('.sk-foot')?.textContent ?? '').toContain('共 1 个');
    expect(root.querySelector('.sk-guide')).toBeNull();
  });

  it('MCP 加载失败时保留失败态与重试；重试后恢复列表', async () => {
    api.listAssistantMcpServers.mockRejectedValueOnce(new Error('Network Error'));
    const root = await mount('mcp');
    const alert = root.querySelector('.sk-error');
    expect(alert).not.toBeNull();
    expect(alert!.textContent ?? '').toContain('MCP清单没读出来');
    const retry = buttonByText(alert!, '重试');
    expect(retry).not.toBeNull();
    retry!.click();
    await flush();
    expect(root.querySelector('.sk-error')).toBeNull();
    expect(root.querySelector('.sk-count')?.textContent?.trim()).toBe('1 / 1 项');
  });
});

describe('Q1 WS-03：空列表不显示两处「0 个」', () => {
  it('技能为空时引导空态只出现一次说明，计数与底部合计都不显示', async () => {
    api.getAssistantSkillCatalog.mockResolvedValue([]);
    const root = await mount('skills');
    const text = root.textContent ?? '';
    expect(text).toContain('还没有可用的技能。');
    expect(text.split('还没有可用的技能。').length - 1).toBe(1);
    expect(root.querySelector('.sk-count')).toBeNull();
    expect(root.querySelector('.sk-foot')).toBeNull();
  });

  it('技能有数据时显示「x / y 项」与底部合计', async () => {
    const root = await mount('skills');
    expect(root.querySelector('.sk-count')?.textContent?.trim()).toBe('2 / 2 项');
    expect(root.querySelector('.sk-foot')?.textContent ?? '').toContain('共 2 个');
  });
});
