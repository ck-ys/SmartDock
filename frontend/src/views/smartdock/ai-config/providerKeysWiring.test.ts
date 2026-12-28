/**
 * 接线守卫（2026-12-26 拍板 Q2-1 / Q3-1 重写）：
 * - Q2-1 有意取代 2026-12-15「模型页内联 ProviderKeysCard」的设计：模型配置页不再内联挂钥匙卡，
 *   只显示只读钥匙摘要 + 「去钥匙管理」；页头压一行、4 指标收进模型页签细带、筛选收成搜索 + 筛选；
 * - Q3-1：厂商列表用并集（有模型 ∪ 有钥匙），删最后一个模型后 0 模型厂商保留空态、删除确认写人话；
 * - 原 2026-12-15 仍有效的守卫保留：钥匙卡的「最后一把启用钥匙」拦截与请求序号守卫、模型设置面板复用。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const card = readFileSync(resolve(__dirname, 'ProviderKeysCard.vue'), 'utf8');
const panel = readFileSync(resolve(__dirname, '../agent/ModelSettingsPanel.vue'), 'utf8');
const accessApi = readFileSync(resolve(__dirname, '../../../api/smartdock/ai/access.ts'), 'utf8');

describe('Q2-1 模型配置页不再内联挂 ProviderKeysCard，改为只读摘要 + 跳钥匙管理', () => {
  it('模型配置页不引入也不挂载 ProviderKeysCard（钥匙只在钥匙管理页签改）', () => {
    expect(page).not.toContain("import ProviderKeysCard from './ProviderKeysCard.vue'");
    expect(page).not.toContain('<ProviderKeysCard');
    expect(page).not.toContain('onProviderKeysChanged');
  });

  it('只读钥匙摘要展示钥匙数/启用数/掩码/状态，并提供「去钥匙管理」入口', () => {
    expect(page).toContain('class="vc-keys-ro"');
    expect(page).toContain('去钥匙管理');
    expect(page).toContain('goProviderKeys');
    expect(page).toContain('activeGroupKeyRows');
    expect(page).toContain('keyProbeLabel');
    expect(page).toContain('keyBalanceLabel');
    expect(page).toContain('summarizeKeyProbes');
  });

  it('页头压成一行：标题保持，4 个指标不再传给 OperationsPageHeader，只在模型配置页签渲染一条细带', () => {
    expect(page).toContain('title="AI 模型与钥匙"');
    const header = page.slice(page.indexOf('<OperationsPageHeader'), page.indexOf('</OperationsPageHeader>'));
    expect(header).not.toContain(':metrics');
    expect(page).toMatch(/<el-tab-pane label="模型配置" name="models">[\s\S]{0,600}class="metric-strip"/);
    expect(page).toContain('class="metric-strip"');
  });

  it('删掉重复说明 alert，只在页面底部留一行提示', () => {
    expect(page).not.toContain('vc-prio-banner');
    expect(page).not.toContain('本页只管：厂商 · 模型 · 价格 · 钥匙');
    expect(page).toContain('class="page-foot-hint"');
  });

  it('筛选收成「搜索模型… + 筛选」两个控件，旧筛选卡撤掉，保留租户/厂商/用途/启用状态与清空指示', () => {
    expect(page).toContain('placeholder="搜索模型…"');
    expect(page).toContain('class="vc-filterbar"');
    expect(page).not.toContain('dcs-ops-filter-card');
    expect(page).toContain('filterDraft.tenantId');
    expect(page).toContain('filterDraft.provider');
    expect(page).toContain('filterDraft.useType');
    expect(page).toContain('filterDraft.enabled');
    expect(page).toContain('activeFilterCount');
    expect(page).toContain('applyModelFilters');
    expect(page).toContain('clearModelFilters');
    expect(page).toContain('modelSearch');
  });

  it('左栏厂商名不截断、显示「模型数 · 钥匙数」，窄屏有厂商下拉 + 新增厂商入口', () => {
    expect(page).toContain('vendorNavMetaText(g)');
    expect(page).toMatch(/\.vc-nav-name\s*\{[\s\S]{0,240}white-space:\s*normal/);
    expect(page).not.toMatch(/\.vc-nav-name\s*\{[^}]*text-overflow:\s*ellipsis/);
    expect(page).toContain('class="vc-nav-mobile"');
    expect(page).toContain('aria-label="选择厂商"');
  });

  it('右侧厂商头一行对齐：测试连接 / 添加模型 / 删除这个厂商…，0 模型有钥匙时显示空态与保留提示', () => {
    expect(page).toContain('class="vc-head-top"');
    expect(page).toContain('测试连接');
    expect(page).toContain('添加模型');
    expect(page).toContain('删除这个厂商…');
    expect(page).toContain('class="vc-empty-vendor"');
    expect(page).toMatch(/\{\{\s*getProviderName\(activeGroup\.provider\)\s*\}\}\s*还没有模型/);
    expect(page).toMatch(/!activeGroup\.models\.length/);
  });

  it('模型行只留名称/上下文/免费按量/默认标记，操作是启停开关 + 编辑 + 更多下拉（测试/设默认/删除）', () => {
    expect(page).toContain('onModelMoreCommand');
    expect(page).toContain('handleSetDefault');
    expect(page).toContain('activateAiConfig');
    expect(page).toContain("row.free === true ? '免费' : '按量'");
    expect(page).toContain("row.isDefault === '1'");
    expect(page).toContain('设为默认');
    expect(page).toContain('删除模型');
    expect(page).toContain('before-change="() => handleToggleEnabled(row)"');
    expect(page).toContain('@click="handleUpdate(row)"');
  });

  it('钥匙管理页签厂商下拉/摘要/列状态使用并集与统一口径', () => {
    expect(page).toContain('keysVendorOptions');
    expect(page).toContain('formatKeysSummary');
    expect(page).toContain('keyProbeDetail(row)');
    expect(page).toContain('keyBalanceLabel(row)');
    expect(page).toContain('keyBalanceHint(row)');
    expect(page).toContain('isKeyBalanceZero(row)');
  });
});

describe('Q3-1 厂商并集与删除保护', () => {
  it('接口 wrapper 指向 /ai-config/access/list-all', () => {
    expect(accessApi).toContain("url: '/ai-config/access/list-all'");
    expect(accessApi).toContain('listAllAiProviderAccessKeys');
    expect(accessApi).toContain('AiProviderAccessVO');
  });

  it('页面拉取全量钥匙并按租户缓存，厂商列表走并集纯函数，失败可重试不整页崩', () => {
    expect(page).toContain("import { listAllAiProviderAccessKeys } from '@/api/smartdock/ai/access'");
    expect(page).toContain('buildVendorGroups');
    expect(page).toContain('tenantAccessRows');
    expect(page).toContain('async function loadAccessOverview()');
    expect(page).toContain('await loadAccessOverview()');
    expect(page).toContain('keys列表暂时取不到'.replace('keys列表', '钥匙列表'));
    expect(page).toMatch(/accessKeysError[\s\S]{0,200}重试|重试[\s\S]{0,120}loadAccessOverview/);
    expect(page).toContain('accessKeysLoading');
  });

  it('钥匙列表租户选项也来自模型 + 钥匙并集，0 模型厂商能在钥匙管理里找到并管理', () => {
    expect(page).toMatch(/const keysTenantOptions[\s\S]{0,400}tenantAccessRows/);
    expect(page).toMatch(/const keysVendorOptions[\s\S]{0,900}tenantAccessRows/);
    expect(page).toContain(':label="item.label"');
  });

  it('删除确认改用纯函数生成人话文案（列模型名/厂商名/后果，不再显示数字 ID），成功后提示钥匙保留', () => {
    expect(page).toContain('buildDeleteModelsConfirm');
    expect(page).toContain('buildDeleteModelsSuccessToast');
    expect(page).toContain('ElMessageBox.confirm');
    expect(page).not.toContain('是否确认删除AI模型配置');
    expect(page).toContain('deleteAiProviderAccess');
    expect(page).toContain('openVendorDelete');
    // 取不全（全部失败 / 部分没取到 / 筛了租户现查失败）都算未知，文案才不会把「不知道」说成「没有钥匙」
    expect(page).toContain('const keysUnknown = accessKeysError.value || accessKeysPartial.value || keyRowsForConfirm.unknown;');
    expect(page).toContain('keysUnknown');
  });

  it('钥匙增删改/启停/查余额后回刷全量并集，厂商计数、角标与只读摘要同步更新', () => {
    expect(page).toContain('async function refreshKeyBadge(tenantId: string, _provider: string)');
    expect(page).toMatch(/onToggleKey[\s\S]{0,400}refreshKeyBadge/);
    expect(page).toMatch(/onRefreshKeyBalance[\s\S]{0,600}refreshKeyBadge/);
    expect(page).toMatch(/const onRefreshAllBalances[\s\S]{0,1600}refreshKeyBadge/);
    expect(page).toMatch(/const submitAccess[\s\S]{0,1600}await getList\(\)/);
  });

  it('整厂删除入口在 0 模型时也拿得到租户（从并集租户取，不只从模型取）', () => {
    expect(page).toMatch(/function openVendorDelete\(\)[\s\S]{0,500}g\.tenants/);
    expect(page).toContain('vendorDelete.provider');
    expect(page).toContain('删除后不可恢复');
  });
});

describe('原来仍有效的钥匙卡守卫（ProviderKeysCard 留给工作台用，不动它）', () => {
  it('最后一把启用的钥匙前端提前拦住停用与删除并给出人话原因', () => {
    expect(card).toContain('isLastEnabled(row)');
    expect(card).toContain('最后一把启用中的钥匙不能删除或停用');
    expect(card).toMatch(/toggleTip[\s\S]{0,220}最后一把启用中的钥匙不能删除或停用/);
    expect(card).toContain('ElMessage.warning');
    expect(card).toContain('canEdit');
    expect(card).toContain('canDelete');
  });

  it('模型设置面板复用共用钥匙卡与现有模型接口，保存/删除/启停都给出明确反馈', () => {
    expect(panel).toContain('ProviderKeysCard');
    expect(panel).toContain('probeAiModels');
    expect(panel).toContain('addAiConfig');
    expect(panel).toContain('updateAiConfig');
    expect(panel).toContain('delAiConfig');
    expect(panel).toContain('formatContextWindow');
    expect(panel).toContain('仅负责人');
    expect(panel).toContain('ElMessage.error');
  });

  it('钥匙列表加载加请求序号：旧租户/旧厂商的迟到响应不覆盖 keys，也不提前置 loading=false', () => {
    expect(card).toContain('let loadSeq = 0;');
    const loadFn = card.slice(card.indexOf('async function load()'), card.indexOf('async function onToggle'));
    expect(loadFn).toContain('const seq = ++loadSeq;');
    expect(loadFn).toContain('if (seq !== loadSeq) return;');
    expect(loadFn).toContain('if (seq === loadSeq) loading.value = false;');
  });
});

describe('Q4 钥匙行去重（工作台模型设置共用钥匙卡）', () => {
  it('钥匙行去掉重复的「主钥匙」徽标 pkc-pill blue，保留开关提示与状态文字', () => {
    expect(card).not.toContain('pkc-pill blue');
    expect(card).not.toContain('主钥匙');
    expect(card).not.toContain('&.blue');
    expect(card).toContain('toggleTip(row)');
    expect(card).toContain('statusText(row)');
    expect(card).toContain('已停用');
    expect(card).toContain('isLastEnabled(row)');
  });
});
