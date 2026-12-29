// @vitest-environment jsdom
/**
 * Q8.1 / Q8.11 部署形态页文案守卫（真实组件挂载）：
 * 后端字段可能仍返回旧叫法（owner / 小团队）时，页面必须统一显示为「负责人」「团队部署」，
 * 不能把英文 owner 或与按钮不一致的「小团队」直接上屏。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick, type App } from 'vue';

const mocks = vi.hoisted(() => ({
  storeFetch: vi.fn().mockResolvedValue(null)
}));

vi.mock('@/utils/permission', () => ({
  checkPermi: () => false
}));
vi.mock('@/api/smartdock/demo', () => ({
  getDemoSwitch: vi.fn().mockResolvedValue({ data: { enabled: false } }),
  updateDemoSwitch: vi.fn()
}));
vi.mock('@/api/smartdock/deployment', () => ({
  changeDeploymentMode: vi.fn()
}));
vi.mock('@/store/modules/deployment', () => ({
  useDeploymentStore: () => ({
    vo: {
      mode: 'org',
      version: 1,
      canChange: true,
      downgrade: {
        allowed: false,
        target: 'shared',
        checks: [
          { key: 'roles', label: 'owner 之外的角色 = 0', value: 1, ok: false, hint: '还有账号挂着「运营」角色。改回「小团队」前，请先把他们改成普通成员' }
        ]
      }
    },
    loading: false,
    error: '',
    fetch: mocks.storeFetch,
    apply: vi.fn()
  })
}));
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<Record<string, unknown>>();
  return {
    ...actual,
    ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
    ElMessageBox: { confirm: vi.fn() }
  };
});

import DeploymentPage from './index.vue';

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp(DeploymentPage, { embedded: true });
  app.mount(host);
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
});

describe('部署形态页文案统一（Q8.1 / Q8.11）', () => {
  it('检查项标题与提示不出现英文 owner，也不出现「小团队」旧叫法', async () => {
    await flush();
    const text = host!.textContent || '';
    expect(text).toContain('负责人之外的角色 = 0');
    expect(text).toContain('改回「团队部署」前');
    expect(text).not.toMatch(/owner/i);
    expect(text).not.toContain('小团队');
  });

  it('页面按钮与正文统一叫「团队部署 / 单人部署」', async () => {
    await flush();
    const text = host!.textContent || '';
    expect(text).toContain('团队部署');
    expect(text).toContain('单人部署');
  });
});
