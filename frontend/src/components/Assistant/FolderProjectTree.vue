<template>
  <section class="fpt" aria-label="项目">
    <!-- 分组标题：左侧 chevron 折叠 / 展开整个分组、右侧 ＋ = 上传文件夹新建项目
         （模拟图里标题旁还有项目计数，板上文字没写 → 不落地，登记待办） -->
    <div class="fpt-hd">
      <button
        type="button"
        class="fpt-fold"
        :aria-expanded="groupOpen ? 'true' : 'false'"
        :aria-label="groupOpen ? '折叠项目' : '展开项目'"
        :title="groupOpen ? '折叠项目' : '展开项目'"
        @click="groupOpen = !groupOpen"
      >
        <IconSpan :name="groupOpen ? 'chevron-down' : 'chevron-right'" :size="14" />
      </button>
      <span class="fpt-title">项目</span>
      <span class="sp" />
      <button
        type="button"
        class="fpt-add"
        title="上传文件夹"
        aria-label="上传文件夹，新建项目"
        @click="emit('upload-folder', null)"
      >
        <IconSpan name="plus" :size="14" />
      </button>
    </div>

    <template v-if="groupOpen">
      <p v-if="folderWorkspace.error" class="fpt-state fpt-err" role="alert">
        <span>{{ folderWorkspace.error }}</span>
        <button type="button" class="fpt-retry" @click="folderWorkspace.load(true)">重试</button>
      </p>
      <p v-else-if="!folderWorkspace.loaded && folderWorkspace.loading" class="fpt-state" role="status">正在读取项目…</p>
      <p v-else-if="tree.projects.length === 0 && tree.archived.length === 0" class="fpt-state">{{ (props.search || '').trim() ? '没有匹配的项目' : '还没有项目' }}</p>

      <div v-for="g in tree.projects" :key="'p-' + String(g.folder.id)" class="fpt-group">
        <FolderProjectRow
          :folder="g.folder"
          :expanded="isExpandedId(expandedIds, String(g.folder.id))"
          :unread="projectUnread(g)"
          :upload="uploadViewOf(g.folder)"
          @toggle="onToggle(g.folder)"
          @view-files="emit('view-files', g.folder)"
          @new-task="emit('new-task', g.folder)"
          @change-icon="emit('change-icon', g.folder)"
          @rename="emit('rename', g.folder)"
          @upload-folder="onRowUploadFolder"
          @set-pin="(f, pinned) => emit('set-pin', f, pinned)"
          @set-archived="(f, archived) => emit('set-archived', f, archived)"
          @hover-in="(rect) => scheduleInfoOpen(g.folder, rect)"
          @hover-leave="scheduleInfoHide"
          @focus-in="(rect) => scheduleInfoOpen(g.folder, rect)"
          @focus-out="scheduleInfoHide"
          @menu-open="closeInfoNow"
        />
        <template v-if="isExpandedId(expandedIds, String(g.folder.id))">
          <button
            v-if="draftVisible(g.folder.id)"
            type="button"
            class="fpt-draft"
            @click="emit('focus-draft')"
          >
            新任务（草稿）
          </button>
          <FolderTaskRow
            v-for="t in g.tasks"
            :key="t.threadId"
            :task="t"
            :active="String(t.threadId) === props.activeThreadId"
            :slot="slotOf(t, String(t.threadId) === props.activeThreadId)"
            :now="props.now"
            @open="(task) => emit('open-task', { task: asFolderTask(task, g.folder), folder: g.folder })"
            @view-files="(task) => emit('view-task-files', { task: asFolderTask(task, g.folder), folder: g.folder })"
            @archive="(task) => emit('archive-task', { task: asFolderTask(task, g.folder), folder: g.folder })"
            @rename="(task, title) => emit('rename-task', { task: asFolderTask(task, g.folder), folder: g.folder }, title)"
          />
          <p
            v-if="loadingByFolder[String(g.folder.id)] && !(tasksByFolder[String(g.folder.id)] ?? []).length"
            class="fpt-state"
            role="status"
          >
            正在读取任务…
          </p>
          <p
            v-else-if="errorByFolder[String(g.folder.id)]"
            class="fpt-state fpt-err"
            role="alert"
          >
            {{ errorByFolder[String(g.folder.id)] }}
          </p>
          <p v-else-if="!g.tasks.length && !draftVisible(g.folder.id)" class="fpt-state">这个项目还没有任务</p>
          <button v-if="canShowMore(g)" type="button" class="fpt-more" @click="loadMore(String(g.folder.id))">
            显示更多
          </button>
        </template>
      </div>

      <!-- 已归档项目折叠区（默认折叠）；行上「恢复」可用，展开后的任务只读回放 -->
      <div v-if="tree.archived.length > 0" class="fpt-arch">
        <button
          type="button"
          class="fpt-arch-hd"
          :aria-expanded="archivedOpen ? 'true' : 'false'"
          @click="archivedOpen = !archivedOpen"
        >
          <IconSpan :name="archivedOpen ? 'chevron-down' : 'chevron-right'" :size="12" />
          <span>已归档项目 ({{ tree.archived.length }})</span>
        </button>
        <template v-if="archivedOpen">
          <div v-for="g in tree.archived" :key="'a-' + String(g.folder.id)" class="fpt-group">
            <FolderProjectRow
              :folder="g.folder"
              :expanded="isExpandedId(expandedIds, String(g.folder.id))"
              :unread="false"
              :upload="uploadViewOf(g.folder)"
              @toggle="onToggle(g.folder)"
              @view-files="emit('view-files', g.folder)"
              @new-task="emit('new-task', g.folder)"
              @change-icon="emit('change-icon', g.folder)"
              @rename="emit('rename', g.folder)"
              @upload-folder="onRowUploadFolder"
              @set-pin="(f, pinned) => emit('set-pin', f, pinned)"
              @set-archived="(f, archived) => emit('set-archived', f, archived)"
              @hover-in="(rect) => scheduleInfoOpen(g.folder, rect)"
              @hover-leave="scheduleInfoHide"
              @focus-in="(rect) => scheduleInfoOpen(g.folder, rect)"
              @focus-out="scheduleInfoHide"
              @menu-open="closeInfoNow"
            />
            <template v-if="isExpandedId(expandedIds, String(g.folder.id))">
              <FolderTaskRow
                v-for="t in g.tasks"
                :key="'a-' + t.threadId"
                :task="t"
                :active="String(t.threadId) === props.activeThreadId"
                :slot="slotOf(t, String(t.threadId) === props.activeThreadId)"
                :now="props.now"
                folder-archived
                @open="(task) => emit('open-task', { task: asFolderTask(task, g.folder), folder: g.folder })"
                @view-files="(task) => emit('view-task-files', { task: asFolderTask(task, g.folder), folder: g.folder })"
                @archive="(task) => emit('archive-task', { task: asFolderTask(task, g.folder), folder: g.folder })"
                @rename="(task, title) => emit('rename-task', { task: asFolderTask(task, g.folder), folder: g.folder }, title)"
              />
              <p
                v-if="loadingByFolder[String(g.folder.id)] && !(tasksByFolder[String(g.folder.id)] ?? []).length"
                class="fpt-state"
                role="status"
              >
                正在读取任务…
              </p>
              <p
                v-else-if="errorByFolder[String(g.folder.id)]"
                class="fpt-state fpt-err"
                role="alert"
              >
                {{ errorByFolder[String(g.folder.id)] }}
              </p>
              <p v-else-if="!g.tasks.length" class="fpt-state">这个项目还没有任务</p>
              <button v-if="canShowMore(g)" type="button" class="fpt-more" @click="loadMore(String(g.folder.id))">
                显示更多
              </button>
            </template>
          </div>
        </template>
      </div>
    </template>

    <!-- 项目信息卡：Teleport 到 body、fixed 定位（组件内 Teleport），指针可移进卡片保持打开；避开输入区 -->
    <FolderInfoCard
      v-if="infoFolder && infoFolderId"
      ref="infoCardRef"
      :folder="infoFolder"
      :info="infoData.info"
      :loading="infoData.loading"
      :error="infoData.error"
      :anchor="infoAnchor"
      :height="infoCardHeight"
      :avoid="infoAvoid"
      :now="props.now"
      @enter="cancelInfoHide"
      @leave="scheduleInfoHide"
    />
  </section>
</template>

<script lang="ts">
/**
 * 左栏项目树（项目工作区 F3 / 契约 §3.3、§5.4，FE-3，2026-12-20）。
 *
 * 分组标题（chevron 折叠整个分组 / ＋ 上传文件夹新建项目；标题旁不显示项目计数，板上文字没写 → 不落地，见文件顶部说明）
 * → 项目行（可展开）
 * → 任务行（按项目懒加载：首次展开 listFolderTasks(folderId, 5, 0)，「显示更多」每次 +5）
 * → 草稿行（folderWorkspace.draftMode && draftFolderId === folder.id）→ 已归档项目折叠区（默认折叠）。
 * 搜索词同时过滤项目名与已加载到缓存的任务标题（buildFolderTree 负责）。
 * 任务缓存作废（上传结束 / 首句发出 / 会话列表刷新，父组件调 expose 方法）是静默重拉：旧任务留在屏上，
 * 新数据回来才替换；项目列表换新只丢「已经不在列表里」的项目（切账号 / 换作用域），
 * 改名 / 置顶 / 改图标不重拉。折叠且没展开过的项目用会话列表（父组件传入）兜底判断未读。
 * 纯逻辑（展开集合 / 分页合并 / 草稿行条件 / 未读判定）放普通 script 便于 node 单测。
 */
import {
  FOLDER_TASK_DEFAULT_LIMIT,
  FOLDER_TASK_LIMIT_STEP,
  buildFolderTree,
  nextFolderTaskLimit,
  type FolderTreeTaskGroup
} from './folderTree';
import type { AssistantFolderTaskVo, AssistantFolderVo } from '@/api/smartdock/assistant/folder';
import { isTaskUnread, resolveTaskSlot, type FolderTaskLike, type FolderTaskSlot } from './FolderTaskRow.vue';
import { projectUploadView, type AnchorRect } from './FolderProjectRow.vue';

/** 是否已展开（按字符串 id 集合） */
export function isExpandedId(ids: string[], id: string): boolean {
  return ids.includes(String(id));
}

/** 展开 / 折叠一个项目：返回新数组（不改入参） */
export function toggleExpandedId(ids: string[], id: string): string[] {
  const key = String(id);
  return ids.includes(key) ? ids.filter((x) => x !== key) : [...ids, key];
}

/** 首次展开项目的分页参数（默认 5 条，offset 0） */
export function initialTaskFetch(): { limit: number; offset: number } {
  return { limit: FOLDER_TASK_DEFAULT_LIMIT, offset: 0 };
}

/** 「显示更多」的分页参数：从已加载条数之后取 5 条 */
export function nextTaskFetch(loadedCount: number): { limit: number; offset: number } {
  return { limit: FOLDER_TASK_LIMIT_STEP, offset: Math.max(0, Math.floor(Number(loadedCount) || 0)) };
}

/** 「显示更多」后的可见上限：当前 +5，不超过已加载总数（直接用 folderTree.nextFolderTaskLimit） */
export function afterMoreVisibleLimit(currentLimit: number, loadedTotal: number): number {
  return nextFolderTaskLimit(currentLimit, loadedTotal);
}

/** 追加一页任务：按 threadId 去重、保留已加载顺序（同 threadId 以新页数据为准） */
export function mergeFolderTaskPage<T extends { threadId: string }>(loaded: T[], page: T[]): T[] {
  const base = Array.isArray(loaded) ? loaded.slice() : [];
  const incoming = Array.isArray(page) ? page : [];
  const seen = new Map<string, number>();
  base.forEach((t, i) => seen.set(String(t.threadId), i));
  for (const t of incoming) {
    const key = String(t.threadId);
    if (seen.has(key)) {
      base[seen.get(key)!] = t;
    } else {
      seen.set(key, base.length);
      base.push(t);
    }
  }
  return base;
}

/** 已归档任务不进项目树（它们仍在「已归档」筛选视图里可恢复） */
export function activeFolderTasks<T extends { archived?: boolean }>(list: T[] | null | undefined): T[] {
  return (Array.isArray(list) ? list : []).filter((t) => t?.archived !== true);
}

/** 草稿行出现条件：当前是新任务草稿，且草稿归属正是这个项目 */
export function draftRowVisible(draftMode: boolean, draftFolderId: string | null, folderId: string | number | null | undefined): boolean {
  if (!draftMode || !draftFolderId || folderId === null || folderId === undefined) {
    return false;
  }
  return String(draftFolderId) === String(folderId);
}

/** 项目折叠时的未读蓝点：已加载的任务里存在未读（无数据 / 无已读基线不画假点） */
export function hasUnreadInProject(
  tasks: Array<{ threadId: string; lastMessageTime?: string | null }>,
  readAtOf: (threadId: string) => number | null
): boolean {
  return (tasks ?? []).some((t) => isTaskUnread(t, readAtOf(String(t.threadId))));
}

/** 未读兜底用的一行：会话列表行（AssistantConversation）或项目任务行都兼容 */
export interface UnreadFallbackRow {
  threadId: string;
  title?: string | null;
  folderId?: number | string | null;
  lastMessageTime?: string | null;
  /** 会话行的状态（已归档 = ARCHIVED） */
  status?: string;
  /** 任务行的归档标记 */
  archived?: boolean;
}

/** 这一行是否未读（lastMessageTime 晚于本机记的已读时间；没有已读基线 = false） */
export function isRowUnread(
  row: { threadId: string; lastMessageTime?: string | null },
  readAtOf: (threadId: string) => number | null
): boolean {
  return isTaskUnread(row, readAtOf(String(row.threadId)));
}

/** 会话列表里属于某个项目、且没归档的任务（折叠项目的未读兜底；列表里没有这个项目就返回空） */
export function fallbackRowsOfProject<T extends UnreadFallbackRow>(
  rows: T[] | null | undefined,
  folderId: string | number
): T[] {
  const key = String(folderId);
  return (Array.isArray(rows) ? rows : []).filter(
    (r) => !!r && String(r.folderId ?? '') === key && r.archived !== true && r.status !== 'ARCHIVED'
  );
}

/** 任务行状态槽（当前打开任务不画未读） */
export function taskSlotFor(task: FolderTaskLike, active: boolean, readAt: number | null): FolderTaskSlot {
  return resolveTaskSlot(task, { active, readAt });
}
</script>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue';
import IconSpan from './IconSpan.vue';
import FolderProjectRow from './FolderProjectRow.vue';
import FolderTaskRow from './FolderTaskRow.vue';
import FolderInfoCard, {
  INFO_HIDE_DELAY_MS,
  INFO_HOVER_DELAY_MS,
  createDelayedOpen,
  type CardAnchor
} from './FolderInfoCard.vue';
import { folderWorkspace } from './folderWorkspaceStore';
import { folderUploadStore } from './folderUploadStore';
import { listFolderTasks } from '@/api/smartdock/assistant/folder';
import { readTaskReadAt, rememberTaskReadAt } from './FolderTaskRow.vue';
import { projectUploadView as uploadViewOfBatch } from './FolderProjectRow.vue';
import { organizeErrorMessage } from './fileOrganize';

const props = withDefaults(
  defineProps<{
    search?: string;
    activeThreadId?: string;
    now?: number;
    /** 会话列表（工作台已加载的那份）：折叠且没展开加载过的项目，用它兜底判断未读 */
    conversationRows?: UnreadFallbackRow[];
    /** 信息卡要避开的区域（输入框）：压到它时改放到它上方或下方（计划 F3：不遮挡输入区） */
    infoAvoid?: () => CardAnchor | null;
  }>(),
  { search: '', activeThreadId: '', now: () => Date.now(), conversationRows: () => [] }
);

const emit = defineEmits<{
  'open-task': [payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }];
  'view-task-files': [payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }];
  'archive-task': [payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }];
  'rename-task': [payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }, title: string];
  'new-task': [folder: AssistantFolderVo];
  'view-files': [folder: AssistantFolderVo];
  'upload-folder': [folderId: string | null];
  'change-icon': [folder: AssistantFolderVo];
  rename: [folder: AssistantFolderVo];
  'set-pin': [folder: AssistantFolderVo, pinned: boolean];
  'set-archived': [folder: AssistantFolderVo, archived: boolean];
  'focus-draft': [];
}>();

const groupOpen = ref(true);
const archivedOpen = ref(false);
const expandedIds = ref<string[]>([]);

const tasksByFolder = reactive<Record<string, AssistantFolderTaskVo[]>>({});
const loadingByFolder = reactive<Record<string, boolean>>({});
const exhaustedByFolder = reactive<Record<string, boolean>>({});
const errorByFolder = reactive<Record<string, string | null>>({});
const visibleLimits = reactive<Record<string, number>>({});
const reqSeq = new Map<string, number>();

function folderIdOf(folder: { id: number | string }): string {
  return String(folder.id);
}

/** 行组件发回的是最小字段集（FolderTaskLike）；发给父组件的载荷补齐成后端任务 VO 字段（不出类型断言） */
function asFolderTask(t: FolderTaskLike, folder: AssistantFolderVo): AssistantFolderTaskVo {
  return {
    id: t.id ?? t.threadId,
    threadId: t.threadId,
    title: t.title ?? null,
    lastMessageTime: t.lastMessageTime ?? null,
    running: t.running === true,
    lastRunStatus: t.lastRunStatus ?? null,
    archived: t.archived === true,
    folderId: t.folderId ?? folder.id
  };
}

/** 缓存里已加载的任务（去掉已归档任务） */
const loadedTasks = computed<Record<string, AssistantFolderTaskVo[]>>(() => {
  const out: Record<string, AssistantFolderTaskVo[]> = {};
  for (const key of Object.keys(tasksByFolder)) {
    out[key] = activeFolderTasks(tasksByFolder[key]);
  }
  return out;
});

const tree = computed(() =>
  buildFolderTree<AssistantFolderTaskVo>({
    folders: folderWorkspace.folders,
    tasksByFolder: loadedTasks.value,
    search: props.search,
    visibleLimits: { ...visibleLimits }
  })
);

/* ---- 任务加载（首次展开 5 条；显示更多每次 +5；作废 = 静默重拉首页） ---- */
/** 给用户看的原因：后端给的中文原话优先；请求库自带的英文（Network Error / timeout…）不给用户看，用兜底（与整理文件同一口径） */
function taskErrMsg(e: unknown): string {
  return organizeErrorMessage(e, '任务读取失败');
}

/** 拉一个项目的首页（limit 至少 5 条）。成功才写缓存并返回 true；失败只记原因，旧数据照旧显示 */
async function fetchFirstPage(id: string, limit: number): Promise<boolean> {
  const seq = (reqSeq.get(id) ?? 0) + 1;
  reqSeq.set(id, seq);
  loadingByFolder[id] = true;
  errorByFolder[id] = null;
  try {
    const page = await listFolderTasks(id, limit, 0);
    if (reqSeq.get(id) !== seq) {
      return false;
    }
    const rows = Array.isArray(page) ? page : [];
    tasksByFolder[id] = rows;
    exhaustedByFolder[id] = rows.length < limit;
    return true;
  } catch (e: unknown) {
    if (reqSeq.get(id) === seq) {
      errorByFolder[id] = taskErrMsg(e);
    }
    return false;
  } finally {
    if (reqSeq.get(id) === seq) {
      loadingByFolder[id] = false;
    }
  }
}

async function loadFirstPage(id: string): Promise<void> {
  if (await fetchFirstPage(id, FOLDER_TASK_DEFAULT_LIMIT)) {
    visibleLimits[id] = FOLDER_TASK_DEFAULT_LIMIT;
  }
}

/** 静默重拉：条数按当前露出的上限取（点过「显示更多」不会被缩回 5 条），旧数据留到新数据回来 */
async function reloadTasks(id: string): Promise<void> {
  await fetchFirstPage(id, Math.max(FOLDER_TASK_DEFAULT_LIMIT, visibleLimits[id] ?? 0));
}

function ensureLoaded(id: string): void {
  if (tasksByFolder[id] !== undefined || loadingByFolder[id]) {
    return;
  }
  void loadFirstPage(id);
}

async function loadMore(id: string): Promise<void> {
  if (loadingByFolder[id] || exhaustedByFolder[id]) {
    return;
  }
  const loaded = tasksByFolder[id] ?? [];
  const fetch = nextTaskFetch(loaded.length);
  const seq = (reqSeq.get(id) ?? 0) + 1;
  reqSeq.set(id, seq);
  loadingByFolder[id] = true;
  try {
    const page = await listFolderTasks(id, fetch.limit, fetch.offset);
    if (reqSeq.get(id) !== seq) {
      return;
    }
    const rows = Array.isArray(page) ? page : [];
    const merged = mergeFolderTaskPage(loaded, rows);
    tasksByFolder[id] = merged;
    visibleLimits[id] = afterMoreVisibleLimit(visibleLimits[id] ?? FOLDER_TASK_DEFAULT_LIMIT, merged.length);
    exhaustedByFolder[id] = rows.length < fetch.limit;
    errorByFolder[id] = null;
  } catch (e: unknown) {
    if (reqSeq.get(id) === seq) {
      errorByFolder[id] = taskErrMsg(e);
    }
  } finally {
    if (reqSeq.get(id) === seq) {
      loadingByFolder[id] = false;
    }
  }
}

function onToggle(folder: AssistantFolderVo): void {
  const id = folderIdOf(folder);
  const next = toggleExpandedId(expandedIds.value, id);
  expandedIds.value = next;
  if (isExpandedId(next, id)) {
    ensureLoaded(id);
  } else {
    closeInfoNow();
  }
}

function canShowMore(g: FolderTreeTaskGroup<AssistantFolderTaskVo>): boolean {
  const id = String(g.folder.id);
  if ((props.search || '').trim()) {
    // 搜索只过滤已加载到缓存的任务，不去后端翻页
    return false;
  }
  if (loadingByFolder[id] || exhaustedByFolder[id]) {
    return false;
  }
  // 用已加载的原始条数（含归档任务）判：首页混进归档任务时，过滤后的可见条数会小于上限，
  // 拿它判会让「显示更多」直接消失、后面更早的活动任务永远翻不到；缓存里还有被切掉的可见任务也算。
  const rawLoaded = (tasksByFolder[id] ?? []).length;
  return rawLoaded >= g.visibleLimit || g.hiddenCount > 0;
}

/* ---- 缓存作废（expose）：旧数据留在屏上，新数据回来才替换，任务区不闪「正在读取任务…」 ---- */
/** 作废时必须递增序号：作废前发出的在途请求回来也不许写回旧数据 */
function bumpSeq(id: string): void {
  reqSeq.set(id, (reqSeq.get(id) ?? 0) + 1);
  loadingByFolder[id] = false;
}
function dropTasks(id: string): void {
  bumpSeq(id);
  delete tasksByFolder[id];
  delete errorByFolder[id];
  delete exhaustedByFolder[id];
  delete visibleLimits[id];
}
/** 作废一个项目：加载过才静默重拉；没加载过等展开时自然拉最新的，不为此发请求 */
function invalidateFolder(folderId: string | number | null | undefined): void {
  const id = folderId === null || folderId === undefined ? '' : String(folderId);
  if (!id) {
    invalidateTasks();
    return;
  }
  if (tasksByFolder[id] !== undefined) {
    void reloadTasks(id);
  }
}

/** 作废全部：加载过的、展开着的（含首次加载失败的）各静默重拉一次 */
function invalidateTasks(): void {
  const ids = new Set<string>([...Object.keys(tasksByFolder), ...expandedIds.value.map((x) => String(x))]);
  for (const id of ids) {
    void reloadTasks(id);
  }
}

defineExpose({ invalidateTasks, invalidateFolder });

/* ---- 已读状态 & 状态槽 ---- */
const readTick = ref(0);
function markRead(threadId: string | null | undefined): void {
  if (threadId) {
    rememberTaskReadAt(threadId, Date.now());
  }
}
// 「正在看」= 已读：打开那一刻记一次；切走时把上一条再记一次（看着的时候来的回复也算看过）
watch(
  () => props.activeThreadId,
  (tid, prev) => {
    markRead(prev);
    markRead(tid);
    readTick.value += 1;
  },
  { immediate: true }
);
// 关页面 / 刷新前补记一次：不然「看着的时候来了新消息，然后按 F5」会被误判成未读
function onPageHide(): void {
  markRead(props.activeThreadId);
}
if (typeof window !== 'undefined') {
  window.addEventListener('pagehide', onPageHide);
}

function slotOf(task: AssistantFolderTaskVo, active: boolean): FolderTaskSlot {
  readTick.value;
  return resolveTaskSlot(task, { active, readAt: readTaskReadAt(String(task.threadId)) });
}
function projectUnread(g: FolderTreeTaskGroup<AssistantFolderTaskVo>): boolean {
  readTick.value;
  const id = String(g.folder.id);
  const cached = tasksByFolder[id];
  const readAtOf = (tid: string) => readTaskReadAt(tid);
  // 加载过的项目看「已加载的全部任务」（不止当前可见的前 5 条），避免隐藏条目里的未读漏报；
  // 没展开加载过的项目用会话列表兜底，不然折叠项目永远没有未读点
  if (cached !== undefined) {
    return activeFolderTasks(cached).some((t) => isRowUnread(t, readAtOf));
  }
  return fallbackRowsOfProject(props.conversationRows, id).some((t) => isRowUnread(t, readAtOf));
}
function draftVisible(folderId: number | string): boolean {
  return draftRowVisible(folderWorkspace.draftMode, folderWorkspace.draftFolderId, folderId);
}
function uploadViewOf(folder: AssistantFolderVo): { label: string; percent: number } | null {
  return uploadViewOfBatch(folderUploadStore.getBatch(folder.id));
}
function onRowUploadFolder(folder: AssistantFolderVo): void {
  emit('upload-folder', String(folder.id));
}

/* ---- 项目列表换新 / 草稿归属变化 / 上传结束 ---- */
// 项目列表换新只丢「已经不在列表里」的项目缓存并折叠它（切账号 / 换作用域会清空列表）；
// 改名 / 置顶 / 改图标 / 归档后列表还是同一批项目 → 不丢缓存、不重拉，任务区不闪
watch(
  () => folderWorkspace.folders,
  (folders) => {
    const alive = new Set((folders ?? []).map((f) => String(f.id)));
    for (const id of Object.keys(tasksByFolder)) {
      if (!alive.has(id)) {
        dropTasks(id);
      }
    }
    if (expandedIds.value.some((id) => !alive.has(id))) {
      expandedIds.value = expandedIds.value.filter((id) => alive.has(id));
    }
  }
);

watch(
  () => [folderWorkspace.draftMode, folderWorkspace.draftFolderId] as const,
  ([draftMode, fid]) => {
    if (draftMode && fid) {
      if (!isExpandedId(expandedIds.value, fid)) {
        expandedIds.value = toggleExpandedId(expandedIds.value, fid);
      }
      ensureLoaded(fid);
    }
  }
);

let batchStatuses: Record<string, string> = {};
watch(
  () => folderUploadStore.batches,
  (batches) => {
    for (const key of Object.keys(batches)) {
      const status = batches[key]?.status ?? '';
      const before = batchStatuses[key];
      if ((status === 'done' || status === 'failed') && before && before !== status) {
        if (key.startsWith('f:')) {
          invalidateFolder(key.slice(2));
        }
      }
    }
    const next: Record<string, string> = {};
    for (const key of Object.keys(batches)) {
      next[key] = batches[key]?.status ?? '';
    }
    batchStatuses = next;
  },
  { deep: true }
);

/* ---- 项目信息卡（悬停约 300ms 触发；键盘聚焦可触发；触屏不弹；指针可移进卡片保持打开） ---- */
const infoOpenTimer = createDelayedOpen(INFO_HOVER_DELAY_MS);
const infoHideTimer = createDelayedOpen(INFO_HIDE_DELAY_MS);
const infoFolderId = ref<string | null>(null);
const infoAnchor = ref<CardAnchor>({ left: 0, top: 0, right: 0, bottom: 0 });
/** 要避开的区域（输入框），打开那一刻取一次 */
const infoAvoid = ref<CardAnchor | null>(null);
/** 卡片真实高度（渲染后量一次；jsdom 等量不到的环境保持 0，组件内按保守值算） */
const infoCardHeight = ref(0);
/** 信息卡组件实例（根是 Teleport，量高度要走它交出来的 cardRef，见 FolderInfoCard） */
const infoCardRef = ref<{ cardRef?: HTMLElement | null } | null>(null);

function canShowInfoCard(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false;
  }
  try {
    // 触屏（无 hover 设备）不弹信息卡
    return window.matchMedia('(hover: hover)').matches;
  } catch {
    return false;
  }
}
function openInfoNow(folder: AssistantFolderVo, rect?: AnchorRect): void {
  if (!canShowInfoCard()) {
    return;
  }
  infoHideTimer.cancel();
  const id = folderIdOf(folder);
  infoFolderId.value = id;
  if (rect) {
    infoAnchor.value = { left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom };
  }
  infoAvoid.value = typeof props.infoAvoid === 'function' ? (props.infoAvoid() ?? null) : null;
  void folderWorkspace.getInfo(id);
}
function scheduleInfoOpen(folder: AssistantFolderVo, rect: AnchorRect): void {
  if (!canShowInfoCard()) {
    return;
  }
  infoHideTimer.cancel();
  infoOpenTimer.schedule(() => openInfoNow(folder, rect));
}
function scheduleInfoHide(): void {
  infoOpenTimer.cancel();
  if (!infoFolderId.value) {
    return;
  }
  infoHideTimer.schedule(() => {
    infoFolderId.value = null;
  });
}
function cancelInfoHide(): void {
  infoHideTimer.cancel();
}
function closeInfoNow(): void {
  infoOpenTimer.cancel();
  infoHideTimer.cancel();
  infoFolderId.value = null;
}

const infoFolder = computed<AssistantFolderVo | null>(() => {
  const id = infoFolderId.value;
  if (!id) {
    return null;
  }
  return folderWorkspace.folderById(id) ?? null;
});
const infoData = computed<{ info: ReturnType<typeof folderWorkspace.peekInfo>; loading: boolean; error: string | null }>(() => {
  const id = infoFolderId.value;
  if (!id) {
    return { info: null, loading: false, error: null };
  }
  return {
    info: folderWorkspace.infoCache[id]?.info ?? null,
    loading: folderWorkspace.infoLoading[id] === true,
    error: folderWorkspace.infoError[id] ?? null
  };
});
// 夹底 / 避开输入区都按真实高度算：读取中两行、读到后三行，内容变了重量一次
watch(
  () => [infoFolderId.value, infoData.value] as const,
  async () => {
    if (!infoFolderId.value) {
      return;
    }
    await nextTick();
    const el = infoCardRef.value?.cardRef;
    infoCardHeight.value = el && el.offsetHeight > 0 ? el.offsetHeight : 0;
  },
  { flush: 'post' }
);

onBeforeUnmount(() => {
  infoOpenTimer.cancel();
  infoHideTimer.cancel();
  if (typeof window !== 'undefined') {
    window.removeEventListener('pagehide', onPageHide);
  }
});

</script>

<style lang="scss" scoped>
.fpt {
  padding: 0 0 4px;
  user-select: none;
}

.fpt-hd {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 8px 4px 4px 2px;
  font-size: 14px;
  font-weight: 500;
  color: var(--dcs-text-secondary);
}
.fpt-fold {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--color-surface-hover, var(--el-fill-color-light));
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}
.fpt-title {
  flex: 1;
  min-width: 0;
}
.fpt-add {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--color-surface-hover, var(--el-fill-color-light));
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}
.fpt-state {
  margin: 2px 0;
  padding: 4px 10px;
  font-size: 12px;
  color: var(--dcs-text-placeholder);
  overflow-wrap: anywhere;
}
.fpt-err {
  color: var(--dcs-color-danger);
}
.fpt-retry {
  margin-left: 6px;
  padding: 0 4px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--el-color-primary);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}
.fpt-group {
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.fpt-more {
  align-self: flex-start;
  padding: 4px 10px 4px 26px;
  border: 0;
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    color: var(--dcs-text-primary);
    text-decoration: underline;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}
.fpt-draft {
  display: flex;
  align-items: center;
  min-height: 32px;
  padding: 0 8px 0 52px;
  border: 0;
  border-radius: var(--dcs-radius-md);
  background: var(--color-selected, color-mix(in srgb, var(--app-text, #181818) 9%, transparent));
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}
.fpt-arch {
  margin-top: 6px;
  padding-top: 4px;
  border-top: 1px dashed var(--dcs-border-color-lighter);
}
.fpt-arch-hd {
  display: flex;
  align-items: center;
  gap: 4px;
  width: 100%;
  padding: 4px 6px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;

  &:hover {
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}

/* 触屏（无 hover）：行高 ≥40px */
@media (hover: none) {
  .fpt-draft {
    min-height: 40px;
  }
}
</style>
