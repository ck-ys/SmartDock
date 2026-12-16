<template>
  <span class="scap" :title="current ? `进行中：${current}` : '本会话任务清单'">
    <IconSpan name="clipboard" :size="12" /> 待办 {{ done }}/{{ total }}
  </span>
</template>

<script setup lang="ts">
/**
 * Q11-3 状态胶囊（2026-12-11 批 3）：输入框上方的待办汇总，只显示真实计数。
 * 没有数据源时调用方整颗不画；胶囊是信息条，不假装可点。
 */
import IconSpan from './IconSpan.vue';

defineProps<{ done: number; total: number; current?: string }>();
</script>

<style lang="scss" scoped>
.scap {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  background: var(--color-surface, var(--el-fill-color-light));
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  font-size: 12px;
  white-space: nowrap;
}
</style>
