/**
 * 「AI 模型与钥匙」页纯函数（2026-12-26 拍板 Q2-1 / Q3-1）：
 * 厂商并集、钥匙状态口径、删除确认文案都在这里，组件与单测共用一份口径。
 */
import type { AiConfigVO, AiProviderAccessVO } from '@/api/smartdock/ai/types';

export interface VendorGroup {
  provider: string;
  models: AiConfigVO[];
  /** 该厂商在已加载租户下的全部钥匙行（并集/钥匙摘要/头部分角标同一来源） */
  keyRows: AiProviderAccessVO[];
  keyCount: number;
  enabledKeyCount: number;
  hasKeys: boolean;
  accessConfigured: boolean;
  baseUrl?: string;
  /** 厂商级余额取数行：首个开启余额查询的配置 */
  balanceRow?: AiConfigVO;
  /** 模型行租户 ∪ 钥匙行租户 */
  tenants: string[];
}

export interface BuildVendorGroupsOptions {
  providerFilter?: string;
  /** 只作用于钥匙行；模型行由后端按租户过滤后才传进来 */
  tenantFilter?: string;
}

export interface KeyTenantsInput {
  /** 列表上的租户筛选；带了就只看这一家 */
  queryTenant: string;
  myTenant: string;
  /** 租户清单（平台管理员能拿到的全部租户；拿不到就是空数组） */
  tenantOptionIds: string[];
  /** 当前页模型所属的租户（清单拿不到时至少不丢这些） */
  modelTenantIds: string[];
}

/** 钥匙并集要拉的租户：带租户筛选只看这一家；否则 = 我的租户 ∪ 租户清单 ∪ 当前页模型的租户（去重去空） */
export function resolveKeyTenants(input: KeyTenantsInput): string[] {
  const query = String(input.queryTenant ?? '').trim();
  if (query) return [query];
  return [
    ...new Set([input.myTenant, ...input.tenantOptionIds, ...input.modelTenantIds].map((id) => String(id ?? '').trim()).filter(Boolean))
  ];
}

export interface KeyTenantResult {
  tid: string;
  ok: boolean;
  rows: AiProviderAccessVO[];
}

export interface MergedKeyRows {
  rowsByTenant: Record<string, AiProviderAccessVO[]>;
  /** 要拉的租户一个都没取到 */
  allFailed: boolean;
  /** 部分租户没取到：已取到的照常用，角标 / 计数可能偏少 */
  partialFailed: boolean;
}

/** 按租户的钥匙结果合并：全部失败 = 取不到；部分失败 = 先用取到的 */
export function mergeKeyResults(results: KeyTenantResult[]): MergedKeyRows {
  const rowsByTenant: Record<string, AiProviderAccessVO[]> = {};
  let okCount = 0;
  for (const r of results || []) {
    if (r.ok) {
      rowsByTenant[r.tid] = r.rows ?? [];
      okCount += 1;
    }
  }
  return {
    rowsByTenant,
    allFailed: results.length > 0 && okCount === 0,
    partialFailed: okCount > 0 && okCount < results.length
  };
}

/** 逐批并发（同一时刻最多 limit 个在飞）：租户多时不一次打出几十个请求去撞接口限流；结果顺序与输入一致 */
export async function mapInBatches<T, R>(items: T[], limit: number, fn: (item: T) => Promise<R>): Promise<R[]> {
  const out: R[] = new Array(items.length);
  let cursor = 0;
  const size = Math.max(1, Math.floor(limit) || 1);
  const workers = Array.from({ length: Math.min(size, items.length) }, async () => {
    while (cursor < items.length) {
      const index = cursor++;
      out[index] = await fn(items[index]);
    }
  });
  await Promise.all(workers);
  return out;
}

/**
 * 厂商列表并集（Q3-1）：有模型的厂商 ∪ 有接入钥匙的厂商（即使 0 模型）。
 * 既没模型也没钥匙的厂商不出现；0 模型但有钥匙的厂商保留，供管理员继续加模型或进钥匙管理处理。
 */
export function buildVendorGroups(
  models: AiConfigVO[],
  accessRowsByTenant: Record<string, AiProviderAccessVO[]>,
  options: BuildVendorGroupsOptions = {}
): VendorGroup[] {
  const providerFilter = String(options.providerFilter || '').trim();
  const tenantFilter = String(options.tenantFilter || '').trim();

  const modelsByProvider = new Map<string, AiConfigVO[]>();
  for (const row of models || []) {
    const provider = String(row.provider || '');
    if (!provider) continue;
    if (providerFilter && provider !== providerFilter) continue;
    const list = modelsByProvider.get(provider) ?? [];
    list.push(row);
    modelsByProvider.set(provider, list);
  }

  const keysByProvider = new Map<string, AiProviderAccessVO[]>();
  for (const [tenantId, rows] of Object.entries(accessRowsByTenant || {})) {
    if (tenantFilter && String(tenantId) !== tenantFilter) continue;
    for (const row of rows || []) {
      const provider = String(row.provider || '');
      if (!provider) continue;
      if (providerFilter && provider !== providerFilter) continue;
      const list = keysByProvider.get(provider) ?? [];
      list.push(row);
      keysByProvider.set(provider, list);
    }
  }

  const modelProviders = [...modelsByProvider.keys()];
  const keysOnlyProviders = [...keysByProvider.keys()].filter((p) => !modelsByProvider.has(p)).sort();
  const providers = [...modelProviders, ...keysOnlyProviders];

  const out: VendorGroup[] = [];
  for (const provider of providers) {
    const groupModels = modelsByProvider.get(provider) ?? [];
    const keyRows = keysByProvider.get(provider) ?? [];
    if (!groupModels.length && !keyRows.length) continue;
    const tenants = [
      ...new Set([
        ...groupModels.map((m) => String(m.tenantId ?? '')).filter(Boolean),
        ...keyRows.map((k) => String(k.tenantId ?? '')).filter(Boolean)
      ])
    ];
    out.push({
      provider,
      models: groupModels,
      keyRows,
      keyCount: keyRows.length,
      enabledKeyCount: keyRows.filter((k) => k.enabled !== '0').length,
      hasKeys: keyRows.length > 0,
      accessConfigured: keyRows.length > 0 || groupModels.some((m) => m.accessConfigured === true),
      baseUrl: groupModels.find((m) => m.baseUrl)?.baseUrl || keyRows.find((k) => k.baseUrl)?.baseUrl,
      balanceRow: groupModels.find((m) => m.balanceQueryEnabled !== '0'),
      tenants
    });
  }
  return out;
}

/** 左栏厂商卡副标题：「N 个模型 · M 把钥匙」（有钥匙信息才带钥匙数） */
export function vendorNavMetaText(g: Pick<VendorGroup, 'models' | 'keyCount' | 'hasKeys'>): string {
  const modelText = `${g.models.length} 个模型`;
  return g.keyCount > 0 ? `${modelText} · ${g.keyCount} 把钥匙` : modelText;
}

/**
 * 厂商状态文字（Q4-1）：圆点统一中性色后，状态用文字说清——不再靠橙红报警色暗示。
 * 无钥匙=未设置钥匙；有钥匙但全部还没探测=还没探测过余额；其余（含探测正常/失败明细）写到「已接入」。
 */
export function vendorStatusOf(
  g: Pick<VendorGroup, 'keyRows' | 'hasKeys' | 'accessConfigured'>
): string {
  const keys = g.keyRows || [];
  if (!keys.length) {
    return g.accessConfigured ? '已接入' : '未设置钥匙';
  }
  const probe = summarizeKeyProbes(keys);
  if (probe.untested === probe.total) return '还没探测过余额';
  if (probe.failed > 0) return `已接入 · ${probe.text}`;
  return '已接入';
}

const ACCESS_COLLAPSE_FIELDS = ['apiKey', 'baseUrl'];
const ADVANCED_COLLAPSE_FIELDS = [
  'contextWindow',
  'maxTokens',
  'temperature',
  'timeoutSeconds',
  'billingMode',
  'unitPricePerCall',
  'serviceFeeRate',
  'balanceQueryEnabled'
];

/**
 * 模型弹窗校验失败时，按出错的字段决定要展开哪个折叠区（板 Q3 默认收起两块折叠；
 * API Key / Base URL 在「接入设置」、上下文/温度/计费在「参数与计费（高级）」，不展开就看不见错误）。
 */
export function dialogSectionsToOpenOnInvalid(
  fields?: Record<string, unknown> | null
): Array<'access' | 'advanced'> {
  const names = Object.keys(fields || {});
  const open: Array<'access' | 'advanced'> = [];
  if (names.some((name) => ACCESS_COLLAPSE_FIELDS.includes(name))) open.push('access');
  if (names.some((name) => ADVANCED_COLLAPSE_FIELDS.includes(name))) open.push('advanced');
  return open;
}

/** 厂商头/只读摘要的钥匙数文案 */
export function formatKeyCountSummary(keys: Array<Pick<AiProviderAccessVO, 'enabled'>>): string {
  if (!keys.length) return '还没有钥匙';
  const enabled = keys.filter((k) => k.enabled !== '0').length;
  return `${keys.length} 把钥匙 · ${enabled} 启用`;
}

export type KeyProbeState = 'OK' | 'FAILED' | 'UNSUPPORTED' | 'UNKNOWN';

export function keyProbeState(row: Pick<AiProviderAccessVO, 'balanceStatus'>): KeyProbeState {
  const state = String(row?.balanceStatus || '').toUpperCase();
  if (state === 'OK') return 'OK';
  if (state === 'FAILED') return 'FAILED';
  if (state === 'UNSUPPORTED') return 'UNSUPPORTED';
  return 'UNKNOWN';
}

/** 单把钥匙探测状态（只有实际 OK 才叫「探测正常」；未探测不冒充正常） */
export function keyProbeLabel(row: Pick<AiProviderAccessVO, 'balanceStatus'>): string {
  switch (keyProbeState(row)) {
    case 'OK':
      return '探测正常';
    case 'FAILED':
      return '探测失败，可重试';
    case 'UNSUPPORTED':
      return '暂不支持查余额';
    default:
      return '还没探测过';
  }
}

export function formatBalanceCheckedAt(row: Pick<AiProviderAccessVO, 'balanceCheckedAt'>): string {
  const raw = row?.balanceCheckedAt ? String(row.balanceCheckedAt).replace('T', ' ') : '';
  return raw ? raw.slice(5, 16) : '';
}

/** 钥匙管理页签「最近探测」列：状态 + 时间（未探测/不支持不附时间） */
export function keyProbeDetail(row: Pick<AiProviderAccessVO, 'balanceStatus' | 'balanceCheckedAt'>): string {
  const label = keyProbeLabel(row);
  const state = keyProbeState(row);
  if (state === 'UNKNOWN' || state === 'UNSUPPORTED') return label;
  const at = formatBalanceCheckedAt(row);
  return at ? `${label} · ${at}` : label;
}

/** 钥匙余额文案：没数据就显示「—」，不把空值说成正常 */
export function keyBalanceLabel(
  row: Pick<AiProviderAccessVO, 'balanceStatus' | 'balanceAmount' | 'balanceCurrency'>
): string {
  if (keyProbeState({ balanceStatus: row.balanceStatus }) === 'UNSUPPORTED') return '—';
  const raw = row.balanceAmount;
  if (raw === null || raw === undefined || raw === '') return '—';
  const n = Number(raw);
  if (!Number.isFinite(n)) return '—';
  if (row.balanceCurrency === '%') return `剩余 ${n.toFixed(1)}%`;
  return `${row.balanceCurrency || 'CNY'} ${n.toFixed(2)}`;
}

export function keyBalanceHint(
  row: Pick<AiProviderAccessVO, 'balanceStatus' | 'balanceAmount' | 'balanceCurrency'>
): string {
  const state = keyProbeState(row);
  if (state === 'UNSUPPORTED') return '厂商暂不支持查余额';
  if (state === 'FAILED') return '最近一次探测失败，显示的是旧值，可重试';
  if (row.balanceAmount === null || row.balanceAmount === undefined || row.balanceAmount === '') return '暂无数据';
  const n = Number(row.balanceAmount);
  if (Number.isFinite(n) && n <= 0) return '余额已耗尽';
  return '厂商账户余额';
}

export function isKeyBalanceZero(row: Pick<AiProviderAccessVO, 'balanceStatus' | 'balanceAmount'>): boolean {
  if (keyProbeState(row) === 'UNSUPPORTED') return false;
  if (row.balanceAmount === null || row.balanceAmount === undefined || row.balanceAmount === '') return false;
  const n = Number(row.balanceAmount);
  return Number.isFinite(n) && n <= 0;
}

export interface KeyProbeSummary {
  total: number;
  ok: number;
  failed: number;
  unsupported: number;
  untested: number;
  text: string;
  tone: 'pos' | 'warn' | 'neg' | 'muted';
}

/** 一组钥匙的探测状态汇总（模型配置只读摘要与钥匙管理摘要共用，不再各写一套） */
export function summarizeKeyProbes(keys: Array<Pick<AiProviderAccessVO, 'balanceStatus'>>): KeyProbeSummary {
  const counts = { ok: 0, failed: 0, unsupported: 0, untested: 0 };
  for (const item of keys || []) {
    const state = keyProbeState(item);
    if (state === 'OK') counts.ok++;
    else if (state === 'FAILED') counts.failed++;
    else if (state === 'UNSUPPORTED') counts.unsupported++;
    else counts.untested++;
  }
  const total = (keys || []).length;
  if (!total) {
    return { total: 0, ...counts, text: '还没有钥匙', tone: 'muted' };
  }
  const parts: string[] = [];
  if (counts.ok > 0) parts.push(counts.ok === total ? '探测正常' : `探测正常 ${counts.ok} 把`);
  if (counts.failed > 0) parts.push(`探测失败 ${counts.failed} 把（可重试）`);
  if (counts.unsupported > 0) parts.push(`暂不支持查余额 ${counts.unsupported} 把`);
  if (counts.untested > 0) parts.push(`还没探测过 ${counts.untested} 把`);
  const tone: KeyProbeSummary['tone'] =
    counts.failed > 0 ? (counts.failed === total ? 'neg' : 'warn') : counts.ok === total ? 'pos' : 'muted';
  return { total, ...counts, text: parts.join(' · '), tone };
}

export function probeTonePillClass(tone: KeyProbeSummary['tone']): string {
  return tone === 'pos' ? 'ui-pill--pos' : tone === 'warn' ? 'ui-pill--warn' : tone === 'neg' ? 'ui-pill--neg' : 'ui-pill--muted';
}

export interface KeysSummaryOptions {
  error: boolean;
  allTenantsScope: boolean;
}

/** 钥匙管理页签摘要（与只读摘要共用 keyProbe 口径） */
export function formatKeysSummary(
  keys: Array<
    Pick<AiProviderAccessVO, 'enabled' | 'primary' | 'label' | 'apiKeyMask' | 'balanceStatus' | 'tenantId'>
  >,
  options: KeysSummaryOptions
): string {
  if (options.error && !keys.length) return '钥匙列表暂时取不到';
  if (!keys.length) return '还没有钥匙';
  const enabled = keys.filter((k) => k.enabled !== '0').length;
  const primary = keys.find((k) => k.primary);
  const probe = summarizeKeyProbes(keys);
  const scope = options.allTenantsScope ? `（跨 ${new Set(keys.map((k) => String(k.tenantId))).size} 个租户）` : '';
  const partial = options.error ? ' · 有租户没取到，数字不全' : '';
  return `共 ${keys.length} 把${scope} · 启用 ${enabled} · 主钥匙：${primary?.label || primary?.apiKeyMask || '—'} · ${probe.text}${partial}`;
}

export interface DeleteModelTarget {
  configId: string | number;
  modelName: string;
  provider: string;
  isDefault?: string | null;
}

export interface DeleteModelsConfirmInput {
  targets: DeleteModelTarget[];
  providerName: (provider: string) => string;
  totalModelsByProvider: Record<string, number>;
  keyCountByProvider: Record<string, number>;
  /** 钥匙接口这次没取到：不能断言「厂商没有钥匙」，只写本次不碰钥匙 */
  keysUnknown?: boolean;
}

export interface DeleteModelsConfirmResult {
  title: string;
  lines: string[];
  text: string;
  retainedKeys: Array<{ provider: string; providerName: string; keyCount: number }>;
  lastProviders: string[];
  hasDefault: boolean;
}

/**
 * 删除模型确认文案（Q3-1）：列模型名 + 厂商名 + 后果；最后一个模型明确「只删模型，厂商和钥匙保留」，
 * 不再把 configId 数字堆给用户。
 */
export function buildDeleteModelsConfirm(input: DeleteModelsConfirmInput): DeleteModelsConfirmResult {
  const { targets, providerName, totalModelsByProvider, keyCountByProvider, keysUnknown } = input;
  const lines: string[] = [];
  const names = targets.map((t) => `${t.modelName}（${providerName(t.provider)}）`);
  if (targets.length === 1) {
    lines.push(`将删除模型「${targets[0].modelName}」（厂商：${providerName(targets[0].provider)}）。`);
  } else if (targets.length > 1) {
    const shown = names.slice(0, 6).join('、');
    lines.push(`将删除 ${targets.length} 个模型：${shown}${names.length > 6 ? ` 等 ${names.length} 个` : ''}。`);
  }

  const deleteByProvider = new Map<string, number>();
  for (const t of targets) deleteByProvider.set(t.provider, (deleteByProvider.get(t.provider) ?? 0) + 1);
  const retainedKeys: DeleteModelsConfirmResult['retainedKeys'] = [];
  const lastProviders: string[] = [];
  for (const [provider, deleted] of deleteByProvider) {
    const total = Number(totalModelsByProvider[provider] ?? deleted);
    const remaining = Math.max(0, total - deleted);
    const pn = providerName(provider);
    if (remaining === 0) {
      const keyCount = Number(keyCountByProvider[provider] ?? 0);
      if (keyCount > 0) {
        retainedKeys.push({ provider, providerName: pn, keyCount });
        lines.push(
          targets.length === 1 && deleteByProvider.size === 1
            ? `这是「${pn}」的最后一个模型：只删除模型，厂商和 ${keyCount} 把钥匙会保留（可在「钥匙管理」里继续处理，或删除整个厂商）。`
            : `「${pn}」的最后一个模型也会被删掉：只删除模型，厂商和 ${keyCount} 把钥匙会保留（可在「钥匙管理」里继续处理，或删除整个厂商）。`
        );
      } else if (keysUnknown) {
        lines.push(`「${pn}」的最后一个模型会被删掉：本次只删除模型，不会动任何钥匙（钥匙列表暂时取不到，无法确认该厂商是否还有钥匙）。`);
      } else {
        lastProviders.push(provider);
        lines.push(`「${pn}」的最后一个模型会被删掉：删除后该厂商不再有模型和钥匙，会从左侧厂商列表移除。`);
      }
    } else {
      lines.push(`「${pn}」删除后还剩 ${remaining} 个模型。`);
    }
  }

  const hasDefault = targets.some((t) => t.isDefault === '1');
  if (hasDefault) {
    lines.push(
      targets.length === 1
        ? '它是当前默认模型（★），删除后助手调用将回退到下一个可用模型。'
        : '其中包含当前默认模型（★），删除后助手调用将回退到下一个可用模型。'
    );
  }
  lines.push('删除后不可恢复。');
  return {
    title: targets.length === 1 ? '删除模型' : `删除 ${targets.length} 个模型`,
    lines,
    text: lines.join('\n'),
    retainedKeys,
    lastProviders,
    hasDefault
  };
}

export function buildDeleteModelsSuccessToast(result: DeleteModelsConfirmResult, count: number): string {
  const parts: string[] = [];
  if (result.hasDefault) {
    parts.push(
      count === 1
        ? '已删除默认模型（★）——助手将回退到下一个可用模型'
        : `已删除 ${count} 个模型（含默认模型 ★）——助手将回退到下一个可用模型`
    );
  } else {
    parts.push(count === 1 ? '已删除模型' : `已删除 ${count} 个模型`);
  }
  if (result.retainedKeys.length === 1) {
    parts.push(`厂商和 ${result.retainedKeys[0].keyCount} 把钥匙已保留`);
  } else if (result.retainedKeys.length > 1) {
    parts.push(`${result.retainedKeys.map((r) => `${r.providerName} 和 ${r.keyCount} 把钥匙`).join('、')}已保留`);
  } else if (result.lastProviders.length) {
    parts.push('删除后该厂商已无模型和钥匙，已从列表移除');
  }
  return parts.join(' · ');
}
