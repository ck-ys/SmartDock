<template>
  <div v-if="allowed" class="auto-ws">
    <main class="auto-main">
      <!-- 行1：标题 + 副标题（不叫「工作流」——文案写我们真正有的功能） -->
      <div class="auto-head">
        <div>
          <h1>自动化</h1>
          <p>按计划跑一段只读查询，结果进通知和会话</p>
        </div>
        <!-- 行3 右上：刷新图标 + 深色「创建新任务 ▾」下拉（新建定时任务 / 从模板建） -->
        <div class="auto-head-actions">
          <button class="icon-btn" type="button" :disabled="loading" title="刷新" aria-label="刷新" @click="reload()">
            <IconSpan :name="loading ? 'loader-circle' : 'refresh'" :size="14" />
          </button>
          <div class="create-drop" :class="{ open: createOpen }">
            <button
              class="btn-primary"
              type="button"
              :disabled="ownCount >= maxPerUser"
              :title="ownCount >= maxPerUser ? `每人最多 ${maxPerUser} 条自动化，先删掉一条再建` : undefined"
              aria-haspopup="menu"
              :aria-expanded="createOpen"
              @click="toggleCreate"
            >
              <IconSpan name="plus" :size="13" /> 创建新任务 <IconSpan name="chevron-down" :size="12" />
            </button>
            <div v-if="createOpen" class="drop-menu" role="menu">
              <button type="button" role="menuitem" @click="goNew()">新建定时任务</button>
              <button type="button" role="menuitem" @click="jumpTemplates()">从模板建</button>
            </div>
          </div>
        </div>
      </div>

      <!-- 行2：一个标签页——闲时任务页签已撤（2026-12-01 查漏板 G13：能力没上线，
           留个永远空的页签只会让人以为点了坏了；真做了再加回来） -->
      <div class="ag-tabs" role="tablist" aria-label="自动化类型">
        <button type="button" role="tab" aria-selected="true" class="on">定时任务</button>
      </div>

      <!-- 行3：五筛选（全部/进行中/已完成/已暂停/失败——「已完成」=最近一次运行成功）+ 配额 -->
      <div class="auto-filters" role="group" aria-label="状态筛选">
        <button
          v-for="f in filters"
          :key="f.key"
          class="chip"
          :class="{ on: filter === f.key }"
          type="button"
          :aria-pressed="filter === f.key"
          @click="filter = f.key"
        >
          {{ f.label }}<span v-if="f.key !== 'ALL'" class="chip-n">{{ countOf(f.key) }}</span>
        </button>
        <span class="auto-quota">共 {{ ownCount }} / {{ maxPerUser }} 条自建</span>
      </div>

      <!-- 行5：提示行（纯文字，无开关——网页没有「保持唤醒」这能力，画个开关是骗人） -->
      <p class="tip-line">到点跑一轮，结果进通知和会话</p>

      <!-- 计费批 Q8=1：待我审批——超预算的这次先停住，指定审批人通过后才跑 -->
      <section v-if="pending.length" class="approval-sec" aria-label="待审批">
        <div class="tpl-hd">
          <b>等你审批（{{ pending.length }}）</b>
          <span>超预算的自动化这次先停住；通过后按原任务继续跑，拒绝则这次不跑</span>
        </div>
        <article v-for="r in pending" :key="r.id" class="approval-card">
          <div class="ap-main">
            <b>{{ r.automationTitle || '自动化' }}</b>
            <span class="ap-reason">{{ r.error || '本轮超出预算' }}</span>
          </div>
          <div class="ap-meta">
            <span>计划 {{ r.scheduledFor || '—' }}</span>
            <span>触发 {{ r.triggerType === 'MANUAL' ? '手动' : '定时' }}</span>
          </div>
          <div class="ap-ops">
            <input v-model="approvalNotes[String(r.id)]" class="ap-note" maxlength="200" placeholder="审批意见（可选）" />
            <button class="ac-op" type="button" :disabled="approvalBusy === r.id" @click="onApprove(r)">
              {{ approvalBusy === r.id ? '处理中…' : '通过并运行' }}
            </button>
            <button class="ac-op warn" type="button" :disabled="approvalBusy === r.id" @click="onReject(r)">拒绝</button>
          </div>
        </article>
      </section>

      <div v-if="loading" class="auto-empty">正在读取自动化…</div>
      <div v-else-if="failed" class="auto-empty">
        <b>自动化没读出来</b>
        <p>刷新页面再试；还是空的话找管理员看服务日志。</p>
        <button class="btn-ghost" type="button" @click="reload()">重试</button>
      </div>
      <div v-else-if="shown.length === 0" class="auto-empty">
        <b>{{ rows.length === 0 ? '还没有自动化' : '这个筛选下没有自动化' }}</b>
        <p v-if="rows.length === 0">建一条试试：比如「每周一早上 9 点，汇总上周新增的重点客户」。</p>
        <button v-if="rows.length === 0 && ownCount < maxPerUser" class="btn-primary" type="button" @click="goNew()">
          新建第一条
        </button>
      </div>

      <!-- 行6：两列卡——标题/说明两行/状态徽标/已跑 N 次/下次运行；开关与操作保留（能力不倒退） -->
      <div v-else class="auto-grid">
        <article
          v-for="row in shown"
          :key="row.id"
          class="auto-card"
          :class="{ builtin: row.builtin === '1', clickable: row.canEdit }"
          @click="openCard(row)"
        >
          <div class="ac-hd">
            <button v-if="row.canEdit" class="ac-title ac-title-btn" type="button" :title="row.title" @click.stop="openCard(row)">
              {{ row.title }}
            </button>
            <span v-else class="ac-title" :title="row.title">{{ row.title }}</span>
            <span v-if="row.builtin === '1'" class="ac-badge">内置</span>
            <el-switch
              class="ac-switch"
              size="small"
              :model-value="row.enabled === '1'"
              :disabled="!row.canToggle || toggling === row.id"
              :title="row.builtin === '1' && !row.canToggle ? '内置项由管理员开关' : row.enabled === '1' ? '暂停' : '开启'"
              @click.stop
              @change="(v: string | number | boolean) => onToggle(row, Boolean(v))"
            />
          </div>

          <p class="ac-desc">{{ descOf(row) }}</p>

          <div class="ac-meta">
            <span class="ac-pill">{{ row.scheduleText }}</span>
            <!-- 平台转向 STEP 3：因模块关闭被系统暂停的，这一行改说「哪个模块没开」——照写「下次 …」是在骗人 -->
            <span v-if="lineOf(row).text" class="ac-last" :class="{ bad: lineOf(row).warn }" :title="lineOf(row).title || undefined">
              {{ lineOf(row).text }}
            </span>
          </div>
          <!-- Q4-1：计费关闭时不估算自动化预算，隐藏假 0 的已用/预算数字 -->
          <div v-if="isBillingOff(row)" class="ac-budget">
            <span class="ac-last">{{ BILLING_OFF_BUDGET_TEXT }}</span>
          </div>
          <!-- 计费批 Q8=1：子预算与审批人（没设预算的行不占位） -->
          <div v-else-if="row.budgetWeeklyCredits || row.budgetPerRunCredits || row.approverName" class="ac-budget">
            <span v-if="row.budgetWeeklyCredits" class="ac-last">
              本周预算 {{ row.budgetWeeklyCredits }} 积分 · 已用 {{ row.weeklyUsedCredits ?? 0 }}
            </span>
            <span v-if="row.budgetPerRunCredits" class="ac-last">单次上限 {{ row.budgetPerRunCredits }} 积分</span>
            <span v-if="row.approverName" class="ac-last">审批人 {{ row.approverName }}</span>
          </div>

          <div class="ac-foot">
            <span class="ac-badge-st" :class="badgeOf(row).cls">{{ badgeOf(row).text }}</span>
            <span v-if="row.runCount > 0" class="ac-last">已跑 {{ row.runCount }} 次</span>
            <span v-if="row.consecutiveFailures > 0" class="ac-last bad" title="连续 3 次失败会自动停用">已连败 {{ row.consecutiveFailures }} 次</span>
            <div v-if="row.canEdit" class="ac-ops" @click.stop>
              <!-- 计费运营闭环 Q1：只读预演，先看这次大概花多少，再决定跑不跑 -->
              <button class="ac-op" type="button" :disabled="previewBusy === row.id" @click="onPreview(row)">
                {{ previewBusy === row.id ? '估算中…' : '试运行' }}
              </button>
              <button
                class="ac-op"
                type="button"
                :disabled="runningId === row.id || !runGate(row).ok"
                :title="runGate(row).reason || undefined"
                @click="onRun(row)"
              >
                {{ runningId === row.id ? '已提交…' : '立即运行' }}
              </button>
              <button class="ac-op" type="button" @click="openCard(row)">编辑</button>
              <button class="ac-op warn" type="button" @click="onDelete(row)">删除</button>
            </div>
          </div>
        </article>
      </div>

      <!-- 行7：模板四卡——后端模板（带模块可用性）为准；不可用仍显示并标灰，点一下不新建 -->
      <section id="auto-templates" class="tpl-sec" aria-label="定时任务模板">
        <div class="tpl-hd">
          <b>定时任务模板</b>
          <span>点一下，带上提示词和时间去新建</span>
        </div>
        <ModuleEnableGuide
          v-if="unavailableTemplateCount > 0"
          class="tpl-guide"
          :count="unavailableTemplateCount"
          noun="模板"
          @enabled="onTemplatesEnabled"
        />
        <p v-if="templatesFromFallback" class="tpl-fallback">模板清单没读出来，先列出默认模板；稍后刷新再试。</p>
        <div v-if="templatesLoading" class="auto-empty">正在读取模板…</div>
        <div v-else-if="templates.length === 0" class="auto-empty">还没有模板。</div>
        <div v-else class="tpl-grid">
          <button
            v-for="t in templates"
            :key="t.key"
            class="tpl-card"
            :class="{ 'is-unavailable': !t.available }"
            type="button"
            :aria-disabled="!t.available"
            :title="t.available ? undefined : t.disabledReason"
            @click="goTemplate(t)"
          >
            <span class="tpl-tile" aria-hidden="true"><IconSpan :name="tplIcon(t.key)" :size="15" /></span>
            <span class="tpl-body">
              <b>{{ t.title }}</b>
              <span class="tpl-desc">{{ t.desc }}</span>
              <span class="tpl-time">{{ templateTimeText(t) }}</span>
              <span v-if="!t.available" class="tpl-reason">暂不可用 · {{ t.disabledReason }}</span>
            </span>
          </button>
        </div>
      </section>
    </main>

    <!-- 计费运营闭环 Q1：试运行结果弹窗（列表行与详情页共用组件） -->
    <BudgetPreviewDialog
      v-model="previewDialog.visible"
      :loading="previewDialog.loading"
      :failed="previewDialog.failed"
      :data="previewDialog.data"
    />
  </div>
  <div v-else class="auto-blocked" aria-hidden="true">
    <!-- 未授权时只留这个真实元素兜底：注释不能和元素做根节点的兄弟——那会编译成 Fragment，
         路由过渡收不到 afterLeave，离开本页整页白屏（2026-11-05 设置页同款 P0；题6 of 14） -->
  </div>
</template>

<script setup lang="ts">
/**
 * 自动化列表（批 A Q3 · 2026-11-14 拍板案1，照 ZCode 交互重写）：
 * 渲染在工作台主区槽内（/agent 的子路由），左栏/顶栏不动、不出面包屑——点侧栏「自动化」
 * 只换中间这块。元素七行照板：标题副标题 / 定时·闲时两页签 / 五筛选+刷新+创建下拉 /
 * 纯文字提示行 / 两列卡 / 模板四卡。数据全走既有接口（列表/开关/运行/删除），
 * 「已完成」筛选=最近一次运行 SUCCESS（后端 filter 同步补了 SUCCESS 档）。
 * 「最近运行」表已并入编辑页「历史」页签（Q4），本页不再重复。
 */
import { computed, onBeforeUnmount, onMounted, onUnmounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ModuleEnableGuide from '../ModuleEnableGuide.vue';
import { useUserStore } from '@/store/modules/user';
import { useModuleStore } from '@/store/modules/module';
import { useOnModuleChange } from '@/composables/useModuleChange';
import { AUTOMATION_TEMPLATES, normalizeAutomationTemplates, type AutomationTemplate } from './templates';
import { BILLING_OFF_BUDGET_TEXT, isBillingOff } from './budgetState';
import BudgetPreviewDialog from './BudgetPreviewDialog.vue';
import {
  badgeOf as badgeStateOf,
  canRunNow,
  matchesAutomationFilter,
  moduleOpenOf,
  resumePending,
  scheduleLine
} from './pauseState';
import {
  deleteAutomation,
  listAutomationTemplates,
  listAutomations,
  listPendingApprovals,
  approveAutomationRun,
  rejectAutomationRun,
  runAutomation,
  toggleAutomation,
  toggleBuiltinAutomation,
  previewAutomationBudget,
  type AutomationRow,
  type AutomationRunRow,
  type AutomationBudgetPreview
} from '@/api/smartdock/assistant/automation';

const router = useRouter();
const userStore = useUserStore();
const moduleStore = useModuleStore();

const MAX_PER_USER = 5;

const rows = ref<AutomationRow[]>([]);
const loading = ref(true);
const failed = ref(false);
/** 批 A Q3：五筛选（补「已完成」=最近一次 SUCCESS）；页签只剩「定时任务」（G13 撤闲时） */
const filter = ref<'ALL' | 'ENABLED' | 'SUCCESS' | 'PAUSED' | 'FAILED'>('ALL');
const createOpen = ref(false);
/** 模板以 GET /assistant/automations/templates 为准；失败/旧后端回退静态 AUTOMATION_TEMPLATES（标为可用） */
const templates = ref<AutomationTemplate[]>([]);
const templatesLoading = ref(true);
const templatesFromFallback = ref(false);
const unavailableTemplateCount = computed(() => templates.value.filter((t) => !t.available).length);
const toggling = ref<number | string | null>(null);
/** 单行「立即运行」的提交闸：请求在途时按钮不能再点（连点会排出两条运行记录） */
const runningId = ref<number | string | null>(null);
/** 计费批 Q8=1：待我审批 + 每行审批意见/在途闸 */
const pending = ref<AutomationRunRow[]>([]);
const approvalNotes = reactive<Record<string, string>>({});
const approvalBusy = ref<number | string | null>(null);
/** 计费运营闭环 Q1：试运行（只读预估）在途闸 + 结果弹窗 */
const previewBusy = ref<number | string | null>(null);
const previewDialog = reactive({
  visible: false,
  loading: false,
  failed: false,
  data: null as AutomationBudgetPreview | null
});

const filters = [
  { key: 'ALL' as const, label: '全部' },
  { key: 'ENABLED' as const, label: '进行中' },
  { key: 'SUCCESS' as const, label: '已完成' },
  { key: 'PAUSED' as const, label: '已暂停' },
  { key: 'FAILED' as const, label: '失败' }
];

const perms = computed(() => userStore.permissions);
const allowed = computed(
  () => perms.value.includes('*:*:*') || (perms.value.includes('agentws:workspace:use') && perms.value.includes('smartdock:assistant:automation'))
);

const ownCount = computed(() => rows.value.filter((r) => r.builtin !== '1').length);
const maxPerUser = MAX_PER_USER;
const shown = computed(() => rows.value.filter((r) => matches(r, filter.value)));

/** 模块现在开没开：按模块目录现判（别的标签页刚开了模块，卡片不用等列表刷新就跟着变）；目录没读到时按开着算 */
const moduleOpen = moduleOpenOf(moduleStore);

/** 「下次」那一行 */
function lineOf(r: AutomationRow) {
  return scheduleLine(r, moduleOpen);
}

/** 「立即运行」的前置闸（模块还关着就禁用，title 写明去哪开） */
function runGate(r: AutomationRow) {
  return canRunNow(r, moduleOpen);
}

/** 状态徽标 */
function badgeOf(r: AutomationRow): { text: string; cls: string } {
  return badgeStateOf(r, moduleOpen);
}

/** 五筛选：口径与计数都在 pauseState（被模块挡住的算「已暂停」不算「进行中」） */
function matches(r: AutomationRow, key: string): boolean {
  return matchesAutomationFilter(
    r,
    key as 'ALL' | 'ENABLED' | 'SUCCESS' | 'PAUSED' | 'FAILED',
    moduleOpen
  );
}

function countOf(key: string): number {
  return rows.value.filter((r) => matches(r, key)).length;
}

function descOf(r: AutomationRow): string {
  if (r.builtin === '1') {
    return '每天 08:00 把还没交任务的人汇总，推给任务发布人。只能开关，不能改提示词。';
  }
  return r.prompt;
}

function toggleCreate() {
  if (ownCount.value >= MAX_PER_USER) {
    ElMessage.warning(`每人最多 ${MAX_PER_USER} 条自动化，先删掉一条再建`);
    return;
  }
  createOpen.value = !createOpen.value;
}

/** 点外面收起「创建新任务」下拉 */
function onDocClick(e: MouseEvent) {
  if (!(e.target as HTMLElement).closest?.('.create-drop')) {
    createOpen.value = false;
  }
}

/** 模板卡图标（ZCode 口径：单色线性图标，不再拿标题首字当图标） */
const TPL_ICON: Record<string, string> = { weekly: 'file', overdue: 'alarm', digest: 'clipboard', docsync: 'repeat' };
function tplIcon(key: string): string {
  return TPL_ICON[key] ?? 'file';
}

function templateTimeText(t: AutomationTemplate): string {
  if (t.scheduleType === 'DAILY') return `每天 ${t.scheduleTime}`;
  const names = ['一', '二', '三', '四', '五', '六', '日'];
  return `每周${t.weekdays.map((d) => names[d - 1]).join('、')} ${t.scheduleTime}`;
}

function goNew() {
  if (ownCount.value >= MAX_PER_USER) {
    ElMessage.warning(`每人最多 ${MAX_PER_USER} 条自动化，先删掉一条再建`);
    return;
  }
  router.push('/agent/automation/new');
}

function goTemplate(t: AutomationTemplate) {
  if (!t.available) {
    ElMessage.warning(t.disabledReason || '这个模板暂时用不了，请先开启依赖的业务模块');
    return;
  }
  if (ownCount.value >= MAX_PER_USER) {
    ElMessage.warning(`每人最多 ${MAX_PER_USER} 条自动化，先删掉一条再建`);
    return;
  }
  router.push({ path: '/agent/automation/new', query: { tpl: t.key } });
}

function jumpTemplates() {
  createOpen.value = false;
  document.getElementById('auto-templates')?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}

function openCard(r: AutomationRow) {
  if (!r.canEdit) return;
  router.push(`/agent/automation/${r.id}`);
}

async function loadTemplates() {
  templatesLoading.value = templates.value.length === 0;
  try {
    const res = (await listAutomationTemplates()) as unknown as { data?: unknown };
    const raw = res?.data;
    templates.value = normalizeAutomationTemplates(raw);
    templatesFromFallback.value = !Array.isArray(raw) || raw.length === 0;
  } catch {
    templates.value = normalizeAutomationTemplates(AUTOMATION_TEMPLATES);
    templatesFromFallback.value = true;
  } finally {
    templatesLoading.value = false;
  }
}

/** 一键开启模块后重读模板可用性（当前项变可用，不用整页刷新） */
async function onTemplatesEnabled() {
  await loadTemplates();
}

/** silent=true 用于轮询：只换数据，不把整块卡片区换成「正在读取自动化…」 */
async function load(silent = false) {
  if (!silent) {
    loading.value = true;
    failed.value = false;
  }
  const listRes = await Promise.allSettled([listAutomations(), listPendingApprovals()]);
  // 批A三审 P2：开关/立即跑在途时丢弃本帧快照——10s 轮询的旧响应晚落地会把刚点的新状态盖回去
  const busy = toggling.value != null || runningId.value != null || approvalBusy.value != null;
  if (listRes[1].status === 'fulfilled') {
    pending.value = (((listRes[1].value as unknown as { data?: AutomationRunRow[] })?.data ?? []) as AutomationRunRow[]);
  }
  if (listRes[0].status === 'fulfilled' && !busy) {
    rows.value = ((listRes[0].value as unknown as { data?: AutomationRow[] })?.data ?? []) as AutomationRow[];
  } else if (listRes[0].status === 'fulfilled' && busy && !silent) {
    loading.value = false;
    return; // 在途动作自己会回填行数据，这里不覆盖
  } else if (!silent) {
    failed.value = true;
    rows.value = [];
  }
  loading.value = false;
}

async function reload() {
  await load();
}

async function onToggle(row: AutomationRow, enabled: boolean) {
  toggling.value = row.id;
  try {
    const res =
      row.builtin === '1'
        ? await toggleBuiltinAutomation(enabled)
        : await toggleAutomation(row.id, enabled);
    const next = (res as unknown as { data?: AutomationRow })?.data;
    if (next) {
      const idx = rows.value.findIndex((r) => String(r.id) === String(row.id));
      if (idx >= 0) rows.value[idx] = next;
    }
    ElMessage.success(enabled ? '已开启' : '已暂停');
  } catch {
    // 错误 toast 由 request 拦截器统一弹
  } finally {
    toggling.value = null;
  }
}

/** 计费运营闭环 Q1：试运行——只读预算预演，不调用模型、不扣费、不写运行记录 */
async function onPreview(row: AutomationRow) {
  if (previewBusy.value != null) return;
  previewBusy.value = row.id;
  previewDialog.visible = true;
  previewDialog.loading = true;
  previewDialog.failed = false;
  previewDialog.data = null;
  try {
    const res = await previewAutomationBudget(row.id);
    previewDialog.data = (res as unknown as { data?: AutomationBudgetPreview })?.data ?? null;
    if (!previewDialog.data) previewDialog.failed = true;
  } catch {
    previewDialog.failed = true;
  } finally {
    previewDialog.loading = false;
    previewBusy.value = null;
  }
}

async function onRun(row: AutomationRow) {
  // 平台转向 STEP 3：引用的模块还关着——按钮已禁用，这里是键盘 / 脚本触发的兜底
  const gate = runGate(row);
  if (!gate.ok) {
    ElMessage.warning(gate.reason);
    return;
  }
  if (runningId.value != null) return;
  runningId.value = row.id;
  try {
    await runAutomation(row.id);
    ElMessage.success('已提交，跑完会发站内通知');
    await load(true);
    startPoll();
  } catch {
    // 409/错误提示由拦截器弹
  } finally {
    runningId.value = null;
  }
}

async function onDelete(row: AutomationRow) {
  try {
    await ElMessageBox.confirm(
      `删除「${row.title}」？删除后不再到点运行，已有的运行记录也一并隐藏。`,
      '删除自动化',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  try {
    await deleteAutomation(row.id);
    ElMessage.success('已删除');
    await load();
  } catch {
    // 拦截器统一提示
  }
}

/** 计费批 Q8=1：审批通过——后端重新提交执行（这一次跳过预算闸） */
async function onApprove(r: AutomationRunRow) {
  if (approvalBusy.value != null) return;
  approvalBusy.value = r.id;
  try {
    await approveAutomationRun(r.id, approvalNotes[String(r.id)] || undefined);
    ElMessage.success('已通过，这次运行已重新提交');
    await load(true);
    startPoll();
  } catch {
    // 409/403 由拦截器统一提示
  } finally {
    approvalBusy.value = null;
  }
}

/** 计费批 Q8=1：审批拒绝——这次不跑（不扣费） */
async function onReject(r: AutomationRunRow) {
  if (approvalBusy.value != null) return;
  approvalBusy.value = r.id;
  try {
    await rejectAutomationRun(r.id, approvalNotes[String(r.id)] || undefined);
    ElMessage.success('已拒绝，这次不会运行');
    await load(true);
  } catch {
    // 拦截器统一提示
  } finally {
    approvalBusy.value = null;
  }
}

let pollTimer: ReturnType<typeof setInterval> | null = null;
/** 模块刚重开、后端每分钟一次的扫描还没清掉暂停标记：这段时间继续静默刷，直到卡片恢复「下次 …」 */
function waitingResume(): boolean {
  return rows.value.some((r) => resumePending(r, moduleOpen));
}
function startPoll() {
  if (pollTimer) return;
  pollTimer = setInterval(async () => {
    // 静默刷：先刷再判，跑完的那一 tick 也要把状态与次数带回来，
    // 但不要把卡片区整块换成「正在读取自动化…」（否则按钮每 10 秒消失一次）
    await load(true);
    if (!rows.value.some((r) => r.lastStatus === 'RUNNING') && !waitingResume()) stopPoll();
  }, 10000);
}
function stopPoll() {
  if (pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
}

// 平台转向 STEP 3：模块开关后重读列表（哪个模块开没开会改变卡片的暂停说明与筛选归档）
useOnModuleChange(() => {
  void load(true);
  void loadTemplates();
});

onMounted(async () => {
  document.addEventListener('click', onDocClick);
  if (!allowed.value) {
    router.replace('/403');
    return;
  }
  // 卡片的暂停说明靠模块目录现判；进页面时目录还没读到（接口慢 / 失败过）就再拉一次，读到后卡片自动改口
  if (!moduleStore.loaded) void moduleStore.fetch();
  await Promise.all([load(), loadTemplates()]);
  // 有「模块已重开、等扫描清暂停」的行时持续静默刷；否则只刷一轮（与原行为一致）
  startPoll();
});

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick);
  stopPoll();
});
onUnmounted(stopPoll);
</script>

<style lang="scss" scoped>
@use '@/assets/styles/dcs-agent-automation.scss';

.tpl-guide {
  margin-top: 10px;
}
.tpl-fallback {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--mut);
}
.tpl-card.is-unavailable {
  background: var(--well);
}
.tpl-card.is-unavailable:hover {
  border-color: var(--bd);
}
.tpl-card.is-unavailable .tpl-body b,
.tpl-card.is-unavailable .tpl-time {
  color: var(--mut);
}
.tpl-reason {
  font-size: 12px;
  line-height: 17px;
  color: var(--mut);
}
</style>
