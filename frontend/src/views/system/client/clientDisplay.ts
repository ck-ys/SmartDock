/**
 * 客户端管理展示口径（Q4.10）：客户端密钥只显示掩码，不明文上屏。
 */
export function maskClientSecret(secret?: string | null): string {
  return String(secret ?? '').trim() ? '••••••' : '—';
}
