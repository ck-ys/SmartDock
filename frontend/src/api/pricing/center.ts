import request from '@/utils/request';
import type { AxiosPromise } from 'axios';

/**
 * 定价中心 API（计划 20261230-credit-pricing-center-plan §3.2）。
 *
 * 所有类型字段与后端 PricingCenterController 的 BO/VO 对齐；
 * 请求统一走 @/utils/request，禁止裸用 axios。
 */
const BASE = '/pricing-center';

/** 改价范围：默认倍率 / 厂商倍率 / 模型倍率 / 成本价 */
export type PricingScope = 'DEFAULT' | 'PROVIDER' | 'MODEL' | 'COST';

/** 生效倍率来源：模型（有值）> 厂商（有值）> 默认 K，只取一层不相乘 */
export type EffectiveFrom = 'MODEL' | 'PROVIDER' | 'DEFAULT';

/** 成本来源：自定义成本键 / 随包参考价 / 缺失 */
export type CostSource = 'CUSTOM' | 'REFERENCE' | 'MISSING';

/** 套餐利润等级：绿（≥20%）/ 黄（0–20%，需确认）/ 红（<0，不能发布） */
export type ProfitLevel = 'GREEN' | 'YELLOW' | 'RED';

/** 成本价 / 参考价：CNY / 百万 token（未取整） */
export interface PricingCostVo {
  input: number;
  cachedInput: number;
  output: number;
}

/** 积分价：整数积分 / 百万 token + 标准轮积分 */
export interface PricingCreditPriceVo {
  input: number;
  cachedInput: number;
  output: number;
  roundCredits: number;
}

export interface PricingModelVo {
  provider?: string | null;
  modelName: string;
  displayName?: string | null;
  /** 当前租户 ai_config 是否已配置该模型 */
  configured: boolean;
  costSource: CostSource;
  /** 随包参考价；无参考价时为 null */
  referenceCost: PricingCostVo | null;
  /** 生效成本（自定义成本价优先，否则参考价）；缺失时为 null */
  cost: PricingCostVo | null;
  /** 模型层倍率；null = 继承厂商/默认 */
  modelMultiplier: number | null;
  effectiveMultiplier: number;
  effectiveFrom: EffectiveFrom;
  creditPrice: PricingCreditPriceVo | null;
}

export interface PricingProviderVo {
  provider: string;
  label?: string | null;
  /** 厂商层倍率；null = 继承默认 K */
  providerMultiplier: number | null;
  effectiveProviderMultiplier: number;
  models: PricingModelVo[];
}

export interface PricingPlanVo {
  id: number;
  planCode: string;
  planName: string;
  kind: string;
  priceYuan: number;
  durationWeeks: number;
  /** 一期积分 */
  totalCredits: number;
  weeklyCredits: number;
  windowCredits: number;
  windowHours: number;
  /** '1' 在售 / '0' 已停售 */
  enabled: string;
  activeSubscribers: number;
  /** 按量折扣 = 整期价 × 100 ÷ 一期积分 */
  discount: number;
  /** 参考 Kp（用默认倍率） */
  kpStd: number;
  referenceProfit: number;
  /** 保底 Kp（用当前最低生效倍率） */
  kpMin: number;
  floorProfit: number;
  profitLevel: ProfitLevel;
  /** 保底利润 < 0，不可发布/保存 */
  blocking: boolean;
}

export interface PricingPendingChangeVo {
  scope: PricingScope;
  provider?: string | null;
  modelName?: string | null;
  /** 新值展示串（成本为 CNY|input|cachedInput|output）；清空时为恢复继承提示 */
  newValue: string | null;
  /** 倍率变更的新倍率（成本/清空类可为空） */
  newMultiplier?: number | null;
  /** 成本变更的新成本 */
  newCost?: PricingCostVo | null;
  effectiveAt: string;
  reason: string;
}

export interface PricingChangeLogVo {
  operId?: number;
  /** 谁 */
  operName?: string | null;
  /** 何时（后端 Date 序列化为毫秒数或字符串） */
  operTime?: string | number | Date | null;
  /** DEFAULT / PROVIDER / MODEL / COST / PUBLISH / PLAN */
  scope?: string | null;
  provider?: string | null;
  modelName?: string | null;
  oldValue?: string | null;
  newValue?: string | null;
  reason?: string | null;
  /** 生效时间（ISO 带偏移；立即生效可为空） */
  effectiveAt?: string | null;
  /** SCHEDULED / APPLIED / CANCELED */
  status?: string | null;
  result?: string | null;
  /** 人话摘要 */
  summary?: string | null;
}

export interface PricingCenterOverviewVo {
  snapshotDate: string;
  referenceModelCount: number;
  defaultMultiplier: number;
  /** 1 − 1/defaultK */
  grossMargin: number;
  minEffectiveMultiplier: number;
  /** 无正成本模型时回退默认 K（页面提示「无正成本模型」） */
  minMultiplierFallback: boolean;
  /** 最低生效倍率提示（来自哪个模型 / 回退说明） */
  minMultiplierHint?: string | null;
  currentTenantId?: string;
  platformAdmin: boolean;
  providers: PricingProviderVo[];
  plans: PricingPlanVo[];
  pendingChanges: PricingPendingChangeVo[];
  /** 最近一条变更留痕摘要 */
  lastChange?: PricingChangeLogVo | null;
}

/** 改价入参（preview / save 共用；save 多 confirmLowMargin） */
export interface PricingChangeBo {
  scope: PricingScope;
  provider?: string | null;
  modelName?: string | null;
  /** 新倍率；null = 清空恢复继承 */
  newMultiplier?: number | null;
  newCost?: PricingCostVo | null;
  /** ISO 带偏移；空 = 立即生效 */
  effectiveAt?: string | null;
  reason?: string;
  /** 0–20% 低毛利确认（仅 save 生效） */
  confirmLowMargin?: boolean;
}

/** save 与 preview 共用同一入参形状（后端同为 PricingChangeBo） */
export type PricingChangeSaveBo = PricingChangeBo;

export interface PricingAffectedModelVo {
  provider?: string | null;
  modelName: string;
  displayName?: string | null;
  oldEffectiveMultiplier: number;
  newEffectiveMultiplier: number;
  oldCreditPrice: PricingCreditPriceVo | null;
  newCreditPrice: PricingCreditPriceVo | null;
}

export interface PricingPlanImpactVo {
  planCode: string;
  planName: string;
  oldReferenceProfit: number;
  newReferenceProfit: number;
  oldFloorProfit: number;
  newFloorProfit: number;
  oldProfitLevel?: string | null;
  newProfitLevel?: string | null;
  oldBlocking?: boolean;
  newBlocking?: boolean;
}

export interface PricingTenantPriceDiffVo {
  provider?: string | null;
  modelName: string;
  configId?: number;
  oldMode?: string | null;
  newMode?: string | null;
  oldInput: number | null;
  oldCachedInput: number | null;
  oldOutput: number | null;
  newInput: number | null;
  newCachedInput: number | null;
  newOutput: number | null;
  changed?: boolean;
}

export interface PricingChangePreviewVo {
  blocked: boolean;
  blockedReasons: string[];
  requiresLowMarginConfirm: boolean;
  affectedModels: PricingAffectedModelVo[];
  planImpacts: PricingPlanImpactVo[];
  minMultiplierOld: number;
  minMultiplierNew: number;
  minMultiplierFallbackOld?: boolean;
  minMultiplierFallbackNew?: boolean;
  currentTenantPriceDiff: PricingTenantPriceDiffVo[];
  /** 同范围已有预约时的提示 */
  pendingConflict?: string | null;
}

export interface PricingRecomputeVo {
  tenants: number;
  updated: number;
  skipped: number;
  /** 重算失败的租户数（与缺成本跳过区分） */
  failed?: number;
  /** 重算失败的租户清单（与 failed 一一对应） */
  failedTenants?: string[];
  warnings: string[];
}

export interface PricingChangeSaveVo {
  applied: boolean;
  scheduled: boolean;
  effectiveAt?: string | null;
  /** 预约生效（scheduled=true）时不返回重算结果 */
  recompute?: PricingRecomputeVo | null;
  preview?: PricingChangePreviewVo;
}

/** 发布阻断缺失清单项（Q3：在用模型缺成本价且未显式标免费） */
export interface PricingMissingCostVo {
  provider: string;
  modelName: string;
}

export interface PricingPublishDiffVo {
  tenantId?: string | null;
  diffs: PricingTenantPriceDiffVo[];
  applied?: boolean;
  updated?: number;
  warnings?: string[];
  /** Q3：缺成本且未显式标免费的模型阻止发布 */
  blocked?: boolean;
  blockedReasons?: string[];
  missingCosts?: PricingMissingCostVo[];
}

export interface PricingPendingCancelBo {
  scope: PricingScope;
  provider?: string | null;
  modelName?: string | null;
}

export interface PricingPlanSaveBo {
  id?: number;
  planCode: string;
  kind: string;
  planName: string;
  priceYuan: number;
  durationWeeks?: number;
  totalCredits: number;
  weeklyCredits?: number;
  windowCredits?: number;
  windowHours?: number;
  description?: string;
  websearchLimitPerUserDaily?: number;
  suggestedDailyCreditPerUser?: number | null;
  confirmLowMargin?: boolean;
  confirmExistingSubscribers?: boolean;
}

export interface PricingPlanStatusBo {
  id: number;
  enabled: boolean;
  confirmLowMargin?: boolean;
}

/** D12：读接口 403 由页面渲染「仅平台管理员可用」说明页，不弹原始错误 toast */
const silent403 = { custom: { silentCodes: [403] } };

export const getPricingOverview = (): AxiosPromise<PricingCenterOverviewVo> =>
  request({ url: `${BASE}/overview`, method: 'get', ...silent403 });

export const previewPricingChange = (data: PricingChangeBo): AxiosPromise<PricingChangePreviewVo> =>
  request({ url: `${BASE}/preview`, method: 'post', data });

export const savePricingChange = (data: PricingChangeSaveBo): AxiosPromise<PricingChangeSaveVo> =>
  request({ url: `${BASE}/save`, method: 'post', data });

/** 发布当前生效租户：confirm=false 只返回差异表；confirm=true 覆盖并写留痕 */
export const publishCurrentTenant = (confirm = false): AxiosPromise<PricingPublishDiffVo> =>
  request({ url: `${BASE}/publish`, method: 'post', data: { confirm } });

export const getPricingChangeLogs = (limit = 20): AxiosPromise<PricingChangeLogVo[]> =>
  request({ url: `${BASE}/change-logs`, method: 'get', params: { limit }, ...silent403 });

export const cancelPendingChange = (data: PricingPendingCancelBo): AxiosPromise<void> =>
  request({ url: `${BASE}/pending/cancel`, method: 'post', data });

export const savePricingPlan = (data: PricingPlanSaveBo): AxiosPromise<PricingPlanVo> =>
  request({ url: `${BASE}/plan/save`, method: 'post', data });

export const changePricingPlanStatus = (data: PricingPlanStatusBo): AxiosPromise<PricingPlanVo> =>
  request({ url: `${BASE}/plan/change-status`, method: 'post', data });
