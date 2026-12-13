import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';

/** 工单 F1 §6：store 单飞 / applyResult 重算 / 监听器 / 广播（API 换假函数，不发真请求） */
vi.mock('@/api/smartdock/module', () => ({
  getModuleCatalog: vi.fn()
}));

import { getModuleCatalog, type ModuleCatalog, type ModuleKey, type ModuleVo } from '@/api/smartdock/module';
import { MODULE_ORDER, useModuleStore } from './module';

function makeModule(key: ModuleKey, enabled: boolean, over: Partial<ModuleVo> = {}): ModuleVo {
  return {
    moduleKey: key,
    label: key,
    description: '',
    enabled,
    dependsOn: key === 'mission' ? ['profile'] : key === 'file_security' ? ['risk'] : [],
    dependents: key === 'profile' ? ['mission'] : key === 'risk' ? ['file_security'] : [],
    optionalIntegrations: [],
    entryPath: `/biz/${key}`,
    canDisable: !enabled,
    disableBlockedBy: [],
    ...over
  };
}

function makeCatalog(modules: ModuleVo[]): ModuleCatalog {
  return {
    modules,
    canEdit: true,
    hasEditPermission: true,
    deploymentMode: 'org',
    editHint: '成员只读；由 owner 或平台管理员开启',
    restorePoint: null
  };
}

function allOf(mods: Partial<Record<ModuleKey, boolean>>): Record<ModuleKey, boolean> {
  const out = {} as Record<ModuleKey, boolean>;
  for (const key of MODULE_ORDER) out[key] = mods[key] === true;
  return out;
}

async function waitFor(fn: () => boolean, timeout = 2000) {
  const start = Date.now();
  while (!fn()) {
    if (Date.now() - start > timeout) throw new Error('waitFor 超时');
    await new Promise((r) => setTimeout(r, 5));
  }
}

describe('module store', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    vi.mocked(getModuleCatalog).mockReset();
  });

  it('并发两次 fetch 只发一次请求，两调用方都能看到目录', async () => {
    let resolveApi: (v: { data: ModuleCatalog }) => void = () => {};
    vi.mocked(getModuleCatalog).mockReturnValue(
      new Promise((r) => {
        resolveApi = r;
      }) as any
    );
    const store = useModuleStore();
    const p1 = store.fetch();
    const p2 = store.fetch();
    resolveApi({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, false))) });
    await Promise.all([p1, p2]);
    expect(getModuleCatalog).toHaveBeenCalledTimes(1);
    expect(store.loaded).toBe(true);
    expect(store.loading).toBe(false);
    expect(store.modules).toHaveLength(5);
    expect(store.canEdit).toBe(true);
    expect(store.catalog?.hasEditPermission).toBe(true);
  });

  it('已加载且不 force 时不再发请求；force 会重取', async () => {
    vi.mocked(getModuleCatalog).mockResolvedValue({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, false))) } as any);
    const store = useModuleStore();
    await store.fetch();
    await store.fetch();
    expect(getModuleCatalog).toHaveBeenCalledTimes(1);
    await store.fetch(true);
    expect(getModuleCatalog).toHaveBeenCalledTimes(2);
  });

  it('失败不抛，置 error；下次 fetch 可以重试成功', async () => {
    vi.mocked(getModuleCatalog)
      .mockRejectedValueOnce(new Error('后端接口连接异常'))
      .mockResolvedValueOnce({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, false))) } as any);
    const store = useModuleStore();
    await expect(store.fetch()).resolves.toBeUndefined();
    expect(store.error).toBe(true);
    expect(store.loaded).toBe(false);
    await store.fetch();
    expect(store.error).toBe(false);
    expect(store.loaded).toBe(true);
  });

  it('applyResult 更新启用状态，canDisable / disableBlockedBy 按新状态重算', async () => {
    const moduleList = [
      makeModule('profile', true, { disableBlockedBy: ['mission'] }),
      makeModule('billing', false),
      makeModule('risk', false),
      makeModule('mission', true, { canDisable: true }),
      makeModule('file_security', false)
    ];
    vi.mocked(getModuleCatalog).mockResolvedValue({ data: makeCatalog(moduleList) } as any);
    const store = useModuleStore();
    await store.fetch();

    expect(store.isEnabled('profile')).toBe(true);
    expect(store.enabledCount).toBe(2);

    store.applyResult({
      changed: [{ moduleKey: 'mission', label: '任务', before: '0', after: '1' }],
      after: allOf({ profile: true, billing: false, risk: false, mission: false, file_security: false }),
      restoreAvailable: false
    });

    const profile = store.modules.find((m) => m.moduleKey === 'profile');
    const mission = store.modules.find((m) => m.moduleKey === 'mission');
    expect(mission?.enabled).toBe(false);
    expect(profile?.canDisable).toBe(true);
    expect(profile?.disableBlockedBy).toEqual([]);
    expect(store.enabledCount).toBe(1);
    expect(store.isAllClosed).toBe(false);
    expect(store.entryPath('profile')).toBe('/biz/profile');
  });

  it('after 里缺的 key 按 false；restoreAvailable=false 时恢复点置空', async () => {
    const moduleList = MODULE_ORDER.map((k) => makeModule(k, true));
    vi.mocked(getModuleCatalog).mockResolvedValue({
      data: {
        ...makeCatalog(moduleList),
        restorePoint: { batchId: 'b1', closedAt: '2026-12-14 10:00:00', modules: ['profile', 'mission'] }
      }
    } as any);
    const store = useModuleStore();
    await store.fetch();
    expect(store.restorePoint?.batchId).toBe('b1');

    store.applyResult({
      changed: [],
      after: { profile: true } as unknown as Record<ModuleKey, boolean>,
      restoreAvailable: true,
      restorePoint: { batchId: 'b2', closedAt: '2026-12-14 11:00:00', modules: ['profile'] }
    });
    expect(store.isEnabled('profile')).toBe(true);
    expect(store.isEnabled('billing')).toBe(false);
    expect(store.restorePoint?.batchId).toBe('b2');

    store.applyResult({ changed: [], after: allOf({}), restoreAvailable: false });
    expect(store.restorePoint).toBeNull();
    expect(store.isAllClosed).toBe(true);
  });

  it('监听器收到 after 与 changed；取消登记后不再收到', async () => {
    vi.mocked(getModuleCatalog).mockResolvedValue({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, false))) } as any);
    const store = useModuleStore();
    await store.fetch();

    const seen: Array<{ after: Record<ModuleKey, boolean>; changed: unknown[] }> = [];
    const off = store.onChange((payload) => seen.push(payload as any));

    store.applyResult({
      changed: [{ moduleKey: 'billing', label: '计费', before: '1', after: '0' }],
      after: allOf({ billing: true }),
      restoreAvailable: false
    });
    expect(seen).toHaveLength(1);
    expect(seen[0].after.billing).toBe(true);
    expect(seen[0].changed).toHaveLength(1);

    off();
    store.applyResult({ changed: [], after: allOf({}), restoreAvailable: false });
    expect(seen).toHaveLength(1);
  });

  it('reset 清空目录；换人登录前在飞的请求回来时作废，不回填上一个账号的目录', async () => {
    let resolveApi: (v: { data: ModuleCatalog }) => void = () => {};
    vi.mocked(getModuleCatalog).mockReturnValue(
      new Promise((r) => {
        resolveApi = r;
      }) as any
    );
    const store = useModuleStore();
    const pending = store.fetch();
    store.reset();
    resolveApi({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, true))) });
    await pending;
    expect(store.modules).toEqual([]);
    expect(store.loaded).toBe(false);
    expect(store.loading).toBe(false);

    vi.mocked(getModuleCatalog).mockResolvedValue({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, false))) } as any);
    await store.fetch();
    expect(store.loaded).toBe(true);
    expect(store.modules).toHaveLength(5);
  });

  it('收到别的标签页的广播后更新状态并调本地监听器（changed 为空）', async () => {
    vi.mocked(getModuleCatalog).mockResolvedValue({ data: makeCatalog(MODULE_ORDER.map((k) => makeModule(k, false))) } as any);
    const store = useModuleStore();
    await store.fetch();

    const seen: Array<{ after: Record<ModuleKey, boolean>; changed: unknown[] }> = [];
    store.onChange((payload) => seen.push(payload as any));

    const external = new BroadcastChannel('smartdock:module');
    (external as unknown as { unref?: () => void }).unref?.();
    try {
      external.postMessage({ after: allOf({ billing: true, risk: true }) });
      await waitFor(() => store.isEnabled('billing'));
      expect(store.isEnabled('billing')).toBe(true);
      expect(store.isEnabled('risk')).toBe(true);
      expect(store.enabledCount).toBe(2);
      expect(seen.length).toBeGreaterThan(0);
      expect(seen[seen.length - 1].changed).toEqual([]);
    } finally {
      external.close();
    }
  });
});
