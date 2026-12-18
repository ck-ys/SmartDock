/**
 * 能力权限三档开关纯逻辑（设置与作用域板 Q8-1 / Q19-1，2026-12-16）。
 *
 * 每项能力只有三档人话：成员可用 / 仅管理员 / 停用。
 * - 高危默认仅管理员（管理员改成「成员可用」后，每次危险调用仍弹确认卡并记账）；
 * - 个人 / 团队·公司只取消角色档，不能越过租户「停用 / 仅管理员」硬底线；
 * - 旧 tool_gate 值域不变：off / member / admin（后端整列覆盖语义）。
 */
export type CapTier = 'member' | 'admin' | 'off';

export interface CapGateRowLike {
  toolNames: string[];
  builtinLevel: number;
  riskLevel: 'low' | 'mid' | 'high' | string;
  locked?: boolean;
  override?: string | null;
}

export const CAP_TIER_OPTIONS: ReadonlyArray<{ key: CapTier; label: string; desc: string }> = [
  { key: 'member', label: '成员可用', desc: '租户内所有成员都能用；危险写操作每次仍弹确认卡并记账' },
  { key: 'admin', label: '仅管理员', desc: '只有管理员能让助手做这件事' },
  { key: 'off', label: '停用', desc: '任何会话里都不会再出现' }
];

export const CAP_TIER_LABEL: Record<CapTier, string> = {
  member: '成员可用',
  admin: '仅管理员',
  off: '停用'
};

/** 个人 / 团队·公司「平台能力全开」的边界口径（Q19-1） */
export const CAP_HARD_LINE_NOTE =
  '个人 / 团队·公司：平台内置能力全开，但不能越过租户「停用 / 仅管理员」硬底线；业务工具仍由角色菜单权限控制，关闭模块仍不可用。';

export function isCapTier(v: unknown): v is CapTier {
  return v === 'member' || v === 'admin' || v === 'off';
}

export function capTierLabel(tier: CapTier): string {
  return CAP_TIER_LABEL[tier];
}

/** 默认档：代码强制项/内置仅管理员/高危 = 仅管理员；其余低中危 = 成员可用 */
export function defaultCapTier(row: Pick<CapGateRowLike, 'builtinLevel' | 'riskLevel' | 'locked'>): CapTier {
  if (row.locked || Number(row.builtinLevel) >= 2) return 'admin';
  if (row.riskLevel === 'high') return 'admin';
  return 'member';
}

/** 当前生效档：草稿有覆盖读覆盖；没有覆盖按默认（高危仅管理员） */
export function capTierOf(row: CapGateRowLike, draft: Record<string, string>): CapTier {
  const first = row.toolNames[0];
  const raw = first ? draft[first] : undefined;
  return isCapTier(raw) ? raw : defaultCapTier(row);
}

/** 改草稿（纯函数，不改原对象）：选回默认就删覆盖键；多工具同档共进退 */
export function setCapTier(draft: Record<string, string>, row: CapGateRowLike, tier: CapTier): Record<string, string> {
  const next = { ...draft };
  if (tier === defaultCapTier(row)) {
    for (const n of row.toolNames) delete next[n];
  } else {
    for (const n of row.toolNames) next[n] = tier;
  }
  return next;
}

/**
 * 保存整列覆盖（后端整表语义）：
 * - 锁定项不发；
 * - 与默认不同的项按草稿写；
 * - 高危默认仅管理员即使草稿为空也显式写入 admin，避免旧后端仍按内置成员档放行。
 */
export function buildCapGatePayload(rows: CapGateRowLike[], draft: Record<string, string>): Record<string, string> {
  const out: Record<string, string> = {};
  for (const row of rows) {
    if (row.locked) continue;
    const tier = capTierOf(row, draft);
    const def = defaultCapTier(row);
    if (tier === def) {
      if (def === 'admin' && row.riskLevel === 'high') {
        for (const n of row.toolNames) out[n] = 'admin';
      }
      continue;
    }
    for (const n of row.toolNames) out[n] = tier;
  }
  return out;
}
