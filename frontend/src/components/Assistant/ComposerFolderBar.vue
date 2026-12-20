<template>
  <div v-if="view !== 'hidden'" class="cfb" :class="`is-${view}`">
    <template v-if="view === 'blank'">
      <span class="cfb-ic"><ProjectIcon :icon="null" :size="16" /></span>
      <button
        ref="triggerRef"
        type="button"
        class="cfb-trigger"
        aria-haspopup="menu"
        :aria-expanded="props.pickerOpen"
        aria-label="选择项目"
        @click="openPicker"
      >
        <span class="cfb-label">选择项目</span>
        <IconSpan name="chevron-down" :size="12" />
      </button>
    </template>

    <template v-else-if="view === 'draft'">
      <span class="cfb-ic"><ProjectIcon :icon="folderIcon" :size="16" /></span>
      <button
        ref="triggerRef"
        type="button"
        class="cfb-trigger"
        aria-haspopup="menu"
        :aria-expanded="props.pickerOpen"
        :aria-label="`选择项目（当前：${folderName}）`"
        @click="openPicker"
      >
        <span class="cfb-name" :title="folderName">{{ folderName }}</span>
        <IconSpan name="chevron-down" :size="12" />
      </button>
      <span v-if="fileSummary" class="cfb-sum">· {{ fileSummary }}</span>
    </template>

    <template v-else>
      <span class="cfb-ic"><ProjectIcon :icon="folderIcon" :size="16" /></span>
      <span class="cfb-name cfb-static" :title="folderName">{{ folderName }}</span>

      <template v-if="uploading && batch">
        <span class="cfb-uploading-text">{{ uploadingText }}</span>
        <svg class="cfb-ring" viewBox="0 0 24 24" aria-hidden="true">
          <circle class="cfb-ring-bg" cx="12" cy="12" r="9" fill="none" stroke-width="3" />
          <circle class="cfb-ring-fg" cx="12" cy="12" r="9" fill="none" stroke-width="3" :style="ringStyle" />
        </svg>
        <span class="cfb-sum">· {{ batchSummaryText }}</span>
      </template>

      <template v-else-if="failed && batch">
        <button type="button" class="cfb-retry" @click="retryUpload">{{ failedText }}</button>
      </template>

      <template v-else>
        <span v-if="fileSummary" class="cfb-sum">· {{ fileSummary }}</span>
      </template>

      <span class="cfb-spacer" />
      <button type="button" class="cfb-view" @click="emit('view-files')">查看文件</button>

      <div v-if="showArchived" class="cfb-archived">
        <span>项目已归档（只读回放）</span>
        <button type="button" class="cfb-restore" @click="restoreFolder">恢复项目</button>
      </div>
    </template>
  </div>
</template>

<script lang="ts">
/**
 * 输入卡顶行项目栏的纯逻辑（项目工作区 F2，契约 §9 / §10）。
 *
 * 三种可见态：空白草稿 / 草稿已选项目 / 已打开项目任务；普通任务整行不渲染。
 * 顶部文件数 / 上传批次摘要文案都在这里算，组件只负责从共享 store 取数并渲染。
 */
import type { AssistantFolderInfoVo } from '@/api/smartdock/assistant/folder';
import type { FolderUploadBatch } from './folderUploadStore';
import { formatBytes } from './fileCard';

export type FolderBarView = 'hidden' | 'blank' | 'draft' | 'task';

export function folderBarView(draftMode: boolean, currentFolderId: string | null): FolderBarView {
  if (draftMode) {
    return currentFolderId ? 'draft' : 'blank';
  }
  return currentFolderId ? 'task' : 'hidden';
}

/** 读取中不出数字；失败给「读取失败」；只有拿到真实 info 才显示 N 个文件，绝不显示假 0 */
export function folderFileSummary(
  info: AssistantFolderInfoVo | null,
  loading: boolean,
  error: string | null
): string {
  if (loading) {
    return '';
  }
  if (error) {
    return '读取失败';
  }
  if (info && typeof info.fileCount === 'number' && Number.isFinite(info.fileCount)) {
    return `${info.fileCount} 个文件`;
  }
  return '';
}

export function folderUploadingText(batch: FolderUploadBatch): string {
  return `上传中 ${batch.done}/${batch.total}`;
}

export function folderBatchSummary(batch: FolderUploadBatch): string {
  return `${batch.total} 个文件 · ${formatBytes(batch.bytesTotal)} · 跳过 ${batch.skipped} 个`;
}

export function folderFailedText(batch: FolderUploadBatch): string {
  return `${batch.failed} 个文件上传失败 · 重试`;
}

/** 进度环（r=9，周长 2πr≈56.55）：只算 dash 偏移，颜色走令牌 */
export function folderUploadRingStyle(percent: number): Record<string, string> {
  const p = Math.max(0, Math.min(100, Number.isFinite(percent) ? percent : 0));
  const circumference = 56.55;
  return {
    strokeDasharray: `${circumference}`,
    strokeDashoffset: (circumference * (1 - p / 100)).toFixed(2)
  };
}
</script>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import IconSpan from './IconSpan.vue';
import ProjectIcon from './ProjectIcon.vue';
import { folderWorkspace } from './folderWorkspaceStore';
import { folderUploadKey, folderUploadStore } from './folderUploadStore';
import { organizeErrorMessage } from './fileOrganize';

const props = withDefaults(
  defineProps<{
    pickerOpen?: boolean;
  }>(),
  { pickerOpen: false }
);

const emit = defineEmits<{
  'open-picker': [anchor: HTMLElement | null];
  'view-files': [];
}>();

const triggerRef = ref<HTMLButtonElement | null>(null);
/** 顶行当前的选择按钮（空白 / 已选项目两种样子是两段模板，按钮元素会换；父组件关菜单后回焦要拿现在这个） */
const currentTrigger = computed(() => triggerRef.value ?? null);
defineExpose({ currentTrigger });

const view = computed<FolderBarView>(() => folderBarView(folderWorkspace.draftMode, folderWorkspace.currentFolderId));
const folder = computed(() => folderWorkspace.currentFolder);
const folderName = computed(() => folder.value?.name || '项目');
const folderIcon = computed(() => folder.value?.icon ?? null);
const folderId = computed(() => folderWorkspace.currentFolderId);

const info = computed(() => (folderId.value ? folderWorkspace.peekInfo(folderId.value) : null));
const infoLoading = computed(() => (folderId.value ? folderWorkspace.infoLoading[folderId.value] === true : false));
const infoError = computed(() => (folderId.value ? folderWorkspace.infoError[folderId.value] ?? null : null));
const fileSummary = computed(() => folderFileSummary(info.value, infoLoading.value, infoError.value));

const batch = computed(() => {
  if (view.value !== 'task' || !folderId.value) {
    return undefined;
  }
  return folderUploadStore.getBatch(folderId.value);
});
const uploading = computed(() => batch.value?.status === 'uploading' || batch.value?.status === 'queued');
const failed = computed(() => batch.value?.status === 'failed');
const uploadingText = computed(() => (batch.value ? folderUploadingText(batch.value) : ''));
const batchSummaryText = computed(() => (batch.value ? folderBatchSummary(batch.value) : ''));
const failedText = computed(() => (batch.value ? folderFailedText(batch.value) : ''));
const ringStyle = computed(() => folderUploadRingStyle(batch.value?.percent ?? 0));
const showArchived = computed(
  () =>
    view.value === 'task' &&
    !folderWorkspace.draftMode &&
    folderWorkspace.readonly &&
    !!folderWorkspace.currentFolder?.archived
);

watch(
  folderId,
  (id) => {
    if (id) {
      void folderWorkspace.getInfo(id);
    }
  },
  { immediate: true }
);

watch(
  () => batch.value?.status,
  (status, prev) => {
    if (
      folderId.value &&
      (prev === 'uploading' || prev === 'queued') &&
      (status === 'done' || status === 'failed')
    ) {
      void folderWorkspace.getInfo(folderId.value, { force: true });
    }
  }
);

function openPicker(): void {
  emit('open-picker', triggerRef.value);
}

function retryUpload(): void {
  if (!folderId.value) {
    return;
  }
  void folderUploadStore.retryFailed(folderUploadKey(folderId.value)).catch(() => undefined);
}

/** 错误文字统一走 organizeErrorMessage：后端人话 → 业务错误自带的话 → 中文兜底（断网 / 网关出错时不把英文给用户看） */
function errText(e: unknown): string {
  return organizeErrorMessage(e, '恢复项目失败，请稍后重试');
}

async function restoreFolder(): Promise<void> {
  if (!folderId.value) {
    return;
  }
  try {
    await folderWorkspace.setArchived(folderId.value, false);
  } catch (e: unknown) {
    ElMessage.error(errText(e));
  }
}
</script>

<style lang="scss" scoped>
.cfb {
  box-sizing: border-box;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px var(--dcs-space-sm);
  max-width: 100%;
  min-width: 0;
  padding: 2px 4px 6px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}

.cfb-ic {
  display: inline-flex;
  align-items: center;
  flex: none;
}

.cfb-trigger {
  display: inline-flex;
  align-items: center;
  gap: var(--dcs-space-xs);
  min-width: 0;
  max-width: 100%;
  padding: 2px 4px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-color-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  cursor: pointer;
}

.cfb-trigger:hover {
  background: var(--dcs-bg-fill-light);
}

.cfb-label {
  white-space: nowrap;
}

.cfb-name {
  min-width: 0;
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-primary);
}

.cfb-static {
  flex: none;
}

.cfb-sum {
  flex: none;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}

.cfb-uploading-text {
  flex: none;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}

.cfb-ring {
  flex: none;
  width: 16px;
  height: 16px;
  transform: rotate(-90deg);
}

.cfb-ring-bg {
  stroke: var(--dcs-border-color-light);
}

.cfb-ring-fg {
  stroke: var(--dcs-color-primary);
  transition: stroke-dashoffset 0.2s ease;
}

.cfb-spacer {
  flex: 1 1 auto;
  min-width: 0;
}

.cfb-retry,
.cfb-view,
.cfb-restore {
  flex: none;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--dcs-color-primary);
  font-size: var(--dcs-font-xs);
  line-height: 20px;
  white-space: nowrap;
  cursor: pointer;
}

.cfb-retry:hover,
.cfb-view:hover,
.cfb-restore:hover {
  text-decoration: underline;
}

.cfb-archived {
  flex: 0 0 100%;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--dcs-space-sm);
  min-width: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

@media (max-width: 640px) {
  .cfb {
    row-gap: var(--dcs-space-xs);
    padding-bottom: var(--dcs-space-xs);
  }
  .cfb-name {
    max-width: calc(100vw - 148px);
  }
}

/* 触屏点按热区（390 真机实测按钮仅 24px / 20px 高）：上下内边距扩到 44px 高，负外边距抵消，占位与视觉不变；
   position + z-index 让下半截热区压过下方 .box（position: relative; z-index: 1），不被它吃掉点击 */
@media (hover: none) {
  .cfb-trigger {
    position: relative;
    z-index: 2;
    padding: 12px 4px;
    margin: -10px 0;
  }
  .cfb-retry,
  .cfb-view,
  .cfb-restore {
    position: relative;
    z-index: 2;
    padding: 12px 0;
    margin: -12px 0;
  }
}
</style>
