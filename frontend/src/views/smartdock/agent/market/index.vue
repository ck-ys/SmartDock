<template>
  <div v-if="allowed" class="mkt-ws">
    <main class="mkt-main">
      <div class="mkt-head">
        <div class="mkt-head-txt">
          <h1>扩展市场</h1>
          <p>这里只有声明式资产（技能包、连接器）：装上就能用，不提供可执行或 UI 代码插件运行时；业务模块在企业后台「平台运营 → 业务模块」里开关，不在这里安装。</p>
        </div>
        <div class="mkt-head-actions">
          <!-- 来源管理只给超管：加源 / 删源动的是平台级配置（B6 §4，接口本身就是超管权限） -->
          <button v-if="isSuperAdmin" class="mkt-btn" type="button" @click="sourcesVisible = true">
            <IconSpan name="settings" :size="13" /> 来源管理
          </button>
          <button class="mkt-btn" type="button" :disabled="checking" @click="onCheckUpdates">
            <IconSpan name="refresh" :size="13" :class="{ 'mkt-spin': checking }" /> {{ checking ? '检查中…' : '检查更新' }}
          </button>
        </div>
      </div>

      <!-- 筛选段：文字徽章式分段（官方精选按源、已安装按安装态，全部不筛） -->
      <div class="mkt-tabs" role="tablist" aria-label="扩展筛选">
        <button
          v-for="t in TABS"
          :key="t.key"
          class="mkt-tab"
          :class="{ on: tab === t.key }"
          type="button"
          role="tab"
          :aria-selected="tab === t.key"
          @click="tab = t.key"
        >
          {{ t.label }}
        </button>
      </div>

      <!-- 更新条：有更新才出现；全量目录算，不随筛选变 -->
      <div v-if="updateBar.count > 0" class="mkt-update">
        <IconSpan name="download" :size="14" />
        <span class="mkt-update-txt">{{ updateBar.text }}</span>
        <button class="mkt-btn dark" type="button" :disabled="updatingAll" @click="onUpdateAll">
          {{ updatingAll ? '更新中…' : '全部更新' }}
        </button>
      </div>

      <!-- 搜索 + 分类：搜索 300ms 防抖后重新拉目录，分类直接拉 -->
      <div class="mkt-search-row">
        <div class="mkt-search">
          <IconSpan name="search" :size="14" />
          <input v-model="q" class="mkt-search-input" type="search" placeholder="搜技能、连接器" aria-label="搜索扩展" />
        </div>
        <label class="mkt-kind">
          分类
          <select v-model="kind" aria-label="按类型筛选">
            <option value="">全部</option>
            <option value="SKILL_PACK">技能包</option>
            <option value="CONNECTOR">连接器</option>
          </select>
        </label>
      </div>

      <!-- 三态：骨架（6 张灰卡）/ 失败 / 空 -->
      <div v-if="loading && !loaded" class="mkt-grid" aria-label="正在读取扩展市场">
        <div v-for="i in 6" :key="i" class="mkt-skeleton" />
      </div>

      <div v-else-if="error" class="mkt-state">
        <b>扩展市场没读出来</b>
        <p>刷新页面再试；还是空的话找管理员看服务日志。</p>
        <button class="mkt-btn" type="button" @click="load">重试</button>
      </div>

      <!-- 市场为空绝不渲染任何业务模块卡片：这里只可能列出市场表里的扩展 -->
      <div v-else-if="filtered.length === 0" class="mkt-state">
        <b>没有匹配的扩展</b>
        <p>{{ emptyHint(q) }}</p>
        <button class="mkt-btn" type="button" @click="clearFilters">重置筛选</button>
      </div>

      <template v-else>
        <div class="mkt-grid">
          <div
            v-for="it in filtered"
            :key="it.extKey"
            class="mkt-card"
            tabindex="0"
            role="button"
            :aria-label="`查看「${it.name}」详情`"
            @click="openDetail(it)"
            @keydown.enter="openDetail(it)"
          >
            <div class="mkt-card-head">
              <span class="mkt-ico"><IconSpan :name="kindIcon(it.kind)" :size="15" /></span>
              <b class="mkt-card-name">{{ it.name }}</b>
              <span class="mkt-ver">v{{ it.installed ? it.installedVersion || it.version : it.version }}</span>
            </div>
            <p class="mkt-card-sum">{{ it.summary }}</p>
            <div class="mkt-tags">
              <span class="mkt-tag kind">{{ kindLabel(it.kind) }}</span>
              <!-- 目录数据里连接器 / 主题的第一个 tag 就是类型词（official-catalog.json），
                   类型徽章旁边再渲染一遍就成「连接器 连接器 …」，展示层过滤掉与类型同名的 tag -->
              <span v-for="tg in cardTags(it)" :key="tg" class="mkt-tag">{{ tg }}</span>
            </div>
            <p v-if="actionOf(it).note" class="mkt-note">{{ actionOf(it).note }}</p>
            <div class="mkt-foot">
              <span class="mkt-src" :title="it.sourceName">{{ it.sourceName }}</span>
              <span v-if="actionOf(it).badge" class="mkt-badge" :class="badgeTone(actionOf(it).badge)">{{ actionOf(it).badge }}</span>
              <span class="mkt-foot-acts" @click.stop>
                <button
                  v-if="actionOf(it).primary"
                  class="mkt-btn small"
                  :class="{ dark: !actionOf(it).primary!.disabled }"
                  type="button"
                  :disabled="actionOf(it).primary!.disabled || busyKey === it.extKey"
                  @click="runAction(actionOf(it).primary!.action, it)"
                >
                  {{ busyKey === it.extKey ? '处理中…' : actionOf(it).primary!.label }}
                </button>
                <button
                  v-for="s in actionOf(it).secondary"
                  :key="s.action"
                  class="mkt-btn small"
                  type="button"
                  :disabled="s.disabled || busyKey === it.extKey"
                  @click="runAction(s.action, it)"
                >
                  {{ s.label }}
                </button>
              </span>
            </div>
            <p v-if="actionOf(it).primary?.reason" class="mkt-reason">{{ actionOf(it).primary!.reason }}</p>
          </div>
        </div>
      </template>

      <p class="mkt-pagefoot">当前版本 {{ appVersion || '—' }}</p>
    </main>

    <!-- 详情抽屉 / 来源面板：动作与刷新都回主页面管，组件只展示与上报 -->
    <MarketDetailDrawer
      v-model="drawerVisible"
      :item="drawerItem"
      :app-version="appVersion"
      :busy="busyKey !== '' && busyKey === drawerKey"
      @run="(a) => onDrawerAction(a)"
    />
    <SourcePanel v-model="sourcesVisible" @changed="load" />
  </div>
  <div v-else class="mkt-blocked" aria-hidden="true" />
</template>

<script setup lang="ts">
/**
 * 扩展市场目录页（平台转向 STEP 3 · 工单 F3 §3）：浏览 / 安装 / 启停 / 更新 / 卸载 / 来源管理。
 * 渲染在工作台主区槽内（与 modules 同宿主）。动作前一律确认（confirmText），成功刷新目录；
 * 失败的 toast 由 request 拦截器按服务端 msg 原样弹，这里不再重复弹一次。
 * 纯逻辑都在 marketActions.ts，本页只负责把它们摆出来。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { useDebounceFn } from '@vueuse/core';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useUserStore } from '@/store/modules/user';
import {
  checkMarketUpdates,
  getMarketCatalog,
  getMarketDetail,
  installExtension,
  toggleExtension,
  uninstallExtension,
  updateExtension,
  type MarketCheckResult,
  type MarketDetail,
  type MarketItem,
  type MarketKind
} from '@/api/smartdock/market';
import { buildUpdateBar, cardAction, confirmText, emptyHint, filterTab, kindIcon, kindLabel, marketVisibleItems, type MarketAction, type MarketTab } from './marketActions';
import MarketDetailDrawer from './MarketDetailDrawer.vue';
import SourcePanel from './SourcePanel.vue';

const router = useRouter();
const userStore = useUserStore();

const allowed = computed(() => {
  const perms: string[] = userStore.permissions || [];
  return perms.includes('*:*:*') || perms.includes('agentws:workspace:use');
});
const isSuperAdmin = computed(() => (userStore.permissions || []).includes('*:*:*'));

const TABS: { key: MarketTab; label: string }[] = [
  { key: 'official', label: '官方精选' },
  { key: 'all', label: '全部扩展' },
  { key: 'installed', label: '已安装' }
];

/* ---------- 目录加载 ---------- */
const loading = ref(false);
const loaded = ref(false);
const error = ref(false);
const items = ref<MarketItem[]>([]);
const appVersion = ref('');
const q = ref('');
const kind = ref<MarketKind | ''>('');
const tab = ref<MarketTab>('all');

async function load() {
  loading.value = true;
  error.value = false;
  try {
    const res = await getMarketCatalog(q.value || undefined, kind.value || undefined);
    const data = (res as unknown as { data?: { appVersion?: string; items?: MarketItem[] } })?.data;
    items.value = data?.items ?? [];
    appVersion.value = data?.appVersion ?? '';
    loaded.value = true;
  } catch {
    // 错误 toast 由 request 拦截器统一弹；这里把页面切到失败态
    error.value = true;
  } finally {
    loading.value = false;
  }
}

const debouncedLoad = useDebounceFn(() => void load(), 300);
watch(q, () => debouncedLoad());
watch(kind, () => void load());

const filtered = computed(() => filterTab(marketVisibleItems(items.value), tab.value));
const updateBar = computed(() => buildUpdateBar(items.value));
const updateItems = computed(() => marketVisibleItems(items.value).filter((i) => i.installed && i.updateAvailable && !i.sourceMissing));

function clearFilters() {
  q.value = '';
  kind.value = '';
  tab.value = 'all';
}

/* ---------- 卡片动作 ---------- */
const busyKey = ref<string>('');

function actionOf(item: MarketItem) {
  return cardAction(item);
}

/** 卡片标签行：类型已单独有徽章，tags 里与类型同名的词不再重复一遍（纯展示过滤，不动数据） */
function cardTags(item: MarketItem): string[] {
  const kind = kindLabel(item.kind);
  return item.tags.filter((t) => t !== kind);
}

/** 状态徽标的色调：启用绿、可更新 / 不兼容 / 来源已删警示、停用中性灰 */
function badgeTone(badge?: string): string {
  if (badge === '已启用') return 'on';
  if (!badge || badge === '已停用') return '';
  return 'warn';
}

/** 技能包装 / 卸的确认文案要写「加 N 个技能」——目录条目上没有这个数，先拉一次详情补上 */
async function skillCountOf(item: MarketItem): Promise<number | undefined> {
  if (item.kind !== 'SKILL_PACK') return undefined;
  try {
    const res = await getMarketDetail(item.extKey);
    const detail = (res as unknown as { data?: MarketDetail })?.data;
    const skills = detail?.payloadSummary?.skills;
    return skills?.length;
  } catch {
    return undefined; // 详情没读到就写「若干个技能」，不编数字
  }
}

function successText(action: MarketAction, item: MarketItem): string {
  const verb = action === 'install' ? '已安装' : action === 'update' ? '已更新' : action === 'toggle-on' ? '已启用' : action === 'toggle-off' ? '已停用' : '已卸载';
  return `${verb}「${item.name}」`;
}

async function runAction(action: MarketAction, item: MarketItem) {
  if (busyKey.value) return; // 防重复点：同一时刻只放一个动作进来
  busyKey.value = item.extKey;
  try {
    const count = await skillCountOf(item);
    const c = confirmText(action, item, count);
    try {
      await ElMessageBox.confirm(c.title, '扩展市场', {
        confirmButtonText: c.danger ? '卸载' : '确定',
        cancelButtonText: '取消',
        confirmButtonClass: c.danger ? 'el-button--danger' : undefined,
        type: c.danger ? 'warning' : 'info'
      });
    } catch {
      return; // 用户点了取消 / 关闭，什么都不做
    }
    if (action === 'install') await installExtension(item.extKey);
    else if (action === 'update') await updateExtension(item.extKey);
    else if (action === 'toggle-on') await toggleExtension(item.extKey, true);
    else if (action === 'toggle-off') await toggleExtension(item.extKey, false);
    else await uninstallExtension(item.extKey);
    ElMessage.success(successText(action, item));
    await load(); // 刷新目录：卡片徽标、更新条、抽屉脚下的按钮都跟着变
  } catch {
    // 动作失败：错误 toast 由 request 拦截器按服务端 msg 原样弹，这里只把卡片从 loading 放出来
  } finally {
    busyKey.value = '';
  }
}

function onDrawerAction(action: MarketAction) {
  const target = drawerItem.value;
  if (target) void runAction(action, target);
}

/* ---------- 检查更新 / 全部更新 ---------- */
const checking = ref(false);
const updatingAll = ref(false);

async function onCheckUpdates() {
  checking.value = true;
  try {
    const res = await checkMarketUpdates();
    const n = Number((res as unknown as { data?: MarketCheckResult })?.data?.updates) || 0;
    if (n === 0) {
      ElMessage.success('已是最新');
    } else {
      ElMessage.success(`发现 ${n} 个扩展有更新`);
      await load(); // 让更新条出现
    }
  } catch {
    // 错误 toast 由 request 拦截器统一弹
  } finally {
    checking.value = false;
  }
}

async function onUpdateAll() {
  if (updatingAll.value || updateItems.value.length === 0) return;
  updatingAll.value = true;
  let ok = 0;
  let fail = 0;
  for (const it of updateItems.value) {
    busyKey.value = it.extKey;
    try {
      await updateExtension(it.extKey);
      ok += 1;
    } catch {
      fail += 1; // 单个失败不中断其余的；错误 toast 由拦截器弹
    } finally {
      busyKey.value = '';
    }
  }
  updatingAll.value = false;
  await load();
  if (fail === 0) ElMessage.success(`已更新 ${ok} 个扩展`);
  else ElMessage.warning(`已更新 ${ok} 个，${fail} 个没成功；可以再点一次「全部更新」重试`);
}

/* ---------- 详情抽屉 / 来源管理 ---------- */
const drawerVisible = ref(false);
const drawerKey = ref<string>('');
const drawerItem = computed(() => items.value.find((i) => i.extKey === drawerKey.value) ?? null);
const sourcesVisible = ref(false);

function openDetail(item: MarketItem) {
  drawerKey.value = item.extKey;
  drawerVisible.value = true;
}

/* ---------- 加载 ---------- */
onMounted(() => {
  if (!allowed.value) {
    router.replace('/403');
    return;
  }
  void load();
});
</script>

<style lang="scss" scoped>
/* 调色板沿用 modules/index.vue 一家（ZCode × 明暗），本地色槽全部指向全局令牌。
   文字三档与动作色的口径同 modules/index.vue（见那边的注释）。 */
.mkt-ws {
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
  --ok-bg: var(--el-color-success-light-9);
  --ok-tx: var(--el-color-success);
  --warn-bg: var(--el-color-warning-light-9);
  --warn-tx: var(--el-color-warning);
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

.mkt-main {
  flex: 1;
  width: 100%;
  max-width: 1120px;
  margin: 0 auto;
  padding: 20px 32px 48px;
  box-sizing: border-box;
  overflow-y: auto;
}

.mkt-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
.mkt-head h1 {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  letter-spacing: -0.2px;
}
.mkt-head p {
  margin: 6px 0 0;
  color: var(--mut);
  font-size: 13px;
}
.mkt-head-txt {
  min-width: 0;
}
.mkt-head-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.mkt-btn {
  height: 32px;
  padding: 0 12px;
  flex-shrink: 0;
  white-space: nowrap;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
}
.mkt-btn:hover {
  background: var(--hover);
}
.mkt-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.mkt-btn.dark {
  border-color: var(--acc);
  background: var(--acc);
  color: var(--acc-txt);
}
.mkt-btn.dark:hover {
  opacity: 0.9;
  background: var(--acc);
}
.mkt-btn.small {
  height: 26px;
  padding: 0 10px;
  font-size: 12px;
}

.mkt-spin {
  animation: mkt-spin 0.9s linear infinite;
}
@keyframes mkt-spin {
  to {
    transform: rotate(360deg);
  }
}

.mkt-tabs {
  margin-top: 16px;
  display: inline-flex;
  gap: 4px;
  padding: 3px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  max-width: 100%;
  flex-wrap: wrap;
}
.mkt-tab {
  height: 26px;
  padding: 0 12px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--mut);
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;
}
.mkt-tab:hover {
  color: var(--text);
  background: var(--hover);
}
.mkt-tab.on {
  background: var(--app-active);
  color: var(--text);
  font-weight: 600;
}

.mkt-update {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 12px;
  padding: 10px 14px;
  border: 1px solid color-mix(in srgb, var(--el-color-warning) 35%, transparent);
  border-radius: 8px;
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
  font-size: 12px;
}
.mkt-update-txt {
  min-width: 0;
  flex: 1 1 200px;
}
.mkt-update .mkt-btn {
  height: 26px;
  font-size: 12px;
}

.mkt-search-row {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.mkt-search {
  flex: 1 1 240px;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--faint);
}
.mkt-search:focus-within {
  border-color: var(--faint);
  color: var(--mut);
}
.mkt-search-input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font-size: 13px;
}
.mkt-search-input::placeholder {
  color: var(--faint);
}
.mkt-kind {
  flex: none;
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
.mkt-kind select {
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font-size: 13px;
  cursor: pointer;
}

.mkt-grid {
  margin-top: 14px;
  display: grid;
  grid-template-columns: 1fr;
  gap: 10px;
}
@media (min-width: 900px) {
  .mkt-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (min-width: 1280px) {
  .mkt-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

.mkt-skeleton {
  height: 150px;
  border: 1px solid var(--bd-soft);
  border-radius: 8px;
  background: var(--well);
}

.mkt-state {
  margin-top: 20px;
  padding: 24px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  text-align: center;
}
.mkt-state b {
  font-size: 14px;
}
.mkt-state p {
  margin: 6px 0 12px;
  color: var(--mut);
  font-size: 13px;
}

.mkt-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  cursor: pointer;
}
.mkt-card:hover {
  border-color: var(--faint);
}
.mkt-card:focus-visible {
  outline: 2px solid var(--acc);
  outline-offset: 2px;
}
.mkt-card-head {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.mkt-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: var(--fill);
  color: var(--text-2);
}
.mkt-card-name {
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mkt-ver {
  margin-left: auto;
  flex: none;
  color: var(--faint);
  font-size: 12px;
}
.mkt-card-sum {
  margin: 0;
  color: var(--mut);
  font-size: 12px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.mkt-tags {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  min-width: 0;
}
.mkt-tag {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--fill);
  color: var(--mut);
  font-size: 12px;
  white-space: nowrap;
}
.mkt-tag.kind {
  color: var(--text-2);
  font-weight: 600;
}
.mkt-note {
  margin: 0;
  color: var(--warn-tx);
  font-size: 12px;
}
.mkt-foot {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--bd-soft);
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.mkt-src {
  min-width: 0;
  flex: 1 1 auto;
  color: var(--faint);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mkt-badge {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--fill);
  color: var(--mut);
  font-size: 12px;
}
.mkt-badge.on {
  background: var(--ok-bg);
  color: var(--ok-tx);
}
.mkt-badge.warn {
  background: var(--warn-bg);
  color: var(--warn-tx);
}
.mkt-foot-acts {
  margin-left: auto;
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.mkt-foot-acts .mkt-btn.dark {
  border-color: var(--acc);
}
.mkt-reason {
  margin: 0;
  color: var(--mut);
  font-size: 12px;
}

.mkt-pagefoot {
  margin: 18px 0 0;
  color: var(--faint);
  font-size: 12px;
}

.mkt-blocked {
  min-height: 100%;
}

@media (max-width: 768px) {
  .mkt-main {
    padding: 16px 14px 32px;
  }
  .mkt-head {
    flex-direction: column;
    align-items: stretch;
  }
  .mkt-head-actions {
    margin-left: 0;
  }
  .mkt-foot-acts {
    margin-left: 0;
  }
}
</style>
