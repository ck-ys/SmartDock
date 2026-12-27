<template>
  <!-- P7(2026-10-27 拍板A)：补标题头+右上关闭钮，与「外观」抽屉关闭动线一致（原先无头无 X 只能点遮罩） -->
  <el-drawer v-model="showSettings" title="菜单导航设置" direction="rtl" size="300px" close-on-click-modal>
    <div class="nav-wrap">
      <el-tooltip content="左侧菜单" placement="bottom">
        <div
          class="item left"
          @click="handleNavType(NavTypeEnum.LEFT)"
          :style="{ '--theme': 'var(--app-accent)' }"
          :class="{ activeItem: navType == NavTypeEnum.LEFT }"
        >
          <b></b><b></b>
        </div>
      </el-tooltip>

      <el-tooltip v-if="!memberOnly" content="混合菜单" placement="bottom">
        <div
          class="item mix"
          @click="handleNavType(NavTypeEnum.MIX)"
          :style="{ '--theme': 'var(--app-accent)' }"
          :class="{ activeItem: navType == NavTypeEnum.MIX }"
        >
          <b></b><b></b>
        </div>
      </el-tooltip>
      <el-tooltip v-if="!memberOnly" content="顶部菜单" placement="bottom">
        <div
          class="item top"
          @click="handleNavType(NavTypeEnum.TOP)"
          :style="{ '--theme': 'var(--app-accent)' }"
          :class="{ activeItem: navType == NavTypeEnum.TOP }"
        >
          <b></b><b></b>
        </div>
      </el-tooltip>
    </div>

    <div class="drawer-item">
      <span>控件圆角</span>
      <span class="comp-style">
        <el-slider v-model="radiusBase" :min="0" :max="32" :step="2" style="width: 120px" @change="radiusBaseChange" />
      </span>
    </div>

    <el-divider />

    <h3 class="drawer-title">系统布局配置</h3>

    <!-- 2026-10-27 重构拍板 Q6=乙：页签栏已整行下线，这里的两只开关一并撤掉（留着就是死控件） -->

    <div class="drawer-item">
      <span>固定 Header</span>
      <span class="comp-style">
        <el-switch v-model="settingsStore.fixedHeader" class="drawer-switch" />
      </span>
    </div>

    <div class="drawer-item">
      <span>显示 Logo</span>
      <span class="comp-style">
        <el-switch v-model="settingsStore.sidebarLogo" class="drawer-switch" />
      </span>
    </div>

    <div class="drawer-item">
      <span>动态标题</span>
      <span class="comp-style">
        <el-switch v-model="settingsStore.dynamicTitle" class="drawer-switch" @change="dynamicTitleChange" />
      </span>
    </div>

    <el-divider />

    <el-button type="primary" plain icon="DocumentAdd" @click="saveSetting">保存配置</el-button>
    <el-button plain icon="Refresh" @click="resetSetting">重置配置</el-button>
  </el-drawer>
</template>

<script setup lang="ts">
import { useDynamicTitle } from '@/utils/dynamicTitle';
import { useAppStore } from '@/store/modules/app';
import { useSettingsStore } from '@/store/modules/settings';
import { usePermissionStore } from '@/store/modules/permission';
import { useUserStore } from '@/store/modules/user';
import { isMemberOnly } from '@/layout/components/Sidebar/memberNav';
import { NavTypeEnum } from '@/enums/NavTypeEnum';
import defaultSettings from '@/settings';
import { DARK_STORAGE_KEY, THEME_MODE_STORAGE_KEY, WORKBENCH_THEME_STORAGE_KEY } from '@/utils/theme';

const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const appStore = useAppStore();
const settingsStore = useSettingsStore();
const permissionStore = usePermissionStore();
const userStore = useUserStore();
const memberOnly = computed(() => isMemberOnly(userStore.roles));

const showSettings = ref(false);
const storeSettings = computed(() => settingsStore);
const navType = ref(settingsStore.navType);
const radiusBase = ref(settingsStore.radiusBase);
// 2026-10-30 题5（方案A）：明暗唯一入口在顶栏「外观」抽屉（AppearanceDrawer → settings.setDark），
// 这里原「纯黑夜主题」开关已撤；本抽屉只管布局，不再持有明暗状态。

/** 菜单导航设置 */
watch(
  () => navType,
  (val: typeof navType) => {
    if (val.value === NavTypeEnum.TOP) {
      appStore.toggleSideBarHide(true);
      permissionStore.setSidebarRouters(permissionStore.defaultRoutes as any);
    } else if (val.value === NavTypeEnum.LEFT) {
      appStore.toggleSideBarHide(false);
      permissionStore.setSidebarRouters(permissionStore.defaultRoutes as any);
    } else if (val.value === NavTypeEnum.MIX) {
      appStore.toggleSideBarHide(false);
    }
  },
  { immediate: true, deep: true }
);

const handleNavType = (val: NavTypeEnum) => {
  settingsStore.navType = val;
  navType.value = val;
};

// 成员轻量后台只保留左侧菜单：把历史保存的 TOP/MIX 一律拉回 LEFT
watch(
  memberOnly,
  (value) => {
    if (value && settingsStore.navType !== NavTypeEnum.LEFT) {
      handleNavType(NavTypeEnum.LEFT);
    }
  },
  { immediate: true }
);

const dynamicTitleChange = () => {
  // 动态设置网页标题
  useDynamicTitle();
};

const radiusBaseChange = (val: number) => {
  settingsStore.radiusBase = val;
  const el = document.documentElement;
  el.style.setProperty('--app-radius-base', `${val}px`);
  el.style.setProperty('--app-radius-sm', `${Math.round(val * 0.6)}px`);
  el.style.setProperty('--app-radius-md', `${val}px`);
  el.style.setProperty('--app-radius-lg', `${Math.round(val * 1.4)}px`);
  el.style.setProperty('--el-border-radius-base', `${val}px`);
  el.style.setProperty('--el-border-radius-small', `${Math.round(val * 0.6)}px`);
};
const saveSetting = () => {
  proxy?.$modal.loading('正在保存到本地，请稍候...');
  const settings = useStorage<LayoutSetting>('layout-setting', defaultSettings);
  settings.value.tagsView = storeSettings.value.tagsView;
  settings.value.tagsIcon = storeSettings.value.tagsIcon;
  settings.value.fixedHeader = storeSettings.value.fixedHeader;
  settings.value.sidebarLogo = storeSettings.value.sidebarLogo;
  settings.value.dynamicTitle = storeSettings.value.dynamicTitle;
  settings.value.sideTheme = storeSettings.value.sideTheme;
  settings.value.theme = storeSettings.value.theme;
  settings.value.accent = storeSettings.value.accent;
  settings.value.navType = storeSettings.value.navType;
  settings.value.radiusBase = storeSettings.value.radiusBase;
  setTimeout(() => {
    proxy?.$modal.closeLoading();
  }, 1000);
};
const resetSetting = () => {
  proxy?.$modal.loading('正在清除设置缓存并刷新，请稍候...');
  useStorage<any>('layout-setting', null).value = null;
  localStorage.removeItem(DARK_STORAGE_KEY);
  localStorage.removeItem(THEME_MODE_STORAGE_KEY);
  localStorage.removeItem(WORKBENCH_THEME_STORAGE_KEY);
  setTimeout(() => window.location.reload(), 1000);
};
const openSetting = () => {
  showSettings.value = true;
};

onMounted(() => {
  radiusBaseChange(storeSettings.value.radiusBase);
});

defineExpose({
  openSetting
});
</script>

<style lang="scss" scoped>
/* U-13：主题预览块（setting-drawer-block-checbox 系）已随 U-24 外观抽屉（AppearanceDrawer）下线，
   模板零引用的死样式连同其中灰阴影 / Ant 旧蓝对勾 / rgba 近黑标题三处字面量一并删除；
   旧嵌套的 .setting-drawer-title .drawer-title 选择器本就不命中现役 h3.drawer-title（无样式变化） */
/* P7 补刀(四席复审 P2-6)：裸 h3 落浏览器默认（1.17em+1em 边距）比抽屉标题还大——层级倒挂；
   收到 13px/600 并对齐外观抽屉小节标题 */
.drawer-title {
  margin: 0 0 4px;
  font-size: 13px;
  font-weight: 600;
  color: var(--app-text, var(--el-text-color-primary));
}
.drawer-item {
  padding: 12px 0;
  font-size: 14px;

  .comp-style {
    float: right;
    margin: -3px 8px 0px 0px;
  }
}

// 导航模式
.nav-wrap {
  display: flex;
  justify-content: flex-start;
  align-items: center;
  margin-top: 10px;
  margin-bottom: 20px;

  .activeItem {
    border: 2px solid #{'var(--theme)'} !important;
  }

  .item {
    position: relative;
    margin-right: 16px;
    cursor: pointer;
    width: 56px;
    height: 48px;
    border-radius: var(--dcs-radius-sm);
    /* 缩略图跟随主题：深色下不能还画成亮灰底 + 藏青块 */
    background: var(--app-raised);
    border: 2px solid transparent;
  }

  .left {
    b:first-child {
      display: block;
      height: 30%;
      background: var(--app-sheet-bg);
    }
    b:last-child {
      width: 30%;
      background: var(--app-text);
      position: absolute;
      height: 100%;
      top: 0;
      border-radius: var(--dcs-radius-sm) 0 0 var(--dcs-radius-sm);
    }
  }
  .mix {
    b:first-child {
      border-radius: var(--dcs-radius-sm) var(--dcs-radius-sm) 0 0;
      display: block;
      height: 30%;
      background: var(--app-text);
    }
    b:last-child {
      width: 30%;
      background: var(--app-text);
      position: absolute;
      height: 70%;
      border-radius: 0 0 0 var(--dcs-radius-sm);
    }
  }
  .top {
    b:first-child {
      display: block;
      height: 30%;
      background: var(--app-text);
      border-radius: var(--dcs-radius-sm) var(--dcs-radius-sm) 0 0;
    }
  }
}
</style>
