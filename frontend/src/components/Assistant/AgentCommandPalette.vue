<template>
  <teleport to="body">
    <div v-if="modelValue" class="acp-mask" @mousedown.self.prevent="close">
      <div class="acp-panel" role="dialog" aria-modal="true" aria-label="搜索会话或命令" @keydown.stop="onPanelKey" @mousedown="keepFocus">
        <div class="acp-hd">
          <IconSpan name="search" :size="16" />
          <input
            ref="inputRef"
            v-model="keyword"
            class="acp-input"
            type="text"
            placeholder="搜索会话、命令…"
            role="combobox"
            aria-label="搜索会话或命令"
            aria-autocomplete="list"
            aria-expanded="true"
            aria-controls="acp-listbox"
            :aria-activedescendant="activeOptionId"
            autocomplete="off"
          />
          <button type="button" class="acp-esc" @click="close">Esc 关闭</button>
        </div>

        <div id="acp-listbox" ref="bodyRef" class="acp-body" role="listbox" aria-label="搜索结果">
          <template v-if="commandItems.length">
            <div class="acp-grp">命令</div>
            <div
              v-for="(cmd, idx) in commandItems"
              :id="'acp-opt-' + idx"
              :key="cmd.key"
              class="acp-item"
              :class="{ on: activeIndex === idx }"
              role="option"
              :aria-selected="activeIndex === idx"
              :tabindex="activeIndex === idx ? 0 : -1"
              @mousemove="hoverItem(idx)"
              @click="runCommand(cmd)"
            >
              <IconSpan class="acp-ico" :name="cmd.icon" :size="16" />
              <span class="acp-label">{{ cmd.label }}</span>
              <span class="acp-hint">{{ cmd.hint }}</span>
            </div>
          </template>

          <template v-if="convItems.length">
            <div class="acp-grp">{{ keyword.trim() ? '任务' : '最近任务' }}</div>
            <div
              v-for="(c, i) in convItems"
              :id="'acp-opt-' + (activeOffset + i)"
              :key="String(c.id)"
              class="acp-item"
              :class="{ on: activeOffset + i === activeIndex }"
              role="option"
              :aria-selected="activeOffset + i === activeIndex"
              :tabindex="activeOffset + i === activeIndex ? 0 : -1"
              @mousemove="hoverItem(activeOffset + i)"
              @click="pickConversation(c)"
            >
              <IconSpan class="acp-ico" name="message" :size="16" />
              <span class="acp-label" :title="displayTitle(c)">{{ displayTitle(c) }}</span>
              <span class="acp-hint">{{ dateLabel(c.lastMessageTime) }}</span>
            </div>
          </template>

          <div v-if="loadingConvs" class="acp-state" role="status">{{ loadingText }}</div>
          <div v-else-if="failedConvs" class="acp-state acp-error" role="alert">
            <span>会话没读出来</span>
            <button type="button" class="acp-retry" @click="loadConversationsForQuery()">重试</button>
          </div>
          <div v-else-if="!commandItems.length && !convItems.length" class="acp-state">没有匹配的会话或命令</div>
        </div>

        <div class="acp-foot">
          <span class="acp-keys"><kbd>↑</kbd><kbd>↓</kbd> 选择 · <kbd>Enter</kbd> 打开 · <kbd>Esc</kbd> 关闭</span>
        </div>
      </div>
    </div>
  </teleport>
</template>

<script setup lang="ts">
/**
 * 工作台命令面板（Q7，2026-12-27 工作包 D）：
 * - 全局 Cmd/Ctrl+K 打开（捕获阶段监听 + preventDefault，输入框聚焦时也生效、压掉浏览器默认搜索栏）；
 * - 命令清单由 agentPalette.ts 按当前账号权限生成（新任务 / 打开设置 / 自动化 / 能力中心 / 扩展市场 + 设置各分节）；
 * - 会话标题搜索复用现有会话列表接口（status=ACTIVE + keyword）；不做正文全文索引和文件搜索。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { listConversations, type AssistantConversation } from '@/api/smartdock/assistant';
import { useUserStore } from '@/store/modules/user';
import { useDeploymentStore } from '@/store/modules/deployment';
import { displayTitle } from '@/utils/assistantTitle';
import { subscribeScopeChange } from '@/utils/scopeContext';
import { relTime } from './time';
import { nextFocusIndex } from './workspaceLayout';
import { buildWorkspaceCommands, filterPaletteCommands, filterPaletteConversations, isPaletteShortcut, type PaletteCommand } from './agentPalette';

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
  (e: 'new-task'): void;
  (e: 'open-conversation', c: AssistantConversation): void;
}>();

const router = useRouter();
const userStore = useUserStore();
const deployStore = useDeploymentStore();

const keyword = ref('');
const inputRef = ref<HTMLInputElement | null>(null);
const bodyRef = ref<HTMLElement | null>(null);
const activeIndex = ref(0);
const convs = ref<AssistantConversation[]>([]);
const loadingConvs = ref(false);
const failedConvs = ref(false);

const commands = computed(() =>
  buildWorkspaceCommands({
    permissions: userStore.permissions || [],
    roles: userStore.roles || [],
    userId: userStore.userId,
    isOwner: deployStore.vo?.owner === true,
    mode: deployStore.mode,
    marketReady: !userStore.demoAccount
  })
);
const commandItems = computed(() => filterPaletteCommands(commands.value, keyword.value));
const convItems = computed(() => filterPaletteConversations(convs.value, keyword.value));
const activeOffset = computed(() => commandItems.value.length);
const flatCount = computed(() => commandItems.value.length + convItems.value.length);
/** DSFlash D-21：combobox 的 aria-activedescendant 指向当前高亮项（与选项 id 同一套扁平序号） */
const activeOptionId = computed(() => (activeIndex.value >= 0 && activeIndex.value < flatCount.value ? `acp-opt-${activeIndex.value}` : undefined));
const optionKeys = computed(() => [...commandItems.value.map((cmd) => `command:${cmd.key}`), ...convItems.value.map((c) => `conversation:${c.id}`)]);
const loadingText = computed(() => (keyword.value.trim() ? '正在搜索会话…' : '正在读取最近任务…'));

let seq = 0;
let queryTimer: ReturnType<typeof setTimeout> | null = null;
function cancelQuery() {
  seq++;
  if (queryTimer) clearTimeout(queryTimer);
  queryTimer = null;
}

async function loadConversationsForQuery() {
  cancelQuery();
  const mySeq = seq;
  if (failedConvs.value) inputRef.value?.focus();
  loadingConvs.value = true;
  failedConvs.value = false;
  const q = keyword.value.trim();
  try {
    const params = {
      pageNum: 1,
      pageSize: 8,
      status: 'ACTIVE' as const,
      sort: 'lastMsgDesc' as const,
      ...(q ? { keyword: q } : {})
    };
    const res = (await listConversations(params)) as unknown as { rows?: AssistantConversation[] };
    if (mySeq !== seq) {
      return;
    }
    convs.value = Array.isArray(res?.rows) ? res.rows : [];
  } catch {
    if (mySeq !== seq) {
      return;
    }
    convs.value = [];
    failedConvs.value = true;
  } finally {
    if (mySeq === seq) {
      loadingConvs.value = false;
    }
  }
}

function dateLabel(t?: string): string {
  return relTime(t);
}

let skipKeywordWatch = false;
let previousFocus: HTMLElement | null = null;
let focusVersion = 0;

// 浏览器后退或切换账号时，旧弹窗和仍在等待导航结果的回焦操作一起失效。
function discardSearch() {
  focusVersion++;
  previousFocus = null;
  if (props.modelValue) close();
}
watch(router.currentRoute, discardSearch);
const offScopeChange = subscribeScopeChange(discardSearch);

/** 取消时优先回到原入口。切换屏幕尺寸后入口可能已隐藏或卸载。 */
function restoreFocus() {
  const target = previousFocus;
  previousFocus = null;
  if (target) focusAfterClose(target);
}

function focusAfterClose(target: HTMLElement, version = focusVersion) {
  nextTick(() => {
    if (version !== focusVersion || props.modelValue || document.activeElement !== document.body) return;
    if (target.isConnected && typeof target.focus === 'function') {
      target.focus();
    }
    const workspace = document.querySelector('.ws-in-agent');
    for (const selector of ['.ag-search', '.main .side-toggle', '.main .dcs-comp textarea', '.side-reopen-btn']) {
      if (document.activeElement !== document.body) return;
      workspace?.querySelector<HTMLElement>(selector)?.focus();
    }
  });
}

watch(
  () => props.modelValue,
  (open) => {
    if (!open) {
      cancelQuery();
      convs.value = [];
      restoreFocus();
      return;
    }
    focusVersion++;
    previousFocus = typeof document !== 'undefined' && document.activeElement instanceof HTMLElement ? document.activeElement : null;
    if (keyword.value !== '') {
      skipKeywordWatch = true;
      keyword.value = '';
    }
    activeIndex.value = 0;
    void loadConversationsForQuery();
    nextTick(() => inputRef.value?.focus());
  },
  { immediate: true }
);

watch(keyword, () => {
  if (skipKeywordWatch) {
    skipKeywordWatch = false;
    return;
  }
  if (!props.modelValue) return;
  cancelQuery();
  loadingConvs.value = true;
  failedConvs.value = false;
  queryTimer = setTimeout(loadConversationsForQuery, 180);
});

// 刷新时按身份保留当前项。原项消失就清掉选择，不能让回车打开同一位置的新项。
watch([optionKeys, keyword], ([keys, text], [previous, oldText]) => {
  if (!props.modelValue) return;
  if (text !== oldText) {
    activeIndex.value = 0;
    return;
  }
  const current = previous[activeIndex.value];
  if (!current) return;
  activeIndex.value = keys.indexOf(current);
  if (bodyRef.value?.querySelector('.acp-item:focus')) {
    nextTick(() => (activeIndex.value < 0 ? inputRef.value : currentItem())?.focus());
  }
});

function close() {
  emit('update:modelValue', false);
}

function open() {
  emit('update:modelValue', true);
}

function currentItem() {
  return bodyRef.value?.querySelector<HTMLElement>('.acp-item.on');
}

function hoverItem(index: number) {
  if (!bodyRef.value?.querySelector('.acp-item:focus')) activeIndex.value = index;
}

function keepFocus(e: MouseEvent) {
  if (!(e.target instanceof Element && e.target.closest('input, button'))) e.preventDefault();
}

function onPanelKey(e: KeyboardEvent) {
  if (e.isComposing || e.keyCode === 229) return;
  if (e.key === 'Tab') {
    e.preventDefault();
    const panel = e.currentTarget as HTMLElement;
    const order = Array.from(panel.querySelectorAll<HTMLElement>('.acp-input, .acp-esc, .acp-item.on, .acp-retry'));
    const index = order.findIndex((item) => item === document.activeElement);
    order[nextFocusIndex(index, order.length, e.shiftKey)]?.focus();
    return;
  }
  if (e.key === 'Escape') {
    e.preventDefault();
    close();
  } else if (e.target === inputRef.value || e.target === currentItem()) {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      if (e.key === 'ArrowDown') moveActive(1);
      else moveActive(-1);
    } else if (e.key === 'Enter') {
      e.preventDefault();
      selectActive();
    }
  }
}

function moveActive(step: number) {
  if (!flatCount.value) return;
  const onResult = document.activeElement === currentItem();
  activeIndex.value = nextFocusIndex(activeIndex.value, flatCount.value, step < 0);
  nextTick(() => {
    const item = currentItem();
    if (onResult) item?.focus({ preventScroll: true });
    item?.scrollIntoView({ block: 'nearest' });
  });
}

async function runCommand(cmd: PaletteCommand) {
  const target = previousFocus;
  previousFocus = null;
  close();
  if (cmd.action.type === 'new-task') {
    emit('new-task');
    return;
  }
  // 等待导航时，点空白或按键也可能让焦点仍留在 body。此时尊重用户的新操作。
  const version = focusVersion;
  const cancelReturn = () => focusVersion++;
  const pending = new AbortController();
  const options = { capture: true, signal: pending.signal };
  window.addEventListener('pointerdown', cancelReturn, options);
  window.addEventListener('keydown', cancelReturn, options);
  try {
    const failed = await router.push(cmd.action.to).catch(() => true);
    if (failed && target) focusAfterClose(target, version);
  } finally {
    pending.abort();
  }
}

function pickConversation(c: AssistantConversation) {
  previousFocus = null;
  close();
  emit('open-conversation', c);
}

function selectActive() {
  const i = activeIndex.value;
  if (i < 0) return;
  if (i < commandItems.value.length) {
    runCommand(commandItems.value[i]);
    return;
  }
  const c = convItems.value[i - commandItems.value.length];
  if (c) {
    pickConversation(c);
  }
}

/** 捕获阶段监听：输入框聚焦时也先拿到 Cmd/Ctrl+K，preventDefault 压掉浏览器默认搜索栏 */
function onWindowKeydown(event: KeyboardEvent) {
  if (event.isComposing || event.keyCode === 229 || !isPaletteShortcut(event)) {
    return;
  }
  event.preventDefault();
  if (event.repeat) return;
  // 手机侧栏本身是入口。添加等浮层打开后，焦点也可能留在触发按钮上。
  const layer = document.activeElement?.closest('[aria-modal="true"], [role="dialog"], [role="menu"], [aria-haspopup][aria-expanded="true"]');
  if (layer && !layer.matches('.acp-panel, .side')) return;
  if (props.modelValue) {
    close();
  } else {
    open();
  }
}

onMounted(() => {
  window.addEventListener('keydown', onWindowKeydown, true);
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onWindowKeydown, true);
  offScopeChange();
  focusVersion++;
  cancelQuery();
});
</script>

<style lang="scss" scoped>
@use './search-focus';

/* 调色板走全局 / 工作台令牌（--app-* / --el-*），亮暗主题自动跟随 */
.acp-mask {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 12vh 12px 24px;
  box-sizing: border-box;
  background: color-mix(in srgb, var(--el-mask-color) 35%, transparent);
}

.acp-panel {
  display: flex;
  flex-direction: column;
  width: min(620px, 100%);
  max-height: min(72vh, 640px);
  overflow: hidden;
  border: 1px solid var(--app-border);
  border-radius: 12px;
  background: var(--app-surface);
  color: var(--app-text);
  box-shadow: 0 12px 40px color-mix(in srgb, var(--app-text) 16%, transparent);
  font-size: 14px;
}

.acp-hd {
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--app-rule);
  color: var(--app-muted);
}

.acp-input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--app-text);
  font-family: inherit;
  font-size: 15px;
  line-height: 1.4;

  &::placeholder {
    color: var(--app-faint);
  }
}

.acp-esc {
  flex: none;
  padding: 3px 6px;
  border: 1px solid var(--app-border);
  border-radius: 4px;
  background: var(--app-raised);
  color: var(--app-text);
  font: inherit;
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
}

.acp-panel :is(.acp-input, .acp-esc, .acp-item, .acp-retry):focus-visible {
  @include search-focus.ring;
}

.acp-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 6px 6px 4px;
}

.acp-grp {
  padding: 8px 10px 4px;
  color: var(--app-faint);
  font-size: 12px;
  line-height: 1.3;
}

.acp-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--app-text);
  font-family: inherit;
  font-size: 14px;
  text-align: left;
  cursor: pointer;

  &.on {
    background: var(--app-raised);
  }
}

.acp-ico {
  flex: none;
  color: var(--app-muted);
}

.acp-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  line-height: 1.4;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.acp-hint {
  flex: none;
  max-width: 45%;
  overflow: hidden;
  color: var(--app-faint);
  font-size: 12px;
  line-height: 1.3;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.acp-state {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 22px 14px;
  color: var(--app-muted);
  font-size: 13px;
  text-align: center;
}

.acp-error {
  color: var(--el-color-danger);
}

.acp-retry {
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: transparent;
  color: var(--app-text);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
}

.acp-foot {
  flex: none;
  padding: 8px 14px;
  border-top: 1px solid var(--app-rule);
  color: var(--app-faint);
  font-size: 12px;
}

.acp-keys {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

kbd {
  padding: 0 4px;
  border: 1px solid var(--app-rule);
  border-radius: 4px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-family: inherit;
  font-size: 12px;
  line-height: 18px;
}

@media (max-width: 640px) {
  .acp-mask {
    padding: 8vh 8px 16px;
  }
  .acp-hint {
    max-width: 40%;
  }
}
</style>
