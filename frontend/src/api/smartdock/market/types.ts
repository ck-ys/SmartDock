/**
 * 扩展市场的类型（工单 F3 §2 / B6 §4 契约；字段名与后端 VO 一字不差，不许改名）。
 * 业务错误走 HTTP 200，状态在 body.code，成功 code=200；页面只管读 data。
 */

export type MarketKind = 'SKILL_PACK' | 'CONNECTOR' | 'THEME';

/** 目录里的一条扩展（卡片直接吃它） */
export interface MarketItem {
  /** 稳定键，如 meeting-notes-pack（小写英数中划线） */
  extKey: string;
  kind: MarketKind;
  name: string;
  summary: string;
  tags: string[];
  /** 来源里的最新版 */
  version: string;
  minAppVersion: string;
  /** 当前应用版本 >= minAppVersion */
  compatible: boolean;
  /** 不兼容时的人话，如「需要 SmartDock 1.13.0 及以上，当前 1.12.0」 */
  incompatibleReason?: string;
  installed: boolean;
  installedVersion?: string;
  /** 已装：true 启用 / false 停用；未装为 null / undefined */
  enabled?: boolean;
  /** 已装且 version > installedVersion */
  updateAvailable: boolean;
  sourceKey: string;
  sourceName: string;
  /** 来源已删但还装着 */
  sourceMissing?: boolean;
  /** 兼容 + 有权限（连接器非超管 = false） */
  canInstall: boolean;
  /** 有没有这类扩展的写权限；已装项的启停 / 更新 / 卸载看它，不看 canInstall——已装项即使不兼容也应能卸载 */
  canManage: boolean;
  /** 没权限时的人话，如「连接器由平台管理员安装」 */
  permissionHint?: string;
}

/** 一个扩展来源 */
export interface MarketSource {
  id: string;
  sourceKey: string;
  name: string;
  kind: 'OFFICIAL' | 'CUSTOM';
  builtin: boolean;
  extensionCount: number;
  updatedAt?: string;
}

/** GET /catalog 的返回：应用版本 + 来源 + 目录（含我的安装态） */
export interface MarketCatalog {
  appVersion: string;
  sources: MarketSource[];
  items: MarketItem[];
}

/** 技能包载荷：装进来的是哪几个技能、最低什么角色 */
export interface MarketPayloadSkill {
  skillId: string;
  name: string;
  minRole: string;
}

/** GET /detail/{extKey} 的载荷摘要：按类型只填相关字段 */
export interface MarketPayloadSummary {
  skills?: MarketPayloadSkill[];
  transportType?: string;
  /** 服务主机：只给「协议 + 主机（有端口带端口）」，不给完整地址 */
  url?: string;
  readOnly?: string;
  palette?: string;
}

/** 单个扩展全量（MarketItem + 详情三件） */
export interface MarketDetail extends MarketItem {
  description: string;
  changelog: string;
  payloadSummary: MarketPayloadSummary;
}

/** POST /check 的返回 */
export interface MarketCheckResult {
  updates: number;
  checkedAt: string;
}
