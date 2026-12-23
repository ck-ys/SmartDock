<template>
  <div class="rv-panel">
    <div v-if="items.length === 0" class="rv-empty">没有待审核的专家</div>

    <ul v-else class="rv-list">
      <li v-for="row in items" :key="row.id" class="rv-row" :data-expert-id="row.id">
        <div class="rv-head">
          <span class="rv-av" :style="{ background: expertAvatarBg(row.color) }" aria-hidden="true">{{ expertInitial(row.name) }}</span>
          <div class="rv-main">
            <div class="rv-title">
              <b class="rv-name">{{ row.name }}</b>
              <span v-if="row.category" class="rv-cat">{{ row.category }}</span>
              <span class="rv-owner">提交人：{{ row.ownerName || '未知' }}</span>
            </div>
            <p class="rv-desc">{{ row.description || '暂无简介' }}</p>
          </div>
        </div>

        <div class="rv-actions">
          <button type="button" class="rv-btn rv-view" @click="emit('open-detail', row)">查看</button>
          <button type="button" class="rv-btn rv-reviews-btn" @click="toggleReviews(row)">
            {{ openReviews[row.id] ? '收起审核记录' : '审核记录' }}
          </button>
          <button type="button" class="rv-btn rv-reject" :disabled="rowBusyId === row.id" @click="openReject(row)">驳回</button>
          <button type="button" class="rv-btn rv-approve primary" :disabled="rowBusyId === row.id" @click="onApprove(row)">通过</button>
        </div>

        <p v-if="rowErrors[row.id]" class="rv-row-error" role="alert">{{ rowErrors[row.id] }}</p>

        <div v-if="openReviews[row.id]" class="rv-records">
          <p v-if="reviewsBusy[row.id]" class="rv-records-state">正在读取审核记录…</p>
          <p v-else-if="reviewErrors[row.id]" class="rv-records-state" role="alert">{{ reviewErrors[row.id] }}</p>
          <p v-else-if="(reviewRecords[row.id] ?? []).length === 0" class="rv-records-state">暂无审核记录</p>
          <ul v-else class="rv-record-list">
            <li v-for="(rec, i) in reviewRecords[row.id] ?? []" :key="i" class="rv-record">
              <span class="rv-record-action">{{ reviewActionLabel(rec.action) }}</span>
              <span class="rv-record-reason">{{ rec.reason || '—' }}</span>
              <span class="rv-record-op">{{ rec.operatorName || '—' }}</span>
              <span class="rv-record-time">{{ rec.createTime || '—' }}</span>
            </li>
          </ul>
        </div>
      </li>
    </ul>

    <div v-if="rejectTarget" class="rv-modal-mask">
      <div class="rv-reject-modal" role="dialog" aria-modal="true" aria-label="驳回专家" @keydown.esc.stop="onRejectEsc">
        <h3 class="rv-modal-title">驳回「{{ rejectTarget.name }}」</h3>
        <textarea
          ref="reasonRef"
          v-model="rejectReason"
          class="rv-reject-reason"
          rows="4"
          maxlength="500"
          aria-label="驳回原因"
          placeholder="请填写驳回原因（必填，≤500 字）"
        ></textarea>
        <p v-if="rejectError" class="rv-reject-error" role="alert">{{ rejectError }}</p>
        <div class="rv-modal-foot">
          <button type="button" class="rv-btn rv-reject-cancel" :disabled="rejectBusy" @click="closeReject">取消</button>
          <button type="button" class="rv-btn rv-reject-submit primary" :disabled="rejectBusy" @click="submitReject">提交驳回</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 待审核子页签（2026-12-22 工单 D）：
 * 列出 publishStatus === 'pending' 的专家（提交人 / 名称 / 分类 / 简介）+ 查看 / 通过 / 驳回 / 审核记录。
 * 通过 / 驳回前先 GET /{id} 取 lockVersion 再 POST /{id}/review（列表条目没有 lockVersion）。
 * 驳回必填原因（≤500 字，空不允许提交）；失败提示后端 msg；成功后通知父级刷新列表与数量徽标。
 */
import { nextTick, reactive, ref } from 'vue';
import {
  expertAvatarBg,
  expertErrorMessage,
  expertInitial,
  getExpert,
  getExpertReviews,
  reviewActionLabel,
  reviewExpert,
  type ExpertReviewRecord,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';

const props = defineProps<{
  items: ExpertVo[];
}>();

const emit = defineEmits<{
  refresh: [];
  'open-detail': [expert: ExpertVo];
}>();

const rowBusyId = ref<number | string | null>(null);
const rowErrors = reactive<Record<number | string, string>>({});

async function onApprove(row: ExpertVo) {
  if (rowBusyId.value !== null) return;
  rowErrors[row.id] = '';
  rowBusyId.value = row.id;
  try {
    const detail = await getExpert(row.id);
    if (!detail) {
      rowErrors[row.id] = '专家详情读取失败';
      return;
    }
    await reviewExpert(row.id, { decision: 'approve', reason: '', lockVersion: detail.lockVersion ?? null });
    emit('refresh');
  } catch (e: unknown) {
    rowErrors[row.id] = expertErrorMessage(e, '审核失败，请稍后重试');
  } finally {
    rowBusyId.value = null;
  }
}

/* ---------- 驳回输入框 ---------- */
const rejectTarget = ref<ExpertVo | null>(null);
const rejectReason = ref('');
const rejectError = ref('');
const rejectBusy = ref(false);
const reasonRef = ref<HTMLTextAreaElement>();
/** 打开弹窗前焦点在哪（那一行的「驳回」按钮）：关掉后还回去 */
let rejectOpener: HTMLElement | null = null;

function openReject(row: ExpertVo) {
  rejectOpener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  rejectTarget.value = row;
  rejectReason.value = '';
  rejectError.value = '';
  rowErrors[row.id] = '';
  // 弹窗这一帧才挂上：下一帧把焦点放进输入框，键盘用户不用再点一次（2026-12-22 宿主自审）
  nextTick(() => reasonRef.value?.focus());
}

function closeReject() {
  rejectTarget.value = null;
  rejectReason.value = '';
  rejectError.value = '';
  const back = rejectOpener;
  rejectOpener = null;
  if (back && back.isConnected) back.focus();
}

function onRejectEsc() {
  // 提交进行中不关：这一下正在写库，界面不能先收走
  if (!rejectBusy.value) closeReject();
}

async function submitReject() {
  const row = rejectTarget.value;
  if (!row || rejectBusy.value) return;
  const reason = rejectReason.value.trim();
  if (!reason) {
    rejectError.value = '请填写驳回原因';
    return;
  }
  if (reason.length > 500) {
    rejectError.value = '驳回原因最多 500 个字';
    return;
  }
  rejectBusy.value = true;
  rejectError.value = '';
  try {
    const detail = await getExpert(row.id);
    if (!detail) {
      rejectError.value = '专家详情读取失败';
      return;
    }
    await reviewExpert(row.id, { decision: 'reject', reason, lockVersion: detail.lockVersion ?? null });
    rejectTarget.value = null;
    rejectReason.value = '';
    emit('refresh');
  } catch (e: unknown) {
    rejectError.value = expertErrorMessage(e, '驳回失败，请稍后重试');
  } finally {
    rejectBusy.value = false;
  }
}

/* ---------- 审核记录 ---------- */
const openReviews = reactive<Record<number | string, boolean>>({});
const reviewsBusy = reactive<Record<number | string, boolean>>({});
const reviewErrors = reactive<Record<number | string, string>>({});
const reviewRecords = reactive<Record<number | string, ExpertReviewRecord[] | undefined>>({});

async function toggleReviews(row: ExpertVo) {
  if (openReviews[row.id]) {
    openReviews[row.id] = false;
    return;
  }
  openReviews[row.id] = true;
  if (reviewRecords[row.id] !== undefined || reviewsBusy[row.id]) return;
  reviewsBusy[row.id] = true;
  reviewErrors[row.id] = '';
  try {
    reviewRecords[row.id] = await getExpertReviews(row.id);
  } catch (e: unknown) {
    reviewErrors[row.id] = expertErrorMessage(e, '审核记录读取失败');
  } finally {
    reviewsBusy[row.id] = false;
  }
}

void props;
</script>

<style lang="scss" scoped>
.rv-panel {
  min-width: 0;
  color: var(--app-text);
  font-size: 13px;
  line-height: 1.45;
}

.rv-empty {
  padding: 24px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-muted);
  text-align: center;
}

.rv-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.rv-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
}

.rv-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  flex: 1 1 240px;
  min-width: 0;
}

.rv-av {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: var(--dcs-radius-md);
  color: var(--el-color-white);
  font-size: 15px;
  font-weight: 600;
  line-height: 1;
  user-select: none;
}

.rv-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.rv-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.rv-name {
  font-size: 14px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.rv-cat,
.rv-owner {
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rv-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.rv-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex: none;
  margin-left: auto;
}

.rv-btn {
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
  &.primary {
    border-color: var(--app-text);
    background: var(--app-text);
    color: var(--app-surface);
    font-weight: 600;
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.rv-reject {
  color: var(--el-color-danger);
}

.rv-row-error {
  flex-basis: 100%;
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.rv-records {
  flex-basis: 100%;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);
  min-width: 0;
}
.rv-records-state {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
}
.rv-record-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.rv-record {
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr) 96px 150px;
  gap: 8px;
  align-items: start;
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rv-record-action {
  color: var(--app-text);
  font-weight: 600;
}

.rv-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: color-mix(in srgb, var(--app-text) 28%, transparent);
}
.rv-reject-modal {
  width: min(420px, 100%);
  box-sizing: border-box;
  padding: 16px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
}
.rv-modal-title {
  margin: 0 0 10px;
  font-size: 15px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.rv-reject-reason {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 13px;
  resize: vertical;

  &::placeholder {
    color: var(--app-faint);
  }
}
.rv-reject-error {
  margin: 6px 0 0;
  color: var(--el-color-danger);
  font-size: 12px;
}
.rv-modal-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

@media (max-width: 640px) {
  .rv-btn {
    min-height: 44px;
  }
  .rv-actions {
    width: 100%;
    justify-content: flex-start;
    margin-left: 0;
  }
  .rv-record {
    grid-template-columns: minmax(0, 1fr);
    gap: 2px;
  }
  .rv-modal-mask {
    align-items: flex-end;
    padding: 0;
  }
  .rv-reject-modal {
    width: 100%;
    border-top-left-radius: var(--dcs-radius-lg);
    border-top-right-radius: var(--dcs-radius-lg);
    padding-bottom: calc(16px + env(safe-area-inset-bottom));
  }
}
</style>
