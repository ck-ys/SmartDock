<template>
  <Teleport to="body">
    <div
      v-if="visible"
      ref="menuRef"
      class="fpm"
      :class="[`is-${position.placement}`]"
      :style="position.style"
      role="menu"
      aria-label="选择项目"
      @keydown.esc.stop.prevent="closeAndFocus"
    >
      <div class="fpm-search">
        <IconSpan name="search" :size="14" />
        <input
          ref="searchRef"
          class="fpm-search-in"
          type="text"
          :value="query"
          placeholder="搜索项目"
          aria-label="搜索项目"
          autocomplete="off"
          @input="onQueryInput"
          @keydown.stop="onSearchKeydown"
        />
      </div>

      <div class="fpm-body">
        <div v-if="error" class="fpm-error" role="alert">
          <span class="fpm-error-text">{{ error }}</span>
          <button type="button" class="fpm-link" @click="emit('retry')">重试</button>
        </div>

        <div v-if="loading && !folders.length" class="fpm-empty">正在读取项目…</div>
        <template v-else>
          <div class="fpm-group-title">在已有项目里新开任务</div>
          <template v-if="rows.length">
            <button
              v-for="(row, i) in rows"
              :key="String(row.folder.id)"
              type="button"
              class="fpm-row"
              :class="{ on: row.checked, disabled: row.disabled, active: isActiveRow(i) }"
              role="menuitem"
              :aria-checked="row.checked"
              :aria-disabled="row.disabled ? 'true' : undefined"
              :disabled="row.disabled"
              tabindex="-1"
              @click="pickRow(row)"
            >
              <ProjectIcon :icon="row.folder.icon ?? null" :size="16" />
              <span class="fpm-name" :title="row.folder.name">{{ row.folder.name }}</span>
              <span class="fpm-count">{{ row.folder.taskCount ?? 0 }} 个任务</span>
              <span v-if="row.disabled" class="fpm-reason">{{ row.reason }}</span>
              <IconSpan v-else-if="row.checked" name="check" :size="14" class="fpm-check" />
            </button>
          </template>
          <div v-else-if="query.trim()" class="fpm-empty">
            <span>没有匹配的项目，试试清空搜索</span>
            <button type="button" class="fpm-link" @click="emit('update:query', '')">清空搜索</button>
          </div>
        </template>

        <button
          type="button"
          class="fpm-row fpm-none"
          :class="{ on: noneChecked, active: activeNav?.kind === 'none' }"
          role="menuitem"
          :aria-checked="noneChecked"
          tabindex="-1"
          @click="pickNone"
        >
          <span class="fpm-name">不在项目中工作（只提问）</span>
          <IconSpan v-if="noneChecked" name="check" :size="14" class="fpm-check" />
        </button>
      </div>

      <div class="fpm-foot">
        <button
          type="button"
          class="fpm-upload"
          :class="{ active: activeNav?.kind === 'upload' }"
          role="menuitem"
          tabindex="-1"
          @click="pickUpload"
        >
          上传文件夹，创建项目并新开任务…
        </button>
        <p class="fpm-note">只传副本，原目录不变 · 配额上限 50 MB</p>
      </div>
    </div>
  </Teleport>
</template>

<script lang="ts">
/**
 * 选择项目菜单的纯逻辑（项目工作区 F2，契约 §9）。
 *
 * 组件本身是展示件：列表 / 当前项 / 搜索词都从 props 来，选择结果通过 emits 交回
 * Composer。筛选、不可用原因、位置翻转、键盘目标都在这里算，方便单测。
 */
export const PICKER_MENU_WIDTH_CSS = 'min(300px, 100vw - 16px)';
export const PICKER_MENU_MAX_HEIGHT_CSS = 'min(420px, calc(100vh - 160px))';

export interface PickerFolder {
  id: number | string;
  name: string;
  icon?: string | null;
  pinned?: boolean;
  archived: boolean;
  taskCount: number;
}

export interface PickerRow<T extends PickerFolder = PickerFolder> {
  folder: T;
  checked: boolean;
  disabled: boolean;
  reason: string;
}

export interface PickerAnchorRect {
  left: number;
  top: number;
  bottom: number;
}

export interface PickerViewport {
  width: number;
  height: number;
}

export interface PickerPosition {
  placement: 'below' | 'above' | 'sheet';
  style: Record<string, string>;
}

export type PickerNavTarget =
  | { kind: 'row'; rowIndex: number }
  | { kind: 'none' }
  | { kind: 'upload' };

function idKey(id: number | string | null | undefined): string | null {
  if (id === null || id === undefined) {
    return null;
  }
  const s = String(id).trim();
  return s === '' ? null : s;
}

/** 过滤 + 分组：未归档在前（保持后端顺序），归档在后且不可点，原因「已归档」；只按项目名搜索 */
export function pickerRows<T extends PickerFolder>(
  folders: readonly T[] | null | undefined,
  query: string,
  draftFolderId: string | null | undefined
): PickerRow<T>[] {
  const kw = String(query ?? '').trim().toLowerCase();
  const draftKey = idKey(draftFolderId);
  const list = Array.isArray(folders) ? folders : [];
  const matched = kw ? list.filter((f) => String(f.name ?? '').toLowerCase().includes(kw)) : list;
  const active: PickerRow<T>[] = [];
  const archived: PickerRow<T>[] = [];
  for (const folder of matched) {
    const isArchived = folder.archived === true;
    const row: PickerRow<T> = {
      folder,
      checked: !isArchived && draftKey !== null && idKey(folder.id) === draftKey,
      disabled: isArchived,
      reason: isArchived ? '已归档' : ''
    };
    if (isArchived) {
      archived.push(row);
    } else {
      active.push(row);
    }
  }
  return [...active, ...archived];
}

/** 空白草稿默认勾选「不在项目中工作（只提问）」；选了项目后不勾 */
export function pickerNoneChecked(draftFolderId: string | null | undefined): boolean {
  return idKey(draftFolderId) === null;
}

/** 键盘导航顺序：可点的项目行（跳过归档）→ 不在项目中工作 → 上传文件夹 */
export function pickerNavTargets<T extends PickerFolder>(rows: readonly PickerRow<T>[]): PickerNavTarget[] {
  const out: PickerNavTarget[] = [];
  rows.forEach((row, rowIndex) => {
    if (!row.disabled) {
      out.push({ kind: 'row', rowIndex });
    }
  });
  out.push({ kind: 'none' });
  out.push({ kind: 'upload' });
  return out;
}

/** ↑↓ 循环移动；current < 0 时按方向落到首 / 尾 */
export function movePickerIndex(current: number, delta: number, total: number): number {
  if (total <= 0) {
    return -1;
  }
  if (current < 0) {
    return delta > 0 ? 0 : total - 1;
  }
  return (((current + delta) % total) + total) % total;
}

/**
 * 浮层位置：390 / 窄屏（≤640）贴底全宽；否则浮在触发按钮下方，下方空间不够向上翻。
 * 返回的内联样式放 left / top 或 bottom / width；宽度上限由 CSS 的 min() 兜底。
 * 高度：CSS 的 min(420px, 100vh - 160px) 只看整屏多高，不看触发按钮在哪——上下都放不下一整张时
 * （矮窗口里按钮在屏幕中部）再按所选方向的实际可用空间写 maxHeight，否则底部上传动作会被视口裁掉。
 */
export function placePickerMenu(
  anchor: PickerAnchorRect | null,
  viewport: PickerViewport,
  desiredHeight = 420
): PickerPosition {
  if (!anchor || viewport.width <= 640) {
    return { placement: 'sheet', style: {} };
  }
  const margin = 8;
  const gap = 6;
  const width = Math.min(300, Math.max(0, viewport.width - 16));
  const left = Math.max(margin, Math.min(anchor.left, viewport.width - width - margin));
  const cap = Math.min(desiredHeight, Math.max(0, viewport.height - 160));
  const spaceBelow = viewport.height - anchor.bottom - margin - gap;
  const spaceAbove = anchor.top - margin - gap;
  const clamp = (space: number): Record<string, string> =>
    space < cap ? { maxHeight: `${Math.max(0, Math.floor(space))}px` } : {};
  if (spaceBelow >= cap || spaceBelow >= spaceAbove) {
    return {
      placement: 'below',
      style: { left: `${left}px`, top: `${anchor.bottom + gap}px`, width: `${width}px`, ...clamp(spaceBelow) }
    };
  }
  return {
    placement: 'above',
    style: {
      left: `${left}px`,
      bottom: `${viewport.height - anchor.top + gap}px`,
      width: `${width}px`,
      ...clamp(spaceAbove)
    }
  };
}
</script>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';
import ProjectIcon from './ProjectIcon.vue';

const props = withDefaults(
  defineProps<{
    visible: boolean;
    anchor?: HTMLElement | null;
    folders?: PickerFolder[];
    loaded?: boolean;
    loading?: boolean;
    error?: string | null;
    draftFolderId?: string | null;
    query?: string;
  }>(),
  {
    anchor: null,
    folders: () => [],
    loaded: false,
    loading: false,
    error: null,
    draftFolderId: null,
    query: ''
  }
);

const emit = defineEmits<{
  'update:query': [value: string];
  pick: [folderId: string | null];
  upload: [];
  close: [];
  retry: [];
}>();

const menuRef = ref<HTMLElement | null>(null);
const searchRef = ref<HTMLInputElement | null>(null);
const activeIndex = ref(0);
const position = ref<PickerPosition>({ placement: 'below', style: {} });

const rows = computed(() => pickerRows(props.folders, props.query, props.draftFolderId));
const navTargets = computed(() => pickerNavTargets(rows.value));
const activeNav = computed<PickerNavTarget | null>(() => navTargets.value[activeIndex.value] ?? null);
const noneChecked = computed(() => pickerNoneChecked(props.draftFolderId));

function isActiveRow(i: number): boolean {
  return activeNav.value?.kind === 'row' && activeNav.value.rowIndex === i;
}

function updatePosition(): void {
  if (!props.visible || typeof window === 'undefined') {
    return;
  }
  const rect = props.anchor?.getBoundingClientRect();
  position.value = placePickerMenu(
    rect ? { left: rect.left, top: rect.top, bottom: rect.bottom } : null,
    { width: window.innerWidth, height: window.innerHeight }
  );
}

function onDocMousedown(e: MouseEvent): void {
  if (!props.visible) {
    return;
  }
  const target = e.target as Node | null;
  if (target && menuRef.value?.contains(target)) {
    return;
  }
  if (target && props.anchor?.contains(target)) {
    return;
  }
  emit('close');
}

function bindGlobal(): void {
  if (typeof document === 'undefined') {
    return;
  }
  document.addEventListener('mousedown', onDocMousedown, true);
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', updatePosition);
    window.addEventListener('scroll', updatePosition, true);
  }
}

function unbindGlobal(): void {
  if (typeof document !== 'undefined') {
    document.removeEventListener('mousedown', onDocMousedown, true);
  }
  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', updatePosition);
    window.removeEventListener('scroll', updatePosition, true);
  }
}

watch(
  () => props.visible,
  async (open) => {
    if (open) {
      bindGlobal();
      activeIndex.value = 0;
      await nextTick();
      updatePosition();
      searchRef.value?.focus();
    } else {
      unbindGlobal();
    }
  },
  { immediate: true }
);

watch(
  () => props.anchor,
  () => {
    if (props.visible) {
      updatePosition();
    }
  }
);

watch(
  () => props.query,
  () => {
    activeIndex.value = navTargets.value.length > 0 ? 0 : -1;
  }
);

watch(
  () => rows.value.length,
  () => {
    if (activeIndex.value >= navTargets.value.length) {
      activeIndex.value = navTargets.value.length > 0 ? 0 : -1;
    }
  }
);

onBeforeUnmount(unbindGlobal);

function closeAndFocus(): void {
  emit('close');
  void nextTick(() => {
    props.anchor?.focus?.();
  });
}

function onQueryInput(e: Event): void {
  emit('update:query', (e.target as HTMLInputElement).value);
}

function moveActive(delta: number): void {
  const total = navTargets.value.length;
  if (total <= 0) {
    return;
  }
  activeIndex.value = movePickerIndex(activeIndex.value, delta, total);
}

function pickRow(row: PickerRow): void {
  if (row.disabled) {
    return;
  }
  emit('pick', String(row.folder.id));
}

function pickNone(): void {
  emit('pick', null);
}

function pickUpload(): void {
  emit('upload');
  emit('pick', null);
}

function confirmActive(): void {
  const nav = activeNav.value;
  if (!nav) {
    return;
  }
  if (nav.kind === 'row') {
    const row = rows.value[nav.rowIndex];
    if (row && !row.disabled) {
      pickRow(row);
    }
    return;
  }
  if (nav.kind === 'none') {
    pickNone();
    return;
  }
  pickUpload();
}

function onSearchKeydown(e: KeyboardEvent): void {
  if (e.isComposing) {
    return;
  }
  if (e.key === 'ArrowDown') {
    e.preventDefault();
    moveActive(1);
  } else if (e.key === 'ArrowUp') {
    e.preventDefault();
    moveActive(-1);
  } else if (e.key === 'Enter') {
    e.preventDefault();
    confirmActive();
  } else if (e.key === 'Escape') {
    e.preventDefault();
    closeAndFocus();
  }
}
</script>

<style lang="scss" scoped>
.fpm {
  position: fixed;
  z-index: 3210;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  width: min(300px, 100vw - 16px);
  max-height: min(420px, calc(100vh - 160px));
  background: var(--el-bg-color-overlay);
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-lg);
  box-shadow: var(--el-box-shadow-light);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  overflow: hidden;
}

.fpm.is-sheet {
  left: 0;
  right: 0;
  bottom: 0;
  width: 100%;
  border-top-left-radius: var(--dcs-radius-lg);
  border-top-right-radius: var(--dcs-radius-lg);
  border-bottom-left-radius: 0;
  border-bottom-right-radius: 0;
  border-left: none;
  border-right: none;
  border-bottom: none;
}

.fpm-search {
  flex: none;
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  padding: var(--dcs-space-sm) var(--dcs-space-md);
  border-bottom: 1px solid var(--dcs-border-color-lighter);
  color: var(--dcs-text-secondary);
}

.fpm-search-in {
  flex: 1 1 auto;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}

.fpm-search-in::placeholder {
  color: var(--dcs-text-placeholder);
}

.fpm-body {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: var(--dcs-space-xs) 0;
}

.fpm-group-title {
  padding: var(--dcs-space-xs) var(--dcs-space-md);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fpm-row {
  box-sizing: border-box;
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  width: 100%;
  min-height: 36px;
  padding: 8px var(--dcs-space-md);
  border: 0;
  background: transparent;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  text-align: left;
  cursor: pointer;
}

.fpm-row:hover:not(:disabled),
.fpm-row.active {
  background: var(--dcs-bg-fill-light);
}

.fpm-row.disabled {
  cursor: not-allowed;
  color: var(--dcs-text-placeholder);
}

.fpm-name {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.fpm-count {
  flex: none;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}

.fpm-reason {
  flex: none;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
}

.fpm-check {
  flex: none;
  color: var(--dcs-color-primary);
}

.fpm-none {
  margin-top: var(--dcs-space-xs);
  border-top: 1px solid var(--dcs-border-color-lighter);
}

.fpm-empty {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--dcs-space-xs);
  padding: var(--dcs-space-md);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}

.fpm-error {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  padding: var(--dcs-space-sm) var(--dcs-space-md);
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.fpm-error-text {
  flex: 1 1 auto;
  min-width: 0;
  overflow-wrap: anywhere;
}

.fpm-link {
  flex: none;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--dcs-color-primary);
  font-size: inherit;
  line-height: inherit;
  cursor: pointer;
}

.fpm-foot {
  flex: none;
  padding: var(--dcs-space-xs) 0;
  border-top: 1px solid var(--dcs-border-color-lighter);
  background: var(--el-bg-color-overlay);
}

.fpm-upload {
  box-sizing: border-box;
  width: 100%;
  min-height: 36px;
  padding: 8px var(--dcs-space-md);
  border: 0;
  background: transparent;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  text-align: left;
  cursor: pointer;
}

.fpm-upload:hover,
.fpm-upload.active {
  background: var(--dcs-bg-fill-light);
}

.fpm-note {
  margin: 0;
  padding: 4px var(--dcs-space-md) 6px;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

@media (max-width: 640px) {
  .fpm-row,
  .fpm-upload {
    min-height: 44px;
  }
}
</style>
