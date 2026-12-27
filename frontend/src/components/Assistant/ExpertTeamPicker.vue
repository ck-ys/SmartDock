<template>
  <span v-if="!locked" ref="wrapRef" class="etp-wrap">
    <button
      ref="btnRef"
      type="button"
      class="btool etp-btn"
      aria-haspopup="dialog"
      :aria-expanded="open"
      aria-label="选择专家或专家团"
      :title="activeTitle"
      @click="toggle"
    >
      <IconSpan class="etp-lead-ico" name="sparkles" :size="14" />
      <span class="etp-lab">{{ triggerLabel }}</span>
      <IconSpan class="etp-chev" name="chevron-down" :size="12" />
    </button>

    <div
      v-if="open"
      ref="popRef"
      class="etp-pop"
      :class="{ below }"
      :style="popStyle"
      role="dialog"
      aria-label="选择专家或专家团"
      @keydown="onPopKey"
    >
      <div class="etp-hd">
        <div class="etp-tabs" role="tablist" aria-label="选择专家或专家团">
          <button
            type="button"
            class="etp-tab"
            :class="{ on: tab === 'expert' }"
            role="tab"
            :aria-selected="tab === 'expert'"
            @click="switchTab('expert')"
          >
            专家
          </button>
          <button
            type="button"
            class="etp-tab"
            :class="{ on: tab === 'team' }"
            role="tab"
            :aria-selected="tab === 'team'"
            @click="switchTab('team')"
          >
            专家团 <span class="etp-tab-n">{{ teamCount }}</span>
          </button>
        </div>
        <button v-if="canManage" type="button" class="etp-manage" @click="goManage">管理</button>
      </div>

      <div class="etp-search">
        <IconSpan name="search" :size="13" />
        <input
          ref="searchRef"
          v-model="query"
          class="etp-search-input"
          type="search"
          :placeholder="tab === 'expert' ? '搜索专家' : '搜索专家团'"
          :aria-label="tab === 'expert' ? '搜索专家' : '搜索专家团'"
          autocomplete="off"
        />
      </div>

      <p v-if="pickError" class="etp-error" role="alert">{{ pickError }}</p>

      <div class="etp-list" role="listbox" :aria-label="tab === 'expert' ? '专家列表' : '专家团列表'">
        <template v-if="tab === 'expert'">
          <div v-if="exLoading && !exLoaded" class="etp-state">正在加载专家…</div>
          <button v-else-if="exError" type="button" class="etp-state etp-retry" @click="loadExperts">
            专家列表加载失败，点此重试
          </button>
          <div v-else-if="exGroups.length === 0" class="etp-state etp-empty">
            {{ query.trim() ? '没有匹配的专家' : '还没有可用的专家' }}
          </div>
          <template v-else>
            <div v-for="g in exGroups" :key="g.key" class="etp-grp">
              <div v-if="g.label" class="etp-grp-name">{{ g.label }}</div>
              <button
                v-for="r in g.rows"
                :key="r.key"
                type="button"
                class="etp-row"
                :class="{ on: r.selected, off: r.disabledAdmin, active: r.index === activeIdx }"
                role="option"
                :aria-selected="r.selected"
                :data-key="r.key"
                @mouseenter="activeIdx = r.index"
                @focus="activeIdx = r.index"
                @click="onPickExpertRow(r)"
              >
                <ExpertAvatar
                  v-if="r.expert"
                  class="etp-av"
                  :name="r.expert.name"
                  :color="r.expert.color"
                  :icon="r.expert.icon"
                  :size="20"
                  round
                />
                <span v-else class="etp-av etp-av-general" aria-hidden="true">
                  <IconSpan name="sparkles" :size="12" />
                </span>
                <span class="etp-main">
                  <span class="etp-name" :title="r.title">{{ r.title }}</span>
                  <span class="etp-desc" :title="r.desc">{{ r.desc }}</span>
                </span>
                <span v-if="r.disabledAdmin" class="etp-enable">启用并选择</span>
                <IconSpan v-else-if="r.selected" class="etp-check" name="check" :size="14" />
              </button>
            </div>
          </template>
        </template>

        <template v-else>
          <div v-if="teamLoading && !teamLoaded" class="etp-state">正在加载专家团…</div>
          <button v-else-if="teamError" type="button" class="etp-state etp-retry" @click="loadTeams">
            专家团加载失败，点此重试
          </button>
          <div v-else-if="teamRows.length === 0" class="etp-state etp-empty">
            {{ query.trim() ? '没有匹配的专家团' : '还没有可用的专家团，请联系管理员在专家页创建' }}
          </div>
          <template v-else>
            <div v-for="g in teamGroups" :key="g.key" class="etp-grp">
              <div v-if="g.label" class="etp-grp-name">{{ g.label }}</div>
              <button
                v-for="r in g.rows"
                :key="r.key"
                type="button"
                class="etp-row"
                :class="{ on: r.selected, off: !r.selectable, active: r.index === activeIdx }"
                role="option"
                :aria-selected="r.selected"
                :aria-disabled="!r.selectable ? 'true' : undefined"
                :disabled="!r.selectable"
                :data-key="r.key"
                @mouseenter="activeIdx = r.index"
                @focus="activeIdx = r.index"
                @click="onPickTeamRow(r)"
              >
                <span class="etp-main">
                  <span class="etp-name" :title="r.title">{{ r.title }}</span>
                  <span class="etp-desc" :title="r.desc">{{ r.desc }}</span>
                  <span v-if="!r.selectable && r.reason" class="etp-reason" :title="r.reason">{{ r.reason }}</span>
                </span>
                <IconSpan v-if="r.selected" class="etp-check" name="check" :size="14" />
              </button>
            </div>
          </template>
        </template>
      </div>
    </div>
  </span>
</template>

<script setup lang="ts">
/**
 * 智能体工作台统一「专家 / 专家团」选择器
 * （拍板页 20261224-expert-entry-picker-board v2.1：Q1-1 + Q2-1 + Q3-1 + Q4-1 全部按推荐）。
 *
 * - 工具栏一颗 28px 透明幽灵钮：未选「专家」，已选直接写角色名（无「专家团：」前缀）；
 * - 弹层宽 300px 纯文字双行（名字 13px + 说明 12px + 右侧勾），无头像底座、无「已选」文字徽标；
 * - 「管理」入口按权限显示（超管或 smartdock:assistant:subagent:edit），专家/团两页签规则一致；
 * - 会话锁定（非草稿态 draftMode=false，或 expertInConversation / teamInConversation 已为 true）后整颗按钮不渲染；
 *   锁定后的角色名由会话标题栏只读展示（团走既有 teamHeader，专家走 main-hd-expert）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from './ExpertAvatar.vue';
import { useUserStore } from '@/store/modules/user';
import {
  expertErrorMessage,
  listExperts,
  toggleExpert,
  unwrapExperts,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';
import {
  filterTeams,
  groupTeams,
  listExpertTeams,
  unwrapTeamList,
  type ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import {
  expertInConversation,
  runNewTask,
  selectExpert,
  selectedExpert,
  selectTeam,
  selectedTeam,
  setExpertInConversation,
  teamInConversation,
  toExpertPick,
  toTeamPick
} from '@/views/smartdock/agent/bridge';
import { fitPopupVertical } from './popupGeometry';
import { cacheTeams, teamIsSelectable, teamRowMeta, teamUnavailableReason } from './teamView';

const props = withDefaults(
  defineProps<{
    /** 是否新任务草稿态（false = 已进入会话，直接收起按钮） */
    draftMode?: boolean;
  }>(),
  { draftMode: true }
);

const POP_WIDTH = 300;
const POP_MAX_HEIGHT = 360;
const POP_MIN_ROOM = 160;

const router = useRouter();
const userStore = useUserStore();

const canManage = computed(() => {
  const perms: string[] = userStore.permissions || [];
  return perms.includes('*:*:*') || perms.includes('smartdock:assistant:subagent:edit');
});

const locked = computed(
  () =>
    props.draftMode === false ||
    expertInConversation.value ||
    teamInConversation.value
);

const triggerLabel = computed(() => {
  if (selectedTeam.value) return selectedTeam.value.name;
  if (selectedExpert.value) return selectedExpert.value.name;
  return '专家';
});
const activeTitle = computed(() => (triggerLabel.value === '专家' ? '选择专家或专家团' : `当前：${triggerLabel.value}`));

const wrapRef = ref<HTMLElement>();
const btnRef = ref<HTMLButtonElement>();
const popRef = ref<HTMLElement>();
const searchRef = ref<HTMLInputElement>();

const open = ref(false);
const tab = ref<'expert' | 'team'>('expert');
const query = ref('');
const activeIdx = ref(0);
const below = ref(false);
const popShiftX = ref(0);
const popMaxH = ref(0);
let lastListHeight = 0;
const pickError = ref('');

/* ===== 专家数据源 ===== */
const exLoading = ref(false);
const exLoaded = ref(false);
const exError = ref('');
const experts = ref<ExpertVo[]>([]);

interface UnifiedRow {
  key: string;
  title: string;
  desc: string;
  reason: string;
  selected: boolean;
  selectable: boolean;
  disabledAdmin: boolean;
  index: number;
  expert?: ExpertVo;
  team?: ExpertTeamVo;
}
interface UnifiedGroup {
  key: string;
  label: string;
  rows: UnifiedRow[];
}

const visibleExperts = computed(() =>
  (experts.value || []).filter((e) => e.publishStatus === 'shared' || (canManage.value && e.publishStatus === 'disabled'))
);

function expertDesc(e: ExpertVo): string {
  return (e.description || '').trim() || (e.category || '').trim() || '未分类';
}

const exGroups = computed<UnifiedGroup[]>(() => {
  const kw = query.value.trim().toLowerCase();
  const map = new Map<string, UnifiedRow[]>();
  // 清除专家入口：作为首项放在列表最上方，不带多余分组标题
  if (!kw || '通用助手 不指定专家 默认'.includes(kw)) {
    map.set('__general__', [
      {
        key: '__general__',
        title: '通用助手',
        desc: '不指定专家，日常问答直接聊',
        reason: '',
        selected: !selectedExpert.value,
        selectable: true,
        disabledAdmin: false,
        index: 0
      }
    ]);
  }
  for (const e of visibleExperts.value) {
    if (kw) {
      const hay = [e.name || '', e.category || '', ...(Array.isArray(e.tags) ? e.tags : [])].join(' ').toLowerCase();
      if (!hay.includes(kw)) continue;
    }
    const label = (e.category || '').trim() || '未分类';
    if (!map.has(label)) map.set(label, []);
    map.get(label)!.push({
      key: 'ex-' + String(e.id),
      title: e.name,
      desc: expertDesc(e),
      reason: '',
      selected: String(selectedExpert.value?.id) === String(e.id),
      selectable: true,
      disabledAdmin: e.publishStatus === 'disabled',
      index: 0,
      expert: e
    });
  }
  const out = [...map.entries()].map(([label, rows]) => ({
    key: label,
    label: label === '__general__' ? '' : label,
    rows
  }));
  let idx = 0;
  for (const g of out) for (const r of g.rows) r.index = idx++;
  return out;
});

const exFlatRows = computed(() => exGroups.value.flatMap((g) => g.rows));

/* ===== 专家团数据源 ===== */
const teamLoading = ref(false);
const teamLoaded = ref(false);
const teamError = ref('');
const teams = ref<ExpertTeamVo[]>([]);
const total = ref(0);

const teamCount = computed(() => Math.max(total.value, teams.value.length));
const filteredTeams = computed(() => filterTeams(teams.value, query.value));

const teamGroups = computed<UnifiedGroup[]>(() => {
  const grouped = groupTeams(filteredTeams.value);
  const toRow = (t: ExpertTeamVo, index: number): UnifiedRow => ({
    key: 'tm-' + String(t.id),
    title: t.name,
    desc: teamRowMeta(t),
    reason: teamIsSelectable(t) ? '' : teamUnavailableReason(t),
    selected: String(selectedTeam.value?.id) === String(t.id),
    selectable: teamIsSelectable(t),
    disabledAdmin: false,
    index,
    team: t
  });
  const common = grouped.common.map((t, i) => toRow(t, i));
  const other = grouped.other.map((t, i) => toRow(t, common.length + i));
  const out: UnifiedGroup[] = [];
  if (common.length) out.push({ key: 'tm-common', label: '常用', rows: common });
  if (other.length) out.push({ key: 'tm-other', label: '其他团队', rows: other });
  return out;
});

const teamRows = computed(() => teamGroups.value.flatMap((g) => g.rows));
const activeRows = computed<UnifiedRow[]>(() => (tab.value === 'expert' ? exFlatRows.value : teamRows.value));

watch(query, () => {
  activeIdx.value = 0;
  scrollActiveIntoView();
});
watch(
  () => activeRows.value.length,
  (n) => {
    if (activeIdx.value >= n) activeIdx.value = 0;
    if (open.value) nextTick(syncPosition);
  }
);
// 锁定一旦成立立即收起已打开的弹层（例如刚发出第一句后立刻进入会话）
watch(locked, (v) => {
  if (v) close(false);
});

async function loadExperts(): Promise<void> {
  exLoading.value = true;
  exError.value = '';
  try {
    const res = await listExperts();
    experts.value = unwrapExperts(res);
    exLoaded.value = true;
    await nextTick();
    const idx = selectedExpert.value ? exFlatRows.value.findIndex((r) => r.expert && String(r.expert.id) === String(selectedExpert.value?.id)) : -1;
    activeIdx.value = idx >= 0 ? idx : 0;
    scrollActiveIntoView();
  } catch {
    experts.value = [];
    exLoaded.value = false;
    exError.value = '专家列表加载失败';
  } finally {
    exLoading.value = false;
  }
  nextTick(syncPosition);
}

async function loadTeams(): Promise<void> {
  teamLoading.value = true;
  teamError.value = '';
  try {
    const res = await listExpertTeams();
    const data = unwrapTeamList(res);
    teams.value = data.items;
    total.value = data.total;
    cacheTeams(data.items);
    teamLoaded.value = true;
    await nextTick();
    const idx = selectedTeam.value
      ? teamRows.value.findIndex((r) => String(r.team?.id) === String(selectedTeam.value?.id))
      : teamRows.value.findIndex((r) => r.selectable);
    activeIdx.value = idx >= 0 ? idx : 0;
    scrollActiveIntoView();
  } catch {
    teams.value = [];
    teamLoaded.value = false;
    teamError.value = '专家团加载失败';
  } finally {
    teamLoading.value = false;
  }
  nextTick(syncPosition);
}

function clipBounds(el: HTMLElement): { top: number; bottom: number } {
  let p = el.parentElement;
  while (p && p !== document.body) {
    if (/(auto|scroll|hidden|clip)/.test(getComputedStyle(p).overflowY)) {
      const r = p.getBoundingClientRect();
      return { top: Math.max(r.top, 0), bottom: Math.min(r.bottom, window.innerHeight) };
    }
    p = p.parentElement;
  }
  return { top: 0, bottom: window.innerHeight };
}

function naturalHeight(pop: HTMLElement): number {
  const list = pop.querySelector<HTMLElement>('.etp-list');
  return list ? pop.offsetHeight - list.clientHeight + list.scrollHeight : pop.offsetHeight;
}

const popStyle = computed<Record<string, string> | undefined>(() => {
  const s: Record<string, string> = {};
  if (popShiftX.value) s.transform = `translateX(${popShiftX.value}px)`;
  if (popMaxH.value) s.maxHeight = popMaxH.value + 'px';
  return Object.keys(s).length ? s : undefined;
});

function syncPosition(): void {
  const el = wrapRef.value;
  if (!open.value || !el) return;
  const rect = el.getBoundingClientRect();
  if (rect.width === 0 && rect.height === 0) {
    below.value = false;
    popShiftX.value = 0;
    popMaxH.value = 0;
    return;
  }
  const vw = window.innerWidth || 1024;
  const w = Math.min(POP_WIDTH, vw - 16);
  let left = rect.left;
  if (left + w > vw - 8) left = vw - 8 - w;
  if (left < 8) left = 8;
  popShiftX.value = Math.round(left - rect.left);

  const loadedForTab = tab.value === 'expert' ? exLoaded.value : teamLoaded.value;
  const natural = popRef.value && loadedForTab ? Math.min(POP_MAX_HEIGHT, naturalHeight(popRef.value)) : 0;
  if (natural) lastListHeight = natural;
  const wanted = natural || lastListHeight || POP_MAX_HEIGHT;
  const bounds = clipBounds(el);
  const fit = fitPopupVertical(rect.top - bounds.top, bounds.bottom - rect.bottom, wanted, POP_MIN_ROOM);
  below.value = fit.below;
  popMaxH.value = fit.maxHeight < wanted ? fit.maxHeight : 0;
}

function switchTab(next: 'expert' | 'team'): void {
  tab.value = next;
  query.value = '';
  activeIdx.value = 0;
  if (next === 'expert') {
    if (!exLoaded.value) void loadExperts();
  } else if (!teamLoaded.value) {
    void loadTeams();
  }
  nextTick(() => {
    searchRef.value?.focus();
    syncPosition();
    scrollActiveIntoView();
  });
}

function openPop(): void {
  if (locked.value) return;
  // 默认停在与当前选择对应的页签（已选团停在团页签，其余默认专家页签）
  tab.value = selectedTeam.value ? 'team' : 'expert';
  open.value = true;
  query.value = '';
  pickError.value = '';
  activeIdx.value = 0;
  syncPosition();
  nextTick(syncPosition);
  // 两路并发预拉：确保页签「专家团 N」在默认停在专家页签时 N 也是真实团数，不先闪 0
  if (!teamLoaded.value) void loadTeams();
  else if (tab.value === 'team') void loadTeams();
  if (tab.value === 'expert' && !exLoaded.value) void loadExperts();
  nextTick(() => {
    searchRef.value?.focus();
    scrollActiveIntoView();
  });
}

function close(focusBtn = false): void {
  if (!open.value) return;
  open.value = false;
  popMaxH.value = 0;
  if (focusBtn) nextTick(() => btnRef.value?.focus());
}

function toggle(): void {
  if (open.value) close(false);
  else openPop();
}

function moveActive(delta: number): void {
  const list = activeRows.value;
  const n = list.length;
  if (!n) return;
  let idx = activeIdx.value;
  for (let i = 0; i < n; i++) {
    idx = (idx + delta + n) % n;
    if (list[idx].selectable) {
      activeIdx.value = idx;
      scrollActiveIntoView();
      return;
    }
  }
}

/** 弹层打开 / 切换页签 / 键盘上下移动时，把当前高亮项滚进列表可见区（2026-12-25 Q3 拍板小修） */
function scrollActiveIntoView(): void {
  void nextTick(() => {
    const pop = popRef.value;
    if (!pop) return;
    const list = pop.querySelector<HTMLElement>('.etp-list');
    const row = pop.querySelector<HTMLElement>('.etp-row.active');
    if (!list || !row) return;
    const lr = list.getBoundingClientRect();
    const rr = row.getBoundingClientRect();
    if (rr.top < lr.top) list.scrollTop -= lr.top - rr.top;
    else if (rr.bottom > lr.bottom) list.scrollTop += rr.bottom - lr.bottom;
  });
}

function onPopKey(e: KeyboardEvent): void {
  if (e.key === 'Escape') {
    e.preventDefault();
    e.stopPropagation();
    close(true);
    return;
  }
  if (e.key === 'ArrowDown') {
    e.preventDefault();
    moveActive(1);
    return;
  }
  if (e.key === 'ArrowUp') {
    e.preventDefault();
    moveActive(-1);
    return;
  }
  if (e.key === 'Enter') {
    const t = e.target as HTMLElement | null;
    const rowEl = t && typeof t.closest === 'function' ? t.closest<HTMLElement>('.etp-row') : null;
    if (rowEl) {
      const row = activeRows.value.find((r) => r.key === rowEl.dataset.key);
      if (row) {
        e.preventDefault();
        if (tab.value === 'expert') void onPickExpertRow(row);
        else onPickTeamRow(row);
      }
      return;
    }
    if (t && typeof t.closest === 'function' && t.closest('button')) return;
    const row = activeRows.value[activeIdx.value];
    if (row) {
      e.preventDefault();
      if (tab.value === 'expert') void onPickExpertRow(row);
      else onPickTeamRow(row);
    }
  }
}

async function confirmNewTaskIfNeeded(title: string, message: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, {
      confirmButtonText: '新开会话',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return false;
  }
  const ok = await runNewTask();
  return ok || !teamInConversation.value;
}

async function onPickExpertRow(row: UnifiedRow): Promise<void> {
  pickError.value = '';
  if (row.key === '__general__') {
    selectExpert(null);
    setExpertInConversation(false);
    close(false);
    return;
  }
  let expert = row.expert;
  if (!expert) return;
  if (row.disabledAdmin) {
    try {
      const saved = await toggleExpert(expert.id, true);
      expert = saved ? { ...expert, ...saved, enabled: true } : { ...expert, enabled: true, publishStatus: 'shared' };
    } catch (e: unknown) {
      pickError.value = expertErrorMessage(e, '启用失败，请稍后重试');
      return;
    }
  }
  try {
    if (expertInConversation.value || props.draftMode === false) {
      const ok = await confirmNewTaskIfNeeded('换专家？', '换专家会新开一个会话');
      if (!ok) return;
    }
  } catch {
    return;
  }
  selectTeam(null);
  selectExpert(toExpertPick(expert));
  close(false);
}

async function onPickTeamRow(row: UnifiedRow): Promise<void> {
  if (!row.team || !row.selectable) return;
  try {
    if (props.draftMode === false || teamInConversation.value) {
      const ok = await confirmNewTaskIfNeeded('选专家团？', '选专家团会新开一个会话');
      if (!ok) return;
    }
  } catch {
    return;
  }
  selectExpert(null);
  selectTeam(toTeamPick(row.team));
  close(false);
}

function goManage(): void {
  close(false);
  void router.push(tab.value === 'expert' ? '/agent/experts' : '/agent/experts?tab=teams');
}

function onDocMousedown(e: MouseEvent): void {
  if (!open.value) return;
  const t = e.target as Node | null;
  if (t && wrapRef.value?.contains(t)) return;
  close(false);
}

onMounted(() => {
  document.addEventListener('mousedown', onDocMousedown);
  window.addEventListener('resize', syncPosition);
  window.addEventListener('scroll', syncPosition, true);
});
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocMousedown);
  window.removeEventListener('resize', syncPosition);
  window.removeEventListener('scroll', syncPosition, true);
});

defineExpose({ open: openPop, close });
</script>

<style lang="scss" scoped>
.etp-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  flex: none;
  max-width: 100%;
}

/* Q1-1 / Q4-1：透明幽灵钮（对齐 DSH .seat 与本仓 .btool：28px 高、13px、字重 500、圆角 8px、静息无底） */
.etp-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: var(--dcs-font-base);
  font-weight: 500;
  line-height: 20px;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}
.etp-btn:hover,
.etp-btn[aria-expanded='true'] {
  background: var(--color-hover, var(--el-fill-color-light));
  color: var(--dcs-text-primary);
}
.etp-btn:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
}
.etp-lead-ico {
  display: inline-flex;
  color: var(--dcs-text-secondary);
}
.etp-lab {
  display: inline-block;
  max-width: 88px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.etp-chev {
  display: inline-flex;
  color: var(--dcs-text-placeholder, #8a8a8a);
}
.etp-btn :deep(svg) {
  stroke-width: 1.5;
}

/* 弹层：300px 宽、白底细边框、圆角 12px、字号 12/13px、圆角 4/8/12px */
.etp-pop {
  position: absolute;
  bottom: calc(100% + 6px);
  left: 0;
  z-index: 30;
  width: 300px;
  max-width: calc(100vw - 16px);
  max-height: 360px;
  display: flex;
  flex-direction: column;
  padding: 6px;
  border: 0.5px solid var(--el-border-color-light, rgba(13, 13, 13, 0.12));
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card, var(--el-bg-color, #fff));
  box-shadow: var(--el-box-shadow-light, 0 6px 24px rgba(0, 0, 0, 0.08));
  color: var(--dcs-text-primary);
  &.below {
    bottom: auto;
    top: calc(100% + 6px);
  }
}

.etp-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 2px 4px 6px;
  flex: none;
}
.etp-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
}
.etp-tab {
  border: 0;
  background: transparent;
  font-family: inherit;
  font-size: var(--dcs-font-base);
  line-height: 20px;
  font-weight: 400;
  color: var(--dcs-text-secondary);
  padding: 3px 8px;
  border-radius: var(--dcs-radius-sm);
  cursor: pointer;
}
.etp-tab:hover {
  color: var(--dcs-text-primary);
}
.etp-tab.on {
  background: var(--el-fill-color-light, #f2f2f2);
  color: var(--dcs-text-primary);
  font-weight: 500;
}
.etp-tab-n {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-placeholder, #8a8a8a);
}
.etp-manage {
  border: 0;
  background: transparent;
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
  cursor: pointer;
  padding: 3px 6px;
  border-radius: var(--dcs-radius-sm);
}
.etp-manage:hover {
  color: var(--dcs-text-primary);
  background: var(--color-hover, var(--el-fill-color-lighter));
}

.etp-search {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 8px;
  margin: 0 2px 4px;
  background: var(--el-fill-color-lighter, #f7f7f7);
  border-radius: var(--dcs-radius-sm);
  color: var(--dcs-text-placeholder, #8a8a8a);
  flex: none;
}
.etp-search :deep(svg) {
  stroke-width: 1.5;
}
.etp-search-input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: 0;
  background: transparent;
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-primary);
}
.etp-search-input::placeholder {
  color: var(--dcs-text-placeholder, #8a8a8a);
}

.etp-error {
  margin: 2px 4px 4px;
  font-size: var(--dcs-font-xs);
  color: var(--el-color-danger);
}

.etp-list {
  overflow-y: auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.etp-grp {
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.etp-grp-name {
  padding: 5px 8px 3px;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-placeholder, #8a8a8a);
}
.etp-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 8px;
  border: 0;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  min-height: 32px;
}
.etp-row:hover,
.etp-row.active {
  background: var(--color-hover, var(--el-fill-color-lighter, #f5f5f5));
}
.etp-row.on {
  background: var(--el-fill-color-lighter, #f7f7f7);
}
.etp-row.off {
  cursor: not-allowed;
  opacity: 0.6;
}
.etp-row.off:hover {
  background: transparent;
}
.etp-av {
  flex: none;
  width: 20px;
  height: 20px;
}
.etp-av-general {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 999px;
  background: var(--el-fill-color-light, #f2f2f2);
  color: var(--dcs-text-secondary);
}
.etp-main {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
  flex: 1;
}
.etp-name {
  font-size: var(--dcs-font-base);
  line-height: 20px;
  color: var(--dcs-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.etp-row.on .etp-name {
  font-weight: 500;
}
.etp-desc {
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  color: var(--dcs-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.etp-reason {
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  color: var(--el-color-warning);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.etp-check {
  display: inline-flex;
  flex: none;
  color: var(--dcs-text-primary);
}
.etp-check :deep(svg),
.etp-enable :deep(svg) {
  stroke-width: 1.5;
}
.etp-enable {
  flex: none;
  font-size: var(--dcs-font-xs);
  color: var(--el-color-primary);
}
.etp-state {
  display: block;
  width: 100%;
  padding: 14px 8px;
  border: 0;
  background: transparent;
  text-align: center;
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
button.etp-state {
  cursor: pointer;
  color: var(--el-color-primary);
}

@media (max-width: 640px) {
  /* Q4-1 手机档触屏点按热区扩展（视觉仍 28px，热区 44px），宽度按可用空间收敛 */
  .etp-btn {
    position: relative;
    padding: 0 6px;
    gap: 3px;
  }
  .etp-btn::after {
    content: '';
    position: absolute;
    left: -2px;
    right: -2px;
    top: -8px;
    bottom: -8px;
  }
  /* 窄屏名字收到约 3.5 字省略，优先把空间留给右侧模型选择器（模型胶囊 flex-shrink:0 不被挤成「openrout…」） */
  .etp-lab {
    max-width: 56px;
  }
}
</style>
