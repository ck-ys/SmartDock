// @vitest-environment jsdom
/**
 * 被挡记录统计卡组件行为（Q3-1）：
 * - compact=true（工作台设置页）：只出一条线「近 7 天被挡 N 次」+「去企业后台看明细 ↗」，
 *   隐藏三个数字框、角色说明、按天 / 按租户明细、刷新按钮；保留加载 / 错误 / 重试语义，失败不伪装成 0；
 * - compact 默认 false（企业后台）：完整保留三个数字框 + 角色说明 + 按天 / 按租户明细 + 刷新按钮。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';

const statsApi = vi.hoisted(() => ({
  getBlockedCapabilityStats: vi.fn()
}));
vi.mock('@/api/smartdock/assistant/blockedCapability', () => ({
  getBlockedCapabilityStats: (...args: unknown[]) => statsApi.getBlockedCapabilityStats(...args)
}));

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => routerMock };
});
vi.mock('@/router', () => ({ ASSISTANT_ADMIN_PATH: '/ai/assistant-admin' }));

import BlockedCapabilityStats from './BlockedCapabilityStats.vue';

const FULL_STATS = {
  todayCount: 2,
  tenantTodayCount: 1,
  total: 5,
  byDay: [{ day: '2026-12-27', count: 2 }],
  byTenant: [{ tenantId: '000000', tenantName: '默认企业', count: 5 }]
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

function cleanup(): void {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  cleanup();
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(BlockedCapabilityStats, props)
  });
  app.mount(host);
  await flush();
  return host;
}

function norm(text: string | null | undefined): string {
  return (text ?? '').replace(/\s+/g, ' ').trim();
}

beforeEach(() => {
  vi.clearAllMocks();
  statsApi.getBlockedCapabilityStats.mockResolvedValue(FULL_STATS);
});

afterEach(() => {
  cleanup();
});

describe('BlockedCapabilityStats：compact 紧凑线与后台默认完整视图', () => {
  it('compact=true 只出一条线 + 后台明细链接，隐藏三个数字框 / 角色说明 / 按天按租户明细 / 刷新按钮', async () => {
    const root = await mount({ compact: true });
    const text = norm(root.textContent);
    expect(text).toContain('近 7 天被挡 5 次');
    expect(text).toContain('去企业后台看明细 ↗');
    expect(root.querySelector('.bcs-compact-line')).not.toBeNull();
    expect(root.querySelector('.bcs-metrics')).toBeNull();
    expect(root.querySelector('.bcs-lists')).toBeNull();
    expect(root.querySelector('.bcs-top')).toBeNull();
    expect(text).not.toContain('今日');
    expect(text).not.toContain('本租户今日');
    expect(text).not.toContain('平台管理员');
    expect(text).not.toContain('按天');
    expect(text).not.toContain('按租户');
    expect(text).not.toContain('刷新');
    expect(statsApi.getBlockedCapabilityStats).toHaveBeenCalledWith(7);

    (root.querySelector('.bcs-admin-link') as HTMLButtonElement).click();
    await flush();
    expect(routerMock.push).toHaveBeenCalledWith({ path: '/ai/assistant-admin', query: { tab: 'runtime' } });
  });

  it('compact=true 保留加载 / 错误 / 重试语义：加载中与失败都不伪装成 0', async () => {
    let resolveReq!: (v: unknown) => void;
    statsApi.getBlockedCapabilityStats.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveReq = resolve;
        })
    );
    const loadingRoot = await mount({ compact: true });
    const loadingText = norm(loadingRoot.textContent);
    expect(loadingText).toContain('正在读取被挡记录…');
    expect(loadingText).not.toContain('被挡 0 次');
    resolveReq(FULL_STATS);
    await flush();
    expect(norm(loadingRoot.textContent)).toContain('近 7 天被挡 5 次');

    statsApi.getBlockedCapabilityStats.mockRejectedValueOnce(new Error('统计接口挂了'));
    const errorRoot = await mount({ compact: true });
    const errorText = norm(errorRoot.textContent);
    expect(errorText).toContain('被挡记录没读出来');
    expect(errorText).toContain('统计接口挂了');
    expect(errorText).toContain('重试');
    expect(errorText).not.toContain('被挡 0 次');

    statsApi.getBlockedCapabilityStats.mockResolvedValueOnce(FULL_STATS);
    (errorRoot.querySelector('.bcs-error button') as HTMLButtonElement).click();
    await flush();
    expect(norm(errorRoot.textContent)).toContain('近 7 天被挡 5 次');
  });

  it('compact=true 已有旧数据后刷新失败：保留旧值并显示错误行，不伪装成 0', async () => {
    let exposed: { refresh: () => Promise<void> } | null = null;
    cleanup();
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({
      render: () =>
        h(BlockedCapabilityStats, {
          compact: true,
          ref: (el: unknown) => {
            exposed = el as { refresh: () => Promise<void> } | null;
          }
        })
    });
    app.mount(host);
    await flush();
    expect(norm(host.textContent)).toContain('近 7 天被挡 5 次');
    expect(typeof exposed!.refresh).toBe('function');

    statsApi.getBlockedCapabilityStats.mockRejectedValueOnce(new Error('刷新失败'));
    await exposed!.refresh();
    await flush();
    const text = norm(host.textContent);
    expect(text).toContain('近 7 天被挡 5 次');
    expect(text).toContain('刷新失败');
    expect(text).not.toContain('被挡 0 次');
  });

  it('compact 未传（后台默认 false）：完整显示三个数字框 + 角色说明 + 按天 / 按租户明细 + 刷新按钮', async () => {
    const root = await mount();
    const text = norm(root.textContent);
    expect(text).toContain('今日');
    expect(text).toContain('本租户今日');
    expect(text).toContain('近 7 天');
    expect(text).toContain('平台管理员');
    expect(text).toContain('按天');
    expect(text).toContain('按租户');
    expect(text).toContain('默认企业');
    expect(text).toContain('刷新');
    expect(root.querySelector('.bcs-metrics')).not.toBeNull();
    expect(root.querySelector('.bcs-lists')).not.toBeNull();
    expect(root.querySelector('.bcs-compact-line')).toBeNull();
    expect(text).not.toContain('去企业后台看明细');
  });

  it('compact=false 显式传参仍走完整视图', async () => {
    const root = await mount({ compact: false });
    expect(root.querySelector('.bcs-metrics')).not.toBeNull();
    expect(root.querySelector('.bcs-compact-line')).toBeNull();
  });
});
