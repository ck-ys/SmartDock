<template>
  <div class="stp" role="dialog" aria-label="选择要分享的回合">
    <div class="stp-hd">
      <button type="button" class="stp-all" :aria-pressed="allOn" @click="toggleAll">{{ allOn ? '取消全选' : '全选' }}</button>
    </div>
    <div class="stp-list">
      <label v-for="t in turns" :key="t.turnId" class="stp-it" :class="{ off: !t.completed, on: draftSet.has(t.index) }">
        <input type="checkbox" :checked="draftSet.has(t.index)" :disabled="!t.completed" @change="toggle(t.index)" />
        <span class="stp-tx">
          <b class="stp-k">第 {{ t.index + 1 }} 轮</b>
          <span class="stp-p" :title="t.prompt">{{ t.prompt || '（空）' }}</span>
        </span>
        <button type="button" class="stp-loc" title="定位" @click.prevent="emit('locate', t.index)">定位</button>
      </label>
      <p v-if="turns.some((t) => !t.completed)" class="stp-tip">还没完成的回合不能分享</p>
    </div>
    <div class="stp-ft">
      <span class="stp-n">已选 {{ draft.length }} 轮</span>
      <button type="button" class="stp-cancel" @click="emit('cancel')">取消</button>
      <span class="stp-dot">·</span>
      <button type="button" class="stp-ok" :disabled="draft.length === 0" @click="emit('confirm', [...draft])">确认</button>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * Q8 会话分享：选部分回合时的勾选面板（板 20261227 Q8 ★ 方案 1，照 ZCode）。
 * 全选 / 逐轮勾选 / 定位（把这一轮滚到眼前）/ 取消 · 确认。只改本地草稿，点「确认」才交给浮层。
 */
import { computed, ref } from 'vue';
import type { ShareTurnOption } from './shareState';

const props = defineProps<{
  turns: ShareTurnOption[];
  /** 进面板时已选的回合序号 */
  selected: number[];
}>();

const emit = defineEmits<{
  'confirm': [indexes: number[]];
  'cancel': [];
  'locate': [index: number];
}>();

const draft = ref<number[]>([...props.selected]);
const draftSet = computed(() => new Set(draft.value));
const selectable = computed(() => props.turns.filter((t) => t.completed).map((t) => t.index));
const allOn = computed(() => selectable.value.length > 0 && selectable.value.every((i) => draftSet.value.has(i)));

function toggle(index: number) {
  const next = new Set(draft.value);
  if (next.has(index)) {
    next.delete(index);
  } else {
    next.add(index);
  }
  draft.value = [...next].sort((a, b) => a - b);
}

function toggleAll() {
  draft.value = allOn.value ? [] : [...selectable.value];
}
</script>

<style lang="scss" scoped>
.stp {
  display: flex;
  flex-direction: column;
  width: 320px;
  max-width: 100%;
  max-height: 420px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-primary);
}

.stp-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--dcs-space-sm);
  padding: 8px 12px;
  border-bottom: 1px solid var(--dcs-border-color-light);
}

.stp-all,
.stp-loc,
.stp-cancel,
.stp-ok {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--dcs-color-primary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  cursor: pointer;

  &:hover:not(:disabled) {
    text-decoration: underline;
  }
  &:disabled {
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}

.stp-n {
  margin-right: auto;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}

.stp-list {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: 4px;
}

.stp-it {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: var(--dcs-radius-sm);
  cursor: pointer;

  &:hover {
    background: var(--dcs-bg-fill-light);
  }
  &.off {
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
    &:hover {
      background: transparent;
    }
  }
  input {
    flex: none;
    margin: 0;
    accent-color: var(--dcs-color-primary);
  }
}

.stp-tx {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.stp-k {
  font-weight: 400;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}

.stp-p {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-sm);
}

.stp-tip {
  margin: 4px 8px;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.stp-ft {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  padding: 8px 12px;
  border-top: 1px solid var(--dcs-border-color-light);
}

.stp-dot {
  color: var(--dcs-text-placeholder);
}
</style>
