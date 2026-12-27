// @vitest-environment jsdom
/**
 * 登录页「进入演示」横条的真实组件挂载与点击测试（多审假绿灯回修）。
 * 旧版只读 LoginForm.vue 字符串——席 3 实测删掉按钮 @click="handleDemoLogin" 仍 12/12 绿。
 * 这里挂载真实 LoginForm（含真实 AgreementCheckbox），走真实点击与真实勾选框：
 * 开关关 → 无横条；开关开 → 有横条且文案/无密码字段；未勾选协议点击 → demoLogin 0 次调用；
 * 勾选协议点击 → demoLogin 恰好 1 次并跳登录后页。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, nextTick, type App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import { createRouter, createMemoryHistory } from 'vue-router';
import ElementPlus from 'element-plus';
import { createI18n } from 'vue-i18n';
import zhCN from '@/lang/zh_CN';

const apiMocks = vi.hoisted(() => ({
  getDemoConfig: vi.fn(),
  demoLogin: vi.fn(),
  getCodeImg: vi.fn(),
  getTenantList: vi.fn(),
  getTenantsByLoginId: vi.fn(),
  acceptToken: vi.fn()
}));

vi.mock('@/api/login', () => ({
  demoLogin: apiMocks.demoLogin,
  getDemoConfig: apiMocks.getDemoConfig,
  getCodeImg: apiMocks.getCodeImg,
  getTenantList: apiMocks.getTenantList,
  getTenantsByLoginId: apiMocks.getTenantsByLoginId
}));
vi.mock('@/api/system/social/auth', () => ({ authRouterUrl: vi.fn() }));
vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<Record<string, unknown>>();
  const msg = { warning: vi.fn(), error: vi.fn(), success: vi.fn(), info: vi.fn() };
  return { ...actual, ElMessage: msg };
});

import LoginForm from './LoginForm.vue';
import { useUserStore } from '@/store/modules/user';

let app: App | null = null;
let host: HTMLElement | null = null;
let router: ReturnType<typeof createRouter>;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mountForm(config: { enabled: boolean; username?: string } | 'reject') {
  host = document.createElement('div');
  document.body.appendChild(host);
  if (config === 'reject') {
    apiMocks.getDemoConfig.mockRejectedValue(new Error('network'));
  } else {
    apiMocks.getDemoConfig.mockResolvedValue({ data: config });
  }

  router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/login', component: { template: '<div />' } },
      { path: '/', component: { template: '<div />' } }
    ]
  });
  await router.push('/login');
  await router.isReady();

  const i18n = createI18n({ legacy: false, locale: 'zh_CN', messages: { zh_CN: zhCN } });
  app = createApp(LoginForm);
  app.use(createPinia());
  setActivePinia(app.config.globalProperties.$pinia);
  app.use(router);
  app.use(i18n);
  app.use(ElementPlus);
  app.mount(host);
  await flush();
  return host!;
}

beforeEach(() => {
  localStorage.clear();
  apiMocks.getDemoConfig.mockReset();
  apiMocks.demoLogin.mockReset().mockResolvedValue({ data: { access_token: 'demo-tok-1' } });
  apiMocks.getCodeImg.mockReset().mockResolvedValue({ data: { captchaEnabled: false } });
  apiMocks.getTenantList.mockReset().mockResolvedValue({ data: { tenantEnabled: false, voList: [] } });
  apiMocks.getTenantsByLoginId.mockReset().mockResolvedValue({ data: [] });
  apiMocks.acceptToken.mockReset();
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
});

describe('登录页演示入口横条（真实组件挂载 + 点击）', () => {
  it('开关开着：出「演示环境 · 不用注册 ｜ 进入演示」浅色横条，不出现密码字样', async () => {
    const root = await mountForm({ enabled: true, username: 'demo' });
    const strip = root.querySelector('.login-demo__strip') as HTMLButtonElement;
    expect(strip).not.toBeNull();
    expect(strip.textContent?.replace(/\s+/g, '')).toContain('演示环境');
    expect(strip.textContent).toContain('不用注册');
    expect(strip.textContent).toContain('进入演示');
    expect(root.querySelector('.login-demo')?.textContent).not.toContain('密码');
  });

  it('开关关着或接口失败：不渲染横条', async () => {
    const root1 = await mountForm({ enabled: false, username: 'demo' });
    expect(root1.querySelector('.login-demo')).toBeNull();

    const root2 = await mountForm('reject');
    expect(root2.querySelector('.login-demo')).toBeNull();
  });

  it('未勾选协议点击「进入演示」：demoLogin 0 次调用、不跳转（绕过协议门禁本条必红）', async () => {
    const root = await mountForm({ enabled: true });
    const strip = root.querySelector('.login-demo__strip') as HTMLButtonElement;
    strip.click();
    await flush();

    expect(apiMocks.demoLogin).not.toHaveBeenCalled();
    expect(router.currentRoute.value.path).toBe('/login');
  });

  it('勾选协议后点击「进入演示」：demoLogin 被真实点击触发一次并跳转（删掉 @click 本条必红）', async () => {
    const root = await mountForm({ enabled: true });
    const userStore = useUserStore();
    userStore.acceptToken = apiMocks.acceptToken;

    const checkboxInput = root.querySelector('.agreement-checkbox input[type="checkbox"]') as HTMLInputElement;
    expect(checkboxInput).not.toBeNull();
    checkboxInput.click();
    await flush();

    const pushSpy = vi.spyOn(router, 'push');
    const strip = root.querySelector('.login-demo__strip') as HTMLButtonElement;
    strip.click();
    await flush(12);

    expect(apiMocks.demoLogin).toHaveBeenCalledTimes(1);
    expect(pushSpy).toHaveBeenCalledWith('/');
    expect(apiMocks.acceptToken).toHaveBeenCalledWith('demo-tok-1');

  });
});
