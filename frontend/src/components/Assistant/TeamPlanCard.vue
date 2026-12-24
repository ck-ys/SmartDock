<template>
  <section class="tp-card" aria-label="派工计划">
    <header class="tp-hd">
      <h4 class="tp-title">主理人 {{ leadLabel }} · 派工计划</h4>
      <span class="tp-lamp" :class="'is-' + localStatus" role="status">
        <span class="tp-dot" aria-hidden="true"></span>{{ statusText }}
      </span>
    </header>

    <template v-if="localStatus === 'pending_confirm'">
      <ul class="tp-rows">
        <li v-for="(m, i) in members" :key="`${m.expertId || 'm'}-${i}`" class="tp-row">
          <ExpertAvatar :name="m.name || '成员'" :color="m.color ?? null" :icon="m.icon ?? null" :size="24" />
          <span class="tp-row-line">
            <span class="tp-row-name" :title="m.name">{{ m.name || '成员' }}</span>
            <span class="tp-row-task" :title="m.task">{{ m.task }}</span>
          </span>
          <span class="tp-ver">{{ versionText(m.version) }}</span>
        </li>
      </ul>

      <p class="tp-note">确认前不会启动任何成员</p>
      <p class="tp-note">多位成员会叠加消耗</p>

      <p class="tp-fee">按每位成员实际用量归集，扣发起人个人额度，再消耗租户总额度</p>

      <p v-if="adjustHint" class="tp-adjust-hint" role="status">已请你修改计划，发送后主理人会重新出一版</p>

      <div class="tp-acts">
        <button type="button" class="tp-btn" :disabled="!!busy" @click="onCancel">
          {{ busy === 'cancel' ? '取消中…' : '取消' }}
        </button>
        <button type="button" class="tp-btn" :disabled="!!busy || adjustHint" @click="onAdjust">改计划</button>
        <button type="button" class="tp-btn primary" :disabled="!!busy || adjustHint" @click="onConfirm">
          <IconSpan name="play-circle" :size="14" />
          {{ busy === 'confirm' ? '确认中…' : '按计划开始' }}
        </button>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
/**
 * 专家团派工计划卡（第三期 W4；照 PlanFormCard 同规格外壳：白底细线卡 + 状态灯）。
 *
 * - 状态灯：等待你确认（pending_confirm）/ 已取消（取消成功）；
 * - 行：成员色块 + 名字 + 任务 + 右侧「v<version> · 已锁定」（version 缺失只写「已锁定」）；
 * - 两行说明「确认前不会启动任何成员」「多位成员会叠加消耗」+ 计费口径行；
 * - 按钮：取消（cancelExpertTeamRun）/ 改计划（不发任何请求：只 emit adjust，宿主聚焦输入框并预填）/
 *   按计划开始（confirmExpertTeamRun）；请求中禁用防连点，失败 ElMessage 后端原话（幂等由后端保证）；
 * - 确认/取消成功后状态推进（running / cancelled；cancelled 折叠为单行，不再显示成员行）。
 */
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import IconSpan from './IconSpan.vue';
import ExpertAvatar from './ExpertAvatar.vue';
import {
  cancelExpertTeamRun,
  confirmExpertTeamRun,
  expertTeamErrorMessage,
  teamRunStatusText,
  type ExpertTeamRunPlanStepVo,
  type ExpertTeamRunStatus,
  type ExpertTeamRunVo
} from '@/api/smartdock/assistant/expertTeam';

const props = withDefaults(
  defineProps<{
    teamRunId: string;
    teamId?: string;
    teamName?: string;
    leadName?: string | null;
    members: ExpertTeamRunPlanStepVo[];
    status?: ExpertTeamRunStatus;
    adjustRequested?: boolean;
  }>(),
  { teamId: '', teamName: '', leadName: '', status: 'pending_confirm', adjustRequested: false }
);

const emit = defineEmits<{
  /** 确认 / 取消成功：把新状态与返回的 VO 交给宿主（宿主写轮询缓存 + 同步 turn.teamPlan） */
  'plan-status': [status: ExpertTeamRunStatus, run: ExpertTeamRunVo | null];
  /** 「改计划」：不发任何 API，宿主只聚焦输入框并预填「请调整派工计划：」 */
  adjust: [teamRunId: string];
}>();

const localStatus = ref<ExpertTeamRunStatus>(props.status);
const adjustHint = ref(!!props.adjustRequested);
const busy = ref<'' | 'confirm' | 'cancel'>('');

watch(
  () => props.status,
  (v) => {
    if (v) localStatus.value = v;
  }
);
watch(
  () => props.adjustRequested,
  (v) => {
    if (v) adjustHint.value = true;
  }
);

const leadLabel = computed(() => (props.leadName || '').trim() || '—');

const statusText = computed(() => {
  if (localStatus.value === 'pending_confirm') return '等待你确认';
  const raw = localStatus.value as string;
  if (raw === 'expired') return '已失效';
  return teamRunStatusText(raw);
});

function versionText(version: number | null | undefined): string {
  if (version === null || version === undefined) return '已锁定';
  const n = Number(version);
  if (!Number.isFinite(n)) return '已锁定';
  return `v${n} · 已锁定`;
}

async function onConfirm(): Promise<void> {
  if (busy.value || adjustHint.value) return;
  busy.value = 'confirm';
  try {
    // 只有「按计划开始」这一处会调确认接口；渲染 / 改计划都不发请求
    const run = await confirmExpertTeamRun(props.teamRunId);
    localStatus.value = 'running';
    emit('plan-status', 'running', run);
  } catch (e) {
    ElMessage.error(expertTeamErrorMessage(e, '确认失败，请稍后再试'));
  } finally {
    busy.value = '';
  }
}

async function onCancel(): Promise<void> {
  if (busy.value) return;
  busy.value = 'cancel';
  try {
    const run = await cancelExpertTeamRun(props.teamRunId);
    localStatus.value = 'cancelled';
    emit('plan-status', 'cancelled', run);
  } catch (e) {
    ElMessage.error(expertTeamErrorMessage(e, '取消失败，请稍后再试'));
  } finally {
    busy.value = '';
  }
}

function onAdjust(): void {
  // 改计划：不发任何请求，只把「请调整派工计划：」的需求交给宿主去聚焦输入框并预填
  adjustHint.value = true;
  emit('adjust', props.teamRunId);
}
</script>

<style lang="scss" scoped>
.tp-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card, var(--dcs-bg-card));
  color: var(--color-foreground, var(--dcs-text-primary));
}

.tp-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  min-width: 0;
}

.tp-title {
  flex: 1 1 auto;
  min-width: 0;
  margin: 0;
  font-size: var(--dcs-font-base);
  font-weight: 600;
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tp-lamp {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  white-space: nowrap;
}

.tp-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}

.tp-lamp.is-pending_confirm .tp-dot {
  background: var(--dcs-color-warning);
}

.tp-lamp.is-running .tp-dot {
  background: var(--dcs-color-primary);
}

.tp-lamp.is-cancelled .tp-dot {
  background: var(--dcs-text-placeholder);
}

.tp-rows {
  display: flex;
  flex-direction: column;
  gap: 0;
  margin: 0;
  padding: 0;
  list-style: none;
  border-top: 1px solid var(--dcs-border-color-light);
}

.tp-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  padding: 8px 0;
}

.tp-row + .tp-row {
  border-top: 1px solid var(--dcs-border-color-light);
}

.tp-row-line {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 2px 8px;
  flex: 1;
  min-width: 0;
}

.tp-row-name {
  flex: none;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-base);
  font-weight: 600;
  line-height: 20px;
}

.tp-row-task {
  min-width: 0;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tp-ver {
  flex: none;
  margin-left: auto;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 20px;
  white-space: nowrap;
}

.tp-note {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
}

.tp-fee {
  margin: 0;
  padding-top: 8px;
  border-top: 1px solid var(--dcs-border-color-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tp-adjust-hint {
  margin: 0;
  padding: 6px 8px;
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tp-acts {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}

.tp-btn {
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

  &.primary {
    border-color: var(--color-foreground, var(--dcs-text-primary));
    background: var(--color-foreground, var(--dcs-text-primary));
    color: var(--color-background, var(--dcs-bg-card));
  }
}

@media (max-width: 640px) {
  .tp-btn {
    min-height: 44px;
    padding: 0 14px;
  }
  .tp-acts {
    justify-content: stretch;

    .tp-btn {
      flex: 1 1 auto;
    }
  }
}
</style>
