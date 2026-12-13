<template>
  <div v-if="visible" class="setup-mask" role="dialog" aria-modal="true" aria-labelledby="setup-title">
    <div class="setup-card">
      <header class="setup-head">
        <span class="setup-kicker">{{ SETUP_COPY.kicker }}</span>
        <h1 id="setup-title">{{ title }}</h1>
        <p class="setup-lede">{{ SETUP_COPY.lede }}</p>
      </header>

      <p class="setup-hint">{{ SETUP_COPY.hint }}</p>

      <div class="setup-grid">
        <article
          v-for="card in SETUP_MODES"
          :key="card.mode"
          class="setup-opt"
          :class="{ 'is-current': card.mode === currentMode, 'is-picked': card.mode === selected }"
          @click="selected = card.mode"
        >
          <div class="setup-opt-title">
            <IconSpan class="setup-glyph" :name="card.icon" :size="16" />
            <b>{{ card.title }}</b>
          </div>
          <span class="setup-tag">{{ card.tag }}</span>
          <p class="setup-desc">{{ card.desc }}</p>
          <span class="setup-init">{{ card.init }}</span>
          <span class="setup-keep">{{ card.keepBadge }}</span>
          <button
            class="setup-btn"
            :class="{ 'setup-btn--primary': card.mode === currentMode }"
            type="button"
            :disabled="submitting"
            :aria-busy="submittingMode === card.mode"
            @click.stop="submit(card.mode)"
          >
            <IconSpan v-if="submittingMode === card.mode" class="setup-spin" name="loader-circle" :size="13" />
            {{ submittingMode === card.mode ? '正在保存…' : card.mode === currentMode ? card.keepText : card.switchText }}
          </button>
        </article>
      </div>

      <p class="setup-footer">{{ SETUP_COPY.footerNote }}</p>

      <div class="setup-steps">
        <template v-for="(step, i) in SETUP_COPY.steps" :key="step">
          <span class="setup-step"><b>{{ i + 1 }}</b>{{ step }}</span>
          <span v-if="i < SETUP_COPY.steps.length - 1" class="setup-arrow" aria-hidden="true">→</span>
        </template>
        <span class="setup-steps-hint">{{ SETUP_COPY.stepsHint }}</span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 首启部署形态向导（工单 F2 §3.1）：由主审在应用根部挂载。
 * `setupPending && canChange` 才渲染；默认选中当前形态，点卡片只换标题，点按钮才提交。
 * 没有关闭按钮、Esc 不关（一次性向导，没有「以后再说」）。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useDeploymentStore } from '@/store/modules/deployment';
import { useUserStore } from '@/store/modules/user';
import { changeDeploymentMode, type DeploymentVo, type DeployMode } from '@/api/smartdock/deployment';
import { getToken } from '@/utils/auth';
import { SETUP_COPY, SETUP_MODES, setupModeCopy, setupTitle } from './setupCopy';

const emit = defineEmits<{ (e: 'done', mode: DeployMode): void }>();

const route = useRoute();
const store = useDeploymentStore();
const userStore = useUserStore();
/** 主审会在 store 里加这个字段；未加强制改密前读不到也不报错 */
const pwdChangeRequired = computed(
  () => (userStore as unknown as { pwdChangeRequired?: boolean }).pwdChangeRequired === true
);
const visible = computed(() => store.setupPending && store.canChange);
const currentMode = computed<DeployMode>(() => store.mode ?? 'solo');
const selected = ref<DeployMode>('solo');
const title = computed(() => setupTitle(selected.value));
const submitting = ref(false);
const submittingMode = ref<DeployMode | null>(null);

watch(
  currentMode,
  (mode) => {
    selected.value = mode;
  },
  { immediate: true }
);

onMounted(ensureLoaded);
// 应用根部挂载时登录页也在这个壳里；登录成功换路由后再拉一次，避免未登录先撞 401
watch(
  () => route.fullPath,
  () => ensureLoaded()
);
// 强制改密期间后端会拦掉部署形态接口；改完密码再补拉一次，别让向导错过首登
watch(pwdChangeRequired, (required) => {
  if (!required) ensureLoaded();
});

function ensureLoaded() {
  if (!getToken() || pwdChangeRequired.value || store.loading || store.loaded) return;
  void store.fetch();
}

async function submit(mode: DeployMode) {
  if (submitting.value) return;
  submitting.value = true;
  submittingMode.value = mode;
  try {
    const res = await changeDeploymentMode({ mode, expectedVersion: store.vo?.version });
    const next = (res as unknown as { data?: DeploymentVo })?.data;
    if (next) store.apply(next);
    ElMessage.success(setupModeCopy(mode).successText);
    emit('done', mode);
  } catch (e: any) {
    ElMessage.error(e?.message || '切换失败，请稍后再试');
  } finally {
    submitting.value = false;
    submittingMode.value = null;
  }
}
</script>

<style lang="scss" scoped>
.setup-mask {
  --bd: #d9d6cb;
  --bd-soft: #e9e7df;
  --panel: #ffffff;
  --paper: #faf9f5;
  --text: #141413;
  --text-2: #3d3d3a;
  --mut: #5f5e58;
  --faint: #6b6a64;
  --acc: #141413;
  --acc-txt: #ffffff;
  --ok: #265b19;
  --ok-bg: #e9f1dc;
  --clay: #c15f3c;
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  overflow-y: auto;
  background: rgba(20, 20, 19, 0.22);
  color: var(--text);
  font-size: 13px;
  line-height: 1.5;
}
html.dark .setup-mask {
  --bd: #3a3a37;
  --bd-soft: #30302e;
  --panel: #262624;
  --paper: #1c1c1a;
  --text: #faf9f5;
  --text-2: #c2c0b6;
  --mut: #9c9a92;
  --faint: #73726c;
  --acc: #faf9f5;
  --acc-txt: #141413;
  --ok: #8fbe7a;
  --ok-bg: #24301d;
  --clay: #d97757;
}
.setup-card {
  width: min(1040px, 100%);
  max-height: 100%;
  overflow-y: auto;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  box-shadow: 0 28px 70px rgba(0, 0, 0, 0.28);
  box-sizing: border-box;
  padding: 24px 28px 22px;
}
.setup-head {
  display: flex;
  flex-direction: column;
}
.setup-kicker {
  color: var(--clay);
  font-size: 12px;
  letter-spacing: 0.04em;
}
.setup-head h1 {
  margin: 8px 0 6px;
  font-size: 26px;
  line-height: 1.25;
  font-weight: 600;
  letter-spacing: -0.4px;
}
.setup-lede {
  margin: 0;
  color: var(--mut);
  font-size: 13px;
  line-height: 1.6;
}
.setup-hint {
  margin: 14px 0 0;
  color: var(--faint);
  font-size: 12px;
}
.setup-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 10px;
}
.setup-opt {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--paper);
  cursor: pointer;
}
.setup-opt.is-current {
  box-shadow: inset 0 0 0 1px var(--text);
  background: var(--panel);
}
.setup-opt.is-picked:not(.is-current) {
  border-color: var(--text-2);
  background: var(--panel);
}
.setup-opt-title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.setup-opt-title b {
  font-size: 15px;
  font-weight: 600;
  line-height: 1.35;
}
.setup-glyph {
  flex: none;
  width: 18px;
  color: var(--text-2);
}
.setup-tag {
  align-self: flex-start;
  padding: 2px 8px;
  border: 1px solid var(--bd);
  border-radius: 999px;
  color: var(--text-2);
  background: var(--panel);
  font-size: 12px;
}
.setup-desc {
  margin: 0;
  color: var(--mut);
  font-size: 13px;
  line-height: 1.6;
}
.setup-init {
  color: var(--faint);
  font-size: 12px;
  line-height: 1.5;
}
.setup-keep {
  align-self: flex-start;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ok-bg);
  color: var(--ok);
  font-size: 12px;
}
.setup-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 34px;
  margin-top: auto;
  padding: 0 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text-2);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}
.setup-btn:hover:not(:disabled) {
  border-color: var(--text-2);
  color: var(--text);
}
.setup-btn--primary {
  border-color: var(--acc);
  background: var(--acc);
  color: var(--acc-txt);
}
.setup-btn--primary:hover:not(:disabled) {
  border-color: var(--acc);
  color: var(--acc-txt);
  filter: brightness(1.12);
}
.setup-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.setup-btn:focus-visible {
  outline: 2px solid var(--acc);
  outline-offset: 2px;
}
.setup-spin {
  animation: setup-rotate 0.9s linear infinite;
}
@keyframes setup-rotate {
  to {
    transform: rotate(360deg);
  }
}
.setup-footer {
  margin: 14px 0 0;
  color: var(--faint);
  font-size: 12px;
  line-height: 1.6;
}
.setup-steps {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--bd-soft);
  color: var(--mut);
  font-size: 12px;
}
.setup-step {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.setup-step b {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border: 1px solid var(--bd);
  border-radius: 999px;
  color: var(--text);
  background: var(--panel);
  font-size: 12px;
  font-weight: 600;
}
.setup-step:first-child b {
  border-color: var(--acc);
  background: var(--acc);
  color: var(--acc-txt);
}
.setup-arrow {
  color: var(--faint);
}
.setup-steps-hint {
  flex-basis: 100%;
  color: var(--faint);
  white-space: normal;
  line-height: 1.5;
}
@media (max-width: 900px) {
  .setup-mask {
    align-items: flex-start;
    padding: 12px;
  }
  .setup-card {
    padding: 18px 16px 16px;
  }
  .setup-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  /* 窄屏三张卡竖排：把「当前形态」那张排到最前——它的按钮就是主操作「保持不变，继续」。
     以前按 Solo / Shared / Org 的顺序排，当前是 Org 时主操作被顶到第三张卡，得先滚过两张
     才能确认（2026-12-14 真机目检，390 宽） */
  .setup-opt.is-current {
    order: -1;
  }
  .setup-opt {
    padding: 14px;
  }
  .setup-steps {
    flex-direction: column;
    align-items: flex-start;
    gap: 6px;
  }
  .setup-arrow {
    display: none;
  }
  .setup-head h1 {
    font-size: 20px;
  }
}
</style>
