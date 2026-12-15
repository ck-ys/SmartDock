import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';

/** 工单 F2 §7：store 单飞与 apply（API 换假函数，不发真请求） */
vi.mock('@/api/smartdock/deployment', () => ({
  getDeployment: vi.fn(),
  changeDeploymentMode: vi.fn()
}));

import { getDeployment, type DeploymentVo } from '@/api/smartdock/deployment';
import { useDeploymentStore } from './deployment';

function makeVo(over: Partial<DeploymentVo> = {}): DeploymentVo {
  return {
    mode: 'solo',
    modeLabel: '单人',
    ownerUserId: 1,
    owner: true,
    canChange: true,
    tenantCount: 1,
    userCount: 1,
    version: 1,
    updatedAt: '2026-12-14 10:00:00',
    setupPending: false,
    suggestedMode: 'solo',
    downgrade: { allowed: false, target: null, checks: [] },
    ...over
  };
}

describe('deployment store', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    vi.mocked(getDeployment).mockReset();
  });

  it('并发两次 fetch 只发一次请求，两调用方都拿到同一份 VO', async () => {
    let resolveApi: (v: { data: DeploymentVo }) => void = () => {};
    vi.mocked(getDeployment).mockReturnValue(
      new Promise((r) => {
        resolveApi = r;
      }) as any
    );
    const store = useDeploymentStore();
    const p1 = store.fetch();
    const p2 = store.fetch();
    resolveApi({ data: makeVo() });
    const [v1, v2] = await Promise.all([p1, p2]);
    expect(getDeployment).toHaveBeenCalledTimes(1);
    expect(v1).toEqual(v2);
    expect(store.vo?.mode).toBe('solo');
    expect(store.loaded).toBe(true);
    expect(store.loading).toBe(false);
  });

  it('已加载且不 force 时不再发请求；force 会重取', async () => {
    vi.mocked(getDeployment).mockResolvedValue({ data: makeVo() } as any);
    const store = useDeploymentStore();
    await store.fetch();
    await store.fetch();
    expect(getDeployment).toHaveBeenCalledTimes(1);
    await store.fetch(true);
    expect(getDeployment).toHaveBeenCalledTimes(2);
  });

  it('失败不抛，置 error；下次 fetch 可以重试成功', async () => {
    vi.mocked(getDeployment).mockRejectedValueOnce(new Error('后端接口连接异常')).mockResolvedValueOnce({ data: makeVo() } as any);
    const store = useDeploymentStore();
    await expect(store.fetch()).resolves.toBeNull();
    expect(store.error).toBe('后端接口连接异常');
    expect(store.loaded).toBe(false);
    await store.fetch();
    expect(store.error).toBe('');
    expect(store.vo).not.toBeNull();
  });

  it('apply 覆盖 VO 并点亮 loaded；getters 跟着 VO 走', () => {
    const store = useDeploymentStore();
    expect(store.mode).toBeNull();
    expect(store.setupPending).toBe(false);
    expect(store.canChange).toBe(false);
    store.apply(makeVo({ mode: 'org', modeLabel: '组织', setupPending: true, canChange: true }));
    expect(store.loaded).toBe(true);
    expect(store.mode).toBe('org');
    expect(store.isOrg).toBe(true);
    expect(store.isSolo).toBe(false);
    expect(store.setupPending).toBe(true);
    expect(store.canChange).toBe(true);
    store.apply(makeVo({ mode: 'shared' }));
    expect(store.isShared).toBe(true);
  });

  it('reset 清空；reset 之后在飞的旧请求回来不回填（换人登录不带走上一个人的形态）', async () => {
    let resolveOld: (v: { data: DeploymentVo }) => void = () => {};
    vi.mocked(getDeployment).mockReturnValueOnce(
      new Promise((r) => {
        resolveOld = r;
      }) as any
    );
    const store = useDeploymentStore();
    const old = store.fetch();
    store.reset();
    expect(store.loaded).toBe(false);
    expect(store.vo).toBeNull();
    // 新账号的请求照常可发（旧在飞不算数）
    vi.mocked(getDeployment).mockResolvedValueOnce({ data: makeVo({ mode: 'org', owner: false, ownerUserId: 9 }) } as any);
    const fresh = await store.fetch();
    expect(fresh?.mode).toBe('org');
    // 旧请求这时才回来：必须作废，不能把旧账号的 solo/owner 覆盖上去
    resolveOld({ data: makeVo() });
    expect(await old).toBeNull();
    expect(store.vo?.mode).toBe('org');
    expect(store.vo?.ownerUserId).toBe(9);
    expect(store.loading).toBe(false);
  });

  it('reset 后已加载状态也清掉，下次 fetch 会真的再发请求', async () => {
    vi.mocked(getDeployment).mockResolvedValue({ data: makeVo() } as any);
    const store = useDeploymentStore();
    await store.fetch();
    expect(store.loaded).toBe(true);
    store.reset();
    await store.fetch();
    expect(getDeployment).toHaveBeenCalledTimes(2);
  });
});
