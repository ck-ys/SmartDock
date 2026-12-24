<template>
  <div class="et-wrap">
    <!-- 管理员工具条：右上「搜索专家团」（300ms 防抖，前端过滤）+「新建专家团」 -->
    <div v-if="canEdit && loaded && !errorText && teams.length > 0" class="et-toolbar">
      <label class="et-search">
        <IconSpan name="search" :size="14" />
        <input
          v-model="qRaw"
          class="et-search-input"
          type="search"
          placeholder="搜索专家团"
          aria-label="搜索专家团"
        />
      </label>
      <button type="button" class="et-btn et-btn-primary et-new" @click="openCreate">+ 新建专家团</button>
    </div>

    <!-- 加载中：骨架 2 张 +「正在加载专家团…」；加载未完成时页签不显示未确认的数量 -->
    <template v-if="loading && !loaded">
      <p class="et-loading" role="status">
        <IconSpan name="loader-circle" :size="14" class="et-spin" /> 正在加载专家团…
      </p>
      <div class="et-grid" aria-hidden="true">
        <div v-for="i in 2" :key="'et-sk' + i" class="et-skeleton-card">
          <div class="et-sk-head">
            <span class="et-sk-ic" />
            <span class="et-sk-lines">
              <span class="et-sk-line w50" />
              <span class="et-sk-line w80" />
            </span>
          </div>
          <span class="et-sk-line w60" />
          <span class="et-sk-line w90" />
          <span class="et-sk-line w40" />
        </div>
      </div>
    </template>

    <!-- 失败：横幅说明已有专家不受影响 + 卡片区「加载失败」+「重试」 -->
    <template v-else-if="errorText">
      <div class="et-banner is-error" role="alert">
        <IconSpan name="warn" :size="14" />
        <span>专家团加载失败，已有专家不受影响</span>
      </div>
      <div class="et-state et-state-error">
        <b>加载失败</b>
        <p v-if="errorDetail">{{ errorDetail }}</p>
        <button type="button" class="et-btn et-retry" @click="load">重试</button>
      </div>
    </template>

    <template v-else-if="loaded">
      <!-- 普通成员：只读提示，无任何新建 / 编辑 / 删除按钮 -->
      <div v-if="!canEdit" class="et-banner is-info">
        <IconSpan name="info" :size="14" />
        <span>专家团由管理员维护，可直接在新任务里选择使用</span>
      </div>
      <!-- 管理员：有不可用团时顶部黄色横幅 -->
      <div v-if="canEdit && unavailableCount > 0" class="et-banner is-warn" role="status">
        <IconSpan name="warn" :size="14" />
        <span>有 {{ unavailableCount }} 个专家团暂不可用</span>
      </div>

      <div v-if="teams.length === 0" class="et-state et-empty">
        <span class="et-empty-ic" aria-hidden="true"><IconSpan name="user" :size="20" /></span>
        <b>还没有专家团</b>
        <p>把 1 位主理人和 1–4 位成员配在一起，就能在新任务里选团提问</p>
        <button v-if="canEdit" type="button" class="et-btn et-btn-primary et-empty-new" @click="openCreate">
          + 新建专家团
        </button>
      </div>

      <div v-else-if="filtered.length === 0" class="et-state">
        <b>没有找到匹配的专家团</b>
      </div>

      <div v-else class="et-grid">
        <TeamCard
          v-for="t in filtered"
          :key="t.id"
          :team="t"
          :can-edit="canEdit"
          :deleting="deletingId === String(t.id)"
          @edit="openEdit"
          @delete="onDelete"
        />
      </div>
    </template>

    <TeamFormDialog v-model="dialogOpen" :team="editing" @saved="onSaved" />
  </div>
</template>

<script setup lang="ts">
/**
 * 专家页第三页签「专家团」（2026-12-24 第三期 Q1-1 / Q4-1 / Q8-1）：
 * 管理员：搜索（300ms 防抖，filterTeams 前端过滤）+ 新建 / 编辑 / 删除（删除二次确认）；
 * 普通成员：只读（无新建 / 编辑 / 删除），顶部横幅「专家团由管理员维护，可直接在新任务里选择使用」；
 * 卡片可点「查看成员」展开只读名单。
 * 四态：加载（2 张骨架 + 正在加载专家团…）/ 失败（横幅 + 加载失败 + 重试）/ 空态 / 正常列表。
 * 不写未确认数量：TeamTab 只在读取成功后 emit count，加载开始 / 失败 emit null。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  deleteExpertTeam,
  expertTeamErrorMessage,
  filterTeams,
  listExpertTeams,
  unwrapTeamList,
  type ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import TeamCard from './TeamCard.vue';
import TeamFormDialog from './TeamFormDialog.vue';
import { teamUnavailableCount } from './teamHelpers';

const props = defineProps<{
  /** 管理员视角（subagent:edit 或超管）：可建 / 改 / 删；false = 普通成员只读 */
  canEdit?: boolean;
}>();
const emit = defineEmits<{
  /** 页签数量徽标：读取成功传条数；读取开始 / 失败传 null（不显示未确认的数量） */
  count: [number | null];
}>();

const canEdit = computed(() => props.canEdit === true);

const loading = ref(true);
const loaded = ref(false);
const errorText = ref('');
const teams = ref<ExpertTeamVo[]>([]);

const qRaw = ref('');
const q = ref('');
let qTimer: ReturnType<typeof setTimeout> | null = null;
let loadSeq = 0;

watch(qRaw, (v) => {
  if (qTimer) clearTimeout(qTimer);
  qTimer = setTimeout(() => {
    q.value = v.trim();
    qTimer = null;
  }, 300);
});

const filtered = computed(() => filterTeams(teams.value, q.value));
const unavailableCount = computed(() => teamUnavailableCount(teams.value));
const errorDetail = computed(() => (errorText.value === '专家团加载失败' ? '' : errorText.value));

async function load() {
  const seq = ++loadSeq;
  loading.value = true;
  errorText.value = '';
  emit('count', null);
  try {
    const res = await listExpertTeams();
    if (seq !== loadSeq) return;
    const data = unwrapTeamList(res);
    teams.value = data.items;
    loaded.value = true;
    emit('count', data.items.length);
  } catch (e: unknown) {
    if (seq !== loadSeq) return;
    teams.value = [];
    errorText.value = expertTeamErrorMessage(e, '专家团加载失败');
    emit('count', null);
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
}

/* ---------- 新建 / 编辑弹窗 ---------- */
const dialogOpen = ref(false);
const editing = ref<ExpertTeamVo | null>(null);

function openCreate() {
  if (!canEdit.value) return;
  editing.value = null;
  dialogOpen.value = true;
}

function openEdit(team: ExpertTeamVo) {
  if (!canEdit.value) return;
  editing.value = team;
  dialogOpen.value = true;
}

function onSaved() {
  dialogOpen.value = false;
  void load();
}

/* ---------- 删除（二次确认） ---------- */
const deletingId = ref<string | null>(null);

async function onDelete(team: ExpertTeamVo) {
  if (!canEdit.value || deletingId.value) return;
  try {
    await ElMessageBox.confirm('删除后不影响历史会话和开团记录', `删除专家团「${team.name}」？`, {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  deletingId.value = String(team.id);
  try {
    await deleteExpertTeam(String(team.id));
    ElMessage.success('专家团已删除');
    await load();
  } catch (e: unknown) {
    ElMessage.error(expertTeamErrorMessage(e, '删除专家团失败，请稍后重试'));
  } finally {
    deletingId.value = null;
  }
}

onMounted(() => {
  void load();
});

onBeforeUnmount(() => {
  loadSeq += 1;
  if (qTimer) {
    clearTimeout(qTimer);
    qTimer = null;
  }
});
</script>

<style lang="scss" scoped>
/* 配色只用工作台令牌（--app-* / --el-color-* / --dcs-*），不写字面色值；字号走六档令牌。 */
.et-wrap {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}

.et-toolbar {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}
.et-search {
  flex: 0 1 280px;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-faint);

  &:focus-within {
    border-color: var(--app-faint);
    color: var(--app-muted);
  }
}
.et-search-input {
  flex: 1;
  min-width: 0;
  align-self: stretch;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
}
.et-search-input::placeholder {
  color: var(--el-text-color-placeholder);
}

.et-btn {
  box-sizing: border-box;
  flex: none;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-muted);
  font-family: inherit;
  font-size: var(--dcs-font-base);
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
.et-btn-primary {
  border-color: var(--app-text);
  background: var(--app-text);
  color: var(--app-surface);
  font-weight: 600;

  &:hover {
    background: var(--app-text);
    color: var(--app-surface);
    opacity: 0.9;
  }
}

.et-loading {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
}
.et-spin {
  animation: et-spin-rotate 1s linear infinite;
}
@keyframes et-spin-rotate {
  to {
    transform: rotate(360deg);
  }
}

.et-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  align-items: stretch;
  min-width: 0;
}

/* 加载骨架卡：2 张 */
.et-skeleton-card {
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  min-height: 128px;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
}
.et-sk-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.et-sk-ic {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: var(--dcs-radius-md);
  background: var(--app-raised);
}
.et-sk-lines {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.et-sk-line {
  display: block;
  height: 10px;
  border-radius: 999px;
  background: var(--app-raised);
}
.et-sk-line.w40 {
  width: 40%;
}
.et-sk-line.w50 {
  width: 50%;
}
.et-sk-line.w60 {
  width: 60%;
}
.et-sk-line.w80 {
  width: 80%;
}
.et-sk-line.w90 {
  width: 90%;
}

.et-banner {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  font-size: var(--dcs-font-base);
  line-height: 19px;
  overflow-wrap: anywhere;

  :deep(.iswap) {
    margin-top: 2px;
  }
  &.is-error {
    border-color: var(--el-color-danger-light-5);
    background: var(--el-color-danger-light-9);
    color: var(--el-color-danger);
  }
  &.is-warn {
    border-color: var(--el-color-warning-light-5);
    background: var(--el-color-warning-light-9);
    color: var(--el-color-warning);
  }
  &.is-info {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-color-primary-light-9);
    color: var(--app-text);

    :deep(.iswap) {
      color: var(--el-color-primary);
    }
  }
}

.et-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 24px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  text-align: center;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-lg);
    font-weight: 600;
    line-height: 20px;
    overflow-wrap: anywhere;
  }
  p {
    margin: 0;
    color: var(--app-muted);
    font-size: var(--dcs-font-base);
    line-height: 19px;
    overflow-wrap: anywhere;
  }
  > button {
    margin-top: 6px;
  }
}
.et-empty {
  border-style: dashed;
}
.et-empty-ic {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
}
.et-state-error {
  border-color: var(--el-color-danger-light-5);
  background: var(--el-color-danger-light-9);

  b {
    color: var(--el-color-danger);
  }
}

@media (max-width: 767px) {
  .et-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 640px) {
  .et-search,
  .et-btn {
    min-height: 44px;
  }
  .et-search {
    flex: 1 1 150px;
  }
}
</style>
