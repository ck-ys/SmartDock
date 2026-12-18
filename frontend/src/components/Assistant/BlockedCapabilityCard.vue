<template>
  <CardShell v-if="block">
    <div class="bcap" :data-state="block.state">
      <div class="bcap-head">
        <span class="bcap-ic" aria-hidden="true"><IconSpan name="info" :size="15" /></span>
        <b class="card-title bcap-title">{{ block.title }}</b>
      </div>
      <p class="bcap-reason">{{ block.reason }}</p>
      <ul class="bcap-outlets">
        <li v-for="(o, i) in block.outlets" :key="i">{{ o }}</li>
      </ul>
      <div class="bcap-foot">
        <button
          type="button"
          class="bcap-need"
          :class="{ 'is-done': submitState === 'done', 'is-error': submitState === 'error' }"
          :disabled="!canSubmit"
          :aria-busy="submitState === 'sending'"
          @click="onNeed"
        >
          {{ buttonText }}
        </button>
      </div>
    </div>
  </CardShell>
</template>

<script setup lang="ts">
/**
 * 对话「被挡说明卡」（沙箱拍板 Q2 案 2 / 契约 §1-C）：
 * 展示后端 report_blocked_capability 工具返回的标题 / 原因 / 三条出路（原样）与
 * 「我需要这个能力」按钮。点按钮只调 POST /assistant/blocked-capability/need 登记一条需求，
 * 不执行任何其他操作；成功显示「已登记」、失败显示「重试」。
 *
 * <p>样式复用 CardShell（白底 / 细边框 / 卡片圆角与字号）与 dcs 令牌；
 * C 状态与字段缺失由调用方（TurnBlock）回退普通工具步骤显示，本组件只收 A/B 卡数据。</p>
 */
import { computed, ref } from 'vue';
import CardShell from './CardShell.vue';
import IconSpan from './IconSpan.vue';
import { canSubmitNeed, needButtonText, nextNeedState, type BlockedCapabilityBlocked, type NeedSubmitState } from './blockedCapability';
import { reportBlockedCapabilityNeed } from '@/api/smartdock/assistant/blockedCapability';

const props = withDefaults(
  defineProps<{
    block?: BlockedCapabilityBlocked | null;
    threadId?: string;
    need?: string;
  }>(),
  { block: null, threadId: '', need: '' }
);

const submitState = ref<NeedSubmitState>('idle');
const canSubmit = computed(() => canSubmitNeed(submitState.value));
const buttonText = computed(() => needButtonText(submitState.value, props.block?.buttonLabel ?? ''));

async function onNeed() {
  if (!canSubmitNeed(submitState.value)) {
    return;
  }
  submitState.value = nextNeedState(submitState.value, 'click');
  try {
    const res = await reportBlockedCapabilityNeed(props.threadId, props.need ?? '');
    if (!res || res.ok !== true) {
      submitState.value = nextNeedState(submitState.value, 'fail');
      return;
    }
    submitState.value = nextNeedState(submitState.value, 'ok');
  } catch {
    submitState.value = nextNeedState(submitState.value, 'fail');
  }
}
</script>

<style lang="scss" scoped>
.bcap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  max-width: 100%;
  padding: 10px 12px;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-regular);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.bcap-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.bcap-ic {
  display: inline-flex;
  flex: none;
  color: var(--dcs-color-warning);
}
.bcap-title {
  min-width: 0;
  overflow-wrap: anywhere;
}
.bcap-reason {
  margin: 0;
  font-size: var(--dcs-font-base);
  color: var(--dcs-text-regular);
}
.bcap-outlets {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 8px 10px;
  list-style: none;
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-fill-lighter);
  font-size: var(--dcs-font-base);
  color: var(--dcs-text-regular);

  li {
    min-width: 0;
    overflow-wrap: anywhere;
  }
}
.bcap-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.bcap-need {
  padding: 4px 10px;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-color-primary-light-9);
  color: var(--dcs-color-primary);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  cursor: pointer;

  &:hover:not(:disabled) {
    border-color: var(--dcs-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
  &:disabled {
    cursor: default;
    opacity: 0.75;
  }
  &.is-done {
    border-color: var(--el-color-success-light-5);
    background: var(--dcs-color-success-light-9);
    color: var(--dcs-color-success);
    opacity: 1;
  }
  &.is-error {
    border-color: var(--el-color-danger-light-5);
    background: var(--dcs-color-danger-light-9);
    color: var(--dcs-color-danger);
    opacity: 1;
  }
}
</style>
