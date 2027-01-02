/** @vitest-environment jsdom */
import { createApp, nextTick, type App } from 'vue';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { resetScopeRuntimeForTests, scopedPrefsKey, switchScope } from '@/utils/scopeContext';
import { getAgentPrefs } from '@/components/Assistant/prefsStore';

const h = vi.hoisted(() => ({
  readPrefs: vi.fn(),
  savePrefs: vi.fn(),
  route: { query: {} as Record<string, string> },
  push: vi.fn(),
  replace: vi.fn(),
  user: { userId: 'u1', tenantId: 't1', token: 'sample', roles: ['member'], permissions: ['agentws:workspace:use'] },
  deployment: { loaded: true, mode: 'org', vo: { owner: false, mode: 'org' }, fetch: vi.fn() },
  module: { loaded: true, modules: [], isEnabled: () => false, fetch: vi.fn() },
  settings: { workbenchTheme: 'zcode', setWorkbenchTheme: vi.fn() }
}));
vi.mock('vue-router', async (orig) => ({
  ...(await orig<typeof import('vue-router')>()),
  useRoute: () => h.route,
  useRouter: () => ({ push: h.push, replace: h.replace, resolve: () => ({ matched: [] }), back: vi.fn() })
}));
vi.mock('@/router', () => ({ NOT_FOUND_ROUTE_PATH: '/404' }));
vi.mock('@/utils/workspaceNav', () => ({ BACKEND_HOME_PATH: '/index', hasBackendMenus: () => false, readBackendPath: () => '' }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => h.user }));
vi.mock('@/store/modules/settings', () => ({ useSettingsStore: () => h.settings }));
vi.mock('@/store/modules/deployment', () => ({ useDeploymentStore: () => h.deployment }));
vi.mock('@/store/modules/module', () => ({ useModuleStore: () => h.module }));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => ({ getTopbarRoutes: () => [] }) }));
vi.mock('@/utils/auth', async (orig) => ({ ...(await orig()), getToken: () => 'sample' }));
vi.mock('@/api/smartdock/assistant', async (orig) => ({
  ...(await orig()),
  getAssistantUserPref: h.readPrefs,
  saveAssistantUserPref: h.savePrefs
}));

import Settings from './settings.vue';

const BASE_PREFS = { sendKey: 'ctrl-enter', streamOutput: false, toolsOpen: false, autoRetry: true, motion: 'system' };
const INITIAL_PREFS = { ...BASE_PREFS, answerSize: 'standard', askAutoContinue: true, answerPreference: '' };
let app: App | null = null;
const get = <T extends Element = HTMLElement>(sel: string) => document.querySelector<T>(sel)!;
const input = () => get<HTMLInputElement>('.ss-input');
const trigger = () => get<HTMLButtonElement>('.set-search');
const options = () => Array.from(document.querySelectorAll<HTMLElement>('[role="option"]'));
const active = () => get<HTMLElement>('[role="option"][aria-selected="true"]');
const selectedBy = (el: Element | string) => expect(document.activeElement).toBe(typeof el === 'string' ? get(el) : el);
const expectActive = (el: HTMLElement) => {
  expect(active()).toBe(el);
  expect(document.activeElement).toBe(el);
};
async function mount(routeS = '') {
  h.route.query = routeS ? { s: routeS } : {};
  document.body.innerHTML = '<div id="host"></div>';
  app = createApp(Settings);
  app.mount('#host');
  await nextTick();
}
async function key(target: Element, name: string, init: KeyboardEventInit = {}) {
  const e = new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true, ...init });
  target.dispatchEvent(e);
  await nextTick();
  return e;
}
async function type(text: string) {
  input().value = text;
  input().dispatchEvent(new Event('input', { bubbles: true }));
  await nextTick();
}
async function open(text?: string) {
  trigger().focus();
  trigger().click();
  await nextTick();
  expect(document.activeElement).toBe(input());
  if (text) await type(text);
}
const media = { matches: false, addEventListener: vi.fn(), removeEventListener: vi.fn() };
let userSeq = 0;
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
  h.user.userId = `u${++userSeq}`;
  localStorage.setItem(scopedPrefsKey(h.user, 'personal'), JSON.stringify(INITIAL_PREFS));
  h.readPrefs.mockReset().mockResolvedValue({ data: { ...INITIAL_PREFS, saved: true } });
  h.savePrefs.mockReset();
  h.push.mockReset();
  h.replace.mockReset();
  Object.defineProperty(window, 'matchMedia', { configurable: true, writable: true, value: () => media });
  Object.defineProperty(Element.prototype, 'scrollIntoView', { configurable: true, writable: true, value: vi.fn() });
});
afterEach(() => {
  app?.unmount();
  app = null;
  resetScopeRuntimeForTests();
  document.body.replaceChildren();
  localStorage.clear();
  vi.useRealTimers();
});
describe('设置搜索焦点（Q2-1）', () => {
  it('Tab 只在输入框、Esc 与当前高亮结果间正反循环，空结果也不越出弹窗', async () => {
    await mount();
    await open('模型');
    expect(options().length).toBeGreaterThan(1);
    expect((await key(input(), 'Tab')).defaultPrevented).toBe(true);
    selectedBy('.ss-esc');
    await key(get('.ss-esc'), 'Tab');
    expect(document.activeElement).toBe(active());
    await key(active(), 'Tab');
    expect(document.activeElement).toBe(input());
    await key(input(), 'Tab', { shiftKey: true });
    expect(document.activeElement).toBe(active());
    await key(active(), 'Tab', { shiftKey: true });
    selectedBy('.ss-esc');
    await key(get('.ss-esc'), 'Tab', { shiftKey: true });
    expect(document.activeElement).toBe(input());
    await type('不存在的设置项xyz');
    expect(options().length).toBe(0);
    expect(get('.ss-empty').textContent).toContain('不存在的设置项xyz');
    await key(input(), 'Tab', { shiftKey: true });
    selectedBy('.ss-esc');
    await key(get('.ss-esc'), 'Tab', { shiftKey: true });
    expect(document.activeElement).toBe(input());
    await type('模型');
    await key(input(), 'Tab', { shiftKey: true });
    expect(document.activeElement).toBe(active());
    await key(active(), 'Escape');
    expect(document.querySelector('.ss-dialog')).toBeNull();
    expect(document.activeElement).toBe(trigger());
  });
  it('多条结果时方向键从当前结果同步移动焦点与高亮、越界回绕，鼠标掠过不改目标，点击可定位', async () => {
    await mount();
    await open('工具');
    expect(options().length).toBeGreaterThan(1);
    await key(input(), 'Tab', { shiftKey: true });
    await key(active(), 'ArrowUp');
    expectActive(options().at(-1)!);
    await key(active(), 'ArrowDown');
    expectActive(options()[0]);
    await key(active(), 'ArrowDown');
    expectActive(options()[1]);
    options()[0].dispatchEvent(new MouseEvent('mousemove', { bubbles: true }));
    await nextTick();
    expectActive(options()[1]);
    options()[0].click();
    await nextTick();
    expect(document.querySelector('.ss-dialog')).toBeNull();
    await vi.advanceTimersByTimeAsync(30);
    expect(get('[data-set-row="tools-open"]').classList.contains('set-found')).toBe(true);
    expect(Element.prototype.scrollIntoView).toHaveBeenCalledWith({ block: 'center' });
  });
  it('中文选字期间 Enter、Esc、方向键和 Ctrl+K 不选择、不关窗、不改高亮', async () => {
    await mount();
    await open('工具');
    const selected = active().textContent;
    for (const name of ['Enter', 'Escape', 'ArrowDown', 'Tab']) {
      const e = await key(input(), name, { isComposing: true });
      expect(e.defaultPrevented).toBe(false);
      expect(document.activeElement).toBe(input());
      expect(document.querySelector('.ss-dialog')).not.toBeNull();
      expect(active().textContent).toBe(selected);
    }
    expect((await key(input(), 'Escape', { keyCode: 229 })).defaultPrevented).toBe(false);
    expect((await key(input(), 'k', { ctrlKey: true, isComposing: true })).defaultPrevented).toBe(false);
    expect(document.querySelector('.ss-dialog')).not.toBeNull();
    expect(document.activeElement).toBe(input());
  });
  it('直接回车定位发送键：关窗、高亮目标、不回旧入口、不改偏好', async () => {
    await mount('appearance');
    await open('发送键');
    const returned = vi.fn();
    trigger().addEventListener('focus', returned);
    expect(options().length).toBe(1);
    expect(active().textContent).toContain('发送键');
    await key(input(), 'Enter');
    await nextTick();
    expect(document.querySelector('.ss-dialog')).toBeNull();
    expect(h.replace).toHaveBeenLastCalledWith({ path: '/agent/settings', query: {} });
    await vi.advanceTimersByTimeAsync(30);
    const row = get('[data-set-row="send-key"]');
    expect(row.classList.contains('set-found')).toBe(true);
    expect(Element.prototype.scrollIntoView).toHaveBeenCalledWith({ block: 'center' });
    const radios = Array.from(row.querySelectorAll<HTMLElement>('[role="radio"]'));
    expect(radios.map((r) => r.getAttribute('aria-checked'))).toEqual(['false', 'true']);
    await vi.dynamicImportSettled();
    await vi.advanceTimersByTimeAsync(810);
    await vi.dynamicImportSettled();
    expect(h.readPrefs).toHaveBeenCalledOnce();
    expect(getAgentPrefs(h.user, 'personal')).toEqual(INITIAL_PREFS);
    expect(h.savePrefs).not.toHaveBeenCalled();
    expect(returned).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(row);
  });
  it('身份变化时关闭旧搜索，焦点转到当前页的搜索入口', async () => {
    await mount();
    const back = get('.set-back');
    back.focus();
    await key(back, 'k', { ctrlKey: true });
    await nextTick();
    expect(document.activeElement).toBe(input());
    switchScope('personal', { identity: { userId: 'other' } });
    await nextTick();
    await nextTick();
    expect(document.querySelector('.ss-dialog')).toBeNull();
    expect(document.activeElement).toBe(trigger());
  });
  it('手机与桌面入口的 Esc、Ctrl/Cmd+K 开关、清词与焦点归还', async () => {
    await mount();
    const more = get<HTMLButtonElement>('.set-mh-more');
    more.click();
    await nextTick();
    get<HTMLButtonElement>('.set-mnav-search').click();
    await nextTick();
    expect(document.activeElement).toBe(input());
    await key(input(), 'Escape');
    expect(document.querySelector('.ss-dialog')).toBeNull();
    expect(document.activeElement).toBe(more);
    trigger().focus();
    await key(trigger(), 'k', { ctrlKey: true });
    await nextTick();
    expect(document.activeElement).toBe(input());
    await type('发送');
    await key(input(), 'Tab', { shiftKey: true });
    expect(document.activeElement).toBe(active());
    expect((await key(active(), 'k', { ctrlKey: true })).defaultPrevented).toBe(true);
    await nextTick();
    expect(document.querySelector('.ss-dialog')).toBeNull();
    expect(document.activeElement).toBe(trigger());
    await key(trigger(), 'k', { metaKey: true });
    await nextTick();
    expect(input().value).toBe('');
    expect(document.activeElement).toBe(input());
  });
});
