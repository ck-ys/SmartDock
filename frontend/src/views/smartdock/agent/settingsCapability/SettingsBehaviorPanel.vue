<template>
  <div class="bp-page">
    <header class="bp-hd">
      <div class="bp-hd-top">
        <h1>行为与工具</h1>
      </div>
      <p class="bp-desc">子智能体的后台运行方式与联网搜索只读用量；密钥与每日额度修改仍在企业后台。</p>
    </header>

    <div v-if="loading && !loaded" class="bp-state">正在读取行为设置…</div>
    <div v-else-if="error && !loaded" class="bp-error" role="alert">
      <b>行为设置没读出来</b>
      <p>{{ error }}</p>
      <button type="button" class="bp-retry" @click="load">重试</button>
    </div>
    <template v-else-if="loaded">
      <section class="bp-card" aria-label="子智能体">
        <h2 class="bp-card-title">子智能体</h2>
        <div class="bp-row">
          <div class="bp-row-main">
            <b>子智能体总在后台运行</b>
            <p class="bp-hint">开启时派活总在后台运行；关闭时派活可同步等待。</p>
            <p v-if="saveError" class="bp-save-error" role="alert">{{ saveError }}</p>
          </div>
          <button
            type="button"
            class="bp-switch"
            role="switch"
            :aria-checked="backgroundOn ? 'true' : 'false'"
            aria-label="子智能体总在后台运行"
            :disabled="!canWrite || saving"
            @click="onToggleBackground"
          >
            <span class="bp-knob"></span>
            <span class="bp-sr">{{ backgroundOn ? '已开启' : '已关闭' }}</span>
          </button>
        </div>
        <p v-if="!canWrite" class="bp-hint">当前账号只读；修改行为开关请联系管理员。</p>
      </section>

      <section class="bp-card bp-usage" aria-label="联网搜索用量（只读）">
        <h2 class="bp-card-title">联网搜索用量（只读）</h2>
        <div v-if="usageLoading && !usageLoaded" class="bp-state">正在读取联网搜索用量…</div>
        <div v-else-if="usageError" class="bp-usage-error" role="alert">
          <p>{{ usageError }}</p>
          <button type="button" class="bp-usage-retry" @click="loadUsage">重试</button>
        </div>
        <template v-else-if="usageLoaded">
          <p class="bp-usage-main">{{ usage.dailyText }}</p>
          <ul class="bp-usage-rules">
            <li>{{ usage.turnText }}</li>
            <li>{{ usage.sessionText }}</li>
            <li>{{ usage.cacheText }}</li>
          </ul>
        </template>
        <p class="bp-usage-note">密钥与每日额度修改仍在企业后台，本页只读。</p>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置页「行为与工具」分节（2026-12-19 子智能体 + 联网搜索批 Q10）。
 *
 * ①「子智能体总在后台运行」开关：GET/PUT /assistant/subagent/behavior；
 *   管理员可改、成员只读展示；失败回滚并给人话错误；
 * ②「联网搜索用量（只读）」卡片：读 GET /assistant/status 的 websearchUsedToday/websearchLimit
 *   （接口 AssistantStatus 已含六个联网字段）；上限 -1 显示不限、0 显示未开放；
 *   每回合 / 每会话 / 同问题复用时长优先读 status 字段，其次行为接口 limits，最后常量 8/40/10；
 * ③ 密钥与每日额度修改仍在企业后台，本页只读。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { getAssistantStatus } from '@/api/smartdock/assistant';
import { getSubagentBehavior, saveSubagentBehavior, type SubagentBehaviorVo } from '@/api/smartdock/assistant/subagent';
import type { ScopeKey } from '@/utils/scopeContext';
import { buildWebsearchUsageView, canEditBehavior, normalizeSubagentBehavior } from './subagentSettings';

const props = defineProps<{
  scope?: ScopeKey;
  scopeEpoch?: number;
  canEdit?: boolean;
}>();

function resolveErrorMessage(err: unknown, fallback: string): string {
  if (typeof err === 'string' && err.trim()) return err.trim();
  if (err && typeof err === 'object') {
    const e = err as {
      message?: unknown;
      msg?: unknown;
      response?: { data?: { msg?: unknown } };
    };
    const backendMsg = e.response?.data?.msg;
    if (typeof backendMsg === 'string' && backendMsg.trim()) return backendMsg.trim();
    if (typeof e.msg === 'string' && e.msg.trim()) return e.msg.trim();
    if (typeof e.message === 'string' && e.message.trim()) return e.message.trim();
  }
  return fallback;
}

let alive = true;
let loadSeq = 0;
let usageSeq = 0;

/* ---------- 行为开关 ---------- */

const loading = ref(false);
const loaded = ref(false);
const error = ref('');
const behavior = ref<SubagentBehaviorVo | null>(null);
const saving = ref(false);
const saveError = ref('');

const backgroundOn = computed(() => behavior.value?.alwaysBackground !== false);
const canWrite = computed(() => canEditBehavior(props.canEdit === true, behavior.value));

async function load() {
  const my = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    const res = await getSubagentBehavior();
    if (!alive || my !== loadSeq) return;
    const normalized = normalizeSubagentBehavior(res);
    if (!normalized) throw new Error('行为接口没有返回数据');
    behavior.value = normalized;
    loaded.value = true;
  } catch (e) {
    if (!alive || my !== loadSeq) return;
    loaded.value = false;
    error.value = resolveErrorMessage(e, '行为设置读取失败，请稍后重试');
  } finally {
    if (alive && my === loadSeq) loading.value = false;
  }
}

async function onToggleBackground() {
  if (!canWrite.value || saving.value || !behavior.value) return;
  const prev = backgroundOn.value;
  const next = !prev;
  saveError.value = '';
  saving.value = true;
  behavior.value = { ...behavior.value, alwaysBackground: next };
  try {
    const res = await saveSubagentBehavior({ alwaysBackground: next });
    if (!alive) return;
    const normalized = normalizeSubagentBehavior(res);
    if (normalized && behavior.value) {
      behavior.value = {
        ...behavior.value,
        alwaysBackground: normalized.alwaysBackground,
        canEdit: normalized.canEdit,
        limits: normalized.limits
      };
    }
  } catch (e) {
    if (!alive) return;
    behavior.value = { ...behavior.value, alwaysBackground: prev };
    saveError.value = resolveErrorMessage(e, '开关保存失败，请稍后重试');
  } finally {
    if (alive) saving.value = false;
  }
}

/* ---------- 联网搜索只读用量 ---------- */

const statusRaw = ref<unknown>(null);
const usageLoading = ref(false);
const usageLoaded = ref(false);
const usageError = ref('');

const usage = computed(() => buildWebsearchUsageView(statusRaw.value, behavior.value?.limits));

async function loadUsage() {
  const my = ++usageSeq;
  usageLoading.value = true;
  usageError.value = '';
  try {
    const raw = await getAssistantStatus();
    if (!alive || my !== usageSeq) return;
    statusRaw.value = raw;
    usageLoaded.value = true;
  } catch (e) {
    if (!alive || my !== usageSeq) return;
    usageLoaded.value = false;
    usageError.value = resolveErrorMessage(e, '联网搜索用量读取失败，请稍后重试');
  } finally {
    if (alive && my === usageSeq) usageLoading.value = false;
  }
}

function loadAll() {
  void load();
  void loadUsage();
}

watch(
  () => [props.scope, props.scopeEpoch] as const,
  () => {
    behavior.value = null;
    loaded.value = false;
    error.value = '';
    saveError.value = '';
    statusRaw.value = null;
    usageLoaded.value = false;
    usageError.value = '';
    loadAll();
  }
);

onMounted(loadAll);
onBeforeUnmount(() => {
  alive = false;
  loadSeq += 1;
  usageSeq += 1;
});
</script>

<style scoped lang="scss">
.bp-page {
  display: flex;
  flex-direction: column;
  gap: 10px;
  flex: 1;
  min-width: 0;
  min-height: 0;
  padding: 16px;
  overflow: auto;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.bp-hd {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.bp-hd-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  h1 {
    margin: 0;
    font-size: 26px;
    line-height: 34px;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: var(--app-text);
  }
}
.bp-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: 14px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.bp-state {
  margin: 0;
  padding: 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.bp-error,
.bp-usage-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 12px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);

  b {
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-muted);
    overflow-wrap: anywhere;
  }
}
.bp-retry,
.bp-usage-retry {
  padding: 5px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;
}
.bp-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.bp-card-title {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.bp-row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
}
.bp-row-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1;
  min-width: 0;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-base);
  }
}
.bp-hint {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.bp-save-error {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.bp-switch {
  position: relative;
  flex: none;
  width: 32px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  cursor: pointer;

  .bp-knob {
    position: absolute;
    top: 2px;
    left: 2px;
    width: 12px;
    height: 12px;
    border-radius: 999px;
    background: var(--app-muted);
    transition: transform 0.15s ease;
  }
  &[aria-checked='true'] {
    border-color: var(--app-text);
    background: var(--app-text);

    .bp-knob {
      transform: translateX(14px);
      background: var(--app-surface);
    }
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.bp-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}
.bp-usage-main {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.bp-usage-rules {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;

  li {
    padding: 1px 6px;
    border: 1px solid var(--app-border);
    border-radius: var(--dcs-radius-sm);
    background: var(--app-raised);
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    line-height: 1.5;
  }
}
.bp-usage-note {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
@media (max-width: 640px) {
  /* 2026-12-19 设置页手机档 v2（proto 2）：只在 <640 生效，641–1440 桌面不动 */
  .bp-page {
    gap: 12px;
    padding: 16px 16px 18px;
    background: var(--color-background, var(--app-ground));
  }
  .bp-hd {
    gap: 4px;
  }
  .bp-hd-top {
    h1 {
      color: var(--color-foreground, var(--app-text));
      font-size: var(--dcs-font-2xl);
      line-height: 28px;
      letter-spacing: -0.01em;
    }
  }
  .bp-desc {
    margin-top: 4px;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: 14px;
    line-height: 1.5;
  }
  .bp-state {
    padding: 36px 16px;
    border: 1px dashed var(--color-border, var(--app-border));
    border-radius: var(--dcs-radius-lg);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-base);
    text-align: center;
  }
  .bp-error {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: start;
    column-gap: 10px;
    row-gap: 2px;
    padding: 10px 8px 10px 12px;
    border: 1px solid color-mix(in srgb, var(--color-destructive, #e03131) 30%, transparent);
    border-radius: var(--dcs-radius-md);
    background: var(--color-destructive-surface, rgb(224 49 49 / 10%));
    color: var(--color-destructive-surface-foreground, #b42020);

    b {
      grid-column: 1;
      grid-row: 1;
      color: inherit;
      font-size: var(--dcs-font-base);
      font-weight: 600;
    }
    p {
      grid-column: 1;
      grid-row: 2;
      color: inherit;
      opacity: 0.92;
    }
  }
  .bp-retry {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    grid-column: 2;
    grid-row: 1 / span 2;
    align-self: center;
    min-width: 44px;
    min-height: 44px;
    padding: 0 8px;
    border: 0;
    background: transparent;
    color: inherit;
    font-weight: 500;
  }
  .bp-card {
    gap: 0;
    padding: 0;
    border-radius: var(--dcs-radius-lg);
    background: var(--color-card, var(--app-surface));
    overflow: hidden;
  }
  .bp-card-title {
    padding: 10px 14px;
    border-bottom: 1px solid var(--color-border, var(--app-border));
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-lg);
    line-height: 20px;
    font-weight: 500;
  }
  .bp-row {
    align-items: flex-start;
    gap: 12px;
    padding: 12px 8px 12px 14px;
  }
  .bp-row-main {
    gap: 3px;

    b {
      color: var(--color-foreground, var(--app-text));
      font-size: var(--dcs-font-lg);
      line-height: 20px;
      font-weight: 500;
    }
  }
  .bp-hint {
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-base);
    line-height: 1.55;
  }
  .bp-card > .bp-hint {
    margin: 0;
    padding: 0 14px 12px;
  }
  .bp-card > .bp-state {
    margin: 12px 14px 14px;
  }
  .bp-save-error {
    font-size: var(--dcs-font-xs);
  }
  .bp-switch {
    position: relative;
    flex: none;
    width: 44px;
    height: 44px;
    padding: 0;
    border: 0;
    border-radius: 999px;
    background: transparent;
    cursor: pointer;
  }
  .bp-switch::before {
    content: '';
    position: absolute;
    left: 6px;
    top: 13px;
    width: 32px;
    height: 18px;
    border-radius: 999px;
    background: color-mix(in srgb, var(--color-primary, #000000) 30%, transparent);
    transition: background-color 0.15s ease;
  }
  .bp-switch .bp-knob {
    position: absolute;
    left: 7px;
    top: 14px;
    width: 16px;
    height: 16px;
    border-radius: 999px;
    background: var(--color-primary-foreground, #ffffff);
    box-shadow: 0 1px 1px rgb(0 0 0 / 16%);
    transition: transform 0.15s ease;
  }
  .bp-switch[aria-checked='true'] {
    border-color: transparent;
    background: transparent;
  }
  .bp-switch[aria-checked='true']::before {
    background: var(--color-primary, var(--app-text));
  }
  .bp-switch[aria-checked='true'] .bp-knob {
    transform: translateX(14px);
    background: var(--color-primary-foreground, #ffffff);
  }
  .bp-switch:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
  .bp-usage-main {
    margin: 12px 14px 0;
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-xl);
    line-height: 22px;
    font-weight: 600;
  }
  .bp-usage-rules {
    margin: 9px 14px 0;
    gap: 6px;

    li {
      padding: 1px 6px;
      border-color: var(--color-border, var(--app-border));
      border-radius: var(--dcs-radius-sm);
      background: var(--color-surface, var(--app-raised));
      color: var(--color-foreground-subtle, var(--app-muted));
      font-size: var(--dcs-font-xs);
      line-height: 1.5;
    }
  }
  .bp-usage-note {
    margin: 10px 14px 14px;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-xs);
    line-height: 1.55;
  }
  .bp-usage-error {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    margin: 12px 14px 14px;
    padding: 10px 8px 10px 12px;
    border: 1px solid color-mix(in srgb, var(--color-destructive, #e03131) 30%, transparent);
    border-radius: var(--dcs-radius-md);
    background: var(--color-destructive-surface, rgb(224 49 49 / 10%));
    color: var(--color-destructive-surface-foreground, #b42020);

    p {
      margin: 0;
      color: inherit;
      overflow-wrap: anywhere;
    }
  }
  .bp-usage-retry {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    flex: none;
    min-width: 44px;
    min-height: 44px;
    padding: 0 8px;
    border: 0;
    background: transparent;
    color: inherit;
    font-weight: 500;
  }
}
</style>
