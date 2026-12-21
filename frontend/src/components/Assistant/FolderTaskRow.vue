<template>
  <div
    class="ftr"
    :class="{ on: active, 'is-archived': folderArchived }"
    :aria-current="active ? 'true' : undefined"
    role="button"
    tabindex="0"
    @click="onOpen"
    @keydown.enter.prevent="onEnter"
    @keydown.space.prevent="onOpen"
    @dblclick.stop="startRename"
    @contextmenu.prevent="openCtxMenu"
  >
    <!-- 左侧状态槽：运行中转圈（14px）/ 未读蓝点（6px）/ 错误红点；不只靠颜色，都带文字说明 -->
    <span
      class="ftr-slot"
      :class="'is-' + slot"
      :role="slot !== 'none' ? 'img' : undefined"
      :aria-label="slot !== 'none' ? slotLabel : undefined"
      :title="slot !== 'none' ? slotLabel : undefined"
      :aria-hidden="slot === 'none' ? 'true' : undefined"
    >
      <IconSpan v-if="slot === 'running'" name="loader-circle" :size="14" />
      <span v-else-if="slot === 'error'" class="ftr-dot ftr-dot-err" aria-hidden="true" />
      <span v-else-if="slot === 'unread'" class="ftr-dot ftr-dot-unread" aria-hidden="true" />
    </span>

    <div class="ftr-main">
      <input
        v-if="editing"
        ref="editRef"
        v-model="editVal"
        class="ftr-rename"
        maxlength="60"
        aria-label="重命名任务"
        @click.stop
        @dblclick.stop
        @keydown.enter.stop.prevent="saveRename"
        @keydown.esc.stop.prevent="cancelRename"
        @blur="saveRename"
      />
      <span v-else class="ftr-title">{{ titleText }}</span>
    </div>

    <!-- 右侧固定一列：平时是相对时间，悬停 / 聚焦 / 触屏换成两个操作（同一列里换，标题宽度不随悬停变）。
         归档项目下的任务行和普通任务行长得一样：恢复入口在项目行「…」菜单与输入区，不在每一行重复 -->
    <span class="ftr-tail">
      <span v-if="rel" class="ftr-time">{{ rel }}</span>
      <span class="ftr-ops">
        <button type="button" class="ftr-op" title="归档" aria-label="归档" @click.stop="emit('archive', task)" @dblclick.stop>
          <IconSpan name="database" :size="14" />
        </button>
        <button type="button" class="ftr-op" title="查看文件" aria-label="查看文件" @click.stop="emit('view-files', task)" @dblclick.stop>
          <IconSpan name="panel-right-open" :size="14" />
        </button>
      </span>
    </span>

    <!-- 右键菜单：与 hover 相同的两项；键盘可达入口 = 聚焦时显示的同一组按钮 -->
    <Teleport to="body">
      <div
        v-if="ctxMenu"
        ref="ctxRef"
        class="ftr-ctx"
        role="menu"
        aria-label="任务操作"
        :style="{ left: ctxMenu.left + 'px', top: ctxMenu.top + 'px' }"
        @click.stop
        @keydown.stop
      >
        <button type="button" role="menuitem" class="ftr-mi" @click="ctxArchive">归档</button>
        <button type="button" role="menuitem" class="ftr-mi" @click="ctxViewFiles">查看文件</button>
      </div>
    </Teleport>
  </div>
</template>

<script lang="ts">
/**
 * 项目下任务行（项目工作区 F3 / 契约 §5.4，FE-3，2026-12-20）。
 *
 * 纯逻辑放这里（node 环境可直接 import 单测）：
 * - 状态槽优先级：运行中 > 错误 > 未读（resolveTaskSlot）；
 * - 未读判定：lastMessageTime 晚于本机记录的已读时间（localStorage），没有数据不画假点；
 * - 相对时间：板上格式（刚刚 / N分 / N小时 / N天），空时间不显示；
 * - 标题兜底：沿用 displayTitle（脏标题不留碎片）。
 */
import { cnEpoch } from './time';
import { displayTitle, renameSeed, shouldRename } from '@/utils/assistantTitle';

export type FolderTaskSlot = 'running' | 'error' | 'unread' | 'none';

export interface FolderTaskLike {
  id?: number | string;
  threadId: string;
  title?: string | null;
  lastMessageTime?: string | null;
  running?: boolean;
  lastRunStatus?: 'RUNNING' | 'SUCCESS' | 'FAILED' | null;
  archived?: boolean;
  folderId?: number | string | null;
}

/** 已读时间在 localStorage 里的键前缀（按任务号存，打开会话时写） */
export const TASK_READ_AT_PREFIX = 'smartdock:assistant:taskReadAt.';

export function taskReadAtKey(threadId: string): string {
  return TASK_READ_AT_PREFIX + String(threadId ?? '');
}

function safeStorage(): Pick<Storage, 'getItem' | 'setItem'> | null {
  try {
    if (typeof localStorage === 'undefined' || !localStorage) {
      return null;
    }
    return localStorage;
  } catch {
    return null;
  }
}

/** 读本机已读时间；没有记录 / 不是有限数 → null（界面据此不画假点） */
export function readTaskReadAt(
  threadId: string,
  storage: Pick<Storage, 'getItem'> | null = safeStorage()
): number | null {
  if (!threadId || !storage) {
    return null;
  }
  try {
    const raw = storage.getItem(taskReadAtKey(threadId));
    if (raw === null || raw === '') {
      return null;
    }
    const n = Number(raw);
    return Number.isFinite(n) ? n : null;
  } catch {
    return null;
  }
}

/** 记本机已读时间（打开会话时调） */
export function rememberTaskReadAt(
  threadId: string,
  at: number = Date.now(),
  storage: Pick<Storage, 'setItem'> | null = safeStorage()
): void {
  if (!threadId || !storage || !Number.isFinite(at)) {
    return;
  }
  try {
    storage.setItem(taskReadAtKey(threadId), String(at));
  } catch {
    /* 隐私模式 / 配额满：记不住已读不影响打开会话 */
  }
}

/** 未读：只认真实数据——lastMessageTime 与已读时间都在，且消息时间晚于已读时间 */
export function isTaskUnread(task: Pick<FolderTaskLike, 'lastMessageTime'> | null | undefined, readAt: number | null): boolean {
  if (!task || !task.lastMessageTime) {
    return false;
  }
  if (readAt === null || readAt === undefined || !Number.isFinite(readAt)) {
    return false;
  }
  const ms = cnEpoch(task.lastMessageTime);
  return ms !== null && ms > readAt;
}

/** 状态槽（单槽互斥）：运行 > 错误 > 未读；当前打开的任务不画未读 */
export function resolveTaskSlot(
  task: FolderTaskLike | null | undefined,
  opts: { active?: boolean; readAt?: number | null } = {}
): FolderTaskSlot {
  if (!task) {
    return 'none';
  }
  if (task.running === true || task.lastRunStatus === 'RUNNING') {
    return 'running';
  }
  if (task.lastRunStatus === 'FAILED') {
    return 'error';
  }
  if (opts.active === true) {
    return 'none';
  }
  if (isTaskUnread(task, opts.readAt ?? null)) {
    return 'unread';
  }
  return 'none';
}

/**
 * 任务行的相对时间，按板上写明的格式：刚刚 / N分 / N小时 / N天（最宽「23小时」也放得进右侧 48px 一列；
 * 不用 time.ts 的 relTime——它的「昨天 09:01」「5 分钟前」会撑破那一列）。
 * 没时间 / 时间不可解析返回空串（模板不渲染），不编造。
 */
export function taskRelTime(t: string | number | null | undefined, now: number = Date.now()): string {
  const ms = cnEpoch(t);
  if (ms === null) {
    return '';
  }
  const diff = Math.max(0, now - ms);
  if (diff < 60_000) {
    return '刚刚';
  }
  if (diff < 3_600_000) {
    return `${Math.floor(diff / 60_000)}分`;
  }
  if (diff < 86_400_000) {
    return `${Math.floor(diff / 3_600_000)}小时`;
  }
  return `${Math.floor(diff / 86_400_000)}天`;
}

/** 任务显示标题：脏标题走统一兜底，不留 JSON 残片 */
export function taskTitleOf(task: Pick<FolderTaskLike, 'title' | 'lastMessageTime'> | null | undefined): string {
  return displayTitle(task ?? {});
}
</script>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';

const props = withDefaults(
  defineProps<{
    task: FolderTaskLike;
    active?: boolean;
    slot?: FolderTaskSlot;
    now?: number;
    /** 所属项目已归档：行文字用次要色（只读回放），其余与普通任务行一致 */
    folderArchived?: boolean;
  }>(),
  { active: false, slot: 'none', now: () => Date.now(), folderArchived: false }
);

const emit = defineEmits<{
  open: [task: FolderTaskLike];
  'view-files': [task: FolderTaskLike];
  archive: [task: FolderTaskLike];
  rename: [task: FolderTaskLike, title: string];
}>();

const SLOT_LABELS: Record<FolderTaskSlot, string> = {
  running: '运行中',
  error: '最近一轮失败',
  unread: '有未读消息',
  none: ''
};
const slotLabel = computed(() => SLOT_LABELS[props.slot] || '');
const titleText = computed(() => taskTitleOf(props.task));
const rel = computed(() => taskRelTime(props.task?.lastMessageTime, props.now));

function onOpen() {
  if (editing.value) {
    return;
  }
  emit('open', props.task);
}
function onEnter() {
  if (editing.value) {
    return;
  }
  emit('open', props.task);
}

/* ---- 双击重命名（走现有 /conversation/{id}/title 流程，父组件调 renameConversation） ---- */
const editing = ref(false);
const editVal = ref('');
const editRef = ref<HTMLInputElement | null>(null);
function startRename() {
  if (props.task.id === 'tmp') {
    return;
  }
  editing.value = true;
  editVal.value = renameSeed(props.task);
  nextTick(() => editRef.value?.focus());
}
function cancelRename() {
  editing.value = false;
}
function saveRename() {
  if (!editing.value) {
    return;
  }
  const next = editVal.value;
  editing.value = false;
  if (!shouldRename(next, props.task)) {
    return;
  }
  emit('rename', props.task, next.trim());
}

/* ---- 右键菜单（Teleport 到 body、fixed 定位，避免被左栏滚动容器裁掉） ---- */
const ctxMenu = ref<{ left: number; top: number } | null>(null);
const ctxRef = ref<HTMLElement | null>(null);
function openCtxMenu(e: MouseEvent) {
  if (editing.value) {
    return;
  }
  const menuW = 140;
  const menuH = 76;
  const vw = typeof window === 'undefined' ? 0 : window.innerWidth;
  const vh = typeof window === 'undefined' ? 0 : window.innerHeight;
  const left = Math.max(4, Math.min(e.clientX, Math.max(4, vw - menuW - 4)));
  const top = Math.max(4, Math.min(e.clientY, Math.max(4, vh - menuH - 4)));
  ctxMenu.value = { left, top };
}
function closeCtxMenu() {
  ctxMenu.value = null;
}
function onCtxDocDown(e: Event) {
  if (ctxMenu.value && ctxRef.value && e.target instanceof Node && !ctxRef.value.contains(e.target)) {
    closeCtxMenu();
  }
}
function onCtxEsc(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    closeCtxMenu();
  }
}
watch(ctxMenu, (open) => {
  if (typeof document === 'undefined') {
    return;
  }
  if (open) {
    document.addEventListener('pointerdown', onCtxDocDown, true);
    document.addEventListener('keydown', onCtxEsc);
  } else {
    document.removeEventListener('pointerdown', onCtxDocDown, true);
    document.removeEventListener('keydown', onCtxEsc);
  }
});
onBeforeUnmount(() => {
  if (typeof document === 'undefined') {
    return;
  }
  document.removeEventListener('pointerdown', onCtxDocDown, true);
  document.removeEventListener('keydown', onCtxEsc);
});
function ctxArchive() {
  closeCtxMenu();
  emit('archive', props.task);
}
function ctxViewFiles() {
  closeCtxMenu();
  emit('view-files', props.task);
}
</script>

<style lang="scss" scoped>
.ftr {
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  // 右侧给「时间 / 操作」共用的那一列留位：48px 列 + 8px 边距 + 4px 间隔
  padding: 0 60px 0 26px;
  border-radius: var(--dcs-radius-md);
  cursor: pointer;
  font-size: 13px;
  color: var(--dcs-text-primary);

  &:hover {
    background: var(--color-surface-hover, color-mix(in srgb, var(--app-text, #181818) 6%, transparent));
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
  &.on {
    background: var(--color-selected, color-mix(in srgb, var(--app-text, #181818) 9%, transparent));
  }
  &.is-archived {
    color: var(--dcs-text-secondary);
  }
  &:hover .ftr-ops,
  &:focus-within .ftr-ops {
    opacity: 1;
    pointer-events: auto;
  }
  &:hover .ftr-time,
  &:focus-within .ftr-time {
    display: none;
  }
}

.ftr-slot {
  flex: none;
  width: 16px;
  height: 16px;
  display: inline-flex;
  align-items: center;
  justify-content: center;

  &.is-running {
    color: var(--el-color-primary);
    animation: ftr-spin 0.9s linear infinite;
  }
}
@keyframes ftr-spin {
  to {
    transform: rotate(360deg);
  }
}
.ftr-dot {
  display: inline-block;
  border-radius: 999px;
}
.ftr-dot-unread {
  width: 6px;
  height: 6px;
  background: var(--el-color-primary);
}
.ftr-dot-err {
  width: 6px;
  height: 6px;
  background: var(--dcs-color-danger);
}

.ftr-main {
  flex: 1;
  min-width: 0;
}
.ftr-title {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ftr-rename {
  width: 100%;
  font: inherit;
  font-size: 13px;
  border: 1px solid var(--el-color-primary);
  border-radius: var(--dcs-radius-sm);
  padding: 1px 4px;
  color: var(--dcs-text-primary);
  background: var(--dcs-bg-card);
  outline: none;
}
/* 右侧一列（绝对定位，不占行内宽度）：平时放相对时间，悬停 / 聚焦 / 触屏换成两个操作 */
.ftr-tail {
  position: absolute;
  top: 0;
  right: 8px;
  bottom: 0;
  width: 48px;
  display: flex;
  align-items: center;
  justify-content: flex-end;
}
.ftr-time {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  font-size: 12px;
  color: var(--dcs-text-placeholder);
  font-variant-numeric: tabular-nums;
}
.ftr-ops {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 48px;
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 0;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.12s;
}
.ftr-op {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--color-hover, var(--el-fill-color-light));
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}
/* 触屏（无 hover）：行高 ≥40px、操作常显 */
@media (hover: none) {
  .ftr {
    min-height: 40px;
  }
  .ftr-ops {
    opacity: 1;
    pointer-events: auto;
  }
  .ftr-time {
    display: none;
  }
}
</style>

<style lang="scss">
/* Teleport 到 body 的右键菜单（无 scoped 属性可挂） */
.ftr-ctx {
  position: fixed;
  z-index: 3000;
  min-width: 132px;
  padding: 4px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-md);
  background: var(--color-menu, var(--dcs-bg-card));
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.ftr-ctx .ftr-mi {
  display: block;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.ftr-ctx .ftr-mi:hover {
  background: var(--color-menu-hover, var(--el-fill-color-light));
}
</style>
