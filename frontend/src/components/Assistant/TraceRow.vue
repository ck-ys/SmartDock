<template>
  <div class="trow" :class="['st-' + status, { open, 'is-todo': variant === 'todo' }]">
    <button
      type="button"
      class="trow-h"
      :disabled="!clickable"
      :aria-expanded="clickable ? open : undefined"
      :title="title || undefined"
      @click="clickable && $emit('toggle')"
    >
      <IconSpan :name="icon" :size="16" :cls="status === 'err' ? 'fail-ic' : ''" />
      <span class="trow-cat" :class="{ run: status === 'run', err: status === 'err' }">{{ label }}</span>
      <span class="trow-main">{{ main }}</span>
      <span v-if="meta" class="trow-meta">{{ meta }}</span>
      <span v-if="clickable" class="trow-chev"
        ><IconSpan :name="open ? 'chevron-up' : 'chevron-down'" :size="12"
      /></span>
    </button>
    <div v-if="open" class="trow-detail"><slot /></div>
  </div>
</template>

<script setup lang="ts">
/**
 * Q10 轨迹行壳（2026-12-11 批 3）：MCP / 待办等特殊行共用。
 * 行本身无边框、无底色；只有图标 / 类别 / 主文 / 次文 / chevron。
 * 运行中只让类别文字扫光；失败整行红，不静默变完成。
 */
import IconSpan from './IconSpan.vue';

withDefaults(
  defineProps<{
    icon: string;
    label: string;
    main: string;
    meta?: string;
    status?: 'run' | 'ok' | 'err';
    open?: boolean;
    clickable?: boolean;
    title?: string;
    /** Q4-1/Q7-1：待办行颜色与普通轨迹行相反（「待办」深、当前项/进度浅） */
    variant?: 'default' | 'todo';
  }>(),
  { meta: '', status: 'ok', open: false, clickable: true, title: '', variant: 'default' }
);
defineEmits<{ toggle: [] }>();
</script>

<style lang="scss" scoped>
.trow {
  display: flex;
  flex-direction: column;
  font-size: 14px;
  line-height: 24px;
  min-width: 0;
}
.trow-h {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 24px;
  width: fit-content;
  max-width: 100%;
  margin: 0;
  padding: 0;
  border: 0;
  background: none;
  color: var(--dcs-text-secondary);
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  border-radius: 4px;

  &:disabled {
    cursor: default;
  }
  &:not(:disabled):hover {
    background: rgba(127, 127, 127, 0.06);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
  }
}
.trow-cat {
  flex: none;
  color: var(--dcs-text-placeholder);

  &.run {
    background: linear-gradient(90deg, #6b7280 25%, var(--el-color-primary) 50%, #6b7280 75%);
    background-size: 200% 100%;
    -webkit-background-clip: text;
    background-clip: text;
    color: transparent;
    animation: dcs-sweep 1.4s linear infinite;
  }
  &.err {
    color: var(--dcs-color-danger);
  }
}
.trow-main {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
}
.trow-meta {
  flex: none;
  color: var(--dcs-text-placeholder);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.trow-chev {
  flex: none;
  color: var(--dcs-text-placeholder);
}
.trow-detail {
  margin: 4px 0 2px 22px;
  min-width: 0;
}
/* Q4-1/Q7-1：待办行颜色翻转——「待办」深（#5a5a5a 档）、当前项与进度浅（#9e9e9e 档）；
   放在 .st-err 之前：失败态仍以红色为准 */
.trow.is-todo .trow-cat {
  color: var(--dcs-text-secondary);
}
.trow.is-todo .trow-main,
.trow.is-todo .trow-meta,
.trow.is-todo .trow-chev {
  color: var(--color-foreground-subtlest, var(--dcs-text-placeholder));
}
.st-err .trow-main,
.st-err .trow-cat {
  color: var(--dcs-color-danger);
}
/* 390：主文允许换行（长工具名 / 长清单项不横向溢出） */
@media (max-width: 430px) {
  .trow-h {
    flex-wrap: wrap;
  }
  .trow-main {
    white-space: normal;
    word-break: break-word;
  }
}
</style>
