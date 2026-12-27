<template>
  <div class="msp" data-set-row="my-shares">
    <div v-if="!allowed" class="msp-tip">当前账号没有使用 AI 助手的权限——分享记录需要该权限。</div>
    <div v-else-if="loading" class="msp-tip">正在读取…</div>
    <div v-else-if="error" class="msp-err" role="alert">
      {{ error }}
      <button type="button" class="msp-act" @click="load">重试</button>
    </div>
    <div v-else-if="rows.length === 0" class="msp-tip">还没有分享过对话</div>
    <ul v-else class="msp-list">
      <li v-for="r in rows" :key="r.id" class="msp-it">
        <span class="msp-main">
          <b class="msp-t" :title="r.title">{{ r.title }}</b>
          <small class="msp-m">
            {{ sharePermissionLabel(r.permission) }} · {{ fmt(r.createTime) }} 创建<template v-if="r.accessCount"> · 被打开 {{ r.accessCount }} 次</template>
          </small>
        </span>
        <span class="msp-ctl">
          <span class="msp-badge" :class="'is-' + badgeClass(r)">{{ shareStatusLabel(r) }}</span>
          <button v-if="shareActionAvailability(r).canRevoke" type="button" class="msp-act" :disabled="busyId === String(r.id)" @click="revokeOne(r)">停止分享</button>
          <button v-if="shareActionAvailability(r).canRestore" type="button" class="msp-act" :disabled="busyId === String(r.id)" @click="restoreOne(r)">恢复</button>
          <button type="button" class="msp-act danger" :disabled="busyId === String(r.id)" @click="removeOne(r)">删除</button>
        </span>
      </li>
    </ul>
    <p v-if="!loading && !error && total > rows.length" class="msp-tip">只列出最近 {{ rows.length }} 条，共 {{ total }} 条</p>
  </div>
</template>

<script setup lang="ts">
/**
 * Q8 会话分享管理（板 20261227 Q8 ★ 方案 1：设置 → 数据与统计 → 分享）：
 * 列出我分享过的对话链接，可停止（链接立即失效）/ 恢复（未过期的才可）/ 删除（记录不可恢复）。
 */
import { computed, onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { parseTime } from '@/utils/ruoyi';
import { useUserStore } from '@/store/modules/user';
import { canUseConversationManage } from '@/components/Assistant/conversationManagement';
import {
  deleteConversationShare,
  listMyShares,
  restoreConversationShare,
  revokeConversationShare,
  type ConversationShareRow
} from '@/api/smartdock/assistant';
import { shareActionAvailability, sharePermissionLabel, shareStatusLabel } from '@/components/Assistant/share/shareState';

const userStore = useUserStore();
/** 契约 P2-4：分享接口全部要求 smartdock:assistant:use；无权限时不发请求 */
const allowed = computed(() => canUseConversationManage(userStore.permissions));

const PAGE_SIZE = 50;
const rows = ref<ConversationShareRow[]>([]);
const total = ref(0);
const loading = ref(true);
const error = ref('');
const busyId = ref('');

function fmt(value?: string | null): string {
  if (!value) return '—';
  const text = parseTime(value, '{y}-{m}-{d} {h}:{i}');
  return text || '—';
}

function badgeClass(row: ConversationShareRow): string {
  const label = shareStatusLabel(row);
  return label === '有效' ? 'on' : label === '已撤销' ? 'off' : 'expired';
}

async function load() {
  loading.value = true;
  error.value = '';
  try {
    const body = (await listMyShares({ pageNum: 1, pageSize: PAGE_SIZE })) as unknown as {
      rows?: ConversationShareRow[];
      total?: number;
    };
    rows.value = Array.isArray(body?.rows) ? body.rows : [];
    total.value = Number(body?.total ?? rows.value.length);
  } catch (e) {
    rows.value = [];
    const err = e as { msg?: unknown; message?: unknown };
    error.value = String(err?.msg || err?.message || '分享记录读取失败');
  } finally {
    loading.value = false;
  }
}

async function run(id: string | number, action: () => Promise<unknown>, done: string) {
  busyId.value = String(id);
  try {
    await action();
    ElMessage.success(done);
    await load();
  } catch (e) {
    const err = e as { msg?: unknown; message?: unknown };
    ElMessage.error(String(err?.msg || err?.message || '操作失败，请稍后重试'));
  } finally {
    busyId.value = '';
  }
}

function revokeOne(row: ConversationShareRow) {
  void run(row.id, () => revokeConversationShare(row.id), '已停止分享，链接立即失效');
}

function restoreOne(row: ConversationShareRow) {
  void run(row.id, () => restoreConversationShare(row.id), '已恢复分享');
}

async function removeOne(row: ConversationShareRow) {
  try {
    await ElMessageBox.confirm(`删除「${row.title}」的分享记录？删除后无法恢复。`, '删除分享记录', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    });
  } catch {
    return;
  }
  void run(row.id, () => deleteConversationShare(row.id), '已删除');
}

onMounted(() => {
  if (allowed.value) {
    void load();
  }
});
</script>

<style lang="scss" scoped>
.msp {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.msp-tip,
.msp-err {
  margin: 0;
  padding: 4px 0;
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  color: var(--dcs-text-secondary);
}

.msp-err {
  color: var(--el-color-danger);
}

.msp-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.msp-it {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 12px;
  padding: 8px 0;
  border-top: 1px solid var(--dcs-border-color-light);
}

.msp-main {
  flex: 1 1 240px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.msp-t {
  font-weight: 600;
  font-size: var(--dcs-font-base);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.msp-m {
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  color: var(--dcs-text-secondary);
}

.msp-ctl {
  flex: none;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.msp-badge {
  padding: 1px 8px;
  border-radius: var(--dcs-radius-sm);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  color: var(--dcs-text-regular);
  background: var(--dcs-bg-fill-light);

  &.on {
    color: var(--el-color-success);
    background: var(--el-color-success-light-9);
  }
  &.off,
  &.expired {
    color: var(--dcs-text-placeholder);
  }
}

.msp-act {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--dcs-color-primary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  line-height: 20px;
  cursor: pointer;

  &:hover:not(:disabled) {
    text-decoration: underline;
  }
  &:disabled {
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
  &.danger {
    color: var(--el-color-danger);
  }
}
</style>
