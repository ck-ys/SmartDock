<template>
  <div
    ref="rowRef"
    class="fpr"
    :class="{ 'is-expanded': expanded, 'is-archived': folder.archived, 'is-pinned': folder.pinned, 'menu-open': menuOpen }"
    @mouseenter="onHoverIn"
    @mouseleave="emit('hover-leave')"
  >
    <button
      type="button"
      class="fpr-main"
      :aria-expanded="expanded"
      :aria-label="folder.pinned ? `${folder.name}（已置顶）` : undefined"
      @click="emit('toggle')"
      @focus="onFocusIn"
      @blur="emit('focus-out')"
    >
      <!-- 图标位：置顶项目在悬停 / 聚焦 / 菜单打开时换成图钉（板上原话「置顶项目 hover 图标换图钉」）。
           不放原生 title：完整项目名由信息卡（悬停约 300ms）显示，系统提示会叠在卡片上 -->
      <span class="fpr-ico">
        <span class="fpr-ico-main"><ProjectIcon :icon="folder.icon ?? null" :size="16" /></span>
        <span v-if="folder.pinned" class="fpr-ico-pin" aria-hidden="true"><IconSpan name="map-pin" :size="14" /></span>
      </span>
      <span class="fpr-name">{{ folder.name }}</span>
      <span v-if="unread && !expanded" class="fpr-unread" role="img" aria-label="有未读任务" />
      <span v-if="upload" class="fpr-up">{{ upload.label }}</span>
    </button>

    <!-- 固定槽位三操作：… 更多 / 查看文件 / 新建任务（没有上传按钮）；切换只变透明度，不引起文字抖动。
         归档项目只读：新建任务点了没反应并说明原因（后端对归档项目 403，不给死按钮） -->
    <span class="fpr-ops">
      <button
        ref="moreBtnRef"
        type="button"
        class="fpr-op"
        title="更多"
        aria-label="更多项目操作"
        aria-haspopup="menu"
        :aria-expanded="menuOpen"
        @click.stop="toggleMenu"
        @dblclick.stop
      >
        <IconSpan name="ellipsis" :size="14" />
      </button>
      <button
        type="button"
        class="fpr-op"
        title="查看文件"
        aria-label="查看文件"
        @click.stop="emit('view-files', folder)"
        @dblclick.stop
      >
        <IconSpan name="panel-right-open" :size="14" />
      </button>
      <button
        type="button"
        class="fpr-op"
        :class="{ 'is-off': locked }"
        :title="locked ? ARCHIVED_NEW_TASK_HINT : '新建任务'"
        :aria-label="locked ? ARCHIVED_NEW_TASK_HINT : '新建任务'"
        :aria-disabled="locked ? 'true' : undefined"
        @click.stop="!locked && emit('new-task', folder)"
        @dblclick.stop
      >
        <IconSpan name="message-circle-plus" :size="14" />
      </button>
    </span>

    <!-- 触屏没有悬停：置顶项目在行尾常显一个图钉（有悬停的设备靠上面的行首图标换图钉表达） -->
    <span v-if="folder.pinned" class="fpr-pin" role="img" aria-label="已置顶">
      <IconSpan name="map-pin" :size="14" />
    </span>

    <!-- 上传进度细条：贴着行底边，不改变行高 -->
    <span v-if="upload" class="fpr-upbar" aria-hidden="true">
      <i :style="{ width: upload.percent + '%' }" />
    </span>

    <!-- 项目行菜单：Teleport 到 body、fixed 定位（旧菜单被左栏滚动容器裁剪） -->
    <Teleport to="body">
      <div
        v-if="menuOpen"
        ref="menuRef"
        class="fpr-menu"
        role="menu"
        :aria-label="`项目操作 · ${folder.name}`"
        :style="{ left: menuPos.left + 'px', top: menuPos.top + 'px' }"
        @click.stop
        @keydown="onMenuKeydown"
      >
        <button type="button" role="menuitem" class="fpr-mi" @click="pick('change-icon')">更改项目图标</button>
        <button type="button" role="menuitem" class="fpr-mi" @click="pick('rename')">重命名</button>
        <button type="button" role="menuitem" class="fpr-mi" :class="{ 'is-off': folder.archived }" :aria-disabled="folder.archived ? 'true' : undefined" :title="folder.archived ? ARCHIVED_UPLOAD_HINT : undefined" @click="pick('upload-folder')">上传文件夹</button>
        <button type="button" role="menuitem" class="fpr-mi" @click="pick('toggle-pin')">
          {{ folder.pinned ? '取消置顶' : '置顶' }}
        </button>
        <button type="button" role="menuitem" class="fpr-mi" @click="pick('toggle-archive')">
          {{ folder.archived ? '恢复' : '归档' }}
        </button>
      </div>
    </Teleport>
  </div>
</template>

<script lang="ts">
/**
 * 左栏项目行（项目工作区 F3 / 契约 §5.4，FE-3，2026-12-20）。
 *
 * 32px 高、圆角 8px、hover 灰底、无选中底色；ProjectIcon 16px + 单行截断名称。
 * 点击主区域 = 展开 / 折叠该项目的任务（不是选中项目）；悬停 / 聚焦 / 菜单打开 / 触屏时
 * 显示固定槽位三操作（… 更多 / 查看文件 / 新建任务）；「… 更多」菜单 Teleport 到 body。
 * 归档项目只读：恢复走「…」菜单；「新建任务」「上传文件夹」点了没反应并说明原因。
 * 纯函数（fixed 菜单定位、上传进度文案）放普通 script 便于 node 单测。
 */
import type { AssistantFolderVo } from '@/api/smartdock/assistant/folder';

/** 归档项目只读：这两个入口后端会 403，界面上说明原因而不是给死按钮 */
export const ARCHIVED_NEW_TASK_HINT = '项目已归档，恢复后可新建任务';
export const ARCHIVED_UPLOAD_HINT = '项目已归档，恢复后可上传';

export interface AnchorRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
  width: number;
  height: number;
}

/** fixed 菜单定位：贴在触发按钮下方，放不下翻到上方，左右夹在视口内 */
export function placeFixedMenu(
  anchor: Pick<AnchorRect, 'left' | 'top' | 'bottom'>,
  viewport: { width: number; height: number },
  size: { width: number; height: number }
): { left: number; top: number } {
  const gap = 4;
  const left = Math.max(gap, Math.min(anchor.left, Math.max(gap, viewport.width - size.width - gap)));
  let top = anchor.bottom + gap;
  if (top + size.height > viewport.height - gap) {
    const above = anchor.top - gap - size.height;
    top = above >= gap ? above : Math.max(gap, viewport.height - size.height - gap);
  }
  return { left, top };
}

export interface ProjectUploadBatchLike {
  status: string;
  done: number;
  total: number;
  percent: number;
}

/** 项目行上传进度：只在排队 / 上传中显示「上传中 2/3」+ 百分比；其它状态不显示 */
export function projectUploadView(
  batch: ProjectUploadBatchLike | null | undefined
): { label: string; percent: number } | null {
  if (!batch) {
    return null;
  }
  if (batch.status !== 'uploading' && batch.status !== 'queued') {
    return null;
  }
  const done = Math.max(0, Number(batch.done) || 0);
  const total = Math.max(0, Number(batch.total) || 0);
  const percent = Math.max(0, Math.min(100, Math.round(Number(batch.percent) || 0)));
  return { label: `上传中 ${done}/${total}`, percent };
}
</script>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';
import ProjectIcon from './ProjectIcon.vue';

const props = withDefaults(
  defineProps<{
    folder: AssistantFolderVo;
    expanded?: boolean;
    unread?: boolean;
    upload?: { label: string; percent: number } | null;
  }>(),
  { expanded: false, unread: false, upload: null }
);

const emit = defineEmits<{
  toggle: [];
  'view-files': [folder: AssistantFolderVo];
  'new-task': [folder: AssistantFolderVo];
  'change-icon': [folder: AssistantFolderVo];
  rename: [folder: AssistantFolderVo];
  'upload-folder': [folder: AssistantFolderVo];
  'set-pin': [folder: AssistantFolderVo, pinned: boolean];
  'set-archived': [folder: AssistantFolderVo, archived: boolean];
  'hover-in': [rect: AnchorRect];
  'hover-leave': [];
  'focus-in': [rect: AnchorRect];
  'focus-out': [];
  /** 「…」菜单打开了：父组件据此关掉信息卡（两层浮层不叠在一起） */
  'menu-open': [];
}>();

const rowRef = ref<HTMLElement | null>(null);
/** 归档项目只读：行上的新建任务按钮置灰 */
const locked = computed(() => props.folder.archived === true);

function rectNow(): AnchorRect {
  const el = rowRef.value;
  if (!el || typeof el.getBoundingClientRect !== 'function') {
    return { left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 };
  }
  const r = el.getBoundingClientRect();
  return { left: r.left, top: r.top, right: r.right, bottom: r.bottom, width: r.width, height: r.height };
}
// 菜单开着时不再触发信息卡（菜单就贴在行右侧，卡片会和它叠在一起）
function onHoverIn() {
  if (menuOpen.value) {
    return;
  }
  emit('hover-in', rectNow());
}
function onFocusIn() {
  if (menuOpen.value) {
    return;
  }
  emit('focus-in', rectNow());
}

/* ---- 更多菜单（Teleport 到 body、fixed 定位） ---- */
const menuOpen = ref(false);
const menuPos = ref({ left: 0, top: 0 });
const moreBtnRef = ref<HTMLButtonElement | null>(null);
const menuRef = ref<HTMLElement | null>(null);

function positionMenu() {
  const btn = moreBtnRef.value;
  if (!btn) {
    return;
  }
  const r = btn.getBoundingClientRect();
  const vw = typeof window === 'undefined' ? 0 : window.innerWidth;
  const vh = typeof window === 'undefined' ? 0 : window.innerHeight;
  menuPos.value = placeFixedMenu(r, { width: vw, height: vh }, { width: 160, height: 172 });
}
function openMenu() {
  positionMenu();
  menuOpen.value = true;
  emit('menu-open');
  nextTick(() => menuRef.value?.querySelector<HTMLButtonElement>('button')?.focus());
}
function closeMenu(restoreFocus = false) {
  if (!menuOpen.value) {
    return;
  }
  menuOpen.value = false;
  if (restoreFocus) {
    moreBtnRef.value?.focus();
  }
}
function toggleMenu() {
  if (menuOpen.value) {
    closeMenu();
  } else {
    openMenu();
  }
}
function onDocDown(e: Event) {
  if (!menuOpen.value) {
    return;
  }
  if (e.target instanceof Node && menuRef.value?.contains(e.target)) {
    return;
  }
  if (e.target instanceof Node && moreBtnRef.value?.contains(e.target)) {
    return;
  }
  closeMenu();
}
function onDocKey(e: KeyboardEvent) {
  if (e.key !== 'Escape' || !menuOpen.value) {
    return;
  }
  // Q5-1 D16：捕获阶段先吃掉 Esc——只关最上层项目菜单并回焦，不再传给页面 Esc 分层（避免顺带停流 / 关别的层）
  e.preventDefault();
  e.stopPropagation();
  closeMenu(true);
}
/** Q5-1 D16：菜单内按键由最内层消费；Esc 关菜单并把焦点还给「更多」按钮 */
function onMenuKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    e.preventDefault();
    e.stopPropagation();
    closeMenu(true);
    return;
  }
  e.stopPropagation();
}
watch(menuOpen, (open) => {
  if (typeof document === 'undefined') {
    return;
  }
  if (open) {
    document.addEventListener('pointerdown', onDocDown, true);
    document.addEventListener('keydown', onDocKey, true);
  } else {
    document.removeEventListener('pointerdown', onDocDown, true);
    document.removeEventListener('keydown', onDocKey, true);
  }
});
onBeforeUnmount(() => {
  if (typeof document === 'undefined') {
    return;
  }
  document.removeEventListener('pointerdown', onDocDown, true);
  document.removeEventListener('keydown', onDocKey, true);
});

function pick(action: 'change-icon' | 'rename' | 'upload-folder' | 'toggle-pin' | 'toggle-archive') {
  closeMenu();
  const f = props.folder;
  // 归档项目只读：上传会被后端 403，这里直接不发
  if (action === 'upload-folder' && f.archived === true) {
    return;
  }
  switch (action) {
    case 'change-icon':
      emit('change-icon', f);
      return;
    case 'rename':
      emit('rename', f);
      return;
    case 'upload-folder':
      emit('upload-folder', f);
      return;
    case 'toggle-pin':
      emit('set-pin', f, f.pinned !== true);
      return;
    case 'toggle-archive':
      emit('set-archived', f, f.archived !== true);
      return;
  }
}
</script>

<style lang="scss" scoped>
.fpr {
  position: relative;
  display: flex;
  align-items: center;
  gap: 2px;
  height: 32px;
  padding: 0 4px 0 8px;
  border-radius: var(--dcs-radius-md);
  cursor: pointer;

  &:hover {
    background: var(--color-surface-hover, var(--el-fill-color-light));
  }
  &:focus-within {
    background: var(--color-surface-hover, var(--el-fill-color-light));
  }
  &.menu-open {
    background: var(--color-surface-hover, var(--el-fill-color-light));
  }
  &:hover .fpr-ops,
  &:focus-within .fpr-ops,
  &.menu-open .fpr-ops {
    opacity: 1;
    pointer-events: auto;
  }
  /* 置顶项目：悬停 / 聚焦 / 菜单打开时，行首图标换成图钉 */
  &.is-pinned:hover,
  &.is-pinned:focus-within,
  &.is-pinned.menu-open {
    .fpr-ico-main {
      opacity: 0;
    }
    .fpr-ico-pin {
      opacity: 1;
    }
  }
  &.is-archived {
    color: var(--dcs-text-secondary);
  }
}

/* 图标位（16px）：项目图标与图钉叠在同一格，靠透明度切换，不占额外宽度 */
.fpr-ico {
  position: relative;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
}
.fpr-ico-main {
  display: inline-flex;
  transition: opacity 0.12s;
}
.fpr-ico-pin {
  position: absolute;
  inset: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  color: var(--dcs-text-secondary);
  transition: opacity 0.12s;
}

.fpr-main {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 6px;
  height: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font-family: inherit;
  font-size: 14px;
  text-align: left;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
    border-radius: var(--dcs-radius-md);
  }
}
.fpr-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-primary);
}
.fpr-unread {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--el-color-primary);
}
.fpr-up {
  flex: none;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
/* 固定宽度的操作槽：切换只变透明度，不引起文字抖动 */
.fpr-ops {
  flex: none;
  width: 72px;
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 0;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.12s;
}
.fpr-op {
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
/* 归档项目只读：入口置灰、点了没反应；悬停仍显示原因 */
.fpr-op.is-off {
  opacity: 0.45;
  cursor: not-allowed;

  &:hover {
    background: transparent;
    color: var(--dcs-text-secondary);
  }
}
/* 行尾图钉：只在触屏（没有悬停）常显；有悬停的设备用行首图标换图钉表达 */
.fpr-pin {
  flex: none;
  display: none;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  color: var(--dcs-text-secondary);
}
.fpr-upbar {
  position: absolute;
  left: 8px;
  right: 8px;
  bottom: 2px;
  height: 2px;
  border-radius: var(--dcs-radius-xs);
  background: var(--dcs-border-color-lighter);
  overflow: hidden;
  pointer-events: none;

  i {
    display: block;
    height: 100%;
    background: var(--el-color-primary);
    border-radius: var(--dcs-radius-xs);
    transition: width 0.16s;
  }
}

/* 触屏（无 hover）：行高 ≥40px、操作常显 */
@media (hover: none) {
  .fpr {
    height: 40px;
  }
  .fpr-ops {
    opacity: 1;
    pointer-events: auto;
  }
  .fpr-pin {
    display: inline-flex;
  }
}
</style>

<style lang="scss">
/* Teleport 到 body 的项目菜单（无 scoped 属性可挂） */
.fpr-menu {
  position: fixed;
  z-index: 3000;
  min-width: 152px;
  padding: 4px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-md);
  background: var(--color-menu, var(--dcs-bg-card));
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.fpr-menu .fpr-mi {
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
.fpr-menu .fpr-mi:hover {
  background: var(--color-menu-hover, var(--el-fill-color-light));
}
/* 归档项目只读：菜单项置灰、点了没反应；悬停仍显示原因 */
.fpr-menu .fpr-mi.is-off {
  opacity: 0.45;
  cursor: not-allowed;

  &:hover {
    background: transparent;
  }
}
.fpr-menu .fpr-mi:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}
</style>
