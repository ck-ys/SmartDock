<template>
  <section class="kbcl-card" aria-label="检索与引用">
    <div class="kbcl-head">
      <h2>检索与引用</h2>
      <p class="kbcl-desc">检索日志保留 90 天 · 每条引用可追溯到文档片段</p>
    </div>

    <p v-if="forbidden" class="kbcl-state kbcl-forbidden">没有查看检索日志的权限（仅管理员可查看）</p>

    <template v-else>
      <p v-if="loading" class="kbcl-state" role="status">正在读取检索日志…</p>
      <div v-else-if="error" class="kbcl-error" role="alert">
        <span>{{ error }}</span>
        <button type="button" class="kbcl-btn kbcl-retry" @click="reload">重试</button>
      </div>
      <template v-else-if="page">
        <div class="kbcl-metrics">
          <div class="kbcl-metric kbcl-metric--acceptance">
            <span class="kbcl-metric-v">{{ acceptance.text }}</span>
            <span v-if="acceptance.method" class="kbcl-metric-sub" :title="acceptance.method">{{ acceptance.method }}</span>
          </div>
          <div class="kbcl-metric kbcl-metric--rate" :title="CITATION_HINT">
            <span class="kbcl-metric-v">引用命中率 {{ rateText }}</span>
            <span class="kbcl-metric-sub">回答带出处的比例</span>
          </div>
        </div>

        <p v-if="!rows.length" class="kbcl-state">还没有检索日志</p>
        <template v-else>
          <div class="kbcl-table-wrap">
            <table class="kbcl-table">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>问题</th>
                  <th>知识库连接</th>
                  <th>引用条数</th>
                  <th>延迟</th>
                  <th>结果</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in rows" :key="row.key" class="kbcl-row">
                  <td class="kbcl-time" :title="row.createTimeTitle">{{ row.timeText }}</td>
                  <td class="kbcl-query" :title="row.queryTitle">{{ row.queryText }}</td>
                  <td class="kbcl-kb" :title="row.kbName">{{ row.kbName }}</td>
                  <td class="kbcl-num">{{ row.hitCountText }}</td>
                  <td class="kbcl-num">{{ row.durationText }}</td>
                  <td>
                    <span class="kbcl-badge" :class="`kbcl-badge--${row.statusTone}`">{{ row.statusText }}</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <div class="kbcl-pager">
            <span class="kbcl-pager-info">
              第 {{ pageMeta.pageNum }} / {{ pageMeta.totalPages }} 页 · 共 {{ pageMeta.total }} 条
            </span>
            <button
              type="button"
              class="kbcl-btn kbcl-prev"
              :disabled="loading || !pageMeta.hasPrev"
              @click="goPage(pageMeta.pageNum - 1)"
            >
              上一页
            </button>
            <button
              type="button"
              class="kbcl-btn kbcl-next"
              :disabled="loading || !pageMeta.hasNext"
              @click="goPage(pageMeta.pageNum + 1)"
            >
              下一页
            </button>
          </div>
        </template>
      </template>
    </template>
  </section>
</template>

<script setup lang="ts">
/**
 * 知识库「检索与引用」区（2026-12-28 专家、知识库与专门领域正式化 · W6-F2；板 Q4-1 图面 + v1.6 修正）。
 *
 * - 仅管理端已配置知识库时由 KnowledgePanel 挂载；成员不请求、不显示；
 * - 标题 + 说明「检索日志保留 90 天 · 每条引用可追溯到文档片段」；
 * - 指标：检索验收题 10/10 · 日期（+ 方法小字，空/0 显示暂无记录）、引用命中率 X%（回答带出处的比例，口径 tooltip）；
 * - 日志表六列：时间 / 问题 / 知识库连接 / 引用条数 / 延迟 / 结果；旧行 queryText 空显示「（仅哈希）」；
 * - 加载 / 失败重试 / 空 / 403 无权限占位四态；失败只在区内显示，不影响知识库页其它区域；
 * - 分页按接口返回 total 做上一页 / 下一页（pageSize 固定 20）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import {
  isKbForbiddenError,
  kbErrorMessage,
  listKbCallLogs,
  type KbCallLogPageVo
} from '@/api/smartdock/assistant/knowledge';
import {
  acceptanceMetricView,
  callLogPageMeta,
  callLogRows,
  formatCitationHitRate,
  KB_CITATION_HIT_RATE_HINT
} from './knowledgeView';

defineOptions({ name: 'KbCallLogSection' });

const props = withDefaults(
  defineProps<{
    scopeEpoch?: number;
  }>(),
  { scopeEpoch: 0 }
);

const CALL_LOG_PAGE_SIZE = 20;
const CITATION_HINT = KB_CITATION_HIT_RATE_HINT;

const loading = ref(true);
const error = ref('');
const forbidden = ref(false);
const page = ref<KbCallLogPageVo | null>(null);
const pageNum = ref(1);

let seq = 0;
let disposed = false;

const rows = computed(() => callLogRows(page.value?.items ?? []));
const pageMeta = computed(() =>
  callLogPageMeta(page.value?.total ?? 0, page.value?.pageNum ?? pageNum.value, page.value?.pageSize ?? CALL_LOG_PAGE_SIZE)
);
const acceptance = computed(() => acceptanceMetricView(page.value?.summary));
const rateText = computed(() => formatCitationHitRate(page.value?.summary?.citationHitRate));

async function load(targetPage: number): Promise<void> {
  const current = ++seq;
  loading.value = true;
  error.value = '';
  forbidden.value = false;
  pageNum.value = targetPage;
  try {
    const res = await listKbCallLogs({ pageNum: targetPage, pageSize: CALL_LOG_PAGE_SIZE });
    if (disposed || current !== seq) return;
    page.value = res;
    pageNum.value = res.pageNum >= 1 ? res.pageNum : targetPage;
  } catch (e) {
    if (disposed || current !== seq) return;
    if (isKbForbiddenError(e)) {
      forbidden.value = true;
      page.value = null;
      error.value = '';
    } else {
      error.value = kbErrorMessage(e, '检索日志读取失败，请稍后重试');
    }
  } finally {
    if (!disposed && current === seq) loading.value = false;
  }
}

function reload(): void {
  void load(pageNum.value);
}

function goPage(next: number): void {
  const meta = pageMeta.value;
  if (loading.value || next < 1 || next > meta.totalPages) return;
  void load(next);
}

onMounted(() => {
  void load(1);
});

onBeforeUnmount(() => {
  disposed = true;
});

watch(
  () => props.scopeEpoch,
  () => {
    void load(1);
  }
);
</script>

<style scoped lang="scss">
.kbcl-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card);
  box-sizing: border-box;
}
.kbcl-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;

  h2 {
    margin: 0;
    font-size: var(--dcs-font-md);
    font-weight: 600;
    color: var(--color-foreground);
  }
}
.kbcl-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kbcl-state {
  margin: 0;
  padding: 10px 12px;
  border: 1px dashed var(--color-border);
  border-radius: var(--dcs-radius-md);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kbcl-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--color-destructive);
  border-radius: var(--dcs-radius-md);
  color: var(--color-destructive-surface-foreground);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kbcl-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 24px;
  min-width: 0;
}
.kbcl-metric {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px 12px;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-md);
  background: var(--color-surface);
}
.kbcl-metric-v {
  color: var(--color-foreground);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kbcl-metric-sub {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kbcl-table-wrap {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  overflow-x: auto;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-md);
}
.kbcl-table {
  width: 100%;
  min-width: 640px;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: var(--dcs-font-sm);

  th {
    padding: 6px 8px;
    background: var(--color-surface);
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    font-weight: 500;
    text-align: left;

    &:nth-child(1) {
      width: 132px;
    }
    &:nth-child(2) {
      width: auto;
    }
    &:nth-child(3) {
      width: 148px;
    }
    &:nth-child(4),
    &:nth-child(5),
    &:nth-child(6) {
      width: 78px;
    }
  }
  td {
    padding: 8px;
    border-top: 1px solid var(--color-border);
    vertical-align: middle;
    color: var(--color-foreground);
  }
}
.kbcl-time {
  white-space: nowrap;
  color: var(--app-muted);
}
.kbcl-query,
.kbcl-kb {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kbcl-num {
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.kbcl-badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  border-radius: var(--dcs-radius-xs);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.kbcl-badge--info {
  background: var(--color-progress-surface);
  color: var(--color-progress-surface-foreground);
}
.kbcl-badge--success {
  background: var(--color-success-surface);
  color: var(--color-success-surface-foreground);
}
.kbcl-badge--warning {
  background: var(--color-warning-surface);
  color: var(--color-warning-surface-foreground);
}
.kbcl-badge--danger {
  background: var(--color-destructive-surface);
  color: var(--color-destructive-surface-foreground);
}
.kbcl-pager {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.kbcl-pager-info {
  margin-right: auto;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kbcl-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 12px;
  box-sizing: border-box;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card);
  color: var(--color-foreground);
  font: inherit;
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--color-surface-hover);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}

@media (max-width: 640px) {
  .kbcl-card {
    padding: 14px;
  }
  .kbcl-metrics {
    flex-direction: column;
  }
  .kbcl-pager-info {
    flex: 1 0 100%;
    margin-right: 0;
  }
  .kbcl-btn {
    min-height: 44px;
  }
}
</style>
