/**
 * @vitest-environment jsdom
 *
 * 工单 C §2：设置 › 技能 › 「技能库 / 专家包」页签
 * - 文案：技能库 N（N=技能清单总行数，读不到不显示数字）、专家包 M（M=已安装专家包个数，未加载 / 失败不显示数字）
 * - aria-selected 与选中态计算样式：选中加粗 + 2px 主色下划线；未选中常规字重、无底色
 * - 两个真实宿主：SettingsCapabilityPanel（设置壳）与 SettingsAgentCapabilitySkeleton（技能分节骨架）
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
import SettingsCapabilityPanel from './SettingsCapabilityPanel.vue';
import SettingsAgentCapabilitySkeleton from './SettingsAgentCapabilitySkeleton.vue';

const CATALOG = Array.from({ length: 5 }, (_, i) => ({
  id: `skill-${i + 1}`,
  name: `技能${i + 1}`,
  desc: `说明${i + 1}`,
  minRole: 'member',
  available: true,
  disabledReason: '',
  moduleKey: 'core'
}));

const INSTALLED = [1, 2, 3].map((i) => ({
  packageId: `pkg-${i}`,
  name: `专家包${i}`,
  displayName: '',
  description: '',
  license: 'MIT',
  currentVersion: '1.0.0',
  latestVersion: '1.0.0',
  sourceKind: 'builtin',
  sourceUrl: '',
  installedAt: '2026-12-23T09:00:00+08:00',
  installedBy: '管理员',
  hasUpdate: false,
  localModified: false
}));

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
  api.listAssistantMcpServers.mockResolvedValue([]);
  api.pageAssistantActionAudit.mockResolvedValue({ rows: [], total: 0 });
  api.pageAssistantMcpCallLog.mockResolvedValue({ rows: [], total: 0 });
  api.getAssistantSkillLibraryAvailable.mockResolvedValue([]);
  api.getAssistantSkillLibrarySources.mockResolvedValue([]);
  api.getAssistantSkillSelfInstallPolicy.mockResolvedValue(null);
  api.listExpertPackages.mockResolvedValue({
    builtinSkills: { total: 0, items: [] },
    recommendedPackages: [],
    installedPackages: INSTALLED
  });
}

async function mount(node: () => ReturnType<typeof h>): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: node });
  app.mount(host);
  await flush();
  return host;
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
  useUserStore().permissions = [];
  resetApi();
});

function tabs(root: HTMLElement, selector: string): [HTMLElement, HTMLElement] {
  const list = root.querySelectorAll<HTMLElement>(selector);
  expect(list.length).toBe(2);
  return [list[0], list[1]];
}

function expectTabStyles(selected: HTMLElement, unselected: HTMLElement): void {
  const on = getComputedStyle(selected);
  const off = getComputedStyle(unselected);
  expect(selected.getAttribute('aria-selected')).toBe('true');
  expect(unselected.getAttribute('aria-selected')).toBe('false');
  expect(Number(on.fontWeight)).toBeGreaterThanOrEqual(600);
  expect(on.borderBottomWidth).toBe('2px');
  expect(on.borderBottomStyle).toBe('solid');
  expect(selected.style.borderBottomColor).toBe('var(--el-color-primary)');
  expect(['transparent', 'rgba(0, 0, 0, 0)']).toContain(on.background);
  expect(Number(off.fontWeight)).toBeLessThan(600);
  expect(off.borderBottomWidth).toBe('2px');
  expect(['transparent', 'rgba(0, 0, 0, 0)']).toContain(off.borderBottomColor);
  expect(unselected.style.borderBottomColor).toBe('transparent');
  expect(['transparent', 'rgba(0, 0, 0, 0)']).toContain(off.background);
}

describe('设置 › 技能页签 · SettingsCapabilityPanel（成员只读）', () => {
  it('文案「技能库 5 / 专家包 3」；切页签后选中态加粗 + 2px 主色下划线', async () => {
    const root = await mount(() => h(SettingsCapabilityPanel, { section: 'skills', scope: 'company', scopeEpoch: 1 }));
    const [libTab, pkgTab] = tabs(root, '.cap-skill-tab');
    expect(libTab.textContent?.trim()).toBe('技能库 5');
    expect(pkgTab.textContent?.trim()).toBe('专家包 3');
    expectTabStyles(libTab, pkgTab);

    pkgTab.click();
    await flush();
    expect(pkgTab.textContent?.trim()).toBe('专家包 3');
    expectTabStyles(pkgTab, libTab);

    libTab.click();
    await flush();
    expect(libTab.getAttribute('aria-selected')).toBe('true');
  });

  it('技能目录读取失败：技能库页签不显示数字', async () => {
    api.getAssistantSkillCatalog.mockRejectedValueOnce(new Error('Network Error'));
    const root = await mount(() => h(SettingsCapabilityPanel, { section: 'skills', scope: 'company', scopeEpoch: 1 }));
    const [libTab, pkgTab] = tabs(root, '.cap-skill-tab');
    expect(libTab.textContent?.trim()).toBe('技能库');
    expect(pkgTab.textContent?.trim()).toBe('专家包 3');
  });

  it('专家包面板读取失败：专家包页签不显示数字', async () => {
    api.listExpertPackages.mockRejectedValueOnce(new Error('Network Error'));
    const root = await mount(() => h(SettingsCapabilityPanel, { section: 'skills', scope: 'company', scopeEpoch: 1 }));
    const [libTab, pkgTab] = tabs(root, '.cap-skill-tab');
    pkgTab.click();
    await flush();
    expect(libTab.textContent?.trim()).toBe('技能库 5');
    expect(pkgTab.textContent?.trim()).toBe('专家包');
  });
});

describe('设置 › 技能页签 · SettingsAgentCapabilitySkeleton（成员只读）', () => {
  it('文案「技能库 5 / 专家包 3」；切页签后选中态加粗 + 2px 主色下划线', async () => {
    const root = await mount(() =>
      h(SettingsAgentCapabilitySkeleton, { section: 'skills', scope: 'company', scopeEpoch: 1 })
    );
    const [libTab, pkgTab] = tabs(root, '.sk-tab');
    expect(libTab.textContent?.trim()).toBe('技能库 5');
    expect(pkgTab.textContent?.trim()).toBe('专家包 3');
    expectTabStyles(libTab, pkgTab);

    pkgTab.click();
    await flush();
    expect(pkgTab.textContent?.trim()).toBe('专家包 3');
    expectTabStyles(pkgTab, libTab);

    libTab.click();
    await flush();
    expect(libTab.getAttribute('aria-selected')).toBe('true');
  });

  it('技能清单读取失败：技能库页签不显示数字；专家包读取失败：专家包页签不显示数字', async () => {
    api.getAssistantSkillCatalog.mockRejectedValueOnce(new Error('Network Error'));
    api.listExpertPackages.mockRejectedValueOnce(new Error('Network Error'));
    const root = await mount(() =>
      h(SettingsAgentCapabilitySkeleton, { section: 'skills', scope: 'company', scopeEpoch: 1 })
    );
    const [libTab, pkgTab] = tabs(root, '.sk-tab');
    expect(libTab.textContent?.trim()).toBe('技能库');
    expect(pkgTab.textContent?.trim()).toBe('专家包');
    pkgTab.click();
    await flush();
    expect(pkgTab.textContent?.trim()).toBe('专家包');
  });
});
