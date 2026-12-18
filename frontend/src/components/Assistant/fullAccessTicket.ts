/**
 * 完全访问风险确认回执缓存（业务走向板 Q7 D3，2026-12-16）。
 *
 * <p>服务端签发回执绑定当前用户+租户，默认 30 分钟；这里只放内存不落 localStorage
 * （刷新即重新确认更稳妥）。失败 fail-closed 返回空串：调用方继续发请求时后端解析器
 * 缺回执会降级「逐项确认」，不会静默放行。快过期前 30 秒自动换新。</p>
 */
import type { AssistantFullAccessTicketVO } from '@/api/smartdock/ai/types';
import { getToken } from '@/utils/auth';

const RENEW_MARGIN_MS = 30_000;
const DEFAULT_TTL_MS = 30 * 60_000;

let cache: { token: string; ticket: string; expiresAt: number } | null = null;

function sessionToken(): string {
  try {
    return getToken() || '';
  } catch {
    return '';
  }
}

/** 取可用回执（必要时向服务端申请）；拿不到返回 ''，不清空旧值策略只保留未过期项。
 *  缓存按当前登录 token 绑定：切账号/登出后绝不返回上一账号的回执（后端会因属主不符
 *  降级 ask，但前端若仍凭旧回执自动确认 HITL 就会绕过后端降级——P1-4）。 */
export async function ensureFullAccessTicket(force = false): Promise<string> {
  const token = sessionToken();
  if (!token) {
    cache = null;
    return '';
  }
  if (!force && cache && cache.token === token && cache.expiresAt - RENEW_MARGIN_MS > Date.now()) {
    return cache.ticket;
  }
  try {
    // 动态载入：避免本模块被状态机单测（node 环境）加载时连带拉起 request→router→window
    const { issueAssistantFullAccessTicket } = await import('@/api/smartdock/ai');
    const res = (await issueAssistantFullAccessTicket()) as unknown;
    // 等待期间切换账号/登出：旧请求的回执绝不写进当前会话缓存（否则新账号可能凭它跳过确认）
    if (sessionToken() !== token) {
      return '';
    }
    const body = (res ?? {}) as { data?: Partial<AssistantFullAccessTicketVO> };
    const data = (body.data ?? (res as Partial<AssistantFullAccessTicketVO>)) || {};
    const ticket = typeof data.ticket === 'string' ? data.ticket.trim() : '';
    const expiresAt = Number(data.expiresAt);
    if (!ticket) {
      cache = null;
      return '';
    }
    cache = {
      token,
      ticket,
      expiresAt: Number.isFinite(expiresAt) && expiresAt > 0 ? expiresAt : Date.now() + DEFAULT_TTL_MS
    };
    return ticket;
  } catch {
    cache = null;
    return '';
  }
}

/** 退出/切换账号或单测用 */
export function clearFullAccessTicket(): void {
  cache = null;
}
