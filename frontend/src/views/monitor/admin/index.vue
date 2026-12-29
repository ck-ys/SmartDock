<template>
  <div class="p-2">
    <support-page-head
      title="应用监控"
      :description="url ? '若长时间无法打开或空白，请确认监控服务已部署并可访问。' : '当前部署未接入应用监控。'"
    />
    <div v-if="url" class="monitor-frame-wrap">
      <i-frame v-model:src="url" />
    </div>
    <el-empty v-else class="monitor-frame-empty" description="接入应用监控后，监控页会在这里打开。" :image-size="96" />
  </div>
</template>

<script setup lang="ts">
import SupportPageHead from '@/views/smartdock/support/components/SupportPageHead.vue';
import { toExternalHttpUrl } from '@/utils/validate';

const url = ref(toExternalHttpUrl(import.meta.env.VITE_APP_MONITOR_ADMIN));
</script>

<style lang="scss" scoped>
.monitor-frame-wrap {
  overflow: hidden;
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
}

.monitor-frame-wrap :deep(> div) {
  height: calc(100vh - 210px) !important;
  min-height: 360px;
}
</style>
