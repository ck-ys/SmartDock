<template>
  <div v-if="visible" class="bcn" role="status" aria-live="polite">
    <IconSpan name="info" :size="14" />
    <span class="bcn-tx" :title="BILLING_CLOSED_HINT">{{ BILLING_CLOSED_TEXT }}</span>
    <button v-if="action.kind === 'link'" type="button" class="bcn-act" @click="goModules">{{ action.text }}</button>
    <span v-else class="bcn-who">{{ action.text }}</span>
  </div>
</template>

<script setup lang="ts">
/**
 * 「计费已关闭」提示条（平台转向 §3.4.5，STEP 3 壳层联动，2026-12-14）。
 *
 * 账户与账单模块关着时，对话照常、用量照记、不扣费；回合/日预算/积分限额不生效，联网搜索日限额仍生效——
 * 这句话必须在首屏、设置页、用量页说清楚，否则用户看到「今日额度 0 / 1000000」只会以为是数字坏了。
 * 显隐按模块目录现判（跟 DefaultPwdNotice 一样：组件自己判，宿主用同一个纯函数扣高度）；
 * 目录里没有 billing 这个键（旧后端）时不说「已关闭」——没有这个模块 ≠ 模块被关掉。
 * 样式只用 Element 令牌，智能体工作台与旧后台两边都跟主题。
 */
import { computed } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useModuleStore } from '@/store/modules/module';
import { checkPermi } from '@/utils/permission';
import { BILLING_CLOSED_HINT, BILLING_CLOSED_TEXT, billingNoticeAction, shouldShowBillingNotice } from './billingNotice';

const router = useRouter();
const moduleStore = useModuleStore();

const visible = computed(() =>
  shouldShowBillingNotice({
    loaded: moduleStore.loaded,
    moduleKeys: moduleStore.modules.map((m) => m.moduleKey),
    billingEnabled: moduleStore.isEnabled('billing')
  })
);
/** 「去开启」落在工作台 /agent/modules；没有工作台权限的人点了只会被送到 /403，只写文字 */
const canEnterWorkspace = computed(() => checkPermi(['agentws:workspace:use']));
const action = computed(() =>
  billingNoticeAction({ canEdit: moduleStore.canEdit, canEnterWorkspace: canEnterWorkspace.value })
);

function goModules() {
  void router.push('/agent/modules');
}
</script>

<style lang="scss" scoped>
.bcn {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 34px;
  padding: 4px 12px;
  box-sizing: border-box;
  border-bottom: 1px solid var(--color-border, var(--el-border-color-lighter));
  background: var(--color-surface, var(--el-fill-color-light));
  color: var(--color-foreground-subtle, var(--el-text-color-regular));
  font-size: 13px;
  line-height: 1.4;
}
.bcn-tx {
  flex: 1;
  min-width: 0;
  /* 手机档放不下时省略，全文在 title 里——这一行放任折行会把下面的会话区顶出视口 */
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.bcn-act {
  flex: none;
  height: 24px;
  padding: 0 10px;
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: var(--el-bg-color);
  color: var(--el-text-color-primary);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    border-color: var(--el-text-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
.bcn-who {
  flex: none;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  white-space: nowrap;
}
@media (max-width: 600px) {
  .bcn-who {
    display: none;
  }
}
</style>
