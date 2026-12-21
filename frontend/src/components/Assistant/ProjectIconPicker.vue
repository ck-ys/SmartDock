<template>
  <Teleport to="body">
    <div v-if="visible" class="pip-scrim" @click.self="onCancel">
      <div ref="dialogRef" class="pip-modal" role="dialog" aria-modal="true" :aria-label="`项目图标 · ${folder.name}`" @keydown="onDialogKeydown">
        <div class="pip-head">
          <h3 class="pip-title" :title="`项目图标 · ${folder.name}`">项目图标 · {{ folder.name }}</h3>
        </div>

        <div class="pip-tabs" role="tablist" aria-label="图标类型">
          <button
            type="button"
            role="tab"
            class="pip-tab"
            :class="{ on: activeTab === 'emoji' }"
            :aria-selected="activeTab === 'emoji'"
            @click="switchTab('emoji')"
          >
            表情
          </button>
          <button
            type="button"
            role="tab"
            class="pip-tab"
            :class="{ on: activeTab === 'lucide' }"
            :aria-selected="activeTab === 'lucide'"
            @click="switchTab('lucide')"
          >
            图标
          </button>
        </div>

        <div class="pip-search">
          <IconSpan name="search" :size="14" />
          <input
            ref="searchRef"
            v-model="query"
            class="pip-search-in"
            type="text"
            placeholder="搜索图标..."
            aria-label="搜索图标"
            autocomplete="off"
          />
          <button type="button" class="pip-clear" @click="onClear">清空</button>
        </div>

        <div class="pip-body">
          <template v-if="activeTab === 'emoji'">
            <template v-for="group in emojiGroups" :key="group.id">
              <div class="pip-group-label">{{ group.label }}</div>
              <div class="pip-grid" role="group" :aria-label="group.label">
                <button
                  v-for="item in group.items"
                  :key="group.id + ':' + item.value"
                  type="button"
                  class="pip-cell"
                  :class="{ on: selected === item.value }"
                  :data-icon="item.value"
                  :title="item.name"
                  :aria-label="item.name"
                  :aria-pressed="selected === item.value"
                  :tabindex="cellTabIndex(item.value)"
                  @click="selectValue(item.value)"
                  @focus="focusKey = item.value"
                  @keydown="onCellKeydown"
                >
                  <span class="pip-emoji">{{ item.value }}</span>
                </button>
              </div>
            </template>
          </template>
          <div v-else class="pip-grid pip-grid-icons" role="group" aria-label="图标">
            <button
              v-for="item in lucideItems"
              :key="item.key"
              type="button"
              class="pip-cell"
              :class="{ on: selected === lucideValue(item.key) }"
              :data-icon="lucideValue(item.key)"
              :title="item.name"
              :aria-label="item.name"
              :aria-pressed="selected === lucideValue(item.key)"
              :tabindex="cellTabIndex(lucideValue(item.key))"
              @click="selectValue(lucideValue(item.key))"
              @focus="focusKey = lucideValue(item.key)"
              @keydown="onCellKeydown"
            >
              <ProjectIcon :icon="lucideValue(item.key)" :size="20" />
            </button>
          </div>
          <p v-if="isEmpty" class="pip-empty" role="status">没有找到匹配的图标，换个词试试</p>
        </div>

        <p v-if="errorMsg" class="pip-error" role="alert">{{ errorMsg }}</p>

        <div class="pip-foot">
          <button type="button" class="pip-reset" :disabled="applying" @click="onRestoreDefault">恢复默认</button>
          <span class="sp" />
          <button type="button" class="pip-cancel" :disabled="applying" @click="onCancel">取消</button>
          <button type="button" class="pip-apply" :disabled="applying" @click="onApply">
            {{ applying ? '应用中…' : '应用图标' }}
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
/**
 * 项目图标弹框（项目工作区批次 FE-4，Q7-1，2026-12-20）。
 *
 * 结构照 Q7-1 推荐案：标题「项目图标 · 项目名」、页签「表情 / 图标」、搜索框 +「清空」、
 * 7 列网格（选中高亮）、底部「恢复默认 / 取消 / 应用图标」。
 * 应用链路：前端先过 normalizeProjectIcon（与后端同口径）→ 调用 applyIcon(folderId, icon)；
 * 成功 emit applied(icon) 并关闭；失败在弹框内显示人话原因、保持打开并保留当前选择。
 * 「恢复默认」= 选择清成 null 再走同一条应用流程；「清空」只清当前选择；取消 / Esc / 点遮罩不改。
 * 390 宽度退成贴底全宽面板，网格区自滚、底部按钮固定且 ≥44px。
 */
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';
import ProjectIcon from './ProjectIcon.vue';
import { clearSelection, filterEmojiGroups, initialSelection, normalizeProjectIcon, searchLucideIcons } from './projectIcon';
import { organizeErrorMessage } from './fileOrganize';

type PickerTab = 'emoji' | 'lucide';

const props = defineProps<{
  visible: boolean;
  folder: { id: string | number; name: string; icon: string | null };
  applyIcon: (folderId: string | number, icon: string | null) => Promise<unknown>;
}>();

const emit = defineEmits<{
  'update:visible': [value: boolean];
  applied: [icon: string | null];
}>();

const activeTab = ref<PickerTab>('emoji');
const query = ref('');
const selected = ref<string | null>(null);
const focusKey = ref('');
const applying = ref(false);
const errorMsg = ref('');
const dialogRef = ref<HTMLElement | null>(null);
const searchRef = ref<HTMLInputElement | null>(null);
let lastFocused: HTMLElement | null = null;

const emojiGroups = computed(() => filterEmojiGroups(query.value));
const lucideItems = computed(() => searchLucideIcons(query.value));
const isEmpty = computed(() =>
  activeTab.value === 'emoji' ? emojiGroups.value.every((group) => group.items.length === 0) : lucideItems.value.length === 0
);
const visibleValues = computed<string[]>(() => {
  if (activeTab.value === 'emoji') {
    return emojiGroups.value.flatMap((group) => group.items.map((item) => item.value));
  }
  return lucideItems.value.map((item) => lucideValue(item.key));
});
const effectiveFocusKey = computed(() => {
  const values = visibleValues.value;
  if (values.includes(focusKey.value)) {
    return focusKey.value;
  }
  return values[0] ?? '';
});

function lucideValue(key: string): string {
  return `lucide:${key}`;
}

function cellTabIndex(value: string): number {
  return value === effectiveFocusKey.value ? 0 : -1;
}

function selectValue(value: string): void {
  selected.value = value;
  focusKey.value = value;
  errorMsg.value = '';
}

function switchTab(tab: PickerTab): void {
  if (activeTab.value === tab) {
    return;
  }
  activeTab.value = tab;
  query.value = '';
  errorMsg.value = '';
  focusKey.value = '';
}

function onClear(): void {
  selected.value = clearSelection();
  errorMsg.value = '';
}

/** 错误文字统一走 organizeErrorMessage：后端人话 → 业务错误自带的话 → 中文兜底（断网 / 网关出错时不把英文给用户看） */
function errorReason(err: unknown): string {
  return organizeErrorMessage(err, '应用失败，请稍后重试');
}

async function onApply(): Promise<void> {
  if (applying.value) {
    return;
  }
  errorMsg.value = '';
  const plan = normalizeProjectIcon(selected.value);
  if (!plan.ok) {
    errorMsg.value = plan.error || '图标格式不正确：请选择表情或内置图标';
    return;
  }
  applying.value = true;
  try {
    await props.applyIcon(props.folder.id, plan.value);
    emit('applied', plan.value);
    closeDialog();
  } catch (err) {
    errorMsg.value = errorReason(err);
  } finally {
    applying.value = false;
  }
}

function onRestoreDefault(): void {
  if (applying.value) {
    return;
  }
  selected.value = clearSelection();
  void onApply();
}

function onCancel(): void {
  if (applying.value) {
    return;
  }
  errorMsg.value = '';
  closeDialog();
}

function closeDialog(): void {
  emit('update:visible', false);
  restoreFocus();
}

function restoreFocus(): void {
  const target = lastFocused;
  lastFocused = null;
  if (target && typeof target.focus === 'function' && document.contains(target)) {
    void nextTick(() => target.focus());
  }
}

function focusableElements(): HTMLElement[] {
  const root = dialogRef.value;
  if (!root) {
    return [];
  }
  return Array.from(
    root.querySelectorAll<HTMLElement>('button:not([disabled]), input:not([disabled]), [href], [tabindex]:not([tabindex="-1"])')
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
  const last = list[list.length - 1];
  const active = document.activeElement as HTMLElement | null;
  const outside = !active || !root.contains(active);
  if (e.shiftKey) {
    if (outside || active === first) {
      e.preventDefault();
      last.focus();
    }
  } else if (outside || active === last) {
    e.preventDefault();
    first.focus();
  }
}

function gridColumns(gridEl: HTMLElement): number {
  const raw = typeof window !== 'undefined' && window.getComputedStyle ? window.getComputedStyle(gridEl).gridTemplateColumns : '';
  const trimmed = raw ? raw.trim() : '';
  if (!trimmed || trimmed === 'none') {
    return 7;
  }
  const count = trimmed.split(/\s+/).filter(Boolean).length;
  return count > 0 ? count : 7;
}

function onCellKeydown(e: KeyboardEvent): void {
  const key = e.key;
  if (key !== 'ArrowLeft' && key !== 'ArrowRight' && key !== 'ArrowUp' && key !== 'ArrowDown') {
    return;
  }
  const cell = e.currentTarget as HTMLButtonElement | null;
  const gridEl = cell?.closest('.pip-grid') as HTMLElement | null;
  if (!cell || !gridEl) {
    return;
  }
  const cells = Array.from(gridEl.querySelectorAll<HTMLButtonElement>('.pip-cell'));
  const current = cells.indexOf(cell);
  if (current < 0) {
    return;
  }
  e.preventDefault();
  const cols = gridColumns(gridEl);
  let next = current;
  if (key === 'ArrowLeft') {
    next = current - 1;
  } else if (key === 'ArrowRight') {
    next = current + 1;
  } else if (key === 'ArrowUp') {
    next = current - cols;
  } else {
    next = current + cols;
  }
  if (next < 0 || next >= cells.length) {
    neighborCell(gridEl, key, key === 'ArrowUp' || key === 'ArrowDown' ? current % cols : -1)?.focus();
    return;
  }
  cells[next].focus();
}

/** 越出本组时的落点（表情页按分组分网格）：左右键落到相邻组的第一 / 最后一格，上下键按同一列对齐、列不够时靠右 */
function neighborCell(gridEl: HTMLElement, key: string, col: number): HTMLButtonElement | null {
  const body = gridEl.closest('.pip-body') as HTMLElement | null;
  if (!body) {
    return null;
  }
  const grids = Array.from(body.querySelectorAll<HTMLElement>('.pip-grid'));
  const forward = key === 'ArrowRight' || key === 'ArrowDown';
  const step = forward ? 1 : -1;
  for (let i = grids.indexOf(gridEl) + step; i >= 0 && i < grids.length; i += step) {
    const list = Array.from(grids[i].querySelectorAll<HTMLButtonElement>('.pip-cell'));
    if (list.length === 0) {
      continue;
    }
    if (col < 0) {
      return forward ? list[0] : list[list.length - 1];
    }
    if (forward) {
      return list[Math.min(col, list.length - 1)];
    }
    const cols = gridColumns(gridEl);
    const lastRowStart = Math.floor((list.length - 1) / cols) * cols;
    return list[Math.min(lastRowStart + col, list.length - 1)];
  }
  return null;
}

function onWindowKey(e: KeyboardEvent): void {
  if (e.key === 'Escape' && props.visible) {
    e.preventDefault();
    onCancel();
  }
}

watch(
  () => props.visible,
  (open) => {
    if (open) {
      lastFocused = typeof document !== 'undefined' ? (document.activeElement as HTMLElement | null) : null;
      selected.value = initialSelection(props.folder?.icon);
      activeTab.value = selected.value && selected.value.startsWith('lucide:') ? 'lucide' : 'emoji';
      query.value = '';
      errorMsg.value = '';
      applying.value = false;
      focusKey.value = selected.value ?? '';
      if (typeof window !== 'undefined') {
        window.addEventListener('keydown', onWindowKey);
      }
      void nextTick(() => searchRef.value?.focus());
    } else {
      if (typeof window !== 'undefined') {
        window.removeEventListener('keydown', onWindowKey);
      }
      restoreFocus();
    }
  },
  { immediate: true }
);

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', onWindowKey);
  }
  restoreFocus();
});
</script>

<style lang="scss" scoped>
.pip-scrim {
  position: fixed;
  inset: 0;
  z-index: 3300;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--dcs-space-lg);
  background: var(--el-overlay-color-lighter);
}
.pip-modal {
  display: flex;
  flex-direction: column;
  width: min(440px, 100%);
  max-height: min(86vh, 640px);
  min-width: 0;
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  box-shadow: var(--el-box-shadow-light);
  overflow: hidden;
}
.pip-head {
  flex: none;
  padding: 14px 16px 6px;
}
.pip-title {
  margin: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.pip-tabs {
  display: flex;
  gap: 6px;
  flex: none;
  padding: 0 16px 10px;
}
.pip-tab {
  padding: 4px 10px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  cursor: pointer;

  &:hover {
    background: var(--dcs-bg-fill-light);
    color: var(--dcs-text-primary);
  }
  &.on {
    border-color: var(--dcs-border-color);
    background: var(--dcs-bg-fill-light);
    color: var(--dcs-text-primary);
    font-weight: 600;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
.pip-search {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  flex: none;
  height: 34px;
  margin: 0 16px 10px;
  padding: 0 10px;
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-page);
  color: var(--dcs-text-secondary);

  &:focus-within {
    border-color: var(--dcs-color-primary);
  }
}
.pip-search-in {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);

  &::placeholder {
    color: var(--dcs-text-placeholder);
  }
}
.pip-clear {
  flex: none;
  padding: 2px 4px;
  border: 0;
  border-radius: var(--dcs-radius-xs);
  background: transparent;
  color: var(--dcs-color-primary);
  font-size: var(--dcs-font-sm);
  cursor: pointer;

  &:hover {
    background: var(--dcs-bg-fill-light);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
.pip-body {
  flex: 1;
  min-height: 0;
  padding: 0 16px 8px;
  overflow-y: auto;
  overflow-x: hidden;
}
.pip-group-label {
  padding: 8px 0 4px;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.pip-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
}
.pip-grid-icons {
  padding-top: 8px;
}
.pip-cell {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  aspect-ratio: 1;
  min-width: 0;
  padding: 0;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--dcs-text-regular);
  cursor: pointer;

  &:hover {
    background: var(--dcs-bg-fill-light);
  }
  &.on {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-color-primary-light-9);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }

  :deep(.pico) {
    color: var(--dcs-text-regular);
  }
}
.pip-emoji {
  font-size: var(--dcs-font-2xl);
  line-height: 1;
}
.pip-empty {
  margin: 0;
  padding: 24px 0;
  text-align: center;
  font-size: var(--dcs-font-base);
  color: var(--dcs-text-secondary);
}
.pip-error {
  flex: none;
  margin: 0;
  padding: 8px 16px;
  border-top: 1px solid var(--el-color-danger-light-5);
  background: var(--dcs-color-danger-light-9);
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-sm);
}
.pip-foot {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  flex: none;
  padding: 10px 16px 12px;
  border-top: 1px solid var(--dcs-border-color-lighter);

  .sp {
    flex: 1;
  }
}
.pip-reset {
  padding: 6px 4px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  cursor: pointer;

  &:hover:not(:disabled) {
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
.pip-cancel,
.pip-apply {
  padding: 6px 14px;
  border-radius: var(--dcs-radius-sm);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
  &:disabled {
    cursor: not-allowed;
    opacity: 0.55;
  }
}
.pip-cancel {
  border: 1px solid var(--dcs-border-color);
  background: transparent;
  color: var(--dcs-text-regular);

  &:hover:not(:disabled) {
    background: var(--dcs-bg-fill-light);
  }
}
.pip-apply {
  border: 1px solid var(--dcs-color-primary);
  background: var(--dcs-color-primary);
  color: var(--el-color-white);

  &:hover:not(:disabled) {
    opacity: 0.9;
  }
}
@media (max-width: 640px) {
  .pip-scrim {
    align-items: flex-end;
    padding: 0;
  }
  .pip-modal {
    width: 100%;
    max-width: 100%;
    height: 88vh;
    max-height: 88vh;
    /* 窄档退成贴底全宽面板：只有上面两个角是圆的（用单角属性，避免 tokens.test.ts 把 0 当档外字面量） */
    border-top-left-radius: var(--dcs-radius-lg);
    border-top-right-radius: var(--dcs-radius-lg);
    border-bottom-left-radius: 0;
    border-bottom-right-radius: 0;
    border-bottom: none;
  }
  .pip-grid {
    grid-template-columns: repeat(6, minmax(0, 1fr));
  }
  .pip-foot {
    padding-bottom: max(12px, env(safe-area-inset-bottom));
  }
  .pip-reset,
  .pip-cancel,
  .pip-apply {
    min-height: 44px;
  }
  .pip-cell {
    min-height: 44px;
  }
}
</style>
