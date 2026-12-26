<template>
  <Teleport to="body">
    <div class="dcs-gate" role="presentation" @click.self="emit('cancel')">
      <div
        ref="dialogEl"
        class="gcard"
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="gate-title"
        aria-describedby="gate-desc"
        tabindex="-1"
        @keydown="onDialogKeydown"
      >
        <span class="g-kicker">首次发送前 · 只需确认一次</span>
        <h2 id="gate-title" class="g-title">这条消息会发给主助手</h2>
        <p id="gate-desc" class="g-desc">发送后才会开始运行。按 Esc 会保留输入框里的草稿，不会丢。</p>
        <blockquote v-if="message" class="g-msg">{{ message }}</blockquote>
        <div class="g-actions">
          <button ref="cancelBtn" type="button" class="g-btn g-cancel" @click="emit('cancel')">取消</button>
          <button ref="okBtn" type="button" class="g-btn g-ok" @click="emit('ok')">继续发送</button>
        </div>
        <p class="g-foot">回车确认 · Esc 关闭并保留草稿</p>
      </div>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
/**
 * 首次发送前的确认门卡（2026-12-25 设计板 Q7 方案一：真模态门卡）。
 *
 * - 全屏遮罩：teleport 到 body，盖住整页（不再只盖聊天区）；
 * - 焦点锁在卡内：Tab / Shift+Tab 在弹窗内循环，初始焦点落在「继续发送」；
 * - Esc / 点遮罩 = 取消，原输入框草稿保留（宿主只清 gatePendQ，不动 Composer 草稿）；
 * - 回车 = 确认（按钮上按 Enter 走原生 click，不重复触发）；
 * - 关闭后焦点还给打开前那个元素（一般是输入框）。
 */
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue';

defineProps<{ message?: string }>();
const emit = defineEmits<{ ok: []; cancel: [] }>();

const dialogEl = ref<HTMLElement | null>(null);
const okBtn = ref<HTMLButtonElement | null>(null);
const cancelBtn = ref<HTMLButtonElement | null>(null);
let previouslyFocused: HTMLElement | null = null;

const FOCUSABLE =
  'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

function focusables(): HTMLElement[] {
  const root = dialogEl.value;
  if (!root) return [];
  return Array.from(root.querySelectorAll<HTMLElement>(FOCUSABLE));
}

function onDialogKeydown(e: KeyboardEvent): void {
  if (e.key === 'Escape') {
    e.preventDefault();
    e.stopPropagation();
    emit('cancel');
    return;
  }
  if (e.key === 'Tab') {
    const items = focusables();
    if (!items.length) {
      e.preventDefault();
      dialogEl.value?.focus?.();
      return;
    }
    const first = items[0];
    const last = items[items.length - 1];
    const active = document.activeElement as HTMLElement | null;
    if (e.shiftKey) {
      if (active === first || active === dialogEl.value || !dialogEl.value?.contains(active)) {
        e.preventDefault();
        last.focus();
      }
    } else if (active === last) {
      e.preventDefault();
      first.focus();
    }
    return;
  }
  if (e.key === 'Enter') {
    const t = e.target as HTMLElement | null;
    if (t && typeof t.closest === 'function' && t.closest('button')) return;
    e.preventDefault();
    emit('ok');
  }
}

onMounted(() => {
  previouslyFocused = document.activeElement as HTMLElement | null;
  void nextTick(() => okBtn.value?.focus());
});

onBeforeUnmount(() => {
  const target = previouslyFocused;
  previouslyFocused = null;
  if (target && target.isConnected) target.focus?.();
});
</script>

<style lang="scss" scoped>
.dcs-gate {
  position: fixed;
  inset: 0;
  z-index: 4000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: var(--el-overlay-color-lighter);
  backdrop-filter: blur(2px);
}
.gcard {
  display: flex;
  flex-direction: column;
  width: min(480px, calc(100vw - 32px));
  max-height: calc(100vh - 40px);
  overflow-y: auto;
  padding: 22px 24px 16px;
  border: 1px solid var(--app-border);
  border-radius: 12px;
  background: var(--app-surface);
  color: var(--app-text);
  box-shadow: 0 18px 48px rgb(0 0 0 / 24%);
  animation: dcs-gate-pop 0.18s ease both;

  &:focus {
    outline: none;
  }
}
.g-kicker {
  color: var(--app-faint);
  font-size: 12px;
  line-height: 17px;
}
.g-title {
  margin: 6px 0 0;
  color: var(--app-text);
  font-size: 20px;
  font-weight: 600;
  line-height: 28px;
  letter-spacing: -0.01em;
}
.g-desc {
  margin: 8px 0 0;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 20px;
}
.g-msg {
  margin: 14px 0 0;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: 8px;
  background: var(--app-ground);
  color: var(--app-text);
  font-size: 13px;
  line-height: 20px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.g-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 18px;
}
.g-btn {
  height: 34px;
  padding: 0 16px;
  border-radius: 999px;
  font-family: inherit;
  font-size: 13px;
  font-weight: 600;
  line-height: 1;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--app-text);
    outline-offset: 2px;
  }
}
.g-cancel {
  border: 1px solid var(--app-border);
  background: var(--app-surface);
  color: var(--app-text);

  &:hover {
    background: var(--app-raised);
  }
}
.g-ok {
  border: 1px solid var(--app-text);
  background: var(--app-text);
  color: var(--app-surface);

  &:hover {
    opacity: 0.9;
  }
}
.g-foot {
  margin: 12px 0 0;
  color: var(--app-faint);
  font-size: 12px;
  line-height: 17px;
  text-align: right;
}
@keyframes dcs-gate-pop {
  from {
    opacity: 0;
    transform: scale(0.97) translateY(6px);
  }
}
@media (prefers-reduced-motion: reduce) {
  .gcard {
    animation: none;
  }
}
@media (max-width: 640px) {
  .gcard {
    padding: 18px 16px 14px;
  }
  .g-btn {
    height: 44px;
  }
}
</style>
