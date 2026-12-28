import { to as tos } from 'await-to-js';
import router, { NOT_FOUND_ROUTE_PATH } from './router';
import NProgress from 'nprogress';
import 'nprogress/nprogress.css';
import { getToken } from '@/utils/auth';
import { isHttp, isPathMatch } from '@/utils/validate';
import { isRelogin } from '@/utils/request';
import { useUserStore } from '@/store/modules/user';
import { useSettingsStore } from '@/store/modules/settings';
import { usePermissionStore } from '@/store/modules/permission';
import { useModuleStore } from '@/store/modules/module';
import { useDeploymentStore } from '@/store/modules/deployment';
import { useTagsViewStore } from '@/store/modules/tagsView';
import { restoreDynamicTenant } from '@/composables/tenantMirror';
import { ElMessage } from 'element-plus/es';
import { isAgentPath, landingPath, moduleOfPath, rememberBackendPath } from '@/utils/workspaceNav';
import { requestRoutePalette, syncRoutePalette } from '@/utils/theme';
import { isKnownAppPath } from '@/router/unmatchedPath';
import { useDynamicTitle } from '@/utils/dynamicTitle';
import { BusinessError } from '@/utils/businessError';
import { legacySettingsRedirect, tenantMemoryRedirect } from './router/settingsRedirects';

NProgress.configure({ showSpinner: false });
// /agreement/*: 用户协议/隐私政策页(2026-09-07 合规批)——必须免登录可达(未登录可读是合规红线)
// /bootstrap: 首启建 owner(2026-12-14 平台转向)——空库还没有账号，本来就没法登录
// /s/*: 会话分享公开只读页(2026-12-27 对齐 ZCode 板 Q8)——拿到链接的人免登可看；导入要登录，页面内自己引去登录
const whiteList = ['/login', '/register', '/social-callback', '/register*', '/register/*', '/agreement', '/agreement/*', '/bootstrap', '/s/*'];

const isWhiteList = (path: string) => {
  return whiteList.some((pattern) => isPathMatch(pattern, path));
};

/** Q5：动态路由里有没有 /ai/memory（无 11928 菜单授权时落 404，应改道工作台设置） */
function hasMemoryRoute(): boolean {
  if (typeof router.resolve !== 'function') return true;
  return router.resolve('/ai/memory').matched.some((r) => r.path !== NOT_FOUND_ROUTE_PATH);
}

/** 本次登录加进路由表的动态路由的撤销函数；模块开关后要全部撤掉再按新菜单重加 */
let dynamicRouteRemovers: Array<() => void> = [];
let moduleWatcherInstalled = false;

/**
 * 这个地址是不是「已经关闭的业务模块」的页面（含前端写死的画像详情 / 任务详情 / 审核事项）。
 * 模块关了菜单就没了，但用户手里可能还有旧地址、旧书签、通知里的链接——
 * 与其落一句「可能不存在也可能无权」，不如明说「功能未开启」并给开启入口。
 * 目录读不到时不下结论（按原流程走）。
 */
async function closedModuleOf(path: string): Promise<string | null> {
  const key = moduleOfPath(path);
  if (!key) return null;
  const moduleStore = useModuleStore();
  await moduleStore.fetch();
  return moduleStore.loaded && !moduleStore.isEnabled(key) ? key : null;
}

/**
 * 模块开关之后刷新菜单（计划 STEP 2「模块变更后 reset 路由并广播其他标签页」）：
 * 后端 getRouters 已按模块状态过滤，这里撤掉旧的动态路由、重新拉、重新加；
 * 关掉的模块的页签一并收起；人正停在刚被关掉的页面上就带到「功能未开启」说明页。
 */
async function refreshRoutesForModules(): Promise<void> {
  const moduleStore = useModuleStore();
  const currentKey = moduleOfPath(router.currentRoute.value.path);
  const currentClosed = !!currentKey && !moduleStore.isEnabled(currentKey);
  const accessRoutes = await usePermissionStore().generateRoutes();
  dynamicRouteRemovers.forEach((remove) => remove());
  dynamicRouteRemovers = [];
  accessRoutes.forEach((route) => {
    if (!isHttp(route.path)) {
      dynamicRouteRemovers.push(router.addRoute(route));
    }
  });
  const tagsView = useTagsViewStore();
  // 先 filter 出一份新数组再逐个删：delView 会就地改 visitedViews，边遍历边删会跳项
  tagsView
    .getVisitedViews()
    .filter((view) => {
      const key = moduleOfPath(view.path);
      return !!key && !moduleStore.isEnabled(key);
    })
    .forEach((view) => {
      void tagsView.delView(view);
    });
  if (currentClosed) {
    await router.replace({ path: '/403', query: { module: currentKey } });
  }
}

/** 换人登录后重新读一遍（监听器不重复挂；上一个账号的模块 / 形态状态不留给下一个人） */
function prepareModuleStateForLogin(): void {
  const moduleStore = useModuleStore();
  moduleStore.reset();
  useDeploymentStore().reset();
  void moduleStore.fetch();
  if (moduleWatcherInstalled) return;
  moduleWatcherInstalled = true;
  moduleStore.onChange(() => {
    void refreshRoutesForModules().catch(() => {
      /* 菜单刷新失败不打断当前操作：下一次导航守卫还会按最新目录再判一次 */
    });
  });
}

router.beforeEach(async (to) => {
  NProgress.start();
  // 一致性 P2-2（Q4 统一到设置）：旧后台能力中心 /ai/assistant-caps 不再保留旧六节管理页，
  // 统一改道设置对应分节 / 概览页；/agent/caps 的旧深链重定向仍走该路由自己的 beforeEnter。
  const legacyCaps = legacySettingsRedirect(to.path, to.query);
  if (legacyCaps) {
    NProgress.done();
    return { path: legacyCaps.path, query: legacyCaps.query, replace: true };
  }
  if (getToken()) {
    to.meta.title && useSettingsStore().setTitle(to.meta.title as string);
    /* has token*/
    if (to.path === '/login') {
      NProgress.done();
      return { path: '/' };
    } else if (isWhiteList(to.path)) {
      return true;
    } else {
      // 板 Q8 N-08：旧隐藏地址（文件配置管理）归到「文件管理 → 文件配置」页签，面包屑与侧栏高亮都落在本页
      if (to.path === '/system/oss-config/index') {
        return { path: '/system/oss', query: { ...to.query, tab: 'config' }, replace: true };
      }
      if (useUserStore().roles.length === 0) {
        isRelogin.show = true;
        // 判断当前用户是否已拉取完user_info信息
        const [err] = await tos(useUserStore().getInfo());
        if (err) {
          await useUserStore().logout();
          ElMessage.error(err);
          return { path: '/' };
        }
        isRelogin.show = false;
        // 后端 getInfo 会清掉超管的动态租户：若本地记着切换过的单位，先重新下发给服务端再放行路由，
        // 否则壳层显示切换单位、首屏数据却回到默认单位（2026-10-24 三审 P0 回修）
        await restoreDynamicTenant(String(useUserStore().userId || ''), String(useUserStore().tenantId || ''));
        // 平台转向（2026-12-14）：模块目录 / 部署形态按人走，换人登录重读；同时挂上「模块开关 → 刷新菜单」
        prepareModuleStateForLogin();
        let accessRoutes;
        try {
          accessRoutes = await usePermissionStore().generateRoutes();
        } catch (e) {
          // 平台转向（2026-12-14）：首登被强制改密挡住时 getRouters 会回 403 + PWD_CHANGE_REQUIRED。
          // 这不是错误——改密门（App.vue 根挂载）已经接手，导航停在原地即可；
          // 继续往上抛会变成未处理的 BusinessError（登录按钮一直转圈 + 控制台红字）。
          const bizCode = e instanceof BusinessError && e.data && typeof e.data === 'object'
            ? (e.data as { errorCode?: string }).errorCode
            : undefined;
          if (e instanceof BusinessError && e.code === 403 && bizCode === 'PWD_CHANGE_REQUIRED') {
            NProgress.done();
            // 2026-12-26 第三轮审查 P2-1：根路径冷启动时首帧脚本可能已按工作台猜过（theme.ts rootAssumedAgent）；
            // 首轮导航被改密门中止后不会再有成功的 afterEach 去纠正，这里按这次要去的地址重同步一次，
            // 让改密门回到全局令牌与全局明暗（不在工作台就把首帧猜的 data-palette / data-ws-theme 摘掉）。
            syncRoutePalette(to.path, useSettingsStore().palette, useSettingsStore().workbenchTheme);
            return false;
          }
          throw e;
        }
        // 根据roles权限生成可访问的路由表（记下撤销函数，模块开关后整批撤掉重加）
        accessRoutes.forEach((route) => {
          if (!isHttp(route.path)) {
            dynamicRouteRemovers.push(router.addRoute(route)); // 动态添加可访问的路由表
          }
        });
        // 换账号弹回无权页面修复(2026-09-29): 消费 401 重登留下的 redirect 归属章——登录者与章主人
        // 不同人说明换了账号, redirect 作废落首页; 同人重登回原页、深链直达(无章)不受影响。章一次性, 消费即清。
        // 必须在 addRoute 之后判定: 跳首页重放时动态路由与侧边栏菜单须已就绪, 否则白屏空菜单
        const redirectOwner = sessionStorage.getItem('login-redirect-owner');
        if (redirectOwner !== null) {
          sessionStorage.removeItem('login-redirect-owner');
          if (String(useUserStore().userId || '') !== redirectOwner) {
            return { path: '/', replace: true };
          }
        }
        // hack方法 确保addRoutes已完成：以 replace 重放当前导航
        // 平台转向（Q12）：根路径按「能不能进智能体」落地——能进进智能体（新默认首页），否则旧后台首页。
        // 根路由记录不能再写 redirect（路由器会在守卫之前先改道，这条规则就死了，见 router/index.ts）
        if (to.path === '/') {
          return { path: landingPath(useUserStore().permissions), replace: true };
        }
        // Q5：旧后台「记忆」链接 /ai/memory 在动态路由 addRoute 后按权限分流，避免成员被 403/404 截住
        const memoryRedirect = tenantMemoryRedirect(to.path, useUserStore().permissions, hasMemoryRoute());
        if (memoryRedirect) {
          NProgress.done();
          return { path: memoryRedirect.path, query: memoryRedirect.query, replace: true };
        }
        return { path: to.path, replace: true, params: to.params, query: to.query, hash: to.hash, name: to.name as string };
      } else {
        if (to.path === '/') {
          return { path: landingPath(useUserStore().permissions), replace: true };
        }
        // Q5：已加载角色的成员直达旧 /ai/memory 时改道工作台设置记忆，不到 404→403 分支
        const memoryRedirect = tenantMemoryRedirect(to.path, useUserStore().permissions, hasMemoryRoute());
        if (memoryRedirect) {
          NProgress.done();
          return { path: memoryRedirect.path, query: memoryRedirect.query, replace: true };
        }
        // 平台转向：旧地址指向已关闭的业务模块 → 落「功能未开启」说明页（403 页按 query.module 换文案与入口）
        const closedModule = await closedModuleOf(to.path);
        if (closedModule) {
          NProgress.done();
          return { path: '/403', query: { module: closedModule }, replace: true };
        }
        // 批3.5 · 题3（2026-11-03 拍板撤改道）：菜单「AI 助手会话」恢复直达会话页；
        // 进工作台唯一路径 = 顶栏右上「工作台 ▾」下拉。原批3 的 /ai/assistant→/agent 劫持删除。
        // 工单5 N-05：有登录但导航只命中 404 兜底通配（NOT_FOUND_ROUTE_PATH，与 router/index.ts 共享常量）。
        // 后端 getRouters 按权限过滤菜单，前端拿不到全量菜单清单；但应用已知命名空间（后台菜单目录 /
        // 静态路由前缀 / 旧地址兜底，见 router/unmatchedPath.ts）是稳定的：
        //   · 命中已知命名空间却没匹配到路由 → 可能是没权限或菜单被关 → 仍进壳层内 /403 说明页；
        //   · 不在任何已知命名空间里 → 真不存在的网址 → 留在兜底路由渲染 404 页（不改道 /403）。
        const last = to.matched[to.matched.length - 1];
        if (last && last.path === NOT_FOUND_ROUTE_PATH) {
          NProgress.done();
          if (isKnownAppPath(to.path)) {
            return { path: '/403', replace: true };
          }
          return true;
        }
        return true;
      }
    }
  } else {
    // 没有token：模块目录 / 部署形态是按人走的状态，退出登录后清掉——
    // 否则上一个账号的「待确认形态」会盖在登录页上（向导组件挂在应用根部）
    useModuleStore().reset();
    useDeploymentStore().reset();
    if (isWhiteList(to.path)) {
      // 在免登录白名单，直接进入
      return true;
    } else {
      const redirect = encodeURIComponent(to.fullPath || '/');
      NProgress.done();
      // 否则全部重定向到登录页
      return `/login?redirect=${redirect}`;
    }
  }
});

router.afterEach((to, _from, failure) => {
  NProgress.done();
  // 平台转向 Q4 修订（2026-12-14）：色板只属于智能体工作台——每次导航后按「去的是不是工作台」发起同步
  //（跨产品那一次等新页面进场前才落地，免得正在淡出的旧页面先变一次色，见 requestRoutePalette）。
  // 2026-12-26 工作台 5 套主题：同时带上当前工作台主题（data-ws-theme 与 /agent 内的 html.dark 一起同步）。
  // 没走完的导航（被取消 / 重复 / 被改道）不动：改道后的那次导航自己会同步
  if (!failure) {
    requestRoutePalette(to.path, useSettingsStore().palette, useSettingsStore().workbenchTheme);
    // 工单5 N-07：标签页标题跟着页面名变（<页面标题> - SmartDock；无页面名回退 SmartDock）
    useDynamicTitle(typeof to.meta?.title === 'string' ? to.meta.title : '');
  }
  // 平台转向（Q12）：记下最后一次在旧后台停留的页面——从智能体点「进入企业后台」回到这里
  if (getToken() && !isAgentPath(to.path)) {
    rememberBackendPath(to.fullPath);
  }
});
