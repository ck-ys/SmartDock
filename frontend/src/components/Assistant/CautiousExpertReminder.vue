<template>
  <section v-if="visible && isCautious" class="cr-card" data-cautious-reminder role="note" aria-label="审慎提示">
    <div class="cr-title" data-cautious-title>审慎提示 · {{ expertName }}</div>
    <p v-if="disclaimerText" class="cr-disclaimer" data-cautious-disclaimer>
      <b>免责声明</b>
      <span>{{ disclaimerText }}</span>
    </p>
    <div v-if="prohibitedList.length" class="cr-prohibited" data-cautious-prohibited>
      <b>禁止项</b>
      <ul class="cr-list">
        <li v-for="(item, i) in prohibitedList" :key="`${i}:${item}`">{{ item }}</li>
      </ul>
    </div>
    <div class="cr-foot">
      <button type="button" class="cr-ok" data-cautious-ack @click="acknowledge">我知道了</button>
    </div>
  </section>
</template>

<script setup lang="ts">
/**
 * 审慎专家首次提醒卡（Q6-1，2026-12-31 拍板）：
 * 非模态、不遮罩、不锁背景、不自动抢焦点、不阻塞输入；挂在输入区上方正常文档流。
 *
 * - 首次选中某审慎专家（cautious=true）且本机未记过已读时自动显示一次；
 *   免责声明 / 禁止项优先取列表元数据，缺失则按专家 id 调详情补取，
 *   等补取完成再显示一张完整卡片（不先弹空卡、不闪两次）；补取失败仍显示标题 + 按钮，不渲染空块。
 * - 点「我知道了」关闭并写本机已读键（按 tenant + userId + scope + expertId 隔离）；刷新不再自动弹。
 * - 输入框下方灰字「详情 ›」调 open() 可随时手动打开（不受已读限制）。
 * - 切到非审慎专家立即隐藏；既有免责声明 / 禁止项文案原样取自专家元数据，不改写。
 */
import { computed, ref, watch } from 'vue';
import { getActiveIdentity, getActiveScope, normalizeIdentity, type ScopeIdentity, type ScopeKey } from '@/utils/scopeContext';
import {
  cleanCautiousText,
  cleanProhibitedList,
  hasCautiousExpertId,
  hasSeenCautiousNotice,
  loadCautiousBoundary,
  markCautiousNoticeSeen,
  type CautiousBoundary,
  type CautiousExpertLike
} from './cautiousNotice';

const props = withDefaults(
  defineProps<{
    expert?: CautiousExpertLike | null;
    identity?: Partial<ScopeIdentity> | null;
    scope?: ScopeKey | null;
  }>(),
  { expert: null, identity: null, scope: null }
);

const visible = ref(false);
const fetchedDisclaimer = ref('');
const fetchedProhibited = ref<string[]>([]);
let seq = 0;
let loadCache: { id: string; promise: Promise<CautiousBoundary> } | null = null;

const identityResolved = computed<ScopeIdentity>(() => normalizeIdentity(props.identity ?? getActiveIdentity()));
const scopeResolved = computed<ScopeKey>(() => props.scope ?? getActiveScope());

const isCautious = computed(() => props.expert?.cautious === true);
const expertName = computed(() => cleanCautiousText(props.expert?.name) || '该专家');
const ownDisclaimer = computed(() => cleanCautiousText(props.expert?.disclaimer));
const ownProhibited = computed(() => cleanProhibitedList(props.expert?.prohibited));
const disclaimerText = computed(() => ownDisclaimer.value || fetchedDisclaimer.value);
const prohibitedList = computed(() => (ownProhibited.value.length ? ownProhibited.value : fetchedProhibited.value));

function boundaryFor(exp: CautiousExpertLike): Promise<CautiousBoundary> {
  const id = String(exp.id ?? '').trim();
  if (loadCache && loadCache.id === id) return loadCache.promise;
  let promise: Promise<CautiousBoundary>;
  promise = loadCautiousBoundary(exp).then((boundary) => {
    // 补取失败/空结果不缓存（loadCautiousBoundary 失败返回空边界）：手动点「详情 ›」时允许重试
    if (!boundary.disclaimer && !boundary.prohibited.length && loadCache && loadCache.promise === promise) {
      loadCache = null;
    }
    return boundary;
  });
  loadCache = { id, promise };
  return promise;
}

// 只在「专家身份 / 审慎标记 / 账号 / 作用域」变化时补判一次；
// 元数据晚到（字段补进同一专家）不重跑 watch，避免闪两次或重复请求。
watch(
  () => [props.expert?.id, props.expert?.cautious, identityResolved.value.tenantId, identityResolved.value.userId, scopeResolved.value] as const,
  async () => {
    visible.value = false;
    fetchedDisclaimer.value = '';
    fetchedProhibited.value = [];
    loadCache = null;
    const my = ++seq;
    const exp = props.expert;
    if (!exp || exp.cautious !== true) return;
    if (hasSeenCautiousNotice(identityResolved.value, scopeResolved.value, exp.id)) return;
    if (ownDisclaimer.value || ownProhibited.value.length) {
      visible.value = true;
      return;
    }
    if (hasCautiousExpertId(exp)) {
      // 先等补取结果再显示：只出现一次完整卡片，不先弹空内容再补
      const boundary = await boundaryFor(exp);
      if (my !== seq) return;
      fetchedDisclaimer.value = boundary.disclaimer;
      fetchedProhibited.value = boundary.prohibited;
    }
    if (my !== seq) return;
    // 补取失败也显示提醒卡（仅标题 + 「我知道了」；无免责声明/禁止项时不渲染空块）
    visible.value = true;
  },
  { immediate: true }
);

/** 手动打开（灰字「详情 ›」入口）：不受已读限制；元数据缺失时按需补取 */
async function open(): Promise<void> {
  const exp = props.expert;
  if (!exp || exp.cautious !== true) return;
  const my = seq;
  visible.value = true;
  if (disclaimerText.value || prohibitedList.value.length) return;
  if (!hasCautiousExpertId(exp)) return;
  const boundary = await boundaryFor(exp);
  if (my !== seq) return;
  fetchedDisclaimer.value = boundary.disclaimer;
  fetchedProhibited.value = boundary.prohibited;
}

/** 点「我知道了」：关闭并记录本机已读（按账号 + 作用域 + 专家隔离） */
function acknowledge(): void {
  const exp = props.expert;
  if (exp && exp.cautious === true) {
    markCautiousNoticeSeen(identityResolved.value, scopeResolved.value, exp.id);
  }
  visible.value = false;
}

defineExpose({ open, acknowledge });
</script>

<style scoped lang="scss">
.cr-card {
  flex: none;
  box-sizing: border-box;
  width: calc(100% - 32px);
  max-width: var(--dcs-col-max, 856px);
  margin: 8px auto 0;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  min-width: 0;
}
.cr-title {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.cr-disclaimer {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  min-width: 0;

  b {
    color: var(--app-text);
    font-weight: 600;
  }

  span {
    color: var(--app-text);
    overflow-wrap: anywhere;
  }
}
.cr-prohibited {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;

  b {
    color: var(--app-text);
    font-weight: 600;
  }
}
.cr-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding-left: 16px;
  color: var(--app-text);

  li {
    overflow-wrap: anywhere;
  }
}
.cr-foot {
  display: flex;
  justify-content: flex-end;
  min-width: 0;
}
.cr-ok {
  height: 28px;
  padding: 0 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    background: var(--app-ground);
  }

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
@media (max-width: 640px) {
  .cr-card {
    width: calc(100% - 20px);
  }
  .cr-ok {
    height: 44px;
    min-height: 44px;
  }
}
</style>
