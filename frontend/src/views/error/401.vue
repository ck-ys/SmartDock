<template>
  <div class="err-401">
    <div class="err-401__main">
      <div class="err-401__code" aria-hidden="true">401</div>
      <h1 class="err-401__title">您没有权限访问此页面</h1>
      <p class="err-401__desc">请返回首页，或联系管理员确认账号权限。</p>
      <div class="err-401__actions">
        <el-button type="primary" class="err-401__back" @click="goHome">返回首页</el-button>
        <el-button class="err-401__back" @click="back">返回上一页</el-button>
      </div>
    </div>
    <img class="err-401__img" :src="errGif" alt="401 权限提示示意图" />
  </div>
</template>

<script setup lang="ts">
/**
 * 401 页（Q8.10）：文案改人话，去掉旧版生硬警告话术；
 * 布局改为响应式：390 下图片限宽并上下堆叠，避免横向溢出。
 */
import { useRoute, useRouter } from 'vue-router';
import errImage from '@/assets/401_images/401.gif';

const route = useRoute();
const router = useRouter();
const errGif = ref(errImage + '?' + +new Date());

function goHome() {
  router.push('/');
}

function back() {
  if (route.query.noGoBack) {
    router.push('/');
    return;
  }
  if (window.history.length > 1) {
    router.back();
    return;
  }
  router.push('/');
}
</script>

<style lang="scss" scoped>
.err-401 {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 32px;
  width: 100%;
  max-width: 880px;
  min-height: 100vh;
  box-sizing: border-box;
  margin: 0 auto;
  padding: 32px 24px;
  background: var(--app-ground, var(--el-bg-color-page));
  color: var(--app-text);
}
.err-401__main {
  flex: 1;
  min-width: 0;
}
.err-401__code {
  font-size: 60px;
  font-weight: 700;
  line-height: 1;
  color: var(--el-color-primary);
}
.err-401__title {
  margin: 18px 0 8px;
  font-size: 20px;
  font-weight: 600;
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.err-401__desc {
  margin: 0 0 24px;
  max-width: 460px;
  font-size: var(--dcs-font-base);
  line-height: 1.7;
  color: var(--dcs-text-secondary);
  overflow-wrap: anywhere;
}
.err-401__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.err-401__back {
  min-width: 110px;
  border-radius: var(--dcs-pill-radius);
}
.err-401__img {
  display: block;
  flex: none;
  width: 313px;
  max-width: 100%;
  height: auto;
}
@media (max-width: 640px) {
  .err-401 {
    flex-direction: column-reverse;
    gap: 16px;
    padding: 24px 16px;
  }
  .err-401__img {
    width: 200px;
  }
  .err-401__main {
    width: 100%;
  }
}
</style>
