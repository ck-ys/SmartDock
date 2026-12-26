<template>
  <div v-if="allowed" class="ex-page">
    <main class="ex-main" :class="{ 'is-editing': editorOpen }">
      <div v-if="!editorOpen" class="ex-head">
        <div class="ex-head-txt">
          <h1>专家</h1>
          <p>{{ headHint }}</p>
        </div>
        <span v-if="!canManage" class="ex-role-tag">成员视角 · 只读使用</span>
        <template v-if="activeTab !== 'teams'">
          <div class="ex-search">
            <IconSpan name="search" :size="14" />
            <input v-model="qRaw" class="ex-search-input" type="search" placeholder="搜索专家" aria-label="搜索专家" />
          </div>
          <button v-if="canManage" type="button" class="ex-btn ex-new" @click="onNewExpert">+ 新建专家</button>
        </template>
      </div>

      <div v-if="!editorOpen" class="ex-tabs" role="tablist" aria-label="专家页签">
        <button
          class="ex-tab"
          :class="{ on: activeTab === 'center' }"
          type="button"
          role="tab"
          :aria-selected="activeTab === 'center' ? 'true' : 'false'"
          @click="setTab('center')"
        >
          专家中心
        </button>
        <button
          v-if="canManage"
          class="ex-tab"
          :class="{ on: activeTab === 'mine' }"
          type="button"
          role="tab"
          :aria-selected="activeTab === 'mine' ? 'true' : 'false'"
          @click="setTab('mine')"
        >
          我的专家 <span v-if="loaded && !errorText" class="ex-tab-badge">{{ myCreatedCount }}</span>
        </button>
        <button
          class="ex-tab"
          :class="{ on: activeTab === 'teams' }"
          type="button"
          role="tab"
          :aria-selected="activeTab === 'teams' ? 'true' : 'false'"
          @click="setTab('teams')"
        >
          专家团 <span v-if="teamCount !== null" class="ex-tab-badge">{{ teamCount }}</span>
        </button>
      </div>

      <template v-if="activeTab === 'center'">
        <div class="ex-toolbar">
          <span v-if="countText" class="ex-count" :aria-busy="loading ? 'true' : undefined">{{ countText }}</span>
          <div class="ex-actions">
            <div v-if="canManage" ref="bulkMenuRef" class="ex-bulk-menu">
              <button type="button" class="ex-btn ex-bulk-trigger" :aria-expanded="bulkMenuOpen ? 'true' : 'false'" @click="bulkMenuOpen = !bulkMenuOpen">
                批量操作 ▾
              </button>
              <div v-if="bulkMenuOpen" class="ex-bulk-pop" role="menu" aria-label="批量操作">
                <button type="button" class="ex-bulk-item" role="menuitem" @click="enterBulk('disable')">批量停用</button>
                <button type="button" class="ex-bulk-item" role="menuitem" @click="enterBulk('enable')">批量启用</button>
              </div>
            </div>
          </div>
        </div>

        <div v-if="bulkMode" class="ex-bulkbar" role="region" aria-label="批量操作">
          <span class="ex-bulk-count">已选 {{ bulkSelected.length }} 个</span>
          <button type="button" class="ex-btn ex-bulk-all" @click="selectAllEligible">全选</button>
          <button type="button" class="ex-btn ex-bulk-cancel" @click="exitBulk">取消</button>
          <button type="button" class="ex-btn ex-bulk-run" :disabled="bulkBusy || bulkSelected.length === 0" @click="runBulk">
            {{ bulkMode === 'disable' ? '批量停用' : '批量启用' }}
          </button>
          <p v-if="bulkResult" class="ex-bulk-result" role="status">{{ bulkResult.summary }}</p>
          <ul v-if="bulkResult && bulkResult.failed.length" class="ex-bulk-fail">
            <li v-for="f in bulkResult.failed" :key="f.id">{{ f.reason }}</li>
          </ul>
        </div>

        <div class="ex-filters">
          <label class="ex-filter">
            <span class="ex-filter-lab">来源</span>
            <select v-model="source" aria-label="按来源筛选">
              <option value="">全部来源</option>
              <option value="builtin">预置</option>
              <option value="manual">自建</option>
            </select>
          </label>
          <label class="ex-filter">
            <span class="ex-filter-lab">分类</span>
            <select v-model="cat" aria-label="按分类筛选">
              <option value="">全部分类</option>
              <option v-for="c in categories" :key="c" :value="c">{{ c }}</option>
            </select>
          </label>
          <label v-if="canManage" class="ex-filter">
            <span class="ex-filter-lab">状态</span>
            <select v-model="status" aria-label="按状态筛选">
              <option value="">全部状态</option>
              <option value="enabled">已启用</option>
              <option value="disabled">已停用</option>
            </select>
          </label>
        </div>

        <!-- 三态：骨架（封面 6 + 卡片 15）/ 失败 / 空 -->
        <template v-if="loading && !loaded">
          <div v-if="showCovers" class="ex-covers" aria-hidden="true">
            <div v-for="i in 6" :key="'sc' + i" class="ex-skeleton-cover" />
          </div>
          <div class="ex-grid" :class="{ 'is-list': isList }" aria-label="正在读取专家列表">
            <!-- 卡片骨架照示意图 hy-loading：头像块 + 两行短线条 + 两行长线条 + 两个标签块 + 一行状态（原来是空灰块） -->
            <div v-for="i in 15" :key="'sk' + i" class="ex-skeleton-card" aria-hidden="true">
              <div class="ex-sk-head">
                <span class="ex-sk-av" />
                <span class="ex-sk-lines">
                  <span class="ex-sk-line w40" />
                  <span class="ex-sk-line w70" />
                </span>
              </div>
              <span class="ex-sk-line w95" />
              <span class="ex-sk-line w80" />
              <div class="ex-sk-row">
                <span class="ex-sk-pill" />
                <span class="ex-sk-pill" />
              </div>
              <span class="ex-sk-line w35" />
            </div>
          </div>
        </template>

        <div v-else-if="errorText" class="ex-state">
          <b>{{ errorText }}</b>
          <p>可以点重试再拉一次；还是不行就看服务是否正常。</p>
          <button class="ex-btn ex-retry" type="button" @click="load">重试</button>
        </div>

        <div v-else-if="centerItems.length === 0" class="ex-state">
          <b>还没有可用的专家</b>
          <p>同租户共享的专家会出现在这里。</p>
        </div>

        <template v-else>
          <section v-if="showCovers && covers.length" class="ex-covers" aria-label="按分类筛选">
            <button
              v-for="c in covers"
              :key="c.category"
              type="button"
              class="ex-cover"
              :class="{ on: cat === c.category }"
              :data-category="c.category"
              :aria-pressed="cat === c.category ? 'true' : 'false'"
              @click="toggleCategory(c.category)"
            >
              <span class="ex-cover-hd">
                <b>{{ c.category }}</b>
                <IconSpan name="grid" :size="14" />
              </span>
              <span class="ex-cover-exps">
                <span v-for="nm in c.names" :key="nm" class="ex-cover-exp" :title="nm">{{ nm }}</span>
                <span v-if="c.count > c.names.length" class="ex-cover-more">+{{ c.count - c.names.length }}</span>
              </span>
            </button>
          </section>

          <div v-if="filtered.length === 0" class="ex-state">
            <b>{{ filterEmptyText }}</b>
            <p>换个关键词，或清除筛选看看全部专家。</p>
            <button class="ex-btn ex-clear" type="button" @click="clearFilters">清除筛选</button>
          </div>

          <div v-else class="ex-grid" :class="{ 'is-list': isList }">
            <ExpertCard
              v-for="it in filtered"
              :key="it.id"
              :expert="it"
              :can-manage="canManage"
              :list="isList"
              :selectable="bulkMode !== null"
              :selected="bulkSelected.includes(it.id)"
              :select-disabled="!bulkEligible(it)"
              @summon="onSummon"
              @open="openDetail"
              @toggle-select="toggleBulkSelect"
            />
          </div>
        </template>
      </template>

      <TeamTab
        v-else-if="activeTab === 'teams'"
        :can-edit="canManage"
        @count="onTeamCount"
      />

      <MyExperts
        v-else
        ref="myRef"
        :class="{ 'is-editing': editorOpen }"
        :items="items"
        :loading="loading"
        :loaded="loaded"
        :error-text="errorText"
        @refresh="load"
        @open-detail="openDetail"
        @form-open="editorOpen = true"
        @form-close="editorOpen = false"
      />
    </main>

    <ExpertDetailDialog :expert-id="detailId" :can-manage="canManage" @close="detailId = null" @updated="load" />
  </div>
  <div v-else class="ex-blocked" aria-hidden="true" />
</template>

<script setup lang="ts">
/**
 * 专家页 /agent/experts（2026-12-21 工单 C；2026-12-22 工单 D 扩展）：
 * 两个页内页签：「专家中心」恒有；「我的专家」带数量徽标，仅 subagent:edit 或超管可见。
 * 专家中心：同租户可用专家列表（卡片墙）+ 搜索（300ms 防抖，前端过滤）+ 来源 / 分类 / 状态筛选 + 批量启停 + 卡片页脚召唤；
 * 草稿 / 待审核 / 已驳回只在「我的专家」；管理员额外看到已停用（灰显、无召唤按钮），成员看不到已停用。
 * 权限口径：超管（*:*:*）或 smartdock:assistant:use；管理入口用 smartdock:assistant:subagent:edit。
 * 无 smartdock:assistant:use（且非超管）不渲染，跳 /403（与扩展市场页面同口径）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useSettingsStore } from '@/store/modules/settings';
import { useUserStore } from '@/store/modules/user';
import { normalizeWorkbenchTheme } from '@/utils/theme';
import {
  batchToggleExperts,
  canManageExperts,
  canUseExperts,
  expertCategories,
  expertErrorMessage,
  expertCenterVisible,
  filterCenterExperts,
  listExperts,
  myCreatedExperts,
  unwrapExperts,
  type ExpertBatchFailedItem,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';
import { setPendingExpert, toExpertPick } from '@/views/smartdock/agent/bridge';
import ExpertCard from './ExpertCard.vue';
import MyExperts from './MyExperts.vue';
import ExpertDetailDialog from './ExpertDetailDialog.vue';
import TeamTab from './TeamTab.vue';

interface CategoryCover {
  category: string;
  names: string[];
  count: number;
}

type ExpertTab = 'center' | 'mine' | 'teams';
type BulkMode = 'disable' | 'enable';

const route = useRoute();
const router = useRouter();
const userStore = useUserStore();
const settingsStore = useSettingsStore();

/** 工作台主题（C7）：原版浅 / 原版深 / 方案一显示分类封面；方案二无封面纸墨三列；方案三冷白列表 */
// 与首页同一口径：非法 / 缺失值先归一化到 orig-light，避免首页按原版、专家页按方案二分支
const wsTheme = computed(() => normalizeWorkbenchTheme(settingsStore.workbenchTheme));
const showCovers = computed(() => ['orig-light', 'orig-dark', 'scheme-1'].includes(wsTheme.value));
const isList = computed(() => wsTheme.value === 'scheme-3');

const perms = computed<string[]>(() => userStore.permissions || []);
const allowed = computed(() => canUseExperts(perms.value));
const canManage = computed(() => canManageExperts(perms.value));

/* ---------- 列表加载 ---------- */
const loading = ref(false);
const loaded = ref(false);
const items = ref<ExpertVo[]>([]);
const errorText = ref('');

async function load() {
  loading.value = true;
  errorText.value = '';
  try {
    const res = await listExperts();
    items.value = unwrapExperts(res);
    loaded.value = true;
  } catch (e: unknown) {
    errorText.value = expertErrorMessage(e, '专家列表加载失败');
  } finally {
    loading.value = false;
  }
}

/* ---------- 页签（?tab=center|mine|teams，刷新保持） ---------- */
function tabFromQuery(): ExpertTab {
  const q = route.query as Record<string, unknown> | undefined;
  const t = String(q?.tab ?? '').trim();
  if (t === 'teams') return 'teams';
  if (t === 'mine' && canManage.value) return 'mine';
  return 'center';
}

const activeTab = ref<ExpertTab>(tabFromQuery());
const editorOpen = ref(false);
/** 专家团条数徽标：由 TeamTab 读取成功后回传；读取中 / 失败保持 null（不显示未确认数字） */
const teamCount = ref<number | null>(null);

function onTeamCount(n: number | null) {
  teamCount.value = n;
}

watch(
  () => (route.query as Record<string, unknown> | undefined)?.tab,
  () => {
    const t = tabFromQuery();
    if (t !== activeTab.value) {
      activeTab.value = t;
      editorOpen.value = false;
    }
  }
);

function setTab(t: ExpertTab) {
  if (t === 'mine' && !canManage.value) return;
  activeTab.value = t;
  editorOpen.value = false;
  const query = { ...((route.query as Record<string, unknown> | undefined) || {}), tab: t };
  void router.replace({ path: route.path || '/agent/experts', query });
}

const myRef = ref<{ openCreate: () => void } | null>(null);

function onNewExpert() {
  if (!canManage.value) return;
  setTab('mine');
  void nextTick(() => myRef.value?.openCreate());
}

/* ---------- 搜索（300ms 防抖）+ 筛选（纯前端） ---------- */
const qRaw = ref('');
const q = ref('');
const cat = ref('');
const source = ref<'' | 'builtin' | 'manual'>('');
const status = ref<'' | 'enabled' | 'disabled'>('');
let qTimer: ReturnType<typeof setTimeout> | null = null;

watch(qRaw, (v) => {
  if (qTimer) clearTimeout(qTimer);
  qTimer = setTimeout(() => {
    q.value = v.trim();
    qTimer = null;
  }, 300);
});

const centerItems = computed(() => expertCenterVisible(items.value, canManage.value));
const myCreatedCount = computed(() => myCreatedExperts(items.value, userStore.userId).length);
const categories = computed(() => expertCategories(centerItems.value));
const filtered = computed(() =>
  filterCenterExperts(centerItems.value, {
    q: q.value,
    category: cat.value,
    source: source.value,
    status: status.value
  })
);

const headHint = computed(() => {
  if (activeTab.value === 'teams') {
    return '把常用专家组成一个专家团：选 1 位主理人、最多配 4 位成员；开团后主理人拆任务、成员并行执行、主理人汇总';
  }
  return canManage.value ? '点卡片看详情，卡片页脚可直接召唤' : '点卡片看详情，卡片页脚可直接使用';
});

/** 数量行：读完之前不写「0 位」这种假数字——读取中写「正在加载专家…」（同示意图 hy-loading），失败时整行不出 */
const countText = computed(() => {
  if (errorText.value) return '';
  if (!loaded.value) return loading.value ? '正在加载专家…' : '';
  const list = centerItems.value;
  if (canManage.value) {
    const enabled = list.filter((e) => e.enabled === true && e.publishStatus !== 'disabled').length;
    return `${list.length} 位 · 已启用 ${enabled}`;
  }
  return `${list.length} 位 · 同租户共享`;
});

const covers = computed<CategoryCover[]>(() => {
  const groups = new Map<string, string[]>();
  for (const e of centerItems.value) {
    const c = (e.category || '').trim();
    if (!c) continue;
    if (!groups.has(c)) groups.set(c, []);
    groups.get(c)!.push(e.name);
  }
  return [...groups.entries()].map(([category, names]) => ({
    category,
    names: names.slice(0, 3),
    count: names.length
  }));
});

/** 点分类封面切换筛选：再点同一个取消（与分类下拉共用 cat） */
function toggleCategory(c: string) {
  cat.value = cat.value === c ? '' : c;
}

const filterEmptyText = computed(() => {
  const kw = q.value.trim();
  if (kw) {
    return `没有找到「${kw}」相关的专家`;
  }
  if (cat.value) {
    return `「${cat.value}」下还没有可用的专家`;
  }
  return '没有符合筛选条件的专家';
});

function clearFilters() {
  if (qTimer) {
    clearTimeout(qTimer);
    qTimer = null;
  }
  qRaw.value = '';
  q.value = '';
  cat.value = '';
  source.value = '';
  status.value = '';
}

/* ---------- 召唤 / 详情 ---------- */
function onSummon(e: ExpertVo) {
  setPendingExpert(toExpertPick(e));
  void router.push('/agent');
}

const detailId = ref<number | string | null>(null);
function openDetail(e: ExpertVo) {
  detailId.value = e.id;
}

/* ---------- 批量启停（管理员，专家中心） ---------- */
const bulkMenuOpen = ref(false);
const bulkMode = ref<BulkMode | null>(null);
const bulkSelected = ref<Array<number | string>>([]);
const bulkBusy = ref(false);
const bulkResult = ref<{ summary: string; failed: ExpertBatchFailedItem[] } | null>(null);

function enterBulk(mode: BulkMode) {
  bulkMenuOpen.value = false;
  bulkMode.value = mode;
  bulkSelected.value = [];
  bulkResult.value = null;
}

/** 「批量操作」按钮 + 下拉菜单的外壳：点在它外面的任何地方都收起菜单 */
const bulkMenuRef = ref<HTMLElement>();

function onDocMousedown(e: MouseEvent) {
  if (!bulkMenuOpen.value) return;
  const t = e.target as Node | null;
  // 点在菜单里不收：mousedown 先于 click，这时收了选项就点不到了
  if (t && bulkMenuRef.value?.contains(t)) return;
  bulkMenuOpen.value = false;
}

function onDocKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && bulkMenuOpen.value) bulkMenuOpen.value = false;
}

function exitBulk() {
  bulkMode.value = null;
  bulkSelected.value = [];
  bulkResult.value = null;
  bulkBusy.value = false;
}

function bulkEligible(e: ExpertVo): boolean {
  if (bulkMode.value === 'disable') {
    return e.enabled === true && e.publishStatus === 'shared';
  }
  if (bulkMode.value === 'enable') {
    return e.enabled === false || e.publishStatus === 'disabled';
  }
  return false;
}

function toggleBulkSelect(e: ExpertVo) {
  if (!bulkEligible(e)) return;
  const id = e.id;
  bulkSelected.value = bulkSelected.value.includes(id)
    ? bulkSelected.value.filter((x) => x !== id)
    : [...bulkSelected.value, id];
}

function selectAllEligible() {
  bulkSelected.value = filtered.value.filter((e) => bulkEligible(e)).map((e) => e.id);
}

async function runBulk() {
  const mode = bulkMode.value;
  if (!mode || bulkSelected.value.length === 0 || bulkBusy.value) return;
  const ids = [...bulkSelected.value];
  const enabled = mode === 'enable';
  const label = enabled ? '批量启用' : '批量停用';
  try {
    await ElMessageBox.confirm(`确定${label}已选的 ${ids.length} 个专家吗？`, label, {
      confirmButtonText: label,
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  bulkBusy.value = true;
  try {
    const res = await batchToggleExperts(ids, enabled);
    const ok = Array.isArray(res?.ok) ? res.ok.length : 0;
    const failed = Array.isArray(res?.failed) ? res.failed : [];
    bulkResult.value = { summary: `成功 ${ok} 个，失败 ${failed.length} 个`, failed };
    bulkSelected.value = [];
    await load();
  } catch (e: unknown) {
    bulkResult.value = { summary: expertErrorMessage(e, `${label}失败，请稍后重试`), failed: [] };
  } finally {
    bulkBusy.value = false;
  }
}

onMounted(() => {
  document.addEventListener('mousedown', onDocMousedown);
  document.addEventListener('keydown', onDocKeydown);
  if (!allowed.value) {
    void router.replace('/403');
    return;
  }
  void load();
});

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocMousedown);
  document.removeEventListener('keydown', onDocKeydown);
  if (qTimer) {
    clearTimeout(qTimer);
    qTimer = null;
  }
});
</script>

<style lang="scss" scoped>
/* 调色板沿用扩展市场 / 工作台子页口径：本地色槽全部指向全局令牌，不写字面色值。 */
.ex-page {
  --bd: var(--app-border);
  --bd-soft: var(--app-rule);
  --bg: var(--app-ground);
  --well: var(--app-raised);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --text-2: var(--app-muted);
  --mut: var(--app-faint);
  --faint: var(--el-text-color-placeholder);
  --fill: var(--app-raised);
  --hover: var(--app-raised);
  --acc: var(--app-text);
  --acc-txt: var(--app-surface);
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

.ex-main {
  flex: 1;
  width: 100%;
  max-width: 1280px;
  margin: 0 auto;
  padding: 20px 32px 48px;
  box-sizing: border-box;
  overflow-y: auto;

  /* 编辑专家时底部不留内边距：表单操作栏 sticky 贴住面板底边 */
  &.is-editing {
    padding-bottom: 0;
  }
}

.ex-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  flex-wrap: wrap;
}
.ex-head-txt {
  min-width: 0;
  flex: 1 1 320px;
}
.ex-head h1 {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  letter-spacing: -0.2px;
}
.ex-head p {
  margin: 6px 0 0;
  color: var(--mut);
  font-size: 13px;
}
.ex-role-tag {
  display: inline-flex;
  align-items: center;
  align-self: center;
  height: 22px;
  padding: 0 8px;
  border: 1px solid var(--bd);
  border-radius: 999px;
  background: var(--panel);
  color: var(--mut);
  font-size: 12px;
  white-space: nowrap;
}

.ex-search {
  flex: 0 1 320px;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--faint);
}
.ex-search:focus-within {
  border-color: var(--faint);
  color: var(--mut);
}
.ex-search-input {
  flex: 1;
  min-width: 0;
  /* 铺满外框高度（手机档 44px）：点外框内任意位置都落进输入框，不是只有中间 20px 那一条 */
  align-self: stretch;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font-size: 13px;
}
.ex-search-input::placeholder {
  color: var(--faint);
}

.ex-tabs {
  margin-top: 14px;
  display: flex;
  align-items: center;
  gap: 4px;
  border-bottom: 1px solid var(--bd-soft);
}
.ex-tab {
  height: 30px;
  padding: 0 10px;
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--mut);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;
}
.ex-tab.on {
  color: var(--text);
  font-weight: 600;
  border-bottom-color: var(--text);
}
.ex-tab-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  margin-left: 4px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--fill);
  color: var(--text-2);
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
}

.ex-toolbar {
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.ex-count {
  color: var(--text-2);
  font-size: 13px;
}
.ex-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  /* 自己贴到工具条右边：读取失败时没有数量行，只靠「两端对齐」它会跳到左边（2026-12-22 真机 1440 / 390） */
  margin-left: auto;
}

.ex-bulk-menu {
  position: relative;
}
.ex-bulk-pop {
  position: absolute;
  top: calc(100% + 4px);
  right: 0;
  z-index: 20;
  display: flex;
  flex-direction: column;
  min-width: 120px;
  padding: 4px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  box-shadow: var(--shadow-status-panel);
}
.ex-bulk-item {
  height: 30px;
  padding: 0 10px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--text);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--hover);
  }
}

.ex-bulkbar {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
}
.ex-bulk-count {
  color: var(--text-2);
  font-size: 13px;
}
.ex-bulk-result {
  flex-basis: 100%;
  margin: 0;
  color: var(--text);
  font-size: 13px;
}
.ex-bulk-fail {
  flex-basis: 100%;
  margin: 0;
  padding-left: 18px;
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.ex-filters {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.ex-filter {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--mut);
  font-size: 12px;
}
.ex-filter select {
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font-size: 13px;
  cursor: pointer;
}

.ex-btn {
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
}
.ex-btn:hover {
  background: var(--hover);
}
/* 主按钮（新建 / 批量执行）：深底白字，同模拟图的「＋ 新建专家」。
   必须写在 .ex-btn 之后——同优先级时后写的赢，放在前面会被通用按钮样式盖成白底描边（2026-12-22 真机） */
.ex-btn.ex-new,
.ex-btn.ex-bulk-run {
  border-color: var(--text);
  background: var(--text);
  color: var(--acc-txt);
  font-weight: 600;

  &:hover {
    background: var(--text);
    opacity: 0.9;
  }
}
.ex-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

/* 分类封面（2026-12-26 C7，恢复自 df8f7d1d）：原版 / 原版深 / 方案一显示；手机档隐藏（分类筛选仍在下拉里）。
   原版用原分类配色；方案一用降饱和柔和色（color-mix 混入卡面色，不写字面色值）。 */
.ex-covers {
  margin-top: 14px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
@media (min-width: 768px) {
  .ex-covers {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (min-width: 960px) {
  .ex-covers {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
}
@media (min-width: 1280px) {
  .ex-covers {
    grid-template-columns: repeat(6, minmax(0, 1fr));
  }
}
.ex-cover {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  min-height: 92px;
  padding: 10px 12px;
  border: 1px solid var(--bd-soft);
  border-radius: var(--dcs-radius-lg);
  background: var(--well);
  color: var(--text);
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    background-color 0.15s ease;

  &:nth-child(6n + 1) {
    background: var(--el-color-primary-light-9);
  }
  &:nth-child(6n + 2) {
    background: var(--color-ask-surface);
  }
  &:nth-child(6n + 3) {
    background: var(--el-color-success-light-9);
  }
  &:nth-child(6n + 4) {
    background: var(--el-color-warning-light-9);
  }
  &:nth-child(6n + 5) {
    background: var(--el-color-danger-light-9);
  }
  &:hover,
  &.on {
    border-color: var(--faint);
  }
  &.on {
    box-shadow: inset 0 0 0 1px var(--text);
  }
}
html[data-ws-theme='scheme-1'] .ex-cover {
  &:nth-child(6n + 1) {
    background: color-mix(in srgb, var(--el-color-primary-light-9) 45%, var(--app-surface));
  }
  &:nth-child(6n + 2) {
    background: color-mix(in srgb, var(--color-ask-surface) 45%, var(--app-surface));
  }
  &:nth-child(6n + 3) {
    background: color-mix(in srgb, var(--el-color-success-light-9) 45%, var(--app-surface));
  }
  &:nth-child(6n + 4) {
    background: color-mix(in srgb, var(--el-color-warning-light-9) 45%, var(--app-surface));
  }
  &:nth-child(6n + 5) {
    background: color-mix(in srgb, var(--el-color-danger-light-9) 45%, var(--app-surface));
  }
}
.ex-cover-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  justify-content: space-between;
  min-width: 0;

  b {
    font-size: 13px;
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.ex-cover-exps {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.ex-cover-exp {
  color: var(--text-2);
  font-size: 12px;
  line-height: 16px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ex-cover-more {
  color: var(--mut);
  font-size: 12px;
}
.ex-skeleton-cover {
  height: 92px;
  border: 1px solid var(--bd-soft);
  border-radius: var(--dcs-radius-lg);
  background: var(--well);
}

/* 卡片墙：方案一 / 方案二 ≥768 三列、否则两列；方案三改单列列表（见 .ex-grid.is-list） */
.ex-grid {
  margin-top: 14px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  align-items: stretch;
}
@media (min-width: 768px) {
  .ex-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
/* 原版 · 浅色 / 深色：恢复改版前（df8f7d1d）的断点——768–959 仍两列、≥960 三列、≥1280 五列 */
@media (min-width: 768px) and (max-width: 959px) {
  html[data-ws-theme='orig-light'] .ex-grid,
  html[data-ws-theme='orig-dark'] .ex-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (min-width: 960px) {
  html[data-ws-theme='orig-light'] .ex-grid,
  html[data-ws-theme='orig-dark'] .ex-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (min-width: 1280px) {
  html[data-ws-theme='orig-light'] .ex-grid,
  html[data-ws-theme='orig-dark'] .ex-grid {
    grid-template-columns: repeat(5, minmax(0, 1fr));
  }
}

/* 方案三 · 冷白极简：一行一位专家（单列容器 + 行间细线），卡片横排在 ExpertCard 里 */
.ex-grid.is-list {
  grid-template-columns: minmax(0, 1fr);
  gap: 0;
  border: 1px solid var(--bd);
  border-radius: var(--dcs-radius-lg);
  background: var(--panel);
  overflow: hidden;
}
/* 2026-12-26 第三轮审查 P2-3：列表容器 overflow: hidden 会裁掉卡片 outline 2px + offset 2px 外扩的 4px
   （左右两侧与首末行上下）；列表卡片改画内缩焦点框（outline-offset: -2px），四边都落在容器可见区域内 */
.ex-grid.is-list .ex-card:focus-visible {
  outline-offset: -2px;
}
.ex-grid.is-list .ex-skeleton-card {
  height: auto;
  border: 0;
  border-radius: unset;
  border-bottom: 1px solid var(--bd-soft);
}
.ex-grid.is-list .ex-skeleton-card:last-child {
  border-bottom: 0;
}

.ex-skeleton-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: 168px;
  padding: 14px;
  border: 1px solid var(--bd-soft);
  border-radius: var(--dcs-radius-lg);
  background: var(--panel);
}
.ex-sk-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.ex-sk-av {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: var(--dcs-radius-md);
  background: var(--well);
}
.ex-sk-lines {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.ex-sk-line {
  display: block;
  height: 10px;
  border-radius: 999px;
  background: var(--well);
}
.ex-sk-row {
  display: flex;
  gap: 6px;
}
.ex-sk-pill {
  width: 40px;
  height: 20px;
  border-radius: 999px;
  background: var(--well);
}
.ex-sk-line.w35 { width: 35%; }
.ex-sk-line.w40 { width: 40%; }
.ex-sk-line.w70 { width: 70%; }
.ex-sk-line.w80 { width: 80%; }
.ex-sk-line.w95 { width: 95%; }

.ex-state {
  margin-top: 20px;
  padding: 24px;
  border: 1px solid var(--bd);
  border-radius: var(--dcs-radius-lg);
  background: var(--panel);
  text-align: center;
}
.ex-state b {
  font-size: 14px;
}
.ex-state p {
  margin: 6px 0 12px;
  color: var(--mut);
  font-size: 13px;
}

.ex-blocked {
  min-height: 100%;
}

@media (max-width: 640px) {
  .ex-main {
    padding: 16px 14px 32px;

    &.is-editing {
      padding-bottom: 0;
    }
  }
  /* 手机档照模拟图收紧（2026-12-22 真机：原来首屏一张卡片都看不到）：
     标题 + 搜索 + 新建同一行；不出说明文字；三个筛选一行；卡片直接进首屏。
     页签 / 数量 / 批量入口保留——计划矩阵要求手机档也能进「我的专家 / 表单 / 审核 / 批量」 */
  .ex-head {
    flex-direction: row;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
  }
  /* 桌面的 flex: 1 1 320px 是横向占位；页头改成纵向排列后它会变成 320px 高的空白，这里必须清掉 */
  .ex-head-txt {
    flex: none;
  }
  .ex-head p {
    display: none;
  }
  .ex-role-tag {
    align-self: center;
  }
  .ex-search {
    flex: 1 1 120px;
    width: auto;
    height: 44px;
  }
  .ex-new {
    flex: none;
    width: auto;
  }
  .ex-tabs {
    margin-top: 10px;
    gap: 0;
    overflow-x: auto;
  }
  .ex-toolbar {
    margin-top: 10px;
  }
  /* 原版规则：手机档隐藏分类封面（分类筛选仍走下拉），卡片直接进首屏；方案三列表卡片在 ExpertCard 内改纵向堆叠 */
  .ex-covers {
    display: none;
  }
  .ex-filters {
    flex-wrap: nowrap;
    gap: 6px;
  }
  .ex-filter {
    flex: 0 1 auto;
    min-width: 0;
    height: 44px;
    padding: 0 8px;
  }
  .ex-filter-lab {
    display: none;
  }
  .ex-filter select {
    min-width: 0;
  }
  .ex-tab {
    flex: none;
    padding: 0 8px;
    white-space: nowrap;
    min-height: 44px;
  }
  .ex-btn,
  .ex-bulk-item {
    min-height: 44px;
  }
}
</style>
