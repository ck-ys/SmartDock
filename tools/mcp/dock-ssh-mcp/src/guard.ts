/**
 * 危险命令守卫 + 审计日志脱敏（纯函数，便于单测）。
 * 注意：守卫只是防误触，不是安全边界；真正的权限边界是 SSH 账号与云安全组。
 */

export interface GuardHit {
  why: string;
  hint: string;
}

const DESTRUCTIVE: Array<{ re: RegExp; why: string }> = [
  { re: /\brm\s+(?:-[A-Za-z]+\s+)*-[A-Za-z]*(?:r[A-Za-z]*f|f[A-Za-z]*r)[A-Za-z]*\b/i, why: '递归强删文件（rm -rf）' },
  { re: /\brm\s+(?:-[rR]\s+.*-[fF]\b|-[fF]\s+.*-[rR]\b)/i, why: '递归强删文件（rm -r -f）' },
  { re: /\b(mkfs|mkfs\.[a-z0-9]+|wipefs)\b/i, why: '格式化文件系统' },
  { re: /\b(shutdown|reboot|halt|poweroff)\b/i, why: '关机/重启主机' },
  { re: /\bdd\s+if=/i, why: 'dd 裸写磁盘' },
  { re: /\b(drop\s+(database|table|schema)|truncate\s+table)\b/i, why: '删库/清表' },
  { re: /\b(flushall|flushdb)\b/i, why: '清空 Redis' },
  { re: /\bdocker(?:\s+compose|-compose)?\s+(down|rmi)\b/i, why: '停/删全部容器或镜像' },
  { re: /\bdocker\s+(rm|stop|kill|rmi|system\s+prune|volume\s+(rm|prune))\b/i, why: '删除/停止容器、镜像或卷' },
  { re: /\bsystemctl\s+(stop|disable|mask)\b/i, why: '停止/禁用系统服务' },
  { re: /\bkill\s+-9\b/i, why: '强杀进程（kill -9）' },
  { re: /\bcrontab\s+-r\b/i, why: '清空定时任务' },
];

export function findDestructive(command: string): GuardHit | null {
  const hit = DESTRUCTIVE.find((d) => d.re.test(command));
  if (!hit) return null;
  return {
    why: hit.why,
    hint: '如果确认要执行，请重试并显式传入 confirm: true。',
  };
}

/** 审计日志只留一行摘要；顺手抹掉 KEY=VALUE 形式的常见口令/令牌。 */
export function redactAuditCommand(raw: string): string {
  const oneLine = raw.replace(/\s+/g, ' ').trim();
  const redacted = oneLine
    .replace(
      /\b([A-Za-z0-9_]*(?:PASSWORD|PASSWD|PASSPHRASE|TOKEN|SECRET|API_KEY)[A-Za-z0-9_]*)=('[^']*'|"[^"]*"|\S+)/gi,
      '$1=***',
    )
    .replace(/(--(?:password|passwd|token|secret|api-key)(?:\s+|=))(\S+)/gi, '$1***');
  return redacted.slice(0, 400);
}
