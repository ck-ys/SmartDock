<template>
  <span ref="wrapRef" class="expert-wrap">
    <button
      ref="btnRef"
      type="button"
      class="btool ex-pick-btn"
      aria-haspopup="dialog"
      :aria-expanded="open"
      :aria-label="selectedExpert ? `专家：${selectedExpert.name}` : '选择专家'"
      :title="selectedExpert ? `当前专家：${selectedExpert.name}` : '选择专家'"
      @click="toggle"
    >
      <IconSpan name="sparkles" :size="14" />
      <span class="ex-pick-lab">{{ selectedExpert ? selectedExpert.name : '专家' }}</span>
      <IconSpan name="chevron-down" :size="11" />
    </button>

    <div
      v-if="open"
      ref="popRef"
      class="expert-pop"
      :class="{ below }"
      :style="popStyle"
      role="dialog"
      aria-label="选择专家"
      @keydown="onPopKey"
    >
      <div class="expert-search">
        <IconSpan name="search" :size="13" />
        <input
          ref="searchRef"
          v-model="query"
          class="expert-search-input"
          type="search"
          placeholder="搜索名称、领域或关键词"
          aria-label="搜索专家"
          autocomplete="off"
        />
      </div>

      <p v-if="pickError" class="expert-pick-error" role="alert">{{ pickError }}</p>

      <div class="expert-list" role="listbox" aria-label="专家列表">
        <div v-if="loading && !loaded" class="expert-pick-state">正在加载专家…</div>
        <button v-else-if="errorText" type="button" class="expert-pick-state expert-retry" @click="load">
          专家列表加载失败，点此重试
        </button>
        <div v-else-if="flatRows.length === 0" class="expert-pick-empty">
          {{ query.trim() ? '没有匹配的专家' : '还没有可用的专家' }}
        </div>
        <template v-else>
          <div v-for="g in groups" :key="g.category" class="expert-grp">
            <div class="expert-grp-name">{{ g.category }}</div>
            <button
              v-for="row in g.rows"
              :key="row.expert.id"
              type="button"
              class="expert-row"
              :class="{ on: isSelected(row.expert), off: row.disabledAdmin, active: row.index === activeIdx }"
              role="option"
              :aria-selected="isSelected(row.expert)"
              :data-expert-id="row.expert.id"
              @mouseenter="activeIdx = row.index"
              @focus="activeIdx = row.index"
              @click="onPickRow(row)"
            >
              <span class="expert-av" :style="{ background: expertAvatarBg(row.expert.color) }" aria-hidden="true">{{
                expertInitial(row.expert.name)
              }}</span>
              <span class="expert-row-name" :title="row.expert.name">{{ row.expert.name }}</span>
              <span v-if="row.disabledAdmin" class="expert-enable">启用并选择</span>
              <IconSpan v-else-if="isSelected(row.expert)" class="expert-check" name="check" :size="14" />
            </button>
          </div>
        </template>
      </div>

      <button v-if="canManage" type="button" class="expert-manage" @click="goManage">
        <span>管理专家名册</span>
        <IconSpan name="chevron-right" :size="12" />
      </button>
    </div>
  </span>
</template>

<script setup lang="ts">
/**
 * 输入框「专家 ▾」选择器（2026-12-21 工单 C）。
 * 按钮样式与自主权按钮同款（.btool 风格：14px 图标 + 文字 + chevron）；已选专家时显示专家名。
 * 弹层宽 340px、max-height 360px 内滚、锚在按钮上方（按弹层实际高度和到滚动容器边界的距离判断：
 * 上方放不下翻到下方，两边都放不下就取大的一边并限高）；顶部搜索、按分类分组；
 * 当前选中行高亮 + ✓；↑↓ 移动、Enter 选中、Esc 关闭并回焦按钮；点外部关闭。
 * 只列 publishStatus === 'shared'；管理员（超管 / subagent:edit）额外看到 disabled 项并带「启用并选择」，
 * 点击先调 POST /{id}/toggle { enabled: true }，成功后按普通选中流程走；失败在弹层里提示后端 msg 并保持弹层打开。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useUserStore } from '@/store/modules/user';
import {
  expertAvatarBg,
  expertErrorMessage,
  expertInitial,
  listExperts,
  toggleExpert,
  unwrapExperts,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';
import {
  expertInConversation,
  runNewTask,
  selectExpert,
  selectedExpert,
  toExpertPick
} from '@/views/smartdock/agent/bridge';
import { fitPopupVertical } from './popupGeometry';

interface PickerRow {
  expert: ExpertVo;
  disabledAdmin: boolean;
  index: number;
}
interface PickerGroup {
  category: string;
  rows: PickerRow[];
}

const POP_WIDTH = 340;
const POP_MAX_HEIGHT = 360;
/** 两边都放不下时的限高下限：再矮就只剩搜索框 */
const POP_MIN_ROOM = 160;

const router = useRouter();
const userStore = useUserStore();

const canManage = computed(() => {
  const perms: string[] = userStore.permissions || [];
  return perms.includes('*:*:*') || perms.includes('smartdock:assistant:subagent:edit');
});

const wrapRef = ref<HTMLElement>();
const btnRef = ref<HTMLButtonElement>();
const popRef = ref<HTMLElement>();
const searchRef = ref<HTMLInputElement>();

const open = ref(false);
const below = ref(false);
const popShiftX = ref(0);
/** >0 表示两边都放不下，弹层限到这个高度、列表内滚 */
const popMaxH = ref(0);
const query = ref('');
const activeIdx = ref(0);
/** 上次列表加载完时量到的弹层自然高度：首帧列表还没回来时用它定朝向，免得列表到了再跳一次 */
let lastListHeight = 0;

const popStyle = computed<Record<string, string> | undefined>(() => {
  const s: Record<string, string> = {};
  if (popShiftX.value) s.transform = `translateX(${popShiftX.value}px)`;
  if (popMaxH.value) s.maxHeight = popMaxH.value + 'px';
  return Object.keys(s).length ? s : undefined;
});

const loading = ref(false);
const loaded = ref(false);
const errorText = ref('');
const pickError = ref('');
const experts = ref<ExpertVo[]>([]);

const visibleExperts = computed(() => {
  const list = experts.value || [];
  return list.filter((e) => e.publishStatus === 'shared' || (canManage.value && e.publishStatus === 'disabled'));
});

const groups = computed<PickerGroup[]>(() => {
  const kw = query.value.trim().toLowerCase();
  const map = new Map<string, PickerRow[]>();
  for (const e of visibleExperts.value) {
    if (kw) {
      const hay = [e.name || '', e.category || '', ...(Array.isArray(e.tags) ? e.tags : [])].join(' ').toLowerCase();
      if (!hay.includes(kw)) continue;
    }
    const key = (e.category || '').trim() || '未分类';
    if (!map.has(key)) map.set(key, []);
    map.get(key)!.push({ expert: e, disabledAdmin: e.publishStatus === 'disabled', index: 0 });
  }
  const out = [...map.entries()].map(([category, rows]) => ({ category, rows }));
  // 编号按分组后的展示顺序给，与 flatRows 同序：高亮比的是 row.index，↑↓/回车取的是 flatRows 下标；
  // 按 visibleExperts 原始顺序编号时，分类交错（如 1,2 法务 → 3 办公 → 4 法务）两边会错位（2026-12-22 G 席 P1）。
  let idx = 0;
  for (const g of out) for (const row of g.rows) row.index = idx++;
  return out;
});

const flatRows = computed<PickerRow[]>(() => groups.value.flatMap((g) => g.rows));

watch(query, () => {
  activeIdx.value = 0;
});
watch(
  () => flatRows.value.length,
  (n) => {
    if (activeIdx.value >= n) activeIdx.value = 0;
    // 列表条数变了弹层高度就变：重新量朝向（首次加载、搜索过滤、启用后列表更新都走这里）
    if (open.value) nextTick(syncPosition);
  }
);

function isSelected(e: ExpertVo): boolean {
  return selectedExpert.value?.id === e.id;
}

async function load() {
  loading.value = true;
  errorText.value = '';
  try {
    const res = await listExperts();
    experts.value = unwrapExperts(res);
    loaded.value = true;
    await nextTick();
    const sel = selectedExpert.value;
    const idx = sel ? flatRows.value.findIndex((r) => r.expert.id === sel.id) : -1;
    activeIdx.value = idx >= 0 ? idx : 0;
  } catch {
    experts.value = [];
    loaded.value = false;
    errorText.value = '专家列表加载失败';
  } finally {
    loading.value = false;
  }
}

/** 会把弹层溢出部分裁掉的最近祖先（工作台主区的滚动容器）的上下边；没有这样的祖先就按视口 */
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

/** 弹层自然高度：限高后列表在内部滚动，要把列表的可见高度换回内容高度 */
function naturalHeight(pop: HTMLElement): number {
  const list = pop.querySelector<HTMLElement>('.expert-list');
  return list ? pop.offsetHeight - list.clientHeight + list.scrollHeight : pop.offsetHeight;
}

function syncPosition() {
  const el = wrapRef.value;
  if (!open.value || !el) return;
  const rect = el.getBoundingClientRect();
  // jsdom 无布局（0 尺寸）时保持默认，不写偏移
  if (rect.width === 0 && rect.height === 0) {
    below.value = false;
    popShiftX.value = 0;
    popMaxH.value = 0;
    return;
  }
  const vw = window.innerWidth || 1024;
  const w = Math.min(POP_WIDTH, vw - 16);
  let shift = 0;
  if (rect.left + w > vw - 8) {
    shift = vw - 8 - w - rect.left;
  }
  if (rect.left + shift < 8) {
    shift = 8 - rect.left;
  }
  popShiftX.value = shift;

  // 上下：按弹层自然高度和到裁切边界的距离定朝向。只看视口会漏掉主区自己的滚动容器——
  // 390 上弹层 310~360px，按钮上方到主区上沿只有 ~290，按视口算「放得下」实际被裁掉顶部（2026-12-22 真机实测）。
  const natural = popRef.value && loaded.value ? Math.min(POP_MAX_HEIGHT, naturalHeight(popRef.value)) : 0;
  if (natural) lastListHeight = natural;
  const wanted = natural || lastListHeight || POP_MAX_HEIGHT;
  const bounds = clipBounds(el);
  const fit = fitPopupVertical(rect.top - bounds.top, bounds.bottom - rect.bottom, wanted, POP_MIN_ROOM);
  below.value = fit.below;
  popMaxH.value = fit.maxHeight < wanted ? fit.maxHeight : 0;
}

function openPop() {
  open.value = true;
  query.value = '';
  activeIdx.value = 0;
  pickError.value = '';
  syncPosition();
  // 弹层此刻才挂上：下一帧量得到真实高度再定一次
  nextTick(syncPosition);
  void load();
  nextTick(() => searchRef.value?.focus());
}

function close(focusBtn = false) {
  if (!open.value) return;
  open.value = false;
  popMaxH.value = 0;
  if (focusBtn) {
    nextTick(() => btnRef.value?.focus());
  }
}

function toggle() {
  if (open.value) close(false);
  else openPop();
}

function moveActive(delta: number) {
  const n = flatRows.value.length;
  if (!n) return;
  activeIdx.value = (activeIdx.value + delta + n) % n;
}

function onPopKey(e: KeyboardEvent) {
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
    const rowEl = t && typeof t.closest === 'function' ? (t.closest('.expert-row') as HTMLElement | null) : null;
    if (rowEl) {
      // 焦点在某一台上（Tab 移过来的）：回车选「这一台」，不是 ↑↓ 高亮的那一台
      const row = flatRows.value.find((r) => String(r.expert.id) === rowEl.dataset.expertId);
      if (row) {
        e.preventDefault();
        void onPickRow(row);
      }
      return;
    }
    // 弹层里别的按钮（「管理专家名册」）：回车交给它自己的点击，不拿去选专家
    if (t && typeof t.closest === 'function' && t.closest('button')) return;
    const row = flatRows.value[activeIdx.value];
    if (row) {
      e.preventDefault();
      void onPickRow(row);
    }
  }
}

const emit = defineEmits<{
  /** 管理员点停用项的「启用并选择」成功后上报 */
  'enable-and-select': [id: number | string];
  pick: [expert: ExpertVo];
}>();

async function onPickRow(row: PickerRow) {
  let expert: ExpertVo = row.expert;
  if (row.disabledAdmin) {
    // 工单 D：管理员点已停用专家的「启用并选择」→ 先启停再走普通选中流程
    pickError.value = '';
    try {
      const saved = await toggleExpert(row.expert.id, true);
      expert = saved ? { ...row.expert, ...saved, enabled: true } : { ...row.expert, enabled: true, publishStatus: 'shared' };
      emit('enable-and-select', row.expert.id);
    } catch (e: unknown) {
      pickError.value = expertErrorMessage(e, '启用失败，请稍后重试');
      return;
    }
  }
  try {
    const pick = toExpertPick(expert);
    if (expertInConversation.value) {
      await ElMessageBox.confirm('换专家会新开一个会话', '换专家？', {
        confirmButtonText: '新开会话',
        cancelButtonText: '取消',
        type: 'warning'
      });
      const ok = await runNewTask();
      if (!ok && expertInConversation.value) {
        return;
      }
    }
    selectExpert(pick);
    emit('pick', expert);
    close(false);
  } catch {
    /* 用户在确认框点了取消：保持原样 */
  }
}

function goManage() {
  close(false);
  void router.push('/agent/experts');
}

function onDocMousedown(e: MouseEvent) {
  if (!open.value) return;
  const t = e.target as Node | null;
  if (t && wrapRef.value?.contains(t)) return;
  close(false);
}

onMounted(() => {
  document.addEventListener('mousedown', onDocMousedown);
  // 窗口尺寸与主区滚动都会改变上下可用空间；scroll 用捕获阶段才收得到内层容器的滚动
  window.addEventListener('resize', syncPosition);
  window.addEventListener('scroll', syncPosition, true);
});
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocMousedown);
  window.removeEventListener('resize', syncPosition);
  window.removeEventListener('scroll', syncPosition, true);
});
</script>

<style lang="scss" scoped>
/* 按钮观感对齐 Composer 的 .btool.bmode（自主权按钮）：28px 高、浅底、12px/600、圆角 8。 */
.expert-wrap {
  position: relative;
  display: inline-flex;
  flex: none;
  max-width: 100%;
}

.ex-pick-btn {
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
  font-size: 12px;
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
}

.ex-pick-lab {
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.expert-pop {
  position: absolute;
  left: 0;
  bottom: calc(100% + 8px);
  width: 340px;
  max-width: min(340px, calc(100vw - 24px));
  max-height: 360px;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: 12px;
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

.expert-search {
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  margin: 8px 8px 4px;
  padding: 0 9px;
  border: 1px solid var(--el-color-primary);
  border-radius: 8px;
  background: var(--el-bg-color);
  color: var(--dcs-text-placeholder);
}
.expert-search-input {
  flex: 1;
  min-width: 0;
  /* 铺满外框高度（手机档 44px）：点外框内任意位置都能落进输入框，而不是只有中间 26px 那一条 */
  align-self: stretch;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: 13px;
}
.expert-search-input::placeholder {
  color: var(--dcs-text-placeholder);
}

.expert-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 4px 4px;
}

.expert-pick-error {
  flex: none;
  margin: 0 8px 4px;
  padding: 6px 8px;
  border-radius: var(--dcs-radius-sm);
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.expert-pick-state,
.expert-pick-empty {
  display: block;
  width: 100%;
  padding: 18px 12px;
  border: 0;
  background: transparent;
  color: var(--dcs-text-secondary);
  font-family: inherit;
  font-size: 13px;
  text-align: center;
}
.expert-retry {
  cursor: pointer;
  color: var(--el-color-primary);
}

.expert-grp-name {
  padding: 6px 8px 2px;
  color: var(--dcs-text-secondary);
  font-size: 12px;
  font-weight: 600;
  line-height: 16px;
}

.expert-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: 34px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;

  &:hover,
  &.active {
    background: var(--el-fill-color-light);
  }
  &.on {
    background: var(--el-color-primary-light-9);
  }
  &.off .expert-row-name {
    color: var(--dcs-text-secondary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}

.expert-av {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: 999px;
  color: var(--el-color-white);
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  user-select: none;
}

.expert-row-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.expert-check {
  flex: none;
  color: var(--el-color-primary);
}

.expert-enable {
  flex: none;
  color: var(--el-color-primary);
  font-size: 12px;
  white-space: nowrap;
}

.expert-manage {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  height: 36px;
  padding: 0 12px;
  border: 0;
  border-top: 1px solid var(--app-rule);
  background: transparent;
  color: var(--el-color-primary);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color-light);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: -2px;
  }
}

@container (max-width: 430px) {
  .ex-pick-lab {
    max-width: 72px;
  }
}
@container (max-width: 340px) {
  .ex-pick-lab {
    display: none;
  }
}

@media (max-width: 640px) {
  /* 触屏点按区 ≥44px：按钮观感还是 28px 高，上下各撑 8px 的透明层替它接点击（V1 复核实测 43×28） */
  .ex-pick-btn::after {
    content: '';
    position: absolute;
    left: -1px;
    right: -1px;
    top: -8px;
    bottom: -8px;
  }
  .expert-search {
    height: 44px;
  }
  .expert-row {
    min-height: 44px;
  }
  .expert-manage {
    height: 44px;
  }
}
</style>
