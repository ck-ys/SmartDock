<template>
  <TraceRow
    icon="clipboard"
    label="待办"
    variant="todo"
    :main="mainText"
    :meta="metaText"
    :status="rowStatus"
    :open="open"
    :clickable="!!items"
    :title="items ? '展开 / 收起清单' : '这一步的入参不是合法清单'"
    @toggle="$emit('toggle')"
  >
    <ol v-if="items" class="td-list">
      <li v-for="(t, i) in items" :key="i" class="td-item" :class="t.status">
        <span class="td-ic">
          <IconSpan v-if="t.status === 'completed'" name="check-circle" :size="14" cls="ok-ic" />
          <IconSpan v-else-if="t.status === 'in_progress'" name="arrow-right" :size="14" />
          <IconSpan v-else name="circle" :size="14" />
        </span>
        <span class="td-tx" :class="{ done: t.status === 'completed' }">{{ t.content }}</span>
        <span v-if="t.priority === 'high'" class="td-hi" title="高优先级">高</span>
      </li>
    </ol>
    <div v-else class="td-raw">{{ fallback }}</div>
  </TraceRow>
</template>

<script setup lang="ts">
/**
 * Q10 待办轨迹行（2026-12-11 批 3）：todo_write 的入参本身就是整份清单，
 * 直接解析展示「当前步骤 + 3/5」，不依赖会话级 todo 状态（那是输入框胶囊的源）。
 * 入参解析失败时降级为一行原文，不画空清单。
 */
import { computed } from 'vue';
import IconSpan from './IconSpan.vue';
import TraceRow from './TraceRow.vue';
import type { AssistantStep } from './useAssistant';
import { parseTodoArgs } from './trace';

const props = defineProps<{ step: AssistantStep; open: boolean }>();
defineEmits<{ toggle: [] }>();
/** Q9-03：TraceRow 只认 run/ok/err，已拒绝 / 已停止按中性态降级（不冒充失败） */
const rowStatus = computed<'run' | 'ok' | 'err'>(() =>
  props.step.status === 'err' ? 'err' : props.step.status === 'run' ? 'run' : 'ok'
);

const items = computed(() => parseTodoArgs(props.step.argsText));
const done = computed(() => (items.value ?? []).filter((t) => t.status === 'completed').length);
const total = computed(() => items.value?.length ?? 0);
const current = computed(() => (items.value ?? []).find((t) => t.status === 'in_progress')?.content ?? '');
const mainText = computed(() => (items.value ? current.value || `任务清单 ${total.value} 项` : props.step.verb));
const metaText = computed(() => (items.value ? `${done.value}/${total.value}` : ''));
const fallback = computed(() => {
  const raw = (props.step.argsText || '').trim();
  return raw ? raw.slice(0, 300) : props.step.brief || '没有可展示的清单入参';
});
</script>

<style lang="scss" scoped>
.td-list {
  margin: 2px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.td-item {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--dcs-text-secondary);
}
.td-ic {
  flex: none;
  height: 21px;
  display: inline-flex;
  align-items: center;
  color: var(--dcs-text-placeholder);
}
.td-tx {
  min-width: 0;
  word-break: break-word;

  &.done {
    color: var(--dcs-text-placeholder);
    text-decoration: line-through;
  }
}
.td-hi {
  flex: none;
  font-size: 12px;
  color: var(--dcs-color-warning, #e6a23c);
}
.td-raw {
  font-size: 13px;
  line-height: 1.6;
  color: var(--dcs-text-placeholder);
  word-break: break-word;
  font-family: ui-monospace, Menlo, Consolas, monospace;
}
</style>
