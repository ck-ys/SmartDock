<template>
  <el-drawer
    :model-value="modelValue"
    :size="drawerSize"
    :with-header="false"
    append-to-body
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <div v-if="current" class="mkt-detail">
      <div class="mkt-detail-head">
        <span class="mkt-detail-ico"><IconSpan :name="kindIcon(current.kind)" :size="15" /></span>
        <b class="mkt-detail-title">{{ current.name }}</b>
        <span class="mkt-detail-ver">v{{ current.installed ? current.installedVersion || current.version : current.version }}</span>
        <span class="mkt-badge" :class="kindTone">{{ kindLabel(current.kind) }}</span>
        <button class="mkt-detail-x" type="button" aria-label="关闭详情" @click="close">
          <IconSpan name="x" :size="14" />
        </button>
      </div>
      <p class="mkt-detail-src">来源：{{ current.sourceName }}<span v-if="current.sourceMissing">（已删除）</span></p>

      <div v-if="loading" class="mkt-detail-loading" aria-label="正在读取详情">
        <div v-for="i in 4" :key="i" class="mkt-detail-skel" />
      </div>

      <div v-else-if="error" class="mkt-detail-state">
        <b>详情没读出来</b>
        <button class="mkt-detail-btn" type="button" @click="fetchDetail">重试</button>
      </div>

      <template v-else-if="detail">
        <p class="mkt-detail-sum">{{ detail.summary }}</p>
        <p class="mkt-detail-bound">市场只提供声明式资产（技能包、连接器、主题），不提供可执行或 UI 代码插件运行时。</p>

        <section class="mkt-detail-sec">
          <h3>包含什么</h3>
          <!-- 技能包：列出装进来的是哪几个技能、最低什么角色 -->
          <ul v-if="current.kind === 'SKILL_PACK'" class="mkt-detail-list">
            <li v-for="s in payloadSkills" :key="s.skillId" class="mkt-detail-li">
              <span>{{ s.name }}</span>
              <span class="mkt-detail-role">最低角色：{{ s.minRole }}</span>
            </li>
            <li v-if="payloadSkills.length === 0" class="mkt-detail-li empty">详情里没有列出技能清单。</li>
          </ul>
          <!-- 连接器：传输方式 / 服务主机 / 是否只读 -->
          <dl v-else-if="current.kind === 'CONNECTOR'" class="mkt-detail-kv">
            <div class="mkt-detail-kvrow"><dt>传输方式</dt><dd>{{ payload.transportType || '—' }}</dd></div>
            <div class="mkt-detail-kvrow"><dt>服务主机</dt><dd class="mkt-detail-url">{{ payload.url || '—' }}</dd></div>
            <div class="mkt-detail-kvrow"><dt>是否只读</dt><dd>{{ payload.readOnly || '—' }}</dd></div>
          </dl>
          <!-- 主题：拿现有色板令牌画两块色样，不引入新颜色常量 -->
          <template v-else>
            <div class="mkt-detail-palette">
              <span class="mkt-detail-swatch" :style="{ background: 'var(--d-bg)' }">底色</span>
              <span class="mkt-detail-swatch dark" :style="{ background: 'var(--d-fg)', color: 'var(--d-bg)' }">文字色</span>
            </div>
            <p v-if="payload.palette" class="mkt-detail-hint">{{ payload.palette }}</p>
          </template>
        </section>

        <section class="mkt-detail-sec">
          <h3>更新日志</h3>
          <p class="mkt-detail-changelog">{{ detail.changelog || '暂无更新日志。' }}</p>
        </section>

        <section class="mkt-detail-sec">
          <h3>要求</h3>
          <p class="mkt-detail-req" :class="{ warn: !current.compatible }">
            需要 SmartDock ≥ {{ current.minAppVersion }}，当前 {{ appVersion || '—' }}
          </p>
          <p v-if="!current.compatible && current.incompatibleReason" class="mkt-detail-req warn">{{ current.incompatibleReason }}</p>
        </section>
      </template>

      <div class="mkt-detail-foot">
        <button class="mkt-detail-btn" type="button" @click="close">关闭</button>
        <button
          v-for="s in action.secondary"
          :key="s.action"
          class="mkt-detail-btn"
          type="button"
          :disabled="s.disabled || busy"
          @click="emit('run', s.action)"
        >
          {{ s.label }}
        </button>
        <button
          v-if="action.primary"
          class="mkt-detail-btn primary"
          :class="{ disabled: action.primary.disabled }"
          type="button"
          :disabled="action.primary.disabled || busy"
          @click="!action.primary.disabled && emit('run', action.primary.action)"
        >
          {{ action.primary.label }}
        </button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
/**
 * 扩展详情抽屉（工单 F3 §3.6）：名称 / 版本 / 来源 / 类型徽标、摘要、「包含什么」、更新日志、「要求」。
 * 打开时拉一次详情（骨架 → 内容 / 失败重试）；底部动作复用 cardAction，只发事件，
 * 确认与 API 由目录页统一管（动作成功后目录刷新，脚下的按钮状态随 props.item 自动跟着变）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { getMarketDetail, type MarketDetail, type MarketItem } from '@/api/smartdock/market';
import { cardAction, kindIcon, kindLabel, type MarketAction } from './marketActions';

const props = defineProps<{
  modelValue: boolean;
  /** 目录里的这条扩展（动作成功后随目录刷新，徽标 / 按钮保持新鲜） */
  item: MarketItem | null;
  appVersion: string;
  /** 这条扩展的动作正在进行（目录页的 busyKey 传进来，脚下按钮进 loading 防重复点） */
  busy: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
  (e: 'run', action: MarketAction): void;
}>();

const current = computed(() => props.item);
const detail = ref<MarketDetail | null>(null);
const loading = ref(false);
const error = ref(false);

const payload = computed(() => detail.value?.payloadSummary ?? {});
const payloadSkills = computed(() => payload.value.skills ?? []);
// 目录条目优先（动作后随目录刷新）；目录里还没有时拿详情兜底
const action = computed(() => cardAction((current.value ?? detail.value) as MarketItem));

const kindTone = computed(() => (current.value?.installed ? 'on' : ''));

async function fetchDetail() {
  const key = current.value?.extKey;
  if (!key) return;
  loading.value = true;
  error.value = false;
  try {
    const res = await getMarketDetail(key);
    detail.value = (res as unknown as { data?: MarketDetail })?.data ?? null;
  } catch {
    // 错误 toast 由 request 拦截器统一弹；抽屉内切到失败态给一枚重试
    error.value = true;
  } finally {
    loading.value = false;
  }
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      detail.value = null;
      void fetchDetail();
    }
  }
);

const narrow = ref(false);
const drawerSize = computed(() => (narrow.value ? '100%' : '520px'));
const syncNarrow = () => {
  narrow.value = typeof window !== 'undefined' && window.innerWidth <= 768;
};

onMounted(() => {
  syncNarrow();
  window.addEventListener('resize', syncNarrow);
});
onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNarrow);
});

function close() {
  emit('update:modelValue', false);
}
</script>

<style lang="scss" scoped>
/* 调色板沿用目录页一家（抽屉 teleport 到 body，自带一份语义别名；值全部指向全局令牌）。
   --app-* 挂在 html 上，teleport 到 body 也继承得到。文字三档与动作色口径同 modules/index.vue。 */
.mkt-detail {
  --d-bd: var(--app-border);
  --d-bd-soft: var(--app-rule);
  --d-bg: var(--app-ground);
  --d-panel: var(--app-surface);
  --d-fg: var(--app-text);
  --d-mut: var(--app-faint);
  --d-faint: var(--el-text-color-placeholder);
  --d-fill: var(--app-raised);
  --d-ok-bg: var(--el-color-success-light-9);
  --d-ok-tx: var(--el-color-success);
  --d-warn-bg: var(--el-color-warning-light-9);
  --d-warn-tx: var(--el-color-warning);
  display: flex;
  flex-direction: column;
  min-height: 100%;
  color: var(--d-fg);
  font-size: 13px;
  line-height: 1.5;
}

.mkt-detail-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.mkt-detail-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--d-fill);
  color: var(--d-fg);
}
.mkt-detail-title {
  min-width: 0;
  font-size: 15px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mkt-detail-ver {
  flex: none;
  color: var(--d-faint);
  font-size: 12px;
}
.mkt-badge {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--d-fill);
  color: var(--d-mut);
  font-size: 12px;
}
.mkt-badge.on {
  background: var(--d-ok-bg);
  color: var(--d-ok-tx);
}
.mkt-detail-x {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--d-mut);
  cursor: pointer;
}
.mkt-detail-x:hover {
  background: var(--d-fill);
}

.mkt-detail-src {
  margin: 6px 0 0;
  color: var(--d-faint);
  font-size: 12px;
}

.mkt-detail-loading {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mkt-detail-skel {
  height: 48px;
  border: 1px solid var(--d-bd-soft);
  border-radius: 8px;
  background: var(--d-bg);
}

.mkt-detail-state {
  margin-top: 14px;
  padding: 20px;
  border: 1px solid var(--d-bd);
  border-radius: 8px;
  background: var(--d-panel);
  text-align: center;
}
.mkt-detail-state b {
  display: block;
  margin-bottom: 10px;
  font-size: 14px;
}

.mkt-detail-btn {
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--d-bd);
  border-radius: 8px;
  background: transparent;
  color: var(--d-fg);
  font-size: 13px;
  cursor: pointer;
}
.mkt-detail-btn:hover {
  background: var(--d-fill);
}
.mkt-detail-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
/* 主按钮是墨底（--d-fg = 文字色，不是色板主色），字色取面板底；本文件里一律经 --d-* 别名取色，不直写 --app-* */
.mkt-detail-btn.primary {
  border-color: var(--d-fg);
  background: var(--d-fg);
  color: var(--d-panel);
}
.mkt-detail-btn.primary:hover {
  opacity: 0.9;
  background: var(--d-fg);
}
.mkt-detail-btn.primary.disabled {
  border-color: var(--d-bd);
  background: var(--d-panel);
  color: var(--d-faint);
}

.mkt-detail-sum {
  margin: 12px 0 0;
  color: var(--d-mut);
  font-size: 12px;
}
.mkt-detail-bound {
  margin: 8px 0 0;
  color: var(--d-mut);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}

.mkt-detail-sec {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--d-bd-soft);
}
.mkt-detail-sec h3 {
  margin: 0 0 6px;
  color: var(--d-mut);
  font-size: 12px;
  font-weight: 500;
}

.mkt-detail-list {
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 13px;
}
.mkt-detail-li {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 6px 0;
  border-bottom: 1px solid var(--d-bd-soft);
}
.mkt-detail-li:last-child {
  border-bottom: 0;
}
.mkt-detail-li.empty {
  color: var(--d-faint);
  font-size: 12px;
}
.mkt-detail-role {
  margin-left: auto;
  color: var(--d-faint);
  font-size: 12px;
}

.mkt-detail-kv {
  margin: 0;
  font-size: 13px;
}
.mkt-detail-kvrow {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 4px 0;
  min-width: 0;
}
.mkt-detail-kvrow dt {
  flex: none;
  color: var(--d-mut);
  font-size: 12px;
}
.mkt-detail-kvrow dd {
  margin: 0;
  min-width: 0;
}
.mkt-detail-url {
  overflow-wrap: anywhere;
}

.mkt-detail-palette {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.mkt-detail-swatch {
  display: inline-flex;
  align-items: flex-end;
  width: 96px;
  height: 56px;
  padding: 6px 8px;
  border: 1px solid var(--d-bd);
  border-radius: 8px;
  color: var(--d-fg);
  font-size: 12px;
}
.mkt-detail-hint {
  margin: 6px 0 0;
  color: var(--d-faint);
  font-size: 12px;
}

.mkt-detail-changelog {
  margin: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 13px;
}

.mkt-detail-req {
  margin: 0;
  font-size: 13px;
}
.mkt-detail-req.warn {
  padding: 8px 10px;
  border: 1px solid var(--d-bd);
  border-radius: 8px;
  background: var(--d-warn-bg);
  color: var(--d-warn-tx);
}

.mkt-detail-foot {
  position: sticky;
  bottom: -20px;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin: auto -20px -20px;
  padding: 12px 20px;
  border-top: 1px solid var(--d-bd-soft);
  background: var(--d-panel);
  flex-wrap: wrap;
}
</style>
