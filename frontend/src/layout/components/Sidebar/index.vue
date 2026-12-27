<template>
  <div :class="{ 'has-logo': showLogo }" :style="{ backgroundColor: bgColor }">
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
    const root = document.querySelector('.sidebar-container') || document.body;
    const active = root.querySelector('.el-menu-item.is-active') as HTMLElement | null;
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
  const root = document.querySelector('.sidebar-container');
  root?.querySelectorAll('.el-sub-menu__title').forEach((el) => {
    if (el.getAttribute('tabindex') !== '0') el.setAttribute('tabindex', '0');
  });
};

const onSidebarClickOrChange = () => {
  nextTick(enhanceSubMenuTitles);
};

onMounted(() => {
  document.querySelector('.sidebar-container')?.addEventListener('keydown', onSidebarKeydown, true);
  document.querySelector('.sidebar-container')?.addEventListener('click', onSidebarClickOrChange);
  openActiveChain();
  enhanceSubMenuTitles();
});
onUnmounted(() => {
  clearTimeout(openChainTimer);
  document.querySelector('.sidebar-container')?.removeEventListener('keydown', onSidebarKeydown, true);
  document.querySelector('.sidebar-container')?.removeEventListener('click', onSidebarClickOrChange);
});
watch(isCollapse, (collapsed) => {
  if (collapsed) closeActiveChain();
  else openActiveChain();
});
watch(activeMenu, () => openActiveChain());
watch(sidebarRouters, () => {
  openActiveChain();
  nextTick(enhanceSubMenuTitles);
});
</script>
