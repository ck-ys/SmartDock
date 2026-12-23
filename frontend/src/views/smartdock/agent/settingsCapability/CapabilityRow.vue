<template>
  <li class="cap-row">
    <span class="cap-ico" aria-hidden="true"><IconSpan :name="icon || 'sparkles'" :size="16" /></span>
    <div class="cap-main">
      <button type="button" class="cap-hit" @click="$emit('open')">
        <span class="cap-top">
          <b class="cap-name">{{ title }}</b>
          <span v-if="version" class="cap-ver">{{ version }}</span>
          <code v-if="code" class="cap-code">{{ code }}</code>
          <slot name="tags" />
        </span>
        <span class="cap-desc">{{ desc || '暂无说明' }}</span>
        <span v-if="meta" class="cap-meta">{{ meta }}</span>
      </button>
      <slot name="extra" />
    </div>
    <div v-if="$slots.actions" class="cap-actions">
      <slot name="actions" />
    </div>
  </li>
</template>

<script setup lang="ts">
/**
 * 技能 / 工具 / MCP 三节共用的安静列表行：
 * 34px 图标块 + 名称 + 状态标签 + 一行说明 + 行内开关/操作（由使用方通过插槽注入）。
 */
import IconSpan from '@/components/Assistant/IconSpan.vue';

defineProps<{
  title: string;
  code?: string;
  desc?: string;
  meta?: string;
  icon?: string;
  /** 后端补充 C1：行内版本号（如 v1.0.0；空不显示） */
  version?: string;
}>();

defineEmits<{ (e: 'open'): void }>();
</script>

<style scoped lang="scss">
.cap-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
  padding: 10px 2px;
  border-bottom: 1px solid var(--app-rule);
}
.cap-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 34px;
  height: 34px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
}
.cap-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex: 1;
  min-width: 0;
}
.cap-hit {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
  min-width: 0;
  width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:hover .cap-name,
  &:focus-visible .cap-name {
    color: var(--el-color-primary);
  }
  &:focus-visible {
    outline: 1px solid var(--el-color-primary);
    outline-offset: 2px;
    border-radius: var(--dcs-radius-sm);
  }
}
.cap-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.cap-name {
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.cap-code {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.cap-ver {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.cap-desc {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-meta {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex: none;
  max-width: 40%;
}
@media (max-width: 640px) {
  .cap-row {
    flex-wrap: wrap;
  }
  .cap-hit {
    min-height: 44px;
  }
  .cap-actions {
    flex-basis: 100%;
    max-width: none;
    justify-content: flex-start;
    padding-left: 44px;
  }
  .cap-actions :deep(.el-button) {
    min-height: 44px;
    padding: 0 12px;
  }
  .cap-actions :deep(.el-switch) {
    justify-content: center;
    height: 44px;
    min-height: 44px;
    min-width: 44px;
  }
}
</style>
