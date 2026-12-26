<template>
  <div class="layout-search-dialog">
    <el-dialog v-model="state.isShowSearch" destroy-on-close width="92%" top="12vh" title="搜索">
      <div class="layout-search-dialog__content">
        <el-autocomplete
          ref="layoutMenuAutocompleteRef"
          v-model="state.menuQuery"
          class="layout-search-dialog__autocomplete"
          :fetch-suggestions="menuSearch"
          placeholder="搜索"
          :fit-input-width="true"
          @select="onHandleSelect"
        >
          <template #prefix>
            <svg-icon class-name="search-icon" icon-class="search" />
          </template>
          <template #default="{ item }">
            <div>
              <svg-icon :icon-class="item.icon" class="mr5" />
              {{ item.title }}
            </div>
          </template>
        </el-autocomplete>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts" name="layoutBreadcrumbSearch">
import { isHttp } from '@/utils/validate';
import { usePermissionStore } from '@/store/modules/permission';
import { useUserStore } from '@/store/modules/user';
import { collectCommandItems, dedupeCommandItems } from '@/components/CommandPalette/commandItems';
import { getSidebarRoutersForUser } from '@/layout/components/Sidebar/memberNav';
type Router = Array<{
  path: string;
  icon?: string;
  title: string;
}>;
type SearchState<T = any> = {
  isShowSearch: boolean;
  menuQuery: string;
  menuList: T[];
};
// 定义变量内容
const layoutMenuAutocompleteRef = ref();
const router = useRouter();
// 与命令面板同一数据源：只认后端按权限下发的菜单树（侧栏合并树里的常驻隐藏页没有菜单权限，不能被搜出来）
const routes = computed(() => getSidebarRoutersForUser(usePermissionStore().getTopbarRoutes(), useUserStore().roles));
const state = reactive<SearchState>({
  isShowSearch: false,
  menuQuery: '',
  menuList: []
});

// 搜索弹窗打开
const openSearch = () => {
  state.menuQuery = '';
  state.isShowSearch = true;
  state.menuList = generateRoutes(routes.value as any);
  nextTick(() => {
    setTimeout(() => {
      layoutMenuAutocompleteRef.value.focus();
    });
  });
};
// 搜索弹窗关闭
const closeSearch = () => {
  state.isShowSearch = false;
};
// 菜单搜索数据过滤
const menuSearch = (queryString: string, cb: (options: any[]) => void) => {
  const options = state.menuList.filter((item) => {
    return item.title.indexOf(queryString) > -1;
  });
  cb(options);
};

// 与命令面板同一口径：跳过 L / '#' 分组本身，包含有权限的隐藏 C 页面，路径拼接走同一纯函数
const generateRoutes = (routes: Parameters<typeof collectCommandItems>[0]): Router =>
  dedupeCommandItems(collectCommandItems(routes)).map((item) => ({
    path: item.path,
    icon: item.icon,
    title: item.group ? `${item.group}/${item.title}` : item.title
  }));
// 当前菜单选中时
const onHandleSelect = (val: any) => {
  const paths = val.path;
  if (isHttp(paths)) {
    // http(s):// 路径新窗口打开
    const pindex = paths.indexOf('http');
    window.open(paths.substring(pindex, paths.length), '_blank');
  } else {
    router.push(paths);
  }
  state.menuQuery = '';
  closeSearch();
};

// 暴露变量
defineExpose({
  openSearch
});
</script>

<style lang="scss" scoped>
/* 六反馈⑦: 弹窗恢复可见关闭按钮(header 不再隐藏) */
.layout-search-dialog {
  :deep(.el-dialog) {
    max-width: 600px;
    border-radius: var(--app-radius-base);
    overflow: visible;
    /* 六反馈⑦: header 不再隐藏, 恢复右上角关闭按钮(弹窗此前没有任何可见关闭方式) */
    .el-dialog__footer {
      display: none;
    }
    .el-dialog__body {
      padding: 20px;
    }
  }

  &__content {
    width: 100%;
  }

  &__autocomplete {
    width: 100%;
  }

  :deep(.el-input__wrapper) {
    min-height: 44px;
    border-radius: var(--app-radius-md);
  }
}
</style>
