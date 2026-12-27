<template>
  <div class="err-404">
    <div class="err-404__code" aria-hidden="true">404</div>
    <h1 class="err-404__title">页面不存在</h1>
    <p class="err-404__desc">这个地址没有对应的页面，可能是网址输错了，或者页面已经搬走。请检查地址，或回到首页继续浏览。</p>
    <el-button type="primary" class="err-404__back" @click="goHome">返回首页</el-button>
  </div>
</template>

<script setup lang="ts">
/**
 * 404 页（工单5 N-05）：路由守卫确认「地址不属于应用任何已知命名空间」后，留在兜底路由渲染本页
 * （不再改道 /403）。文案只说地址不存在，不写权限口吻；整屏居中，不套业务壳层。
 * 403（壳层内说明权限 / 已关闭模块）与 401 仍是各自独立页面。
 */
import { useRouter } from 'vue-router';
import { landingPath } from '@/utils/workspaceNav';
import { useUserStore } from '@/store/modules/user';

const router = useRouter();
const userStore = useUserStore();

/** 回首页与路由守卫同一条落地规则：能进智能体的回工作台，其余回旧后台首页（不写死 /index） */
function goHome() {
  router.push(landingPath(userStore.permissions));
}
</script>

<style lang="scss" scoped>
.err-404 {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  box-sizing: border-box;
  padding: 24px;
  text-align: center;
  background: var(--app-ground, var(--el-bg-color-page));
  color: var(--app-text);
}
.err-404__code {
  font-size: 32px;
  font-weight: 700;
  line-height: 1;
  color: var(--el-color-primary);
}
.err-404__title {
  margin: 18px 0 8px;
  font-size: 20px;
  font-weight: 600;
  color: var(--app-text);
}
.err-404__desc {
  margin: 0 0 24px;
  max-width: 460px;
  font-size: var(--dcs-font-base);
  line-height: 1.7;
  color: var(--dcs-text-secondary);
  overflow-wrap: anywhere;
}
.err-404__back {
  min-width: 110px;
  border-radius: var(--dcs-pill-radius);
}
</style>
