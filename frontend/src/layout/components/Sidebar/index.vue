<template>
  <div
    ref="sidebarRootRef"
    :class="{ 'has-logo': showLogo }"
    :style="{ backgroundColor: bgColor }"
    :inert="(appStore.device === 'mobile' && isCollapse) || undefined"
    role="navigation"
    aria-label="侧栏菜单"
    tabindex="-1"
  >
    <brand-row v-if="showLogo" :collapse="isCollapse" />
    <el-scrollbar :class="sideTheme" wrap-class="scrollbar-wrapper">
      <transition :enter-active-class="proxy?.animate.menuSearchAnimate.enter" mode="out-in">
        <el-menu
          ref="menuRef"
          :default-active="activeMenu"
          :collapse="isCollapse"
          :background-color="bgColor"
          :text-color="textColor"
          :unique-opened="true"
          active-text-color="var(--app-side-active-text)"
          :collapse-transition="false"
          :popper-offset="12"
          mode="vertical"
        >
          <sidebar-item v-for="(r, index) in sidebarRouters" :key="r.path + index" :item="r" :base-path="rootBasePath(r)" />
        </el-menu>
      </transition>
    </el-scrollbar>
    <user-row :collapse="isCollapse" @set-layout="emit('set-layout')" @feedback="emit('feedback')" />
  </div>
</template>

<script setup lang="ts">
import BrandRow from './BrandRow.vue';
import UserRow from './UserRow.vue';
import SidebarItem from './SidebarItem.vue';
import variables from '@/assets/styles/variables.module.scss';
import { useAppStore } from '@/store/modules/app';
import { useSettingsStore } from '@/store/modules/settings';
import { usePermissionStore } from '@/store/modules/permission';
import { useUserStore } from '@/store/modules/user';
import { RouteRecordRaw } from 'vue-router';
import { findAncestorChain, type SidebarMenuItem } from './sidebarMenu';
import { getSidebarRoutersForUser } from './memberNav';

const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const emit = defineEmits<{ 'set-layout': []; feedback: [] }>();
const sidebarRootRef = ref<HTMLElement | null>(null);

const route = useRoute();
const appStore = useAppStore();
const settingsStore = useSettingsStore();
const permissionStore = usePermissionStore();
const userStore = useUserStore();
const rawSidebarRouters = computed<RouteRecordRaw[]>(() => permissionStore.getSidebarRoutes());
// 成员轻量侧栏只列 6 个成员页，不再显示顶层「首页」；完整菜单保留「首页」
const sidebarRouters = computed<SidebarMenuItem[]>(() => getSidebarRoutersForUser(rawSidebarRouters.value, userStore.roles));
const showLogo = computed(() => settingsStore.sidebarLogo);
const sideTheme = computed(() => settingsStore.sideTheme);
const isCollapse = computed(() => !appStore.sidebar.opened);

const activeMenu = computed(() => {
  const { meta, path } = route;
  if (meta.activeMenu) {
    return meta.activeMenu as string;
  }
  return path;
});

const rootBasePath = (r: SidebarMenuItem) => (r.path === '#' ? r.parentPath || '' : r.path);

const bgColor = computed(() => (settingsStore.dark ? variables.menuBackground : variables.menuLightBackground));
const textColor = computed(() => (settingsStore.dark ? variables.menuColor : variables.menuLightColor));

// 手动展开 / 收起由 el-menu 自己记（页面内有效）；切路由 / 重挂时以当前路由祖先链为准。
// 开着的分组不再写 localStorage：读它的那段恢复逻辑已随「不被旧状态覆盖」一并撤掉。
const menuRef = ref();
let openChainTimer: ReturnType<typeof setTimeout> | undefined;

const scrollActiveIntoView = () => {
  nextTick(() => {
    // 手机抽屉按键盘焦点滚动，延迟展开当前路由时不能把焦点滚出视口。
    if (appStore.device === 'mobile') return;
    const active = sidebarRootRef.value?.querySelector<HTMLElement>('.el-menu-item.is-active');
    active?.scrollIntoView?.({ block: 'nearest' });
  });
};

// 收起态（手机档抽屉没拉开、桌面折叠成图标轨）下 el-menu.open() 不是内层展开而是弹出浮层，会盖在页面内容上；
// 所以祖先链只在展开态自动打开：调度前判一次，nextTick 真正调 open 前再判一次。
// 逐个打开祖先链：外层先 open，nextTick 后内层索引才确保已注册；try/catch 防未注册索引抛错中断
const openActiveChain = (attempt = 0) => {
  clearTimeout(openChainTimer);
  if (isCollapse.value) return;
  nextTick(() => {
    if (isCollapse.value) return;
    const chain = findAncestorChain(sidebarRouters.value, activeMenu.value);
    chain.forEach((idx) => {
      try {
        menuRef.value?.open(idx);
      } catch {
        // 子菜单尚未注册时忽略，由重试兜底
      }
    });
    if (attempt < 3) {
      openChainTimer = setTimeout(() => openActiveChain(attempt + 1), 60);
    }
    scrollActiveIntoView();
  });
};

// 侧栏被收起时把当前链关掉：不留给收起态一份「已打开」的分组，避免它以浮层形式残留
const closeActiveChain = () => {
  const chain = findAncestorChain(sidebarRouters.value, activeMenu.value);
  [...chain].reverse().forEach((idx) => {
    try {
      menuRef.value?.close(idx);
    } catch {
      // 未注册的索引直接忽略
    }
  });
};

const getSidebarRoot = (): HTMLElement | null => sidebarRootRef.value || document.querySelector<HTMLElement>('.sidebar-container');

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

const isMobileMenuOpen = computed(() => appStore.device === 'mobile' && appStore.sidebar.opened);

const focusInitialMenuTarget = () => {
  const root = sidebarRootRef.value;
  if (!root || !isMobileMenuOpen.value) return;
  const first = (selector: string) => Array.from(root.querySelectorAll<HTMLElement>(selector)).find(isElementShown);
  const target = first('.el-sub-menu__title') ?? first('.el-menu a[href]') ?? root;
  target.focus();
};

// 空菜单到达或当前项被移除时补焦点，不打断已经接管按键的弹窗。
const recoverFocusAfterMenuChange = () => {
  const active = document.activeElement;
  if (!active || active === document.body || active === sidebarRootRef.value) focusInitialMenuTarget();
};

// 键盘可达：EP 的 .el-sub-menu__title 默认无 tabindex；补齐 tabindex=0 与 Enter/Space 展开收起
const onSidebarKeydown = (e: KeyboardEvent) => {
  if (e.key !== 'Enter' && e.key !== ' ') return;
  const target = e.target as HTMLElement | null;
  if (!target?.classList?.contains('el-sub-menu__title')) return;
  e.preventDefault();
  e.stopPropagation();
  target.click();
};

const enhanceSubMenuTitles = () => {
  getSidebarRoot()
    ?.querySelectorAll('.el-sub-menu__title')
    .forEach((el) => {
      if (el.getAttribute('tabindex') !== '0') el.setAttribute('tabindex', '0');
    });
};

const onSidebarClickOrChange = () => {
  nextTick(enhanceSubMenuTitles);
};

let menuRootEl: HTMLElement | null = null;

onMounted(() => {
  menuRootEl = getSidebarRoot();
  menuRootEl?.addEventListener('keydown', onSidebarKeydown, true);
  menuRootEl?.addEventListener('click', onSidebarClickOrChange);
  openActiveChain();
  enhanceSubMenuTitles();
});
onUnmounted(() => {
  clearTimeout(openChainTimer);
  menuRootEl?.removeEventListener('keydown', onSidebarKeydown, true);
  menuRootEl?.removeEventListener('click', onSidebarClickOrChange);
  menuRootEl = null;
});
watch(isCollapse, (collapsed) => {
  if (collapsed) closeActiveChain();
  else openActiveChain();
  if (!collapsed) nextTick(enhanceSubMenuTitles);
});
watch(activeMenu, () => openActiveChain());
watch(sidebarRouters, () => {
  openActiveChain();
  nextTick(() => {
    enhanceSubMenuTitles();
    recoverFocusAfterMenuChange();
  });
});
watch(isMobileMenuOpen, (open) => {
  if (!open) return;
  nextTick(() => {
    if (!isMobileMenuOpen.value) return;
    enhanceSubMenuTitles();
    focusInitialMenuTarget();
  });
});
</script>
