<template>
  <section class="app-main">
    <!-- 演示模式（板 Q7-1，2026-12-24）：演示账号登录时的「演示环境」细条（不挡路、点开看规则） -->
    <DemoNotice />
    <router-view v-slot="{ Component, route }">
      <transition :enter-active-class="animate" mode="out-in">
        <keep-alive :include="tagsViewStore.cachedViews">
          <component :is="Component" v-if="!route.meta.link" :key="route.path" />
        </keep-alive>
      </transition>
    </router-view>
    <iframe-toggle />
    <!-- 平台转向（2026-12-14）：业务模块关着时，页面里的接口回 403 MODULE_DISABLED，
         这里淡入一张「功能未开启」内联空态盖住内容区（顶栏与左栏不动） -->
    <ModuleDisabledHost variant="backend" />
    <!-- 工单5 BALL-01：内容区最末预留悬浮球位 + 16px 安全间距，滚到底时末行/操作按钮不压球 -->
    <div v-if="fabSpace" class="app-main-fab-space" aria-hidden="true" />
  </section>
</template>

<script setup name="AppMain" lang="ts">
import { useSettingsStore } from '@/store/modules/settings';
import { useTagsViewStore } from '@/store/modules/tagsView';

import IframeToggle from './IframeToggle/index.vue';
import ModuleDisabledHost from '@/components/ModuleDisabledState/Host.vue';
import DemoNotice from '@/components/DemoNotice/index.vue';
import { needsFabReserve } from './fabYield';
const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const route = useRoute();
const tagsViewStore = useTagsViewStore();
// 工单5 BALL-01：悬浮球隐藏的页面（/ai/assistant*、/agent）不留底部空白
const fabSpace = computed(() => needsFabReserve(route.path));

// 随机动画集合
const animate = ref<string>('');
const animationEnable = ref(useSettingsStore().animationEnable);
watch(
  () => useSettingsStore().animationEnable,
  (val: boolean) => {
    animationEnable.value = val;
    if (val) {
      animate.value = proxy?.animate.animateList[Math.round(Math.random() * proxy?.animate.animateList.length)] as string;
    } else {
      animate.value = proxy?.animate.defaultAnimate as string;
    }
  },
  { immediate: true }
);

onMounted(() => {
  addIframe();
});

watchEffect(() => {
  addIframe();
});

function addIframe() {
  if (route.meta.link) {
    useTagsViewStore().addIframeView(route);
  }
}
</script>

<style lang="scss" scoped>
.app-main {
  /* 2026-10-27 拍板 Q5=丙：外卡（.main-container，sidebar.scss）已无缝/外圆角/外阴影，
     本组件是灰画布上的透明滚动区，白卡直接浮在画布上；--sp-top=手机顶部安全区，桌面为 0
     U-01 让位令牌 --app-fab-yield 唯一定义在 .main-container（桌面 80/手机 84+safe），此处只消费不重复定义 */
  --app-chrome: var(--app-topbar-h);
  --session-chrome: calc(var(--app-chrome) + 16px + var(--app-fab-yield));
  width: auto;
  height: calc(100% - var(--app-chrome) - var(--sp-top, 0px));
  /* 顶栏 absolute 在卡内顶部（layout/index.vue），滚动区让出壳层高度 */
  margin: 0;
  background: transparent;
  border: none;
  border-radius: 0;
  position: relative;
  /* 只纵向滚：表格自己有横向滚动容器，页面级横向滚动没有必要 */
  overflow-x: hidden;
  overflow-y: auto;
}

/* 顶栏 absolute（脱离文档流）时才让出壳层高度；选择器写在 scoped 样式里编译成 .app-main[data-v-x]，
   兄弟节点 .fixed-header 在父组件，不需要带 scope 属性 */
.fixed-header + .app-main {
  margin-top: calc(var(--app-chrome) + var(--sp-top, 0px));
}

/* 工单5 BALL-01：悬浮球固定右下（球高 56/60 + 底距 24 = --app-fab-yield），
   内容区末尾预留球位 + 16px 安全间距：滚到底时最后一行/操作按钮完全高于球、不与球相交 */
.app-main-fab-space {
  height: calc(var(--app-fab-yield, 80px) + var(--dcs-space-lg, 16px));
  pointer-events: none;
}

.hasTagsView {
  .app-main {
    /* 98 = 顶栏 64 + 页签 34 */
    --app-chrome: calc(var(--app-topbar-h) + 34px);
    --session-chrome: calc(var(--app-chrome) + 16px + var(--app-fab-yield));
  }
}

@media (max-width: 992px) {
  .app-main {
    /* U-01 手机档让位量由 .main-container 统一定义（84px+安全区，见 sidebar.scss .mobile 段），
       外卡缩进/圆角同样由外卡承担，本组件不自带 */
  }
}
</style>
<style lang="scss">
::-webkit-scrollbar {
  width: 6px;
  height: 6px;
}

::-webkit-scrollbar-track {
  background-color: var(--el-fill-color-lighter);
}

::-webkit-scrollbar-thumb {
  background-color: var(--el-text-color-placeholder);
  border-radius: 999px;
}
</style>
