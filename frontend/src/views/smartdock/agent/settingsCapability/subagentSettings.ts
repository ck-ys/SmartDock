/**
 * 设置页「子智能体 / 行为与工具」纯函数层（2026-12-19 WP-D）。
 *
 * 业务判定收在这里，组件只做渲染与请求：
 * - 定义清单 / 表单选项 / 行为接口的归一化与兜底；
 * - 列表展示文案（头像首字、颜色、工具数标签、推理档/模型选项文案）与分组过滤；
 * - 编辑表单校验、DefBo 组装（内置仅可改模型/推理档/启用，其余字段回填原值）；
 * - 联网搜索用量文案（today used / daily limit，-1 不限、0 未开放）与可编辑权限判定。
 * 接口权限以后端为准，前端只决定展示与是否发请求。
 */
import type {
  SubagentBehaviorLimitsVo,
  SubagentBehaviorVo,
  SubagentDefBo,
  SubagentDefListVo,
  SubagentDefVo,
  SubagentModelOptionVo,
  SubagentOptionsVo,
  SubagentThinkTier,
  SubagentToolOptionVo,
  SubagentToolsMode
} from '@/api/smartdock/assistant/subagent';

export function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

function str(...values: unknown[]): string {
  for (const v of values) {
    if (typeof v === 'string' && v.trim()) return v.trim();
    if (typeof v === 'number' && Number.isFinite(v)) return String(v);
  }
  return '';
}

function boolFlag(value: unknown): boolean {
  return value === true || value === 1 || value === '1' || value === 'true';
}

function finiteNumber(value: unknown): number | null {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  if (typeof value === 'string' && value.trim() !== '') {
    const n = Number(value);
    if (Number.isFinite(n)) return n;
  }
  return null;
}

function normalizeId(value: unknown): string | null {
  if (value === null || value === undefined || value === '') return null;
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  if (typeof value === 'string' && value.trim()) return value.trim();
  return null;
}

export interface SubagentColorOption {
  value: string;
  label: string;
}

/** 颜色 5 选（蓝/绿/橙/紫/青），默认蓝与后端 DDL 默认值一致 */
export const SUBAGENT_COLOR_OPTIONS: readonly SubagentColorOption[] = [
  { value: '#2f5fd0', label: '蓝' },
  { value: '#1f8a5b', label: '绿' },
  { value: '#d97706', label: '橙' },
  { value: '#7c3aed', label: '紫' },
  { value: '#0891b2', label: '青' }
];
export const DEFAULT_SUBAGENT_COLOR = '#2f5fd0';

/** 子体安全带默认工具清单（与后端 SubagentToolCatalog.SAFE_TOOLS 逐项同词表：不含 execute / doc_toolbox 等） */
export const DEFAULT_TOOL_OPTIONS: readonly SubagentToolOptionVo[] = [
  { name: 'read_file', label: '读文件', group: '查询' },
  { name: 'grep_files', label: '搜内容', group: '查询' },
  { name: 'glob_files', label: '找文件', group: '查询' },
  { name: 'list_files', label: '列目录', group: '查询' },
  { name: 'read_attachment', label: '读会话附件', group: '查询' },
  { name: 'write_file', label: '写文件', group: '写操作' },
  { name: 'edit_file', label: '改文件', group: '写操作' },
  { name: 'web_search', label: '联网搜索', group: '查询' }
];

export const THINK_TIER_OPTIONS: readonly { value: SubagentThinkTier; label: string }[] = [
  { value: 'fast', label: '快速' },
  { value: 'balanced', label: '平衡' },
  { value: 'deep', label: '深入' }
];

export const TOOLS_MODE_OPTIONS: readonly { value: SubagentToolsMode; label: string }[] = [
  { value: 'all', label: '全部工具' },
  { value: 'custom', label: '自定义工具' }
];

const THINK_TIERS: readonly SubagentThinkTier[] = ['fast', 'balanced', 'deep'];

export function isThinkTier(value: unknown): value is SubagentThinkTier {
  return typeof value === 'string' && (THINK_TIERS as readonly string[]).includes(value);
}

export function thinkTierLabel(tier: SubagentThinkTier | '' | null | undefined): string {
  if (tier === 'fast') return '快速';
  if (tier === 'balanced') return '平衡';
  if (tier === 'deep') return '深入';
  return '继承默认';
}

export function safeSubagentColor(color: string | null | undefined): string {
  const c = (color ?? '').trim();
  return /^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/.test(c) ? c : DEFAULT_SUBAGENT_COLOR;
}

export function subagentInitial(name: string): string {
  const trimmed = (name ?? '').trim();
  if (!trimmed) return '?';
  return trimmed.slice(0, 1).toUpperCase();
}

export function toolSummaryLabel(def: Pick<SubagentDefVo, 'toolsMode' | 'allowedTools'>): string {
  if (def.toolsMode === 'all') return '全部工具';
  return `${def.allowedTools?.length ?? 0} 个工具`;
}

export function modelOptionLabel(
  modelConfigId: number | string | null | undefined,
  modelName: string | null | undefined,
  models: readonly SubagentModelOptionVo[]
): string {
  if (modelConfigId === null || modelConfigId === undefined || modelConfigId === '') return '继承默认';
  const key = String(modelConfigId);
  const hit = models.find((m) => String(m.configId) === key);
  if (hit) return hit.label || hit.modelName || `模型 ${key}`;
  if (modelName && modelName.trim()) return modelName.trim();
  return `模型 ${key}`;
}

/* ===== 归一化 ===== */

function unwrapIfEnvelope(raw: unknown, payloadKeys: readonly string[]): unknown {
  if (!isRecord(raw)) return raw;
  if (payloadKeys.some((k) => k in raw)) return raw;
  if (isRecord(raw.data)) return raw.data;
  return raw;
}

export function normalizeSubagentDef(raw: unknown): SubagentDefVo | null {
  if (!isRecord(raw)) return null;
  const idRaw = raw.id;
  if ((typeof idRaw !== 'number' || !Number.isFinite(idRaw)) && !(typeof idRaw === 'string' && idRaw.trim())) return null;
  const toolsMode: SubagentToolsMode = raw.toolsMode === 'custom' ? 'custom' : 'all';
  const allowedTools = Array.isArray(raw.allowedTools) ? raw.allowedTools.map((v) => String(v ?? '').trim()).filter(Boolean) : [];
  return {
    id: typeof idRaw === 'number' ? idRaw : idRaw.trim(),
    slug: str(raw.slug),
    name: str(raw.name) || str(raw.slug) || '未命名子智能体',
    color: safeSubagentColor(str(raw.color)),
    modelConfigId: normalizeId(raw.modelConfigId),
    modelName: raw.modelName === null || raw.modelName === undefined ? null : str(raw.modelName) || null,
    thinkTier: isThinkTier(raw.thinkTier) ? raw.thinkTier : null,
    description: str(raw.description),
    toolsMode,
    allowedTools,
    systemPrompt: raw.systemPrompt === null || raw.systemPrompt === undefined ? null : String(raw.systemPrompt),
    injectConventions: boolFlag(raw.injectConventions),
    enabled: raw.enabled === undefined ? true : boolFlag(raw.enabled),
    builtin: boolFlag(raw.builtin),
    sort: finiteNumber(raw.sort) ?? 0,
    canEdit: boolFlag(raw.canEdit)
  };
}

export function normalizeSubagentDefs(raw: unknown): SubagentDefListVo {
  const payload = unwrapIfEnvelope(raw, ['custom', 'builtin']);
  if (!isRecord(payload)) return { custom: [], builtin: [] };
  const mapList = (v: unknown): SubagentDefVo[] =>
    (Array.isArray(v) ? v : []).map(normalizeSubagentDef).filter((d): d is SubagentDefVo => d !== null);
  return { custom: mapList(payload.custom), builtin: mapList(payload.builtin) };
}

export function normalizeSubagentOptions(raw: unknown): SubagentOptionsVo {
  const payload = unwrapIfEnvelope(raw, ['models', 'tools']);
  if (!isRecord(payload)) return { models: [], tools: [] };
  const models: SubagentModelOptionVo[] = (Array.isArray(payload.models) ? payload.models : [])
    .map((item): SubagentModelOptionVo | null => {
      if (!isRecord(item)) return null;
      const configId = normalizeId(item.configId ?? item.id);
      if (!configId) return null;
      const modelName = str(item.modelName, item.name, item.model);
      const provider = str(item.provider, item.providerName);
      const label = str(item.label, modelName, provider, configId);
      return { configId, modelName: modelName || label, provider, label };
    })
    .filter((m): m is SubagentModelOptionVo => m !== null);
  const tools: SubagentToolOptionVo[] = (Array.isArray(payload.tools) ? payload.tools : [])
    .map((item): SubagentToolOptionVo | null => {
      if (!isRecord(item)) return null;
      const name = str(item.name, item.toolName);
      if (!name) return null;
      return { name, label: str(item.label, item.displayName, name), group: str(item.group) };
    })
    .filter((t): t is SubagentToolOptionVo => t !== null);
  return { models, tools };
}

export function resolveToolOptions(tools: readonly SubagentToolOptionVo[] | null | undefined): SubagentToolOptionVo[] {
  if (tools && tools.length) return tools.map((t) => ({ ...t }));
  return DEFAULT_TOOL_OPTIONS.map((t) => ({ ...t }));
}

export function filterSubagentDefs(custom: readonly SubagentDefVo[], builtin: readonly SubagentDefVo[], query: string): SubagentDefListVo {
  const q = String(query ?? '')
    .trim()
    .toLowerCase();
  if (!q) return { custom: [...custom], builtin: [...builtin] };
  const words = q.split(/\s+/).filter(Boolean);
  const match = (d: SubagentDefVo) => {
    const hay = `${d.name} ${d.slug} ${d.description}`.toLowerCase();
    return words.every((w) => hay.includes(w));
  };
  return { custom: custom.filter(match), builtin: builtin.filter(match) };
}

/* ===== 表单 ===== */

export interface SubagentDefForm {
  name: string;
  color: string;
  /** '' = 继承默认（提交转 null） */
  modelConfigId: string;
  /** '' = 继承默认（提交转 null） */
  thinkTier: SubagentThinkTier | '';
  description: string;
  toolsMode: SubagentToolsMode;
  allowedTools: string[];
  systemPrompt: string;
  injectConventions: boolean;
  enabled: boolean;
}

export function emptySubagentForm(): SubagentDefForm {
  return {
    name: '',
    color: DEFAULT_SUBAGENT_COLOR,
    modelConfigId: '',
    thinkTier: '',
    description: '',
    toolsMode: 'all',
    allowedTools: [],
    systemPrompt: '',
    injectConventions: false,
    enabled: true
  };
}

export function subagentDefToForm(def: SubagentDefVo): SubagentDefForm {
  return {
    name: def.name,
    color: safeSubagentColor(def.color),
    modelConfigId: def.modelConfigId === null || def.modelConfigId === undefined ? '' : String(def.modelConfigId),
    thinkTier: def.thinkTier ?? '',
    description: def.description,
    toolsMode: def.toolsMode,
    allowedTools: [...(def.allowedTools ?? [])],
    systemPrompt: def.systemPrompt ?? '',
    injectConventions: def.injectConventions,
    enabled: def.enabled
  };
}

export function toggleToolSelection(allowedTools: readonly string[], toolName: string): string[] {
  const set = new Set(allowedTools);
  if (set.has(toolName)) set.delete(toolName);
  else set.add(toolName);
  return Array.from(set);
}

export function validateSubagentDefForm(form: SubagentDefForm, _def?: SubagentDefVo | null): string | null {
  const name = (form.name ?? '').trim();
  if (!name) return '请填写名称';
  if (name.length > 40) return '名称最多 40 个字';
  if ((form.description ?? '').length > 1024) return '描述最多 1024 个字';
  if ((form.systemPrompt ?? '').length > 8000) return '系统提示词最多 8000 个字';
  return null;
}

/**
 * 组装 DefBo：
 * - 新建不带 slug（后端缺省生成）；
 * - 编辑带原 slug；
 * - 内置子智能体只允许改模型/推理档/启用，其余字段始终取原定义值（即使表单值被改坏也不上送）。
 */
export function buildSubagentDefBo(form: SubagentDefForm, def?: SubagentDefVo | null): SubagentDefBo {
  const builtin = def?.builtin === true;
  const modelConfigId = form.modelConfigId === '' ? null : form.modelConfigId;
  const thinkTier = form.thinkTier === '' ? null : form.thinkTier;
  const base: SubagentDefBo = builtin
    ? {
        ...(def?.slug ? { slug: def.slug } : {}),
        name: def!.name,
        color: def!.color,
        modelConfigId,
        thinkTier,
        description: def!.description,
        toolsMode: def!.toolsMode,
        allowedTools: [...(def!.allowedTools ?? [])],
        systemPrompt: def!.systemPrompt ?? '',
        injectConventions: def!.injectConventions,
        enabled: form.enabled
      }
    : {
        ...(def?.slug ? { slug: def.slug } : {}),
        name: (form.name ?? '').trim(),
        color: safeSubagentColor(form.color),
        modelConfigId,
        thinkTier,
        description: (form.description ?? '').trim(),
        toolsMode: form.toolsMode === 'custom' ? 'custom' : 'all',
        allowedTools: [...(form.allowedTools ?? [])],
        systemPrompt: form.systemPrompt ?? '',
        injectConventions: form.injectConventions === true,
        enabled: form.enabled !== false
      };
  return base;
}

/* ===== 行为与工具 ===== */

export const DEFAULT_BEHAVIOR_LIMITS: SubagentBehaviorLimitsVo = {
  perTurn: 8,
  perSession: 40,
  cacheMinutes: 10,
  perDay: -1
};

export function normalizeSubagentBehavior(raw: unknown): SubagentBehaviorVo | null {
  if (!isRecord(raw)) return null;
  const payload = unwrapIfEnvelope(raw, ['alwaysBackground', 'limits', 'canEdit']);
  if (!isRecord(payload)) return null;
  const limitsRaw = isRecord(payload.limits) ? payload.limits : {};
  const limits: SubagentBehaviorLimitsVo = {
    perTurn: finiteNumber(limitsRaw.perTurn) ?? DEFAULT_BEHAVIOR_LIMITS.perTurn,
    perSession: finiteNumber(limitsRaw.perSession) ?? DEFAULT_BEHAVIOR_LIMITS.perSession,
    cacheMinutes: finiteNumber(limitsRaw.cacheMinutes) ?? DEFAULT_BEHAVIOR_LIMITS.cacheMinutes,
    perDay: finiteNumber(limitsRaw.perDay) ?? DEFAULT_BEHAVIOR_LIMITS.perDay
  };
  return {
    alwaysBackground: payload.alwaysBackground === undefined ? true : boolFlag(payload.alwaysBackground),
    canEdit: payload.canEdit === false ? false : true,
    limits
  };
}

export function canEditBehavior(propCanEdit: boolean, behavior: SubagentBehaviorVo | null): boolean {
  if (!propCanEdit || !behavior) return false;
  return behavior.canEdit !== false;
}

/** `/assistant/status` 里与本页只读用量相关的字段（api index.ts 的 AssistantStatus 已含同名字段；此处保留本地结构供纯函数层使用） */
export interface SubagentWebsearchStatusFields {
  websearchUsedToday?: number;
  websearchLimit?: number;
  websearchTurnLimit?: number;
  websearchSessionLimit?: number;
  websearchCacheMinutes?: number;
}

export interface WebsearchUsageView {
  dailyText: string;
  limitState: 'limited' | 'unlimited' | 'closed' | 'unknown';
  usedToday: number | null;
  dailyLimit: number | null;
  turnText: string;
  sessionText: string;
  cacheText: string;
}

export function unwrapAssistantStatus(raw: unknown): Record<string, unknown> | null {
  if (!isRecord(raw)) return null;
  const payload = unwrapIfEnvelope(raw, [
    'websearchUsedToday',
    'websearchLimit',
    'websearchTurnLimit',
    'websearchSessionLimit',
    'websearchCacheMinutes'
  ]);
  return isRecord(payload) ? payload : null;
}

export function buildWebsearchUsageView(statusRaw: unknown, limits?: Partial<SubagentBehaviorLimitsVo> | null): WebsearchUsageView {
  const status = unwrapAssistantStatus(statusRaw) ?? {};
  const usedToday = finiteNumber(status.websearchUsedToday);
  const dailyLimit = finiteNumber(status.websearchLimit) ?? (limits ? finiteNumber(limits.perDay) : null);
  const turn = finiteNumber(status.websearchTurnLimit) ?? finiteNumber(limits?.perTurn) ?? 8;
  const session = finiteNumber(status.websearchSessionLimit) ?? finiteNumber(limits?.perSession) ?? 40;
  const cache = finiteNumber(status.websearchCacheMinutes) ?? finiteNumber(limits?.cacheMinutes) ?? 10;

  let limitState: WebsearchUsageView['limitState'] = 'unknown';
  let limitText = '每日上限 —';
  if (dailyLimit !== null) {
    if (dailyLimit < 0) {
      limitState = 'unlimited';
      limitText = '不限';
    } else if (dailyLimit === 0) {
      limitState = 'closed';
      limitText = '未开放';
    } else {
      limitState = 'limited';
      limitText = `每日上限 ${dailyLimit}`;
    }
  }
  const usedText = usedToday === null ? '今日已用 —' : `今日已用 ${usedToday}`;
  return {
    dailyText: `${usedText} / ${limitText}`,
    limitState,
    usedToday,
    dailyLimit,
    turnText: `每回合 ${turn} 次`,
    sessionText: `每会话 ${session} 次`,
    cacheText: `同问题 ${cache} 分钟复用`
  };
}
