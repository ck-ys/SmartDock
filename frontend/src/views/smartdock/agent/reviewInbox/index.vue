<template>
  <div v-if="allowed" class="rvi-ws">
    <main class="rvi-main">
      <div class="rvi-head">
        <div class="rvi-head-txt">
          <h1>待审文件</h1>
          <p>被拦下等待审核的文件在这里处理；通过后上传人才能下载。</p>
        </div>
        <div class="rvi-head-actions">
          <button class="rvi-btn" type="button" :disabled="loading" @click="reload">
            <IconSpan name="refresh" :size="13" /> 刷新
          </button>
        </div>
      </div>

      <!-- 提示条：模块开关状态由 store 决定；目录没读出来时不显示（inboxBanner 返回 null） -->
      <div v-if="banner" class="rvi-banner">
        <IconSpan name="info" :size="14" />
        <span class="rvi-banner-text">{{ banner.text }}</span>
        <button v-if="banner.action" class="rvi-btn small" type="button" @click="router.push(banner.action.to)">
          {{ banner.action.label }}
        </button>
      </div>

      <div v-if="loadedOnce && !loadError" class="rvi-count">
        共 <b>{{ pendingTotal }}</b> 个待审
      </div>

      <div v-if="!loadedOnce && !loadError" class="rvi-skeleton-wrap" aria-label="正在读取待审文件">
        <div v-for="i in 4" :key="i" class="rvi-skeleton" />
      </div>

      <div v-else-if="loadError" class="rvi-state">
        <b>待审文件没读出来</b>
        <button class="rvi-btn" type="button" @click="reload">重试</button>
      </div>

      <!-- 空态比错误态更轻：虚线框 + 一枚收件箱图标（ZCode 空态克制，不加图不加底色） -->
      <div v-else-if="rows.length === 0" class="rvi-state rvi-state--empty">
        <IconSpan name="inbox" :size="18" class="rvi-state-ico" />
        <b>没有待审的文件</b>
        <p>{{ EMPTY_HINT }}</p>
      </div>

      <template v-else>
        <div class="rvi-table" role="table" aria-label="待审文件">
          <div class="rvi-thead" role="row">
            <span role="columnheader">文件名</span>
            <span role="columnheader">类别</span>
            <span role="columnheader">上传人</span>
            <span role="columnheader">上传时间</span>
            <span role="columnheader">风险提示</span>
            <span role="columnheader">操作</span>
          </div>

          <div v-for="row in rows" :key="row.reviewId" class="rvi-row" role="row">
            <div class="rvi-cell rvi-cell-file" role="cell">
              <div class="rvi-file-line">
                <span v-if="row.guardReason" class="rvi-badge danger">已拦下</span>
                <span class="rvi-file-name" :title="row.fileName">{{ row.fileName || '—' }}</span>
              </div>
              <small class="rvi-file-size">{{ formatSize(row.fileSize) }}</small>
            </div>

            <div class="rvi-cell rvi-cell-mut" data-label="类别" role="cell">
              <span class="rvi-tag">{{ categoryLabel(row.fileCategory) }}</span>
            </div>

            <div class="rvi-cell rvi-cell-mut" data-label="上传人" role="cell">{{ row.uploaderName || '—' }}</div>

            <div class="rvi-cell rvi-cell-mut" data-label="上传时间" role="cell">{{ parseTime(row.createTime) || '—' }}</div>

            <div class="rvi-cell rvi-cell-risk" data-label="风险提示" role="cell">
              <span v-if="row.guardReason" class="rvi-risk-text" :title="row.guardReason">{{ row.guardReason }}</span>
              <span v-else class="rvi-dash" aria-hidden="true">—</span>
            </div>

            <div class="rvi-cell rvi-cell-actions" role="cell">
              <button
                v-hasPermi="['smartdock:fileReview:approve']"
                class="rvi-btn primary small"
                type="button"
                :disabled="approvingId !== null"
                @click="onApprove(row)"
              >
                {{ approvingId === row.reviewId ? '处理中…' : '通过' }}
              </button>
              <button
                v-hasPermi="['smartdock:fileReview:reject']"
                class="rvi-btn danger small"
                type="button"
                :disabled="approvingId !== null"
                @click="openReject(row)"
              >
                驳回
              </button>
            </div>
          </div>
        </div>

        <div v-if="pendingTotal > pageSize" class="rvi-pager">
          <Pagination
            v-model:page="pageNum"
            v-model:limit="pageSize"
            :total="pendingTotal"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            @pagination="onPage"
          />
        </div>
      </template>

      <p class="rvi-foot">只列待审；已处理的记录在完整审核中心里。</p>
    </main>

    <!-- 驳回弹窗：文件名 + 上传人 + 三句快捷理由 + 2–500 字文本域 -->
    <el-dialog
      v-model="rejectVisible"
      title="驳回文件"
      width="min(520px, 94vw)"
      :close-on-click-modal="false"
      append-to-body
      @closed="onRejectClosed"
    >
      <div v-if="rejectTarget" class="rvi-reject-file">
        <div class="rvi-reject-name">{{ rejectTarget.fileName || '—' }}</div>
        <div class="rvi-reject-sub">上传人：{{ rejectTarget.uploaderName || '—' }}</div>
      </div>

      <div class="rvi-quick">
        <span class="rvi-quick-label">常用理由</span>
        <button
          v-for="reason in REJECT_QUICK"
          :key="reason"
          type="button"
          class="rvi-quick-btn"
          :class="{ active: rejectReason === reason }"
          @click="rejectReason = reason"
        >
          {{ reason }}
        </button>
      </div>

      <el-input
        v-model="rejectReason"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        placeholder="填写驳回理由（2-500 字）"
      />

      <template #footer>
        <div class="rvi-dialog-foot">
          <button class="rvi-btn" type="button" @click="rejectVisible = false">取消</button>
          <button class="rvi-btn danger solid" type="button" :disabled="rejectSubmitting" @click="submitReject">
            {{ rejectSubmitting ? '驳回中…' : '确认驳回' }}
          </button>
        </div>
      </template>
    </el-dialog>
  </div>
  <div v-else class="rvi-blocked" aria-hidden="true" />
</template>

<script setup lang="ts">
/**
 * 待审文件最小收件箱（工单 F4）：文件安全模块关闭后，上传 / 下载审查闸仍生效，
 * 这张页面保证被拦下的待审文件还能被通过 / 驳回。路由与左栏入口由主审接，本页不碰壳层。
 */
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import Pagination from '@/components/Pagination/index.vue';
import { approveFileReview, getFileReviewPendingCount, listFileReview, rejectFileReview } from '@/api/smartdock/fileReview';
import type { FileReviewRow } from '@/api/smartdock/fileReview/types';
import { useModuleStore } from '@/store/modules/module';
import { useUserStore } from '@/store/modules/user';
import { parseTime } from '@/utils/ruoyi';
import {
  approveToastText,
  buildPendingQuery,
  categoryLabel,
  EMPTY_HINT,
  FILE_REVIEW_PAGE_PATH,
  formatSize,
  inboxBanner,
  REJECT_QUICK,
  validateRejectReason
} from './reviewInboxActions';

const router = useRouter();
const userStore = useUserStore();
const moduleStore = useModuleStore();

const allowed = computed(() => {
  const perms: string[] = userStore.permissions || [];
  return perms.includes('*:*:*') || perms.includes('smartdock:fileReview:list');
});

/* ---------- 模块状态 / 提示条 ---------- */
const fullPageReachable = ref(false);
const banner = computed(() =>
  inboxBanner({
    moduleLoaded: moduleStore.loaded,
    moduleOpen: moduleStore.isEnabled('file_security'),
    canEdit: moduleStore.canEdit,
    fullPageReachable: fullPageReachable.value
  })
);

/* ---------- 列表 ---------- */
const rows = ref<FileReviewRow[]>([]);
const pendingTotal = ref(0);
const pageNum = ref(1);
const pageSize = ref(10);
const loading = ref(false);
const loadError = ref(false);
const loadedOnce = ref(false);

async function loadList(): Promise<number> {
  const body = (await listFileReview(buildPendingQuery(pageNum.value, pageSize.value))) as unknown as {
    rows?: FileReviewRow[];
    total?: number;
  };
  rows.value = body.rows || [];
  return Number(body.total) || 0;
}

/** 计数接口失败不拖垮页面：返回 null，由列表 total 兜底 */
async function loadCount(): Promise<number | null> {
  try {
    const res = await getFileReviewPendingCount();
    return Number(res.data) || 0;
  } catch {
    return null;
  }
}

async function loadAll() {
  loading.value = true;
  loadError.value = false;
  try {
    const [listTotal, count] = await Promise.all([loadList(), loadCount()]);
    pendingTotal.value = count ?? listTotal;
    loadedOnce.value = true;
  } catch {
    loadError.value = true;
  } finally {
    loading.value = false;
  }
}

/** 处理完一条后：当前页已空且不是第一页，就退回第一页再读一次 */
async function reload() {
  await loadAll();
  if (loadError.value) return;
  if (rows.value.length === 0 && pageNum.value > 1 && pendingTotal.value > 0) {
    pageNum.value = 1;
    await loadAll();
  }
}

function onPage(payload: { page: number; limit: number }) {
  pageNum.value = payload.page;
  pageSize.value = payload.limit;
  void loadAll();
}

/* ---------- 通过 ---------- */
const approvingId = ref<string | number | null>(null);

async function onApprove(row: FileReviewRow) {
  if (approvingId.value !== null) return;
  approvingId.value = row.reviewId;
  try {
    const res = await approveFileReview([row.reviewId]);
    const data = res.data;
    const toast = approveToastText({ success: data?.success ?? [], conflict: data?.conflict ?? [] });
    if (toast.kind === 'warning') {
      ElMessage.warning(toast.text);
    } else {
      ElMessage.success(toast.text);
    }
    await reload();
  } finally {
    approvingId.value = null;
  }
}

/* ---------- 驳回 ---------- */
const rejectVisible = ref(false);
const rejectSubmitting = ref(false);
const rejectTarget = ref<FileReviewRow | null>(null);
const rejectReason = ref('');

function openReject(row: FileReviewRow) {
  rejectTarget.value = row;
  rejectReason.value = '';
  rejectVisible.value = true;
}

function onRejectClosed() {
  rejectTarget.value = null;
  rejectReason.value = '';
}

async function submitReject() {
  const target = rejectTarget.value;
  if (!target || rejectSubmitting.value) return;
  const error = validateRejectReason(rejectReason.value);
  if (error) {
    ElMessage.warning(error);
    return;
  }
  rejectSubmitting.value = true;
  try {
    await rejectFileReview(target.reviewId, rejectReason.value.trim());
    ElMessage.success('已驳回，理由会通知上传人');
    rejectVisible.value = false;
    await reload();
  } finally {
    rejectSubmitting.value = false;
  }
}

onMounted(() => {
  if (!allowed.value) {
    router.replace('/403');
    return;
  }
  fullPageReachable.value = router.getRoutes().some((record) => record.path === FILE_REVIEW_PAGE_PATH);
  void moduleStore.fetch();
  void loadAll();
});
</script>

<style lang="scss" scoped>
.rvi-ws {
  /* 颜色只用语义令牌（映射 Element 明暗变量）：这里不写字面色值，夜间自动跟 */
  --rvi-hover: var(--dcs-bg-fill-light);
  height: 100%;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  background: var(--el-bg-color-page);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 1.45;
}
/* 暗色覆盖块：行悬停再降一档，避免夜间大块亮灰 */
html.dark .rvi-ws {
  --rvi-hover: var(--dcs-bg-fill-lighter);
}

.rvi-main {
  flex: 1;
  width: 100%;
  max-width: 1120px;
  margin: 0 auto;
  padding: 20px 32px 48px;
  box-sizing: border-box;
  overflow-y: auto;
}

.rvi-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
.rvi-head-txt {
  min-width: 0;
}
.rvi-head h1 {
  margin: 0;
  font-size: var(--dcs-font-2xl);
  line-height: 28px;
  font-weight: 600;
  letter-spacing: -0.2px;
}
.rvi-head p {
  margin: 6px 0 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
}
.rvi-head-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.rvi-btn {
  height: 32px;
  padding: 0 12px;
  flex-shrink: 0;
  white-space: nowrap;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--dcs-border-color);
  border-radius: 8px;
  background: var(--dcs-bg-card);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  cursor: pointer;
}
.rvi-btn:hover {
  background: var(--rvi-hover);
}
.rvi-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.rvi-btn.small {
  height: 26px;
  padding: 0 10px;
  font-size: var(--dcs-font-xs);
}
.rvi-btn.primary {
  border-color: var(--dcs-text-primary);
  background: var(--dcs-text-primary);
  color: var(--dcs-bg-page);
}
.rvi-btn.primary:hover {
  opacity: 0.9;
  background: var(--dcs-text-primary);
}
.rvi-btn.danger {
  border-color: var(--dcs-color-danger);
  background: transparent;
  color: var(--dcs-color-danger);
}
.rvi-btn.danger:hover {
  background: var(--dcs-color-danger-light-9);
}
.rvi-btn.danger.solid {
  background: var(--dcs-color-danger);
  color: var(--el-color-white);
}
.rvi-btn.danger.solid:hover {
  opacity: 0.9;
  background: var(--dcs-color-danger);
}

.rvi-banner {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 14px;
  padding: 12px 14px;
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: 8px;
  background: var(--dcs-color-warning-light-9);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-xs);
}
.rvi-banner-text {
  min-width: 0;
  flex: 1;
}

.rvi-count {
  margin-top: 14px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.rvi-count b {
  color: var(--dcs-text-primary);
  font-weight: 600;
}

.rvi-skeleton-wrap {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rvi-skeleton {
  height: 56px;
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: 8px;
  background: var(--dcs-bg-fill-lighter);
}

.rvi-state {
  margin-top: 20px;
  padding: 24px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 8px;
  background: var(--dcs-bg-card);
  text-align: center;
}
.rvi-state b {
  font-size: var(--dcs-font-lg);
}
.rvi-state p {
  margin: 6px 0 12px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
}
/* 空的收件箱是好事，视觉降一级：虚线框、更大的留白、图标淡灰居中 */
.rvi-state--empty {
  padding: 44px 24px;
  border-style: dashed;
}
.rvi-state-ico {
  display: inline-flex;
  margin-bottom: 10px;
  color: var(--dcs-text-placeholder);
}
.rvi-state .rvi-btn {
  margin-top: 12px;
}

.rvi-table {
  margin-top: 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 8px;
  background: var(--dcs-bg-card);
  overflow: hidden;
}
.rvi-thead,
.rvi-row {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 0.6fr) minmax(0, 0.8fr) minmax(0, 1fr) minmax(0, 1.5fr) minmax(0, 0.9fr);
  gap: 12px;
  align-items: center;
}
.rvi-thead {
  padding: 10px 14px;
  /* 表头裸行化：一条细分隔线就够（与业务模块表同口径，ZCode 表格克制） */
  border-bottom: 1px solid var(--dcs-border-color-lighter);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.rvi-row {
  padding: 12px 14px;
  border-bottom: 1px solid var(--dcs-border-color-lighter);
}
.rvi-row:last-child {
  border-bottom: 0;
}
.rvi-row:hover {
  background: var(--rvi-hover);
}

.rvi-cell {
  min-width: 0;
}
.rvi-cell-file {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.rvi-file-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.rvi-file-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-base);
  font-weight: 500;
}
.rvi-file-size {
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
}
.rvi-badge {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.rvi-badge.danger {
  background: var(--dcs-color-danger-light-9);
  color: var(--dcs-color-danger);
}
.rvi-tag {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.rvi-cell-mut {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  overflow-wrap: anywhere;
}
.rvi-risk-text {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-xs);
}
.rvi-dash {
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
}
.rvi-cell-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex-wrap: wrap;
}

.rvi-pager {
  margin-top: 10px;
}
/* 手机档不允许横向滚动：EP 分页默认 nowrap，这里允许换行 */
.rvi-pager :deep(.el-pagination) {
  flex-wrap: wrap;
  row-gap: 8px;
  white-space: normal;
}

.rvi-foot {
  margin: 16px 0 0;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
}

/* 弹窗 teleport 到 body：只依赖根上的令牌与 Element 变量，不依赖 .rvi-ws 局部变量 */
.rvi-reject-file {
  margin-bottom: 2px;
}
.rvi-reject-name {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.rvi-reject-sub {
  margin-top: 2px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.rvi-quick {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin: 12px 0 8px;
}
.rvi-quick-label {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.rvi-quick-btn {
  height: 24px;
  padding: 0 8px;
  border: 1px solid var(--dcs-border-color);
  border-radius: 999px;
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-xs);
  cursor: pointer;
}
.rvi-quick-btn:hover {
  color: var(--dcs-text-primary);
}
.rvi-quick-btn.active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  /* 主色字压主色浅底只有 4.0~4.4:1，往正文色压 18%（与能力中心选中行同口径，2026-12-14 多审回修第三批） */
  color: var(--el-text-color-primary); /* 没 color-mix 的老浏览器（browserslist Chrome 87）退回正文色 */
  color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
}
.rvi-dialog-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.rvi-blocked {
  min-height: 100%;
}

@media (max-width: 768px) {
  .rvi-main {
    padding: 16px 14px 32px;
  }
  .rvi-head {
    flex-direction: column;
    align-items: stretch;
  }
  .rvi-head-actions {
    margin-left: 0;
  }
  .rvi-table {
    border: 0;
    background: transparent;
    display: flex;
    flex-direction: column;
    gap: 8px;
    overflow: visible;
  }
  .rvi-thead {
    display: none;
  }
  .rvi-row {
    display: block;
    padding: 12px;
    border: 1px solid var(--dcs-border-color-light);
    border-radius: 8px;
    background: var(--dcs-bg-card);
  }
  .rvi-row:last-child {
    border-bottom: 1px solid var(--dcs-border-color-light);
  }
  .rvi-cell {
    margin-top: 8px;
  }
  .rvi-cell-file {
    margin-top: 0;
  }
  .rvi-cell-mut::before,
  .rvi-cell-risk::before {
    content: attr(data-label) '：';
    color: var(--dcs-text-secondary);
  }
  .rvi-file-name {
    white-space: normal;
    overflow-wrap: anywhere;
  }
  .rvi-risk-text {
    display: -webkit-box;
    margin-top: 2px;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    white-space: normal;
    overflow-wrap: anywhere;
  }
  .rvi-cell-actions {
    justify-content: flex-start;
    margin-top: 10px;
  }
}
</style>
