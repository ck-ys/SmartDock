<template>
  <CardShell
    :class="{ 'pcard-clickable': clickable }"
    :role="clickable ? 'button' : undefined"
    :tabindex="clickable ? 0 : undefined"
    :aria-label="clickable ? '查看计划详情' : undefined"
    @click="onCardClick"
    @keydown.enter.prevent="onCardClick"
    @keydown.space.prevent="onCardClick"
  >
    <div v-if="full" class="pcard pcard-full">
      <div class="phead">
        <div class="pt card-title">{{ plan.title ?? `这个任务我打算分 ${plan.steps.length} 步做` }}</div>
        <span v-if="badge" class="pbadge card-badge" :class="statusKey">{{ badge }}</span>
      </div>
      <ol class="pfull-steps">
        <li v-for="(s, i) in plan.steps" :key="i" class="pstep-full" :class="s.state">
          <span class="pstep-idx">{{ i + 1 }}</span>
          <span class="pstep-label">{{ s.label }}</span>
          <span class="pstep-state">{{ stepStateLabel(s.state) }}</span>
        </li>
      </ol>
      <div v-if="plan.steps.length === 0" class="pfull-empty">暂无步骤</div>
      <div class="pfoot" :class="statusKey">
        <span>{{ footerText }}</span>
      </div>
    </div>
    <div v-else class="pcard">
      <div class="phead">
        <div class="pt card-title">{{ plan.title ?? `这个任务我打算分 ${plan.steps.length} 步做` }}</div>
        <span v-if="badge" class="pbadge card-badge" :class="statusKey">{{ badge }}</span>
      </div>
      <div class="pst">
        <template v-for="(s, i) in plan.steps" :key="i">
          <span v-if="i > 0" class="parw"><IconSpan name="arrow-right" :size="12" /></span>
          <!-- eslint-disable-next-line vue/no-v-html —— 源串保持 ✏️（原型口径），渲染层按 EMO2IC 换 Lucide -->
          <span class="pstep" :class="s.state" v-html="emoToSvgHtml(stepText(s, i))"></span>
        </template>
      </div>
      <div class="pfoot" :class="statusKey">
        <IconSpan v-if="statusKey === 'pending'" name="arrow-down" :size="12" />
        <span>{{ footerText }}</span>
      </div>
    </div>
  </CardShell>
</template>

<script setup lang="ts">
/**
 * 计划卡（只读收据，2026-11-02 拍板 Q4-A）：
 * 决策入口在消息流里的计划表单卡（PlanFormCard），这里不再放按钮，只保留标题、步骤和状态说明。
 * 历史卡仍能看到「已确认 / 已取消 / 已调整 / 已失效」，但不再提供第二个操作入口。
 */
import IconSpan from './IconSpan.vue';
import CardShell from './CardShell.vue';
import { emoToSvgHtml } from './icons';
import { requestPlanDetailOpen } from './planDirectory';

const props = defineProps<{
  plan: {
    planId?: string;
    title?: string;
    steps: Array<{ label: string; state: 'pending' | 'run' | 'done' | 'edit' }>;
    status?: 'pending' | 'confirmed' | 'cancelled' | 'adjusted' | 'expired';
  };
  /** Q10-11：右栏计划完整详情模式（完整列出全部步骤与中文状态，不重复作为「点击打开详情」入口） */
  full?: boolean;
}>();

/** 完整详情模式下的步骤状态文字（不只靠颜色区分） */
function stepStateLabel(state: string): string {
  return (
    {
      pending: '待执行',
      run: '进行中',
      done: '已完成',
      edit: '修改中'
    } as Record<string, string>
  )[state] ?? '待执行';
}

/** DSFlash D-16：只有紧凑态且带 planId 的正式计划才挂按钮语义（无 planId 的旧卡点击是死按钮） */
const clickable = computed(() => !props.full && !!String(props.plan?.planId || '').trim());

/** 消息流只读卡点击 → 通知 Workspace 打开右栏计划详情页签（仅带 planId 的正式计划） */
function onCardClick(): void {
  if (!clickable.value) return;
  requestPlanDetailOpen(String(props.plan?.planId || ''));
}

const QN = '①②③④⑤⑥⑦⑧';
// 编辑态前缀 ✏️=U+270F（EMO2IC→pencil；此前 ✎ U+270E 无映射，Q2 口径统一原型）
const stepText = (s: { label: string; state: string }, i: number) => (s.state === 'edit' ? `✏️ ${s.label}` : `${QN[i] ?? i + 1} ${s.label}`);

const statusKey = computed(() => props.plan.status ?? 'pending');
const badge = computed(() => {
  return (
    {
      pending: '待确认',
      confirmed: '已确认',
      cancelled: '已取消',
      adjusted: '已修改',
      expired: '已失效'
    } as Record<string, string>
  )[statusKey.value] ?? '';
});
const footerText = computed(() => {
  return (
    {
      pending: '还没开始执行——本轮收尾后可直接在这张卡上选',
      confirmed: '已按这个计划开始执行',
      cancelled: '这张卡已取消，其他计划不受影响',
      adjusted: '修改意见已发出去，助手会按新意见重做计划',
      expired: '后面又出了新计划，这张卡已失效'
    } as Record<string, string>
  )[statusKey.value] ?? '';
});
</script>

<style lang="scss" scoped>
.pcard {
  /* Q6：外壳交给 CardShell（白底/1px/12px），卡内只留自己的留白 */
  padding: 12px;
}
.phead {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}
.pt {
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.pbadge {
  &.pending {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
  &.confirmed {
    color: var(--dcs-color-success);
    border-color: var(--dcs-color-success-light-5, #b3e19d);
  }
  &.cancelled,
  &.expired {
    color: var(--dcs-text-placeholder);
  }
  &.adjusted {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.pst {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.pstep {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1.5px solid var(--dcs-border-color);
  border-radius: 15px;
  padding: 4px 11px;
  font-size: 12px;
  color: var(--dcs-text-regular);
  background: var(--el-bg-color);
  transition: 0.2s;

  &.edit {
    border-style: dashed;
    border-color: var(--dcs-color-warning);
  }
  &.run {
    border-color: var(--el-color-primary);
    color: var(--el-color-primary);
    box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.18);
    /* 原型 L737-738：运行步骤呼吸脉冲 */
    animation: dcs-ppp 1s ease infinite;
  }
  &.done {
    border-color: var(--dcs-color-success);
    color: var(--dcs-color-success);
    background: var(--dcs-color-success-light-9, #f0f9eb);
  }
}
.parw {
  color: var(--dcs-text-placeholder);
}
.pfoot {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--dcs-border-color-light);
  font-size: 12px;
  line-height: 1.4;
  color: var(--dcs-text-secondary);

  &.confirmed {
    color: var(--dcs-color-success);
  }
  &.cancelled,
  &.expired {
    color: var(--dcs-text-placeholder);
  }
  &.adjusted {
    color: var(--el-color-primary);
  }
}
.pcard-clickable {
  cursor: pointer;
}
.pcard-clickable:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
  border-radius: var(--dcs-radius-lg);
}
.pfull-steps {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.pstep-full {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
}
.pstep-full.done {
  border-color: var(--dcs-color-success);
  color: var(--dcs-color-success);
}
.pstep-full.run {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
}
.pstep-full.edit {
  border-style: dashed;
  border-color: var(--dcs-color-warning);
}
.pstep-idx {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 999px;
  background: var(--dcs-bg-fill-light);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.pstep-label {
  flex: 1 1 auto;
  min-width: 0;
  overflow-wrap: anywhere;
}
.pstep-state {
  flex: none;
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-secondary);
}
.pfull-empty {
  padding: 8px 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
@keyframes dcs-ppp {
  50% {
    box-shadow: 0 0 0 6px rgba(64, 158, 255, 0.08);
  }
}
</style>
