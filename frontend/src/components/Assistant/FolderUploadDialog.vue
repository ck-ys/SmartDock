<template>
  <Teleport to="body">
    <button
      v-if="visible && minimized && phase === 'uploading'"
      type="button"
      class="fud-min"
      @click="emit('restore')"
    >
      {{ minimizedText }}
    </button>

    <div v-else-if="visible" class="fud-scrim" @click.self="onScrim">
      <div
        ref="dialogRef"
        class="fud"
        role="dialog"
        aria-modal="true"
        :aria-label="title"
        tabindex="-1"
        @keydown="onDialogKeydown"
      >
        <div class="fud-head">
          <h3 class="fud-title" :title="title">{{ title }}</h3>
          <button
            v-if="actions.showClose"
            type="button"
            class="fud-x"
            aria-label="关闭"
            @click="onTopClose"
          >
            <IconSpan name="x" :size="14" />
          </button>
        </div>

        <!-- 确认（有可上传文件） -->
        <template v-if="phase === 'confirm' && planHasAccepted">
          <div class="fud-body">
            <label v-if="mode === 'create'" class="fud-field">
              <span class="fud-label">项目名称</span>
              <input
                ref="nameInputRef"
                class="fud-input"
                :class="{ 'is-invalid': !!nameError }"
                type="text"
                :value="nameDraft"
                aria-label="项目名称"
                :aria-invalid="nameError ? 'true' : undefined"
                autocomplete="off"
                @input="onNameInput"
              />
              <span v-if="nameError" class="fud-hint err" role="alert">{{ nameError }}</span>
              <span v-else-if="truncatedHint" class="fud-hint">{{ truncatedHint }}</span>
            </label>

            <p class="fud-summary">{{ summaryText }}</p>

            <details v-if="rejectedRows.length > 0" class="fud-details">
              <summary>跳过 {{ rejectedRows.length }} 个</summary>
              <ul class="fud-list">
                <li v-for="(r, i) in rejectedRows" :key="i">{{ r.relPath }} · {{ r.reason }}</li>
              </ul>
            </details>

            <p class="fud-note">只传副本，原目录不变；子目录会拍平；同名文件会变新版本（v2）</p>
            <p v-if="duplicateHint" class="fud-dup">{{ duplicateHint }}</p>
          </div>
          <div class="fud-foot">
            <button type="button" class="fud-btn" @click="emit('cancel')">取消</button>
            <button type="button" class="fud-btn primary" :disabled="actions.primaryDisabled" @click="onConfirm">
              {{ actions.primaryLabel }}
            </button>
          </div>
        </template>

        <!-- 确认（空目录 / 全跳过） -->
        <template v-else-if="phase === 'confirm'">
          <div class="fud-body">
            <p class="fud-empty-text">项目里没有可上传的文件</p>
            <ul v-if="rejectedRows.length > 0" class="fud-list">
              <li v-for="(r, i) in rejectedRows" :key="i">{{ r.relPath }} · {{ r.reason }}</li>
            </ul>
          </div>
          <div class="fud-foot">
            <button type="button" class="fud-btn" @click="emit('cancel')">知道了</button>
          </div>
        </template>

        <!-- 创建项目中 -->
        <template v-else-if="phase === 'creating'">
          <div class="fud-body fud-center">
            <p class="fud-state-text"><span class="fud-spinner" aria-hidden="true" /> 正在创建项目…</p>
          </div>
          <div class="fud-foot">
            <button type="button" class="fud-btn primary is-loading" disabled aria-busy="true">
              <span class="fud-spinner" aria-hidden="true" /> {{ actions.primaryLabel }}
            </button>
          </div>
        </template>

        <!-- 上传中 -->
        <template v-else-if="phase === 'uploading'">
          <div class="fud-body">
            <p class="fud-progress-line">
              <span class="fud-percent">{{ uploadPercent }}%</span>
              <span v-if="uploadingCurrentName" class="fud-current" :title="uploadingCurrentName">{{ uploadingCurrentName }}</span>
            </p>
            <div
              class="fud-progress"
              role="progressbar"
              aria-valuemin="0"
              aria-valuemax="100"
              :aria-valuenow="uploadPercent"
            >
              <span class="fud-progress-bar" :style="{ width: uploadPercent + '%' }" />
            </div>
            <p class="fud-count">已完成 {{ uploadingDone }}/{{ uploadingTotal }}</p>
            <div v-if="failures.length > 0" class="fud-failures">
              <p class="fud-fail-title">失败 {{ failures.length }} 个</p>
              <ul class="fud-list">
                <li v-for="(f, i) in failures" :key="i">{{ f.name }} · {{ f.reason }}</li>
              </ul>
            </div>
          </div>
          <div class="fud-foot">
            <button type="button" class="fud-btn" @click="emit('minimize')">最小化</button>
          </div>
        </template>

        <!-- 已结束 -->
        <template v-else>
          <div class="fud-body">
            <p class="fud-summary">{{ settledSummaryText }}</p>
            <div v-if="settledFailures.length > 0" class="fud-failures">
              <p class="fud-fail-title">失败清单</p>
              <ul class="fud-list">
                <li v-for="(f, i) in settledFailures" :key="i">{{ f.name }} · {{ f.reason }}</li>
              </ul>
            </div>
          </div>
          <div class="fud-foot">
            <button v-if="actions.secondaryLabel" type="button" class="fud-btn" @click="emit('retry-failed')">
              {{ actions.secondaryLabel }}
            </button>
            <button type="button" class="fud-btn primary" @click="emit('update:visible', false)">
              {{ actions.primaryLabel }}
            </button>
          </div>
        </template>
      </div>
    </div>
  </Teleport>
</template>

<script lang="ts">
/**
 * 上传文件夹弹框的纯逻辑（项目工作区 F4，契约 §4）。
 *
 * 标题 / 名称校验 / 摘要 / 跳过与失败摘要 / 按钮映射都在这里算，组件只读 props 与
 * folderUploadStore.current 渲染；不直接发请求、不直接改共享状态。
 */
import { formatBytes } from './fileCard';
import { SESSION_MAX_BYTES, type UploadPlan } from './sessionFolderUpload';
import type { FolderUploadBatch } from './folderUploadStore';

export type FolderDialogMode = 'create' | 'append';
export type FolderDialogPhase = 'confirm' | 'creating' | 'uploading' | 'settled';

export interface FolderDialogPlan {
  accepted: Array<{ relPath: string; size: number }>;
  rejected: Array<{ relPath: string; reason: string }>;
  totalBytes: number;
}

export interface FolderDialogActions {
  primaryLabel: string;
  secondaryLabel: string;
  showClose: boolean;
  escClosable: boolean;
  primaryDisabled: boolean;
  empty: boolean;
}

export const FOLDER_NAME_MAX = 60;

/** 名称按「字」计的长度：与后端 normalizeName 的 codePointCount 同口径（emoji、扩展区汉字这类占两个 UTF-16 单元的字符算 1 个字） */
export function folderNameLength(name: string): number {
  return Array.from(name).length;
}

/** 按「用户看到的一个字」（字素簇）整字截断，且总码点数不超过 max；环境不支持 Intl.Segmenter 时退回按码点截断 */
export function truncateFolderName(name: string, max = FOLDER_NAME_MAX): string {
  if (typeof Intl !== 'undefined' && typeof Intl.Segmenter === 'function') {
    const segmenter = new Intl.Segmenter(undefined, { granularity: 'grapheme' });
    let out = '';
    let codePoints = 0;
    for (const { segment } of segmenter.segment(name)) {
      const size = Array.from(segment).length;
      if (codePoints + size > max) {
        break;
      }
      out += segment;
      codePoints += size;
    }
    return out;
  }
  return Array.from(name).slice(0, max).join('');
}

export function folderDialogTitle(mode: FolderDialogMode, targetName?: string): string {
  if (mode === 'create') {
    return '上传文件夹并新建项目';
  }
  return `上传文件夹到「${String(targetName ?? '').trim() || '项目'}」`;
}

export function validateFolderName(raw: string): { ok: boolean; value: string; message: string } {
  const value = String(raw ?? '').trim();
  if (folderNameLength(value) === 0) {
    return { ok: false, value, message: '请输入项目名称' };
  }
  if (folderNameLength(value) > FOLDER_NAME_MAX) {
    return { ok: false, value, message: '最多 60 个字' };
  }
  return { ok: true, value, message: '' };
}

export function folderDialogSummary(plan: FolderDialogPlan | null | undefined, usedBytes = 0): string {
  const count = plan?.accepted?.length ?? 0;
  const total = Math.max(0, Number(plan?.totalBytes) || 0);
  const used = Math.max(0, Number(usedBytes) || 0);
  const remaining = Math.max(0, SESSION_MAX_BYTES - used);
  return `将上传 ${count} 个文件 · ${formatBytes(total)} · 配额上限 50 MB（剩余 ${formatBytes(remaining)}）`;
}

export function folderDuplicateHint(name: string): string {
  const n = String(name ?? '').trim();
  return `已有同名项目「${n}」：建议改个名（如「${n}-2」），否则左栏会出现两个同名项目，无法区分。`;
}

/**
 * 名字（去首尾空白）是否和某个现有项目重名。跟着输入框里的名字走：默认文件夹名重名、用户改了名就不再提醒；
 * 默认文件夹名不重名、用户改成已有的名字则必须提醒。原先只在打开弹框时按默认名算一次，两个方向都会说错。
 */
export function isDuplicateFolderName(name: string, existingNames: readonly string[] | null | undefined): boolean {
  const n = String(name ?? '').trim();
  if (!n) {
    return false;
  }
  return (existingNames ?? []).some((x) => String(x ?? '').trim() === n);
}

/** 本地文件夹名超过 60 个字：默认名被截过，提示一声；用户改过名就不再提 */
export function folderTruncatedHint(truncated: boolean, nameDraft: string, defaultName: string): string {
  if (!truncated || nameDraft !== defaultName) {
    return '';
  }
  return '文件夹名字超过 60 个字，默认名只取了前 60 个，可以改';
}

export function folderSettledSummary(
  batch: Pick<FolderUploadBatch, 'done' | 'failed' | 'skipped'> | null | undefined,
  plan?: FolderDialogPlan | null
): string {
  const done = batch?.done ?? 0;
  const failed = batch?.failed ?? 0;
  const skipped = batch?.skipped ?? plan?.rejected?.length ?? 0;
  return `成功 ${done} / 失败 ${failed} / 跳过 ${skipped}`;
}

export function folderUploadPercent(batch: Pick<FolderUploadBatch, 'percent'> | null | undefined): number {
  const p = Number(batch?.percent);
  if (!Number.isFinite(p)) {
    return 0;
  }
  return Math.max(0, Math.min(100, Math.round(p)));
}

export function folderMinimizedText(batch: Pick<FolderUploadBatch, 'done' | 'total'> | null | undefined): string {
  return `上传中 ${batch?.done ?? 0}/${batch?.total ?? 0}`;
}

/** 确认态主按钮能不能点、点了会不会真发出去：新建要名字合法，追加只看有没有可传文件（冷启动时名字输入框还没填） */
export function folderConfirmAllowed(input: {
  mode: FolderDialogMode;
  hasAccepted: boolean;
  nameValid: boolean;
}): boolean {
  return input.hasAccepted && (input.mode !== 'create' || input.nameValid);
}

export function folderDialogActions(input: {
  mode: FolderDialogMode;
  phase: FolderDialogPhase;
  hasAccepted: boolean;
  hasFailures: boolean;
  nameValid: boolean;
}): FolderDialogActions {
  if (input.phase === 'confirm') {
    if (!input.hasAccepted) {
      return {
        primaryLabel: '',
        secondaryLabel: '知道了',
        showClose: true,
        escClosable: true,
        primaryDisabled: true,
        empty: true
      };
    }
    return {
      primaryLabel: input.mode === 'create' ? '创建并开始上传' : '开始上传',
      secondaryLabel: '取消',
      showClose: true,
      escClosable: true,
      primaryDisabled: !folderConfirmAllowed({ mode: input.mode, hasAccepted: true, nameValid: input.nameValid }),
      empty: false
    };
  }
  if (input.phase === 'creating') {
    return {
      primaryLabel: '创建并开始上传',
      secondaryLabel: '',
      showClose: false,
      escClosable: false,
      primaryDisabled: true,
      empty: false
    };
  }
  if (input.phase === 'uploading') {
    return {
      primaryLabel: '',
      secondaryLabel: '最小化',
      showClose: true,
      escClosable: false,
      primaryDisabled: false,
      empty: false
    };
  }
  if (input.hasFailures) {
    return {
      primaryLabel: '关闭',
      secondaryLabel: '重试失败项',
      showClose: true,
      escClosable: true,
      primaryDisabled: false,
      empty: false
    };
  }
  return {
    primaryLabel: '完成',
    secondaryLabel: '',
    showClose: true,
    escClosable: true,
    primaryDisabled: false,
    empty: false
  };
}

export type UploadPlanWithFile = UploadPlan<{ relPath: string; size: number; file: File }>;
</script>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';
import { folderUploadStore } from './folderUploadStore';

const props = withDefaults(
  defineProps<{
    visible: boolean;
    mode: FolderDialogMode;
    phase: FolderDialogPhase;
    plan: UploadPlanWithFile | null;
    defaultName: string;
    nameTruncated?: boolean;
    targetName?: string;
    usedBytes?: number;
    /** 现有未归档项目的名字：输入框里的名字命中就提醒（跟着输入走） */
    existingNames?: string[];
    minimized?: boolean;
  }>(),
  {
    nameTruncated: false,
    targetName: '',
    usedBytes: 0,
    existingNames: () => [],
    minimized: false
  }
);

const emit = defineEmits<{
  'update:visible': [boolean];
  confirm: [name: string];
  minimize: [];
  restore: [];
  'retry-failed': [];
  cancel: [];
}>();

const dialogRef = ref<HTMLElement | null>(null);
const nameInputRef = ref<HTMLInputElement | null>(null);
const nameDraft = ref('');
let lastFocused: HTMLElement | null = null;
let focusSaved = false;

const title = computed(() => folderDialogTitle(props.mode, props.targetName));
const planHasAccepted = computed(() => (props.plan?.accepted?.length ?? 0) > 0);
const rejectedRows = computed(() => props.plan?.rejected ?? []);
const batch = computed<FolderUploadBatch | null>(() => folderUploadStore.current);
const failures = computed(() => batch.value?.failures ?? []);
const settledFailures = computed(() => {
  if (props.phase !== 'settled') {
    return [];
  }
  return batch.value?.failures ?? [];
});
const uploadingDone = computed(() => batch.value?.done ?? 0);
const uploadingTotal = computed(() => batch.value?.total ?? 0);
const uploadingCurrentName = computed(() => batch.value?.currentName ?? '');
const uploadPercent = computed(() => folderUploadPercent(batch.value));
const minimizedText = computed(() => folderMinimizedText(batch.value));
const summaryText = computed(() => folderDialogSummary(props.plan, props.usedBytes ?? 0));
const settledSummaryText = computed(() => folderSettledSummary(batch.value, props.plan));
const hasFailures = computed(() => (batch.value?.failed ?? 0) > 0 || settledFailures.value.length > 0);
const nameValidation = computed(() => validateFolderName(nameDraft.value));
const nameError = computed(() =>
  props.phase === 'confirm' && props.mode === 'create' && planHasAccepted.value ? nameValidation.value.message : ''
);
const duplicateHint = computed(() => {
  if (props.mode !== 'create' || !planHasAccepted.value) {
    return '';
  }
  const name = nameDraft.value.trim() || props.defaultName || '';
  return isDuplicateFolderName(name, props.existingNames) ? folderDuplicateHint(name) : '';
});
const truncatedHint = computed(() =>
  folderTruncatedHint(props.nameTruncated === true && planHasAccepted.value, nameDraft.value, props.defaultName)
);
const actions = computed(() =>
  folderDialogActions({
    mode: props.mode,
    phase: props.phase,
    hasAccepted: planHasAccepted.value,
    hasFailures: hasFailures.value,
    nameValid: nameValidation.value.ok
  })
);

let lastDefaultPlan: UploadPlanWithFile | null | undefined;

watch(
  () => [props.visible, props.phase, props.mode, props.defaultName, props.plan] as const,
  ([visible, phase, mode, defaultName, plan]) => {
    if (visible && phase === 'confirm' && mode === 'create' && plan !== lastDefaultPlan) {
      lastDefaultPlan = plan;
      nameDraft.value = String(defaultName ?? '');
    }
  },
  { immediate: true }
);

function focusableElements(): HTMLElement[] {
  const root = dialogRef.value;
  if (!root) {
    return [];
  }
  return Array.from(
    root.querySelectorAll<HTMLElement>(
      'button:not([disabled]), input:not([disabled]), [href], [tabindex]:not([tabindex="-1"])'
    )
  ).filter((el) => el.tabIndex >= 0 && !el.hasAttribute('hidden'));
}

function onDialogKeydown(e: KeyboardEvent): void {
  if (e.key !== 'Tab') {
    return;
  }
  const root = dialogRef.value;
  const list = focusableElements();
  if (!root || list.length === 0) {
    e.preventDefault();
    return;
  }
  const first = list[0];
  const lastEl = list[list.length - 1];
  const active = document.activeElement as HTMLElement | null;
  const outside = !active || !root.contains(active);
  if (e.shiftKey) {
    if (outside || active === first) {
      e.preventDefault();
      lastEl.focus();
    }
  } else if (outside || active === lastEl) {
    e.preventDefault();
    first.focus();
  }
}

function restoreFocus(): void {
  const target = lastFocused;
  lastFocused = null;
  focusSaved = false;
  if (target && typeof target.focus === 'function' && document.contains(target)) {
    void nextTick(() => target.focus());
  }
}

function onWindowKey(e: KeyboardEvent): void {
  if (e.key !== 'Escape' || !props.visible || props.minimized) {
    return;
  }
  if (!actions.value.escClosable) {
    return;
  }
  e.preventDefault();
  if (props.phase === 'confirm') {
    emit('cancel');
  } else if (props.phase === 'settled') {
    emit('update:visible', false);
  }
}

watch(
  () => [props.visible, props.minimized] as const,
  async ([visible, minimized]) => {
    if (typeof window === 'undefined') {
      return;
    }
    if (visible && !minimized) {
      if (!focusSaved) {
        lastFocused = document.activeElement as HTMLElement | null;
        focusSaved = true;
      }
      window.addEventListener('keydown', onWindowKey);
      await nextTick();
      if (props.phase === 'confirm' && props.mode === 'create' && planHasAccepted.value) {
        nameInputRef.value?.focus();
      } else {
        dialogRef.value?.focus();
      }
    } else {
      window.removeEventListener('keydown', onWindowKey);
      if (!visible) {
        restoreFocus();
      }
    }
  },
  { immediate: true }
);

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', onWindowKey);
  }
  if (typeof document !== 'undefined') {
    restoreFocus();
  }
});

function onNameInput(e: Event): void {
  nameDraft.value = (e.target as HTMLInputElement).value;
}

function onConfirm(): void {
  if (!folderConfirmAllowed({ mode: props.mode, hasAccepted: planHasAccepted.value, nameValid: nameValidation.value.ok })) {
    return;
  }
  emit('confirm', props.mode === 'create' ? nameValidation.value.value : '');
}

function onTopClose(): void {
  if (props.phase === 'confirm') {
    emit('cancel');
  } else if (props.phase === 'uploading') {
    emit('minimize');
  } else if (props.phase === 'settled') {
    emit('update:visible', false);
  }
}

function onScrim(): void {
  if (props.phase === 'confirm') {
    emit('cancel');
  } else if (props.phase === 'settled') {
    emit('update:visible', false);
  }
}
</script>

<style lang="scss" scoped>
.fud-scrim {
  position: fixed;
  inset: 0;
  z-index: 3300;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--dcs-space-lg);
  background: var(--el-overlay-color-lighter);
}

.fud {
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  width: min(480px, 100%);
  max-height: min(86vh, 640px);
  overflow: hidden;
  background: var(--el-bg-color);
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-lg);
  box-shadow: var(--el-box-shadow-light);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
}

.fud:focus {
  outline: none;
}

.fud-head {
  flex: none;
  display: flex;
  align-items: flex-start;
  gap: var(--dcs-space-sm);
  padding: var(--dcs-space-lg) var(--dcs-space-lg) var(--dcs-space-sm);
}

.fud-title {
  flex: 1 1 auto;
  min-width: 0;
  margin: 0;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  line-height: 22px;
  overflow-wrap: anywhere;
}

.fud-x {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;
}

.fud-x:hover {
  background: var(--dcs-bg-fill-light);
}

.fud-body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: var(--dcs-space-sm) var(--dcs-space-lg) var(--dcs-space-lg);
}

.fud-center {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 96px;
}

.fud-field {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-xs);
  margin-bottom: var(--dcs-space-md);
}

.fud-label {
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}

.fud-input {
  box-sizing: border-box;
  width: 100%;
  min-height: 44px;
  padding: 0 var(--dcs-space-md);
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  outline: none;
}

.fud-input:focus {
  border-color: var(--dcs-color-primary);
}

.fud-input.is-invalid {
  border-color: var(--dcs-color-danger);
}

.fud-hint {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fud-hint.err {
  color: var(--dcs-color-danger);
}

.fud-summary {
  margin: 0 0 var(--dcs-space-sm);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  overflow-wrap: anywhere;
}

.fud-note {
  margin: var(--dcs-space-sm) 0 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fud-dup {
  margin: var(--dcs-space-md) 0 0;
  padding: var(--dcs-space-sm) var(--dcs-space-md);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-color-warning-light-9);
  color: var(--dcs-color-warning);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  overflow-wrap: anywhere;
}

.fud-details {
  margin: var(--dcs-space-sm) 0 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fud-details summary {
  color: var(--dcs-color-primary);
  cursor: pointer;
}

.fud-list {
  margin: var(--dcs-space-xs) 0 0;
  padding: var(--dcs-space-sm) var(--dcs-space-md);
  max-height: 140px;
  overflow-y: auto;
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  list-style: none;
}

.fud-list li {
  overflow-wrap: anywhere;
}

.fud-failures {
  margin-top: var(--dcs-space-md);
}

.fud-fail-title {
  margin: 0;
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fud-failures .fud-list {
  background: var(--dcs-color-danger-light-9);
  color: var(--dcs-text-regular);
}

.fud-empty-text {
  margin: 0 0 var(--dcs-space-sm);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-lg);
  line-height: 22px;
}

.fud-state-text {
  display: inline-flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  margin: 0;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}

.fud-progress-line {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--dcs-space-sm);
  margin: 0 0 var(--dcs-space-sm);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}

.fud-percent {
  flex: none;
  color: var(--dcs-text-primary);
  font-weight: 600;
}

.fud-current {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  text-align: right;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}

.fud-progress {
  height: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--dcs-bg-fill-light);
}

.fud-progress-bar {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--dcs-color-primary);
  transition: width 0.2s ease;
}

.fud-count {
  margin: var(--dcs-space-sm) 0 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fud-foot {
  flex: none;
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--dcs-space-sm);
  padding: var(--dcs-space-md) var(--dcs-space-lg) var(--dcs-space-lg);
  border-top: 1px solid var(--dcs-border-color-lighter);
}

.fud-btn {
  box-sizing: border-box;
  min-height: 44px;
  padding: 0 var(--dcs-space-lg);
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-lg);
  line-height: 20px;
  cursor: pointer;
}

.fud-btn:hover:not(:disabled) {
  border-color: var(--dcs-color-primary);
}

.fud-btn.primary {
  border-color: var(--dcs-color-primary);
  background: var(--dcs-color-primary);
  color: var(--el-color-white);
}

.fud-btn:disabled {
  cursor: not-allowed;
  opacity: 0.7;
}

.fud-btn.is-loading {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--dcs-space-sm);
}

.fud-spinner {
  display: inline-block;
  width: 14px;
  height: 14px;
  flex: none;
  border: 2px solid var(--dcs-border-color);
  border-top-color: var(--dcs-color-primary);
  border-radius: 999px;
  animation: fud-spin 0.8s linear infinite;
}

.fud-min {
  position: fixed;
  right: var(--dcs-space-lg);
  bottom: var(--dcs-space-lg);
  z-index: 3310;
  box-sizing: border-box;
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  padding: 0 var(--dcs-space-lg);
  border: 1px solid var(--dcs-border-color);
  border-radius: 999px;
  background: var(--el-bg-color-overlay);
  box-shadow: var(--el-box-shadow-light);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  cursor: pointer;
}

.fud-min:hover {
  border-color: var(--dcs-color-primary);
}

@keyframes fud-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 640px) {
  .fud-scrim {
    align-items: flex-end;
    padding: 0;
  }
  .fud {
    width: 100%;
    max-height: 90vh;
    border-top-left-radius: var(--dcs-radius-lg);
    border-top-right-radius: var(--dcs-radius-lg);
    border-bottom-left-radius: 0;
    border-bottom-right-radius: 0;
  }
  .fud-foot {
    padding-bottom: var(--dcs-space-lg);
  }
  .fud-foot .fud-btn {
    flex: 1 1 auto;
  }
  /* 手机上右上角关闭的热区也凑到 44px（负外边距抵掉，不把标题行撑高） */
  .fud-x {
    width: 44px;
    height: 44px;
    margin: -8px -8px 0 0;
  }
}
</style>
