<template>
  <teleport to="body">
    <div v-if="modelValue" class="acp-mask" @mousedown.self="close">
      <div class="acp-panel" role="dialog" aria-modal="true" aria-label="搜索会话或命令" @keydown.esc.stop.prevent="close">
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
            @keydown.down.prevent="moveActive(1)"
            @keydown.up.prevent="moveActive(-1)"
            @keydown.enter.prevent="selectActive"
            @keydown.esc.stop.prevent="close"
          />
          <span class="acp-esc">Esc 关闭</span>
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
              @mousemove="activeIndex = idx"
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
              @mousemove="activeIndex = activeOffset + i"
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
import { relTime } from './time';
import {
  buildWorkspaceCommands,
  filterPaletteCommands,
  filterPaletteConversations,
  isPaletteShortcut,
  type PaletteCommand
} from './agentPalette';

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
const activeOptionId = computed(() => (flatCount.value > 0 ? `acp-opt-${activeIndex.value}` : undefined));
const loadingText = computed(() => (keyword.value.trim() ? '正在搜索会话…' : '正在读取最近任务…'));

let seq = 0;
async function loadConversationsForQuery() {
  const mySeq = ++seq;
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

/** DSFlash D-21：关闭后把焦点还给打开前的触发元素（已卸载或不可聚焦就放弃） */
function restoreFocus() {
  const target = previousFocus;
  previousFocus = null;
  if (!target) {
    return;
  }
  nextTick(() => {
    if (target.isConnected && typeof target.focus === 'function') {
      target.focus();
    }
  });
}

watch(
  () => props.modelValue,
  (open) => {
    if (!open) {
      restoreFocus();
      return;
    }
    previousFocus =
      typeof document !== 'undefined' && document.activeElement instanceof HTMLElement
        ? document.activeElement
        : null;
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

let queryTimer: ReturnType<typeof setTimeout> | null = null;
watch(keyword, () => {
  if (skipKeywordWatch) {
    skipKeywordWatch = false;
    return;
  }
  activeIndex.value = 0;
  if (!props.modelValue) {
    return;
  }
  if (queryTimer) {
    clearTimeout(queryTimer);
  }
  queryTimer = setTimeout(() => {
    queryTimer = null;
    void loadConversationsForQuery();
  }, 180);
});

watch(flatCount, (n) => {
  if (activeIndex.value >= n) {
    activeIndex.value = 0;
  }
});

function close() {
  emit('update:modelValue', false);
}

function open() {
  emit('update:modelValue', true);
}

function moveActive(step: number) {
  const total = flatCount.value;
  if (!total) {
    return;
  }
  activeIndex.value = (activeIndex.value + step + total) % total;
  nextTick(() => {
    bodyRef.value?.querySelector<HTMLElement>('.acp-item.on')?.scrollIntoView({ block: 'nearest' });
  });
}

function runCommand(cmd: PaletteCommand) {
  close();
  if (cmd.action.type === 'new-task') {
    emit('new-task');
    return;
  }
  router.push(cmd.action.to).catch(() => {
    /* 重复点击当前路由时 vue-router 会 reject，这里静默处理 */
  });
}

function pickConversation(c: AssistantConversation) {
  close();
  emit('open-conversation', c);
}

function selectActive() {
  const i = activeIndex.value;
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
  if (!isPaletteShortcut(event)) {
    return;
  }
  event.preventDefault();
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
  if (queryTimer) {
    clearTimeout(queryTimer);
  }
});
</script>

<style lang="scss" scoped>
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
  color: var(--app-faint);
  font-size: 12px;
  white-space: nowrap;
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
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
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
