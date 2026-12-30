/**
 * 平台转向 Q6（默认装「所见即能用」）：技能 / 自动化模板的模块可用性、原因文案与一键开启判定。
 *
 * 后端事实：
 * - GET /assistant/skills 每行带 available / disabledReason / moduleKey；详情同字段；
 * - GET /assistant/automations/templates 每项带 available / disabledReason / requiredModules；
 * - 不可用项不隐藏，前端标灰并显示原因；旧后端缺 available 字段时按可用处理（避免回归）。
 *
 * 本文件是纯函数（只带类型导入），页面只做渲染与请求；单测见 availability.test.ts。
 */
import type { AssistantSkillCatalogItem, AssistantSkillDetailView } from '@/api/smartdock/assistant';
import type { ModuleSwitchResult } from '@/api/smartdock/module';

/** 后端没给原因时的兜底人话（标灰项仍要能说清为什么用不了） */
export const DEFAULT_UNAVAILABLE_REASON = '需开启依赖的业务模块';

export interface SkillAvailabilityFields {
  available: boolean;
  disabledReason: string;
  moduleKey: string;
}

export type NormalizedSkillCatalogItem = AssistantSkillCatalogItem &
  SkillAvailabilityFields & {
    /** 通用内置技能（Q3-1 / Q8-1）；后端字段缺失时保持 undefined，行为同旧版 */
    generalBuiltin?: boolean;
    /** 后端补充 C1：版本号；缺省空串 */
    version: string;
    /** 展示用一句话摘要；缺省空串 */
    summary: string;
  };

export interface AvailabilitySource {
  available?: boolean | null;
  disabledReason?: string | null;
  moduleKey?: string | null;
}

/** 归一化可用性：只有明确 false 才算不可用；可用时清空残留原因；不可用但没原因给默认原因 */
export function availabilityOf(source?: AvailabilitySource | null, fallbackReason = DEFAULT_UNAVAILABLE_REASON): SkillAvailabilityFields {
  const available = source?.available !== false;
  const moduleKey = typeof source?.moduleKey === 'string' ? source.moduleKey.trim() : '';
  const rawReason = typeof source?.disabledReason === 'string' ? source.disabledReason.trim() : '';
  return {
    available,
    moduleKey,
    disabledReason: available ? '' : rawReason || fallbackReason
  };
}

/**
 * 是否因依赖的业务模块未开启而不可用（只有这类才该出现「一键开启」引导）。
 * 文档技能因运行环境未就绪标灰时 moduleKey 为空（核心技能，不依赖业务模块），不算模块阻塞。
 */
export function isModuleBlocked(source?: AvailabilitySource | null): boolean {
  if (!source || source.available !== false) return false;
  const moduleKey = typeof source.moduleKey === 'string' ? source.moduleKey.trim() : '';
  return moduleKey !== '' && moduleKey !== 'core';
}

function normalizeRole(v: unknown): 'member' | 'publisher' | 'admin' {
  return v === 'admin' || v === 'publisher' || v === 'member' ? v : 'member';
}

/** /assistant/skills 目录归一化：保留不可用行、补齐可用字段；缺 id 的坏行丢弃 */
export function normalizeSkillCatalog(raw: unknown): NormalizedSkillCatalogItem[] {
  if (!Array.isArray(raw)) return [];
  const out: NormalizedSkillCatalogItem[] = [];
  for (const item of raw) {
    if (!item || typeof item !== 'object') continue;
    const row = item as Partial<AssistantSkillCatalogItem> & { generalBuiltin?: unknown; general_builtin?: unknown };
    if (typeof row.id !== 'string' || !row.id) continue;
    const generalBuiltin = row.generalBuiltin === true || row.general_builtin === true;
    out.push({
      id: row.id,
      name: typeof row.name === 'string' ? row.name : row.id,
      desc: typeof row.desc === 'string' ? row.desc : '',
      minRole: normalizeRole(row.minRole),
      summary: typeof row.summary === 'string' ? row.summary.trim() : '',
      ...(generalBuiltin ? { generalBuiltin: true } : {}),
      version: typeof row.version === 'string' ? row.version.trim() : '',
      ...availabilityOf(row)
    });
  }
  return out;
}

/** 技能详情归一化（标灰技能详情同样可读，带可用性与原因；旧后端缺字段按可用） */
export function normalizeSkillDetail(
  raw: unknown
): (AssistantSkillDetailView & SkillAvailabilityFields & { summary: string }) | null {
  if (!raw || typeof raw !== 'object') return null;
  const row = raw as Partial<AssistantSkillDetailView>;
  if (typeof row.id !== 'string' || !row.id) return null;
  return {
    id: row.id,
    name: typeof row.name === 'string' ? row.name : row.id,
    desc: typeof row.desc === 'string' ? row.desc : '',
    summary: typeof row.summary === 'string' ? row.summary.trim() : '',
    minRole: normalizeRole(row.minRole),
    body: typeof row.body === 'string' ? row.body : '',
    ...availabilityOf(row)
  };
}

/** 开启引导条文案（顶部一条提示）；可编辑者给一键开启动作，成员/只读给找管理员开启指引 */
export function enableGuideText(opts: { canEdit: boolean; editHint?: string | null; count: number; noun: string }): string {
  const n = Math.max(0, Math.floor(Number(opts.count) || 0));
  const subject = n > 0 ? `有 ${n} 个${opts.noun}依赖的业务模块还没开启` : `${opts.noun}依赖的业务模块还没开启`;
  if (opts.canEdit) {
    return `${subject}，点「一键开启」打开「画像 + 任务」后即可使用。`;
  }
  const hint = (opts.editHint ?? '').trim();
  return hint
    ? `${subject}；${hint}，请找管理员开启后使用。`
    : `${subject}，请找管理员开启，开启后会自动变为可用。`;
}

/** 标灰项详情里的开启指引：先把原因说清，再给下一步（上方一键开启 / 找管理员） */
export function unavailableDetailText(opts: {
  reason: string;
  canEdit: boolean;
  editHint?: string | null;
  /** false 表示不是模块未开（如文档技能缺运行环境），只说明原因，不引导一键开启 */
  moduleBlocked?: boolean;
}): string {
  const reason = (opts.reason ?? '').trim() || DEFAULT_UNAVAILABLE_REASON;
  if (opts.moduleBlocked === false) {
    return reason.endsWith('。') ? reason : `${reason}。`;
  }
  if (opts.canEdit) {
    return `${reason}。点上方「一键开启」打开「画像 + 任务」后即可使用，也可以到「业务模块」里手动开启。`;
  }
  const hint = (opts.editHint ?? '').trim();
  return hint
    ? `${reason}。${hint}，请找管理员开启后使用。`
    : `${reason}。请找管理员开启，开启后会自动变为可用。`;
}

export interface EnableRequiredModulesDeps {
  canEdit: boolean;
  isEnabled: (key: 'profile' | 'mission') => boolean;
  switchModule: (payload: {
    moduleKey: 'profile' | 'mission';
    status: '0';
    reason: string;
    cascade?: boolean;
  }) => Promise<unknown>;
  applyResult: (result: ModuleSwitchResult) => void;
  refreshCatalog: () => Promise<void> | void;
}

/**
 * 一键开启的纯逻辑：只给可编辑者调写接口（成员/只读在调用前就返回 false，不碰网络）。
 * 只打开当前关着的「画像 / 任务」，绝不碰计费、风控、文件安全——不能用 MINIMAL 预设把已开模块顺手关掉。
 * 每个接口成功 → 把结果落进模块 store；全部成功后刷新模块目录；data 缺失视作失败，不伪造成功。
 */
export async function enableRequiredModules(deps: EnableRequiredModulesDeps): Promise<boolean> {
  if (!deps.canEdit) return false;
  const needed: Array<'profile' | 'mission'> = (['profile', 'mission'] as const).filter((key) => !deps.isEnabled(key));
  if (needed.length === 0) {
    await deps.refreshCatalog();
    return true;
  }
  for (const moduleKey of needed) {
    const res = await deps.switchModule({
      moduleKey,
      status: '0',
      reason: '开启技能与自动化模板依赖的业务模块',
      cascade: true
    });
    const result = (res as { data?: ModuleSwitchResult } | null)?.data ?? null;
    if (!result) throw new Error('switch module returned no data');
    deps.applyResult(result);
  }
  await deps.refreshCatalog();
  return true;
}
