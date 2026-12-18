<template>
  <Teleport to="body">
    <div
      v-if="modelValue"
      class="rpd-scrim"
      role="dialog"
      aria-modal="true"
      aria-label="回滚本轮改动"
      @click.self="onCancel"
    >
      <div class="rpd-modal">
        <div class="rpd-head">
          <b class="rpd-title">回滚前先预检</b>
          <button type="button" class="rpd-x" title="关闭（Esc）" aria-label="关闭" @click="onCancel">
            <IconSpan name="x" :size="14" />
          </button>
        </div>

        <div class="rpd-body">
          <div v-if="loading" class="rpd-state" role="status">正在检查版本与基线，请稍候…</div>
          <template v-else-if="result">
            <p class="rpd-lead">只回滚可安全撤销的旧文件；本轮新建文件不会随回滚删除，需要手动删除。</p>

            <section v-if="result.safe.length" class="rpd-sec is-safe">
              <h4>可安全撤销（{{ result.safe.length }}）</h4>
              <ul class="rpd-list">
                <li v-for="it in result.safe" :key="'s-' + it.path" class="rpd-item">
                  <div class="rpd-path">{{ it.path }}</div>
                  <div class="rpd-reason">{{ it.reason }}</div>
                  <div class="rpd-meta">本轮写入 {{ it.writes }} 次</div>
                </li>
              </ul>
            </section>

            <section v-if="result.unsafe.length" class="rpd-sec is-unsafe">
              <h4>不能安全撤销（{{ result.unsafe.length }}）</h4>
              <ul class="rpd-list">
                <li v-for="it in result.unsafe" :key="'u-' + it.path" class="rpd-item">
                  <div class="rpd-path">{{ it.path }}</div>
                  <div class="rpd-reason">{{ it.reason }}</div>
                  <div class="rpd-meta">
                    本轮写入 {{ it.writes }} 次
                    <template v-if="it.laterVersions && it.laterVersions > 0"> · 之后又改 {{ it.laterVersions }} 版</template>
                  </div>
                </li>
              </ul>
            </section>

            <section v-if="result.ignored.length" class="rpd-sec is-ignored">
              <h4>已忽略（{{ result.ignored.length }}）</h4>
              <p class="rpd-note">新建的 {{ result.ignored.length }} 个文件不会随回滚删除，需要手动删除</p>
              <ul class="rpd-list">
                <li v-for="it in result.ignored" :key="'i-' + it.path" class="rpd-item">
                  <div class="rpd-path">{{ it.path }}</div>
                  <div class="rpd-reason">{{ it.reason }}</div>
                  <div class="rpd-meta">本轮写入 {{ it.writes }} 次</div>
                </li>
              </ul>
            </section>

            <div v-if="result.hasUnsafe" class="rpd-warn" role="status">
              未写入任何文件：存在不能安全撤销的文件，整批不执行。可以到右栏历史版本里逐个确认后再恢复。
            </div>
            <div v-else-if="!result.canConfirm" class="rpd-warn" role="status">没有可安全撤销的文件，未写入任何文件。</div>
          </template>
          <div v-else class="rpd-state" role="status">预检结果不可用，未写入任何文件。</div>
        </div>

        <div class="rpd-foot">
          <button type="button" class="rpd-cancel" @click="onCancel">{{ result?.hasUnsafe ? '关闭' : '取消' }}</button>
          <button
            type="button"
            class="rpd-confirm"
            :disabled="confirmDisabled"
            :title="confirmTitle"
            @click="onConfirm"
          >
            {{ confirmText }}
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
/**
 * 回滚预检弹窗（三张板并行 Q4 ★ 案 1 / 契约 §1.6，2026-12-17）。
 *
 * 只展示 TurnBlock 用只读 listWorkspaceFileVersions 算出的三组结果：
 * 可安全撤销 / 不能安全撤销 / 已忽略（本轮新建，不随回滚删除）。
 * 只要「不能安全撤销」非空，确认按钮禁用、弹窗明示「未写入任何文件」；
 * 关闭 / 取消 / Esc 只发 cancel 事件，调用方不得发任何写请求。
 */
import { computed, onBeforeUnmount, watch } from 'vue';
import type { RollbackPrecheckResult } from './rollbackPrecheck';
import IconSpan from './IconSpan.vue';

const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    result?: RollbackPrecheckResult | null;
    loading?: boolean;
  }>(),
  { result: null, loading: false }
);

const emit = defineEmits<{
  'update:modelValue': [value: boolean];
  confirm: [];
  cancel: [];
}>();

const confirmDisabled = computed(() => props.loading || !props.result || !props.result.canConfirm);
const confirmText = computed(() => {
  if (props.loading) {
    return '检查中…';
  }
  return `回滚 ${props.result?.safe.length ?? 0} 个文件`;
});
const confirmTitle = computed(() => {
  if (props.loading) {
    return '正在做只读预检，还没有写入任何文件';
  }
  if (props.result?.hasUnsafe) {
    return '存在不能安全撤销的文件，整批不写入';
  }
  if (!props.result?.canConfirm) {
    return '没有可安全撤销的文件';
  }
  return '只回滚可安全撤销的文件；本轮新建文件不会删除';
});

function onConfirm(): void {
  if (confirmDisabled.value) {
    return;
  }
  emit('confirm');
  emit('update:modelValue', false);
}

function onCancel(): void {
  emit('cancel');
  emit('update:modelValue', false);
}

function onKey(e: KeyboardEvent): void {
  if (e.key === 'Escape' && props.modelValue) {
    onCancel();
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      window.addEventListener('keydown', onKey);
    } else {
      window.removeEventListener('keydown', onKey);
    }
  },
  { immediate: true }
);

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey);
});
</script>

<style lang="scss" scoped>
.rpd-scrim {
  position: fixed;
  inset: 0;
  z-index: 3200;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: var(--el-overlay-color-lighter);
}
.rpd-modal {
  display: flex;
  flex-direction: column;
  width: min(560px, 100%);
  max-height: min(86vh, 640px);
  min-width: 0;
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  box-shadow: var(--el-box-shadow-light);
  overflow: hidden;
}
.rpd-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
  padding: 12px 14px 8px;
}
.rpd-title {
  flex: 1;
  min-width: 0;
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.rpd-x {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color-light);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
.rpd-body {
  flex: 1;
  min-height: 0;
  padding: 0 14px 6px;
  overflow-y: auto;
  overflow-x: hidden;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.rpd-state {
  padding: 18px 0;
  color: var(--dcs-text-secondary);
  text-align: center;
}
.rpd-lead {
  margin: 0 0 4px;
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-secondary);
}
.rpd-sec {
  margin-top: 10px;

  h4 {
    margin: 0 0 4px;
    font-size: var(--dcs-font-lg);
    font-weight: 600;
    color: var(--dcs-text-primary);
  }
  &.is-unsafe h4 {
    color: var(--dcs-color-danger);
  }
  &.is-ignored h4 {
    color: var(--dcs-text-secondary);
  }
}
.rpd-note {
  margin: 0 0 4px;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.rpd-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.rpd-item {
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-fill-lighter);
}
.rpd-path {
  font-weight: 600;
  color: var(--dcs-text-regular);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.rpd-reason {
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-regular);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.rpd-meta {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.rpd-warn {
  margin-top: 10px;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger-light-5);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-color-danger-light-9);
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-sm);
}
.rpd-foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  flex: none;
  flex-wrap: wrap;
  padding: 10px 14px 12px;
  border-top: 1px solid var(--dcs-border-color-lighter);
}
.rpd-cancel,
.rpd-confirm {
  padding: 5px 12px;
  border-radius: var(--dcs-radius-sm);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
  &:disabled {
    cursor: not-allowed;
    opacity: 0.55;
  }
}
.rpd-cancel {
  border: 1px solid var(--dcs-border-color);
  background: transparent;
  color: var(--dcs-text-regular);

  &:hover {
    background: var(--el-fill-color-light);
  }
}
.rpd-confirm {
  border: 1px solid var(--el-color-primary-light-5);
  background: var(--el-color-primary-light-9);
  color: var(--dcs-color-primary);

  &:hover:not(:disabled) {
    border-color: var(--dcs-color-primary);
  }
  &:disabled {
    border-color: var(--dcs-border-color-lighter);
    background: var(--el-fill-color-light);
    color: var(--dcs-text-secondary);
  }
}
@media (max-width: 480px) {
  .rpd-scrim {
    padding: 10px;
  }
  .rpd-modal {
    max-height: 90vh;
  }
  .rpd-foot {
    justify-content: stretch;
  }
  .rpd-cancel,
  .rpd-confirm {
    flex: 1 1 auto;
  }
}
</style>
