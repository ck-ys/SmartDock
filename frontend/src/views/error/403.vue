<template>
  <div class="err-403">
    <!-- 平台转向（2026-12-14）：旧地址指向已关闭的业务模块时，路由守卫带 ?module=<key> 进来。
         这时不是「无权 / 不存在」，而是「功能未开启」——给 owner 开启入口、给成员复制申请话术 -->
    <ModuleDisabledState v-if="closedModule" :module-key="closedModule" />
    <template v-else>
      <div class="err-403__code">403</div>
      <h2 class="err-403__title">这个页面打不开</h2>
      <p class="err-403__desc">它可能不存在，也可能需要相应权限才能访问；如需使用，请联系本单位管理员开通。</p>
      <el-button type="primary" class="err-403__back" @click="goHome">返回首页</el-button>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 403 说明页（批一 P0-3）：登录用户访问本人路由表里没有的动态路径时，
 * 由 permission.ts 守卫接进本页。由 Layout 包裹渲染，菜单/顶栏仍在
 * （区别于 401/404 整屏页）；因后端按权限过滤菜单、前端无法区分「无权」
 * 与「真不存在」，未匹配路径统一落本页，文案按「不存在或无权」双口径给指引
 * （取舍记录见施工计划批一节 2026-10-26 施工修订）。
 *
 * 平台转向（2026-12-14）：query.module 是五个业务模块 key 之一时改画「功能未开启」内联空态。
 * 只认白名单里的 key，别的值一律按普通 403 走（不让别人用地址栏编一个模块名）。
 */
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import ModuleDisabledState from '@/components/ModuleDisabledState/index.vue';
import type { ModuleKey } from '@/api/smartdock/module';
import { landingPath } from '@/utils/workspaceNav';
import { useUserStore } from '@/store/modules/user';

const MODULE_KEYS: ReadonlyArray<string> = ['profile', 'billing', 'risk', 'mission', 'file_security'];

const router = useRouter();
const route = useRoute();
const userStore = useUserStore();

const closedModule = computed<ModuleKey | ''>(() => {
  const raw = route.query.module;
  return typeof raw === 'string' && MODULE_KEYS.includes(raw) ? (raw as ModuleKey) : '';
});

/** 「首页」与路由守卫同一条落地规则：能进智能体的回工作台，其余回旧后台首页（不写死 /index） */
function goHome() {
  router.push(landingPath(userStore.permissions));
}
</script>

<style lang="scss" scoped>
.err-403 {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 60vh;
  padding: 24px;
  text-align: center;

  &__code {
    font-size: 64px;
    font-weight: 700;
    line-height: 1;
    color: var(--el-color-primary);
  }
  &__title {
    margin: 18px 0 8px;
    font-size: 20px;
    font-weight: 600;
    color: var(--app-text);
  }
  &__desc {
    margin: 0 0 24px;
    max-width: 460px;
    font-size: 13px;
    line-height: 1.7;
    color: var(--dcs-text-secondary);
  }
  &__back {
    min-width: 110px;
    border-radius: var(--dcs-pill-radius);
  }
}
</style>
