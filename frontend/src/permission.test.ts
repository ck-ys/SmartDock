import { beforeEach, describe, expect, it, vi } from 'vitest';

const mocks = vi.hoisted(() => ({
  router: { beforeEach: vi.fn(), afterEach: vi.fn(), addRoute: vi.fn(), currentRoute: { value: { path: '/', query: {} } } },
  nprogress: { configure: vi.fn(), start: vi.fn(), done: vi.fn() },
  getToken: vi.fn(),
  userStore: { roles: ['common'], permissions: ['agentws:workspace:use'], getInfo: vi.fn(), logout: vi.fn() },
  settingsStore: { setTitle: vi.fn() },
  permissionStore: { generateRoutes: vi.fn() },
  // 平台转向（2026-12-14）：守卫多了三个依赖——模块目录、部署形态、页签
  moduleStore: { reset: vi.fn(), fetch: vi.fn(), loaded: false, isEnabled: vi.fn(), onChange: vi.fn() },
  deploymentStore: { reset: vi.fn() },
  tagsViewStore: { visitedViews: [] as Array<{ path: string }>, delView: vi.fn() }
}));

vi.mock('./router', () => ({ default: mocks.router, NOT_FOUND_ROUTE_PATH: '/:pathMatch(.*)*' }));
vi.mock('nprogress', () => ({ default: mocks.nprogress }));
vi.mock('nprogress/nprogress.css', () => ({}));
vi.mock('@/utils/auth', () => ({ getToken: mocks.getToken }));
vi.mock('@/utils/request', () => ({ isRelogin: { show: false } }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => mocks.userStore }));
vi.mock('@/store/modules/settings', () => ({ useSettingsStore: () => mocks.settingsStore }));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => mocks.permissionStore }));
vi.mock('@/store/modules/module', () => ({ useModuleStore: () => mocks.moduleStore }));
vi.mock('@/store/modules/deployment', () => ({ useDeploymentStore: () => mocks.deploymentStore }));
vi.mock('@/store/modules/tagsView', () => ({ useTagsViewStore: () => mocks.tagsViewStore }));
vi.mock('element-plus/es', () => ({ ElMessage: { error: vi.fn() } }));

import './permission';

type Guard = (to: Record<string, any>, from: Record<string, any>) => unknown;

const registeredGuard = (): Guard => {
  const call = mocks.router.beforeEach.mock.calls.at(-1);
  expect(call).toBeDefined();
  return call![0] as Guard;
};

/** 已登录、角色已加载时的一次普通导航（不走首屏拉用户信息那条分支） */
const page = (path: string, extra: Record<string, any> = {}) => ({ path, fullPath: path, query: {}, meta: {}, matched: [{ path }], ...extra });

beforeEach(() => {
  mocks.getToken.mockReset();
  mocks.userStore.roles = ['common'];
  mocks.userStore.permissions = ['agentws:workspace:use'];
  mocks.moduleStore.reset.mockClear();
  mocks.deploymentStore.reset.mockClear();
  mocks.moduleStore.fetch.mockResolvedValue(undefined);
  mocks.moduleStore.loaded = false;
  mocks.moduleStore.isEnabled.mockReset();
});

describe('global router guard (return-style navigation)', () => {
  it('redirects unauthenticated protected access to login keeping the redirect target', async () => {
    mocks.getToken.mockReturnValue(null);
    const guard = registeredGuard();
    const result = await guard({ path: '/smartdock/mission', fullPath: '/smartdock/mission?tab=1', meta: {} }, {});
    expect(result).toBe(`/login?redirect=${encodeURIComponent('/smartdock/mission?tab=1')}`);
  });

  it('allows whitelist paths without a token', async () => {
    mocks.getToken.mockReturnValue(null);
    const guard = registeredGuard();
    expect(await guard({ path: '/login', fullPath: '/login', meta: {} }, {})).toBe(true);
    expect(await guard({ path: '/register', fullPath: '/register', meta: {} }, {})).toBe(true);
  });

  it('sends authenticated users away from the login page', async () => {
    mocks.getToken.mockReturnValue('token');
    const guard = registeredGuard();
    expect(await guard({ path: '/login', fullPath: '/login', meta: {} }, {})).toEqual({ path: '/' });
  });

  it('批3.5：AI 助手菜单直达会话页，不再改道 /agent（有无权限都放行）', async () => {
    mocks.getToken.mockReturnValue('token');
    mocks.userStore.permissions = ['agentws:workspace:use'];
    const guard = registeredGuard();
    expect(await guard({ path: '/ai/assistant', fullPath: '/ai/assistant', query: {}, meta: {}, matched: [] }, {})).toBe(true);
    expect(await guard({ path: '/ai/assistant/', fullPath: '/ai/assistant/', query: {}, meta: {}, matched: [] }, {})).toBe(true);
    // 交接参数（from=agent）是批3 遗留，路由不再消费它，同样直达
    expect(await guard({ path: '/ai/assistant', fullPath: '/ai/assistant?from=agent', query: { from: 'agent' }, meta: {}, matched: [] }, {})).toBe(true);
  });

  it('没有工作台权限的存量角色同样直达会话页', async () => {
    mocks.getToken.mockReturnValue('token');
    mocks.userStore.permissions = ['smartdock:assistant:use'];
    const guard = registeredGuard();
    expect(await guard({ path: '/ai/assistant', fullPath: '/ai/assistant', query: {}, meta: {}, matched: [] }, {})).toBe(true);
  });
});

describe('平台转向（2026-12-14）：两个产品一个登录', () => {
  it('首启建负责人的页面 /bootstrap 免登录可达', async () => {
    mocks.getToken.mockReturnValue(null);
    const guard = registeredGuard();
    expect(await guard({ path: '/bootstrap', fullPath: '/bootstrap', meta: {} }, {})).toBe(true);
  });

  it('没登录就进任何页面：模块目录与部署形态都清一次（上一个账号的状态不留给下一个人）', async () => {
    mocks.getToken.mockReturnValue(null);
    const guard = registeredGuard();
    await guard({ path: '/agent', fullPath: '/agent', meta: {} }, {});
    expect(mocks.moduleStore.reset).toHaveBeenCalledTimes(1);
    expect(mocks.deploymentStore.reset).toHaveBeenCalledTimes(1);
  });

  it('根路径 / 按能不能进智能体落地：有工作台权限进 /agent，没有就进旧后台首页', async () => {
    mocks.getToken.mockReturnValue('token');
    const guard = registeredGuard();
    expect(await guard({ path: '/', fullPath: '/', query: {}, meta: {}, matched: [] }, {})).toEqual({ path: '/agent', replace: true });
    mocks.userStore.permissions = ['smartdock:assistant:use'];
    expect(await guard({ path: '/', fullPath: '/', query: {}, meta: {}, matched: [] }, {})).toEqual({ path: '/index', replace: true });
  });

  it('旧地址指向已关闭的业务模块 → 落「功能未开启」说明页并带上模块名', async () => {
    mocks.getToken.mockReturnValue('token');
    mocks.moduleStore.loaded = true;
    mocks.moduleStore.isEnabled.mockReturnValue(false);
    const guard = registeredGuard();
    expect(await guard(page('/insight/profile'), {})).toEqual({ path: '/403', query: { module: 'profile' }, replace: true });
    expect(await guard(page('/smartdock/todo'), {})).toEqual({ path: '/403', query: { module: 'mission' }, replace: true });
    expect(await guard(page('/risk/file-review'), {})).toEqual({ path: '/403', query: { module: 'file_security' }, replace: true });
  });

  it('模块开着、或目录还没读出来：不拦，按原流程走', async () => {
    mocks.getToken.mockReturnValue('token');
    mocks.moduleStore.loaded = true;
    mocks.moduleStore.isEnabled.mockReturnValue(true);
    const guard = registeredGuard();
    expect(await guard(page('/insight/profile'), {})).toBe(true);
    // 目录读不到（后端还没起 / 接口报错）时不下结论
    mocks.moduleStore.loaded = false;
    mocks.moduleStore.isEnabled.mockReturnValue(false);
    expect(await guard(page('/insight/profile'), {})).toBe(true);
  });

  it('智能体工作台自己的地址不算业务模块：目录里五个全关也照常进', async () => {
    mocks.getToken.mockReturnValue('token');
    mocks.moduleStore.loaded = true;
    mocks.moduleStore.isEnabled.mockReturnValue(false);
    const guard = registeredGuard();
    expect(await guard(page('/agent'), {})).toBe(true);
    expect(await guard(page('/agent/modules'), {})).toBe(true);
    expect(await guard(page('/tenant/ai-config'), {})).toBe(true);
  });
});
