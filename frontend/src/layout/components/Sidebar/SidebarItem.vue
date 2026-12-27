<template>
  <div v-if="!item.hidden">
    <!-- L 型分组标题：纯文字标签，不可点、不展开；M 型 path='#' 走下方可折叠小组 -->
    <template v-if="isLabel">
      <div v-if="isNest || !sidebarCollapsed" class="menu-group-label" :class="{ 'menu-group-label-root': !isNest }" :title="item.meta?.title">{{ item.meta?.title }}</div>
      <sidebar-item
        v-for="(child, index) in item.children"
        :key="child.path + index"
        :is-nest="true"
        :item="child"
        :base-path="childBasePath(child)"
        class="nest-menu"
      />
    </template>

    <!-- M 型 path='#' 小组（系统下：后台管理 / 运行监控 / 支持与反馈；成员轻量分组）：
         可折叠 el-sub-menu，标题带条目数，索引 group: 前缀不与路由 URL 冲突，子项仍挂父级 basePath -->
    <el-sub-menu v-else-if="isHashGroup" :index="hashGroupIndex" teleported popper-class="dcs-sidebar-popper">
      <template v-if="item.meta" #title>
        <svg-icon v-if="item.meta.icon" :icon-class="item.meta.icon" />
        <span class="menu-title group-title" :title="hasTitle(item.meta?.title)">{{ item.meta?.title }}</span>
        <span class="group-count">{{ hashGroupCount }}</span>
      </template>
      <sidebar-item
        v-for="(child, index) in item.children"
        :key="child.path + index"
        :is-nest="true"
        :item="child"
        :base-path="childBasePath(child)"
        class="nest-menu"
      />
    </el-sub-menu>

    <template v-else-if="hasOneShowingChild(item, item.children) && (!onlyOneChild.children || onlyOneChild.noShowingChildren) && !item.alwaysShow">
      <app-link v-if="onlyOneChild.meta" :to="resolvePath(onlyOneChild.path, onlyOneChild.query)">
        <el-menu-item :index="resolvePath(onlyOneChild.path)" :class="{ 'submenu-title-noDropdown': !isNest }">
          <svg-icon :icon-class="onlyOneChild.meta.icon || (item.meta && item.meta.icon)" />
          <template #title>
            <span class="menu-title" :title="hasTitle(onlyOneChild.meta.title)">{{ onlyOneChild.meta.title }}</span>
            <!-- 待审徽标：声明式——菜单 meta.badge 指定徽标键（路径→键的映射在 permission store 建路由时注入），
                 通用组件不认识具体业务路径；仅有权限者显示，折叠态红点 -->
            <el-badge
              v-if="badgeKey && badgeValue > 0"
              :value="badgeValue > 99 ? '99+' : badgeValue"
              :max="99"
              :is-dot="sidebarCollapsed"
              class="menu-review-badge"
            />
          </template>
        </el-menu-item>
      </app-link>
    </template>

    <el-sub-menu v-else ref="subMenu" :index="resolvePath(item.path)" teleported popper-class="dcs-sidebar-popper">
      <template v-if="item.meta" #title>
        <svg-icon :icon-class="item.meta ? item.meta.icon : ''" />
        <span class="menu-title" :title="hasTitle(item.meta?.title)">{{ item.meta?.title }}</span>
      </template>

      <sidebar-item
        v-for="(child, index) in item.children"
        :key="child.path + index"
        :is-nest="true"
        :item="child"
        :base-path="childBasePath(child)"
        class="nest-menu"
      />
    </el-sub-menu>
  </div>
</template>

<script setup lang="ts">
import { isExternal } from '@/utils/validate';
import AppLink from './Link.vue';
import { RouteRecordRaw } from 'vue-router';
import type { PropType } from 'vue';
import { useFileReviewBadgeStore } from '@/store/modules/fileReviewBadge';
import { useAppStore } from '@/store/modules/app';
import { countGroupItems, groupIndex, isHashGroupItem, isLabelItem, resolveMenuPath } from './sidebarMenu';

const props = defineProps({
  item: {
    type: Object as PropType<RouteRecordRaw>,
    required: true
  },
  isNest: {
    type: Boolean,
    default: false
  },
  basePath: {
    type: String,
    default: ''
  }
});

const onlyOneChild = ref<any>({});

// 12b 文件审核待审徽标：轮询幂等启动（store 内保证单定时器），无权限者空跑
const fileReviewBadge = useFileReviewBadgeStore();
const appStore = useAppStore();
const sidebarCollapsed = computed(() => !appStore.sidebar.opened);
// 待审徽标（声明式）：菜单 meta.badge 指定徽标键，键到数据的取数在 badge store；
// 路径 → meta.badge 的注入见 permission store 的 MENU_BADGE_MAP，以后加角标不再改本组件
const badgeKey = computed(() => (onlyOneChild.value?.meta as Record<string, unknown> | undefined)?.badge as string | undefined || '');
const badgeValue = computed(() => fileReviewBadge.badgeCount(badgeKey.value));
onMounted(() => fileReviewBadge.ensureStarted());

const isLabel = computed(() => isLabelItem(props.item));
const isHashGroup = computed(() => isHashGroupItem(props.item));
const hashGroupIndex = computed(() => groupIndex(props.basePath, props.item));
const hashGroupCount = computed(() => countGroupItems(props.item.children));

const childBasePath = (child: RouteRecordRaw): string => (child.path === '#' ? props.basePath : resolvePath(child.path));

const hasOneShowingChild = (parent: RouteRecordRaw, children?: RouteRecordRaw[]) => {
  if (!children) {
    children = [];
  }
  const showingChildren = children.filter((item) => {
    if (item.hidden) {
      return false;
    }
    onlyOneChild.value = item;
    return true;
  });

  // When there is only one child router, the child router is displayed by default
  if (showingChildren.length === 1) {
    return true;
  }

  // Show parent if there are no child router to display
  if (showingChildren.length === 0) {
    onlyOneChild.value = { ...parent, path: '', noShowingChildren: true };
    return true;
  }

  return false;
};

const resolvePath = (routePath: string, routeQuery?: string): any => {
  if (isExternal(routePath)) {
    return routePath;
  }
  if (isExternal(props.basePath as string)) {
    return props.basePath;
  }
  const fullPath = routePath === '' ? resolveMenuPath('', props.basePath) : resolveMenuPath(routePath, props.basePath);
  if (routeQuery) {
    try {
      const query = JSON.parse(routeQuery);
      return { path: fullPath, query: query };
    } catch {
      // 题3-① 菜单参数填了非 JSON（如 tab=1）时 JSON.parse 抛错会让整条菜单渲染失败凭空消失：
      // 容错退化为无参跳转，控制台留痕便于排查配置
      console.warn(`[menu] 菜单参数不是合法 JSON，已按无参跳转处理：${fullPath}（query=${routeQuery}）`);
    }
  }
  return fullPath;
};

const hasTitle = (title: string | undefined): string => {
  if (!title || title.length <= 5) {
    return '';
  }
  return title;
};
</script>

<style scoped lang="scss">
/* 分组标题：不可点、不展开，只当一条小标签；Q9-1 二级文字起点 56，
   标签用同一左缘（行左缩 6 + 内缩 50） */
.menu-group-label {
  height: 24px;
  line-height: 24px;
  margin: 8px var(--app-nav-inset) 0;
  padding-left: 50px;
  overflow: hidden;
  color: var(--app-side-text);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  letter-spacing: 0.02em;
  white-space: nowrap;
  text-overflow: ellipsis;
  opacity: 0.62;
  pointer-events: none;
}

/* 顶级分组（parent_id=0）：未来若出现，文字按一级菜单左缘 38 对齐。 */
.menu-group-label.menu-group-label-root {
  padding-left: 32px;
}

/* 可折叠小组标题右侧条目数（「后台管理 9」） */
.group-count {
  flex: none;
  margin-left: auto;
  color: var(--app-side-faint);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}

.group-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 12b 文件审核待审徽标：随菜单标题内联，去掉 EP 默认右上角位移 */
.menu-review-badge {
  margin-left: 8px;

  :deep(.el-badge__content) {
    transform: none;
  }
}
</style>
