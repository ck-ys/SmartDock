<template>
  <div v-if="expertId !== null" class="exd-mask" role="presentation" @click.self="emit('close')">
    <div ref="dialogEl" class="exd-dialog" role="dialog" aria-modal="true" aria-label="专家详情" tabindex="-1" @keydown="onDialogKeydown">
      <!-- 读取中 / 失败态的关闭钮：正常态的关闭在头部操作区，这两个态没有头部，所以要单独放一个（右上角） -->
      <button v-if="!detail" type="button" class="exd-close exd-close-float" aria-label="关闭" @click="emit('close')">
        <IconSpan name="x" :size="14" />
      </button>
      <div v-if="loading" class="exd-state">正在读取专家详情…</div>
      <div v-else-if="errorText" class="exd-state" role="alert">
        <b>{{ errorText }}</b>
        <button type="button" class="exd-btn exd-retry" @click="load">重试</button>
      </div>

      <template v-else-if="detail">
        <header class="exd-head">
          <ExpertAvatar class="exd-av" :name="detail.name" :color="detail.color" :icon="detail.icon" :size="44" />
          <div class="exd-head-tx">
            <div class="exd-name-row">
              <h2 class="exd-name">{{ detail.name }}</h2>
              <span class="exd-cat">{{ detail.category || '未分类' }}</span>
              <span v-if="packageSourceTag" class="exd-pkg" :title="packageSourceTag">{{ packageSourceTag }}</span>
            </div>
            <button v-if="isExpertCallable(detail)" type="button" class="exd-call" @click="onSummon">
              {{ expertCallLabel(isAdmin) }} <IconSpan name="arrow-up-right" :size="11" />
            </button>
          </div>
          <div class="exd-head-ops">
            <template v-if="canToggle">
              <span class="exd-toggle-label">{{ detail.enabled ? '已启用' : '已停用' }}</span>
              <button
                type="button"
                class="exd-switch"
                role="switch"
                :aria-checked="detail.enabled ? 'true' : 'false'"
                aria-label="启用专家"
                :disabled="toggleBusy"
                @click="onToggle"
              >
                <span class="exd-knob" />
              </button>
            </template>
            <button v-if="canViewPrompt" type="button" class="exd-btn exd-prompt-btn" @click="promptOpen = !promptOpen">查看提示词</button>
          </div>
          <!-- 关闭钮放在操作区之后、与它平级：手机档操作区换到第二行时，关闭钮仍留在右上角（2026-12-22 真机 390 读图） -->
          <button type="button" class="exd-close" aria-label="关闭" @click="emit('close')">
            <IconSpan name="x" :size="14" />
          </button>
        </header>

        <p v-if="toggleError" class="exd-error" role="alert">{{ toggleError }}</p>

        <p class="exd-desc">{{ detail.description || '暂无简介' }}</p>

        <div v-if="detail.tags?.length" class="exd-tags" aria-label="标签">
          <span v-for="t in detail.tags" :key="t" class="exd-tag">{{ t }}</span>
        </div>

        <p v-if="kbSummary" class="exd-kb" data-exd-kb>知识来源：{{ kbSummary }}</p>

        <div class="exd-facts">
          <div class="exd-fact">
            <b>{{ expertTypeLabel(detail) }}</b>
            <span>类型</span>
          </div>
          <div class="exd-fact">
            <b>{{ expertCapabilityText(detail) }}</b>
            <span>能力</span>
          </div>
          <div class="exd-fact">
            <b>同租户</b>
            <span>可见范围</span>
          </div>
        </div>

        <section class="exd-prompts" aria-label="专家帮你做">
          <h3 class="exd-section-title">专家帮你做</h3>
          <ul class="exd-prompt-list">
            <li v-for="(p, i) in prompts" :key="i" class="exd-prompt-row">
              <!-- 问法只可复制、不可点（板上只写「可复制」；要召唤用上面的按钮） -->
              <span class="exd-prompt">{{ p }}</span>
              <button type="button" class="exd-copy" :aria-label="`复制问法 ${i + 1}`" @click="onCopy(p)">
                <IconSpan name="clipboard" :size="13" />
              </button>
            </li>
          </ul>
        </section>

        <section v-if="promptOpen && canViewPrompt" class="exd-system">
          <h3 class="exd-section-title">提示词（只读）</h3>
          <pre class="exd-prompt-text">{{ detail.systemPrompt }}</pre>
        </section>

        <footer class="exd-foot">{{ footerText }}</footer>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 专家详情弹窗（2026-12-22 工单 D）：
 * 头部：头像 + 名称 + 分类 + 「召唤 / 使用」；管理员对已共享 / 已停用的专家（含预置）显示启用开关；
 * 「查看提示词」仅作者与管理员可见（成员没有入口，数据里也拿不到）；关闭。
 * 正文：简介、标签、三格说明（类型 / 能力 / 可见范围）、专家帮你做（示例问法 + 复制按钮；文字不可点）。
 * 底部一行：示例问法 N 条 · 状态徽标 · 同租户可见；不显示专家编号 / 使用量 / 排名 / 付费标签（来自专家包的只多一个来源标签）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';
import { useUserStore } from '@/store/modules/user';
import {
  expertCallLabel,
  expertCapabilityText,
  expertDetailFooterText,
  expertErrorMessage,
  expertKbBindingSummary,
  expertPackageSourceLabel,
  expertTypeLabel,
  getExpert,
  isExpertCallable,
  toggleExpert,
  type ExpertDetailVo
} from '@/api/smartdock/assistant/expert';
import { setPendingExpert, toExpertPick } from '@/views/smartdock/agent/bridge';

const props = defineProps<{
  expertId: number | string | null;
  canManage?: boolean;
}>();

const emit = defineEmits<{
  close: [];
  updated: [];
}>();

const router = useRouter();
const userStore = useUserStore();

const loading = ref(false);
const errorText = ref('');
const detail = ref<ExpertDetailVo | null>(null);
const packageSourceTag = computed(() => (detail.value ? expertPackageSourceLabel(detail.value) : ''));
const promptOpen = ref(false);
const toggleBusy = ref(false);
const toggleError = ref('');

let loadSeq = 0;

async function load() {
  const id = props.expertId;
  if (id === null || id === undefined) return;
  const my = ++loadSeq;
  loading.value = true;
  errorText.value = '';
  promptOpen.value = false;
  toggleError.value = '';
  try {
    const d = await getExpert(id);
    if (my !== loadSeq) return;
    if (!d) {
      detail.value = null;
      errorText.value = '专家详情读取失败';
    } else {
      detail.value = d;
    }
  } catch (e: unknown) {
    if (my !== loadSeq) return;
    detail.value = null;
    errorText.value = expertErrorMessage(e, '专家详情读取失败');
  } finally {
    if (my === loadSeq) loading.value = false;
  }
}

watch(
  () => props.expertId,
  (id) => {
    if (id === null || id === undefined) {
      loadSeq += 1;
      loading.value = false;
      errorText.value = '';
      detail.value = null;
      return;
    }
    void load();
  },
  { immediate: true }
);

const dialogEl = ref<HTMLElement | null>(null);
let previouslyFocused: HTMLElement | null = null;

/** 弹窗打开时把焦点放进弹窗、关闭后还给原来那个按钮（2026-12-25 顺手必修 4：焦点不能落在页面上） */
watch(
  () => props.expertId,
  (id, prev) => {
    if (id !== null && id !== undefined) {
      if (prev === null || prev === undefined) previouslyFocused = document.activeElement as HTMLElement | null;
      void nextTick(() => dialogEl.value?.focus?.());
    } else if (prev !== null && prev !== undefined) {
      restoreFocus();
    }
  },
  { immediate: true }
);

function restoreFocus() {
  const target = previouslyFocused;
  previouslyFocused = null;
  if (target && target.isConnected) target.focus?.();
}

/** Tab 焦点圈在弹窗里：焦点不能在弹窗打开时跑到背后的页面上 */
function onDialogKeydown(e: KeyboardEvent) {
  if (e.key !== 'Tab') return;
  const root = dialogEl.value;
  if (!root) return;
  const items = Array.from(
    root.querySelectorAll<HTMLElement>('button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])')
  );
  if (!items.length) {
    e.preventDefault();
    root.focus?.();
    return;
  }
  const first = items[0];
  const last = items[items.length - 1];
  const active = document.activeElement as HTMLElement | null;
  if (e.shiftKey) {
    if (active === first || active === root || !root.contains(active)) {
      e.preventDefault();
      last.focus();
    }
  } else if (active === last) {
    e.preventDefault();
    first.focus();
  }
}

/** Esc 关弹窗；提示词展开时第一次 Esc 只收起提示词。挂在 document 上——弹窗里不一定有焦点元素 */
function onDocKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape' || props.expertId === null || props.expertId === undefined) return;
  if (promptOpen.value) {
    promptOpen.value = false;
    return;
  }
  e.stopPropagation();
  emit('close');
}

onMounted(() => {
  document.addEventListener('keydown', onDocKeydown);
});
onBeforeUnmount(() => {
  document.removeEventListener('keydown', onDocKeydown);
  restoreFocus();
});

const isAdmin = computed(() => props.canManage === true);
const isAuthor = computed(() => {
  const owner = detail.value?.ownerId;
  const uid = String(userStore.userId ?? '').trim();
  return owner !== null && owner !== undefined && uid !== '' && String(owner) === uid;
});
const canViewPrompt = computed(() => {
  if (!isAdmin.value && !isAuthor.value) return false;
  const p = detail.value?.systemPrompt;
  return typeof p === 'string' && p.trim() !== '';
});
// 预置专家可启停不可删（计划 3.4），和列表批量启停同一口径：只看管理员 + 已共享 / 已停用
const canToggle = computed(() => {
  const d = detail.value;
  if (!isAdmin.value || !d) return false;
  return d.publishStatus === 'shared' || d.publishStatus === 'disabled';
});

const prompts = computed(() =>
  (detail.value?.quickPrompts ?? []).filter((p): p is string => typeof p === 'string' && p.trim() !== '')
);
const footerText = computed(() => (detail.value ? expertDetailFooterText(detail.value) : ''));
const kbSummary = computed(() => (detail.value ? expertKbBindingSummary(detail.value.kbBinding) : ''));

async function onToggle() {
  const d = detail.value;
  if (!d || toggleBusy.value) return;
  const prevEnabled = d.enabled;
  const next = !prevEnabled;
  toggleError.value = '';
  detail.value = { ...d, enabled: next };
  toggleBusy.value = true;
  try {
    const saved = await toggleExpert(d.id, next);
    if (saved) detail.value = { ...(detail.value as ExpertDetailVo), ...saved };
    emit('updated');
  } catch (e: unknown) {
    if (detail.value) detail.value = { ...detail.value, enabled: prevEnabled };
    toggleError.value = expertErrorMessage(e, '启用状态保存失败，请稍后重试');
  } finally {
    toggleBusy.value = false;
  }
}

function onSummon() {
  if (!detail.value) return;
  setPendingExpert(toExpertPick(detail.value));
  emit('close');
  void router.push('/agent');
}

async function copyText(text: string): Promise<boolean> {
  try {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    /* 落到 execCommand 兜底 */
  }
  try {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', '');
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand('copy');
    ta.remove();
    return ok;
  } catch {
    return false;
  }
}

async function onCopy(text: string) {
  const ok = await copyText(text);
  if (ok) ElMessage.success('已复制');
  else ElMessage.error('复制失败，请手动复制');
}
</script>

<style lang="scss" scoped>
.exd-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: color-mix(in srgb, var(--app-text) 28%, transparent);
}

.exd-dialog {
  position: relative;
  width: min(760px, 100%);
  max-height: calc(100vh - 32px);
  overflow-y: auto;
  box-sizing: border-box;
  padding: 20px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
  font-size: 13px;
  line-height: 1.5;
  box-shadow: var(--shadow-status-panel);
}

.exd-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 24px;
  text-align: center;

  b {
    font-size: 14px;
  }
}

.exd-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
}

.exd-head-tx {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  flex: 1;
  min-width: 0;
}
.exd-name-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}
.exd-name {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.exd-cat {
  color: var(--app-muted);
  font-size: 13px;
  overflow-wrap: anywhere;
}
.exd-pkg {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  overflow-wrap: anywhere;
}

.exd-call {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 26px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: var(--app-text);
  color: var(--app-surface);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.exd-head-ops {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  flex: none;
  margin-left: auto;
}
.exd-toggle-label {
  color: var(--app-muted);
  font-size: 12px;
}

.exd-switch {
  position: relative;
  flex: none;
  width: 32px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  font-size: inherit;
  cursor: pointer;

  .exd-knob {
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

    .exd-knob {
      transform: translateX(14px);
      background: var(--app-surface);
    }
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}

.exd-btn {
  min-height: 30px;
  padding: 0 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
  }
}

.exd-close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--app-muted);
  font-size: inherit;
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
}
.exd-close-float {
  position: absolute;
  top: 10px;
  right: 10px;
}

.exd-error {
  margin: 8px 0 0;
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.exd-desc {
  margin: 12px 0 0;
  color: var(--app-muted);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.exd-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.exd-tag {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.exd-kb {
  margin: 10px 0 0;
  color: var(--app-muted);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.exd-facts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-top: 14px;
  padding: 12px 0;
  border-top: 1px solid var(--app-rule);
  border-bottom: 1px solid var(--app-rule);
}
.exd-fact {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  min-width: 0;
  text-align: center;

  b {
    font-size: 14px;
    font-weight: 600;
    overflow-wrap: anywhere;
  }
  span {
    color: var(--app-muted);
    font-size: 12px;
  }
}

.exd-prompts {
  margin-top: 14px;
}
.exd-section-title {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 600;
}
.exd-prompt-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.exd-prompt-row {
  display: flex;
  align-items: stretch;
  gap: 6px;
  min-width: 0;
}
.exd-prompt {
  flex: 1;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 13px;
  text-align: left;
  overflow-wrap: anywhere;
}
.exd-copy {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: inherit;
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
}

.exd-system {
  margin-top: 14px;
}
.exd-prompt-text {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.exd-foot {
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--app-rule);
  color: var(--app-faint);
  font-size: 12px;
  overflow-wrap: anywhere;
}

@media (max-width: 640px) {
  .exd-mask {
    align-items: flex-end;
    padding: 0;
  }
  .exd-dialog {
    width: 100%;
    max-height: 92vh;
    border-top-left-radius: var(--dcs-radius-lg);
    border-top-right-radius: var(--dcs-radius-lg);
    padding: 16px 16px calc(16px + env(safe-area-inset-bottom));
  }
  /* 头部两行：第一行 头像 + 名称（不折行，超长省略）+ 关闭；第二行 开关与「查看提示词」。
     之前开关那一排和名称抢第一行，四个字的名称被挤成「周报 / 助手」两行、六个字的挤成三行（2026-12-22 真机 390 读图） */
  .exd-head {
    flex-wrap: wrap;
    row-gap: 10px;
  }
  .exd-head-tx {
    flex: 1 1 0;
  }
  .exd-name-row {
    flex-wrap: nowrap;
  }
  .exd-name {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .exd-head-ops {
    order: 3;
    flex: 1 1 100%;
    justify-content: flex-start;
    margin-left: 0;
    /* 与名称左缘对齐：头像 44 + 间距 12 */
    padding-left: 56px;
  }
  .exd-btn,
  .exd-close,
  .exd-call,
  .exd-copy,
  .exd-prompt {
    min-height: 44px;
  }
  /* 开关是「大一号的胶囊」（52 × 30，圆点 22），不是 44 × 44 的圆——
     之前把轨道撑成正圆，圆点钉在左上角，开和关看起来一个样（2026-12-22 真机 390 读图）；触控目标用透明点击区撑到 ≥ 44px */
  .exd-switch {
    width: 52px;
    height: 30px;

    .exd-knob {
      top: 3px;
      left: 3px;
      width: 22px;
      height: 22px;
    }
    &[aria-checked='true'] .exd-knob {
      transform: translateX(22px);
    }
    &::after {
      content: '';
      position: absolute;
      inset: -7px;
    }
  }
  .exd-close {
    width: 44px;
    height: 44px;
  }
  .exd-copy {
    width: 44px;
  }
}
</style>
