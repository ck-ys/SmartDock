<script setup lang="ts">
/**
 * 「系统设置」菜单入口：2026-12-17 设置页回退为只留个人设置后，管理能力回各自页面；
 * 后台「系统设置」当前落到部署形态页 /agent/deployment（模型与钥匙 / 能力中心 / 成员仍走各自后台菜单）。
 */
import { onMounted } from 'vue';
import { useRouter } from 'vue-router';

const router = useRouter();

onMounted(() => {
  void router.replace({ path: '/agent/deployment' });
});
</script>

<template>
  <div class="settings-gateway">正在打开设置…</div>
</template>

<style scoped lang="scss">
.settings-gateway {
  padding: 48px 24px;
  color: var(--el-text-color-secondary);
  font-size: 14px;
  text-align: center;
}
</style>
