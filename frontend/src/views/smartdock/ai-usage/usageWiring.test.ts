/**
 * 接线守卫（Q4-1 成本看板）：
 * 「用量与成本」页默认所有人可见；普通成员只看概览，只有租户管理员/平台管理员才请求
 * 按人汇总与管理明细；缺价格走严格格式化，旧 ai-config 权限不再当管理员门槛。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const api = readFileSync(resolve(__dirname, '../../../api/smartdock/ai/index.ts'), 'utf8');
const usage = readFileSync(resolve(__dirname, 'usage.ts'), 'utf8');

describe('用量与成本页 · 接口与默认可见', () => {
  it('API 封装走 GET /ai-usage/overview 与 /ai-usage/by-operator', () => {
    expect(api).toContain("url: '/ai-usage/overview', method: 'get'");
    expect(api).toContain("url: '/ai-usage/by-operator', method: 'get'");
  });
  it('页面标题为「用量与成本」，保留 BillingClosedNotice 提示条', () => {
    expect(page).toContain('title="用量与成本"');
    expect(page).toContain('<BillingClosedNotice />');
    expect(page).toContain("import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue'");
  });
  it('所有人进页面先拉 overview 并展示四张卡', () => {
    expect(page).toContain('getAiUsageOverview');
    expect(page).toContain('loadOverview()');
    for (const label of ['今日 tokens', '今日估算成本', '本月累计成本', '计费状态']) {
      expect(page, `缺少概览卡：${label}`).toContain(label);
    }
  });
  it('不再用 smartdock:ai-config:query 当管理员门槛', () => {
    expect(page).not.toContain('smartdock:ai-config:query');
  });
});

describe('用量与成本页 · 角色分层与按需请求', () => {
  it('角色视角走 usageViewPermissions 纯函数', () => {
    expect(page).toContain("from './usage'");
    expect(page).toContain('usageViewPermissions(');
    expect(page).toContain('viewPerms');
  });
  it('按人汇总卡片只在 canViewByOperator 时渲染与请求；普通成员不调 by-operator', () => {
    expect(page).toMatch(/v-if="viewPerms\.canViewByOperator"/);
    expect(page).toMatch(/if \(viewPerms\.value\.canViewByOperator\)[\s\S]{0,40}loadByOperator\(\)/);
    expect(page).toContain('getAiUsageByOperator');
    expect(page).toContain('toOperatorViewRows(');
  });
  it('管理侧明细/分析页签只在 canViewDetail 时渲染与请求', () => {
    expect(page).toMatch(/<el-tabs\s+v-if="viewPerms\.canViewDetail"/);
    expect(page).toMatch(/if \(viewPerms\.value\.canViewDetail\)[\s\S]{0,40}loadData\(\)/);
  });
  it('平台管理员才显示租户选择器并拉租户列表', () => {
    expect(page).toContain("import { listTenant } from '@/api/system/tenant'");
    expect(page).toMatch(/v-if="viewPerms\.canSelectTenant"/);
    expect(page).toMatch(/if \(viewPerms\.value\.canSelectTenant\)[\s\S]{0,40}loadTenants\(\)/);
    expect(page).toContain('tenantId');
  });
});

describe('Q22 成本看板 · 平台管理员选中租户贯穿全部 7 接口', () => {
  it('页面用 usageTenantParams 生成租户参数，选中租户选择器只在平台管理员的页面级工具条展示', () => {
    expect(page).toContain('usageTenantParams');
    expect(page).toContain('const tenantParams = computed');
    expect(page).toContain('v-if="viewPerms.canSelectTenant"');
    expect(page).toContain('@change="onTenantChange"');
    expect(page).toContain('import { tenantLabel } from');
  });
  it('总览 / 按人汇总 / 明细 / 汇总 / 分析 5 个读接口都带 tenantParams', () => {
    expect(page).toMatch(/getAiUsageOverview\(tenantParams\.value\)/);
    expect(page).toMatch(/getAiUsageByOperator\(\{ \.\.\.tenantParams\.value \}\)/);
    expect(page).toMatch(/getAiUsageSummary\(tenantParams\.value\)/);
    expect(page).toMatch(/getAiUsageAnalysis\(\{ beginDate, endDate, \.\.\.tenantParams\.value \}\)/);
    expect(page).toContain('...tenantParams.value');
    expect(page).toContain('const res: any = await listAiUsage(buildQuery() as any)');
    const build = page.slice(page.indexOf('const buildQuery ='), page.indexOf('const rowClassName'));
    expect(build).toContain('...tenantParams.value');
  });
  it('两个导出（明细 / 分析）都带 tenantId 参数', () => {
    const exportUsage = page.slice(page.indexOf('const exportUsage ='), page.indexOf('const exportAnalysis ='));
    expect(exportUsage).toContain('buildQuery()');
    expect(exportUsage).toContain('/ai-usage/export');
    expect(exportUsage).toContain('...rest');
    const exportAnalysis = page.slice(page.indexOf('const exportAnalysis ='), page.indexOf('onBeforeUnmount'));
    expect(exportAnalysis).toContain("'/ai-usage/export-analysis'");
    expect(exportAnalysis).toContain('...tenantParams.value');
  });
  it('切换选中租户后重载总览 / 按人汇总 / 明细 / 汇总 / 已加载的分析；加载失败与空态有重试', () => {
    const change = page.slice(page.indexOf('const onTenantChange ='), page.indexOf('const loadOverview ='));
    expect(change).toContain('loadOverview()');
    expect(change).toContain('loadByOperator()');
    expect(change).toContain('loadData()');
    expect(change).toContain('loadAnalysis()');
    expect(page).toContain('listError');
    expect(page).toContain('analysisError');
    expect(page).toContain('当前筛选下的调用明细暂时读不到');
    expect(page).toContain('用量分析暂时读不到');
  });
  it('API 封装让 7 个接口都能接收 tenantId', () => {
    expect(api).toMatch(/getAiUsageOverview = \(params\?: \{ tenantId\?: string \}\)/);
    expect(api).toMatch(/getAiUsageByOperator = \(params\?: \{[\s\S]*?tenantId\?: string/);
    expect(api).toMatch(/listAiUsage = \(params\?: any\)/);
    expect(api).toMatch(/getAiUsageSummary = \(params\?: \{ tenantId\?: string \}\)/);
    expect(api).toMatch(/getAiUsageAnalysis = \(params\?: \{ beginDate\?: string; endDate\?: string; tenantId\?: string \}\)/);
  });
});

describe('回归修复 · 全局切换单位后用量页跟随当前生效租户', () => {
  it('初始 selectedTenantId 走 initialUsageTenantId + 选中租户镜像（不用登录租户直取）', () => {
    expect(usage).toContain('export function initialUsageTenantId');
    expect(page).toContain("import { readSelectedTenantMirror } from '@/utils/scopeContext'");
    expect(page).toContain('initialUsageTenantId');
    expect(page).toContain(
      'const selectedTenantId = ref(initialUsageTenantId(userStore.tenantId, readSelectedTenantMirror(userStore.userId)))'
    );
    expect(page).not.toContain("const selectedTenantId = ref(String(userStore.tenantId || ''))");
  });
  it('挂载期间监听 tenant-changed：按当前生效租户同步 selectedTenantId 并走 onTenantChange 重载', () => {
    expect(page).toContain("window.addEventListener('tenant-changed', syncTenantFromGlobal)");
    const sync = page.slice(page.indexOf('const syncTenantFromGlobal ='), page.indexOf('const loadOverview ='));
    expect(sync).toContain('initialUsageTenantId(userStore.tenantId, readSelectedTenantMirror(userStore.userId))');
    expect(sync).toContain('selectedTenantId.value = nextTenantId');
    expect(sync).toContain('onTenantChange()');
    const mounted = page.slice(page.indexOf('onMounted(() =>'), page.indexOf('</script>'));
    expect(mounted).toContain("window.addEventListener('tenant-changed', syncTenantFromGlobal)");
  });
  it('onBeforeUnmount 移除 tenant-changed 监听，避免重复加载', () => {
    const beforeUnmount = page.slice(page.indexOf('onBeforeUnmount(() =>'), page.indexOf('onMounted(() =>'));
    expect(beforeUnmount).toContain("window.removeEventListener('tenant-changed', syncTenantFromGlobal)");
  });
});

describe('用量与成本页 · 严格金额与失败空态', () => {
  it('金额显示统一走 formatCost：缺价显示 --，不再 || 0 掩盖', () => {
    expect(page).toContain('formatCost(');
    expect(page).toContain('todayCostKnown');
    expect(page).toContain('monthCostKnown');
    expect(page).not.toContain('Number(value || 0).toFixed');
    expect(page).not.toContain('Number(cost).toFixed');
    expect(page).not.toContain('totalCost || 0');
  });
  it('按人汇总行成本由纯函数格式化（costKnown=false → --）', () => {
    expect(page).toContain('toOperatorViewRows');
    expect(page).toContain('costText');
  });
  it('概览与按人汇总失败时有人话提示与重试，不白屏', () => {
    expect(page).toContain('overviewError');
    expect(page).toContain('operatorError');
    expect(page).toContain('重试');
  });
  it('系统/未归属空桶由纯函数标签展示', () => {
    expect(page).toContain('label');
    expect(page).toContain('operatorRows');
  });
  it('按人汇总表不套明细表的 1838px 最小宽，窄屏走卡片', () => {
    expect(page).toContain('usage-detail-table');
    expect(page).toMatch(/\.usage-table-wrap :deep\(\.usage-detail-table\)/);
    expect(page).toContain('operator-table dcs-table-only');
    expect(page).toContain('operator-mobile-list');
  });
});

describe('用量与成本页 · 列表/汇总/分析的迟到响应丢弃', () => {
  it('loadList / loadSummary / loadAnalysis 各有递增序号，仅最新请求落地并收尾 loading', () => {
    expect(page).toContain('let listSeq = 0;');
    expect(page).toContain('let summarySeq = 0;');
    expect(page).toContain('let analysisSeq = 0;');
    const listFn = page.slice(page.indexOf('const loadList = async () => {'), page.indexOf('const loadSummary = async () => {'));
    expect(listFn).toContain('const seq = ++listSeq;');
    expect(listFn).toContain('if (seq !== listSeq) return;');
    expect(listFn).toContain('if (seq === listSeq) loading.value = false;');
    const summaryFn = page.slice(page.indexOf('const loadSummary = async () => {'), page.indexOf('const handleQuery = () => {'));
    expect(summaryFn).toContain('const seq = ++summarySeq;');
    expect(summaryFn).toContain('if (seq !== summarySeq) return;');
    const analysisFn = page.slice(page.indexOf('const loadAnalysis = async () => {'), page.indexOf('const renderCharts = () => {'));
    expect(analysisFn).toContain('const seq = ++analysisSeq;');
    expect(analysisFn).toContain('if (seq !== analysisSeq) return;');
    expect(analysisFn).toContain('if (seq === analysisSeq) analysisLoading.value = false;');
    expect(analysisFn).toContain('if (seq === analysisSeq) renderCharts();');
  });
});
