/**
 * 能力中心分节口径（2026-12-11 Q7）：六个分节、?s= 深链、旧设置页深链迁移。
 * 纯函数，单测见 capsSections.test.ts；页面只做渲染与请求。
 */
export type CapSection = 'skills' | 'tools' | 'mcp' | 'memory' | 'audit' | 'automation';

export const CAP_SECTIONS: CapSection[] = ['skills', 'tools', 'mcp', 'memory', 'audit', 'automation'];

/** 工作台设置页的老 ?s= 值：统一转到能力中心同分节 */
const LEGACY = new Set(['skills', 'tools', 'mcp', 'audit']);

export function isCapSection(v: unknown): v is CapSection {
  return typeof v === 'string' && (CAP_SECTIONS as string[]).includes(v);
}

/** 设置页旧深链 → 能力中心分节；不是旧值返回 null */
export function legacyCapsSection(v: unknown): CapSection | null {
  return typeof v === 'string' && LEGACY.has(v) ? (v as CapSection) : null;
}

/**
 * 把地址里的 ?s= 规整成当前身份能看的分节：
 * - 非法值 → null（页面回落到默认分节，并清理地址）
 * - 审计节要 audit:query 或 assistant:config；自动化节要 automation 权限
 */
export function normalizeCapSection(
  v: unknown,
  opts: { canAudit: boolean; canAutomation: boolean }
): CapSection | null {
  if (!isCapSection(v)) return null;
  if (v === 'audit' && !opts.canAudit) return null;
  if (v === 'automation' && !opts.canAutomation) return null;
  return v;
}

/** 审计节导航计数：两张卡各按权限渲染，计数必须跟实际卡片数走（别写死）。 */
export function auditCardCount(canAudit: boolean, canConfig: boolean): number {
  return (canAudit ? 1 : 0) + (canConfig ? 1 : 0);
}

/** 首屏是否预取技能数：落到技能节且能编辑时，SkillLibrary 挂载后会回传计数，不再重复拉一次。 */
export function shouldPrefetchSkillCount(initial: CapSection, editableSkills: boolean): boolean {
  return !(initial === 'skills' && editableSkills);
}
