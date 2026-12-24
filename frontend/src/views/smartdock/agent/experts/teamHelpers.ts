/**
 * 专家团管理端（W3，2026-12-24 第三期）纯函数助手：团队卡 / 弹窗 / 列表共用口径。
 *
 * 契约里的纯函数（filterTeams / validateTeamForm / expertTeamErrorMessage / unwrap*）在
 * `@/api/smartdock/assistant/expertTeam`，这里只补充界面组装与可用性判断，不重复实现契约规则。
 */
import type {
  ExpertTeamAvailableExpertVo,
  ExpertTeamBo,
  ExpertTeamMemberVo,
  ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';

export const TEAM_NAME_MAX = 40;
export const TEAM_DESC_MAX = 160;
export const TEAM_MEMBER_MAX = 4;

/** 表单/卡片共用的专家视图（把可选专家 VO 与团成员 VO 规整成同一形状） */
export interface TeamExpertOption {
  id: string;
  name: string;
  color: string | null;
  icon: string | null;
  category: string | null;
  available: boolean;
  unavailableReason: string | null;
  modelName: string | null;
  toolsCount: number | null;
  kbName: string | null;
  /** 仅可选专家 VO 带；团成员快照没有时为 undefined（视为不额外限制） */
  publishStatus?: string | null;
  enabled?: boolean;
}

function cleanText(v: unknown): string {
  return typeof v === 'string' ? v.trim() : '';
}

function finiteNumberOrNull(v: unknown): number | null {
  return typeof v === 'number' && Number.isFinite(v) ? v : null;
}

export function toTeamExpertOption(e: ExpertTeamAvailableExpertVo): TeamExpertOption {
  return {
    id: String(e.id),
    name: cleanText(e.name),
    color: e.color ?? null,
    icon: e.icon ?? null,
    category: cleanText(e.category) || null,
    available: e.available === true,
    unavailableReason: cleanText(e.unavailableReason) || null,
    modelName: cleanText(e.modelName) || null,
    toolsCount: finiteNumberOrNull(e.toolsCount),
    kbName: cleanText(e.kbName) || null,
    publishStatus: e.publishStatus ?? null,
    enabled: e.enabled
  };
}

export function teamMemberToOption(m: ExpertTeamMemberVo): TeamExpertOption {
  return {
    id: String(m.expertId),
    name: cleanText(m.name),
    color: m.color ?? null,
    icon: m.icon ?? null,
    category: cleanText(m.category) || null,
    available: m.available === true,
    unavailableReason: cleanText(m.unavailableReason) || null,
    modelName: cleanText(m.modelName) || null,
    toolsCount: finiteNumberOrNull(m.toolsCount),
    kbName: cleanText(m.kbName) || null
  };
}

/** 每位已选成员一行摘要「模型 · 工具 N · 知识库」；空值显示「—」 */
export function memberSummary(
  m: Pick<TeamExpertOption, 'modelName' | 'toolsCount' | 'kbName'> | null | undefined
): string {
  const model = cleanText(m?.modelName) || '—';
  const tools = typeof m?.toolsCount === 'number' && Number.isFinite(m.toolsCount) ? String(m.toolsCount) : '—';
  const kb = cleanText(m?.kbName) || '—';
  return `模型 ${model} · 工具 ${tools} · 知识库 ${kb}`;
}

/** 成员下拉选项文案：可用只写名字；不可用（管理员可见）把原因标在括号里 */
export function memberOptionLabel(
  e: Pick<TeamExpertOption, 'name' | 'available' | 'unavailableReason'>
): string {
  const name = cleanText(e.name) || '未命名专家';
  if (e.available === true) return name;
  return `${name}（${cleanText(e.unavailableReason) || '已停用'}）`;
}

/** 主理人只能从可用（已共享且启用）专家里选 */
export function leadOptions(experts: readonly TeamExpertOption[]): TeamExpertOption[] {
  return (experts ?? []).filter((e) => e.available === true);
}

/** 可添加成员候选：排除主理人与已选成员；不可用项保留给管理员看见（界面禁用并标原因） */
export function addableMemberOptions(
  experts: readonly TeamExpertOption[],
  selectedIds: readonly string[],
  leadExpertId: string | null | undefined
): TeamExpertOption[] {
  const selected = new Set((selectedIds ?? []).map((id) => String(id)));
  const lead = String(leadExpertId ?? '');
  return (experts ?? []).filter((e) => {
    const id = String(e.id);
    if (selected.has(id)) return false;
    if (lead && id === lead) return false;
    return true;
  });
}

function isSharedAndAvailable(e: TeamExpertOption | undefined): boolean {
  if (!e || e.available !== true) return false;
  const shared = e.publishStatus === undefined || e.publishStatus === null || e.publishStatus === 'shared';
  const enabled = e.enabled === undefined || e.enabled === true;
  return shared && enabled;
}

/** 提交前只保留可用（已共享且启用）的成员，去重并保持原顺序 */
export function sharedMemberIds(
  memberIds: readonly string[] | null | undefined,
  experts: ReadonlyMap<string, TeamExpertOption>
): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const raw of memberIds ?? []) {
    const id = String(raw);
    if (seen.has(id)) continue;
    if (!isSharedAndAvailable(experts.get(id))) continue;
    seen.add(id);
    out.push(id);
  }
  return out;
}

/** 校验主理人与成员必须都是可用专家；返回第一条人话错误，null = 通过 */
export function validateTeamExperts(
  form: { leadExpertId?: string | null; memberExpertIds?: readonly string[] | null },
  experts: ReadonlyMap<string, TeamExpertOption>
): string | null {
  const leadId = String(form.leadExpertId ?? '');
  const lead = experts.get(leadId);
  if (!isSharedAndAvailable(lead)) {
    const name = cleanText(lead?.name) || '所选专家';
    const reason = cleanText(lead?.unavailableReason) || '暂不可用';
    return `主理人「${name}」${reason}，请重新选择`;
  }
  for (const raw of form.memberExpertIds ?? []) {
    const id = String(raw);
    const m = experts.get(id);
    if (!isSharedAndAvailable(m)) {
      const name = cleanText(m?.name) || id;
      const reason = cleanText(m?.unavailableReason) || '不可用';
      return `成员「${name}」${reason}，不能加入专家团`;
    }
  }
  return null;
}

/** 组装提交体：只提交可用（共享且启用）的成员；简介恒提交（清空简介可生效） */
export function buildTeamBo(
  form: {
    name?: string | null;
    description?: string | null;
    leadExpertId?: string | null;
    memberExpertIds?: readonly string[] | null;
  },
  experts: ReadonlyMap<string, TeamExpertOption>
): ExpertTeamBo {
  return {
    name: cleanText(form.name),
    description: cleanText(form.description),
    leadExpertId: String(form.leadExpertId ?? ''),
    memberExpertIds: sharedMemberIds(form.memberExpertIds, experts)
  };
}

/** 主理人 + 成员总人数（列表 memberCount 口径：不含主理人） */
export function teamTotalCount(team: Pick<ExpertTeamVo, 'memberCount' | 'members'>): number {
  const n =
    typeof team.memberCount === 'number' && Number.isFinite(team.memberCount)
      ? team.memberCount
      : Array.isArray(team.members)
        ? team.members.length
        : 0;
  return Math.max(0, n) + 1;
}

/** 暂不可用团数量（管理员顶部黄色横幅「有 N 个专家团暂不可用」） */
export function teamUnavailableCount(teams: readonly Pick<ExpertTeamVo, 'available'>[] | null | undefined): number {
  return (teams ?? []).filter((t) => t.available !== true).length;
}

/** 不可用原因行：管理员逐条显示后端 warnings；普通成员统一提示联系管理员 */
export function teamUnavailableReasons(
  team: Pick<ExpertTeamVo, 'available' | 'warnings'>,
  canEdit: boolean
): string[] {
  if (team.available === true) return [];
  const warnings = (Array.isArray(team.warnings) ? team.warnings : [])
    .map((w) => cleanText(w))
    .filter(Boolean);
  if (canEdit && warnings.length > 0) return warnings;
  return ['暂不可用，请联系管理员'];
}
