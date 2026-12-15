import request from '@/utils/request';
import type { AxiosPromise } from 'axios';

/**
 * 业务模块目录 / 开关（平台主批 F1）：字段名与后端 ModuleVo / ModuleSwitchResult 一字不差。
 * 业务错误走 HTTP 200，状态在 body.code；成功 code=200。开关接口 reason 必填（2–64 字）。
 */
export type ModuleKey = 'profile' | 'billing' | 'risk' | 'mission' | 'file_security';

/** '0'=开，'1'=关（与 sys_module.status 同口径） */
export type ModuleStatus = '0' | '1';

/** 部署级熔断项（运维开关）：on=false 表示运维把这一项停了，模块虽开着对应功能也不生效 */
export interface ModuleBreakerItem {
  itemKey: string;
  label: string;
  on: boolean;
}

export interface ModuleVo {
  moduleKey: ModuleKey;
  /** 画像 / 计费 / 风控 / 任务 / 文件安全（短名） */
  label: string;
  /** 一句话说明 */
  description: string;
  enabled: boolean;
  /** 硬依赖：打开它之前必须先打开的 */
  dependsOn: ModuleKey[];
  /** 依赖它的模块（硬依赖） */
  dependents: ModuleKey[];
  /** 可选集成：缺了只降级，不阻止（后端随目录下发；老版本后端不下发时按没有处理） */
  optionalIntegrations?: ModuleKey[];
  /** 部署级熔断项：有关着的项时页面要显示「部署级熔断」，不假装这个模块完整开着 */
  breakers?: ModuleBreakerItem[];
  /** 企业后台里的入口路由 */
  entryPath: string;
  /** 现在能不能直接关 */
  canDisable: boolean;
  /** 开着的、依赖它的模块——这些没关之前它关不了 */
  disableBlockedBy: ModuleKey[];
  version?: number;
  updatedAt?: string;
}

export interface ModuleRestorePoint {
  batchId: string;
  closedAt: string;
  modules: ModuleKey[];
}

export interface ModuleCatalog {
  /** 固定 5 个、顺序 profile,billing,risk,mission,file_security */
  modules: ModuleVo[];
  /** 当前登录者能不能改开关（owner / 平台管理员，且带 smartdock:module:edit 权限点，服务端判） */
  canEdit: boolean;
  /** 有没有 smartdock:module:edit 权限点（能不能看审计） */
  hasEditPermission: boolean;
  deploymentMode: 'solo' | 'shared' | 'org';
  /** 没权限时该找谁 */
  editHint: string;
  restorePoint: ModuleRestorePoint | null;
}

export interface ModuleChange {
  moduleKey: ModuleKey;
  label: string;
  before: ModuleStatus;
  after: ModuleStatus;
}

export interface ModuleSwitchResult {
  /** 这次实际动了的，按执行顺序；没动就是 [] */
  changed: ModuleChange[];
  batchId?: string;
  /** 改完之后五个模块的状态 */
  after: Record<ModuleKey, boolean>;
  restoreAvailable?: boolean;
  restorePoint?: ModuleRestorePoint | null;
}

export interface ModuleAuditRow {
  id: number | string;
  moduleKey: ModuleKey | string;
  action: string;
  beforeStatus: string;
  afterStatus: string;
  version?: number;
  batchId?: string;
  actorUserId?: string;
  actorName?: string;
  actorIp?: string;
  reason?: string;
  createdAt?: string;
}

export interface ModuleAuditPage {
  rows: ModuleAuditRow[];
  total: number;
}

export interface ModuleSwitchPayload {
  moduleKey: ModuleKey;
  status: ModuleStatus;
  /** 2–64 字，必填 */
  reason: string;
  cascade?: boolean;
}

export interface ModulePresetPayload {
  preset: 'MINIMAL' | 'CLOSE_ALL';
  reason?: string;
}

export interface ModuleAuditQuery {
  moduleKey?: string;
  pageNum?: number;
  pageSize?: number;
}

const BASE = '/smartdock/module';

/** 业务模块目录（登录即可读） */
export const getModuleCatalog = (): AxiosPromise<ModuleCatalog> => request({ url: `${BASE}/list`, method: 'get' });

/** 单个模块开关；cascade=true 时按硬依赖连带打开 / 关闭 */
export const switchModule = (data: ModuleSwitchPayload): AxiosPromise<ModuleSwitchResult> => request({ url: `${BASE}/switch`, method: 'put', data });

/** 套用推荐组合：MINIMAL=画像 + 任务，CLOSE_ALL=五个都关 */
export const applyModulePreset = (data: ModulePresetPayload): AxiosPromise<ModuleSwitchResult> =>
  request({ url: `${BASE}/preset`, method: 'post', data });

/** 恢复「关闭全部业务」留下的那组（只开当时开着的） */
export const restoreLastModules = (batchId: string): AxiosPromise<ModuleSwitchResult> =>
  request({ url: `${BASE}/restore-last`, method: 'post', data: { batchId } });

/** 开关记录（需要 smartdock:module:edit 权限点） */
export const listModuleAudit = (params?: ModuleAuditQuery): AxiosPromise<ModuleAuditPage> => request({ url: `${BASE}/audit`, method: 'get', params });
