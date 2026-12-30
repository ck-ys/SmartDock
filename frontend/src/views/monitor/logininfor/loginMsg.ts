/**
 * 登录日志操作描述兜底（Q4.14）：
 * 后端语言资源未切换时，英文退出描述在前端补成中文；其他值一律原样返回，不遮盖。
 */
const LOGIN_MSG_FALLBACK: Readonly<Record<string, string>> = {
  'Exit successful': '退出成功'
};

export function loginMsgText(msg?: string | null): string {
  const raw = String(msg ?? '');
  const trimmed = raw.trim();
  if (trimmed && LOGIN_MSG_FALLBACK[trimmed]) return LOGIN_MSG_FALLBACK[trimmed];
  return raw;
}
