<template>
  <span ref="wrapRef" class="team-wrap" :class="{ locked }">
    <!-- 会话已绑定团：只读团徽标（不可换团，不打开面板） -->
    <span
      v-if="locked && selected"
      class="team-badge"
      role="status"
      :aria-label="`当前专家团：${selected.name}`"
      :title="`当前专家团：${selected.name}`"
    >
      <IconSpan name="user" :size="14" />
      <span class="team-badge-lab"><span class="team-lab-pre">专家团：</span>{{ selected.name }}</span>
      <IconSpan name="chevron-down" :size="11" aria-hidden="true" />
    </span>

    <button
      v-else
      ref="btnRef"
      type="button"
      class="btool team-pick-btn"
      :class="{ 'has-team': !!selected }"
      aria-haspopup="dialog"
      :aria-expanded="open"
      :aria-label="selected ? `专家团：${selected.name}` : '选择专家团'"
      :title="selected ? `当前专家团：${selected.name}（点击更换）` : '选择专家团'"
      @click="toggle"
    >
      <IconSpan name="user" :size="14" />
      <span class="team-pick-lab">
        <template v-if="selected"><span class="team-lab-pre">专家团：</span>{{ selected.name }}</template>
        <template v-else>专家团</template>
      </span>
      <IconSpan name="chevron-down" :size="11" />
    </button>

    <div
      v-if="open && !locked"
      ref="popRef"
      class="team-pop"
      :class="{ below }"
      :style="popStyle"
      role="dialog"
      aria-label="选择专家团"
      @keydown="onPopKey"
    >
      <div class="team-pop-hd">
        <div class="team-seg" role="group" aria-label="选择专家或专家团">
          <button type="button" class="team-seg-btn" @click="onSwitchExpert">专家</button>
          <button type="button" class="team-seg-btn on" aria-pressed="true">
            专家团 <span class="team-seg-n">{{ totalCount }}</span>
          </button>
        </div>
        <button type="button" class="team-manage" @click="goManage">
          管理专家团 <IconSpan name="chevron-right" :size="12" />
        </button>
      </div>

      <div class="team-search">
        <IconSpan name="search" :size="13" />
        <input
          ref="searchRef"
          v-model="query"
          class="team-search-input"
          type="search"
          placeholder="搜索专家团"
          aria-label="搜索专家团"
          autocomplete="off"
        />
      </div>

      <div class="team-list" role="listbox" aria-label="专家团列表">
        <div v-if="loading && !loaded" class="team-state">正在加载专家团…</div>
        <button v-else-if="errorText" type="button" class="team-state team-retry" @click="load">
          专家团加载失败，点此重试
        </button>
        <div v-else-if="teams.length === 0" class="team-state team-empty">
          还没有可用的专家团，请联系管理员在专家页创建
        </div>
        <div v-else-if="filtered.length === 0" class="team-state team-empty">没有匹配的专家团</div>
        <template v-else>
          <div v-if="commonRows.length" class="team-grp">
            <div class="team-grp-name">常用</div>
            <button
              v-for="row in commonRows"
              :key="row.team.id"
              type="button"
              class="team-row"
              :class="{ on: isSelected(row.team), off: !isSelectable(row.team), active: row.index === activeIdx }"
              role="option"
              :aria-selected="isSelected(row.team)"
              :aria-disabled="!isSelectable(row.team) ? 'true' : undefined"
              :disabled="!isSelectable(row.team)"
              :data-team-id="row.team.id"
              @mouseenter="activeIdx = row.index"
              @focus="activeIdx = row.index"
              @click="onPickRow(row.team)"
            >
              <span class="team-av" aria-hidden="true"><IconSpan name="user" :size="15" /></span>
              <span class="team-row-main">
                <span class="team-row-line">
                  <span class="team-name" :title="row.team.name">{{ row.team.name }}</span>
                  <span v-if="isSelected(row.team)" class="team-sel-tag">已选</span>
                  <span v-if="!isSelectable(row.team)" class="team-off-tag">暂不可用</span>
                </span>
                <span class="team-row-sub" :title="teamRowMeta(row.team)">{{ teamRowMeta(row.team) }}</span>
                <span v-if="!isSelectable(row.team)" class="team-row-reason" :title="teamUnavailableReason(row.team)">{{
                  teamUnavailableReason(row.team)
                }}</span>
              </span>
              <span v-if="isSelected(row.team) && isSelectable(row.team)" class="team-check" aria-hidden="true">
                <IconSpan name="check" :size="13" />
              </span>
            </button>
          </div>
          <div v-if="otherRows.length" class="team-grp">
            <div class="team-grp-name">其他团队</div>
            <button
              v-for="row in otherRows"
              :key="row.team.id"
              type="button"
              class="team-row"
              :class="{ on: isSelected(row.team), off: !isSelectable(row.team), active: row.index === activeIdx }"
              role="option"
              :aria-selected="isSelected(row.team)"
              :aria-disabled="!isSelectable(row.team) ? 'true' : undefined"
              :disabled="!isSelectable(row.team)"
              :data-team-id="row.team.id"
              @mouseenter="activeIdx = row.index"
              @focus="activeIdx = row.index"
              @click="onPickRow(row.team)"
            >
              <span class="team-av" aria-hidden="true"><IconSpan name="user" :size="15" /></span>
              <span class="team-row-main">
                <span class="team-row-line">
                  <span class="team-name" :title="row.team.name">{{ row.team.name }}</span>
                  <span v-if="isSelected(row.team)" class="team-sel-tag">已选</span>
                  <span v-if="!isSelectable(row.team)" class="team-off-tag">暂不可用</span>
                </span>
                <span class="team-row-sub" :title="teamRowMeta(row.team)">{{ teamRowMeta(row.team) }}</span>
                <span v-if="!isSelectable(row.team)" class="team-row-reason" :title="teamUnavailableReason(row.team)">{{
                  teamUnavailableReason(row.team)
                }}</span>
              </span>
              <span v-if="isSelected(row.team) && isSelectable(row.team)" class="team-check" aria-hidden="true">
                <IconSpan name="check" :size="13" />
              </span>
            </button>
          </div>
        </template>
      </div>

      <div class="team-foot">共 {{ totalCount }} 个专家团；选中后在新任务里使用，主理人先出派工计划，你确认后才开始。</div>
    </div>
  </span>
</template>

<script setup lang="ts">
/**
 * 输入区「专家团」选择器（2026-12-24 专家团第三期 W4；照 ExpertPicker 交互规格）。
 *
 * - 触发钮与自主权/专家按钮同规格（.btool 28px 高）；已选时显示「专家团：<团名>」；
 * - 弹层 role="dialog" aria-label="选择专家团"，锚定输入区上方（390 全宽）；顶部「专家 | 专家团 N」分段
 *   + 右上「管理专家团 ›」（跳 /agent/experts?tab=teams），搜索「搜索专家团」，分组「常用 / 其他团队」
 *   （直接复用契约 expertTeam.ts 的 groupTeams / filterTeams）；
 * - 不可用团置灰 + 「暂不可用」+ 原因，disabled 不可选；0 结果与无团空态分开；底部统计与口径说明；
 * - 选中行中性 5% 浅底 + 中性「已选」标签 + 对勾；↑↓ 移动（跳过不可用项）、Enter 选中、Esc 关闭、点外关闭；
 * - locked=true（会话已绑定团）时只渲染只读徽标「专家团：<团名>」，不打开面板、不可换团。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from './IconSpan.vue';
import {
  filterTeams,
  groupTeams,
  listExpertTeams,
  unwrapTeamList,
  type ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import type { TeamPick } from '@/views/smartdock/agent/bridge';
import { fitPopupVertical } from './popupGeometry';
import {
  cacheTeams,
  teamIsSelectable,
  teamRowMeta,
  teamUnavailableReason
} from './teamView';

const props = withDefaults(
  defineProps<{
    selected?: TeamPick | null;
    locked?: boolean;
  }>(),
  { selected: null, locked: false }
);

const emit = defineEmits<{
  /** 面板顶部分段点「专家」：宿主切回 ExpertPicker */
  'switch-expert': [];
  /** 选中可用专家团（宿主负责确认新任务 / 写入 bridge） */
  pick: [team: ExpertTeamVo];
}>();

const PANEL_WIDTH = 560;
const PANEL_MAX_HEIGHT = 420;
const PANEL_MIN_ROOM = 180;

const router = useRouter();

const wrapRef = ref<HTMLElement>();
const btnRef = ref<HTMLButtonElement>();
const popRef = ref<HTMLElement>();
const searchRef = ref<HTMLInputElement>();

const open = ref(false);
const below = ref(false);
const popShiftX = ref(0);
const popMaxH = ref(0);
let lastPanelHeight = 0;

const loading = ref(false);
const loaded = ref(false);
const errorText = ref('');
const teams = ref<ExpertTeamVo[]>([]);
const total = ref(0);
const query = ref('');
const activeIdx = ref(0);

const totalCount = computed(() => Math.max(total.value, teams.value.length));
const filtered = computed(() => filterTeams(teams.value, query.value));
const grouped = computed(() => groupTeams(filtered.value));

const commonRows = computed(() => grouped.value.common.map((team, i) => ({ team, index: i })));
const otherRows = computed(() =>
  grouped.value.other.map((team, i) => ({ team, index: grouped.value.common.length + i }))
);
const flatRows = computed(() => [
  ...grouped.value.common.map((team, i) => ({ team, index: i })),
  ...grouped.value.other.map((team, i) => ({ team, index: grouped.value.common.length + i }))
]);

const popStyle = computed<Record<string, string> | undefined>(() => {
  const s: Record<string, string> = {};
  if (popShiftX.value) s.transform = `translateX(${popShiftX.value}px)`;
  if (popMaxH.value) s.maxHeight = popMaxH.value + 'px';
  return Object.keys(s).length ? s : undefined;
});

function isSelected(team: ExpertTeamVo): boolean {
  return !!props.selected && String(props.selected.id) === String(team.id);
}

function isSelectable(team: ExpertTeamVo): boolean {
  return teamIsSelectable(team);
}

watch(query, () => {
  activeIdx.value = 0;
});
watch(
  () => flatRows.value.length,
  (n) => {
    if (activeIdx.value >= n) activeIdx.value = 0;
    if (open.value) nextTick(syncPosition);
  }
);

async function load(): Promise<void> {
  loading.value = true;
  errorText.value = '';
  try {
    const res = await listExpertTeams();
    const data = unwrapTeamList(res);
    teams.value = data.items;
    total.value = data.total;
    cacheTeams(data.items);
    loaded.value = true;
    await nextTick();
    const idx = props.selected
      ? flatRows.value.findIndex((r) => String(r.team.id) === String(props.selected?.id))
      : -1;
    activeIdx.value = idx >= 0 ? idx : Math.max(0, flatRows.value.findIndex((r) => isSelectable(r.team)));
  } catch {
    teams.value = [];
    loaded.value = false;
    errorText.value = '专家团加载失败';
  } finally {
    loading.value = false;
  }
}

/** 会把弹层溢出部分裁掉的最近祖先（主区滚动容器）的上下边；没有就按视口 */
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
  const list = pop.querySelector<HTMLElement>('.team-list');
  return list ? pop.offsetHeight - list.clientHeight + list.scrollHeight : pop.offsetHeight;
}

function syncPosition(): void {
  const el = wrapRef.value;
  if (!open.value || !el) return;
  const wrapRect = el.getBoundingClientRect();
  // jsdom / 未布局：保持默认，不写偏移
  if (wrapRect.width === 0 && wrapRect.height === 0) {
    below.value = false;
    popShiftX.value = 0;
    popMaxH.value = 0;
    return;
  }
  const vw = window.innerWidth || 1024;
  const w = Math.min(PANEL_WIDTH, vw - 16);
  const box = el.closest('.box') as HTMLElement | null;
  const anchorRect = (box ?? el).getBoundingClientRect();
  let left = anchorRect.left;
  if (left + w > vw - 8) left = vw - 8 - w;
  if (left < 8) left = 8;
  popShiftX.value = Math.round(left - wrapRect.left);

  const natural = popRef.value && loaded.value ? Math.min(PANEL_MAX_HEIGHT, naturalHeight(popRef.value)) : 0;
  if (natural) lastPanelHeight = natural;
  const wanted = natural || lastPanelHeight || PANEL_MAX_HEIGHT;
  const bounds = clipBounds(el);
  const fit = fitPopupVertical(wrapRect.top - bounds.top, bounds.bottom - wrapRect.bottom, wanted, PANEL_MIN_ROOM);
  below.value = fit.below;
  popMaxH.value = fit.maxHeight < wanted ? fit.maxHeight : 0;
}

function openPop(): void {
  if (props.locked) return;
  open.value = true;
  query.value = '';
  activeIdx.value = 0;
  syncPosition();
  nextTick(syncPosition);
  void load();
  nextTick(() => searchRef.value?.focus());
}

function close(focusBtn = false): void {
  if (!open.value) return;
  open.value = false;
  popMaxH.value = 0;
  if (focusBtn) {
    nextTick(() => btnRef.value?.focus());
  }
}

function toggle(): void {
  if (open.value) close(false);
  else openPop();
}

function moveActive(delta: number): void {
  const n = flatRows.value.length;
  if (!n) return;
  let idx = activeIdx.value;
  for (let i = 0; i < n; i++) {
    idx = (idx + delta + n) % n;
    if (isSelectable(flatRows.value[idx].team)) {
      activeIdx.value = idx;
      return;
    }
  }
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
    const rowEl = t && typeof t.closest === 'function' ? (t.closest('.team-row') as HTMLElement | null) : null;
    if (rowEl) {
      const row = flatRows.value.find((r) => String(r.team.id) === rowEl.dataset.teamId);
      if (row) {
        e.preventDefault();
        onPickRow(row.team);
      }
      return;
    }
    if (t && typeof t.closest === 'function' && t.closest('button')) return;
    const row = flatRows.value[activeIdx.value];
    if (row) {
      e.preventDefault();
      onPickRow(row.team);
    }
  }
}

function onPickRow(team: ExpertTeamVo): void {
  if (!isSelectable(team)) return;
  emit('pick', team);
  close(false);
}

function onSwitchExpert(): void {
  close(false);
  emit('switch-expert');
}

function goManage(): void {
  close(false);
  void router.push('/agent/experts?tab=teams');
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
.team-wrap {
  position: relative;
  display: inline-flex;
  flex: none;
  max-width: 100%;
}

.team-pick-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 7px;
  border: 0;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  position: relative;
  transition:
    background-color 0.15s ease,
    color 0.15s ease,
    border-color 0.15s ease;

  &:hover {
    background: var(--color-hover, var(--el-fill-color-light));
    color: var(--color-foreground, var(--dcs-text-regular));
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
  &.has-team {
    background: var(--color-selected, var(--el-fill-color-light));
    color: var(--color-foreground, var(--dcs-text-primary));
  }
}

.team-pick-lab,
.team-badge-lab {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 外层分段已写明「专家团」，未选团时触发钮只留图标 + 箭头（防重复文字挤占工具栏） */
.team-pick-btn:not(.has-team) .team-pick-lab {
  display: none;
}
.team-pick-btn:not(.has-team) {
  gap: 1px;
  padding: 0 4px;
}

.team-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 7px;
  border-radius: 8px;
  background: var(--color-selected, var(--el-fill-color-light));
  color: var(--color-foreground, var(--dcs-text-regular));
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
  cursor: default;
}

.team-pop {
  position: absolute;
  left: 0;
  bottom: calc(100% + 8px);
  width: min(560px, calc(100vw - 24px));
  max-height: 420px;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-lg);
  background: var(--color-popover, var(--el-bg-color));
  color: var(--dcs-text-primary);
  box-shadow: var(--shadow-status-panel);
  z-index: 40;
  overflow: hidden;

  &.below {
    bottom: auto;
    top: calc(100% + 8px);
  }
}

.team-pop-hd {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px 4px;
}

.team-seg {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border-radius: var(--dcs-radius-md);
  background: var(--el-fill-color-light);
}

.team-seg-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 12px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  cursor: pointer;

  &.on {
    background: var(--color-card, var(--dcs-bg-card));
    color: var(--dcs-text-primary);
    box-shadow: var(--el-box-shadow-light);
  }
}

.team-seg-n {
  font-size: var(--dcs-font-xs);
  font-weight: 500;
  color: var(--dcs-text-secondary);
}

.team-manage {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 28px;
  padding: 0 6px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  cursor: pointer;

  &:hover {
    color: var(--dcs-text-primary);
    background: var(--el-fill-color-light);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}

.team-search {
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  margin: 4px 10px 6px;
  padding: 0 10px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--dcs-bg-card));
  color: var(--dcs-text-placeholder);
}

.team-search-input {
  flex: 1;
  min-width: 0;
  align-self: stretch;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: var(--dcs-font-base);

  &::placeholder {
    color: var(--dcs-text-placeholder);
  }
}

.team-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 6px 6px;
}

.team-state {
  display: block;
  width: 100%;
  padding: 20px 12px;
  border: 0;
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  text-align: center;
}

.team-retry {
  cursor: pointer;
  color: var(--dcs-color-primary);
}

.team-grp {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.team-grp + .team-grp {
  margin-top: 6px;
}

.team-grp-name {
  padding: 6px 8px 2px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  line-height: 16px;
}

.team-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  min-height: 40px;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--dcs-text-primary);
  font-family: inherit;
  text-align: left;
  cursor: pointer;

  &:hover,
  &.active {
    background: var(--el-fill-color-light);
  }
  &.on {
    background: color-mix(in srgb, var(--color-foreground, var(--dcs-text-primary)) 5%, transparent);
  }
  &.off {
    cursor: not-allowed;
    color: var(--dcs-text-secondary);
  }
  &.off:hover {
    background: transparent;
  }
  &.off .team-av {
    opacity: 0.55;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}

.team-av {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--dcs-radius-md);
  background: var(--el-fill-color-light);
  color: var(--dcs-text-secondary);
}

.team-row-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

.team-row-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.team-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-base);
  font-weight: 600;
}

.team-sel-tag,
.team-off-tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  height: 18px;
  padding: 0 6px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-weight: 500;
  white-space: nowrap;
}

.team-row-sub {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 18px;
}

.team-row-reason {
  min-width: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  overflow-wrap: anywhere;
}

.team-check {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 999px;
  background: var(--color-foreground, var(--dcs-text-primary));
  color: var(--color-background, var(--dcs-bg-card));
}

.team-foot {
  flex: none;
  padding: 8px 12px;
  border-top: 1px solid var(--dcs-border-color-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

@media (max-width: 640px) {
  /* 触屏点按区 ≥44px：按钮观感 28px 高，上下透明扩展层接点击（照 ExpertPicker 同一手法） */
  .team-pick-btn::after {
    content: '';
    position: absolute;
    left: -1px;
    right: -1px;
    top: -8px;
    bottom: -8px;
  }
  .team-search {
    height: 44px;
  }
  .team-row {
    min-height: 44px;
  }
  .team-seg-btn {
    height: 40px;
  }
  .team-manage {
    height: 44px;
  }
  .team-pop {
    width: calc(100vw - 16px);
    max-width: calc(100vw - 16px);
  }
  .team-pick-lab,
  .team-badge-lab {
    max-width: 64px;
  }
  .team-lab-pre {
    display: none;
  }
}
</style>
