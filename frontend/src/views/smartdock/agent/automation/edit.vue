<template>
  <div v-if="allowed" class="auto-ws">
    <main class="auto-main">
      <!-- 批 A Q3/Q4：不出面包屑、不出「返回」——这块本来就渲染在工作台主区里，浏览器后退回列表 -->
      <div class="auto-head">
        <div>
          <h1>{{ isNew ? '新建自动化' : row?.title || '编辑自动化' }}</h1>
          <p>{{ isNew ? '建好后到点会自动跑' : `已跑 ${row?.runCount ?? 0} 次 · 成功 ${row?.successCount ?? 0} 次` }}</p>
        </div>
      </div>

      <!-- Q4 案1：设置 / 历史 两个页签——历史从 320px 窄栏抬成整页视野 -->
      <div class="ag-tabs" role="tablist" aria-label="自动化详情">
        <button type="button" role="tab" :aria-selected="tab === 'set'" :class="{ on: tab === 'set' }" @click="tab = 'set'">设置</button>
        <button
          type="button"
          role="tab"
          :aria-selected="tab === 'hist'"
          :class="{ on: tab === 'hist' }"
          :disabled="isNew"
          :title="isNew ? '创建并跑过之后，这里能看到每次的结果' : undefined"
          @click="tab = 'hist'"
        >历史</button>
      </div>

      <div v-if="!isNew && loading" class="auto-empty">正在读取…</div>
      <div v-else-if="!isNew && failed" class="auto-empty">
        <b>这条自动化没读出来</b>
        <p>它可能已被删除，或你没有查看权限。</p>
        <button class="btn-ghost" type="button" @click="goList">返回列表</button>
      </div>

      <!-- ============ 设置页签：任务标题 / 调度 / 指令 三段（+外部工具，能力不倒退） ============ -->
      <section v-else-if="tab === 'set'" class="edit-card" aria-label="自动化设置" :inert="isNew && saving">
        <div class="field">
          <label for="auto-title">任务标题</label>
          <el-input id="auto-title" v-model="form.title" maxlength="60" show-word-limit placeholder="例如：每天 9 点的工作摘要" />
        </div>

        <div class="field">
          <label for="auto-time">调度</label>
          <div class="sched-row">
            <el-select
              id="auto-schedule-type"
              v-model="form.scheduleType"
              aria-label="多久跑一次"
              style="width: 140px"
            >
              <el-option v-for="opt in SCHEDULE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
            <template v-if="isIntervalType(form.scheduleType)">
              <span class="field-hint" style="margin: 0">间隔</span>
              <el-input-number
                v-model="form.scheduleInterval"
                :min="INTERVAL_MIN"
                :max="INTERVAL_MAX"
                :step="1"
                :precision="0"
                controls-position="right"
                aria-label="间隔"
                style="width: 110px"
              />
              <span class="field-hint" style="margin: 0">{{ unitLabelOf(form.scheduleType) }}</span>
            </template>
            <!-- id/aria-label 会透传到内层 input（EP 的 picker 是 inheritAttrs:false + v-bind="attrs"） -->
            <el-time-picker
              id="auto-time"
              v-model="form.scheduleTime"
              format="HH:mm"
              value-format="HH:mm"
              :clearable="false"
              aria-label="运行时间"
              placeholder="09:00"
              style="width: 116px"
            />
            <span class="field-hint" style="margin: 0">北京时间</span>
          </div>
          <p class="field-hint" style="margin-top: 6px">可选：每 N 分钟 / 小时 / 天 / 周 / 月 / 年（N 填 1–200）</p>
          <div v-if="supportsWeekdays(form.scheduleType)" class="day-chips" style="margin-top: 10px">
            <button
              v-for="d in week"
              :key="d.value"
              class="day-chip"
              :class="{ on: form.weekdays.includes(d.value) }"
              type="button"
              :aria-pressed="form.weekdays.includes(d.value)"
              @click="toggleDay(d.value)"
            >
              {{ d.label }}
            </button>
          </div>
          <div class="preview-box">
            <template v-if="preview.length">
              <b>接下来 {{ preview.length }} 次：</b>
              <!-- 一条一个 nowrap，换行只发生在日期之间，不把「2026-11-10 09:00」劈成两半 -->
              <span class="pv-times">
                <span v-for="t in preview" :key="t" class="pv-time">{{ t }}</span>
              </span>
            </template>
            <template v-else>选好时间后这里会列出接下来 5 次。</template>
          </div>
        </div>

        <div class="field">
          <label for="auto-prompt">指令</label>
          <el-input
            id="auto-prompt"
            v-model="form.prompt"
            type="textarea"
            :rows="7"
            maxlength="2000"
            show-word-limit
            placeholder="写一句人话，例如：把昨天的工作进展和今天的重点整理成摘要。"
          />
          <p class="field-hint">到点后模型会自己挑合适的技能和只读工具，不执行写操作。</p>
        </div>

        <div class="field">
          <label>能用的外部工具</label>
          <p class="field-hint">
            默认一个都不挂；勾上才挂，而且只挂只读服务。挂了外部工具的自动化，运行失败不会被连续失败自动停用（外部服务抖动不算你的错）。
          </p>
          <div v-if="mcpOptions.length" class="mcp-picks">
            <label
              v-for="m in mcpOptions"
              :key="m.serverName"
              class="mcp-pick"
              :class="{ on: form.mcpServers.includes(m.serverName) }"
            >
              <input
                type="checkbox"
                :checked="form.mcpServers.includes(m.serverName)"
                @change="toggleMcp(m.serverName)"
              />
              <span class="mcp-pick-n">{{ m.displayName }}</span>
              <span class="mcp-pick-st">{{ m.statusText }}</span>
              <span class="mcp-pick-d">{{ m.tools.length ? m.tools.join('、') : '还没调用过，工具名用过才出现' }}</span>
            </label>
          </div>
          <p v-else-if="mcpFailed" class="field-hint">
            外部服务清单没加载出来（网络或权限问题），<button class="mcp-retry" type="button" @click="loadMcpOptions">重试</button>
          </p>
          <p v-else class="field-hint">平台还没有开放只读外部服务。</p>
        </div>

        <!-- 计费批 Q8=1：子预算 + 审批人（超预算不跑，等人确认）；Q4-1 计费关闭时不估算预算 -->
        <div class="field">
          <label>预算与审批（可选）</label>
          <template v-if="billingOff">
            <p class="field-hint">{{ BILLING_OFF_BUDGET_TEXT }}</p>
          </template>
          <template v-else>
            <p class="field-hint">
              按积分计（1 积分 = 1 分钱）；钱包扣费按 1 元 = 100 积分折算进预算。不填 = 不限，但仍受租户总池约束。
              超预算时这次运行先停住等审批人确认；没指定审批人则直接拦下这次运行。
            </p>
            <div class="budget-row">
              <span class="budget-k">每周最多</span>
              <el-input-number
                v-model="form.budgetWeeklyCredits"
                :min="0"
                :step="100"
                :precision="0"
                controls-position="right"
                placeholder="不限"
                style="width: 150px"
              />
              <span class="budget-u">积分</span>
              <span class="budget-k">单次最多</span>
              <el-input-number
                v-model="form.budgetPerRunCredits"
                :min="0"
                :step="100"
                :precision="0"
                controls-position="right"
                placeholder="不限"
                style="width: 150px"
              />
              <span class="budget-u">积分</span>
            </div>
            <div class="budget-row">
              <span class="budget-k">超预算审批人</span>
              <el-select
                v-model="form.approverUserId"
                filterable
                remote
                clearable
                :remote-method="searchApprovers"
                :loading="approverLoading"
                placeholder="不指定 = 超预算直接拦"
                style="width: 260px"
              >
                <el-option v-for="u in approverOptions" :key="u.userId" :label="u.nickName" :value="u.userId" />
              </el-select>
            </div>
            <p v-if="budgetInvalidHint" class="field-hint budget-warn">{{ budgetInvalidHint }}</p>
            <p v-if="!billingOff && row?.weeklyUsedCredits != null" class="field-hint">
              本周已用 {{ row.weeklyUsedCredits }} 积分（按实际扣费折算）
            </p>
          </template>
        </div>

        <div class="edit-actions">
          <button class="btn-primary" type="button" :disabled="saving || !valid" @click="save">
            {{ saving ? '保存中…' : isNew ? '创建' : '保存修改' }}
          </button>
          <!-- 按钮置灰时得说清缺什么，否则用户只看到一个点不动的按钮 -->
          <span v-if="invalidHint" class="edit-hint">{{ invalidHint }}</span>
          <button v-if="!isNew" class="btn-ghost" type="button" :disabled="previewBusy" @click="onPreview">
            {{ previewBusy ? '估算中…' : '试运行' }}
          </button>
          <button v-if="!isNew" class="btn-ghost" type="button" :disabled="running" @click="runNow">
            {{ running ? '已提交…' : '立即运行一次' }}
          </button>
          <span class="sp"></span>
          <button v-if="!isNew" class="btn-ghost btn-danger" type="button" @click="remove">删除</button>
          <button class="btn-ghost" type="button" @click="goList">返回</button>
        </div>
        <!-- Q4 案1：底部只读说明——当前用哪个模型、只读工具、不执行写操作；不在这里换模型
             （避免和会话级模型选择打架）。模型名 = model-choice 真值，拉不到就写「按租户配置」。 -->
        <p class="model-line">模型 {{ modelName || '按租户配置' }} · 只读工具 · 不执行写操作</p>
        <p class="edit-footnote">失败不自动重试；连续 3 次失败会自动停用，改好再手动打开。每人最多 5 条。</p>
      </section>

      <!-- ============ 历史页签：这条任务跑过的每一次（时间/结果/耗时/失败原因/跳会话） ============ -->
      <section v-else-if="tab === 'hist'" class="hist-page" aria-label="运行历史">
        <div v-if="runs.length === 0" class="auto-empty">还没跑过。开启后到点会在这里留痕。</div>
        <div v-else class="run-list">
          <div v-for="r in runs" :key="r.id" class="hist-full-row">
            <div class="hf-when">
              <span class="run-time">{{ r.scheduledFor }}</span>
              <span v-if="r.triggerType === 'MANUAL'" class="hf-manual">手动</span>
            </div>
            <span class="run-status" :class="statusTone(r.status)" :title="r.status === 'MISSED' ? '服务当时停了超过 6 小时，这一次没跑' : undefined">
              {{ statusText(r.status) }}
            </span>
            <span v-if="r.status === 'SUCCESS' && r.durationMs != null" class="run-time">{{ durationText(r.durationMs) }}</span>
            <span v-else class="run-time hf-dash">—</span>
            <span class="hf-reason">
              <template v-if="r.status === 'FAILED' && r.error">{{ r.error }}</template>
              <template v-else-if="r.summary">{{ r.summary }}</template>
            </span>
            <!-- 失败在建会话之前时 conversationId 为空，threadId 也指不到东西 -->
            <button v-if="r.threadId && r.conversationId != null" class="run-link" type="button" @click="openThread(r.threadId)">
              查看会话
            </button>
          </div>
        </div>
        <div class="hist-bar">
          <span class="edit-hint">最多显示最近 20 次；导出最多 5,000 行（带扣费来源）</span>
          <button class="btn-ghost" type="button" :disabled="exporting" @click="exportRuns">
            {{ exporting ? '导出中…' : '导出 CSV' }}
          </button>
        </div>
      </section>
    </main>
    <!-- 计费运营闭环 Q1：详情页也能试运行（只读预算预演，不执行） -->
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
 * 自动化新建/编辑（批 A Q4 · 2026-11-14 拍板案1）：「设置 / 历史」两个页签。
 * 设置=任务标题/调度/指令三段（外部工具保留——能力不倒退）+底部只读模型行；
 * 历史=这条任务跑过的每一次（时间/结果/耗时/失败原因/跳会话，最近 20 条，
 * 沿用既有 GET /automations/{id}/runs，本批不加分页不动后端）。
 * 渲染在工作台主区槽内（Q3），不出面包屑；?tpl= 携带模板 key 预填（列表页模板四卡入口）。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { useUserStore } from '@/store/modules/user';
import { getAssistantModelChoice } from '@/api/smartdock/assistant';
import {
  createAutomation,
  deleteAutomation,
  exportAutomationRuns,
  getAutomation,
  listAutomationApprovers,
  listAutomationRuns,
  listAutomations,
  previewAutomationBudget,
  previewSchedule,
  runAutomation,
  updateAutomation,
  type AutomationApprover,
  type AutomationBudgetPreview,
  type AutomationPayload,
  type AutomationRow,
  type AutomationRunRow
} from '@/api/smartdock/assistant/automation';
import { listAssistantMcpMembers, type AssistantMcpMemberRow } from '@/api/smartdock/assistant';
import { AUTOMATION_TEMPLATES, templateByKey } from './templates';
import { BILLING_OFF_BUDGET_TEXT, isBillingOff } from './budgetState';
import BudgetPreviewDialog from './BudgetPreviewDialog.vue';
import {
  INTERVAL_MAX,
  INTERVAL_MIN,
  SCHEDULE_OPTIONS,
  intervalError,
  isIntervalType,
  scheduleFromRow,
  supportsWeekdays,
  toSchedulePayload,
  unitLabelOf,
  type ScheduleKind
} from './scheduleForm';

const route = useRoute();
const router = useRouter();
const userStore = useUserStore();

const MAX_PER_USER = 5;

const week = [
  { label: '一', value: 1 },
  { label: '二', value: 2 },
  { label: '三', value: 3 },
  { label: '四', value: 4 },
  { label: '五', value: 5 },
  { label: '六', value: 6 },
  { label: '日', value: 7 }
];

const id = computed(() => String(route.params.id ?? 'new'));
const isNew = computed(() => id.value === 'new');
const tab = ref<'set' | 'hist'>('set');
/** Q1：试运行预演（与列表行共用弹窗组件） */
const previewBusy = ref(false);
const previewDialog = reactive({
  visible: false,
  loading: false,
  failed: false,
  data: null as AutomationBudgetPreview | null
});
/** Q4-1：计费关闭时预算区只给提示，不展示/编辑假 0 的预算数字（缺字段按开着算） */
const billingOff = ref(false);

const emptyForm = () => ({
  title: '',
  prompt: '',
  scheduleType: 'DAILY' as ScheduleKind,
  scheduleTime: '09:00',
  scheduleInterval: 1 as number | null,
  weekdays: [1] as number[],
  /** 只读外部服务白名单（默认空=一个不挂；题3 乙 三条硬规矩①） */
  mcpServers: [] as string[],
  /** 计费批 Q8=1：子预算（积分；null=不限）与超预算审批人 */
  budgetWeeklyCredits: null as number | null,
  budgetPerRunCredits: null as number | null,
  approverUserId: null as number | string | null
});
const form = reactive(emptyForm());
// 同一编辑组件会被复用。一次加载对应一代，即使 A → B → A 也不能接收第一次 A 的回包。
let generation = 0;
let savedForm = '';
let confirming = false;
async function confirmSwitch() {
  if (!savedForm || JSON.stringify(form) === savedForm) return true;
  if (confirming) return false;
  confirming = true;
  try {
    await ElMessageBox.confirm('切换后未保存的修改会丢失。', '放弃修改并切换？', {
      cancelButtonText: '留在这里',
      confirmButtonText: '放弃修改并切换',
      autofocus: false,
      type: 'warning',
      closeOnHashChange: false
    });
    return true;
  } catch {
    return false;
  } finally {
    confirming = false;
  }
}

onBeforeRouteLeave(confirmSwitch);
onBeforeRouteUpdate((to, from) => {
  if (to.params.id !== from.params.id || (to.params.id === 'new' && to.query.tpl !== from.query.tpl)) return confirmSwitch();
});

/** 计费批 Q8=1：审批人候选（本租户同事） */
const approverOptions = ref<AutomationApprover[]>([]);
const approverLoading = ref(false);
async function searchApprovers(keyword: string) {
  const current = generation;
  approverLoading.value = true;
  try {
    const res = (await listAutomationApprovers(keyword)) as unknown as { data?: AutomationApprover[] };
    if (current === generation) approverOptions.value = res?.data ?? [];
  } catch {
    // 拉不到不影响保存（保存时后端校验审批人是否本单位）
  } finally {
    if (current === generation) approverLoading.value = false;
  }
}
const mcpOptions = ref<AssistantMcpMemberRow[]>([]);
/** 三审 P2：清单加载失败不能伪装成「平台没有服务」——分开记，文案各说各的 */
const mcpFailed = ref(false);
function toggleMcp(name: string) {
  const i = form.mcpServers.indexOf(name);
  if (i >= 0) form.mcpServers.splice(i, 1);
  else form.mcpServers.push(name);
}

/** Q4 底部只读模型行：真值来自 model-choice（默认模型名）；拉不到就说「按租户配置」，不编名字 */
const modelName = ref('');
async function loadModelName() {
  try {
    const res = (await getAssistantModelChoice()) as unknown as { data?: { defaultModelName?: string } };
    modelName.value = (res?.data?.defaultModelName ?? '').trim();
  } catch {
    modelName.value = '';
  }
}

const row = ref<AutomationRow | null>(null);
const runs = ref<AutomationRunRow[]>([]);
const preview = ref<string[]>([]);
const loading = ref(false);
const failed = ref(false);
const saving = ref(false);
const running = ref(false);
/** 计费批 Q9：运行记录导出在途闸 */
const exporting = ref(false);

const perms = computed(() => userStore.permissions);
/** 三审 P2：运行侧对「管理员限定」服务会直接跳过（McpPilotService 按角色闸），
 *  成员勾了也永远挂不上——列表里直接不给他看，别让用户存一条永远不生效的勾选。
 *  判定与设置页 isAdminLevel 同口径（权限串优先，角色名兜底），避免只认 superadmin 误伤租户管理员 */
const isAdminUser = computed(
  () =>
    perms.value.includes('*:*:*') ||
    perms.value.includes('smartdock:assistant:config') ||
    perms.value.includes('smartdock:assistant:audit:query') ||
    userStore.roles.includes('superadmin') ||
    userStore.roles.includes('admin')
);
const allowed = computed(
  () => perms.value.includes('*:*:*') || (perms.value.includes('agentws:workspace:use') && perms.value.includes('smartdock:assistant:automation'))
);

const valid = computed(() => !invalidHint.value);

/** 置灰原因（按钮旁边直接写出来，不让人猜） */
const invalidHint = computed(() => {
  if (!form.title.trim()) return '先起个名字';
  if (!form.prompt.trim()) return '写一句要它做什么';
  if (!form.scheduleTime) return '选一个运行时间';
  if (isIntervalType(form.scheduleType)) {
    const intervalErr = intervalError(form.scheduleInterval);
    if (intervalErr) return intervalErr;
  }
  if (supportsWeekdays(form.scheduleType) && form.weekdays.length === 0) return '至少选一天';
  if (budgetInvalidHint.value) return budgetInvalidHint.value;
  return '';
});
/** 计费批 Q8=1：设了审批人却没预算 = 无效配置（审批永远不会触发）；计费关闭时不校验预算 */
const budgetInvalidHint = computed(() => {
  if (billingOff.value) return '';
  if (form.approverUserId != null && !(Number(form.budgetWeeklyCredits ?? 0) > 0) && !(Number(form.budgetPerRunCredits ?? 0) > 0)) {
    return '设了审批人，就要至少设一个预算（每周 / 单次）';
  }
  return '';
});

function toggleDay(d: number) {
  const i = form.weekdays.indexOf(d);
  if (i >= 0) form.weekdays.splice(i, 1);
  else form.weekdays.push(d);
}

const ready = computed(() => allowed.value && !loading.value && !failed.value && (isNew.value || String(row.value?.id) === id.value));
let previewTimer: ReturnType<typeof setTimeout> | null = null;
let previewRequest = 0;
function schedulePreview() {
  const request = ++previewRequest;
  if (previewTimer) clearTimeout(previewTimer);
  if (!ready.value) return;
  previewTimer = setTimeout(async () => {
    if (!form.scheduleTime) {
      preview.value = [];
      return;
    }
    if (isIntervalType(form.scheduleType) && intervalError(form.scheduleInterval) !== '') {
      preview.value = [];
      return;
    }
    if (supportsWeekdays(form.scheduleType) && form.weekdays.length === 0) {
      preview.value = [];
      return;
    }
    try {
      const params = toSchedulePayload({
        scheduleType: form.scheduleType,
        scheduleTime: form.scheduleTime,
        weekdays: form.weekdays,
        scheduleInterval: form.scheduleInterval
      });
      // 编辑页带上 id：调度没改时后端沿用它原来的节奏锚点日，预览与保存后一致（每 N 天 / 周 / 月 / 年）
      const res = await previewSchedule({ ...params, id: isNew.value ? undefined : id.value });
      if (request === previewRequest) preview.value = (res as unknown as { data?: string[] })?.data ?? [];
    } catch {
      if (request === previewRequest) preview.value = [];
    }
  }, 250);
}

watch(() => [form.scheduleType, form.scheduleTime, form.weekdays.join(','), form.scheduleInterval], schedulePreview);

function statusText(s: string): string {
  if (s === 'SUCCESS') return '成功';
  if (s === 'FAILED') return '失败';
  if (s === 'MISSED') return '错过';
  if (s === 'RUNNING') return '运行中';
  if (s === 'PENDING_APPROVAL') return '待审批';
  if (s === 'REJECTED') return '已拒绝';
  return s;
}
function statusTone(s: string): string {
  if (s === 'SUCCESS') return 'ok';
  if (s === 'FAILED') return 'bad';
  if (s === 'MISSED') return 'warn';
  if (s === 'RUNNING') return 'live';
  if (s === 'PENDING_APPROVAL') return 'warn';
  if (s === 'REJECTED') return 'bad';
  return '';
}
function durationText(ms: number): string {
  if (ms < 1000) return `${ms}ms`;
  const s = Math.round(ms / 1000);
  if (s < 60) return `${s}s`;
  return `${Math.floor(s / 60)}m${String(s % 60).padStart(2, '0')}s`;
}

/** 只读外部服务选项：只留只读、未停用的行——可写服务永不进自动化；
 *  管理员限定行对非管理员不展示（运行侧会跳过，勾了也是空勾） */
async function loadMcpOptions() {
  try {
    const res = (await listAssistantMcpMembers()) as unknown as { data?: AssistantMcpMemberRow[] };
    mcpOptions.value = (res?.data ?? []).filter(
      (m) => m.readOnly === '1' && m.status !== 'off' && (isAdminUser.value || m.whoCanUse !== '管理员')
    );
    mcpFailed.value = false;
  } catch {
    mcpOptions.value = [];
    mcpFailed.value = true;
  }
}

function goList() {
  router.push('/agent/automation');
}

function openThread(threadId: string | null) {
  if (!threadId) return;
  router.push({ path: '/agent', query: { thread: threadId } });
}

/** 批 A Q3 + Q5：模板预填——/agent/automation/new?tpl=weekly 带 title/prompt/调度进表单。
 *  模板用平台通用静态目录（不依赖旧后端任务 demo 模板接口）。 */
function applyTemplate() {
  const key = route.query.tpl;
  if (!key) return;
  const tpl = templateByKey(key, AUTOMATION_TEMPLATES);
  if (!tpl) return;
  form.title = tpl.title;
  form.prompt = tpl.prompt;
  form.scheduleType = tpl.scheduleType;
  form.scheduleTime = tpl.scheduleTime;
  form.scheduleInterval = 1;
  if (tpl.scheduleType === 'WEEKLY' && tpl.weekdays.length) {
    form.weekdays = [...tpl.weekdays];
  }
}

function invalidate() {
  generation++;
  previewRequest++;
  if (previewTimer) clearTimeout(previewTimer);
  stopPoll();
}

async function load() {
  invalidate();
  const current = generation;
  loading.value = !isNew.value;
  failed.value = saving.value = running.value = exporting.value = previewBusy.value = false;
  previewDialog.visible = false;
  previewDialog.data = null;
  tab.value = 'set';
  row.value = null;
  runs.value = [];
  preview.value = [];
  savedForm = '';
  Object.assign(form, emptyForm());
  billingOff.value = false;
  approverOptions.value = [];
  void searchApprovers('');
  if (isNew.value) {
    applyTemplate();
    savedForm = JSON.stringify(form);
    schedulePreview();
    await checkQuota(current);
    return;
  }
  try {
    const res = await getAutomation(id.value);
    if (current !== generation) return;
    const data = (res as unknown as { data?: AutomationRow })?.data;
    if (!data || String(data.id) !== id.value) throw new Error('unexpected automation');
    if (data.builtin === '1') {
      ElMessage.info(data.canToggle ? '内置项只能开关，不能编辑' : '内置项由管理员开关，不能编辑');
      goList();
      return;
    }
    if (!data.canEdit) throw new Error('cannot edit automation');
    row.value = data;
    billingOff.value = isBillingOff(data);
    form.title = data.title;
    form.prompt = data.prompt;
    const sched = scheduleFromRow(data);
    form.scheduleType = sched.scheduleType;
    form.scheduleTime = sched.scheduleTime;
    form.scheduleInterval = sched.scheduleInterval;
    form.weekdays = sched.weekdays;
    form.mcpServers = (data.mcpServers || '')
      .split(',')
      .map((v) => v.trim())
      .filter(Boolean);
    form.budgetWeeklyCredits = data.budgetWeeklyCredits ?? null;
    form.budgetPerRunCredits = data.budgetPerRunCredits ?? null;
    form.approverUserId = data.approverUserId ?? null;
    if (data.approverUserId != null && data.approverName) {
      approverOptions.value = [
        { userId: data.approverUserId, nickName: data.approverName, userName: '' }
      ];
    }
    await loadRuns();
    if (current !== generation) return;
    savedForm = JSON.stringify(form);
    if (runs.value.some((r) => r.status === 'RUNNING')) {
      tab.value = 'hist';
      startPoll();
    }
  } catch {
    if (current === generation) failed.value = true;
  } finally {
    if (current === generation) {
      loading.value = false;
      schedulePreview();
    }
  }
}

/**
 * 上限预检：直接打开 /agent/automation/new 会绕过列表页的按钮置灰。
 * 读不到就交给服务端兜底（保存时返回 400 并提示），这里不挡人。
 */
async function checkQuota(current: number) {
  try {
    const res = await listAutomations();
    if (current !== generation) return;
    const list = ((res as unknown as { data?: AutomationRow[] })?.data ?? []) as AutomationRow[];
    // Q4-1：新建页没有单条 AutomationVo，从列表行上取同一租户下发的 billingEnabled（取不到按开着算）
    const flag = list.find((r) => typeof r.billingEnabled === 'boolean');
    billingOff.value = isBillingOff(flag);
    if (list.filter((r) => r.builtin !== '1').length >= MAX_PER_USER) {
      ElMessage.warning(`每人最多 ${MAX_PER_USER} 条自动化，先删掉一条再建`);
      goList();
    }
  } catch {
    // 交给服务端校验
  }
}

async function loadRuns() {
  if (isNew.value) return;
  const current = generation;
  const res = await listAutomationRuns(id.value, 20);
  if (current === generation) runs.value = (res as unknown as { data?: AutomationRunRow[] })?.data ?? [];
}

async function save() {
  if (!ready.value || !valid.value || saving.value) return;
  const current = generation;
  const submitted = JSON.stringify(form);
  saving.value = true;
  const schedule = toSchedulePayload({
    scheduleType: form.scheduleType,
    scheduleTime: form.scheduleTime,
    weekdays: form.weekdays,
    scheduleInterval: form.scheduleInterval
  });
  const payload: AutomationPayload = {
    title: form.title.trim(),
    prompt: form.prompt.trim(),
    ...schedule,
    // 只读外部服务：没勾就传空串（后端清洗成 null，与默认不挂一致）
    mcpServers: form.mcpServers.length ? form.mcpServers.join(',') : '',
    // 计费批 Q8=1：预算（null=不限）与审批人（null=不审批）
    budgetWeeklyCredits: Number(form.budgetWeeklyCredits ?? 0) > 0 ? Number(form.budgetWeeklyCredits) : null,
    budgetPerRunCredits: Number(form.budgetPerRunCredits ?? 0) > 0 ? Number(form.budgetPerRunCredits) : null,
    approverUserId: form.approverUserId ?? null
  };
  try {
    const res = isNew.value ? await createAutomation(payload) : await updateAutomation(id.value, payload);
    if (current !== generation) return;
    const data = (res as unknown as { data?: AutomationRow })?.data;
    savedForm = submitted;
    ElMessage.success(isNew.value ? '已创建，到点会自动跑' : '已保存');
    if (isNew.value && data?.id != null) {
      await router.replace({ path: `/agent/automation/${data.id}` });
    } else if (data && String(data.id) === id.value) {
      row.value = data;
    }
  } catch {
    // 拦截器统一提示
  } finally {
    if (current === generation) saving.value = false;
  }
}

/** Q1：只读预算预演——不调用模型、不扣费、不写运行记录 */
async function onPreview() {
  if (!ready.value || isNew.value || previewBusy.value) return;
  const current = generation;
  previewBusy.value = true;
  previewDialog.visible = true;
  previewDialog.loading = true;
  previewDialog.failed = false;
  previewDialog.data = null;
  try {
    const res = await previewAutomationBudget(id.value);
    if (current !== generation) return;
    previewDialog.data = (res as unknown as { data?: AutomationBudgetPreview })?.data ?? null;
    if (!previewDialog.data) previewDialog.failed = true;
  } catch {
    if (current === generation) previewDialog.failed = true;
  } finally {
    if (current === generation) {
      previewDialog.loading = false;
      previewBusy.value = false;
    }
  }
}

async function runNow() {
  if (!ready.value || isNew.value || running.value) return;
  const current = generation;
  running.value = true;
  try {
    await runAutomation(id.value);
    if (current !== generation) return;
    ElMessage.success('已开始运行，跑完会发站内通知');
    await loadRuns();
    if (current !== generation) return;
    tab.value = 'hist';
    startPoll();
  } catch {
    // 拦截器统一提示
  } finally {
    if (current === generation) running.value = false;
  }
}

/**
 * 运行中每 5s 刷一次历史；跑完自动停并回读一次计数。
 * 只回读 runCount/successCount，不碰表单——用户可能正在改提示词。
 */
let pollTimer: ReturnType<typeof setInterval> | null = null;
let pollFails = 0;
function startPoll() {
  if (pollTimer) return;
  pollFails = 0;
  const current = generation;
  pollTimer = setInterval(async () => {
    // 批A三审 P1：loadRuns 没 try/catch——一次 5xx 就是每 5s 一个未处理 rejection；
    // 连错 3 次直接停轮询（页面还有手动刷新），别无限打
    try {
      await loadRuns();
      if (current !== generation) return;
      pollFails = 0;
    } catch {
      if (current !== generation) return;
      if (++pollFails >= 3) {
        stopPoll();
        return;
      }
      return;
    }
    if (runs.value.some((r) => r.status === 'RUNNING')) return;
    stopPoll();
    if (isNew.value) return;
    try {
      const res = await getAutomation(id.value);
      const data = (res as unknown as { data?: AutomationRow })?.data;
      if (current === generation && row.value && data && String(data.id) === id.value) {
        row.value.runCount = data.runCount;
        row.value.successCount = data.successCount;
      }
    } catch {
      // 计数刷新失败不影响页面
    }
  }, 5000);
}
function stopPoll() {
  if (pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
}

async function remove() {
  if (!ready.value || !row.value) return;
  const current = generation;
  const target = id.value;
  try {
    await ElMessageBox.confirm(`删除「${row.value.title}」？删除后不再到点运行，已有的运行记录也一并隐藏。`, '删除自动化', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  if (current !== generation || target !== id.value || !ready.value) return;
  try {
    await deleteAutomation(target);
    if (current !== generation) return;
    savedForm = '';
    ElMessage.success('已删除');
    goList();
  } catch {
    // 拦截器统一提示
  }
}

/** 计费批 Q9=1：导出这条自动化的运行记录 CSV（最多 5,000 行，带扣费来源） */
async function exportRuns() {
  if (!ready.value || isNew.value || exporting.value) return;
  const current = generation;
  exporting.value = true;
  try {
    await exportAutomationRuns(id.value);
  } catch {
    // 拦截器统一提示（超 5,000 行会返回 400 人话）
  } finally {
    if (current === generation) exporting.value = false;
  }
}

onMounted(() => {
  if (!allowed.value) {
    // 先判权限再发请求：无权用户不该先吃一次审批人接口的 403（2026-12-13 多审 P2）
    router.replace('/403');
    return;
  }
  void loadMcpOptions();
  void loadModelName();
  watch([id, () => (isNew.value ? route.query.tpl : undefined)], load, { immediate: true });
});

onBeforeUnmount(invalidate);
</script>

<style lang="scss" scoped>
@use '@/assets/styles/dcs-agent-automation.scss';
</style>
