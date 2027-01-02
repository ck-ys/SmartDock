<template>
  <div ref="rootRef" :class="classObj" class="app-wrapper" :style="{ '--current-color': theme }">
    <div v-if="isMobileDrawerOpen" class="drawer-bg" @click="handleClickOutside" />
    <side-bar v-if="!sidebarHidden" class="sidebar-container" @set-layout="setLayout" @feedback="openFeedback" />
    <div :class="{ sidebarHide: sidebarHidden }" class="main-container" :inert="isMobileDrawerOpen || undefined">
      <!-- <el-scrollbar>
        <div :class="{ 'fixed-header': fixedHeader }">
          <navbar ref="navbarRef" @setLayout="setLayout" />
          <tags-view v-if="needTagsView" />
        </div>
        <app-main />
        <settings ref="settingRef" />
      </el-scrollbar> -->
      <div :class="{ 'fixed-header': fixedHeader }">
        <navbar @set-layout="setLayout" @feedback="openFeedback" />
        <!-- 2026-10-27 重构拍板 Q6=乙：页签整行下线（省 34px），面包屑保留并承担“你在哪”。
             keep-alive 依赖的 addView 已挪到本组件 setup 里的路由 watch——它是 cachedViews 的唯一写入点，
             不能跟着页签组件一起消失 -->
      </div>
      <app-main />
      <settings ref="settingRef" />
      <!-- 反馈弹窗归壳层持有：顶栏头像菜单与左下用户行开的是同一个框 -->
      <feedback-dialog v-model:visible="feedbackOpen" :initial-tab="feedbackTab" />
      <!-- DCS AI 助手（批E：悬浮球+抽屉；组件内自判权限与租户开关，未开启=零渲染） -->
      <Assistant />
      <!-- 交互三件 ①：Ctrl+K / Cmd+K 命令面板（数据源=权限过滤后的路由菜单） -->
      <CommandPalette />
    </div>
  </div>
</template>

<script setup lang="ts">
import SideBar from './components/Sidebar/index.vue';
import { AppMain, Navbar, Settings } from './components';
import FeedbackDialog from '@/views/smartdock/feedback/components/FeedbackDialog.vue';
// S-38：悬浮球仅壳常驻，抽屉主体在组件内 dynamic import
const Assistant = defineAsyncComponent(() => import('@/components/Assistant/index.vue'));
// 交互三件 ①：命令面板随壳常驻；异步加载避免与 permission store → router → Layout 形成同步环
const CommandPalette = defineAsyncComponent(() => import('@/components/CommandPalette/index.vue'));
import { useAppStore } from '@/store/modules/app';
import { useSettingsStore } from '@/store/modules/settings';
import { useTagsViewStore } from '@/store/modules/tagsView';
import { useUserStore } from '@/store/modules/user';
import { isMemberOnly } from './components/Sidebar/memberNav';
import { initWebSocket } from '@/utils/websocket';
import { initSSE } from '@/utils/sse';

const settingsStore = useSettingsStore();
const userStore = useUserStore();
const theme = computed(() => settingsStore.theme);
const sidebar = computed(() => useAppStore().sidebar);
const device = computed(() => useAppStore().device);
const fixedHeader = computed(() => settingsStore.fixedHeader);
const memberOnly = computed(() => isMemberOnly(userStore.roles));
const sidebarHidden = computed(() => (memberOnly.value ? false : sidebar.value.hide));

// 2026-10-27 重构拍板 Q6=乙：页签栏下线后，cachedViews / visitedViews 的唯一写入点迁到这里。
// 必须在 layout（父组件）里同步执行——它早于 AppMain 的 router-view 渲染，keep-alive 才能在第一
// 次进入页面时就拿到组件名；漏掉这一步的表现是“切走再回来，筛选条件和滚动位置全丢”，且不报错
const currentRoute = useRoute();
const tagsViewStore = useTagsViewStore();
watch(
  () => currentRoute.fullPath,
  () => {
    if (!currentRoute.name) return;
    if (currentRoute.query.title) {
      currentRoute.meta.title = currentRoute.query.title as string;
    }
    tagsViewStore.addView(currentRoute as any);
  },
  { immediate: true }
);

const classObj = computed(() => ({
  hideSidebar: !sidebar.value.opened,
  openSidebar: sidebar.value.opened,
  withoutAnimation: sidebar.value.withoutAnimation,
  mobile: device.value === 'mobile'
}));

const { width } = useWindowSize();
const WIDTH = 992; // refer to Bootstrap's responsive design

watchEffect(() => {
  if (device.value === 'mobile') {
    useAppStore().closeSideBar({ withoutAnimation: false });
  }
  if (width.value - 1 < WIDTH) {
    useAppStore().toggleDevice('mobile');
    useAppStore().closeSideBar({ withoutAnimation: true });
  } else {
    useAppStore().toggleDevice('desktop');
  }
});

const settingRef = ref<InstanceType<typeof Settings>>();
const feedbackOpen = ref(false);
const feedbackTab = ref<'submit' | 'mine'>('submit');

onMounted(() => {
  const protocol = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
  initWebSocket(protocol + window.location.host + import.meta.env.VITE_APP_BASE_API + '/resource/websocket');
});

onMounted(() => {
  initSSE(import.meta.env.VITE_APP_BASE_API + '/resource/sse');
});

const rootRef = ref<HTMLElement | null>(null);
const isMobileDrawerOpen = computed(() => device.value === 'mobile' && !sidebarHidden.value && sidebar.value.opened);
let pendingFocusAfterClose: 'entry' | 'main' | null = null;

const getSidebarEl = (): HTMLElement | null => rootRef.value?.querySelector<HTMLElement>('.sidebar-container') || null;
const getEntryEl = (): HTMLElement | null => rootRef.value?.querySelector<HTMLElement>('#hamburger-container, .hamburger-container') || null;
const getMainContentEl = (): HTMLElement | null => rootRef.value?.querySelector<HTMLElement>('.app-main') || null;

const isElementShown = (el: HTMLElement): boolean => {
  let node: HTMLElement | null = el;
  while (node && node !== document.body) {
    if (node.hidden || node.getAttribute('aria-hidden') === 'true') return false;
    const style = window.getComputedStyle(node);
    if (style.display === 'none' || style.visibility === 'hidden') return false;
    node = node.parentElement;
  }
  return true;
};

const getSidebarFocusable = (): HTMLElement[] => {
  const root = getSidebarEl();
  if (!root) return [];
  return Array.from(
    root.querySelectorAll<HTMLElement>(
      'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
    )
  ).filter((el) => el.tabIndex >= 0 && el.getAttribute('aria-hidden') !== 'true' && isElementShown(el));
};

const focusEntry = () => {
  getEntryEl()?.focus({ preventScroll: true });
};

const focusMainContent = () => {
  const main = getMainContentEl();
  if (!main) return;
  if (!main.hasAttribute('tabindex')) main.setAttribute('tabindex', '-1');
  main.focus({ preventScroll: true });
};

const closeMobileDrawer = (focusTarget: 'entry' | 'main' | null = 'entry') => {
  if (!isMobileDrawerOpen.value) return;
  pendingFocusAfterClose = focusTarget;
  useAppStore().closeSideBar({ withoutAnimation: false });
};

watch(isMobileDrawerOpen, (open, wasOpen) => {
  if (open) {
    pendingFocusAfterClose = null;
    return;
  }
  if (!wasOpen) return;
  const target = pendingFocusAfterClose;
  pendingFocusAfterClose = null;
  if (target === 'entry') {
    nextTick(() => focusEntry());
  } else if (target === 'main') {
    nextTick(() => focusMainContent());
  }
});

const handleClickOutside = () => {
  closeMobileDrawer('entry');
};

// 题2-① 手机抽屉自动关：点菜单跳转后收起抽屉（原来跳转后抽屉还盖着页面，要再点一次黑遮罩）
const route = useRoute();
watch(
  () => route.fullPath,
  (to, from) => {
    if (to === from) return;
    if (isMobileDrawerOpen.value) {
      closeMobileDrawer('main');
    }
  }
);

// 题2-③ Ctrl+B 开合左栏（桌面）；Esc 关手机抽屉并回入口；手机遮罩打开时 Tab 圈在侧栏内。
// 输入框里不拦 Ctrl+B（不抢系统/输入习惯）；移动端不给 Ctrl+B（抽屉语义与桌面折叠不同）
const onGlobalKeydown = (e: KeyboardEvent) => {
  if (isMobileDrawerOpen.value && (e.key === 'Tab' || e.key === 'Escape')) {
    const sidebarRoot = getSidebarEl();
    // 下拉和确认框会挂到 body，按键交给实际持有焦点的浮层。
    if (e.defaultPrevented || !sidebarRoot) return;
    if (e.target instanceof Element && e.target !== document.body && !sidebarRoot.contains(e.target)) {
      // 账号菜单用 Tab 关闭后，浏览器默认会把焦点送到页面外。
      if (e.key === 'Tab' && e.target.closest('.sidebar-user-panel-popper')) {
        e.preventDefault();
        sidebarRoot.querySelector<HTMLElement>('.sidebar-user__row')?.focus();
      }
      return;
    }
    if (e.key === 'Escape') {
      closeMobileDrawer('entry');
      return;
    }
    const items = getSidebarFocusable();
    if (!items.length) {
      e.preventDefault();
      sidebarRoot?.focus({ preventScroll: true });
      return;
    }
    const active = document.activeElement as HTMLElement | null;
    const currentIndex = active ? items.indexOf(active) : -1;
    let nextIndex: number;
    if (e.shiftKey) {
      nextIndex = currentIndex <= 0 ? items.length - 1 : currentIndex - 1;
    } else {
      nextIndex = currentIndex === -1 ? 0 : (currentIndex + 1) % items.length;
    }
    e.preventDefault();
    items[nextIndex]?.focus();
    return;
  }
  if ((e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey && (e.key === 'b' || e.key === 'B') && device.value !== 'mobile') {
    const target = e.target as HTMLElement | null;
    // contenteditable="" / plaintext-only 等价可编辑，一并让行
    if (target?.closest?.('input, textarea, select, [contenteditable]:not([contenteditable="false"])')) {
      return;
    }
    e.preventDefault();
    useAppStore().toggleSideBar(false);
  }
};

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeydown);
});
onUnmounted(() => {
  window.removeEventListener('keydown', onGlobalKeydown);
  pendingFocusAfterClose = null;
});

// 先让主区域解除 inert，弹窗关闭后焦点才能回到可见的菜单入口。
const releaseMobileDrawer = async () => {
  closeMobileDrawer(null);
  await nextTick();
  focusEntry();
};

const setLayout = async () => {
  if (isMobileDrawerOpen.value) await releaseMobileDrawer();
  settingRef.value?.openSetting();
};

const openFeedback = async (tab: 'submit' | 'mine' = 'submit') => {
  if (isMobileDrawerOpen.value) await releaseMobileDrawer();
  feedbackTab.value = tab;
  feedbackOpen.value = true;
};
</script>

<style lang="scss" scoped>
@use '@/assets/styles/mixin.scss';
@use '@/assets/styles/variables.module.scss' as *;

.app-wrapper {
  @include mixin.clearfix;
  /* 外卡 margin-top 8px 会穿过非 BFC 父级塌到 body（全站多 8px 整页滚动条）——建 BFC 收住 */
  display: flow-root;
  position: relative;
  height: 100%;
  width: 100%;

  &.mobile.openSidebar {
    position: fixed;
    top: 0;
  }
}

.drawer-bg {
  background: #000;
  opacity: 0.3;
  width: 100%;
  top: 0;
  height: 100%;
  position: absolute;
  z-index: 999;
}

/* 壳层顶栏：fixed 定位（滚动不丢顶栏），left/right 跟着 --app-sheet-inset 收边。
   2026-10-27 拍板 Q5=丙 之后 inset=0、外卡圆角=0，顶栏与内容区并进同一片灰画布，
   底部那条 1px rule（theme-framed 里 #app .fixed-header）保留，用来托住页签行 */
.fixed-header {
  position: fixed;
  top: var(--app-sheet-inset, 8px);
  left: calc(#{$base-sidebar-width} + var(--app-sheet-inset, 8px));
  right: var(--app-sheet-inset, 8px);
  z-index: 9;
  width: auto;
  transition: left 0.28s;
  /* 2026-10-27 拍板 Q5=丙：顶栏并进灰画布，不再单独一条白带；
     圆角随 --app-shell-radius 归零（令牌仍在，皮肤层只换值） */
  background: var(--app-ground);
  border-radius: var(--app-shell-radius, 0px) var(--app-shell-radius, 0px) 0 0;
  box-shadow: none;
}

.hideSidebar .fixed-header {
  left: calc(48px + var(--app-sheet-inset, 8px));
}

.sidebarHide .fixed-header {
  left: var(--app-sheet-inset, 8px);
}

.mobile .fixed-header {
  left: var(--app-sheet-inset, 8px);
}

/* 跨 992 断点时 JS 收侧栏带 withoutAnimation，顶栏 left 过渡须同豁免，否则卡瞬移、顶栏飘 0.28s */
.withoutAnimation .fixed-header {
  transition: none;
}
</style>
