<template>
  <section class="tr-card" aria-label="成员运行">
    <ul class="tr-rows">
      <li v-for="(row, idx) in rows" :key="row.member.runId || `idx-${idx}`" class="tr-li">
        <button
          type="button"
          class="tr-row"
          :class="'st-' + row.status"
          :data-run-id="row.member.runId"
          :disabled="!row.member.runId"
          :aria-label="row.member.runId ? `查看成员「${row.member.name}」的运行过程` : `成员「${row.member.name}」未启动，无运行过程`"
          @click="openRow(row)"
        >
          <ExpertAvatar :name="row.member.name || '成员'" :color="row.member.color ?? null" :icon="row.member.icon ?? null" :size="24" />
          <span class="tr-row-main">
            <span class="tr-task" :title="row.member.task">{{ row.member.task || '（未填写任务）' }}</span>
            <span class="tr-sub" :title="`${row.member.name} · 按自己的专家配置执行`">{{ row.member.name }} · 按自己的专家配置执行</span>
          </span>
          <span class="tr-right">
            <span v-if="row.elapsed" class="tr-elapsed">{{ row.elapsed }}</span>
            <span class="tr-status">
              <span class="tr-lamp" :class="'is-' + row.status" aria-hidden="true"></span>{{ row.statusText }}
            </span>
            <IconSpan name="chevron-right" :size="13" class="tr-chev" />
          </span>
        </button>
      </li>
    </ul>

    <div v-if="gap.kind !== 'none'" class="tr-gap" :class="'is-' + gap.kind" role="status">
      <p class="tr-gap-title">{{ gap.title }}</p>
      <ul v-if="gap.items.length" class="tr-gap-list">
        <li v-for="(it, i) in gap.items" :key="i">{{ it }}</li>
      </ul>
      <p v-if="gap.note" class="tr-gap-note">{{ gap.note }}</p>
    </div>

    <div v-if="queueHint || canStop" class="tr-foot">
      <span v-if="queueHint" class="tr-queue" role="status">
        <IconSpan name="info" :size="13" />
        <span>{{ queueHint }}</span>
      </span>
      <button v-if="canStop" type="button" class="tr-stop" :disabled="stopping" @click="onStop">
        <IconSpan name="square" :size="12" />
        {{ stopping ? '停止中…' : '停止' }}
      </button>
    </div>

    <TeamUsageCard v-if="showUsage" :run="run" :lead-name="leadName" />
  </section>
</template>

<script setup lang="ts">
/**
 * 专家团成员运行卡（第三期 W4）：
 * - 成员行按 run.members 顺序：成员色块 + 任务 + 「<成员名> · 按自己的专家配置执行」+ 耗时（N 秒）+ 状态灯/文案；
 *   状态优先取 subagentStore 中实时 run（目录/事件轮询回填），否则用 team run 快照；点整行 emit open-subagent；
 * - 排队说明：仅成员数 > 3 且存在 waiting 成员时显示（纯函数 queueHintText）；
 * - 缺口横幅：partial = 已汇总 X 位（Y 位未完成）+ 逐条点名；failed = 本次没有可用结果 + 原因 + 不编造说明；
 * - 停止按钮：pending_confirm / running 时显示「停止」→ stopExpertTeamRun 级联取消 → 立即刷新；
 * - 终态（completed/partial/failed/cancelled）下方挂 TeamUsageCard。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import IconSpan from './IconSpan.vue';
import ExpertAvatar from './ExpertAvatar.vue';
import TeamUsageCard from './TeamUsageCard.vue';
import type { ExpertTeamRunMemberVo, ExpertTeamRunVo } from '@/api/smartdock/assistant/expertTeam';
import { expertTeamErrorMessage, memberStatusText, stopExpertTeamRun } from '@/api/smartdock/assistant/expertTeam';
import { runElapsedMs, subagentStore } from './subagent/subagentStore';
import { formatTeamElapsed, queueHintText, teamGapView } from './teamView';
import { refreshTeamRuns, upsertTeamRun } from './useTeamPolling';

const props = withDefaults(
  defineProps<{
    run: ExpertTeamRunVo;
    leadName?: string | null;
  }>(),
  { leadName: '' }
);

const emit = defineEmits<{
  'open-subagent': [runId: string];
}>();

const now = ref(Date.now());
const stopping = ref(false);

interface MemberRow {
  member: ExpertTeamRunMemberVo;
  status: string;
  statusText: string;
  elapsed: string;
}

function elapsedOf(
  m: ExpertTeamRunMemberVo,
  live: ReturnType<typeof subagentStore.findRun>,
  nowMs: number
): number | null {
  if (live) {
    const liveMs = runElapsedMs(live, nowMs);
    if (liveMs > 0) return liveMs;
  }
  if (typeof m.elapsedMs === 'number' && Number.isFinite(m.elapsedMs) && m.elapsedMs > 0) return m.elapsedMs;
  return null;
}

const rows = computed<MemberRow[]>(() => {
  const nowMs = now.value;
  return (props.run.members ?? []).map((m) => {
    const live = subagentStore.findRun(m.runId);
    const status = String(live?.status ?? m.status ?? '');
    const ms = elapsedOf(m, live, nowMs);
    return {
      member: m,
      status,
      statusText: memberStatusText(status),
      elapsed: ms !== null && ms > 0 ? formatTeamElapsed(ms) : ''
    };
  });
});

const hasActive = computed(() => rows.value.some((r) => r.status === 'running'));
let ticker: ReturnType<typeof setInterval> | null = null;
watch(
  hasActive,
  (active) => {
    if (active) {
      if (!ticker) {
        now.value = Date.now();
        ticker = setInterval(() => {
          now.value = Date.now();
        }, 1000);
      }
    } else if (ticker) {
      clearInterval(ticker);
      ticker = null;
    }
  },
  { immediate: true }
);
onBeforeUnmount(() => {
  if (ticker) {
    clearInterval(ticker);
    ticker = null;
  }
});

const gap = computed(() => teamGapView(props.run));

const queueHint = computed(() => {
  if (props.run.status !== 'pending_confirm' && props.run.status !== 'running') return '';
  return queueHintText(props.run);
});

const canStop = computed(
  () => (props.run.status === 'pending_confirm' || props.run.status === 'running') && props.run.canStop !== false
);

const showUsage = computed(() => ['completed', 'partial', 'failed', 'cancelled'].includes(props.run.status));

function openRow(row: MemberRow): void {
  if (row.member.runId) {
    emit('open-subagent', row.member.runId);
  }
}

async function onStop(): Promise<void> {
  if (stopping.value || !props.run.id) return;
  stopping.value = true;
  try {
    const updated = await stopExpertTeamRun(props.run.id);
    upsertTeamRun(updated ?? { ...props.run, status: 'cancelled' });
    refreshTeamRuns();
  } catch (e) {
    ElMessage.error(expertTeamErrorMessage(e, '停止失败，请稍后再试'));
  } finally {
    stopping.value = false;
  }
}
</script>

<style lang="scss" scoped>
.tr-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  color: var(--color-foreground, var(--dcs-text-primary));
}

.tr-rows {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card, var(--dcs-bg-card));
  overflow: hidden;
}

.tr-li + .tr-li {
  border-top: 1px solid var(--dcs-border-color-light);
}

.tr-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  min-height: 44px;
  padding: 7px 10px;
  border: 0;
  background: transparent;
  color: inherit;
  font-family: inherit;
  text-align: left;
  cursor: pointer;

  &:hover,
  &:focus-visible {
    background: var(--dcs-bg-fill-light);
    outline: none;
  }
  &:focus-visible {
    box-shadow: inset 0 0 0 2px var(--el-color-primary);
  }
  &:disabled {
    cursor: default;

    &:hover {
      background: transparent;
    }
  }
}

.tr-row-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

.tr-task {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--color-foreground, var(--dcs-text-primary));
  font-size: var(--dcs-font-base);
  font-weight: 600;
  line-height: 20px;
}

.tr-sub {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 18px;
}

.tr-right {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 55%;
}

.tr-elapsed {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.tr-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  white-space: nowrap;
}

.tr-lamp {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
  flex: none;
}

.tr-lamp.is-running {
  background: var(--el-color-primary);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--el-color-primary) 22%, transparent);
}

.tr-lamp.is-completed {
  background: var(--el-color-success);
}

.tr-lamp.is-failed {
  background: var(--el-color-danger);
}

.tr-lamp.is-waiting,
.tr-lamp.is-blocked {
  background: var(--el-color-warning);
}

.tr-chev {
  color: var(--dcs-text-placeholder);
}

.tr-gap {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-primary);
}

.tr-gap.is-partial {
  border-color: color-mix(in srgb, var(--el-color-warning) 45%, var(--dcs-border-color-light));
}

.tr-gap.is-failed {
  border-color: color-mix(in srgb, var(--el-color-danger) 40%, var(--dcs-border-color-light));
}

.tr-gap-title {
  margin: 0;
  font-size: var(--dcs-font-base);
  font-weight: 600;
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tr-gap-list {
  margin: 0;
  padding-left: 18px;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-sm);
  line-height: 20px;

  li {
    overflow-wrap: anywhere;
  }
}

.tr-gap-note {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tr-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  padding: 6px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--dcs-bg-card));
}

.tr-queue {
  display: inline-flex;
  align-items: flex-start;
  gap: 4px;
  flex: 1 1 200px;
  min-width: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tr-stop {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--dcs-bg-card));
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  cursor: pointer;

  &:hover:not(:disabled) {
    border-color: var(--color-border-hover, var(--dcs-border-color));
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}

@media (max-width: 640px) {
  .tr-right {
    max-width: 50%;
  }
  .tr-stop {
    min-height: 44px;
  }
  .tr-row {
    padding: 8px;
  }
}
</style>
