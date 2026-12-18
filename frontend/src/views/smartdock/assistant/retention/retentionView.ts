/**
 * Q20 数据保留口径展示纯函数（数据保留说明页）。
 *
 * 数字全部来自后端 `GET /assistant/retention/policy`，缺失显示 `--`、complete=false，
 * 不拿写死的 90/180/30 冒充后端下发；固定规则句（全体成员生效 / 个人收件箱提醒 / 置顶会话不清理 /
 * 非合规声明）按板 Q20-1 写清。
 */

export interface RetentionPolicyRaw {
  messageRetentionDays?: unknown;
  messageDays?: unknown;
  messagesDays?: unknown;
  sessionRetentionDays?: unknown;
  sessionDays?: unknown;
  sessionsDays?: unknown;
  writeAuditRetentionDays?: unknown;
  writeAuditDays?: unknown;
  auditDays?: unknown;
  workspaceRetentionDays?: unknown;
  workspaceDays?: unknown;
  remindBeforeDays?: unknown;
  remindBeforeExpiryDays?: unknown;
  reminderAdvanceDays?: unknown;
  appliesToAllMembers?: unknown;
  pinnedSessionExempt?: unknown;
}

export interface RetentionPolicyItemView {
  key: 'message' | 'session' | 'writeAudit' | 'workspace';
  label: string;
  value: string;
  desc: string;
}

export interface RetentionPolicyView {
  items: RetentionPolicyItemView[];
  notes: string[];
  complete: boolean;
  disclaimer: string;
}

function pickPositiveNumber(...values: unknown[]): number | null {
  for (const value of values) {
    if (value === null || value === undefined || value === '') continue;
    const n = Number(value);
    if (Number.isFinite(n) && n > 0) return n;
  }
  return null;
}

/** 有效保留天数 → `N 天`，否则 `--` */
export function formatRetentionDays(value: unknown): string {
  const n = pickPositiveNumber(value);
  return n === null ? '--' : `${n} 天`;
}

export function buildRetentionPolicyView(raw: RetentionPolicyRaw | null | undefined): RetentionPolicyView {
  const p = raw && typeof raw === 'object' ? raw : {};
  const messageDays = pickPositiveNumber(p.messageRetentionDays, p.messageDays, p.messagesDays);
  const sessionDays = pickPositiveNumber(p.sessionRetentionDays, p.sessionDays, p.sessionsDays);
  const writeAuditDays = pickPositiveNumber(p.writeAuditRetentionDays, p.writeAuditDays, p.auditDays);
  const workspaceDays = pickPositiveNumber(p.workspaceRetentionDays, p.workspaceDays);
  const remindDays = pickPositiveNumber(p.remindBeforeDays, p.remindBeforeExpiryDays, p.reminderAdvanceDays);

  const items: RetentionPolicyItemView[] = [
    {
      key: 'message',
      label: '消息',
      value: formatRetentionDays(messageDays),
      desc: '到期清理后不再保留消息正文'
    },
    {
      key: 'session',
      label: '会话',
      value: formatRetentionDays(sessionDays),
      desc: '按最后活动时间计算；置顶会话不清理'
    },
    {
      key: 'writeAudit',
      label: '写操作审计',
      value: formatRetentionDays(writeAuditDays),
      desc: '管理员在审计页可查动作与摘要（不含工具参数）'
    },
    {
      key: 'workspace',
      label: '工作区',
      value: formatRetentionDays(workspaceDays),
      desc: '超过保留期未访问的工作区自动清理'
    }
  ];

  const notes = [
    '以上保留口径对全体成员生效（不区分是否离职）',
    remindDays !== null ? `到期前 ${remindDays} 天在个人收件箱提醒一次` : '到期前在个人收件箱提醒一次',
    '置顶会话不清理'
  ];

  return {
    items,
    notes,
    complete: messageDays !== null && sessionDays !== null && writeAuditDays !== null && workspaceDays !== null,
    disclaimer: '以上说明便于内部审计与追溯，不构成合规认证。'
  };
}
