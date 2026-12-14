import request from '@/utils/request';
import type { AxiosPromise } from 'axios';
import type { MarketCatalog, MarketCheckResult, MarketDetail, MarketKind, MarketSource } from './types';

export type { MarketCatalog, MarketCheckResult, MarketDetail, MarketItem, MarketKind, MarketPayloadSkill, MarketPayloadSummary, MarketSource } from './types';

/**
 * 扩展市场 API（平台转向 STEP 3 · 工单 F3 §2；契约见 B6 §4，字段名一字不差）。
 * 业务错误走 HTTP 200，状态在 body.code；成功 code=200。读接口登录即可（agentws:workspace:use），
 * 写接口按扩展类型收权限，连接器只给超管——前端不重复判，按钮禁用态听后端下发的 canInstall。
 */
const BASE = '/smartdock/market';

/** 目录 + 来源 + 我的安装态；q 搜名称/摘要/标签，kind 过滤类型（空串 = 不过滤） */
export const getMarketCatalog = (q?: string, kind?: MarketKind | ''): AxiosPromise<MarketCatalog> =>
  request({ url: `${BASE}/catalog`, method: 'get', params: { q, kind } });

/** 单个扩展全量（描述 / 更新日志 / 载荷摘要 / 我能不能装） */
export const getMarketDetail = (extKey: string): AxiosPromise<MarketDetail> => request({ url: `${BASE}/detail/${extKey}`, method: 'get' });

/** 装最新兼容版本 */
export const installExtension = (extKey: string): AxiosPromise<void> => request({ url: `${BASE}/install`, method: 'post', data: { extKey } });

/** 启用 / 停用（已装的） */
export const toggleExtension = (extKey: string, enabled: boolean): AxiosPromise<void> =>
  request({ url: `${BASE}/toggle`, method: 'post', data: { extKey, enabled } });

/** 更新到最新 */
export const updateExtension = (extKey: string): AxiosPromise<void> => request({ url: `${BASE}/update`, method: 'post', data: { extKey } });

/** 卸载（保留数据） */
export const uninstallExtension = (extKey: string): AxiosPromise<void> => request({ url: `${BASE}/uninstall`, method: 'post', data: { extKey } });

/** 重灌官方源并重算「有更新」；返回更新个数与检查时间 */
export const checkMarketUpdates = (): AxiosPromise<MarketCheckResult> => request({ url: `${BASE}/check`, method: 'post' });

/** 来源清单（超管面板用） */
export const getMarketSources = (): AxiosPromise<MarketSource[]> => request({ url: `${BASE}/sources`, method: 'get' });

/** 新增自定义源（manifest = 清单 JSON 字符串，≤200KB，超管） */
export const addMarketSource = (name: string, manifest: string): AxiosPromise<void> =>
  request({ url: `${BASE}/sources`, method: 'post', data: { name, manifest } });

/** 删源（保留已安装；官方源后端拒绝），超管 */
export const deleteMarketSource = (id: string): AxiosPromise<void> => request({ url: `${BASE}/sources/${id}/delete`, method: 'post' });
