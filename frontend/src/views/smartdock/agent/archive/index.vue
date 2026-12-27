<template>
  <div v-if="allowed" class="arc-ws">
    <main class="arc-main">
      <header class="arc-head">
        <div class="arc-head-tx">
          <p>已归档的会话都在这里：搜索、按项目筛选、恢复或清理。</p>
        </div>
        <button
          type="button"
          class="arc-danger-btn"
          :disabled="busy || allArchivedTotal === 0"
          @click="onDeleteAll"
        >
          <IconSpan name="trash" :size="14" /> 删除全部已归档
        </button>
      </header>

      <div class="arc-tools">
        <el-input
          v-model="keyword"
          class="arc-search"
          placeholder="搜索已归档的会话…"
          aria-label="搜索已归档的会话"
          clearable
          :prefix-icon="SearchIcon"
        />
        <div class="arc-selects">
          <el-select v-model="sort" class="arc-sel" aria-label="按归档时间排序">
            <el-option label="排序：最近归档" value="archivedDesc" />
            <el-option label="排序：最早归档" value="archivedAsc" />
          </el-select>
          <el-select v-model="projectFilter" class="arc-sel" aria-label="按项目筛选">
            <el-option label="项目：全部" :value="ARCHIVE_FILTER_ALL" />
            <el-option label="项目：未归项目" :value="ARCHIVE_FILTER_NONE" />
            <el-option
              v-for="f in projectOptions"
              :key="f.id"
              :label="`项目：${f.name}`"
              :value="archiveFolderFilterValue(f.id)"
            />
          </el-select>
        </div>
      </div>

      <div v-if="loading && rows.length === 0" class="arc-state" role="status">正在读取已归档的会话…</div>
      <div v-else-if="failed" class="arc-state arc-error" role="alert">
        <b>归档会话没读出来</b>
        <p>刷新页面再试，或稍后再试一次。</p>
        <button type="button" class="arc-retry" @click="retry">重试</button>
      </div>
      <div v-else-if="shownRows.length === 0" class="arc-state">
        <p>{{ archiveEmptyText(keyword, projectFilter) }}</p>
        <template v-if="hasMore">
          <p v-if="noneFilterHint" class="arc-scope-hint">{{ noneFilterHint }}</p>
          <button type="button" class="arc-more" :disabled="loadingMore" @click="loadMore">
            {{ loadingMore ? '加载中…' : `加载更多（已显示 ${rows.length}/${total}）` }}
          </button>
        </template>
      </div>
      <template v-else>
        <ul class="arc-list" aria-label="已归档的会话">
          <li v-for="c in shownRows" :key="String(c.id)" class="arc-row">
            <input
              type="checkbox"
              class="arc-check"
              :checked="isSelected(c)"
              :aria-label="`选择会话「${displayTitle(c)}」`"
              @change="onToggleOne(c)"
            />
            <div class="arc-row-main">
              <b class="arc-title" :title="displayTitle(c)">{{ displayTitle(c) }}</b>
              <span class="arc-meta">{{ archiveMetaText(c, folderNames) }}</span>
            </div>
            <div class="arc-row-ops">
              <button type="button" class="arc-btn" :disabled="busy" @click="onRestore(c)">恢复</button>
              <button type="button" class="arc-btn arc-btn-danger" :disabled="busy" @click="onDelete(c)">删除</button>
            </div>
          </li>
        </ul>
        <p v-if="noneFilterHint" class="arc-scope-hint">{{ noneFilterHint }}</p>
        <button v-if="hasMore" type="button" class="arc-more" :disabled="loadingMore" @click="loadMore">
          {{ loadingMore ? '加载中…' : `加载更多（已显示 ${rows.length}/${total}）` }}
        </button>
        <footer class="arc-batch">
          <button type="button" class="arc-btn" :disabled="busy || selectedCount === 0" @click="onBatchRestore">批量恢复</button>
          <button type="button" class="arc-btn arc-btn-danger" :disabled="busy || selectedCount === 0" @click="onBatchDelete">批量删除</button>
          <span class="arc-batch-count">已选 {{ selectedCount }} 项</span>
        </footer>
      </template>
    </main>
  </div>
</template>

<script setup lang="ts">
/**
 * 归档管理页（Q6，2026-12-27 工作包 D）：渲染在工作台主区 router-view 内（/agent/archive）。
 * 会话列表走 /assistant/conversation/list（status=ARCHIVED + keyword + sort + folderId），
 * 筛选 / 排序 / 多选 / 确认文案全部在 conversationManagement.ts 的纯函数里（有单测）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Search as SearchIcon } from '@element-plus/icons-vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  batchDeleteConversations,
  batchRestoreConversations,
  deleteAllArchivedConversations,
  deleteConversation,
  listConversations,
  restoreConversation,
  type AssistantConversation
} from '@/api/smartdock/assistant';
import { useUserStore } from '@/store/modules/user';
import { folderWorkspace } from '@/components/Assistant/folderWorkspaceStore';
import { displayTitle } from '@/utils/assistantTitle';
import {
  ARCHIVE_FILTER_ALL,
  ARCHIVE_FILTER_NONE,
  archiveEmptyText,
  archiveFilterFolderId,
  archiveFolderFilterValue,
  archiveMetaText,
  batchDeleteConfirm,
  canUseConversationManage,
  deleteAllArchivedConfirm,
  deleteConversationConfirm,
  filterArchiveRows,
  folderIdOf,
  pruneArchiveSelection,
  sortArchiveRows,
  toggleArchiveSelection,
  type ArchiveConfirmCopy,
  type ArchiveSort
} from '@/components/Assistant/conversationManagement';

const PAGE_SIZE = 100;

const router = useRouter();
const userStore = useUserStore();

const allowed = computed(() => {
  const perms: string[] = userStore.permissions || [];
  // 契约 P2-4：归档页所有接口都要求 smartdock:assistant:use；只持工作台入口权限的角色不放进来撞 403
  return canUseConversationManage(perms);
});

const keyword = ref('');
const sort = ref<ArchiveSort>('archivedDesc');
const projectFilter = ref(ARCHIVE_FILTER_ALL);

const rows = ref<AssistantConversation[]>([]);
const total = ref(0);
const allArchivedTotal = ref(0);
const pageNum = ref(1);
const loading = ref(false);
const loadingMore = ref(false);
const failed = ref(false);
const busy = ref(false);
const selected = ref<string[]>([]);

const folderNames = computed<Record<string, string>>(() => {
  const out: Record<string, string> = {};
  for (const f of folderWorkspace.folders) {
    out[String(f.id)] = f.name;
  }
  return out;
});

const projectOptions = computed(() => {
  const seen = new Map<string, string>();
  for (const f of folderWorkspace.folders) {
    seen.set(String(f.id), f.name);
  }
  for (const c of rows.value) {
    const id = folderIdOf(c);
    if (id && !seen.has(id)) {
      // DSFlash D-19：项目列表还没读到（或已删除）时给可辨认的兜底名，别让下拉显示「项目：项目」
      seen.set(id, '未命名项目');
    }
  }
  return Array.from(seen, ([id, name]) => ({ id, name }));
});

const shownRows = computed(() => sortArchiveRows(filterArchiveRows(rows.value, projectFilter.value), sort.value));
const selectedCount = computed(() => selected.value.length);
const hasMore = computed(() => rows.value.length < total.value);
/** DSFlash D-19：后端 folderId 只支持具体项目 id，「未归项目」只能筛已载入的分页——有更多时把范围写明 */
const noneFilterHint = computed(() => {
  if (projectFilter.value !== ARCHIVE_FILTER_NONE || !hasMore.value) {
    return '';
  }
  return `「未归项目」只在已加载的 ${rows.value.length} / ${total.value} 条里筛选，点下方加载更多继续找`;
});

watch(shownRows, (list) => {
  const pruned = pruneArchiveSelection(selected.value, list);
  if (pruned.length !== selected.value.length) {
    selected.value = pruned;
  }
});

let loadSeq = 0;
async function load(reset = true) {
  const seq = ++loadSeq;
  if (reset) {
    pageNum.value = 1;
    loading.value = true;
    failed.value = false;
  } else {
    loadingMore.value = true;
  }
  try {
    const params: Parameters<typeof listConversations>[0] = {
      pageNum: pageNum.value,
      pageSize: PAGE_SIZE,
      status: 'ARCHIVED',
      sort: sort.value
    };
    const q = keyword.value.trim();
    if (q) {
      params.keyword = q;
    }
    const folderId = archiveFilterFolderId(projectFilter.value);
    if (folderId) {
      params.folderId = folderId;
    }
    const res = (await listConversations(params)) as unknown as {
      rows?: AssistantConversation[];
      total?: number;
    };
    if (seq !== loadSeq) {
      return;
    }
    const fetched = Array.isArray(res?.rows) ? res.rows : [];
    rows.value = reset ? fetched : [...rows.value, ...fetched];
    total.value = Number(res?.total ?? rows.value.length);
    if (reset) {
      selected.value = [];
      if (!q && projectFilter.value === ARCHIVE_FILTER_ALL) {
        allArchivedTotal.value = total.value;
      }
    }
  } catch {
    if (seq !== loadSeq) {
      return;
    }
    if (reset) {
      rows.value = [];
      total.value = 0;
      failed.value = true;
    } else {
      pageNum.value = Math.max(1, pageNum.value - 1);
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
      loadingMore.value = false;
    }
  }
}

async function loadAllArchivedTotal() {
  try {
    const res = (await listConversations({ pageNum: 1, pageSize: 1, status: 'ARCHIVED' })) as unknown as {
      total?: number;
    };
    allArchivedTotal.value = Number(res?.total ?? 0);
  } catch {
    /* 错误提示由 request 层统一弹；删除全部按已知条数兜底 */
  }
}

async function reloadAll() {
  await load(true);
  if (keyword.value.trim() || projectFilter.value !== ARCHIVE_FILTER_ALL) {
    void loadAllArchivedTotal();
  } else {
    allArchivedTotal.value = total.value;
  }
}

async function loadMore() {
  if (loading.value || loadingMore.value || rows.value.length >= total.value) {
    return;
  }
  pageNum.value += 1;
  await load(false);
}

function retry() {
  void load(true);
}

function isSelected(c: AssistantConversation): boolean {
  return selected.value.includes(String(c.id));
}

function onToggleOne(c: AssistantConversation) {
  selected.value = toggleArchiveSelection(selected.value, String(c.id));
}

function confirmDialog(copy: ArchiveConfirmCopy): Promise<boolean> {
  return ElMessageBox.confirm(copy.message, copy.title, {
    confirmButtonText: copy.confirmButtonText,
    cancelButtonText: copy.cancelButtonText,
    type: 'warning'
  })
    .then(() => true)
    .catch(() => false);
}

async function onRestore(c: AssistantConversation) {
  if (busy.value) {
    return;
  }
  busy.value = true;
  try {
    await restoreConversation(c.id);
    ElMessage.success('已恢复');
    selected.value = selected.value.filter((id) => id !== String(c.id));
    await reloadAll();
  } catch {
    /* 错误提示由 request 层统一弹 */
  } finally {
    busy.value = false;
  }
}

async function onDelete(c: AssistantConversation) {
  if (busy.value) {
    return;
  }
  if (!(await confirmDialog(deleteConversationConfirm(displayTitle(c))))) {
    return;
  }
  busy.value = true;
  try {
    await deleteConversation(c.id);
    ElMessage.success('已删除');
    selected.value = selected.value.filter((id) => id !== String(c.id));
    await reloadAll();
  } catch {
    /* 错误提示由 request 层统一弹 */
  } finally {
    busy.value = false;
  }
}

async function onBatchRestore() {
  const ids = selected.value.slice();
  if (busy.value || ids.length === 0) {
    return;
  }
  busy.value = true;
  try {
    const res = (await batchRestoreConversations(ids)) as unknown as { data?: number };
    const n = Number(res?.data ?? ids.length);
    ElMessage.success(`已恢复 ${n} 个会话`);
    selected.value = [];
    await reloadAll();
  } catch {
    /* 错误提示由 request 层统一弹 */
  } finally {
    busy.value = false;
  }
}

async function onBatchDelete() {
  const ids = selected.value.slice();
  if (busy.value || ids.length === 0) {
    return;
  }
  if (!(await confirmDialog(batchDeleteConfirm(ids.length)))) {
    return;
  }
  busy.value = true;
  try {
    const res = (await batchDeleteConversations(ids)) as unknown as { data?: number };
    const n = Number(res?.data ?? ids.length);
    ElMessage.success(`已删除 ${n} 个会话`);
    selected.value = [];
    await reloadAll();
  } catch {
    /* 错误提示由 request 层统一弹 */
  } finally {
    busy.value = false;
  }
}

async function onDeleteAll() {
  if (busy.value || allArchivedTotal.value <= 0) {
    return;
  }
  if (!(await confirmDialog(deleteAllArchivedConfirm(allArchivedTotal.value)))) {
    return;
  }
  busy.value = true;
  try {
    const res = (await deleteAllArchivedConversations()) as unknown as { data?: number };
    const n = Number(res?.data ?? allArchivedTotal.value);
    ElMessage.success(`已删除 ${n} 个已归档会话`);
    selected.value = [];
    await reloadAll();
  } catch {
    /* 错误提示由 request 层统一弹 */
  } finally {
    busy.value = false;
  }
}

let kwTimer: ReturnType<typeof setTimeout> | null = null;
watch(keyword, () => {
  if (kwTimer) {
    clearTimeout(kwTimer);
  }
  kwTimer = setTimeout(() => {
    kwTimer = null;
    selected.value = [];
    void load(true);
  }, 250);
});

watch([sort, projectFilter], () => {
  selected.value = [];
  void load(true);
});

onMounted(() => {
  if (!allowed.value) {
    router.replace('/403');
    return;
  }
  if (!folderWorkspace.loaded) {
    void folderWorkspace.load();
  }
  void load(true);
});

onBeforeUnmount(() => {
  if (kwTimer) {
    clearTimeout(kwTimer);
  }
});
</script>

<style lang="scss" scoped>
/* 调色板沿用扩展市场页：本地色槽全部指向全局 / 工作台令牌，亮暗自动切换 */
.arc-ws {
  --bd: var(--app-border);
  --bd-soft: var(--app-rule);
  --bg: var(--app-ground);
  --well: var(--app-raised);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --text-2: var(--app-muted);
  --mut: var(--app-faint);
  height: 100%;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  background: var(--bg);
  color: var(--text);
  font-size: 13px;
  line-height: 1.45;
}

.arc-main {
  flex: 1;
  width: 100%;
  max-width: 1120px;
  margin: 0 auto;
  padding: 20px 32px 48px;
  box-sizing: border-box;
  overflow-y: auto;
}

.arc-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.arc-head-tx {
  min-width: 0;

  h1 {
    margin: 0;
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.2px;
    color: var(--text);
  }

  p {
    margin: 6px 0 0;
    font-size: 13px;
    color: var(--mut);
  }
}

.arc-danger-btn {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid color-mix(in srgb, var(--el-color-danger) 40%, transparent);
  border-radius: 8px;
  background: transparent;
  color: var(--el-color-danger);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--el-color-danger-light-9);
  }
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}

.arc-tools {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 16px 0;
}

.arc-search {
  width: 360px;
  max-width: 100%;
}

.arc-selects {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.arc-sel {
  width: 168px;
}

.arc-state {
  padding: 40px 16px;
  text-align: center;
  color: var(--mut);
  font-size: 13px;

  b {
    display: block;
    color: var(--text);
    font-size: 14px;
    font-weight: 500;
  }
  p {
    margin: 6px 0 0;
  }
}

.arc-retry {
  margin-top: 10px;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;
}

.arc-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.arc-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
}

.arc-check {
  flex: none;
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--text);
  cursor: pointer;
}

.arc-row-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.arc-title {
  overflow: hidden;
  color: var(--text);
  font-size: 14px;
  font-weight: 500;
  line-height: 1.4;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.arc-meta {
  overflow: hidden;
  color: var(--mut);
  font-size: 12px;
  line-height: 1.35;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.arc-row-ops {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
}

.arc-btn {
  height: 28px;
  padding: 0 10px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: transparent;
  color: var(--text);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--well);
  }
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}

.arc-btn-danger {
  border-color: color-mix(in srgb, var(--el-color-danger) 40%, transparent);
  color: var(--el-color-danger);

  &:hover:not(:disabled) {
    background: var(--el-color-danger-light-9);
  }
}

.arc-scope-hint {
  margin: 12px 0 0;
  text-align: center;
  color: var(--mut);
  font-size: 12px;
}

.arc-more {
  display: block;
  width: 100%;
  margin-top: 12px;
  padding: 8px 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text-2);
  font-family: inherit;
  font-size: 12px;
  text-align: center;
  cursor: pointer;

  &:hover:not(:disabled) {
    color: var(--text);
  }
  &:disabled {
    cursor: not-allowed;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}

.arc-batch {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--bd-soft);
}

.arc-batch-count {
  margin-left: auto;
  color: var(--mut);
  font-size: 12px;
}

@media (max-width: 640px) {
  .arc-main {
    padding: 16px 12px 40px;
  }
  .arc-head {
    flex-wrap: wrap;
  }
  .arc-tools {
    flex-direction: column;
    align-items: stretch;
  }
  .arc-search {
    width: 100%;
  }
  .arc-selects {
    flex-wrap: wrap;
  }
  .arc-sel {
    flex: 1;
    min-width: 0;
    width: auto;
  }
  .arc-row {
    flex-wrap: wrap;
  }
  .arc-row-main {
    flex-basis: calc(100% - 44px);
  }
  .arc-row-ops {
    margin-left: auto;
  }
}
</style>
