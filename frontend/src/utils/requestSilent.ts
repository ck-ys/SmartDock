/**
 * 静默通道判定（request.ts 响应拦截器用）：
 * - `custom.silent === true`：所有业务码静默（后台轮询等）
 * - `custom.silentCodes = [403]`：只静默指定业务码，其余码（401/409/500…）照常弹提示
 */
export function isSilentCode(custom: unknown, code: number): boolean {
  const c = custom as { silent?: unknown; silentCodes?: unknown } | undefined;
  if (c?.silent === true) return true;
  return Array.isArray(c?.silentCodes) && c.silentCodes.map(Number).includes(Number(code));
}
