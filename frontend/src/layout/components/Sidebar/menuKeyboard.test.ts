/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive } from 'vue';
import type { App } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import type { RouteRecordRaw, Router } from 'vue-router';
import animate from '@/animate';

// 挂载真实侧栏验证焦点移动，布局与可见范围另在浏览器中检查。

const mockState = vi.hoisted(() => ({
  appStore: null as any,
  settingsStore: null as any,
  userStore: null as any,
  permissionRoutes: null as any,
  tagsViewStore: null as any
}));

vi.mock('@/store/modules/app', async () => {
  const { reactive: reactiveVue } = await import('vue');
  const store = reactiveVue({
    device: 'desktop',
    sidebar: { hide: false, opened: true, withoutAnimation: false },
    toggleSideBar(withoutAnimation: boolean) {
      if (this.sidebar.hide) {
        return false;
      }
      this.sidebar.opened = !this.sidebar.opened;
      this.sidebar.withoutAnimation = withoutAnimation;
      return undefined;
    },
    toggleDevice(d: string) {
      this.device = d;
    },
    closeSideBar({ withoutAnimation }: { withoutAnimation: boolean }) {
      this.sidebar.opened = false;
      this.sidebar.withoutAnimation = withoutAnimation;
    }
  });
  mockState.appStore = store;
  return { useAppStore: () => store };
});

vi.mock('@/store/modules/settings', async () => {
  const { reactive: reactiveVue } = await import('vue');
  const store = reactiveVue({
    theme: '#2563eb',
    sidebarLogo: true,
    navType: 'left',
    sideTheme: 'theme-dark',
    fixedHeader: true,
    dark: false,
    showSettings: false,
    animationEnable: false
  });
  mockState.settingsStore = store;
  return { useSettingsStore: () => store };
});

vi.mock('@/store/modules/user', async () => {
  const { reactive: reactiveVue } = await import('vue');
  const store = reactiveVue({
    roles: ['member'],
    permissions: [],
    avatar: 'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg"/>',
    nickname: '演示成员',
    userId: '2',
    tenantId: '1',
    demoAccount: false,
    logout: async () => undefined
  });
  mockState.userStore = store;
  return { useUserStore: () => store };
});

vi.mock('@/store/modules/permission', async () => {
  const { reactive: reactiveVue } = await import('vue');
  const sidebarRouters = reactiveVue<RouteRecordRaw[]>([]);
  mockState.permissionRoutes = sidebarRouters;
  return {
    usePermissionStore: () => ({
      getSidebarRoutes: () => sidebarRouters
    })
  };
});

vi.mock('@/store/modules/tagsView', () => {
  const store = { cachedViews: [], iframeViews: [], addView: vi.fn(), addIframeView: vi.fn() };
  mockState.tagsViewStore = store;
  return { useTagsViewStore: () => store };
});

vi.mock('@/store/modules/notice', () => ({
  useNoticeStore: () => ({ state: { unreadCount: 0, loading: false, notices: [] }, fetchRecent: vi.fn() })
}));

vi.mock('@/store/modules/announcement', () => ({
  useAnnouncementStore: () => ({ state: { unreadCount: 0 }, refreshUnreadCount: vi.fn() })
}));

vi.mock('@/store/modules/fileReviewBadge', () => ({
  useFileReviewBadgeStore: () => ({ badgeCount: () => 0, ensureStarted: vi.fn() })
}));

vi.mock('@/utils/websocket', () => ({ initWebSocket: vi.fn() }));
vi.mock('@/utils/sse', () => ({ initSSE: vi.fn() }));

vi.mock('@/composables/useTenantSwitch', async () => {
  const { computed, ref } = await import('vue');
  return {
    useTenantSwitch: () => ({
      tenants: ref([]),
      canSwitch: computed(() => false),
      switching: ref(false),
      ready: ref(true),
      loadFailed: ref(false),
      currentTenant: computed(() => null),
      currentId: ref(''),
      isDefaultTenant: computed(() => true),
      defaultId: ref('1'),
      unitOptions: computed(() => []),
      load: vi.fn(),
      refresh: vi.fn(),
      switchTo: vi.fn(),
      forget: vi.fn()
    })
  };
});

vi.mock('@/composables/useAccountMenu', async () => {
  const { computed } = await import('vue');
  return {
    useAccountMenu: () => ({
      showLayout: computed(() => false),
      showProfile: computed(() => false),
      goProfile: vi.fn(),
      logout: async () => undefined,
      canDeploy: computed(() => false),
      goDeployment: vi.fn(),
      showDefaultPwd: computed(() => false),
      goResetPwd: vi.fn(),
      t: (k: string) => k
    })
  };
});

vi.mock('@/layout/components/Settings/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/layout/components/notice/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/layout/components/TopBar/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/layout/components/Sidebar/Logo.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/layout/components/IframeToggle/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/AppearanceDrawer/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/UserMenu/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/Assistant/IconSpan.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/Assistant/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/CommandPalette/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/ModuleDisabledState/Host.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/components/DemoNotice/index.vue', () => ({ __esModule: true, default: { render: () => null } }));
vi.mock('@/views/smartdock/feedback/components/FeedbackDialog.vue', () => ({ __esModule: true, default: { render: () => null } }));

import Layout from '../../index.vue';
import Hamburger from '../../../components/Hamburger/index.vue';

const RAW_ROUTES_NORMAL: RouteRecordRaw[] = [
  {
    path: '/smartdock',
    meta: { title: '我的工作', icon: 'my-task' },
    children: [
      { path: 'todo', name: 'Todo', meta: { title: '我的待办', icon: 'my-task' } },
      { path: 'my-notice', name: 'MyNotice', meta: { title: '我的消息', icon: 'message' } },
      { path: 'dashboard', name: 'Dashboard', meta: { title: '工作看板', icon: 'dashboard' } }
    ]
  },
  {
    path: '/tenant',
    meta: { title: '用量', icon: 'money' },
    children: [{ path: 'ai-usage', name: 'AiUsage', meta: { title: 'AI 用量', icon: 'money' } }]
  },
  {
    path: '/system',
    meta: { title: '公告与帮助', icon: 'notification' },
    children: [
      { path: 'announcement', name: 'Announcement', meta: { title: '公告', icon: 'notification' } },
      { path: 'changelog', name: 'Changelog', meta: { title: '更新日志', icon: 'documentation' } }
    ]
  }
] as unknown as RouteRecordRaw[];

const RAW_ROUTES_SINGLE: RouteRecordRaw[] = [
  {
    path: '/smartdock',
    meta: { title: '我的工作', icon: 'my-task' },
    children: [{ path: 'todo', name: 'Todo', meta: { title: '我的待办', icon: 'my-task' } }]
  }
] as unknown as RouteRecordRaw[];

const page = (title: string) => ({
  name: `SamplePage_${title}`,
  render() {
    return h('div', { class: 'app-container page-sample' }, [h('h1', { class: 'page-sample__title' }, title)]);
  }
});

const PAGE_ROUTES: RouteRecordRaw[] = [
  { path: '/index', name: 'SampleIndex', component: page('工作台首页'), meta: { title: '工作台首页' } },
  { path: '/smartdock/todo', name: 'SampleTodo', component: page('我的待办'), meta: { title: '我的待办' } },
  { path: '/smartdock/my-notice', name: 'SampleNotice', component: page('我的消息'), meta: { title: '我的消息' } },
  { path: '/tenant/ai-usage', name: 'SampleUsage', component: page('AI 用量'), meta: { title: 'AI 用量' } },
  { path: '/system/changelog', name: 'SampleChangelog', component: page('更新日志'), meta: { title: '更新日志' } }
] as unknown as RouteRecordRaw[];

let app: App | null = null;
let host: HTMLDivElement | null = null;
let router: Router | null = null;

class ResizeObserverStub {
  observe(): void {}
  unobserve(): void {}
  disconnect(): void {}
}

beforeAll(() => {
  vi.stubGlobal('ResizeObserver', ResizeObserverStub);
});

async function flush(times = 6): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
  await new Promise((resolve) => setTimeout(resolve, 0));
  await nextTick();
}

function setViewport(width: number, height: number): void {
  Object.defineProperty(window, 'innerWidth', { configurable: true, writable: true, value: width });
  Object.defineProperty(window, 'innerHeight', { configurable: true, writable: true, value: height });
}

function resetStores(): void {
  Object.assign(mockState.appStore, { device: 'desktop' });
  Object.assign(mockState.appStore.sidebar, { hide: false, opened: true, withoutAnimation: false });
  Object.assign(mockState.userStore, { roles: ['member'], permissions: [] });
  mockState.permissionRoutes.splice(0, mockState.permissionRoutes.length);
}

async function mountLayout(options: { width?: number; routes?: RouteRecordRaw[] } = {}): Promise<void> {
  const width = options.width ?? 390;
  const height = width === 390 ? 844 : 900;
  resetStores();
  setViewport(width, height);
  mockState.permissionRoutes.splice(0, mockState.permissionRoutes.length, ...JSON.parse(JSON.stringify(options.routes ?? RAW_ROUTES_NORMAL)));
  router = createRouter({
    history: createMemoryHistory(),
    routes: [...PAGE_ROUTES, { path: '/:pathMatch(.*)*', name: 'SampleAny', component: page('未匹配页面'), meta: { title: '未匹配页面' } }]
  });
  await router.push('/index');
  await router.isReady();
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(Layout) });
  app.config.globalProperties.$t = (k: string) => ({ 'navbar.search': '搜索页面', 'navbar.message': '消息' })[k] || k;
  app.config.globalProperties.animate = animate;
  app.directive('hasPermi', {
    mounted(el: HTMLElement) {
      if (!mockState.userStore.permissions.includes('*:*:*')) {
        el.remove();
      }
    }
  });
  for (const name of ['ArrowUp', 'Search', 'Brush', 'CaretBottom']) {
    app.component(name, { render: () => null });
  }
  app.use(router);
  app.mount(host);
  await flush();
}

function setRoutes(routes: RouteRecordRaw[]): void {
  mockState.permissionRoutes.splice(0, mockState.permissionRoutes.length, ...JSON.parse(JSON.stringify(routes)));
}

function entryEl(): HTMLElement {
  const el = document.querySelector<HTMLElement>('#hamburger-container');
  expect(el, '缺少菜单入口 #hamburger-container').not.toBeNull();
  return el!;
}

function sidebarEl(): HTMLElement {
  const el = document.querySelector<HTMLElement>('.sidebar-container');
  expect(el, '缺少侧栏 .sidebar-container').not.toBeNull();
  return el!;
}

function visibleGroupTitles(): HTMLElement[] {
  return Array.from(sidebarEl().querySelectorAll<HTMLElement>('.el-sub-menu__title')).filter((el) => {
    const style = window.getComputedStyle(el);
    return !el.hidden && el.getAttribute('aria-hidden') !== 'true' && style.display !== 'none' && style.visibility !== 'hidden';
  });
}

function keydown(target: EventTarget, key: string, options: KeyboardEventInit = {}): KeyboardEvent {
  const ev = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...options });
  target.dispatchEvent(ev);
  return ev;
}

beforeEach(() => {
  vi.clearAllMocks();
  document.body.innerHTML = '';
});

afterEach(() => {
  app?.unmount();
  app = null;
  router = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('B02-1 手机菜单键盘：入口、首焦、循环与退出', () => {
  it('入口是带动态可访问名和展开态的原生按钮，点击发出 toggleClick；图标保留', async () => {
    const toggle = vi.fn();
    const host = document.createElement('div');
    document.body.appendChild(host);
    const mini = createApp({
      render: () =>
        h(Hamburger, {
          isActive: false,
          onToggleClick: toggle
        })
    });
    mini.mount(host);
    await flush();
    let el = host.querySelector<HTMLElement>('button')!;
    expect(el, '入口根节点存在').not.toBeNull();
    expect(el.tagName).toBe('BUTTON');
    expect(el.getAttribute('type')).toBe('button');
    expect(el.getAttribute('aria-label')).toBe('打开菜单');
    expect(el.getAttribute('aria-expanded')).toBe('false');
    expect(el.querySelector('svg.hamburger')).not.toBeNull();
    el.click();
    expect(toggle).toHaveBeenCalledTimes(1);
    mini.unmount();

    const host2 = document.createElement('div');
    document.body.appendChild(host2);
    const mini2 = createApp({ render: () => h(Hamburger, { isActive: true, onToggleClick: toggle }) });
    mini2.mount(host2);
    await flush();
    el = host2.querySelector<HTMLElement>('button')!;
    expect(el, '入口根节点存在（展开态）').not.toBeNull();
    expect(el.getAttribute('aria-label')).toBe('收起菜单');
    expect(el.getAttribute('aria-expanded')).toBe('true');
    mini2.unmount();
    host.remove();
    host2.remove();
  });

  it('手机冷启动按 Tab 能到入口；回车/空格打开后焦点落在首个可用组，Esc 回入口', async () => {
    await mountLayout({ width: 390 });
    expect(mockState.appStore.device).toBe('mobile');
    expect(mockState.appStore.sidebar.opened).toBe(false);
    const entry = entryEl();
    expect(entry.tagName).toBe('BUTTON');
    expect(entry.getAttribute('aria-label')).toBe('打开菜单');
    expect(entry.getAttribute('aria-expanded')).toBe('false');

    entry.focus();
    expect(document.activeElement).toBe(entry);
    entry.click();
    await flush();

    expect(mockState.appStore.sidebar.opened).toBe(true);
    expect(entry.getAttribute('aria-label')).toBe('收起菜单');
    expect(entry.getAttribute('aria-expanded')).toBe('true');
    const firstTitle = visibleGroupTitles()[0];
    expect(firstTitle).toBeTruthy();
    expect(firstTitle.textContent).toContain('我的工作');
    expect(document.activeElement).toBe(firstTitle);
    expect(firstTitle.getAttribute('tabindex')).toBe('0');

    keydown(window, 'Escape');
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(false);
    expect(document.activeElement).toBe(entry);
    expect(entry.getAttribute('aria-label')).toBe('打开菜单');
    expect(entry.getAttribute('aria-expanded')).toBe('false');
  });

  it('打开期间正反 Tab 都在侧栏内循环，背景（主内容区）不会被聚焦', async () => {
    await mountLayout({ width: 390 });
    entryEl().click();
    await flush();
    await flush();
    const sidebar = sidebarEl();
    const seenForward: string[] = [];
    for (let i = 0; i < 13; i++) {
      const ev = keydown(document.activeElement || window, 'Tab');
      expect(ev.defaultPrevented, `第 ${i + 1} 次正向 Tab 应被侧栏截获`).toBe(true);
      const active = document.activeElement as HTMLElement;
      expect(sidebar.contains(active), `正向第 ${i + 1} 步不应离开侧栏：${active?.tagName}.${active?.className}`).toBe(true);
      seenForward.push(active.textContent?.trim() || active.tagName);
    }
    for (let i = 0; i < 13; i++) {
      const ev = keydown(document.activeElement || window, 'Tab', { shiftKey: true });
      expect(ev.defaultPrevented, `第 ${i + 1} 次反向 Tab 应被侧栏截获`).toBe(true);
      const active = document.activeElement as HTMLElement;
      expect(sidebar.contains(active), `反向第 ${i + 1} 步不应离开侧栏：${active?.tagName}.${active?.className}`).toBe(true);
    }
    expect(seenForward.length).toBe(13);
    expect(sidebar.hasAttribute('inert')).toBe(false);
    expect(document.querySelector('.main-container')?.hasAttribute('inert')).toBe(true);
  });

  it('手机关闭后立即禁止侧栏接焦，重新打开及桌面折叠时解除限制', async () => {
    await mountLayout();
    expect(sidebarEl().hasAttribute('inert')).toBe(true);
    entryEl().click();
    await flush();
    expect(sidebarEl().hasAttribute('inert')).toBe(false);
    keydown(window, 'Escape');
    await nextTick();
    expect(sidebarEl().hasAttribute('inert')).toBe(true);
    setViewport(1440, 900);
    window.dispatchEvent(new Event('resize'));
    await flush();
    expect(sidebarEl().hasAttribute('inert')).toBe(false);
  });

  it('只有一个平铺菜单项时，首焦落在可导航的链接上', async () => {
    await mountLayout({ routes: RAW_ROUTES_SINGLE });
    mockState.userStore.roles = ['admin'];
    await flush();
    entryEl().click();
    await flush();
    expect(visibleGroupTitles()).toHaveLength(0);
    const link = sidebarEl().querySelector('a[href="/smartdock/todo"]');
    expect(link).toBeTruthy();
    expect(document.activeElement).toBe(link);
  });

  it('当前路由在靠后的组时仍从第一组开始', async () => {
    await mountLayout();
    await router!.push('/system/changelog');
    await flush();
    entryEl().click();
    await flush();
    expect(visibleGroupTitles().length).toBeGreaterThan(1);
    expect(document.activeElement).toBe(visibleGroupTitles()[0]);
  });

  it('传送到侧栏外的下拉和确认框自行处理 Tab 与 Esc，菜单刷新不抢焦点', async () => {
    await mountLayout();
    entryEl().click();
    await flush();
    const option = document.createElement('button');
    document.body.appendChild(option);
    option.focus();
    expect(keydown(option, 'Tab').defaultPrevented).toBe(false);
    setRoutes(RAW_ROUTES_SINGLE);
    await flush();
    expect(document.activeElement).toBe(option);
    keydown(option, 'Escape');
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(true);
    option.className = 'sidebar-user-panel-popper';
    keydown(option, 'Tab');
    await flush();
    expect(document.activeElement).toBe(sidebarEl().querySelector('.sidebar-user__row'));
  });

  it('点遮罩关闭并回入口', async () => {
    await mountLayout({ width: 390 });
    entryEl().click();
    await flush();
    const mask = document.querySelector<HTMLElement>('.drawer-bg');
    expect(mask).not.toBeNull();
    mask!.click();
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(false);
    expect(document.activeElement).toBe(entryEl());
  });

  it('空菜单用有名称的侧栏容器接焦；迟到分组到达后焦点升级到首个可用组；可 Esc 退出', async () => {
    await mountLayout({ width: 390, routes: [] });
    entryEl().click();
    await flush();
    const sidebar = sidebarEl();
    expect(document.activeElement).toBe(sidebar);
    expect(sidebar.getAttribute('aria-label')).toBe('侧栏菜单');
    expect(sidebar.getAttribute('tabindex')).toBe('-1');

    setRoutes(RAW_ROUTES_NORMAL);
    await flush();
    await flush();
    const firstTitle = visibleGroupTitles()[0];
    expect(firstTitle).toBeTruthy();
    expect(firstTitle.textContent).toContain('我的工作');
    expect(document.activeElement).toBe(firstTitle);

    keydown(window, 'Escape');
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(false);
    expect(document.activeElement).toBe(entryEl());
  });

  it('单组菜单打开聚焦该组，Tab 循环不出侧栏，Esc 回入口', async () => {
    await mountLayout({ width: 390, routes: RAW_ROUTES_SINGLE });
    entryEl().click();
    await flush();
    const titles = visibleGroupTitles();
    expect(titles.length).toBe(1);
    expect(document.activeElement).toBe(titles[0]);
    for (let i = 0; i < 8; i++) {
      keydown(document.activeElement || window, 'Tab');
      expect(sidebarEl().contains(document.activeElement as Node)).toBe(true);
    }
    keydown(window, 'Escape');
    await flush();
    expect(document.activeElement).toBe(entryEl());
  });

  it('跨页成功后关闭抽屉并把焦点交给新页面主内容；同页不变时不改动焦点与抽屉', async () => {
    await mountLayout({ width: 390 });
    entryEl().click();
    await flush();
    // 展开「我的工作」分组
    const title = visibleGroupTitles()[0];
    title.click();
    await flush();
    const leaf = Array.from(sidebarEl().querySelectorAll<HTMLAnchorElement>('a[href]')).find((a) => (a.textContent || '').includes('我的待办'));
    expect(leaf, '应能定位「我的待办」菜单项').toBeTruthy();
    leaf!.click();
    await flush();
    await flush();
    expect(router!.currentRoute.value.path).toBe('/smartdock/todo');
    expect(mockState.appStore.sidebar.opened).toBe(false);
    const main = document.querySelector<HTMLElement>('.app-main');
    expect(main).not.toBeNull();
    expect(document.activeElement).toBe(main);
    expect(document.activeElement?.closest('.app-main')).toBe(main);

    // 同页场景不改变现有行为：仍打开时点击当前路径的链接，抽屉保持打开，焦点留在菜单项上
    entryEl().click();
    await flush();
    const currentLeaf = Array.from(sidebarEl().querySelectorAll<HTMLAnchorElement>('a[href]')).find((a) =>
      (a.textContent || '').includes('我的待办')
    );
    expect(currentLeaf).toBeTruthy();
    currentLeaf!.click();
    await flush();
    expect(router!.currentRoute.value.path).toBe('/smartdock/todo');
    expect(mockState.appStore.sidebar.opened).toBe(true);
  });

  it('桌面保持常驻与 Ctrl+B 开合，入口语义随展开态变化', async () => {
    await mountLayout({ width: 1440 });
    expect(mockState.appStore.device).toBe('desktop');
    expect(mockState.appStore.sidebar.opened).toBe(true);
    const entry = entryEl();
    expect(entry.tagName).toBe('BUTTON');
    expect(entry.getAttribute('aria-label')).toBe('收起菜单');
    expect(entry.getAttribute('aria-expanded')).toBe('true');
    expect(document.querySelector('.drawer-bg')).toBeNull();
    expect(document.querySelector('.main-container')?.hasAttribute('inert')).toBe(false);
    const ev = keydown(window, 'b', { ctrlKey: true });
    expect(ev.defaultPrevented).toBe(true);
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(false);
    expect(entry.getAttribute('aria-label')).toBe('打开菜单');
    expect(entry.getAttribute('aria-expanded')).toBe('false');
    keydown(window, 'b', { ctrlKey: true });
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(true);
    expect(entry.getAttribute('aria-label')).toBe('收起菜单');
  });

  it('窄屏打开后切宽立即释放遮罩、焦点限制与 inert', async () => {
    await mountLayout({ width: 390 });
    entryEl().click();
    await flush();
    expect(document.querySelector('.drawer-bg')).not.toBeNull();
    expect(document.querySelector('.main-container')?.hasAttribute('inert')).toBe(true);
    setViewport(1440, 900);
    window.dispatchEvent(new Event('resize'));
    await flush();
    await flush();
    expect(mockState.appStore.device).toBe('desktop');
    expect(document.querySelector('.drawer-bg')).toBeNull();
    expect(document.querySelector('.main-container')?.hasAttribute('inert')).toBe(false);
    // 桌面 Tab 不再被截获到侧栏
    const ev = keydown(document.activeElement || window, 'Tab');
    expect(ev.defaultPrevented).toBe(false);
  });

  it('卸载清理：窗口按键监听在卸载后不再改状态', async () => {
    await mountLayout({ width: 390 });
    entryEl().click();
    await flush();
    expect(mockState.appStore.sidebar.opened).toBe(true);
    app!.unmount();
    app = null;
    host?.remove();
    host = null;
    await flush(2);
    expect(document.querySelector('.app-wrapper')).toBeNull();
    keydown(window, 'Escape');
    keydown(window, 'Tab');
    await flush(2);
    expect(mockState.appStore.sidebar.opened).toBe(true);
  });
});
