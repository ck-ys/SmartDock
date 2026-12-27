// @vitest-environment jsdom
/**
 * 演示模式开关在「系统设置」落点页（/agent/deployment）的真实组件挂载与交互测试。
 *
 * 多审假绿灯回修：旧版只用 readFileSync 扫字符串——席 3 实测删掉 `v-if="canEditDemoSwitch"` 仍全绿。
 * 这里用 createApp 挂载真实页面组件（ElSwitch 用原生 checkbox 替身渲染其事件契约），断言：
 * ① 有/无 system:config:edit 权限时开关卡的显隐与接口调用；② 点击切换确实调 updateDemoSwitch，失败回滚；
 * ③ 样式区不重复粘贴卡片规则、且内嵌布局用 `.dep-ws.is-embedded .dep-main` 而不是裸 `.dep-main` 覆盖全局宽度。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick, type App } from 'vue';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { buildAgentNav } from '../agentNav';

const mocks = vi.hoisted(() => ({
  perms: ['system:config:edit'] as string[],
  getDemoSwitch: vi.fn(),
  updateDemoSwitch: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
  storeFetch: vi.fn().mockResolvedValue(null)
}));

vi.mock('@/utils/permission', () => ({
  checkPermi: (need: string[]) => need.some((p) => mocks.perms.includes(p) || mocks.perms.includes('*:*:*'))
}));
vi.mock('@/api/smartdock/demo', () => ({
  getDemoSwitch: mocks.getDemoSwitch,
  updateDemoSwitch: mocks.updateDemoSwitch
}));
vi.mock('@/api/smartdock/deployment', () => ({
  changeDeploymentMode: vi.fn()
}));
vi.mock('@/store/modules/deployment', () => ({
  useDeploymentStore: () => ({
    vo: {
      mode: 'solo',
      version: 1,
      canChange: false,
      downgrade: { allowed: false, target: null, checks: [] }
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
    ElMessage: { success: mocks.success, error: mocks.error, warning: vi.fn() },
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

async function mountPage(): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp(DeploymentPage, { embedded: true });
  app.mount(host);
  await flush();
  return host;
}

beforeEach(() => {
  mocks.perms = ['system:config:edit'];
  mocks.getDemoSwitch.mockReset().mockResolvedValue({ data: { enabled: false } });
  mocks.updateDemoSwitch.mockReset().mockResolvedValue({ data: { enabled: true } });
  mocks.success.mockClear();
  mocks.error.mockClear();
});

afterEach(async () => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
});

describe('系统设置落点页的演示开关（真实组件挂载）', () => {
  it('有 system:config:edit 权限：渲染开关卡、读开关状态，点击切换调 updateDemoSwitch(true)', async () => {
    mocks.getDemoSwitch.mockResolvedValue({ data: { enabled: false } });
    const root = await mountPage();

    const card = root.querySelector('.dep-demo-card') as HTMLElement;
    expect(card, '有权限时必须渲染演示开关卡').not.toBeNull();
    expect(card.textContent).toContain('演示模式');
    expect(mocks.getDemoSwitch).toHaveBeenCalledTimes(1);
    expect(card.textContent).toContain('已关闭');

    const input = card.querySelector('.el-switch') as HTMLElement;
    (card.querySelector('input.el-switch__input') as HTMLInputElement).click();
    await flush();

    expect(mocks.updateDemoSwitch).toHaveBeenCalledWith(true);
    expect(mocks.success).toHaveBeenCalled();
    expect(card.textContent).toContain('已开启');
  });

  it('开关保存失败时回滚显示为原状态', async () => {
    mocks.getDemoSwitch.mockResolvedValue({ data: { enabled: false } });
    mocks.updateDemoSwitch.mockRejectedValue(new Error('网络异常'));
    const root = await mountPage();

    const card = root.querySelector('.dep-demo-card') as HTMLElement;
    const input = card.querySelector('.el-switch') as HTMLElement;
    (card.querySelector('input.el-switch__input') as HTMLInputElement).click();
    await flush();

    expect(mocks.error).toHaveBeenCalled();
    expect(card.textContent).toContain('已关闭');
  });

  it('没有 system:config:edit 权限：不渲染开关卡，也不读开关接口（删掉 v-if 本条必红）', async () => {
    mocks.perms = ['agentws:workspace:use'];
    const root = await mountPage();

    expect(root.querySelector('.dep-demo-card')).toBeNull();
    expect(mocks.getDemoSwitch).not.toHaveBeenCalled();
  });

  it('部署开关 API 走 request.ts 封装，TS 类型与后端 SwitchVo 对齐只有 enabled', () => {
    const api = readFileSync(resolve(__dirname, '../../../../api/smartdock/demo/index.ts'), 'utf8');
    expect(api).toContain("from '@/utils/request'");
    expect(api).toContain("url: '/demo/mode/switch'");
    expect(api).not.toMatch(/import\s+axios\s+from/);
    expect(api).not.toContain('demoAccountExists');
  });

  it('样式不污染独立页布局：卡片规则只一份、内嵌宽度选择器为 .dep-ws.is-embedded .dep-main、无裸 .dep-main 覆盖', () => {
    const style = readFileSync(resolve(__dirname, './index.vue'), 'utf8');
    const scopedStyle = style.slice(style.indexOf('<style'));
    expect(scopedStyle.match(/^\.dep-demo-card \{/gm)?.length).toBe(1);
    expect(scopedStyle).toContain('.dep-ws.is-embedded .dep-main {');
    expect(scopedStyle).not.toMatch(/(^|\n)\.dep-main \{\n\s*max-width: none/);
  });

  it('工作台左栏收窄口径：演示账号无自动化/能力中心权限时不给这两项', () => {
    const demoNav = buildAgentNav({ permissions: ['smartdock:assistant:use', 'agentws:workspace:use'], marketReady: false }).primary;
    expect(demoNav.map((r) => r.label)).toEqual(['专家']);
    const adminNav = buildAgentNav({ permissions: ['*:*:*'], marketReady: true }).primary.map((r) => r.label);
    expect(adminNav).toContain('自动化');
    expect(adminNav).toContain('能力中心');
  });
});
