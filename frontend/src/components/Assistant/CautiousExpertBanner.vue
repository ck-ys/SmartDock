<template>
  <section
    v-if="isCautious"
    class="cb-banner"
    data-cautious-banner
    role="note"
    aria-label="审慎内容提示"
    :aria-expanded="expanded ? 'true' : 'false'"
  >
    <div class="cb-row">
      <span class="cb-tag">审慎内容</span>
      <span class="cb-tx">
        <template v-if="expertName">「{{ expertName }}」</template>仅作辅助参考，请勿替代专业机构或持证人员的判断。
      </span>
      <button
        v-if="hasBoundary"
        type="button"
        class="cb-toggle"
        :aria-expanded="expanded ? 'true' : 'false'"
        @click="toggle"
      >
        {{ expanded ? '收起安全边界' : '查看安全边界' }}
      </button>
    </div>
    <div v-if="hasBoundary && expanded" class="cb-boundary" data-cautious-boundary>
      <p v-if="disclaimerText" class="cb-disclaimer">
        <b>免责声明</b>
        <span>{{ disclaimerText }}</span>
      </p>
      <div v-if="prohibitedList.length" class="cb-prohibited">
        <b>禁止项</b>
        <ul class="cb-prohibited-list">
          <li v-for="(item, i) in prohibitedList" :key="`${i}:${item}`">{{ item }}</li>
        </ul>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
/**
 * 对话工作台审慎横幅 + 安全边界说明（W6 F1；板 Q5-1、计划 §5.4）。
 *
 * 仅当选中专家 cautious=true 时渲染；免责声明 / 禁止项优先取列表带来的元数据，
 * 列表缺这两个字段时按专家 id 调详情接口补取（失败时不渲染空边界块，横幅仍在）。
 * 非审慎专家不渲染横幅、不发请求。
 */
import { computed, ref, watch } from 'vue';
import { getExpert } from '@/api/smartdock/assistant/expert';

export interface CautiousBannerExpert {
  id?: number | string | null;
  name?: string | null;
  cautious?: boolean | null;
  disclaimer?: string | null;
  prohibited?: string[] | null;
}

const props = withDefaults(defineProps<{ expert?: CautiousBannerExpert | null }>(), { expert: null });

const fetchedDisclaimer = ref('');
const fetchedProhibited = ref<string[]>([]);
const expanded = ref(false);
let seq = 0;

function cleanText(v: unknown): string {
  return typeof v === 'string' ? v.trim() : '';
}

function cleanList(v: unknown): string[] {
  if (typeof v === 'string') {
    const s = v.trim();
    return s ? [s] : [];
  }
  if (!Array.isArray(v)) return [];
  const out: string[] = [];
  for (const item of v) {
    if (typeof item === 'string' && item.trim()) out.push(item.trim());
  }
  return out;
}

const isCautious = computed(() => props.expert?.cautious === true);
const expertName = computed(() => cleanText(props.expert?.name));
const ownDisclaimer = computed(() => cleanText(props.expert?.disclaimer));
const ownProhibited = computed(() => cleanList(props.expert?.prohibited));
const disclaimerText = computed(() => ownDisclaimer.value || fetchedDisclaimer.value);
const prohibitedList = computed(() => (ownProhibited.value.length ? ownProhibited.value : fetchedProhibited.value));
const hasBoundary = computed(() => disclaimerText.value !== '' || prohibitedList.value.length > 0);

watch(
  () => [props.expert?.id, props.expert?.cautious] as const,
  async () => {
    fetchedDisclaimer.value = '';
    fetchedProhibited.value = [];
    expanded.value = false;
    const my = ++seq;
    const exp = props.expert;
    if (!exp || exp.cautious !== true) return;
    if (cleanText(exp.disclaimer) || cleanList(exp.prohibited).length > 0) return;
    if (exp.id === null || exp.id === undefined || String(exp.id).trim() === '') return;
    try {
      const d = await getExpert(exp.id);
      if (my !== seq) return;
      const disc = cleanText(d?.disclaimer);
      const list = cleanList(d?.prohibited);
      fetchedDisclaimer.value = disc;
      fetchedProhibited.value = list;
      if (disc || list.length) expanded.value = true;
    } catch {
      /* 补取失败：保留横幅，不渲染空的安全边界块 */
    }
  },
  { immediate: true }
);

function toggle(): void {
  if (!hasBoundary.value) return;
  expanded.value = !expanded.value;
}
</script>

<style scoped lang="scss">
.cb-banner {
  flex: none;
  position: relative;
  z-index: 3;
  box-sizing: border-box;
  width: calc(100% - 32px);
  max-width: var(--dcs-col-max, 856px);
  margin: 8px auto 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-warning);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  min-width: 0;
}
.cb-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  min-width: 0;
}
.cb-tag {
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--el-color-warning);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  white-space: nowrap;
}
.cb-tx {
  flex: 1 1 180px;
  min-width: 0;
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.cb-toggle {
  flex: none;
  height: 26px;
  padding: 0 8px;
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
}
.cb-boundary {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);
  min-width: 0;
}
.cb-disclaimer {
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
.cb-prohibited {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;

  b {
    color: var(--app-text);
    font-weight: 600;
  }
}
.cb-prohibited-list {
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
@media (max-width: 640px) {
  .cb-banner {
    width: calc(100% - 20px);
  }
  .cb-toggle {
    height: 44px;
    min-height: 44px;
  }
}
</style>
