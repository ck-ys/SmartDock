/**
 * 被挡说明卡「我需要这个能力」登记接口（沙箱拍板 Q2 案 2 / 契约 §1-C）。
 *
 * <p>只登记一次需求，不执行任何其他操作；契约：
 * POST /assistant/blocked-capability/need，请求 `{threadId, need}`（need 可为空），
 * 返回 R<{ok:true, recorded:true}>。卡内自己显示「已登记 / 重试」，失败不弹全局错误条。</p>
 */
import request from '@/utils/request';
import { threadHeaders } from './threadHeaders';

export interface BlockedCapabilityNeedResult {
  ok: boolean;
  recorded: boolean;
}

export function reportBlockedCapabilityNeed(threadId: string, need: string): Promise<BlockedCapabilityNeedResult> {
  return request({
    url: '/assistant/blocked-capability/need',
    method: 'post',
    // 多实例批 0：带 threadId 的助手请求统一下发会话粘性头；按钮自身已防重复，关掉 500ms 同载荷拦截让失败重试可用
    headers: { ...threadHeaders(threadId), repeatSubmit: false },
    data: { threadId, need },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? { ok: false, recorded: false }) as BlockedCapabilityNeedResult);
}

/** 管理台被挡记录计数（只给管理员看；平台超管跨租户，租户管理员只统计本租户） */
export interface BlockedCapabilityStatsVo {
  todayCount: number;
  tenantTodayCount: number;
  total: number;
  byDay: Array<{ day: string; count: number }>;
  byTenant: Array<{ tenantId: string; tenantName: string; count: number }>;
}

/**
 * GET /assistant/admin/blocked-capability/stats?days=7
 * 后端权限 smartdock:assistant:runtime + SandboxAccessResolver 读校验；静默交由卡片内联展示错误。
 */
export function getBlockedCapabilityStats(days = 7): Promise<BlockedCapabilityStatsVo | null> {
  return request({
    url: '/assistant/admin/blocked-capability/stats',
    method: 'get',
    params: { days },
    custom: { silent: true }
  }).then((r: any) => (r?.data ?? null) as BlockedCapabilityStatsVo | null);
}
