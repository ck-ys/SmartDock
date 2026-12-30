import request from '@/utils/request';
import { AxiosPromise } from 'axios';

const BASE = '/ai-credit';

/** 积分档位（SUBSCRIBE 订阅 / BOOST 加油包） */
export interface CreditPlanVO {
  id: number;
  planCode: string;
  kind: 'SUBSCRIBE' | 'BOOST';
  planName: string;
  priceYuan: number;
  weeklyCredits: number;
  windowCredits: number;
  windowHours: number;
  /** 业务批7 Q1：订阅档每日联网搜索次数（0=跟随租户默认） */
  websearchLimitPerUserDaily: number;
  /** 额度三级管控批（Q18=1）：每人每日建议积分上限；null/0=没给建议，算上限时落到平台兜底 */
  suggestedDailyCreditPerUser?: number | null;
  durationWeeks: number;
  /** 业务反馈批1015b Q12：整周期总积分额度（NULL=每周×周数推导；填写值为准） */
  totalCredits?: number | null;
  description: string;
  enabled: string;
}

/** 三本账快照（周池 / 5h 窗口 / 加油包余额） */
export interface CreditSummaryVO {
  subscribed: boolean;
  planCode: string | null;
  planName: string | null;
  endTime: string | null;
  weeklyUsed: number;
  weeklyCap: number;
  windowUsed: number;
  windowCap: number;
  windowHours: number;
  tankBalance: number;
  weekStart: string;
  /** 业务批8 Q3：流水汇总条——本周/本月累计消耗（DEDUCT 周池+加油包合计，未订阅也给历史值） */
  weekSpent: number;
  monthSpent: number;
  /** 业务反馈批1015b Q12：整周期总额口径（先软后硬——只展示/预警不参与扣费闸） */
  totalQuota: number;
  termUsed: number;
}

export interface CreditSubscriptionVO {
  id: number;
  tenantId: string;
  planId: number;
  planCode: string;
  planName: string;
  startTime: string;
  endTime: string;
  status: string;
}

export interface CreditLedgerVO {
  id: number;
  tenantId: string;
  bizType: 'SUBSCRIBE' | 'BOOST' | 'DEDUCT' | 'ADJUST';
  credits: number;
  weeklyCredits: number;
  tankCredits: number;
  scene: string;
  remark: string;
  createBy: number;
  /** 业务批8 Q6：消耗人昵称（服务侧回填） */
  operatorName?: string;
  /** 额度三级管控批（Q17=1）：快照——结算时用的模型名；null=历史行（改倍率不影响已有行） */
  modelName?: string | null;
  /** 快照：结算时用的倍率（平台系数 × 手工系数）；null=历史行 */
  creditMultiplier?: number | null;
  /** 快照：结算时一轮的官方成本（元）；null=历史行 */
  unitPrice?: number | null;
  createTime: string;
}

export interface CreditPlansData {
  plans: CreditPlanVO[];
  summary: CreditSummaryVO;
  activeSubscription: CreditSubscriptionVO | null;
  /** 计费批 Q14=1：余额兜底开关（无行=关；平台总闸关闭时也按关下发） */
  walletFallbackEnabled?: boolean;
  walletFallbackGlobalEnabled?: boolean;
  hasSubscription?: boolean;
  /** 业务批8 Q4：各档位当前生效订阅租户数（planCode → count，改价影响提示） */
  planActiveCounts?: Record<string, number>;
  /** 定价中心批：当前租户可用钱包余额（元） */
  walletBalance?: number;
  /** 定价中心批：最近一次订阅已到期（无 active 订阅且曾订阅 → true） */
  subscriptionExpired?: boolean;
}

export interface MyCreditData {
  summary: CreditSummaryVO;
  recent: CreditLedgerVO[];
}

/** 套餐编辑/新增 BO（业务批8 Q4：任何参数可改；id 空=新增） */
export interface CreditPlanSaveBO {
  id?: number;
  planCode: string;
  kind: 'SUBSCRIBE' | 'BOOST';
  planName: string;
  priceYuan: number;
  weeklyCredits: number;
  windowCredits?: number;
  windowHours?: number;
  durationWeeks?: number;
  websearchLimitPerUserDaily?: number;
  /** 额度三级管控批（Q18=1）：每人每日建议积分上限；0/null=没建议 */
  suggestedDailyCreditPerUser?: number | null;
  description?: string;
  totalCredits?: number | null;
  /** 定价中心批：套餐利润 0–20% 需确认（旧调用不传，保持兼容） */
  confirmLowMargin?: boolean;
  /** 定价中心批：已有在订租户时修改条款需确认（旧调用不传，保持兼容） */
  confirmExistingSubscribers?: boolean;
}

export const getCreditPlans = (): AxiosPromise<CreditPlansData> => request({ url: `${BASE}/plans`, method: 'get' });

/** 客户页价格说明：厂商倍率行（不含成本 / 利润字段） */
export interface PriceNoteProviderMultiplierVO {
  provider: string;
  /** 厂商中文名 */
  label?: string | null;
  multiplier: number;
}

/** 客户页价格说明：模型覆盖行 */
export interface PriceNoteModelOverrideVO {
  provider: string;
  modelName: string;
  multiplier: number;
}

/** 客户页价格说明：最近调整摘要（时间 + 人话摘要） */
export interface PriceNoteChangeVO {
  time?: string | null;
  summary?: string | null;
}

/** 客户页价格说明 VO（GET /ai-credit/price-note；不含成本 / 利润 / 在订明细） */
export interface PriceNoteVO {
  defaultMultiplier: number;
  minEffectiveMultiplier: number | null;
  maxEffectiveMultiplier: number | null;
  lastAdjustedAt?: string | null;
  lastReason?: string | null;
  recentChanges?: PriceNoteChangeVO[];
  providerMultipliers?: PriceNoteProviderMultiplierVO[];
  modelOverrides?: PriceNoteModelOverrideVO[];
  rules?: string[];
}

/** 定价中心批：客户页价格说明（smartdock:aicredit:list） */
export const getPriceNote = (): AxiosPromise<PriceNoteVO> => request({ url: `${BASE}/price-note`, method: 'get' });

/** 计费运营闭环 Q2：账户总览「本周钱花在哪」四张卡（自然周，周一 00:00 GMT+8 起） */
export interface AiOverviewMetrics {
  /** 本周起点 yyyy-MM-dd */
  weekStart: string;
  weekCreditsUsed: number;
  weekWalletFallbackYuan: number;
  weekWalletFallbackCount: number;
  weekRechargeYuan: number;
  weekRechargeCount: number;
  weekCalls: number;
}

export const getOverviewMetrics = (): AxiosPromise<AiOverviewMetrics> => request({ url: `${BASE}/overview-metrics`, method: 'get' });

/** 业务批8 Q4：grant=true 赠送开通（不扣钱包），仅超管 */
export const subscribeCreditPlan = (planCode: string, grant = false) =>
  request({ url: `${BASE}/subscribe`, method: 'post', params: { planCode, grant } });

export const boostCreditPlan = (planCode: string, grant = false) => request({ url: `${BASE}/boost`, method: 'post', params: { planCode, grant } });

/** 计费批 Q13=1：套餐升配（即时生效，按剩余周期补差价）；降配被后端拒绝（到期后再选低档） */
export const changeCreditPlan = (planCode: string, grant = false) =>
  request({ url: `${BASE}/change-plan`, method: 'post', params: { planCode, grant } });

/** 计费批 Q14=1：余额兜底开关（租户级；平台总闸关时一律按关处理） */
export interface WalletFallbackState {
  enabled: boolean;
  globalEnabled: boolean;
  hasSubscription: boolean;
}

export const getWalletFallback = (): AxiosPromise<WalletFallbackState> => request({ url: `${BASE}/wallet-fallback`, method: 'get' });

export const setWalletFallback = (enabled: boolean) => request({ url: `${BASE}/wallet-fallback`, method: 'post', params: { enabled } });

/** 业务批8 Q4：套餐新增/编辑（任何参数可改，仅超管权限） */
export const saveCreditPlan = (data: CreditPlanSaveBO) => request({ url: `${BASE}/plan/save`, method: 'post', data });

export const changeCreditPlanStatus = (id: number, enabled: '0' | '1') =>
  request({ url: `${BASE}/plan/change-status`, method: 'post', params: { id, enabled } });

/** 业务批7 Q4：流水真分页（bizType/时间范围可选；返回 TableDataInfo 形态 {rows,total}）
 *  业务批8 Q6 双视角：onlyMine=只看本人消耗；userId=按人筛选（全景视角）；行带 operatorName */
export const listCreditLedger = (params?: {
  bizType?: string;
  beginTime?: string;
  endTime?: string;
  onlyMine?: boolean;
  userId?: number;
  pageNum?: number;
  pageSize?: number;
}): AxiosPromise<{ rows: CreditLedgerVO[]; total: number }> => request({ url: `${BASE}/ledger`, method: 'get', params });

/** 业务批8 Q6：按人筛选下拉——近 90 天有流水的操作人 */
export const listLedgerUsers = (): AxiosPromise<Array<{ userId: number; nickName: string }>> =>
  request({ url: `${BASE}/ledger/users`, method: 'get' });

/** 业务批8 Q2 / 额度三级管控批 Q13=1 + Q22=1：模型倍率表一行
 *  ——「相对价」只给人看，「约积分/轮」才是真扣 */
export interface ModelRateVO {
  configId: number;
  provider: string;
  modelName: string;
  isDefault: boolean;
  /** 是不是相对价的分母（平台默认模型） */
  isBaseline: boolean;
  /** 免费档（FIXED_PER_CALL 且单价 0） */
  free: boolean;
  /** 相对价：比基准模型贵多少倍；算不出成本时为 null（界面显示「—」） */
  relativePrice: number | null;
  /** 约积分/轮（真扣 = 显式积分价即最终价；旧模型 = 一轮成本 × 100 × 平台系数 × 手工系数）；免费/算不出时 0 */
  perRound: number;
  /** 手工系数（null=自动或不可调）；1 与 null 等价 */
  manualFactor: number | null;
  /** 能不能手工倍率编辑（false=显式积分价 / 显式免费 / 缺价行，页面只读） */
  manualAdjustable?: boolean;
  /** auto / manual —— 改过的人带「恢复自动」；fixed = 按积分价 / 免费 / 缺价，不可调倍率 */
  source: 'auto' | 'manual' | 'fixed';
  /** 成本算不算得出来（false 时前端显示「—」而不是 0） */
  costKnown?: boolean;
  /** 积分优先（2026-12-29）：这行约积分/轮的来源 —— CREDIT_PRICE / CNY_FALLBACK / FREE / MISSING */
  pricingSource?: 'CREDIT_PRICE' | 'CNY_FALLBACK' | 'FREE' | 'MISSING' | string;
}

/** 倍率表整包（Q22=1：平台系数要跟着返回，否则表头解释不了扣分怎么来的） */
export interface ModelRateBundle {
  rows: ModelRateVO[];
  platformFactor: number;
  /** 2026-12-17 模型倍率板 Q1-1：平台统一标准轮成本（元/轮），默认 0.05 */
  standardRoundCost?: number;
}

export const getModelRates = (): AxiosPromise<ModelRateBundle> => request({ url: `${BASE}/model-rates`, method: 'get' });

/** 修改平台标准轮成本（仅平台管理员；范围 0.0001–1000 元/轮） */
export const updateStandardRoundCost = (standardRoundCost: number) =>
  request({ url: `${BASE}/standard-round-cost`, method: 'post', data: { standardRoundCost } });

/** Q13=1：改某个模型的手工系数（不传 = 恢复自动） */
export const updateModelMultiplier = (configId: number, multiplier?: number | null) =>
  request({ url: `${BASE}/model-rates/multiplier`, method: 'post', params: { configId, multiplier } });

export const getMyCreditSummary = (): AxiosPromise<MyCreditData> => request({ url: `${BASE}/my-summary`, method: 'get' });
