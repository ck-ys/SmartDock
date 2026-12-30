/**
 * 参数设置展示口径（Q4.9）：
 * - 默认密码类配置不把明文值直接印到表格里；
 * - 布尔裸值 true / false 显示「是 / 否」；其余值原样保留。
 */
const SECRET_CONFIG_KEYS = new Set(['sys.user.initPassword']);

export function isSecretConfigKey(configKey?: string | null): boolean {
  return SECRET_CONFIG_KEYS.has(String(configKey ?? '').trim());
}

export function configValueText(configKey?: string | null, configValue?: string | null): string {
  const raw = String(configValue ?? '');
  if (isSecretConfigKey(configKey)) {
    return raw.trim() ? '已设置' : '—';
  }
  const trimmed = raw.trim();
  if (trimmed.toLowerCase() === 'true') return '是';
  if (trimmed.toLowerCase() === 'false') return '否';
  return raw;
}
