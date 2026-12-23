<template>
  <div class="me-wrap">
    <template v-if="!formOpen">
      <div class="me-top">
        <div class="me-subtabs" role="tablist" aria-label="我的专家">
          <button
            type="button"
            class="me-subtab"
            :class="{ on: subTab === 'created' }"
            role="tab"
            :aria-selected="subTab === 'created' ? 'true' : 'false'"
            @click="subTab = 'created'"
          >
            我创建的
          </button>
          <button
            v-if="canReview"
            type="button"
            class="me-subtab"
            :class="{ on: subTab === 'pending' }"
            role="tab"
            :aria-selected="subTab === 'pending' ? 'true' : 'false'"
            @click="subTab = 'pending'"
          >
            待审核 {{ pendingRows.length }}
          </button>
        </div>
        <p class="me-note">草稿 / 待审核 / 已驳回不进专家中心；审核通过后才向租户共享。</p>
      </div>

      <ReviewPanel
        v-if="subTab === 'pending' && canReview"
        :items="pendingRows"
        @refresh="emit('refresh')"
        @open-detail="(e) => emit('open-detail', e)"
      />

      <template v-else>
        <div v-if="errorText" class="me-state" role="alert">
          <b>{{ errorText }}</b>
          <button type="button" class="me-btn me-retry" @click="emit('refresh')">重试</button>
        </div>
        <div v-else-if="loading && !loaded" class="me-skeleton" aria-label="正在读取专家">
          <div v-for="i in 3" :key="'me-sk' + i" class="me-skeleton-row" />
        </div>
        <div v-else-if="myRows.length === 0" class="me-state">
          <b>还没有自建专家</b>
          <button type="button" class="me-btn me-new" @click="openCreate">新建专家</button>
        </div>
        <ul v-else class="me-list">
          <li v-for="row in myRows" :key="row.id" class="me-row" :data-expert-id="row.id">
            <span class="me-av" :style="{ background: expertAvatarBg(row.color) }" aria-hidden="true">{{ expertInitial(row.name) }}</span>
            <div class="me-main">
              <div class="me-title">
                <b class="me-name">{{ row.name }}</b>
                <span class="me-badge" :class="`is-${row.publishStatus}`">{{ expertBadgeText(row.publishStatus) }}</span>
                <span v-if="row.sourceKind === 'package'" class="me-tag-pkg" title="来自专家包">专家包</span>
              </div>
              <p class="me-desc">{{ row.description || '暂无简介' }}</p>
              <p v-if="row.publishStatus === 'rejected' && rejectReasons[row.id]" class="me-reject">驳回原因：{{ rejectReasons[row.id] }}</p>
              <p v-if="rowErrors[row.id]" class="me-row-error" role="alert">{{ rowErrors[row.id] }}</p>
            </div>
            <div class="me-actions">
              <button
                v-for="a in expertRowActions(row.publishStatus)"
                :key="a"
                type="button"
                class="me-btn"
                :class="[`me-act-${a}`, { primary: a === 'submit' || a === 'edit-submit' }]"
                :disabled="rowBusyId === row.id"
                @click="onAction(a, row)"
              >
                {{ expertRowActionLabel(a) }}
              </button>
            </div>
          </li>
        </ul>
      </template>
    </template>

    <ExpertForm v-else :detail="formDetail" :categories="categories" @saved="onFormSaved" @cancel="closeForm" />
  </div>
</template>

<script setup lang="ts">
/**
 * 我的专家（2026-12-22 工单 D）：
 * 子页签「我创建的」/「待审核 N」（仅 expert:review 或超管）；行式列表 + 按状态操作；
 * 页内表单 ExpertForm（新建 / 编辑，不弹对话框）；已驳回行按需取详情显示最近一次驳回原因。
 * 权限判断用 useUserStore().permissions，与专家页 / agentNav.ts 同一口径。
 */
import { computed, reactive, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import {
  canReviewExperts,
  deleteExpert,
  expertAvatarBg,
  expertBadgeText,
  expertCategories,
  expertErrorMessage,
  expertInitial,
  expertRowActionLabel,
  expertRowActions,
  getExpert,
  myCreatedExperts,
  pendingExperts,
  submitExpert,
  withdrawExpert,
  type ExpertDetailVo,
  type ExpertRowAction,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';
import { useUserStore } from '@/store/modules/user';
import ExpertForm from './ExpertForm.vue';
import ReviewPanel from './ReviewPanel.vue';

const props = defineProps<{
  items: ExpertVo[];
  loading?: boolean;
  loaded?: boolean;
  errorText?: string;
}>();

const emit = defineEmits<{
  refresh: [];
  'open-detail': [expert: ExpertVo];
}>();

const userStore = useUserStore();
const perms = computed(() => userStore.permissions || []);
const canReview = computed(() => canReviewExperts(perms.value));

const subTab = ref<'created' | 'pending'>('created');
watch(canReview, (ok) => {
  if (!ok && subTab.value === 'pending') subTab.value = 'created';
});

const allItems = computed(() => (Array.isArray(props.items) ? props.items : []));
const myRows = computed(() => myCreatedExperts(allItems.value, userStore.userId));
const pendingRows = computed(() => pendingExperts(allItems.value));
const categories = computed(() => expertCategories(allItems.value));

/* ---------- 已驳回行：按需取详情拿 lastRejectReason ---------- */
const rejectReasons = reactive<Record<number | string, string>>({});

watch(
  () => myRows.value.filter((e) => e.publishStatus === 'rejected').map((e) => e.id),
  async (ids) => {
    const rejectedNow = (id: number | string) => myRows.value.some((e) => e.id === id && e.publishStatus === 'rejected');
    // 不再是「已驳回」的行把旧原因清掉；仍在「已驳回」的行每次都重取，不做缓存跳过——
    // 只清离场 id 不够：提交回包到达前审核人已驳回时，这条 id 没经过待审核就直接换了驳回原因（2026-12-22 H 席复核）
    for (const key of Object.keys(rejectReasons)) {
      if (!ids.some((id) => String(id) === key)) delete rejectReasons[key];
    }
    for (const id of ids) {
      try {
        const d = await getExpert(id);
        // 取详情的工夫里这行已经不是「已驳回」（比如作者改完提交了）：这次的结果不留，免得下次驳回时命中旧缓存
        if (!rejectedNow(id)) continue;
        rejectReasons[id] = d?.lastRejectReason || '';
      } catch {
        if (rejectedNow(id)) rejectReasons[id] = '';
      }
    }
  },
  { immediate: true }
);

/* ---------- 行内操作 ---------- */
const rowBusyId = ref<number | string | null>(null);
const rowErrors = reactive<Record<number | string, string>>({});

async function onAction(action: ExpertRowAction, row: ExpertVo) {
  if (rowBusyId.value !== null) return;
  rowErrors[row.id] = '';
  if (action === 'view') {
    emit('open-detail', row);
    return;
  }
  if (action === 'edit' || action === 'edit-submit') {
    await openEdit(row);
    return;
  }
  if (action === 'delete') {
    await onDelete(row);
    return;
  }
  if (action === 'submit' || action === 'withdraw') {
    rowBusyId.value = row.id;
    try {
      if (action === 'submit') await submitExpert(row.id);
      else await withdrawExpert(row.id);
      emit('refresh');
    } catch (e: unknown) {
      rowErrors[row.id] = expertErrorMessage(e, action === 'submit' ? '提交审核失败，请稍后重试' : '撤回失败，请稍后重试');
    } finally {
      rowBusyId.value = null;
    }
  }
}

async function onDelete(row: ExpertVo) {
  try {
    await ElMessageBox.confirm(`确定删除专家「${row.name}」吗？删除后不可恢复。`, '删除专家', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  rowBusyId.value = row.id;
  try {
    await deleteExpert(row.id);
    emit('refresh');
  } catch (e: unknown) {
    rowErrors[row.id] = expertErrorMessage(e, '删除失败，请稍后重试');
  } finally {
    rowBusyId.value = null;
  }
}

/* ---------- 页内表单 ---------- */
const formOpen = ref(false);
const formDetail = ref<ExpertDetailVo | null>(null);

function openCreate() {
  formDetail.value = null;
  formOpen.value = true;
}

async function openEdit(row: ExpertVo) {
  rowBusyId.value = row.id;
  try {
    const d = await getExpert(row.id);
    if (!d) {
      rowErrors[row.id] = '专家详情读取失败';
      return;
    }
    formDetail.value = d;
    formOpen.value = true;
  } catch (e: unknown) {
    rowErrors[row.id] = expertErrorMessage(e, '专家详情读取失败');
  } finally {
    rowBusyId.value = null;
  }
}

function closeForm() {
  formOpen.value = false;
  formDetail.value = null;
}

function onFormSaved() {
  formOpen.value = false;
  formDetail.value = null;
  emit('refresh');
}

defineExpose({ openCreate });
</script>

<style lang="scss" scoped>
.me-wrap {
  margin-top: 14px;
  min-width: 0;
  color: var(--app-text);
  font-size: 13px;
  line-height: 1.45;
}

.me-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}

.me-subtabs {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.me-subtab {
  height: 28px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: 999px;
  background: transparent;
  color: var(--app-muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;

  &.on {
    border-color: var(--app-text);
    background: var(--app-text);
    color: var(--app-surface);
    font-weight: 600;
  }
}

.me-note {
  margin: 0;
  color: var(--app-faint);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.me-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 24px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  text-align: center;

  b {
    font-size: 14px;
  }
}

.me-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.me-skeleton {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.me-skeleton-row {
  height: 78px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-ground);
}

.me-row {
  display: flex;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 10px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
}

.me-av {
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

.me-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1 1 220px;
  min-width: 0;
}
.me-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.me-name {
  font-size: 14px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.me-badge {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 12px;
  white-space: nowrap;

  &.is-pending {
    background: var(--el-color-warning-light-9);
    color: var(--el-color-warning);
  }
  &.is-shared {
    background: var(--el-color-success-light-9);
    color: var(--el-color-success);
  }
  &.is-rejected {
    background: var(--el-color-danger-light-9);
    color: var(--el-color-danger);
  }
  &.is-disabled {
    color: var(--app-faint);
  }
}
.me-tag-pkg {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: var(--el-color-primary-light-9);
  color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
  font-size: 12px;
  white-space: nowrap;
}
.me-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.me-reject,
.me-row-error {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.me-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex: none;
  margin-left: auto;
}

.me-btn {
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
.me-act-delete {
  color: var(--el-color-danger);
}

@media (max-width: 640px) {
  .me-subtab,
  .me-btn {
    min-height: 44px;
  }
  .me-actions {
    width: 100%;
    justify-content: flex-start;
    margin-left: 0;
  }
}
</style>
