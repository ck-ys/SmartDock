<template>
  <span class="cap-tag" :class="tone">{{ text }}</span>
</template>

<script setup lang="ts">
/** 能力清单统一小标签：文字 + 语义色（is-ok / is-warn / is-off / is-danger） */
defineProps<{
  text: string;
  tone?: string;
}>();
</script>

<style scoped lang="scss">
.cap-tag {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;

  &.is-ok {
    border-color: var(--el-color-success);
    color: var(--el-color-success);
  }
  &.is-warn {
    border-color: var(--el-color-warning);
    color: var(--el-color-warning);
  }
  &.is-danger {
    border-color: var(--el-color-danger);
    color: var(--el-color-danger);
  }
  &.is-off {
    color: var(--app-faint);
  }
}
</style>
