<template>
  <div class="ui-liststate">
    <div v-if="loading" class="ui-liststate__skeleton" aria-busy="true" aria-live="polite">
      <span v-for="n in skeletonRows" :key="n" class="ui-liststate__bar" />
    </div>
    <div v-else-if="error" class="ui-liststate__panel ui-liststate__panel--error" role="alert">
      <p class="ui-liststate__title">加载失败</p>
      <p class="ui-liststate__hint">{{ typeof error === 'string' ? error : errorText }}</p>
      <el-button type="primary" plain @click="emit('retry')">重试</el-button>
    </div>
    <el-empty v-else-if="empty" class="ui-liststate__panel" :description="emptyText" :image-size="80">
      <slot name="empty-action" />
    </el-empty>
    <slot v-else />
  </div>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    loading?: boolean;
    error?: boolean | string;
    empty?: boolean;
    emptyText?: string;
    errorText?: string;
    skeletonRows?: number;
  }>(),
  {
    loading: false,
    error: false,
    empty: false,
    emptyText: '暂无数据',
    errorText: '请求没有成功，请检查网络或权限后重试。',
    skeletonRows: 5
  }
);

const emit = defineEmits<{ retry: [] }>();
</script>

<style scoped lang="scss">
.ui-liststate {
  min-height: 160px;
}

.ui-liststate__skeleton {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 0;
}

.ui-liststate__bar {
  height: 40px;
  border-radius: var(--dcs-radius-sm);
  background: linear-gradient(90deg, var(--dcs-bg-fill-light) 25%, var(--dcs-bg-fill-lighter) 37%, var(--dcs-bg-fill-light) 63%);
  background-size: 400% 100%;
  animation: ui-liststate-shimmer 1.4s ease infinite;
}

.ui-liststate__panel {
  margin: 12px 0;
  padding: 28px 16px;
  border: 1px dashed var(--dcs-border-color);
  border-radius: var(--dcs-radius-md);
  text-align: center;
  background: var(--dcs-bg-card);
}

.ui-liststate__title {
  margin: 0 0 6px;
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  color: var(--dcs-text-primary);
}

.ui-liststate__hint {
  margin: 0 0 14px;
  font-size: var(--dcs-font-base);
  line-height: 20px;
  color: var(--dcs-text-secondary);
}

@keyframes ui-liststate-shimmer {
  0% {
    background-position: 100% 50%;
  }
  100% {
    background-position: 0 50%;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ui-liststate__bar {
    animation: none;
  }
}
</style>
