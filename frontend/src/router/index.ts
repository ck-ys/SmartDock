import { createWebHistory, createRouter, RouteRecordRaw } from 'vue-router';
/* Layout */
import Layout from '@/layout/index.vue';
import { legacySettingsRedirect } from './settingsRedirects';
import { useUserStore } from '@/store/modules/user';

/** 权限检查（满足任一权限即可，与 auth.hasPermiOr 同口径） */
export function hasRoutePermissions(permissions: readonly string[], required?: readonly string[]): boolean {
  if (!required || required.length === 0) return true;
  const perms = permissions || [];
  if (perms.includes('*:*:*')) return true;
  return required.some((p) => perms.includes(p));
}

/** 隐藏静态路由的直链权限守卫：无权限在渲染业务页之前直接落壳层内 /403 */
const requireDirectRoutePerms = (required: string[]) => () => {
  const perms = useUserStore().permissions || [];
  return hasRoutePermissions(perms, required) ? true : { path: '/403', replace: true };
};

/**
 * Note: 路由配置项 (DCS 模块已集成)
 *
 * hidden: true            // 不在侧边栏出现 (如详情/编辑页)
 * redirect: noRedirect    // 面包屑中不可点击
 * name: 'router-name'     // 路由名(配合keep-alive)
 * roles: ['admin']        // 路由权限角色
 * permissions: ['x:x:x']  // 路由权限按钮
 * meta : {
 *   noCache: true         // 不被keep-alive缓存
 *   title: 'title'        // 侧边栏/面包屑名
 *   icon: 'svg-name'      // 图标
 *   breadcrumb: false     // 不在breadcrumb显示
 *   activeMenu: '/x/y'    // 高亮侧边栏菜单
 * }
 */

// 助手菜单路由常量（批一 P0-1：路径从菜单里取，不手写——对应 sys_menu 11930「AI 助手」path=ai
// 下 11927「管理」path=assistant-admin；菜单挂载位置若调整，只改这里）
export const ASSISTANT_ADMIN_PATH = '/ai/assistant-admin';
// 数据保留说明页（业务走向板 Q20-1 ⑤：同挂 11930「AI 助手」下，sys_menu 12081 path=assistant-retention）
export const ASSISTANT_RETENTION_PATH = '/ai/assistant-retention';

// 404 兜底路由 path（批一 P0-3：permission.ts 守卫按它识别「未命中任何路由」，
// 抽常量防两处字面量漂移后守卫静默失效——收口复审席位A P2-1。
// 顺序约束：本常量必须声明在下方 constantRoutes 数组（:31 起）之前——数组字面量求值时
// 即引用它，挪到数组之后会在模块加载期抛 TDZ ReferenceError 整站白屏（终审席位④ P2-2）
export const NOT_FOUND_ROUTE_PATH = '/:pathMatch(.*)*';

// 公共路由
export const constantRoutes: RouteRecordRaw[] = [
  {
    path: '/redirect',
    component: Layout,
    hidden: true,
    children: [
      {
        path: '/redirect/:path(.*)',
        component: () => import('@/views/redirect/index.vue')
      }
    ]
  },
  {
    path: '/social-callback',
    hidden: true,
    component: () => import('@/layout/components/SocialCallback/index.vue')
  },
  {
    path: '/login',
    component: () => import('@/views/login.vue'),
    hidden: true,
    meta: { title: '登录' }
  },
  {
    path: '/register',
    component: () => import('@/views/register.vue'),
    hidden: true,
    meta: { title: '注册' }
  },
  // 协议页(2026-09-07 合规批): 免登录可达——顶层平铺不进 Layout(Layout onMounted 会拉起 SSE/WS, 协议页不应触发)
  {
    path: '/agreement/user',
    component: () => import('@/views/agreement/UserAgreement.vue'),
    hidden: true,
    meta: { title: '用户协议' }
  },
  {
    path: '/agreement/privacy',
    component: () => import('@/views/agreement/PrivacyPolicy.vue'),
    hidden: true,
    meta: { title: '隐私政策' }
  },
  // 智能体工作台（批3 · V8 纸面进门）：独立分区——不套业务壳层（自带 264 左栏与品牌）。
  // 权限串 agentws:workspace:use 由页面内自检（角色绑定走 sys_menu 12060 按钮行，不生成动态路由，
  // 避免同一个组件在业务壳内再注册一份）；未授权跳 /403 说明页。
  {
    path: '/agent',
    component: () => import('@/views/smartdock/agent/index.vue'),
    hidden: true,
    meta: { title: '智能体工作台', noCache: true },
    // 批 A Q3（2026-11-14 拍板案1）：自动化收编为子路由——URL 不变（可刷新可分享），
    // 但渲染发生在工作台主区槽内（AssistantWorkspace 的 router-view），左栏/顶栏原地不动，
    // 不出面包屑、不出「返回工作台」。设置页维持顶层（A3 拍板：整页跳转）。
    children: [
      {
        path: 'automation',
        component: () => import('@/views/smartdock/agent/automation/index.vue'),
        hidden: true,
        meta: { title: '自动化', noCache: true }
      },
      {
        path: 'automation/:id',
        component: () => import('@/views/smartdock/agent/automation/edit.vue'),
        hidden: true,
        meta: { title: '自动化 · 编辑', noCache: true }
      },
      // 平台转向（2026-12-14，Q3 / Q12）：业务模块目录与部署形态也是工作台主区子路由——
      // 业务模块 / 部署形态仍在工作台主区渲染；2026-12-15 左栏极简化后业务模块入口回企业后台，部署形态仍在设置页
      {
        path: 'modules',
        component: () => import('@/views/smartdock/agent/modules/index.vue'),
        hidden: true,
        meta: { title: '业务模块', noCache: true }
      },
      {
        path: 'deployment',
        component: () => import('@/views/smartdock/agent/deployment/index.vue'),
        hidden: true,
        meta: { title: '部署形态', noCache: true }
      },
      // 平台转向 STEP 3：扩展市场
      {
        path: 'market',
        component: () => import('@/views/smartdock/agent/market/index.vue'),
        hidden: true,
        meta: { title: '扩展市场', noCache: true }
      },
      // 专家模式一期（2026-12-21 工单 C）：专家中心（列表 + 召唤），渲染在工作台主区 router-view 内
      {
        path: 'experts',
        component: () => import('@/views/smartdock/agent/experts/index.vue'),
        hidden: true,
        meta: { title: '专家', noCache: true }
      },
      // Q6 会话管理（2026-12-27 工作包 D）：归档管理页，渲染在工作台主区 router-view 内
      {
        path: 'archive',
        component: () => import('@/views/smartdock/agent/archive/index.vue'),
        hidden: true,
        meta: { title: '归档管理', noCache: true }
      },
      // 平台转向 B4/F4：待审收件箱（文件安全模块关着也保留；入口按 fileReview:list 权限显隐）
      {
        path: 'review-inbox',
        component: () => import('@/views/smartdock/agent/reviewInbox/index.vue'),
        hidden: true,
        meta: { title: '待审文件', noCache: true }
      },
      // 平台转向 Q12：能力中心同一份页面挂第二个地址——左栏「技能 / 工具 / MCP / 审计」就地换主区，
      // 不跳回旧后台；旧后台 /ai/assistant-caps 已按 Q4 统一改道设置分节 / 概览页（permission.ts 守卫）。
      // meta.agentChild 让页面按主区高度自滚
      {
        path: 'caps',
        component: () => import('@/views/smartdock/assistant/caps/index.vue'),
        beforeEnter: (to) => legacySettingsRedirect('/agent/caps', to.query) ?? true,
        hidden: true,
        meta: { title: '能力中心', noCache: true, agentChild: true }
      }
    ]
  },
  // 首启建 owner（平台转向 §4.6.1）：空库第一个账号，未登录可达；登录页发现「还没负责人」时引导过来
  {
    path: '/bootstrap',
    component: () => import('@/views/bootstrap/index.vue'),
    hidden: true,
    meta: { title: '首次启动' }
  },
  // 会话分享公开只读页（2026-12-27 对齐 ZCode 板 Q8）：拿到链接的人免登可看；/s/* 在路由白名单里
  {
    path: '/s/:token',
    name: 'PublicShare',
    component: () => import('@/views/smartdock/agent/share/PublicShare.vue'),
    hidden: true,
    meta: { title: '分享的对话', noCache: true }
  },
  // 工作台设置（2026-11-05 拍板 A3）：左栏点「设置」整页跳到这里（真路由：地址变、
  // 浏览器返回可用），技能/工具/审计都收在这一页；不套业务壳、不新增业务菜单。
  // 权限与工作台同源（agentws:workspace:use），页面内自检，未授权统一 /403。
  {
    path: '/agent/settings',
    component: () => import('@/views/smartdock/agent/settings.vue'),
    hidden: true,
    meta: { title: '工作台设置', noCache: true }
  },
  {
    path: '/401',
    component: () => import('@/views/error/401.vue'),
    hidden: true,
    meta: { title: '登录已过期' }
  },
  // 403 说明页（批一 P0-3）：Layout 包裹保壳层（菜单/顶栏）在——区别于 401/404 整屏页；
  // 不取 name，TagsView.addTags 按 route.name 门控，错误页不留页签
  {
    path: '/403',
    component: Layout,
    hidden: true,
    children: [
      {
        path: '',
        component: () => import('@/views/error/403.vue'),
        // 与 403.vue 正文同口径：前端无法区分「无权」与「不存在」，页头不做确定性断言
        //（终审席位④ P2-1：旧值「无访问权限」与双口径正文打架，AI 助手浮层还会复述页头）
        meta: { title: '页面不可用' }
      }
    ]
  },
  {
    // 这里不写 redirect（2026-12-14 平台转向）：路由器对 redirect 的改道发生在守卫之前，
    // 写了 redirect: '/index'，permission.ts 里「根路径按能不能进智能体落地」就永远轮不到，
    // 登录后人人落在旧后台首页（活体实测）。根路径一律交给守卫判；守卫对有登录态的人一定会改道。
    path: '',
    component: Layout,
    children: [
      {
        path: '/index',
        component: () => import('@/views/index.vue'),
        name: 'Index',
        meta: { title: '首页', icon: 'dashboard', affix: true }
      }
    ]
  },
  {
    path: '/user',
    component: Layout,
    hidden: true,
    redirect: 'noredirect',
    children: [
      {
        path: 'profile',
        component: () => import('@/views/system/user/profile/index.vue'),
        name: 'Profile',
        meta: { title: '个人中心', icon: 'user' }
      }
    ]
  },

  // ============================================================
  //  DCS 模块 - 隐藏的内部路由 (不在菜单展示, 通过编程式跳转)
  // ============================================================

  {
    path: '/smartdock/mission/detail',
    component: Layout,
    hidden: true,
    permissions: ['smartdock:submission:submit', 'smartdock:task:list'],
    children: [
      {
        path: ':id',
        component: () => import('@/views/smartdock/mission/detail.vue'),
        name: 'MissionDetail',
        meta: { title: '任务详情', activeMenu: '/smartdock/mission' }
      }
    ]
  },
  {
    path: '/insight/profile-detail',
    component: Layout,
    hidden: true,
    permissions: ['profile:score:query'],
    beforeEnter: requireDirectRoutePerms(['profile:score:query']),
    children: [
      {
        path: ':source/:subjectId',
        component: () => import('@/views/smartdock/profile/detail.vue'),
        name: 'ProfileDetail',
        meta: { title: '画像详情', activeMenu: '/insight/profile' }
      }
    ]
  },
  // 2026-10-20 菜单 IA：画像域迁入「画像与分析」，旧地址重定向兜底
  // （对端批 8 E2E 若仍用旧地址也不会 404）
  { path: '/profile', redirect: '/insight/profile', hidden: true },
  // 2026-12-10 UI 批 1：旧直达地址兜底（消息/审核在「任务中心」下、积分套餐在「平台运营」下）
  // 2026-12-14 平台转向：「我的消息」是核心菜单（任务模块关了也要能看历史通知），随迁移从任务中心
  // 搬到「系统管理」下（sys_menu 9020 path=my-notice）；旧址与通知里的 refUrl 仍可能指向老地址，兜底到新址
  // （2026-12-26 菜单重构：该菜单归回「任务中心」，新址为 /smartdock/my-notice，兜底不变）
  { path: '/notice', redirect: '/smartdock/my-notice', hidden: true },
  { path: '/smartdock/notice', redirect: '/smartdock/my-notice', hidden: true },
  { path: '/audit', redirect: '/smartdock/audit', hidden: true },
  { path: '/ai-credit', redirect: '/tenant/ai-credit', hidden: true },
  // 2026-12-29 页面缺陷 Q8.3：公告管理菜单 107 改 path=announcement-manage，旧地址兜底
  { path: '/system/notice', redirect: '/system/announcement-manage', hidden: true },
  // 2026-12-11 批 1 审查：原「系统支持」一级路径 /support/* 并入「系统 → 支持与反馈」；
  // 通知里的 refUrl 与旧书签仍可能指向旧址，统一兜底（后端通知 URL 已同步新址）
  { path: '/support', redirect: '/system/announcement', hidden: true },
  { path: '/support/announcement', redirect: '/system/announcement', hidden: true },
  { path: '/support/changelog', redirect: '/system/changelog', hidden: true },
  { path: '/support/feedback', redirect: '/system/feedback', hidden: true },
  // 2026-12-11 UI 批 1（Q1 三系统合一）：工作室 / RFM / 分群回到「画像与分析」一级；
  // 合规中心 / 引擎运维并入「系统 → 运行监控」。旧地址（含 engine-ops 前缀）全部兜底到新址。
  { path: '/profile-studio', redirect: '/insight/profile-studio', hidden: true },
  { path: '/insight/engine-ops/profile-studio', redirect: '/insight/profile-studio', hidden: true },
  { path: '/profile-rfm', redirect: '/insight/profile-rfm', hidden: true },
  { path: '/insight/engine-ops/profile-rfm', redirect: '/insight/profile-rfm', hidden: true },
  { path: '/profile-segments', redirect: '/insight/profile-segments', hidden: true },
  { path: '/insight/engine-ops/profile-segments', redirect: '/insight/profile-segments', hidden: true },
  // 低分复核并入画像页抽屉; 数据运维/引擎健康/引擎管理三页合一为「引擎运维」(tab 深链)
  { path: '/profile-review', redirect: '/insight/profile?review=1', hidden: true },
  { path: '/insight/profile-review', redirect: '/insight/profile?review=1', hidden: true },
  { path: '/insight/profile-ops', redirect: '/system/profile-ops', hidden: true },
  { path: '/insight/engine-ops/profile-ops', redirect: '/system/profile-ops', hidden: true },
  { path: '/insight/profile-health', redirect: '/system/profile-ops?tab=health', hidden: true },
  { path: '/insight/engine-admin', redirect: '/system/profile-ops?tab=admin', hidden: true },
  { path: '/insight/compliance', redirect: '/system/compliance', hidden: true },
  { path: '/insight/engine-ops/compliance', redirect: '/system/compliance', hidden: true },
  // 2026-12-11 批 1 回归席 P2：运行监控 / 日志旧地址族兜底。
  // 菜单 2 变 path='#' 分组、108 隐藏后，这九个旧地址没有动态路由，旧书签会直接进 /403。
  { path: '/monitor', redirect: '/system/online', hidden: true },
  { path: '/monitor/online', redirect: '/system/online', hidden: true },
  { path: '/monitor/cache', redirect: '/system/cache', hidden: true },
  { path: '/monitor/Admin', redirect: '/system/Admin', hidden: true },
  { path: '/monitor/snailjob', redirect: '/system/snailjob', hidden: true },
  { path: '/system/log', redirect: '/system/operlog', hidden: true },
  { path: '/system/log/operlog', redirect: '/system/operlog', hidden: true },
  { path: '/system/log/logininfor', redirect: '/system/logininfor', hidden: true },
  { path: '/insight/engine-ops', redirect: '/system/profile-ops', hidden: true },
  { path: '/profile-analytics', redirect: '/insight/profile-analytics', hidden: true },
  {
    path: '/profile-detail/:source/:subjectId',
    beforeEnter: requireDirectRoutePerms(['profile:score:query']),
    redirect: (to) => ({ path: `/insight/profile-detail/${to.params.source}/${to.params.subjectId}`, query: to.query }),
    hidden: true
  },
  {
    path: '/review-task',
    component: Layout,
    hidden: true,
    permissions: ['smartdock:audit:audit'],
    beforeEnter: requireDirectRoutePerms(['smartdock:audit:audit']),
    children: [
      {
        path: '',
        component: () => import('@/views/smartdock/audit/index.vue'),
        name: 'DirectReviewTask',
        meta: { title: '审核队列', activeMenu: '/smartdock/audit' }
      }
    ]
  },
  // 注: 工作台 (/workbench) 已改由后端菜单驱动 (sys_menu menu_id=9009),
  //     见 backend/script/sql/baseline/02_reference.sql（sys_menu 权限基线）

  // 菜单IA重组批2（2026-10-16）：租户钱包/钱包流水/充值订单 文件管理页签整合为「账户与账单」，
  // 旧收藏/通知深链地址兜底跳转（对应 sys_menu 9067/9068/9096，页面本体由后端菜单驱动）
  {
    path: '/tenant/tenant-wallet',
    redirect: '/tenant/account-billing?tab=overview',
    hidden: true
  },
  {
    path: '/tenant/tenant-wallet-ledger',
    redirect: '/tenant/account-billing?tab=ledger',
    hidden: true
  },
  {
    path: '/tenant/wallet-payment-order',
    redirect: '/tenant/account-billing?tab=orders',
    hidden: true
  },
  // 批3审查回修（2026-10-16）：识别域名旧菜单地址（9100 已删）兜底跳 ai-config 第 4 页签深链
  {
    path: '/tenant/ai-doc-domain',
    redirect: '/tenant/ai-config?tab=domains',
    hidden: true
  },

  // 开发画廊（批 3 Q6/Q10 视觉验收替身）：只注册在 DEV，生产构建死代码消除
  ...(import.meta.env.DEV
    ? [
        {
          path: '/dev/assistant-gallery',
          component: () => import('@/views/dev/AssistantGallery.vue'),
          hidden: true
        } as RouteRecordRaw,
        {
          path: '/dev/assistant-gallery-compare',
          component: () => import('@/views/dev/AssistantGalleryCompare.vue'),
          hidden: true
        } as RouteRecordRaw
      ]
    : []),

  // 404 兜底必须放最后
  {
    path: NOT_FOUND_ROUTE_PATH,
    component: () => import('@/views/error/404.vue'),
    hidden: true,
    meta: { title: '页面不存在' }
  }
];

// 动态路由，基于用户权限动态去加载
export const dynamicRoutes: RouteRecordRaw[] = [];

/**
 * 创建路由
 */
const router = createRouter({
  history: createWebHistory(import.meta.env.VITE_APP_CONTEXT_PATH),
  routes: constantRoutes,
  // 刷新时，滚动条位置还原
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) {
      return savedPosition;
    }
    return { top: 0 };
  }
});

export default router;
