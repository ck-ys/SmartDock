<template>
  <div v-if="items.length" ref="rootEl" class="status-caps" role="group" aria-label="会话状态">
    <button
      v-for="it in items"
      :key="it.id"
      type="button"
      class="cap"
      :class="[it.tone, { open: openId === it.id }]"
      :data-cap-id="it.id"
      :aria-expanded="openId === it.id ? 'true' : 'false'"
      :aria-controls="openId === it.id ? 'status-cap-pop' : undefined"
      :title="it.title"
      @click="toggle(it.id)"
    >
      <IconSpan class="cap-ico" :class="{ spin: it.id === 'activity' }" :name="iconOf(it.id)" :size="16" />
      <span class="cap-lab">{{ it.label }}</span>
      <span class="cap-sum">{{ it.summary }}</span>
    </button>

    <div v-if="openItem" id="status-cap-pop" class="cap-pop" role="dialog" :aria-label="`${openItem.label}详情`">
      <div class="cap-pop-hd">{{ openItem.label }}</div>
      <p v-if="openItem.hint" class="cap-hint">{{ openItem.hint }}</p>
      <ul class="cap-list">
        <li
          v-for="d in openItem.details"
          :key="d.key"
          class="cap-li"
          :class="[d.state, { 'has-stop': !!(d.canStop && d.runId) }]"
        >
          <button
            v-if="d.action === 'open' && d.runId"
            type="button"
            class="cap-li-main is-clickable"
            :aria-label="`打开子智能体 ${d.label || d.runId}`"
            @click="openSubagent(d)"
          >
            <span class="cap-dot" aria-hidden="true">
              <IconSpan v-if="d.state === 'done'" name="check" :size="11" />
              <IconSpan
                v-else-if="d.state === 'failed' || d.state === 'cancelled' || d.state === 'lost'"
                name="x"
                :size="11"
              />
            </span>
            <span class="cap-dt">
              <b v-if="d.label">{{ d.label }}</b>
              <span :title="d.text">{{ d.text }}</span>
            </span>
            <span v-if="detailElapsed(d)" class="cap-elapsed">{{ detailElapsed(d) }}</span>
          </button>
          <button
            v-else-if="d.path"
            type="button"
            class="cap-li-main is-clickable"
            :aria-label="`查看 ${d.text} 的改动`"
            :title="`查看 ${d.text} 的改动`"
            @click="openFileDiff(d)"
          >
            <img class="cap-ficon" :src="fileIconUrl(d.path)" alt="" aria-hidden="true" />
            <span class="cap-dt">
              <b v-if="d.label">{{ d.label }}</b>
              <span>{{ d.text }}</span>
            </span>
            <span v-if="typeof d.added === 'number' && typeof d.removed === 'number'" class="cap-diff">
              <b class="cap-add">+{{ d.added }}</b> <b class="cap-del">−{{ d.removed }}</b>
            </span>
          </button>
          <div v-else class="cap-li-main">
            <span class="cap-dot" aria-hidden="true">
              <IconSpan v-if="d.state === 'done'" name="check" :size="11" />
              <IconSpan
                v-else-if="d.state === 'failed' || d.state === 'cancelled' || d.state === 'lost'"
                name="x"
                :size="11"
              />
            </span>
            <span class="cap-dt">
              <b v-if="d.label">{{ d.label }}</b>
              <span>{{ d.text }}</span>
            </span>
            <span v-if="detailElapsed(d)" class="cap-elapsed">{{ detailElapsed(d) }}</span>
          </div>
          <button
            v-if="d.canStop && d.runId"
            type="button"
            class="cap-stop"
            :disabled="!!stopping[d.runId]"
            :aria-label="`停止 ${d.label || '子智能体'}`"
            @click.stop="stopSubagent(d)"
          >
            停止
          </button>
        </li>
      </ul>
      <button v-if="openItem.id === 'files'" type="button" class="cap-foot" @click="openAllFiles">查看全部文件</button>
      <button v-else-if="openItem.directoryCount" type="button" class="cap-foot cap-foot-dir" @click="openDirectory">
        子智能体目录 · {{ openItem.directoryCount }} ›
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 输入框上方状态胶囊行（ZCode 参考模仿 Q2-1）。
 *
 * 交互对齐 ZCode：固定顺序、有内容才显示、同一时间只开一个向上浮层；
 * 点击同一颗 / 点外部 / Escape / 内容消失 / 切换为另一组 id 时关闭浮层。
 * 子智能体明细支持点击打开只读子会话、行尾停止（请求上浮父会话处理），
 * 底部目录按钮打开「子智能体目录」页签；运行中耗时用独立秒级时钟刷新。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';
import { fileIconUrl } from './fileIcon';
import { filePanel } from './filePanel';
import { formatElapsed, timeMs } from './subagent/subagentStore';
import type { StatusCapsuleDetail, StatusCapsuleId, StatusCapsuleItem } from './statusCapsules';

const props = defineProps<{ items: StatusCapsuleItem[] }>();

const emit = defineEmits<{
  'open-subagent': [runId: string];
  'stop-subagent': [runId: string, done: (ok: boolean) => void];
  'open-directory': [];
  'open-file-diff': [path: string];
}>();

const rootEl = ref<HTMLElement | null>(null);
const openId = ref<StatusCapsuleId | ''>('');
const stopping = ref<Record<string, boolean>>({});
const tickNow = ref(Date.now());
let elapsedTimer: ReturnType<typeof setInterval> | null = null;

const openItem = computed(() => props.items.find((i) => i.id === openId.value) ?? null);

const ICONS: Record<StatusCapsuleId, string> = {
  todo: 'clipboard',
  files: 'file',
  hitl: 'warn',
  activity: 'loader-circle',
  subagents: 'bot'
};
function iconOf(id: StatusCapsuleId): string {
  return ICONS[id] ?? 'circle';
}
function toggle(id: StatusCapsuleId) {
  openId.value = openId.value === id ? '' : id;
}
/** Q10-02 / Q9-26：关闭胶囊浮层；refocus=true 时把焦点还给打开它的胶囊按钮，Esc 关闭后焦点不丢 */
function closePop(refocus = false) {
  if (!openId.value) return;
  const id = openId.value;
  openId.value = '';
  if (refocus) {
    void nextTick(() => {
      rootEl.value?.querySelector<HTMLElement>(`[data-cap-id="${id}"]`)?.focus();
    });
  }
}
function hasOpenPop(): boolean {
  return !!openId.value;
}
function escClosePop(): boolean {
  if (!openId.value) return false;
  closePop(true);
  return true;
}
function onDocPointer(e: Event) {
  if (!openId.value) return;
  const el = rootEl.value;
  if (el && e.target instanceof Node && el.contains(e.target)) return;
  closePop();
}
function onDocKey(e: KeyboardEvent) {
  if (e.key !== 'Escape' || !openId.value || e.defaultPrevented) return;
  // 先关浮层并吃掉按键：宿主 onPageEsc 看到 defaultPrevented 就不再落到 stop
  e.preventDefault();
  e.stopPropagation();
  closePop(true);
}
function closeIfGone() {
  if (openId.value && !props.items.some((i) => i.id === openId.value)) {
    closePop();
  }
}
// 这四个入口都是「关掉浮层 + 打开右栏」：浮层连同里面刚点的按钮一起移除，所以关闭时把焦点还给胶囊按钮，
// 不然键盘用户的焦点会掉到页面底部（审查回修 P2-5 / R5 逻辑席 P2-1：修的是这一类入口，不只「打开子智能体」一处）
function openAllFiles() {
  closePop(true);
  filePanel.openList();
}
function openSubagent(d: StatusCapsuleDetail) {
  if (d.runId) {
    closePop(true);
    emit('open-subagent', d.runId);
  }
}
function stopSubagent(d: StatusCapsuleDetail) {
  const runId = d.runId;
  if (!runId || stopping.value[runId]) {
    return;
  }
  stopping.value = { ...stopping.value, [runId]: true };
  // 父组件在请求结束时回调：成功 → 继续禁用，直到该子体不再可停止（见下方 watch）；失败 → 立刻恢复可点
  emit('stop-subagent', runId, (ok: boolean) => {
    if (ok || !stopping.value[runId]) {
      return;
    }
    const next = { ...stopping.value };
    delete next[runId];
    stopping.value = next;
  });
}
function openDirectory() {
  closePop(true);
  emit('open-directory');
}
/** Q10-15：文件变更明细点击 → 右栏审查页签直达该文件的改动 */
function openFileDiff(d: StatusCapsuleDetail) {
  if (d.path) {
    closePop(true);
    emit('open-file-diff', d.path);
  }
}

/** 运行中子体的耗时：startedAt 存在时每秒重算；已结束用 elapsedMs 定格 */
function detailElapsed(d: StatusCapsuleDetail): string {
  if (d.state === 'active' && d.startedAt != null) {
    const started = timeMs(d.startedAt);
    if (started > 0) {
      return formatElapsed(Math.max(0, tickNow.value - started));
    }
  }
  if (typeof d.elapsedMs === 'number') {
    return formatElapsed(d.elapsedMs);
  }
  return '';
}

const hasActiveElapsed = computed(() =>
  props.items.some((it) => it.details.some((d) => d.state === 'active' && d.startedAt != null))
);
function syncElapsedTimer() {
  if (hasActiveElapsed.value) {
    if (!elapsedTimer) {
      tickNow.value = Date.now();
      elapsedTimer = setInterval(() => {
        tickNow.value = Date.now();
      }, 1000);
    }
  } else if (elapsedTimer) {
    clearInterval(elapsedTimer);
    elapsedTimer = null;
  }
}

watch(() => props.items.map((i) => i.id).join(','), closeIfGone);
// 停止请求完成后该 run 不再活跃/从列表消失：清掉请求中标记，允许后续新状态交互
watch(
  () => props.items,
  (items) => {
    const ids = Object.keys(stopping.value);
    if (!ids.length) {
      return;
    }
    const next: Record<string, boolean> = {};
    let changed = false;
    for (const id of ids) {
      const stillStoppable = items.some((it) => it.details.some((d) => d.runId === id && !!d.canStop));
      if (stillStoppable) {
        next[id] = true;
      } else {
        changed = true;
      }
    }
    if (changed) {
      stopping.value = next;
    }
  }
);

defineExpose({ hasOpenPop, escClosePop });
watch(hasActiveElapsed, syncElapsedTimer, { immediate: true });
onMounted(() => {
  document.addEventListener('pointerdown', onDocPointer);
  document.addEventListener('keydown', onDocKey);
});
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocPointer);
  document.removeEventListener('keydown', onDocKey);
  if (elapsedTimer) {
    clearInterval(elapsedTimer);
    elapsedTimer = null;
  }
});
</script>

<style lang="scss" scoped>
html[data-palette='zcode'] .status-caps {
  --cap-warn-border: color-mix(in srgb, var(--color-warning) 35%, transparent);
  --cap-done-border: color-mix(in srgb, var(--color-success) 45%, transparent);
}
.status-caps {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 4px 8px;
  width: 100%;
  max-width: calc(var(--dcs-col-max, 720px) - 16px);
  margin: 0 auto;
}
.cap {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  max-width: 100%;
  padding: 0 10px;
  border: 1px solid var(--color-border, var(--bd, rgba(13, 13, 13, 0.1)));
  border-radius: 999px;
  background: var(--color-card, var(--panel, #fff));
  color: var(--color-foreground-subtle, var(--mut, #52525b));
  font-family: inherit;
  font-size: 14px;
  line-height: 1;
  cursor: pointer;
  transition:
    border-color 0.16s,
    background-color 0.16s,
    color 0.16s;
}
.cap:hover,
.cap.open {
  border-color: var(--color-border-hover, var(--text, #0d0d0d));
  background: var(--color-hover, var(--bg, #f6f4ef));
  color: var(--color-foreground, var(--text, #0d0d0d));
}
.cap.ok {
  color: var(--color-success, var(--el-color-success));
}
.cap.warn {
  border-color: var(--cap-warn-border, var(--el-color-warning-light-5));
  background: var(--color-warning-surface, var(--el-color-warning-light-9));
  color: var(--color-warning-surface-foreground, var(--el-color-warning-dark-2));
}
.cap-ico {
  flex: none;
}
.cap-lab {
  flex: none;
  font-weight: 500;
}
.cap-sum {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 14rem;
  color: var(--color-foreground, var(--text, #0d0d0d));
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.cap-pop {
  position: absolute;
  left: 50%;
  transform: translateX(-50%);
  bottom: calc(100% + 8px);
  z-index: 6;
  width: min(320px, 100%);
  max-height: min(60dvh, calc(100dvh - 160px));
  overflow: auto;
  padding: 12px;
  border: 1px solid var(--color-border, var(--bd, rgba(13, 13, 13, 0.1)));
  border-radius: 12px;
  background: var(--color-popover, var(--panel, #fff));
  box-shadow: var(--shadow-status-panel, 0 8px 24px rgba(13, 13, 13, 0.12));
  color: var(--color-foreground, var(--text, #0d0d0d));
}
.cap-pop-hd {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  line-height: 20px;
}
.cap-hint {
  margin: 0 0 8px;
  color: var(--color-foreground-subtle, var(--mut, #52525b));
  font-size: 12px;
  line-height: 18px;
}
.cap-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.cap-li {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 5px 0;
  border-top: 1px solid var(--color-border, var(--el-border-color-extra-light, #f0efe9));
  font-size: 13px;
  line-height: 19px;
}
.cap-li:first-child {
  border-top: 0;
}
.cap-li-main {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  flex: 1 1 auto;
  min-width: 0;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
}
.cap-li-main.is-clickable {
  cursor: pointer;
}
.cap-li-main.is-clickable:hover .cap-dt > span,
.cap-li-main.is-clickable:hover .cap-dt b {
  color: var(--color-foreground, var(--text, #0d0d0d));
}
.cap-dot {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 14px;
  height: 14px;
  margin-top: 2px;
  flex: none;
  border: 1px solid var(--color-border-hover, var(--bd, rgba(13, 13, 13, 0.2)));
  border-radius: 999px;
  color: var(--color-success, var(--el-color-success));
}
.cap-ficon {
  flex: none;
  width: 16px;
  height: 16px;
  margin-top: 1px;
}
.cap-dt {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1 1 auto;
}
.cap-dt > span {
  overflow-wrap: anywhere;
}
.cap-li-main.is-clickable .cap-dt > span {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cap-elapsed {
  flex: none;
  margin-left: auto;
  padding-left: 8px;
  color: var(--color-foreground-subtle, var(--mut, #52525b));
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.cap-diff {
  flex: none;
  margin-left: auto;
  padding-left: 8px;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.cap-add {
  color: var(--dcs-color-success);
  font-weight: 600;
}
.cap-del {
  color: var(--dcs-color-danger);
  font-weight: 600;
}
.cap-stop {
  flex: none;
  height: 22px;
  padding: 0 8px;
  border: 1px solid var(--color-border, var(--el-border-color));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--panel, #fff));
  color: var(--el-color-danger);
  font: inherit;
  font-size: 12px;
  line-height: 20px;
  cursor: pointer;
}
.cap-stop:hover {
  border-color: var(--el-color-danger);
}
.cap-stop:disabled {
  opacity: 0.55;
  cursor: default;
}
.cap-foot {
  display: block;
  width: 100%;
  margin-top: 8px;
  padding: 6px 0 2px;
  border: 0;
  border-top: 1px solid var(--color-border, var(--el-border-color-extra-light, #f0efe9));
  background: none;
  color: var(--color-foreground-subtle, var(--mut, #52525b));
  font: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}
.cap-foot:hover {
  color: var(--color-foreground, var(--text, #0d0d0d));
}
/* 手机档（<768px）不提供子智能体目录页签，胶囊底部目录入口同步隐藏（P2-02） */
@media (max-width: 767px) {
  .cap-foot-dir {
    display: none;
  }
}
.cap-li.done .cap-dot {
  border-color: var(--cap-done-border, var(--el-color-success-light-3));
  background: var(--color-success-surface, var(--el-color-success-light-9));
}
.cap-li.failed .cap-dot {
  border-color: var(--el-color-danger);
  background: var(--dcs-color-danger-light-9);
  color: var(--el-color-danger);
}
.cap-li.cancelled .cap-dot,
.cap-li.lost .cap-dot {
  border-color: var(--dcs-text-placeholder);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-secondary);
}
.cap-li.active .cap-dot {
  border-color: var(--color-ask-foreground, var(--el-color-primary));
  box-shadow: inset 0 0 0 3px var(--color-ask-surface, var(--el-color-primary-light-9));
}
.cap-dt b {
  font-size: 12px;
  font-weight: 600;
  color: var(--color-foreground-subtle, var(--mut, #52525b));
}
.cap-dt span {
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.spin {
  animation: cap-spin 1s linear infinite;
}
@keyframes cap-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (prefers-reduced-motion: reduce) {
  .spin {
    animation: none;
  }
}
@media (max-width: 560px) {
  .cap-sum {
    max-width: 9rem;
  }
}
</style>
