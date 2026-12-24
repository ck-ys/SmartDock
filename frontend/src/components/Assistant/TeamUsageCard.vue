<template>
  <section class="tu-card" aria-label="本轮用量">
    <div class="tu-hd">
      <span class="tu-hd-title">
        <IconSpan name="clock" :size="13" />
        <b>本轮用量</b>
      </span>
      <span class="tu-hd-sub">· 按实际用量计费 · 计入发起人个人额度，并消耗租户总额度</span>
    </div>
    <ul class="tu-rows">
      <li v-for="row in rows" :key="row.key" class="tu-row" :class="'is-' + row.kind">
        <span class="tu-label" :title="row.label">{{ row.label }}</span>
        <span class="tu-val">{{ row.value }}</span>
      </li>
    </ul>
    <p class="tu-foot">
      成员用量计入发起人今日个人额度，同时消耗租户总额度；各成员独立记账，明细与现有用量页一致；未回传用量时显示「—」。
    </p>
  </section>
</template>

<script setup lang="ts">
/**
 * 专家团用量卡（第三期 W4）：主理人 + 每位成员 + 合计，口径直接复用 summarizeUsage（null 保留 → 「—」）。
 * 头部/脚注照计划 §8.3 原文；只报真实回传的 tokens，不做任何估算展示。
 */
import { computed } from 'vue';
import IconSpan from './IconSpan.vue';
import type { ExpertTeamRunVo } from '@/api/smartdock/assistant/expertTeam';
import { teamUsageRows } from './teamView';

const props = withDefaults(
  defineProps<{
    run: ExpertTeamRunVo;
    leadName?: string | null;
  }>(),
  { leadName: '' }
);

const rows = computed(() => teamUsageRows(props.run, props.leadName));
</script>

<style lang="scss" scoped>
.tu-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card, var(--dcs-bg-card));
  color: var(--color-foreground, var(--dcs-text-primary));
}

.tu-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 2px 8px;
  min-width: 0;
}

.tu-hd-title {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  color: var(--color-foreground, var(--dcs-text-primary));
  font-size: var(--dcs-font-sm);

  b {
    font-weight: 600;
  }
}

.tu-hd-sub {
  min-width: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  overflow-wrap: anywhere;
}

.tu-rows {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.tu-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
  font-size: var(--dcs-font-sm);
  line-height: 20px;
}

.tu-row.is-total {
  margin-top: 2px;
  padding-top: 6px;
  border-top: 1px solid var(--dcs-border-color-light);
  font-weight: 600;
}

.tu-label {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-regular);
}

.tu-row.is-total .tu-label {
  color: var(--dcs-text-primary);
}

.tu-val {
  flex: none;
  color: var(--color-foreground, var(--dcs-text-primary));
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.tu-foot {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  overflow-wrap: anywhere;
}
</style>
