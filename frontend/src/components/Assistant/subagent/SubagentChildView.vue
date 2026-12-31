<template>
  <div class="sc" data-testid="subagent-child-view">
    <div v-if="!runRef" class="sc-state" :role="error ? 'alert' : 'status'" :data-state="loading ? 'loading' : error ? 'error' : 'empty'">
      <template v-if="loading">正在加载子会话…</template>
      <template v-else-if="error">子会话加载失败：{{ error }}</template>
      <template v-else>这条子会话不存在或已失效</template>
    </div>
    <template v-else>
      <header class="sc-hd">
        <span class="sc-av" :class="'tone-' + subagentTone(runRef.color)" aria-hidden="true">{{ initial }}</span>
        <div class="sc-hd-main">
          <div class="sc-hd-title">
            <span class="sc-name">{{ runRef.name || '子智能体' }}</span>
          </div>
        </div>
        <span class="sc-status">
          <span class="sc-status-dot" :class="'is-' + statusDotKind(runRef.status)" aria-hidden="true"></span>
          <span>{{ statusLabel(runRef.status) }}</span>
          <span v-if="elapsedText" class="sc-elapsed">· {{ elapsedText }}</span>
        </span>
      </header>

      <section class="sc-task">
        <div class="sc-sec-cap">任务</div>
        <p class="sc-task-text">{{ runRef.taskText || '（未填写任务）' }}</p>
      </section>

      <div v-if="eventsError && !evts.length" class="sc-ev-err" role="status">事件加载失败，稍后自动重试</div>

      <div v-if="timeline.length" class="sc-timeline">
        <template v-for="it in timeline" :key="it.key">
          <p v-if="it.kind === 'text'" class="sc-text">{{ it.text }}</p>
          <div v-else-if="it.kind === 'tool'" class="sc-tool" :class="'st-' + it.status" :data-tool="it.tool" :data-status="it.status">
            <span class="sc-tool-ic" aria-hidden="true"><IconSpan name="wrench" :size="13" /></span>
            <span class="sc-tool-name" :title="it.tool">{{ toolLabel(it.tool) }}</span>
            <span class="sc-tool-args" :title="it.argsSummary">{{ it.argsSummary }}</span>
            <span class="sc-tool-meta">
              <span v-if="toolDuration(it)" class="sc-tool-dur">{{ toolDuration(it) }}</span>
              <span class="sc-tool-flag">{{ it.status === 'ok' ? '✓' : it.status === 'err' ? '✗ 失败' : '进行中' }}</span>
            </span>
          </div>
          <div v-else-if="it.kind === 'result'" class="sc-result">
            <div class="sc-sec-cap">结果</div>
            <p>{{ it.text }}</p>
          </div>
          <p v-else class="sc-error-line">{{ it.text }}</p>
        </template>
      </div>

      <section v-if="todos.length" class="sc-card sc-todos">
        <header class="sc-card-hd">
          <IconSpan name="clipboard" :size="14" />
          <b>待办</b>
          <span class="sc-badge">{{ todoBadge }}</span>
          <span class="sc-count">{{ doneCount }}/{{ todos.length }}</span>
        </header>
        <ul class="sc-todo-list">
          <li v-for="(t, i) in todos" :key="i" class="sc-todo" :class="'is-' + t.status">
            <span class="sc-todo-mark" aria-hidden="true">{{ t.status === 'completed' ? '✓' : t.status === 'in_progress' ? '→' : '○' }}</span>
            <span class="sc-todo-text">{{ t.content }}</span>
          </li>
        </ul>
      </section>

      <section v-for="f in editedFiles" :key="'file-' + f.path" class="sc-card sc-file">
        <header class="sc-file-hd">
          <span class="sc-file-cap"><IconSpan name="pencil" :size="13" /> 已编辑</span>
          <span class="sc-file-path" :title="f.path">{{ f.path }}</span>
          <span class="sc-file-stat">
            <b class="add">+{{ f.added }}</b>
            <b class="del">−{{ f.removed }}</b>
          </span>
        </header>
        <div v-if="f.diff.length" class="sc-diff">
          <div v-for="(row, idx) in f.diff.slice(0, 12)" :key="idx" class="sc-drow" :class="'is-' + row.type">{{ row.text }}</div>
          <div v-if="f.diff.length > 12" class="sc-diff-more">只显示前 12 行，共 {{ f.diff.length }} 行</div>
        </div>
      </section>

      <div v-if="isActive" class="sc-live">
        <span class="sc-live-dot" aria-hidden="true"></span>
        <span class="sc-live-text">{{ liveText }}</span>
      </div>

      <div v-if="todos.length || editedFiles.length" class="sc-caps">
        <span v-if="todos.length" class="sc-cap">
          <IconSpan name="clipboard" :size="13" /><span>待办 {{ todoBadge }} {{ doneCount }}/{{ todos.length }}</span>
        </span>
        <span v-if="editedFiles.length" class="sc-cap">
          <IconSpan name="file" :size="13" /><span>文件 {{ editedFiles.length }} +{{ totalAdded }} −{{ totalRemoved }}</span>
        </span>
      </div>

      <p class="sc-readonly-note">{{ readonlyNoteLead }}<span class="sc-note-desktop">。</span><span class="sc-note-mobile">{{ READONLY_NOTE_MOBILE }}</span></p>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 完整只读子会话（WP-E，按 ZCode 复刻；不复用可交互 TurnBlock）。
 *
 * 自上而下：任务框 → 事件时间线（文本 / 工具步骤）→ 待办面板 → 已编辑文件卡片（diff ≤12 行）
 * → 运行中提示 → 底部只读胶囊 → 只读说明。
 * 没有输入框、没有停止、没有 HITL/计划/回滚/重发/确认；数据来自 subagentStore 的 run + events。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import IconSpan from '../IconSpan.vue';
import {
  buildChildTimeline,
  formatElapsed,
  isActiveStatus,
  runEditedFiles,
  runElapsedMs,
  runTodos,
  statusDotKind,
  statusLabel,
  subagentStore,
  subagentTone
} from './subagentStore';
import type { EventVo, RunVo, SubagentToolLine } from './subagentTypes';
import { DEFAULT_TOOL_OPTIONS } from '@/views/smartdock/agent/settingsCapability/subagentSettings';

const props = withDefaults(
  defineProps<{
    runId: string;
    run?: RunVo | null;
    events?: EventVo[];
    loading?: boolean;
    error?: string;
  }>(),
  { loading: false, error: '' }
);

const runRef = computed<RunVo | null>(() => {
  if (props.run !== undefined) {
    return props.run;
  }
  return subagentStore.findRun(props.runId) ?? null;
});
const evts = computed<EventVo[]>(() => {
  if (props.events !== undefined) {
    return props.events;
  }
  return subagentStore.eventsOf(props.runId);
});
const eventsError = computed(() => {
  if (props.events !== undefined) {
    return '';
  }
  return subagentStore.state.eventsErrorByRun[props.runId] ?? '';
});

const now = ref(Date.now());
let timer: ReturnType<typeof setInterval> | null = null;

const isActive = computed(() => !!runRef.value && isActiveStatus(runRef.value.status));
const initial = computed(() => (runRef.value?.name || '子').trim().charAt(0) || '子');
const elapsedText = computed(() => {
  if (!runRef.value) {
    return '';
  }
  const ms = runElapsedMs(runRef.value, now.value);
  if (!isActive.value && ms <= 0) {
    return '';
  }
  return formatElapsed(ms);
});
const liveText = computed(() => {
  if (!runRef.value) {
    return '';
  }
  const action = (runRef.value.latestAction || '').trim();
  if (action) {
    return action;
  }
  return runRef.value.status === 'waiting' ? '等待中…' : runRef.value.status === 'blocked' ? '已阻塞，等待恢复' : '正在处理…';
});

const timeline = computed(() => {
  const items = buildChildTimeline(evts.value);
  const norm = (s: string) => s.replace(/\s+/g, ' ').trim();
  return items.filter((it, i) => {
    if (it.kind !== 'result') {
      return true;
    }
    const prev = items[i - 1];
    return !(prev && (prev.kind === 'text' || prev.kind === 'result') && norm(prev.text) === norm(it.text));
  });
});
const todos = computed(() => (runRef.value ? runTodos(runRef.value, evts.value) : []));
const editedFiles = computed(() => (runRef.value ? runEditedFiles(runRef.value, evts.value) : []));
const doneCount = computed(() => todos.value.filter((t) => t.status === 'completed').length);
const todoBadge = computed(() => {
  const status = runRef.value?.status ?? '';
  if (status === 'completed') return '已完成';
  if (status === 'failed') return '失败';
  if (status === 'cancelled') return '已取消';
  if (status === 'lost') return '已丢失';
  return '处理中';
});
const totalAdded = computed(() => editedFiles.value.reduce((n, f) => n + f.added, 0));
const totalRemoved = computed(() => editedFiles.value.reduce((n, f) => n + f.removed, 0));

function toolDuration(it: SubagentToolLine): string {
  if (typeof it.durationMs !== 'number' || !Number.isFinite(it.durationMs) || it.durationMs < 0) {
    return '';
  }
  return `${(it.durationMs / 1000).toFixed(1)}s`;
}

/** Q5：工具名与设置页「可用工具」同一份对照表（DEFAULT_TOOL_OPTIONS），没登记的照旧显示英文原名 */
function toolLabel(name: string): string {
  return DEFAULT_TOOL_OPTIONS.find((t) => t.name === name)?.label || name;
}

/** Q5：只读说明原文整句（`subagentWiring.test.ts` 原文守卫钉住整句）。拆三段渲染：正文 + 句末标点。
 *  手机档（<768px）显示「；手机档不提供子智能体目录。」、藏掉句号，拼回来就是原文；桌面档藏掉手机档半句、以句号收尾（审查回修：原先桌面档以分号结尾）。
 *  见 `.sc-note-mobile` / `.sc-note-desktop` */
const READONLY_NOTE = '只读回看：子智能体自己设置待办、改文件的过程实时可见；没有输入框，不能替它改待办或停止，停止回主对话活跃中胶囊；手机档不提供子智能体目录。';
const READONLY_NOTE_MOBILE = '；手机档不提供子智能体目录。';
const readonlyNoteLead = READONLY_NOTE.slice(0, -READONLY_NOTE_MOBILE.length);

function syncTimer() {
  if (isActive.value) {
    if (!timer) {
      now.value = Date.now();
      timer = setInterval(() => {
        now.value = Date.now();
      }, 1000);
    }
  } else if (timer) {
    clearInterval(timer);
    timer = null;
  }
}

watch(isActive, syncTimer, { immediate: true });
onBeforeUnmount(() => {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
});
</script>

<style lang="scss" scoped>
.sc {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;
  min-height: 0;
  overflow: auto;
  padding: 12px 14px 16px;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 21px;
}
/* Q5：滚动容器里的直接子块不许被压扁——高度不够时应内部滚动，而不是压缩卡片 */
.sc > * {
  flex: none;
}
.sc-state {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 28px 12px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  text-align: center;
}
.sc-hd {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.sc-av {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: var(--dcs-radius-md);
  background: color-mix(in srgb, var(--sg-tone, var(--el-color-primary)) 14%, transparent);
  color: var(--sg-tone, var(--el-color-primary));
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.tone-blue {
  --sg-tone: var(--el-color-primary);
}
.tone-green {
  --sg-tone: var(--el-color-success);
}
.tone-orange {
  --sg-tone: var(--el-color-warning);
}
.tone-purple {
  --sg-tone: color-mix(in srgb, var(--el-color-primary) 55%, var(--el-color-danger));
}
.tone-cyan {
  --sg-tone: color-mix(in srgb, var(--el-color-primary) 50%, var(--el-color-success));
}
.sc-hd-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1 1 auto;
}
.sc-hd-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.sc-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.sc-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.sc-status-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}
.sc-status-dot.is-run {
  background: var(--el-color-primary);
}
.sc-status-dot.is-done {
  background: var(--el-color-success);
}
.sc-status-dot.is-fail {
  background: var(--el-color-danger);
}
.sc-elapsed {
  font-variant-numeric: tabular-nums;
}
.sc-task {
  padding: 10px 12px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--dcs-bg-fill-light);
}
.sc-sec-cap {
  margin-bottom: 2px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  line-height: 18px;
}
.sc-task-text {
  margin: 0;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  font-size: var(--dcs-font-base);
}
.sc-ev-err {
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-xs);
}
.sc-timeline {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.sc-text {
  margin: 0;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.sc-tool {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 2px 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 20px;
}
.sc-tool-ic {
  display: inline-flex;
  flex: none;
  color: var(--dcs-text-placeholder);
}
.sc-tool-name {
  flex: none;
  color: var(--dcs-text-primary);
  font-weight: 500;
}
.sc-tool-args {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sc-tool-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.sc-tool.st-err .sc-tool-flag {
  color: var(--dcs-color-danger);
}
.sc-tool.st-ok .sc-tool-flag {
  color: var(--dcs-color-success);
}
.sc-result {
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-card);
}
.sc-result p {
  margin: 0;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.sc-error-line {
  margin: 0;
  color: var(--dcs-color-danger);
  overflow-wrap: anywhere;
}
.sc-card {
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--dcs-bg-card);
  overflow: hidden;
}
.sc-card-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-bottom: 1px solid var(--dcs-border-color-lighter);
  font-size: var(--dcs-font-base);
}
.sc-badge {
  padding: 0 5px;
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}
.sc-count {
  margin-left: auto;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}
.sc-todo-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding: 8px 10px;
  list-style: none;
}
.sc-todo {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  font-size: var(--dcs-font-base);
  line-height: 20px;
}
.sc-todo-mark {
  flex: none;
  width: 16px;
  color: var(--dcs-text-placeholder);
  text-align: center;
}
.sc-todo-text {
  min-width: 0;
  overflow-wrap: anywhere;
}
.sc-todo.is-completed .sc-todo-mark {
  color: var(--dcs-color-success);
}
.sc-todo.is-completed .sc-todo-text {
  color: var(--dcs-text-secondary);
  text-decoration: line-through;
}
.sc-todo.is-in_progress .sc-todo-mark {
  color: var(--dcs-color-primary);
}
.sc-todo.is-in_progress .sc-todo-text {
  font-weight: 600;
}
.sc-file-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  min-width: 0;
  font-size: var(--dcs-font-base);
}
.sc-file-cap {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  color: var(--dcs-text-primary);
  font-weight: 600;
}
.sc-file-path {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
.sc-file-stat {
  display: inline-flex;
  gap: 6px;
  flex: none;
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}
.sc-file-stat .add {
  color: var(--dcs-color-success);
}
.sc-file-stat .del {
  color: var(--dcs-color-danger);
}
.sc-diff {
  padding: 4px 10px 8px;
  border-top: 1px solid var(--dcs-border-color-lighter);
  font-size: var(--dcs-font-xs);
  line-height: 19px;
}
.sc-drow {
  padding: 0 4px;
  border-radius: var(--dcs-radius-xs);
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.sc-drow.is-add {
  background: color-mix(in srgb, var(--el-color-success) 12%, transparent);
  color: var(--dcs-text-primary);
}
.sc-drow.is-del {
  background: color-mix(in srgb, var(--el-color-danger) 12%, transparent);
  color: var(--dcs-text-primary);
}
.sc-drow.is-same {
  color: var(--dcs-text-secondary);
}
.sc-diff-more {
  padding-top: 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.sc-live {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
.sc-live-dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: var(--el-color-primary);
}
.sc-live-text {
  overflow-wrap: anywhere;
}
.sc-caps {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.sc-cap {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 999px;
  background: var(--dcs-bg-card);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.sc-readonly-note {
  margin: 0;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  overflow-wrap: anywhere;
}
/* Q5：「；手机档不提供子智能体目录。」只在手机档（<768px）显示，桌面默认隐藏；句末句号反过来（手机档藏掉，免得拼出「。；」） */
.sc-note-mobile {
  display: none;
}
.sc-note-desktop {
  display: inline;
}
@media (max-width: 767px) {
  .sc-note-mobile {
    display: inline;
  }
  .sc-note-desktop {
    display: none;
  }
}
</style>
