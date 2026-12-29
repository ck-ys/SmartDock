/**
 * OSS 配置展示口径（Q4.11）：桶权限类型枚举改中文，未知值保留原文。
 */
export const OSS_ACCESS_POLICY_LABELS: Readonly<Record<string, string>> = {
  '0': '私有读',
  '1': '公开读',
  '2': '自定义'
};

export function ossAccessPolicyLabel(policy?: string | null): string {
  const raw = String(policy ?? '').trim();
  if (!raw) return '—';
  return OSS_ACCESS_POLICY_LABELS[raw] || raw;
}
