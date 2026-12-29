<template>
  <div class="dcs-ops-page">
    <OperationsPageHeader
      title="写操作审计"
      eyebrow="AI 助手"
      subtitle="AI 替成员执行过的每一笔写操作：怎么放行的、谁确认的、结果如何。支持按成员、工具、放行方式和时间追溯，可导出留档；清理报告记录成员离场与租户停用/注销后的清理结果。"
      :metrics="headerMetrics"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="refreshActive">刷新数据</el-button>
      </template>
    </OperationsPageHeader>

    <el-tabs v-model="activeTab" class="audit-tabs" @tab-change="onAuditTabChange">
      <el-tab-pane label="写操作审计" name="actions">
        <el-card shadow="never" class="dcs-ops-table-card">
          <template #header>
            <div class="filter-row">
              <!-- 四维筛选（三批③）：成员昵称 / 工具 / 放行方式 / 时间闭区间——与 CSV 导出同口径 -->
              <el-input
                v-model="queryParams.keyword"
                clearable
                placeholder="成员昵称（模糊）"
                style="width: 160px"
                @keyup.enter="handleQuery"
                @clear="handleQuery"
              />
              <el-select
                v-model="queryParams.toolName"
                clearable
                filterable
                allow-create
                placeholder="工具"
                style="width: 150px"
                @change="handleQuery"
              >
                <el-option v-for="t in TOOL_OPTIONS" :key="t.value" :label="t.label" :value="t.value" />
              </el-select>
              <el-select
                v-model="queryParams.releaseMode"
                clearable
                placeholder="放行方式"
                style="width: 130px"
                @change="handleQuery"
              >
                <el-option v-for="[value, label] in RELEASE_OPTIONS" :key="value" :label="label" :value="value" />
              </el-select>
              <el-date-picker
                v-model="timeRange"
                type="datetimerange"
                value-format="YYYY-MM-DD HH:mm:ss"
                range-separator="至"
                start-placeholder="开始时间"
                end-placeholder="结束时间"
                style="width: 320px"
                @change="handleQuery"
              />
              <el-button type="primary" :icon="Search" @click="handleQuery">搜索</el-button>
              <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
              <el-button v-hasPermi="['smartdock:assistant:audit:query']" :icon="Download" :loading="exporting" @click="handleExport">
                导出 CSV
              </el-button>
            </div>
          </template>

          <div class="dcs-ops-table-wrap">
            <el-table v-loading="loading" :data="rows" class="ui-table dcs-table-only">
              <el-table-column label="时间" width="156">
                <template #default="{ row }">{{ fmtIsoTime(row.createTime) }}</template>
              </el-table-column>
              <!-- Q22-1 跨租户操作留痕：真实操作人 / 登录租户 / 目标租户；旧后端不下发字段时显示占位 -->
              <el-table-column label="操作人" width="130" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="audit-operator">
                    <span>{{ auditOperatorLabel(row) }}</span>
                    <span v-if="isPlatformAdminAudit(row)" class="ui-pill ui-pill--warn">平台管理员</span>
                  </span>
                </template>
              </el-table-column>
              <el-table-column label="登录租户" width="140" show-overflow-tooltip>
                <template #default="{ row }">{{ auditLoginTenantLabel(row) }}</template>
              </el-table-column>
              <el-table-column label="目标租户" width="140" show-overflow-tooltip>
                <template #default="{ row }">{{ auditTargetTenantLabel(row) }}</template>
              </el-table-column>
              <el-table-column label="工具" width="130" show-overflow-tooltip>
                <template #default="{ row }">{{ toolLabel(row.toolName) }}</template>
              </el-table-column>
              <el-table-column width="110">
                <template #header>
                  放行方式
                  <el-tooltip
                    placement="top"
                    content="这笔写操作是怎么被放行的：确认后执行=用户在确认卡点过确认；同类已确认=本会话确认过同类，自动放行；全自动=按用户的档位直接执行；平台放行=工具本身无需确认（如保存记忆）"
                  >
                    <span class="col-info">ⓘ</span>
                  </el-tooltip>
                </template>
                <template #default="{ row }">
                  <!-- REJECTED 行/历史行无放行动作→长破折（不猜） -->
                  <span :class="{ muted: !row.releaseMode }">{{ releaseLabel(row.releaseMode) }}</span>
                </template>
              </el-table-column>
              <el-table-column label="状态" width="88" align="center">
                <template #default="{ row }">
                  <el-tag :type="logSt(row.status).type" size="small">{{ logSt(row.status).label }}</el-tag>
                </template>
              </el-table-column>
              <!-- Q7.2：固定列合计 894 + 最小宽 240 = 1134 ≤ 1440 桌面可见宽 1141，表头不越出视口 -->
              <el-table-column label="结果摘要" min-width="240" show-overflow-tooltip>
                <template #default="{ row }">{{ row.resultSummary || '—' }}</template>
              </el-table-column>
              <template #empty>
                <el-empty
                  :description="
                    loading
                      ? '加载中…'
                      : searched
                        ? '没有符合条件的审计记录——换个筛选条件或放宽时间范围试试'
                        : 'AI 替成员执行的写操作（建任务、保存记忆等）会按放行方式逐笔记在这里；现在还没有记录'
                  "
                  :image-size="60"
                />
              </template>
            </el-table>
          </div>
          <!-- 2026-11-13 题 2（P0）：≤992 表格被 dcs-table-only 整块隐藏，本页原先没配手机替身 → 数据连空态一起消失。
               照 views/smartdock/audit 与 ai-usage 的 dcs-mobile-list 样板补卡片 + 空态替身 -->
          <div v-loading="loading" class="dcs-mobile-list">
            <div v-if="rows.length === 0 && !loading" class="ui-empty">
              <p class="ui-empty__title">{{ searched ? '没有符合条件的审计记录' : '还没有审计记录' }}</p>
              <p class="ui-empty__hint">
                {{
                  searched
                    ? '换个筛选条件或放宽时间范围试试。'
                    : 'AI 替成员执行的写操作（建任务、保存记忆等）会按放行方式逐笔记在这里。'
                }}
              </p>
              <el-button plain @click="loadRows">刷新列表</el-button>
            </div>
            <div v-for="row in rows" :key="row.id" class="dcs-mobile-card">
              <div class="dcs-card-head">
                <span class="dcs-card-title">{{ toolLabel(row.toolName) }}</span>
                <span class="dcs-card-badge">
                  <el-tag :type="logSt(row.status).type" size="small">{{ logSt(row.status).label }}</el-tag>
                </span>
              </div>
              <div class="dcs-card-meta">
                <span>操作人 {{ auditOperatorLabel(row) }}</span>
                <span v-if="isPlatformAdminAudit(row)" class="ui-pill ui-pill--warn">平台管理员</span>
                <span>{{ fmtIsoTime(row.createTime) }}</span>
              </div>
              <div class="dcs-card-meta">
                <span>登录租户 {{ auditLoginTenantLabel(row) }}</span>
                <span>目标租户 {{ auditTargetTenantLabel(row) }}</span>
              </div>
              <div class="dcs-card-field">
                <span class="dcs-card-field__label">放行方式</span>
                <span class="dcs-card-field__value" :class="{ muted: !row.releaseMode }">{{ releaseLabel(row.releaseMode) }}</span>
              </div>
              <div v-if="row.resultSummary" class="dcs-card-note">{{ row.resultSummary }}</div>
            </div>
          </div>
          <pagination
            v-show="total > 0"
            v-model:page="queryParams.pageNum"
            v-model:limit="queryParams.pageSize"
            :total="total"
            @pagination="loadRows"
          />
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="清理报告" name="reports">
        <el-card shadow="never" class="dcs-ops-table-card">
          <template #header>
            <div class="filter-row">
              <el-date-picker
                v-model="reportTimeRange"
                type="datetimerange"
                value-format="YYYY-MM-DD HH:mm:ss"
                range-separator="至"
                start-placeholder="开始时间"
                end-placeholder="结束时间"
                style="width: 320px"
                @change="handleReportQuery"
              />
              <el-button type="primary" :icon="Search" @click="handleReportQuery">搜索</el-button>
              <el-button :icon="RefreshLeft" @click="resetReportQuery">重置</el-button>
              <el-button
                v-hasPermi="['smartdock:assistant:audit:query']"
                :icon="Download"
                :loading="reportsExporting"
                @click="handleExportReports"
              >
                导出清理报告
              </el-button>
            </div>
          </template>

          <div v-if="reportsError && !reportsLoading" class="audit-state">
            <p class="ui-error">清理报告暂时读不到，点「重试」再试。</p>
            <el-button size="small" @click="loadReports">重试</el-button>
          </div>
          <template v-else>
            <div class="dcs-ops-table-wrap">
              <el-table v-loading="reportsLoading" :data="reportRows" class="ui-table dcs-table-only">
                <el-table-column label="时间" width="170">
                  <template #default="{ row }">{{ row.view.createTimeText }}</template>
                </el-table-column>
                <el-table-column label="操作人" width="130" show-overflow-tooltip>
                  <template #default="{ row }">{{ row.view.operatorText }}</template>
                </el-table-column>
                <el-table-column label="表计数" min-width="240" show-overflow-tooltip>
                  <template #default="{ row }">{{ row.view.tableCountsText }}</template>
                </el-table-column>
                <el-table-column label="文件数" width="90" align="right" class-name="ui-num">
                  <template #default="{ row }">{{ row.view.fileCountText }}</template>
                </el-table-column>
                <el-table-column label="自动化转交/取消" width="160">
                  <template #default="{ row }">{{ row.view.automationText }}</template>
                </el-table-column>
                <el-table-column label="保留截止日" width="140">
                  <template #default="{ row }">{{ row.view.retentionDeadlineText }}</template>
                </el-table-column>
                <template #empty>
                  <div class="ui-empty">
                    <p class="ui-empty__title">还没有清理报告</p>
                    <p class="ui-empty__hint">成员离场、租户停用/注销或手动清理完成后，清理报告会按次记在这里；可查可导出。</p>
                  </div>
                </template>
              </el-table>
            </div>
            <div v-loading="reportsLoading" class="dcs-mobile-list">
              <div v-if="reportRows.length === 0 && !reportsLoading" class="ui-empty">
                <p class="ui-empty__title">还没有清理报告</p>
                <p class="ui-empty__hint">成员离场、租户停用/注销或手动清理完成后，清理报告会按次记在这里；可查可导出。</p>
              </div>
              <div v-for="(row, idx) in reportRows" :key="row.view.id || idx" class="dcs-mobile-card">
                <div class="dcs-card-head">
                  <span class="dcs-card-title">清理报告</span>
                  <span class="dcs-card-badge">{{ row.view.operatorText }}</span>
                </div>
                <div class="dcs-card-meta">
                  <span>时间 {{ row.view.createTimeText }}</span>
                  <span>文件数 {{ row.view.fileCountText }}</span>
                </div>
                <div class="dcs-card-field">
                  <span class="dcs-card-field__label">表计数</span>
                  <span class="dcs-card-field__value">{{ row.view.tableCountsText }}</span>
                </div>
                <div class="dcs-card-meta">
                  <span>自动化 {{ row.view.automationText }}</span>
                  <span>保留截止 {{ row.view.retentionDeadlineText }}</span>
                </div>
              </div>
            </div>
            <pagination
              v-show="reportsTotal > 0"
              v-model:page="reportQuery.pageNum"
              v-model:limit="reportQuery.pageSize"
              :total="reportsTotal"
              @pagination="loadReports"
            />
          </template>
        </el-card>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
/**
 * 写操作审计（三批③，2026-11-01）：动作账本 assistant_action 的四维查询独立页
 * （菜单 11936，perm=smartdock:assistant:audit:query）。与管理页「运行记录」页签（/action/log，
 * LoginHelper 登录快照租户）分立：本页租户=动态优先（超管切租户只见该租户行）；
 * 多出「放行方式」维（confirm/once/auto/allow，建 agent 时的权限规则快照判定）；
 * args_json 永不出网（列表/导出都不含工具参数）。
 *
 * Q20/Q22（2026-12-16）：新增「清理报告」页签（GET /assistant/retention/reports + 导出）；
 * 操作日志显示真实操作人 / 登录租户 / 目标租户 / 平台管理员文字标记（旧后端无字段时兼容占位）。
 */
import { ElMessage } from 'element-plus';
import { Search, Refresh, RefreshLeft, Download } from '@element-plus/icons-vue';
import {
  pageAssistantActionAudit,
  exportAssistantActionAudit,
  type AssistantActionAuditRow
} from '@/api/smartdock/assistant';
import {
  listAssistantRetentionReports,
  exportAssistantRetentionReports,
  type AssistantRetentionReportRow
} from '@/api/smartdock/assistant/retention';
import { ACT, logSt } from '@/components/Assistant/useAssistant';
import { fmtIsoTime } from '@/components/Assistant/util';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import {
  auditLoginTenantLabel,
  auditOperatorLabel,
  auditTargetTenantLabel,
  cleanupReportRowView,
  isPlatformAdminAudit
} from './auditView';

defineOptions({ name: 'AssistantAudit' });

const activeTab = ref<'actions' | 'reports'>('actions');

const loading = ref(false);
const exporting = ref(false);
const searched = ref(false);
const rows = ref<AssistantActionAuditRow[]>([]);
const total = ref(0);

const queryParams = reactive({
  pageNum: 1,
  pageSize: 20,
  keyword: '',
  toolName: '',
  releaseMode: ''
});
/** 时间闭区间（与 /action/log 同格式 yyyy-MM-dd HH:mm:ss，精确到秒） */
const timeRange = ref<[string, string] | []>([]);

/* ===== Q20 清理报告页签 ===== */
const reportsLoading = ref(false);
const reportsExporting = ref(false);
const reportsError = ref(false);
const reportsLoaded = ref(false);
const reports = ref<AssistantRetentionReportRow[]>([]);
const reportsTotal = ref(0);
const reportQuery = reactive({ pageNum: 1, pageSize: 20 });
const reportTimeRange = ref<[string, string] | []>([]);
const reportRows = computed(() => (reports.value || []).map((raw) => ({ raw, view: cleanupReportRowView(raw) })));

/** 工具下拉：内置已知写工具 + allow-create（业务 provider 新工具不必改前端即可筛） */
const TOOL_OPTIONS = [
  { value: 'save_memory', label: '保存长期记忆' },
  { value: 'create_task', label: '建任务' }
];

const RELEASE_OPTIONS: [string, string][] = [
  ['confirm', '确认后执行'],
  ['once', '同类已确认'],
  ['auto', '全自动'],
  ['allow', '平台放行']
];

const headerMetrics = computed(() => [
  {
    label: activeTab.value === 'reports' ? '清理报告' : '当前结果',
    value: activeTab.value === 'reports' ? reportsTotal.value : total.value,
    hint: activeTab.value === 'reports' ? '符合筛选条件的清理报告' : '符合筛选条件的审计行',
    tone: 'neutral' as const
  }
]);

const releaseLabel = (mode?: string) => {
  if (!mode) return '—';
  return RELEASE_OPTIONS.find(([v]) => v === mode)?.[1] ?? mode;
};

const toolLabel = (name?: string) => (name ? ACT[name] ?? name : '—');

const buildQuery = () => {
  const [begin, end] = timeRange.value || [];
  return {
    ...queryParams,
    keyword: queryParams.keyword || undefined,
    toolName: queryParams.toolName || undefined,
    releaseMode: queryParams.releaseMode || undefined,
    beginTime: begin || undefined,
    endTime: end || undefined
  };
};

const loadRows = async () => {
  loading.value = true;
  try {
    // axios 实例裸调用的返回类型收窄——照 admin/index.vue loadActionLog 的既有消费口径
    const res = (await pageAssistantActionAudit(buildQuery())) as unknown as {
      rows?: AssistantActionAuditRow[];
      total?: number;
    };
    rows.value = res?.rows ?? [];
    total.value = res?.total ?? 0;
  } finally {
    loading.value = false;
  }
};

const handleQuery = () => {
  queryParams.pageNum = 1;
  searched.value = true;
  loadRows();
};

const resetQuery = () => {
  queryParams.keyword = '';
  queryParams.toolName = '';
  queryParams.releaseMode = '';
  timeRange.value = [];
  handleQuery();
};

const handleExport = async () => {
  exporting.value = true;
  try {
    // 导出与列表共用筛选口径；分页参数不参与（后端 5 万行上限内全量导）
    const { pageNum: _pn, pageSize: _ps, ...rest } = buildQuery();
    await exportAssistantActionAudit(rest);
  } catch {
    // 下载失败已由 axios 拦截器 toast，这里只复位按钮态
  } finally {
    exporting.value = false;
  }
};

const buildReportQuery = () => {
  const [begin, end] = reportTimeRange.value || [];
  return {
    ...reportQuery,
    beginTime: begin || undefined,
    endTime: end || undefined
  };
};

const loadReports = async () => {
  reportsLoading.value = true;
  reportsError.value = false;
  try {
    const res: any = await listAssistantRetentionReports(buildReportQuery());
    const payload = res?.data ?? res;
    const list = (payload?.rows ?? payload?.data ?? []) as AssistantRetentionReportRow[];
    reports.value = Array.isArray(list) ? list : [];
    reportsTotal.value = Number.isFinite(Number(payload?.total)) ? Number(payload.total) : reports.value.length;
    reportsLoaded.value = true;
  } catch {
    reports.value = [];
    reportsTotal.value = 0;
    reportsError.value = true;
  } finally {
    reportsLoading.value = false;
  }
};

const handleReportQuery = () => {
  reportQuery.pageNum = 1;
  loadReports();
};

const resetReportQuery = () => {
  reportTimeRange.value = [];
  reportQuery.pageNum = 1;
  loadReports();
};

const handleExportReports = async () => {
  reportsExporting.value = true;
  try {
    const { pageNum: _pn, pageSize: _ps, ...rest } = buildReportQuery();
    await exportAssistantRetentionReports(rest);
  } catch {
    ElMessage.error('清理报告导出失败，请稍后再试');
  } finally {
    reportsExporting.value = false;
  }
};

const onAuditTabChange = (name: string | number) => {
  if (name === 'reports' && !reportsLoaded.value && !reportsLoading.value) loadReports();
};

const refreshActive = () => {
  if (activeTab.value === 'reports') loadReports();
  else loadRows();
};

onMounted(() => loadRows());
</script>

<style scoped>
.audit-operator {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.filter-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.filter-row :deep(.el-button + .el-button) {
  margin-left: 0;
}
.audit-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 16px;
  color: var(--app-muted);
  font-size: 13px;
}
.audit-state .ui-error {
  margin: 0;
}
.audit-tabs :deep(.el-tabs__content),
.audit-tabs :deep(.el-tab-pane) {
  min-width: 0;
}
</style>
