<template>
  <div class="tm-drawer" role="dialog" aria-modal="true" aria-label="成员过程">
    <header class="tm-hd">
      <button type="button" class="tm-back" aria-label="返回" title="返回" @click="emit('close')">
        <IconSpan name="arrow-left" :size="16" />
      </button>
      <ExpertAvatar :name="name" :color="live?.color ?? null" :icon="null" :size="24" />
      <div class="tm-hd-main">
        <span class="tm-name" :title="name">{{ name }}</span>
      </div>
      <span class="tm-lamp" :class="'is-' + status" role="status">
        <span class="tm-dot" aria-hidden="true"></span>{{ statusText }}
      </span>
    </header>

    <div class="tm-body">
      <SubagentChildView :run-id="runId" :loading="detailLoading" :error="detailError" />
    </div>

    <footer class="tm-foot">
      <button type="button" class="tm-return" @click="emit('close')">
        <IconSpan name="arrow-left" :size="14" />
        <span>返回会话看汇总</span>
      </button>
    </footer>
  </div>
</template>

<script setup lang="ts">
/**
 * 390 全屏成员过程抽屉（第三期 W4；<768px 点成员行打开，不渲染桌面并排右栏）。
 *
 * 顶部返回 + 成员名/状态（耗时），中间复用只读 SubagentChildView（任务 / 时间线 / 待办 / 结果），
 * 底部「返回会话看汇总」；全屏覆盖、内部纵滚、不横向滚动。
 */
import { computed } from 'vue';
import IconSpan from './IconSpan.vue';
import ExpertAvatar from './ExpertAvatar.vue';
import SubagentChildView from './subagent/SubagentChildView.vue';
import { memberStatusText } from '@/api/smartdock/assistant/expertTeam';
import { subagentStore } from './subagent/subagentStore';

const props = defineProps<{ runId: string }>();
const emit = defineEmits<{ close: [] }>();

const live = computed(() => subagentStore.findRun(props.runId) ?? null);
const detailError = computed(() => subagentStore.state.detailErrorByRun[props.runId] ?? '');
const detailLoading = computed(() => !live.value && !detailError.value);
const name = computed(() => live.value?.name || '成员');
const status = computed(() => String(live.value?.status || ''));
const statusText = computed(() => (status.value ? memberStatusText(status.value) : '等待中'));
</script>

<style lang="scss" scoped>
.tm-drawer {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 100vw;
  overflow: hidden;
  background: var(--color-background, var(--dcs-bg-card));
  color: var(--color-foreground, var(--dcs-text-primary));
}

.tm-hd {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 8px 10px;
  border-bottom: 1px solid var(--dcs-border-color-light);
  background: var(--color-card, var(--dcs-bg-card));
}

.tm-back {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  padding: 0;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--dcs-bg-card));
  color: var(--dcs-text-primary);
  cursor: pointer;

  &:hover {
    border-color: var(--color-border-hover, var(--dcs-border-color));
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}

.tm-hd-main {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  gap: 1px;
}

.tm-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-base);
  font-weight: 600;
  line-height: 20px;
}

.tm-lamp {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  white-space: nowrap;
}

.tm-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}

.tm-lamp.is-running .tm-dot {
  background: var(--el-color-primary);
}

.tm-lamp.is-completed .tm-dot {
  background: var(--el-color-success);
}

.tm-lamp.is-failed .tm-dot {
  background: var(--el-color-danger);
}

.tm-lamp.is-waiting .tm-dot,
.tm-lamp.is-blocked .tm-dot {
  background: var(--el-color-warning);
}

.tm-body {
  flex: 1 1 auto;
  min-height: 0;
  min-width: 0;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 0 12px 12px;
}

.tm-body :deep(*) {
  max-width: 100%;
}

.tm-foot {
  flex: none;
  padding: 10px 12px calc(10px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--dcs-border-color-light);
  background: var(--color-card, var(--dcs-bg-card));
}

.tm-return {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  width: 100%;
  min-height: 44px;
  padding: 0 12px;
  border: 0;
  border-radius: var(--dcs-radius-md);
  background: var(--color-foreground, var(--dcs-text-primary));
  color: var(--color-background, var(--dcs-bg-card));
  font-family: inherit;
  font-size: var(--dcs-font-base);
  font-weight: 600;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
</style>
