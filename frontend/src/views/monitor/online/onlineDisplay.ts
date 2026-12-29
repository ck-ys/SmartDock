/**
 * 在线用户展示兜底（Q4.28）：
 * - 操作系统不再整句照搬 UA 解析出的英文 or 句，转成可读系统名；
 * - 登录地点「内网IP」改「局域网地址」。
 */
export function osDisplayName(os?: string | null): string {
  const raw = String(os ?? '').trim();
  if (!raw || /^unknown$/i.test(raw)) return '未知';
  if (/^mac os x/i.test(raw)) return 'macOS';
  const both = raw.match(/^(.+?)\s+or\s+Windows Server\s+(.+)$/i);
  if (both) return `${both[1].trim()} / Server ${both[2].trim()}`;
  return raw;
}

export function loginLocationText(location?: string | null): string {
  const raw = String(location ?? '').trim();
  if (!raw) return '—';
  if (raw === '内网IP') return '局域网地址';
  return raw;
}
