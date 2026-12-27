/**
 * 设置旧地址兼容重定向（Q4-1 / 2026-12-18 大批次 2 Q8-1）。
 *
 * - `/agent/caps?s=skills|tools|mcp|knowledge` → `/agent/settings?s=<分节>`（保留非敏感附加参数，如 `skill`）；
 * - `/agent/caps?s=automation` → `/agent/automation`（原行为不变）；
 * - `/agent/caps` 其它分节 / 空值不拦截（能力中心独立页 / 工作台概览页承接）；
 * - `/ai/assistant-caps`（旧后台能力中心六节管理页）按 Q4 统一到设置：技能/工具/MCP/记忆 → 设置分节，
 *   自动化 → `/agent/automation`，审计 / 空值 / 未知 → `/agent/caps` 概览页；
 * - `/agent/deployment` 保持独立页，不拦截。
 * 敏感参数（token / password / secret / cookie 等）一律丢弃，不带到新地址。
 */
export interface SettingsRedirectTarget {
  path: string;
  query?: Record<string, string>;
}

const CAPS_SETTINGS_SECTIONS = new Set(['skills', 'tools', 'mcp', 'knowledge']);

const SENSITIVE_QUERY_KEYS = new Set([
  'token',
  'access_token',
  'refresh_token',
  'id_token',
  'password',
  'passwd',
  'pwd',
  'secret',
  'api_key',
  'apikey',
  'key',
  'authorization',
  'cookie',
  'session',
  'sessionid',
  'sid',
  'credential',
  'credentials'
]);

function isSensitiveKey(key: string): boolean {
  return SENSITIVE_QUERY_KEYS.has(key.toLowerCase());
}

function normalizeQuery(raw: Record<string, unknown> | undefined): Record<string, string> {
  const out: Record<string, string> = {};
  if (!raw) return out;
  for (const [key, value] of Object.entries(raw)) {
    if (value == null) continue;
    if (typeof value === 'string') {
      if (value !== '') out[key] = value;
    } else if (typeof value === 'number' || typeof value === 'boolean') {
      out[key] = String(value);
    } else if (Array.isArray(value)) {
      const first = value.find((v) => v != null);
      if (first != null) out[key] = String(first);
    }
  }
  return out;
}

/** 命中旧设置地址返回跳转目标；其它路径返回 null（不拦截） */
export function legacySettingsRedirect(
  path: string,
  query?: Record<string, unknown>
): SettingsRedirectTarget | null {
  const cleanPath = String(path || '').replace(/\/+$/, '') || '/';
  const q = normalizeQuery(query);

  if (cleanPath === '/agent/caps' && q.s === 'automation') {
    return { path: '/agent/automation' };
  }

  if (cleanPath === '/agent/caps' && q.s && CAPS_SETTINGS_SECTIONS.has(q.s)) {
    const safe: Record<string, string> = {};
    for (const [key, value] of Object.entries(q)) {
      if (key === 's' || isSensitiveKey(key)) continue;
      safe[key] = value;
    }
    return { path: '/agent/settings', query: { ...safe, s: q.s } };
  }

  // 一致性 P2-2（Q4 统一到设置）：旧后台 /ai/assistant-caps 六节管理页不再保留
  if (cleanPath === '/ai/assistant-caps') {
    if (q.s === 'automation') {
      return { path: '/agent/automation' };
    }
    if (q.s && (CAPS_SETTINGS_SECTIONS.has(q.s) || q.s === 'memory')) {
      const safe: Record<string, string> = {};
      for (const [key, value] of Object.entries(q)) {
        if (key === 's' || isSensitiveKey(key)) continue;
        safe[key] = value;
      }
      return { path: '/agent/settings', query: { ...safe, s: q.s } };
    }
    // audit 没有独立设置分节：去概览页（审计卡仍指到 /ai/assistant-audit）
    return { path: '/agent/caps' };
  }

  return null;
}
