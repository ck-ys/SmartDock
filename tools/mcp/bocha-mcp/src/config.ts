/**
 * 配置全部来自环境变量（由 gitignored 的 .zcode/config.json 注入）。
 * 任何情况下都不把 API KEY 写进返回值、错误文案或日志。
 */

export interface BochaConfig {
  apiKey: string;
  /** 例如 https://api.bocha.cn（不带尾部 /） */
  baseUrl: string;
  timeoutMs: number;
}

export type LoadConfigResult =
  | { ok: true; config: BochaConfig }
  | { ok: false; error: string };

export const DEFAULT_BASE_URL = 'https://api.bocha.cn';
export const DEFAULT_TIMEOUT_MS = 30_000;

export function loadConfig(env: NodeJS.ProcessEnv = process.env): LoadConfigResult {
  const apiKey = (env.BOCHA_API_KEY || '').trim();
  if (!apiKey) {
    return {
      ok: false,
      error:
        '未配置博查 API KEY：请在 .zcode/config.json 的 mcp.servers.bocha.env 填写 BOCHA_API_KEY（在 https://open.bocha.cn 的 API KEY 管理页获取），保存后重开 ZCode 会话。',
    };
  }
  if (/\s/.test(apiKey)) {
    return { ok: false, error: 'BOCHA_API_KEY 不能包含空白字符，请检查配置。' };
  }

  const baseRaw = (env.BOCHA_BASE_URL || DEFAULT_BASE_URL).trim();
  let baseUrl: string;
  try {
    const u = new URL(baseRaw);
    if (u.protocol !== 'http:' && u.protocol !== 'https:') {
      return { ok: false, error: `BOCHA_BASE_URL 必须是 http(s) 地址，当前值：${baseRaw}` };
    }
    baseUrl = baseRaw.replace(/\/+$/, '');
  } catch {
    return { ok: false, error: `BOCHA_BASE_URL 不是合法地址，当前值：${baseRaw}` };
  }

  const timeoutRaw = (env.BOCHA_TIMEOUT_MS || String(DEFAULT_TIMEOUT_MS)).trim();
  const timeoutMs = Number(timeoutRaw);
  if (!/^\d+$/.test(timeoutRaw) || !Number.isInteger(timeoutMs) || timeoutMs < 1000 || timeoutMs > 120_000) {
    return { ok: false, error: `BOCHA_TIMEOUT_MS 必须是 1000–120000 的整数，当前值：${timeoutRaw || '(空)'}` };
  }

  return { ok: true, config: { apiKey, baseUrl, timeoutMs } };
}

/** 对外展示的配置摘要（永不含 API KEY）。 */
export function describeConfig(config: BochaConfig): Record<string, unknown> {
  return {
    baseUrl: config.baseUrl,
    timeoutMs: config.timeoutMs,
    apiKeyConfigured: true,
    auth: 'Bearer ***',
  };
}
