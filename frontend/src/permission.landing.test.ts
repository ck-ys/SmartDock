import { beforeEach, describe, expect, it, vi } from 'vitest';

/**
 * 登录后落在哪个首页——用真路由表 + 真守卫验，不手拼 to 对象。
 *
 * permission.test.ts 把路由器换成假的、把 `/` 直接塞给守卫，测不到路由器自己的行为：
 * 根路由记录曾经自带 redirect: '/index'，路由器会在守卫运行之前先改道，守卫拿到的是 /index，
 * 那句「根路径按能不能进智能体落地」永远轮不到。2026-12-14 活体实测：超管和普通成员登录后
 * 都落在旧后台首页，而当时的单测是绿的。
 *
 * 这里只把两样东西换成替身：浏览器历史（内存历史）与壳层 / 首页 / 工作台三个页面组件（空壳）。
 */

// node 环境没有 sessionStorage（守卫在首屏分支里读「401 重登留下的 redirect 归属章」）
const memoryStorage = () => {
  const data = new Map<string, string>();
  return {
    getItem: (key: string) => (data.has(key) ? data.get(key)! : null),
    setItem: (key: string, value: string) => void data.set(key, String(value)),
    removeItem: (key: string) => void data.delete(key),
    clear: () => data.clear()
  };
};
vi.stubGlobal('sessionStorage', memoryStorage());

const mocks = vi.hoisted(() => ({
  getToken: vi.fn(),
  userStore: {
    roles: [] as string[],
    permissions: [] as string[],
    userId: '1',
    tenantId: '000000',
    getInfo: vi.fn(),
    logout: vi.fn()
  },
  settingsStore: { setTitle: vi.fn() },
  permissionStore: { generateRoutes: vi.fn() },
  moduleStore: { reset: vi.fn(), fetch: vi.fn(), loaded: false, isEnabled: vi.fn(), onChange: vi.fn() },
  deploymentStore: { reset: vi.fn() },
  tagsViewStore: { getVisitedViews: vi.fn(() => []), delView: vi.fn() }
}));

vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, createWebHistory: () => actual.createMemoryHistory() };
});
vi.mock('@/layout/index.vue', () => ({ default: { name: 'Layout', render: () => null } }));
vi.mock('@/views/index.vue', () => ({ default: { name: 'Index', render: () => null } }));
vi.mock('@/views/smartdock/agent/index.vue', () => ({ default: { name: 'AgentWorkspace', render: () => null } }));
vi.mock('@/views/smartdock/agent/settings.vue', () => ({ default: { name: 'AgentSettings', render: () => null } }));
vi.mock('@/views/error/404.vue', () => ({ default: { name: 'NotFound', render: () => null } }));
vi.mock('@/views/error/403.vue', () => ({ default: { name: 'Forbidden', render: () => null } }));
vi.mock('nprogress', () => ({ default: { configure: vi.fn(), start: vi.fn(), done: vi.fn() } }));
vi.mock('nprogress/nprogress.css', () => ({}));
vi.mock('@/utils/auth', () => ({ getToken: mocks.getToken }));
vi.mock('@/utils/request', () => ({ isRelogin: { show: false } }));
vi.mock('@/store/modules/user', () => ({ useUserStore: () => mocks.userStore }));
vi.mock('@/store/modules/settings', () => ({ useSettingsStore: () => mocks.settingsStore }));
vi.mock('@/store/modules/permission', () => ({ usePermissionStore: () => mocks.permissionStore }));
vi.mock('@/store/modules/module', () => ({ useModuleStore: () => mocks.moduleStore }));
vi.mock('@/store/modules/deployment', () => ({ useDeploymentStore: () => mocks.deploymentStore }));
vi.mock('@/store/modules/tagsView', () => ({ useTagsViewStore: () => mocks.tagsViewStore }));
vi.mock('@/composables/tenantMirror', () => ({ restoreDynamicTenant: vi.fn(async () => {}) }));
vi.mock('element-plus/es', () => ({ ElMessage: { error: vi.fn() } }));

import router from '@/router';
import '@/permission';
import { BusinessError } from '@/utils/businessError';
import { syncRoutePalette } from '@/utils/theme';

const AGENT_PERMISSION = 'agentws:workspace:use';

/** 已登录、用户信息已在内存里（不是刚登录那一跳） */
const signedInAs = (permissions: string[]) => {
  mocks.getToken.mockReturnValue('token');
  mocks.userStore.roles = ['common'];
  mocks.userStore.permissions = [...permissions];
};

/** 刚登录那一跳：角色还没加载，守卫要先拉用户信息 */
const justLoggedInAs = (permissions: string[]) => {
  mocks.getToken.mockReturnValue('token');
  mocks.userStore.roles = [];
  mocks.userStore.permissions = [];
  mocks.userStore.getInfo.mockImplementation(async () => {
    mocks.userStore.roles = ['member'];
    mocks.userStore.permissions = [...permissions];
  });
};

/** 假页面根节点（node 环境没有 document）：属性表 + classList，够 theme.ts 的写入函数用 */
const makeFakeDocument = () => {
  const attrs = new Map<string, string>();
  const classes = new Set<string>();
  return {
    attrs,
    classes,
    doc: {
      documentElement: {
        setAttribute: (k: string, v: string) => void attrs.set(k, String(v)),
        getAttribute: (k: string) => (attrs.has(k) ? attrs.get(k)! : null),
        removeAttribute: (k: string) => void attrs.delete(k),
        classList: {
          toggle: (cls: string, force?: boolean) => {
            if (force === undefined) {
              if (classes.has(cls)) classes.delete(cls);
              else classes.add(cls);
            } else if (force) classes.add(cls);
            else classes.delete(cls);
          },
          contains: (cls: string) => classes.has(cls)
        }
      }
    }
  };
};

beforeEach(() => {
  mocks.getToken.mockReset();
  mocks.userStore.getInfo.mockReset();
  mocks.userStore.logout.mockReset();
  mocks.permissionStore.generateRoutes.mockResolvedValue([]);
  mocks.moduleStore.fetch.mockResolvedValue(undefined);
  mocks.moduleStore.loaded = false;
  mocks.moduleStore.isEnabled.mockReturnValue(false);
});

describe('根路径落到哪个首页（真路由表 + 真守卫）', () => {
  it('刚登录、能进智能体 → 智能体工作台', async () => {
    justLoggedInAs([AGENT_PERMISSION]);
    await router.push('/');
    expect(router.currentRoute.value.path).toBe('/agent');
  });

  it('已登录状态下再进根路径（点 logo / 登录表单的默认去向）→ 智能体工作台', async () => {
    signedInAs([AGENT_PERMISSION]);
    await router.push('/');
    expect(router.currentRoute.value.path).toBe('/agent');
  });

  it('超管（*:*:*）→ 智能体工作台', async () => {
    justLoggedInAs(['*:*:*']);
    await router.push('/');
    expect(router.currentRoute.value.path).toBe('/agent');
  });

  it('带着登录态打开 /login：守卫先送去根路径，最终仍落到智能体工作台', async () => {
    signedInAs([AGENT_PERMISSION]);
    await router.push('/login');
    expect(router.currentRoute.value.path).toBe('/agent');
  });

  it('没有工作台权限的人 → 旧后台首页', async () => {
    justLoggedInAs(['smartdock:task:list']);
    await router.push('/');
    expect(router.currentRoute.value.path).toBe('/index');
  });

  it('直接打开旧后台首页 /index 的人不被改道（书签、页签里的「首页」照常）', async () => {
    signedInAs([AGENT_PERMISSION]);
    await router.push('/index');
    expect(router.currentRoute.value.path).toBe('/index');
  });
});

describe('首登被强制改密挡住时的路由守卫（平台转向 2026-12-14）', () => {
  it('getRouters 回 403 + PWD_CHANGE_REQUIRED → 导航取消，不抛未处理异常', async () => {
    justLoggedInAs([AGENT_PERMISSION]);
    mocks.permissionStore.generateRoutes.mockRejectedValueOnce(
      new BusinessError(403, '请先修改密码后再继续', { errorCode: 'PWD_CHANGE_REQUIRED' })
    );
    const before = router.currentRoute.value.fullPath;

    const failure = await router.push('/agent');

    expect(failure).toBeTruthy();
    expect(router.currentRoute.value.fullPath).toBe(before);
  });

  it('同样是 403，但 errorCode 不是 PWD_CHANGE_REQUIRED → 仍然向上抛，不吞别的错误', async () => {
    justLoggedInAs([AGENT_PERMISSION]);
    mocks.permissionStore.generateRoutes.mockRejectedValueOnce(
      new BusinessError(403, '没有菜单权限', { errorCode: 'FORBIDDEN' })
    );

    await expect(router.push('/agent')).rejects.toThrow('没有菜单权限');
  });

  it('普通异常（网络 / 后端 500）→ 仍然向上抛', async () => {
    justLoggedInAs([AGENT_PERMISSION]);
    mocks.permissionStore.generateRoutes.mockRejectedValueOnce(new Error('getRouters 炸了'));

    await expect(router.push('/agent')).rejects.toThrow('getRouters 炸了');
  });

  it('首登被强制改密挡住 + 根路径冷启动时首帧按工作台猜过 → 工作台属性按当前地址重同步撤掉，改密门回到全局（第三轮审查 P2-1）', async () => {
    const fake = makeFakeDocument();
    vi.stubGlobal('document', fake.doc);
    try {
      // 先模拟 main.ts 启动同步来过（bootSynced 置位）；再照首帧脚本的样子写上根路径猜测留下的工作台属性
      syncRoutePalette('/index', 'zcode', 'orig-light');
      fake.doc.documentElement.setAttribute('data-ws-theme', 'scheme-3');
      fake.doc.documentElement.setAttribute('data-palette', 'zcode');
      fake.doc.documentElement.classList.toggle('dark', true);
      justLoggedInAs([AGENT_PERMISSION]);
      mocks.permissionStore.generateRoutes.mockRejectedValueOnce(
        new BusinessError(403, '请先修改密码后再继续', { errorCode: 'PWD_CHANGE_REQUIRED' })
      );

      const failure = await router.push('/');

      expect(failure).toBeTruthy();
      // 导航中止在 /（不是工作台）：首帧猜的 data-ws-theme / data-palette 必须撤掉，html.dark 回到全局浅色
      expect(fake.attrs.has('data-ws-theme')).toBe(false);
      expect(fake.attrs.has('data-palette')).toBe(false);
      expect(fake.classes.has('dark')).toBe(false);
    } finally {
      vi.stubGlobal('document', undefined);
    }
  });
});

describe('不存在的网址 vs 没权限（工单5 N-05）', () => {
  it('真不存在的网址留在原地址走 404 兜底路由，不再改道 /403，并带「页面不存在」标题', async () => {
    signedInAs([AGENT_PERMISSION]);
    await router.push('/definitely-not-a-page-xyz');
    expect(router.currentRoute.value.path).toBe('/definitely-not-a-page-xyz');
    expect(router.currentRoute.value.matched.some((r) => r.path === '/:pathMatch(.*)*')).toBe(true);
    expect(router.currentRoute.value.meta.title).toBe('页面不存在');
  });

  it('命中应用已知命名空间（/system/...）但当前账号路由表没有 → 仍落 /403', async () => {
    signedInAs([AGENT_PERMISSION]);
    await router.push('/system/definitely-not-a-menu');
    expect(router.currentRoute.value.path).toBe('/403');
  });

  it('旧地址命名空间也算已知（/profile-studio/extra 未命中 → /403）', async () => {
    signedInAs([AGENT_PERMISSION]);
    await router.push('/profile-studio/extra');
    expect(router.currentRoute.value.path).toBe('/403');
  });
});

describe('标签页标题跟着页面变（工单5 N-07）', () => {
  it('真路由 + 真守卫：afterEach 把 document.title 写成 <页面标题> - SmartDock，404 也有标题', async () => {
    const fake = makeFakeDocument();
    (fake.doc as Record<string, unknown>).title = '';
    vi.stubGlobal('document', fake.doc);
    try {
      signedInAs([AGENT_PERMISSION]);
      await router.push('/index');
      expect((fake.doc as Record<string, unknown>).title).toBe('首页 - SmartDock');
      await router.push('/definitely-not-a-page-xyz');
      expect((fake.doc as Record<string, unknown>).title).toBe('页面不存在 - SmartDock');
    } finally {
      vi.stubGlobal('document', undefined);
    }
  });
});

describe('Q5 旧后台 /ai/memory 真路由分流（真路由表 + 真守卫）', () => {
  it('成员刚登录直达 /ai/memory（旧菜单已被 SQL 去掉）：在 addRoute 后去工作台设置记忆，不落 403/404', async () => {
    justLoggedInAs([AGENT_PERMISSION, 'smartdock:assistant:memory:manage']);
    await router.push('/ai/memory');
    expect(router.currentRoute.value.path).toBe('/agent/settings');
    expect(router.currentRoute.value.query.s).toBe('memory');
  });

  it('成员已登录点旧书签 /ai/memory：没有去后台记忆路由，也被改道工作台设置记忆', async () => {
    signedInAs([AGENT_PERMISSION, 'smartdock:assistant:memory:manage']);
    await router.push('/ai/memory');
    expect(router.currentRoute.value.path).toBe('/agent/settings');
    expect(router.currentRoute.value.query.s).toBe('memory');
  });

  it('管理员有 smartdock:assistant:config：动态路由含 11928 租户记忆组件时留在 /ai/memory', async () => {
    justLoggedInAs(['*:*:*']);
    mocks.permissionStore.generateRoutes.mockResolvedValueOnce([
      { path: '/ai', component: { render: () => null }, children: [{ path: 'memory', component: { render: () => null } }] }
    ] as any);
    await router.push('/ai/memory');
    expect(router.currentRoute.value.path).toBe('/ai/memory');
  });
});
