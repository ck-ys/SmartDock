/**
 * 设置页「技能 / 工具 / MCP」原生资源列表纯函数（2026-12-18 大批次 2 · Q3-1 / Q7-1）。
 *
 * 业务判定（列表归一、可用性/权限归一、筛选/分组/计数、导入/新建/注册表单校验、
 * 启停乐观更新回滚、动作结果文案）全部收在这一层，组件只做渲染与请求。
 * 接口权限以后端为准，前端只决定展示与是否发请求。
 *
 * 后端契约只读对齐：
 * - GET  /assistant/skills                     技能目录（可用性/原因）
 * - GET  /assistant/skills/{id}                技能只读详情（成员可读）
 * - GET  /assistant/skill/list                 管理列表（config 权限；含停用行）
 * - POST /assistant/skill/save                 skill:edit；保存/停用一体
 * - GET  /assistant/skill/library/available    {available, pendingRequests, audit}
 * - GET  /assistant/skill/library/sources
 * - GET  /assistant/skill/library/self-install-policy
 * - POST /assistant/skill/library/toggle|import
 * - GET  /assistant/tools                      只读工具清单
 * - GET  /assistant/mcp/list|member-list       MCP 全量/成员只读清单
 * - POST /assistant/mcp/save|toggle|delete     平台管理员写
 */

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

function listFrom(raw: unknown, keys: string[]): unknown[] {
  if (Array.isArray(raw)) return raw;
  if (isRecord(raw)) {
    for (const k of keys) {
      if (Array.isArray(raw[k])) return raw[k] as unknown[];
    }
  }
  return [];
}

/** 请求封装返回整份 body（{code,msg,data}）；取 data，取不到就原样返回 */
export function unwrapApiPayload(raw: unknown): unknown {
  if (isRecord(raw) && 'data' in raw && raw.data !== undefined) return raw.data;
  return raw;
}

/* ===================== 技能库：可安装 / 来源 / 策略 ===================== */

export interface SkillLibraryItemView {
  skillId: string;
  name: string;
  description: string;
  sourceId: string;
  sourceName: string;
  version: string;
  sha256: string;
  hasScripts: boolean;
  requiresMcp: boolean;
  needsApproval: boolean;
  installed: boolean;
  enabled: boolean;
  status: string;
}

export interface LibraryAvailableEnvelope {
  items: SkillLibraryItemView[];
  pendingCount: number;
  policyRaw: unknown | null;
}

function normalizeAvailableItem(item: unknown): SkillLibraryItemView | null {
  if (!isRecord(item)) return null;
  const skillId = str(item.skillId, item.skill_id, item.id);
  if (!skillId) return null;
  const status = str(item.status).toLowerCase();
  const hasScripts = boolFlag(item.hasScripts) || boolFlag(item.has_scripts) || boolFlag(item.scripts);
  const requiresMcp =
    boolFlag(item.requiresMcp) ||
    boolFlag(item.requires_mcp) ||
    boolFlag(item.hasMcp) ||
    boolFlag(item.has_mcp) ||
    boolFlag(item.requiresConnector) ||
    boolFlag(item.hasConnector);
  const explicitApproval =
    boolFlag(item.needsApproval) ||
    boolFlag(item.needs_approval) ||
    boolFlag(item.approvalRequired) ||
    boolFlag(item.approval_required);
  const installed =
    boolFlag(item.installed) || item.installedVersion !== undefined || item.installed_version !== undefined;
  const installedFlag = installed && (item.installed === undefined || boolFlag(item.installed));
  const enabled =
    item.enabled === false || item.enabled === 0 || item.enabled === '0'
      ? false
      : status === 'disabled' || status === 'off'
        ? false
        : installedFlag
          ? true
          : status === 'enabled'
            ? true
            : false;
  return {
    skillId,
    name: str(item.displayName, item.display_name, item.name, skillId),
    description: str(item.description, item.desc),
    sourceId: str(item.sourceId, item.source_id, item.source),
    sourceName: str(item.sourceName, item.source_name),
    version: str(item.version),
    sha256: str(item.sha256, item.hash, item.digest),
    hasScripts,
    requiresMcp,
    needsApproval: explicitApproval || hasScripts || requiresMcp,
    installed: installedFlag,
    enabled,
    status
  };
}

/**
 * /library/available 的返回是 {available, pendingRequests, audit}（可能被 data 包着），
 * 也兼容裸数组；不要假设它一定是数组。
 */
export function normalizeLibraryAvailableEnvelope(raw: unknown): LibraryAvailableEnvelope {
  const payload = unwrapApiPayload(raw);
  let listRaw: unknown = payload;
  let pendingCount = 0;
  let policyRaw: unknown = null;
  if (isRecord(payload)) {
    if (Array.isArray(payload.available)) listRaw = payload.available;
    else if (Array.isArray(payload.items)) listRaw = payload.items;
    else if (Array.isArray(payload.skills)) listRaw = payload.skills;
    else listRaw = [];
    if (Array.isArray(payload.pendingRequests)) pendingCount = payload.pendingRequests.length;
    else if (Array.isArray(payload.pending_requests)) pendingCount = payload.pending_requests.length;
    policyRaw = payload.policy ?? payload.selfInstallPolicy ?? payload.self_install_policy ?? null;
  }
  const items = listFrom(listRaw, ['available', 'items', 'skills', 'list', 'rows'])
    .map(normalizeAvailableItem)
    .filter((v): v is SkillLibraryItemView => v !== null);
  return { items, pendingCount, policyRaw };
}

export function normalizeSkillLibraryAvailable(raw: unknown): SkillLibraryItemView[] {
  return normalizeLibraryAvailableEnvelope(raw).items;
}

export interface SkillSourceView {
  sourceId: string;
  name: string;
  description: string;
  enabled: boolean;
  official: boolean;
  allowed: boolean;
}

export function normalizeSkillLibrarySources(raw: unknown): SkillSourceView[] {
  const payload = unwrapApiPayload(raw);
  const list = listFrom(payload, ['sources', 'items', 'list', 'rows']);
  const out: SkillSourceView[] = [];
  for (const item of list) {
    if (typeof item === 'string') {
      const id = item.trim();
      if (id) out.push({ sourceId: id, name: id, description: '', enabled: true, official: false, allowed: true });
      continue;
    }
    if (!isRecord(item)) continue;
    const sourceId = str(item.sourceId, item.source_id, item.id, item.key, item.code, item.name);
    if (!sourceId) continue;
    const status = str(item.status).toLowerCase();
    const enabled =
      item.enabled === false || item.enabled === 0 || item.enabled === '0' || status === 'disabled' || status === 'off'
        ? false
        : true;
    const official = item.official === true || str(item.kind, item.type).toLowerCase() === 'official';
    const allowed = item.allowed === false || item.allowed === 0 || item.allowed === '0' ? false : true;
    out.push({
      sourceId,
      name: str(item.name, item.label, item.displayName, item.display_name, sourceId),
      description: str(item.description, item.desc),
      enabled,
      official,
      allowed
    });
  }
  return out;
}

export interface SkillLibraryPolicyView {
  allowSelfInstall: boolean;
  allowedSourceIds: string[];
  disableExternalImport: boolean;
}

/** 策略字段兼容后端 PolicyVo(enabled / allowImport) 与界面字段(allowSelfInstall / disableExternalImport) */
export function normalizeSkillLibraryPolicy(raw: unknown): SkillLibraryPolicyView {
  const payload = unwrapApiPayload(raw);
  if (!isRecord(payload)) {
    return { allowSelfInstall: true, allowedSourceIds: [], disableExternalImport: false };
  }
  const allowSelfInstall =
    payload.allowSelfInstall === false ||
    payload.allow_self_install === false ||
    payload.selfInstallEnabled === false ||
    payload.enabled === false ||
    payload.enabled === 0 ||
    payload.enabled === '0'
      ? false
      : true;
  const rawIds = payload.allowedSourceIds ?? payload.allowed_source_ids ?? payload.sourceWhitelist ?? payload.whitelist ?? [];
  const ids: string[] = [];
  if (Array.isArray(rawIds)) {
    for (const item of rawIds) {
      if (typeof item === 'string' && item.trim()) ids.push(item.trim());
      else if (isRecord(item)) {
        const id = str(item.sourceId, item.source_id, item.id, item.key);
        if (id) ids.push(id);
      }
    }
  }
  const disableExternalImport =
    payload.disableExternalImport === true ||
    payload.disable_external_import === true ||
    payload.allowImport === false ||
    payload.allow_import === false ||
    payload.allowImport === 0 ||
    payload.allow_import === 0 ||
    payload.allowImport === '0' ||
    payload.allow_import === '0';
  return { allowSelfInstall, allowedSourceIds: [...new Set(ids)], disableExternalImport };
}

export function isPolicySourceAllowed(policy: SkillLibraryPolicyView, sourceId: string): boolean {
  if (!sourceId) return false;
  if (!policy.allowedSourceIds.length) return true;
  return policy.allowedSourceIds.includes(sourceId);
}

/** 外部导入入口是否可用：先允许自助安装/治理安装，再未关闭外部导入（后端即使管理员也按策略拦） */
export function canImportSkills(policy: SkillLibraryPolicyView): boolean {
  return policy.allowSelfInstall && !policy.disableExternalImport;
}

/* ===================== 技能目录 / 管理行 / 合并行 ===================== */

export type SkillMinRole = 'member' | 'publisher' | 'admin';

function normalizeMinRole(value: unknown): SkillMinRole {
  return value === 'admin' || value === 'publisher' || value === 'member' ? value : 'member';
}

export interface SkillCatalogLike {
  id: string;
  name: string;
  desc: string;
  /** 展示用一句话摘要（后端下发；缺省空串） */
  summary?: string;
  minRole?: string;
  available?: boolean;
  disabledReason?: string;
  moduleKey?: string;
  hasScripts?: boolean;
  /** 通用内置技能（随应用版本内置只读层；Q3-1 / Q8-1） */
  generalBuiltin?: boolean;
  /** 后端补充 C1：行内版本号（缺省不显示） */
  version?: string;
}

export interface SkillAdminRowView {
  skillId: string;
  displayName: string;
  description: string;
  /** 展示用一句话摘要（后端下发；缺省空串） */
  summary?: string;
  minRole: SkillMinRole;
  body: string;
  source: string;
  builtinMinRole: string;
  useCount: number;
  lastUsedAt: string;
  /** 通用内置技能（随应用版本内置只读层；Q3-1 / Q8-1） */
  generalBuiltin?: boolean;
  /** 后端补充 C1：行内版本号（缺省空串，不显示） */
  version?: string;
}

export function normalizeSkillAdminRows(raw: unknown): SkillAdminRowView[] {
  const payload = unwrapApiPayload(raw);
  const list = listFrom(payload, ['rows', 'items', 'list']);
  const out: SkillAdminRowView[] = [];
  for (const item of list) {
    if (!isRecord(item)) continue;
    const skillId = str(item.skillId, item.skill_id, item.id);
    if (!skillId) continue;
    const generalBuiltin = item.generalBuiltin === true || item.general_builtin === true;
    out.push({
      skillId,
      displayName: str(item.displayName, item.display_name, item.name, skillId),
      description: str(item.description, item.desc),
      summary: str(item.summary),
      minRole: normalizeMinRole(item.minRole),
      body: str(item.body),
      source: str(item.source),
      builtinMinRole: str(item.builtinMinRole, item.builtin_min_role),
      useCount: typeof item.useCount === 'number' ? item.useCount : Number(item.useCount) || 0,
      lastUsedAt: str(item.lastUsedAt, item.last_used_at),
      version: str(item.version),
      ...(generalBuiltin ? { generalBuiltin: true } : {})
    });
  }
  return out;
}

export type SkillToggleMode = 'library' | 'admin-save' | 'none';
export type SkillRowGroup = 'general' | 'installed' | 'available';

export interface SkillListRow {
  key: string;
  id: string;
  name: string;
  description: string;
  /** 展示用一句话摘要（目录优先，其次管理行，缺省空串） */
  summary: string;
  minRole: SkillMinRole;
  available: boolean;
  disabledReason: string;
  enabled: boolean;
  installed: boolean;
  group: SkillRowGroup;
  sourceLabel: string;
  sourceCode: string;
  hasScripts: boolean;
  requiresMcp: boolean;
  needsApproval: boolean;
  toggleMode: SkillToggleMode;
  toggleBlockedReason: string;
  adminBody: string;
  adminSource: string;
  version: string;
}

const ADMIN_SOURCE_LABEL: Record<string, string> = {
  builtin: '随版内置',
  'online-overwrite': '在线覆写',
  'online-new': '在线新增',
  'builtin-disabled': '内置·已停用',
  'online-disabled': '新增·已停用'
};

function isAdminDisabledSource(source: string): boolean {
  return source === 'builtin-disabled' || source === 'online-disabled';
}

export interface BuildSkillRowsInput {
  catalog: ReadonlyArray<SkillCatalogLike>;
  library: ReadonlyArray<SkillLibraryItemView>;
  adminRows: ReadonlyArray<SkillAdminRowView>;
  adminLoaded: boolean;
  canManage: boolean;
  canEditSkills: boolean;
  canConfig: boolean;
}

/**
 * 合并三类数据成统一技能行：
 * 1) 目录（当前租户真正可用/可见的技能）；2) 技能库可安装/已安装项；3) 管理列表（含停用行）。
 * 启停判定按后端真实权限：
 * - 技能库已安装项 → toggleAssistantSkillLibrary（skill:edit 管理员）；
 * - 其它内置/在线技能 → saveAssistantSkillAdmin（需管理员 + skill:edit + config 读出管理行）；
 * - 未安装 / 无权限 / 状态读不出 → 不画开关，写清原因。
 */
export function buildSkillRows(input: BuildSkillRowsInput): SkillListRow[] {
  const catalogById = new Map<string, SkillCatalogLike>();
  for (const c of input.catalog) {
    if (c && c.id && !catalogById.has(c.id)) catalogById.set(c.id, c);
  }
  const libById = new Map<string, SkillLibraryItemView>();
  for (const item of input.library) {
    if (item && item.skillId && !libById.has(item.skillId)) libById.set(item.skillId, item);
  }
  const adminById = new Map<string, SkillAdminRowView>();
  for (const row of input.adminRows) {
    if (row && row.skillId && !adminById.has(row.skillId)) adminById.set(row.skillId, row);
  }

  const order: string[] = [];
  const add = (id: string) => {
    if (id && !order.includes(id)) order.push(id);
  };
  catalogById.forEach((_v, id) => add(id));
  libById.forEach((_v, id) => add(id));
  adminById.forEach((_v, id) => add(id));

  return order.map((id) => {
    const cat = catalogById.get(id) ?? null;
    const lib = libById.get(id) ?? null;
    const admin = adminById.get(id) ?? null;

    const libInstalled = !!lib && lib.installed;
    const adminDisabled = !!admin && isAdminDisabledSource(admin.source);
    const installed = libInstalled || !!cat || !!admin;
    let enabled = false;
    if (libInstalled) enabled = lib!.enabled;
    else if (admin) enabled = !adminDisabled;
    else if (cat) enabled = true;

    const name = str(admin?.displayName, cat?.name, lib?.name, id);
    const generalBuiltin = cat?.generalBuiltin === true || admin?.generalBuiltin === true;
    const description = str(admin?.description, cat?.desc, lib?.description);
    const summary = str(cat?.summary, admin?.summary);
    const minRole = normalizeMinRole(admin?.minRole ?? cat?.minRole);
    const available = cat ? cat.available !== false : true;
    const disabledReason = !available ? str(cat?.disabledReason, '需开启依赖的业务模块') : '';
    const hasScripts = !!lib?.hasScripts || !!cat?.hasScripts;
    const requiresMcp = !!lib?.requiresMcp;
    const needsApproval = !!lib?.needsApproval || hasScripts || requiresMcp;

    let sourceLabel = '';
    let sourceCode = '';
    if (libInstalled && lib) {
      sourceCode = lib.sourceId;
      sourceLabel = lib.sourceName || lib.sourceId || '技能库';
    } else if (admin) {
      sourceCode = admin.source;
      sourceLabel = ADMIN_SOURCE_LABEL[admin.source] || admin.source || '在线技能';
    } else if (cat) {
      sourceCode = '';
      sourceLabel = '目录技能';
    } else if (lib) {
      sourceCode = lib.sourceId;
      sourceLabel = lib.sourceName || lib.sourceId || '技能库';
    }

    let toggleMode: SkillToggleMode = 'none';
    let toggleBlockedReason = '';
    if (!installed) {
      toggleMode = 'none';
      toggleBlockedReason = '未安装';
    } else if (libInstalled) {
      if (input.canManage && input.canEditSkills) {
        toggleMode = 'library';
      } else {
        toggleMode = 'none';
        toggleBlockedReason = !input.canManage ? '由管理员管理' : '需要「技能编辑」权限';
      }
    } else if (admin && input.canManage && input.canEditSkills && input.canConfig && input.adminLoaded) {
      toggleMode = 'admin-save';
    } else {
      toggleMode = 'none';
      if (!input.canManage) toggleBlockedReason = '由管理员管理';
      else if (!input.canEditSkills) toggleBlockedReason = '需要「技能编辑」权限';
      else if (!input.canConfig || !input.adminLoaded) toggleBlockedReason = '内置技能启停状态需助手配置权限才能读取';
      else toggleBlockedReason = '暂不支持在此启停';
    }

    return {
      key: id,
      id,
      name,
      description,
      summary,
      minRole,
      available,
      disabledReason,
      enabled,
      installed,
      group: generalBuiltin ? 'general' : installed ? 'installed' : 'available',
      sourceLabel,
      sourceCode,
      hasScripts,
      requiresMcp,
      needsApproval,
      toggleMode,
      toggleBlockedReason,
      adminBody: admin?.body ?? '',
      adminSource: admin?.source ?? '',
      version: str(admin?.version, lib?.version, cat?.version)
    };
  });
}

export interface SkillStatusView {
  text: string;
  cls: string;
}

export function skillStatusView(
  row: Pick<SkillListRow, 'installed' | 'enabled' | 'available' | 'disabledReason'>
): SkillStatusView {
  if (!row.installed) return { text: '未安装', cls: 'is-off' };
  if (!row.enabled) return { text: '已停用', cls: 'is-off' };
  if (!row.available) {
    return { text: `暂不可用 · ${row.disabledReason || '需开启依赖的业务模块'}`, cls: 'is-warn' };
  }
  return { text: '已启用', cls: 'is-ok' };
}

/** 行内版本号展示：去空白与多余的前导 v/V，非空统一成 vX（空串 = 不显示）；内置哈希 / builtin 标记不外露 */
export function skillVersionTag(raw: unknown): string {
  const text = str(raw);
  const v = text.replace(/^[vV]/, '');
  if (!v || /sha256/i.test(v) || /^builtin$/i.test(v) || /^[0-9a-f]{16,}$/i.test(v)) return '';
  return `v${v}`;
}

/** 开关关掉时名字旁加「停用」小标签：仅已安装且当前停用的行（读现有 installed / enabled 字段，不新增数据） */
export function isSkillStopped(row: Pick<SkillListRow, 'installed' | 'enabled'>): boolean {
  return !!row.installed && !row.enabled;
}

export function skillFlagTags(
  row: Pick<SkillListRow, 'hasScripts' | 'requiresMcp' | 'needsApproval'>
): Array<{ text: string; cls: string }> {
  const out: Array<{ text: string; cls: string }> = [];
  if (row.hasScripts) out.push({ text: '含脚本', cls: 'is-warn' });
  if (row.requiresMcp) out.push({ text: '需连接 MCP', cls: 'is-warn' });
  if (row.needsApproval) out.push({ text: '需审批', cls: 'is-warn' });
  return out;
}

const SKILL_ROLE_TEXT: Record<string, string> = {
  member: '成员可用',
  publisher: '发布人可用',
  admin: '仅管理员'
};

export function skillRoleText(role?: string | null): string {
  return (role && SKILL_ROLE_TEXT[role]) || SKILL_ROLE_TEXT.member;
}

export interface SkillRowGroupView {
  key: SkillRowGroup;
  title: string;
  rows: SkillListRow[];
}

/** 技能分组：内置通用技能在前，已安装（目录 + 技能库已安装）居中，可安装（技能库未安装项）在后；空组不输出 */
export function groupSkillRows(rows: readonly SkillListRow[]): SkillRowGroupView[] {
  const general = rows.filter((r) => r.group === 'general');
  const installed = rows.filter((r) => r.group === 'installed');
  const available = rows.filter((r) => r.group === 'available');
  const out: SkillRowGroupView[] = [];
  if (general.length) out.push({ key: 'general', title: '内置通用技能', rows: general });
  if (installed.length) out.push({ key: 'installed', title: '已安装技能', rows: installed });
  if (available.length) out.push({ key: 'available', title: '可安装技能', rows: available });
  return out;
}

export function skillSearchText(row: SkillListRow): string {
  return [
    row.name,
    row.id,
    row.description,
    row.summary,
    row.sourceLabel,
    row.sourceCode,
    row.toggleBlockedReason,
    row.disabledReason,
    row.minRole,
    row.hasScripts ? '含脚本' : '',
    row.requiresMcp ? '需连接 MCP' : '',
    row.needsApproval ? '需审批' : '',
    row.enabled ? '已启用' : '已停用'
  ].join(' ');
}

export function skillCountText(rows: readonly SkillListRow[]): string {
  const enabled = rows.filter((r) => r.installed && r.enabled).length;
  return `共 ${rows.length} 个 · ${enabled} 个已启用`;
}

/** 多关键词 AND、不区分大小写；空查询原样返回（副本） */
export function filterCapabilityRows<T>(
  rows: readonly T[],
  query: string,
  searchText: (row: T) => string
): T[] {
  const q = String(query ?? '').trim().toLowerCase();
  if (!q) return [...rows];
  const words = q.split(/\s+/).filter(Boolean);
  return rows.filter((row) => {
    const hay = searchText(row).toLowerCase();
    return words.every((w) => hay.includes(w));
  });
}

/* ===================== 工具清单 ===================== */

export type ToolStatus = 'ready' | 'waiting' | 'off' | 'admin';
export type ToolRiskLevel = 'low' | 'mid' | 'high' | 'unknown';

export interface ToolListRow {
  key: string;
  displayName: string;
  userDesc: string;
  category: string;
  riskLevel: ToolRiskLevel;
  status: ToolStatus;
  statusText: string;
  whoCanUse: string;
  kind: 'platform' | 'mcp';
  calls: number | null;
}

const TOOL_STATUS_TEXT: Record<ToolStatus, string> = {
  ready: '可用',
  waiting: '等租户开启',
  off: '已停用',
  admin: '管理员限定'
};

function normalizeToolStatus(value: unknown): ToolStatus {
  return value === 'ready' || value === 'waiting' || value === 'off' || value === 'admin' ? value : 'off';
}

function normalizeRiskLevel(value: unknown): ToolRiskLevel {
  return value === 'low' || value === 'mid' || value === 'high' ? value : 'unknown';
}

export function normalizeToolCatalog(raw: unknown): ToolListRow[] {
  const payload = unwrapApiPayload(raw);
  const list = listFrom(payload, ['rows', 'items', 'list']);
  const out: ToolListRow[] = [];
  for (const item of list) {
    if (!isRecord(item)) continue;
    const key = str(item.key, item.toolName, item.name);
    if (!key) continue;
    const status = normalizeToolStatus(item.status);
    const statusText = str(item.statusText, item.status_text);
    const callsRaw = item.calls;
    const calls = typeof callsRaw === 'number' && Number.isFinite(callsRaw) ? callsRaw : null;
    const kindRaw = str(item.kind).toLowerCase();
    out.push({
      key,
      displayName: str(item.displayName, item.display_name, item.name, key),
      userDesc: str(item.userDesc, item.user_desc, item.desc, item.description),
      category: str(item.category),
      riskLevel: normalizeRiskLevel(item.riskLevel ?? item.risk_level),
      status,
      statusText: statusText || TOOL_STATUS_TEXT[status],
      whoCanUse: str(item.whoCanUse, item.who_can_use),
      kind: kindRaw === 'mcp' || key.startsWith('mcp:') ? 'mcp' : 'platform',
      calls
    });
  }
  return out;
}

export function toolStatusClass(status: ToolStatus | string): string {
  if (status === 'ready') return 'is-ok';
  if (status === 'waiting' || status === 'admin') return 'is-warn';
  return 'is-off';
}

export function toolRiskText(risk: ToolRiskLevel | string): string {
  if (risk === 'low') return '低风险';
  if (risk === 'mid') return '中风险';
  if (risk === 'high') return '高风险';
  return '风险未标';
}

export function toolRiskClass(risk: ToolRiskLevel | string): string {
  if (risk === 'low') return 'is-ok';
  if (risk === 'mid') return 'is-warn';
  if (risk === 'high') return 'is-danger';
  return 'is-off';
}

export function toolSearchText(row: ToolListRow): string {
  return [row.displayName, row.key, row.userDesc, row.category, row.statusText, row.whoCanUse, toolRiskText(row.riskLevel)].join(' ');
}

export function toolCountText(rows: readonly ToolListRow[]): string {
  const ready = rows.filter((r) => r.status === 'ready').length;
  return `共 ${rows.length} 个 · ${ready} 个可用`;
}

/* ===================== MCP 清单 ===================== */

export interface McpListRow {
  key: string;
  id: string;
  serverName: string;
  displayName: string;
  title: string;
  statusText: string;
  statusClass: string;
  transportType: string;
  transportLabel: string;
  readOnly: string;
  readOnlyLabel: string;
  enabled: boolean;
  desc: string;
  meta: string;
  cmdSummary: string;
  cmdFull: string;
  headerKeys: string;
  remark: string;
  whoCanUse: string;
  tools: string[];
  admin: boolean;
}

export function mcpTransportLabel(transportType?: string | null): string {
  return String(transportType || '').toUpperCase() === 'STDIO' ? '本地脚本' : '网络服务';
}

function mcpStatusClass(status: string, statusText: string): string {
  const s = String(status || '').toLowerCase();
  if (s === 'ready' || s === 'ok' || s === '1' || s === 'available') return 'is-ok';
  if (s === 'off' || s === '0' || s === 'disabled' || statusText === '已停用') return 'is-off';
  return 'is-warn';
}

function summarizeCommand(args: string, url: string): string {
  const raw = args || url || '';
  return raw.length > 64 ? `${raw.slice(0, 63)}…` : raw;
}

export function normalizeMcpAdminRows(
  rawServers: unknown,
  toolRows: ReadonlyArray<Pick<ToolListRow, 'key' | 'status' | 'statusText'>>
): McpListRow[] {
  const payload = unwrapApiPayload(rawServers);
  const list = listFrom(payload, ['rows', 'items', 'list']);
  const toolByKey = new Map(toolRows.map((t) => [t.key, t]));
  const out: McpListRow[] = [];
  for (const item of list) {
    if (!isRecord(item)) continue;
    const serverName = str(item.serverName, item.server_name);
    if (!serverName) continue;
    const id = str(item.id);
    const displayName = str(item.displayName, item.display_name);
    const title = displayName || serverName;
    const transportType = str(item.transportType, item.transport_type).toUpperCase() || 'STDIO';
    const readOnly = str(item.readOnly, item.read_only) || '1';
    const enabledRaw = item.enabled;
    const enabled = enabledRaw === true || enabledRaw === 1 || String(enabledRaw ?? '') === '1';
    const tool = toolByKey.get(`mcp:${serverName}`);
    let statusText = '状态未知';
    let statusClass = 'is-off';
    if (!enabled) {
      statusText = '已停用';
      statusClass = 'is-off';
    } else if (tool) {
      statusText = tool.statusText || TOOL_STATUS_TEXT[tool.status] || '状态未知';
      statusClass = toolStatusClass(tool.status);
    }
    const args = str(item.args);
    const url = str(item.url);
    const remark = str(item.remark);
    const transportLabel = mcpTransportLabel(transportType);
    const readOnlyLabel = readOnly === '0' ? '可写' : '只读';
    const cmdSummary = summarizeCommand(args, url);
    const headerKeys = str(item.headerKeys, item.header_keys);
    out.push({
      key: `mcp:${id || serverName}`,
      id,
      serverName,
      displayName,
      title,
      statusText,
      statusClass,
      transportType,
      transportLabel,
      readOnly,
      readOnlyLabel,
      enabled,
      desc: [transportLabel, readOnlyLabel, remark].filter(Boolean).join(' · '),
      meta: `脚本/地址：${cmdSummary || '未填写'}`,
      cmdSummary,
      cmdFull: transportType === 'STDIO' ? args : url,
      headerKeys,
      remark,
      whoCanUse: '',
      tools: [],
      admin: true
    });
  }
  return out;
}

export function normalizeMcpMemberRows(rawMembers: unknown): McpListRow[] {
  const payload = unwrapApiPayload(rawMembers);
  const list = listFrom(payload, ['rows', 'items', 'list']);
  const out: McpListRow[] = [];
  for (const item of list) {
    if (!isRecord(item)) continue;
    const serverName = str(item.serverName, item.server_name);
    if (!serverName) continue;
    const displayName = str(item.displayName, item.display_name);
    const title = displayName || serverName;
    const transportType = str(item.transportType, item.transport_type).toUpperCase();
    const readOnly = str(item.readOnly, item.read_only) || '1';
    const status = str(item.status).toLowerCase();
    const statusText = str(item.statusText, item.status_text) || (status === 'ready' ? '可用' : status === 'admin' ? '管理员限定' : status === 'off' ? '已停用' : '状态未知');
    const whoCanUse = str(item.whoCanUse, item.who_can_use);
    const toolsRaw = Array.isArray(item.tools) ? item.tools : [];
    const tools = toolsRaw.map((t) => str(t)).filter(Boolean);
    const enabled = status !== 'off' && status !== 'disabled' && statusText !== '已停用';
    const readOnlyLabel = readOnly === '0' ? '可写' : '只读';
    const transportLabel = mcpTransportLabel(transportType);
    out.push({
      key: `mcp:${serverName}`,
      id: '',
      serverName,
      displayName,
      title,
      statusText,
      statusClass: mcpStatusClass(status, statusText),
      transportType,
      transportLabel,
      readOnly,
      readOnlyLabel,
      enabled,
      desc: readOnly === '0' ? '可写外部服务（平台管理员统一配置）' : '只读外部服务',
      meta: `能用的人：${whoCanUse || '—'} · 带来的工具：${
        tools.length ? tools.join('、') : '还没有调用过；第一次用过之后这里会列出工具名'
      }`,
      cmdSummary: '',
      cmdFull: '',
      headerKeys: '',
      remark: '',
      whoCanUse,
      tools,
      admin: false
    });
  }
  return out;
}

export function mcpSearchText(row: McpListRow): string {
  return [
    row.title,
    row.serverName,
    row.desc,
    row.meta,
    row.statusText,
    row.transportLabel,
    row.readOnlyLabel,
    row.whoCanUse,
    row.tools.join(' ')
  ].join(' ');
}

export function mcpCountText(rows: readonly McpListRow[]): string {
  const enabled = rows.filter((r) => r.enabled).length;
  return `共 ${rows.length} 个 · ${enabled} 个已启用`;
}

/* ===================== 表单校验 / 动作结果 / 乐观开关 ===================== */

export interface SkillImportInput {
  source: string;
  content: string;
  skillId: string;
  name: string;
  description: string;
}

const SKILL_ID_RE = /^[a-z0-9][a-z0-9-]{0,63}$/;
const MAX_IMPORT_BYTES = 200 * 1024;

function utf8ByteLength(text: string): number {
  if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(text).length;
  return unescape(encodeURIComponent(text)).length;
}

export function validateSkillImportInput(form: SkillImportInput): string | null {
  const skillId = (form.skillId || '').trim();
  if (!SKILL_ID_RE.test(skillId)) return '技能标识只支持小写英文 / 数字 / 中划线（≤64 位，如 weekly-report）';
  const name = (form.name || '').trim();
  if (!name) return '请填写技能名（≤32 字）';
  if (name.length > 32) return '技能名最多 32 个字，请精简后再试';
  const description = (form.description || '').trim();
  if (!description) return '请填写一句话说明（助手判断何时用它的唯一依据）';
  if (description.length > 1024) return '一句话说明最多 1024 个字，请精简后再试';
  const content = form.content || '';
  if (!content.trim()) return '请粘贴 SKILL.md 正文或声明式清单 JSON';
  if (utf8ByteLength(content) > MAX_IMPORT_BYTES) return '导入内容超过 200KB 上限，请精简后再试';
  if (!(form.source || '').trim()) return '请选择或填写来源（只接受管理员配置的白名单来源）';
  return null;
}

export function validateImportSource(
  source: string,
  sources: readonly SkillSourceView[],
  policy: SkillLibraryPolicyView
): string | null {
  const src = (source || '').trim();
  if (!src) return '请选择来源';
  if (src === 'external') {
    if (!policy.allowSelfInstall) return '管理员已关闭成员自助安装，当前不能导入';
    if (policy.disableExternalImport) return '管理员已关闭外部导入';
    return null;
  }
  const hit = sources.find((s) => s.sourceId === src);
  if (!hit || !hit.enabled) return '该来源不可用或已停用';
  if (!isPolicySourceAllowed(policy, src)) return '该来源不在管理员白名单内';
  return null;
}

export interface SkillCreateInput {
  skillId: string;
  displayName: string;
  description: string;
  minRole: string;
  body: string;
}

export function validateSkillCreateInput(form: SkillCreateInput): string | null {
  const skillId = (form.skillId || '').trim();
  if (!SKILL_ID_RE.test(skillId)) return '技能标识只能是英文小写 / 数字 / 中划线（≤64 位，如 weekly-report）';
  const displayName = (form.displayName || '').trim();
  if (!displayName) return '请填写技能名（≤32 字）';
  if (displayName.length > 32) return '技能名最多 32 个字，请精简后再试';
  const description = (form.description || '').trim();
  if (!description) return '请填写一句话说明——它是助手判断什么时候用这个技能的唯一依据';
  if (description.length > 1024) return '一句话说明最多 1024 个字，请精简后再试';
  if (form.minRole !== 'member' && form.minRole !== 'publisher' && form.minRole !== 'admin') {
    return '谁能用只能是成员（member）/ 发布人（publisher）/ 管理员（admin）';
  }
  const body = form.body || '';
  if (!body.trim()) return '请填写正文（详细做法）';
  if (body.length > 20000) return '正文最多 2 万字，请精简后再试';
  return null;
}

export function parseSkillMarkdown(text: string): { skillId?: string; name?: string; description?: string } {
  const out: { skillId?: string; name?: string; description?: string } = {};
  const norm = (text || '').replace(/\r\n/g, '\n');
  const m = norm.match(/^---\n([\s\S]*?)\n---(?:\n|$)/);
  if (!m) return out;
  const kv: Record<string, string> = {};
  for (const line of m[1].split('\n')) {
    const hit = line.match(/^\s*([A-Za-z0-9_-]+)\s*:\s*(.*)$/);
    if (!hit) continue;
    const v = hit[2].trim().replace(/^['"]|['"]$/g, '');
    if (v) kv[hit[1].toLowerCase()] = v;
  }
  const id = kv.id || kv.skillid || kv.name;
  if (id) out.skillId = id;
  if (kv.title || kv.displayname || kv.name) out.name = kv.title || kv.displayname || kv.name;
  if (kv.description) out.description = kv.description;
  return out;
}

export interface LibraryActionResult {
  ok: boolean;
  status: string;
  text: string;
}

/** 服务端返回 ActionResultVo：按 status 显示「已安装并启用 / 已生成申请等审批 / 失败原因」 */
export function describeLibraryActionResult(raw: unknown): LibraryActionResult {
  const payload = unwrapApiPayload(raw);
  const data = isRecord(payload) ? payload : null;
  const status = data ? str(data.status).toLowerCase() : '';
  const message = data ? str(data.message) : '';
  if (status === 'installed' || status === 'enabled' || status === 'approved') {
    return { ok: true, status, text: '已安装并启用' };
  }
  if (status === 'pending_approval' || status === 'pending' || status === 'approval_required') {
    return { ok: true, status, text: '已生成申请，等平台管理员审批' };
  }
  if (status === 'rejected' || status === 'rejected_direct' || status === 'failed' || status === 'error') {
    return { ok: false, status, text: message || '导入失败' };
  }
  if (status) return { ok: true, status, text: message || `处理结果：${status}` };
  if (message) return { ok: true, status, text: message };
  if (data && (data.installed === true || data.enabled === true)) {
    return { ok: true, status: 'installed', text: '已安装并启用' };
  }
  return { ok: false, status: '', text: '服务端没有返回处理结果，请刷新列表确认' };
}

export function resolveErrorMessage(err: unknown, fallback: string): string {
  if (typeof err === 'string' && err.trim()) return err.trim();
  if (err && typeof err === 'object') {
    const message = (err as { message?: unknown }).message;
    if (typeof message === 'string' && message.trim()) return message.trim();
    const msg = (err as { msg?: unknown }).msg;
    if (typeof msg === 'string' && msg.trim()) return msg.trim();
  }
  return fallback;
}

export interface ToggleRunOptions {
  current: boolean;
  next: boolean;
  apply: (value: boolean) => void;
  request: (next: boolean) => Promise<unknown>;
  refresh: () => Promise<unknown> | void;
}

export interface ToggleRunResult {
  ok: boolean;
  value: boolean;
  error: string;
}

/**
 * 开关乐观更新：先切到新值 → 调请求；成功调用 refresh 刷新列表；
 * 失败回滚到原值并返回内联错误（不刷新、不伪造成功）。
 */
export async function runOptimisticToggle(opts: ToggleRunOptions): Promise<ToggleRunResult> {
  opts.apply(opts.next);
  try {
    await opts.request(opts.next);
  } catch (err) {
    opts.apply(opts.current);
    return { ok: false, value: opts.current, error: resolveErrorMessage(err, '保存失败，请稍后重试') };
  }
  try {
    await opts.refresh();
  } catch {
    // 写操作已成功：刷新失败不回滚开关，由用户下次刷新兜底
  }
  return { ok: true, value: opts.next, error: '' };
}

export interface McpServerFormInput {
  serverName: string;
  transportType: string;
  argsJson: string;
  url: string;
  headers: string;
  remark: string;
}

const MCP_NAME_RE = /^[a-z][a-z0-9_]{2,29}$/;
const MCP_TRANSPORT_TYPES = ['STDIO', 'STREAMABLE_HTTP', 'SSE'] as const;
export type McpTransportType = (typeof MCP_TRANSPORT_TYPES)[number];

export function validateMcpServerInput(form: McpServerFormInput): string | null {
  const serverName = (form.serverName || '').trim();
  if (!serverName) return '请填写服务名';
  if (!MCP_NAME_RE.test(serverName)) {
    return '服务名限 3-30 位小写字母 / 数字 / 下划线，且以字母开头';
  }
  if (!MCP_TRANSPORT_TYPES.includes(form.transportType as McpTransportType)) return '请选择传输类型';
  if (form.transportType === 'STDIO') {
    const raw = (form.argsJson || '').trim();
    if (!raw) return '请填写脚本路径（JSON 数组）';
    let parsed: unknown;
    try {
      parsed = JSON.parse(raw);
    } catch {
      return '脚本路径必须是 JSON 数组，如 ["路径/xxx.mjs"]';
    }
    if (!Array.isArray(parsed) || !parsed.length || parsed.some((v) => typeof v !== 'string' || !v.trim())) {
      return '脚本路径必须是非空字符串的 JSON 数组';
    }
  } else {
    const url = (form.url || '').trim();
    if (!url) return '请填写服务地址';
    try {
      const u = new URL(url);
      if (u.protocol !== 'http:' && u.protocol !== 'https:') return '服务地址只支持 http / https';
    } catch {
      return '服务地址格式不正确，如 http://127.0.0.1:3000/mcp';
    }
  }
  const headers = (form.headers || '').trim();
  if (headers) {
    try {
      const parsed = JSON.parse(headers);
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        return '请求头必须是 JSON 对象，如 {"Authorization":"Bearer ..."}';
      }
    } catch {
      return '请求头必须是合法 JSON 对象，如 {"Authorization":"Bearer ..."}';
    }
  }
  if ((form.remark || '').trim().length > 255) return '备注最多 255 个字';
  return null;
}

export interface McpSavePayloadInput extends McpServerFormInput {
  id?: string;
  enabled: boolean;
}

export interface McpSavePayload {
  id?: string;
  serverName: string;
  displayName: string;
  transportType: McpTransportType;
  command?: string;
  args?: string;
  url?: string;
  headers?: string;
  remark: string;
  enabled: '0' | '1';
}

/** 保存载荷：编辑时不回显 headers（留空=保持原值）；STDIO 固定 node 命令；enabled 转 '1'/'0' */
export function buildMcpSavePayload(form: McpSavePayloadInput & { displayName?: string }): McpSavePayload {
  const transportType: McpTransportType =
    form.transportType === 'STREAMABLE_HTTP' || form.transportType === 'SSE' ? form.transportType : 'STDIO';
  const isStdio = transportType === 'STDIO';
  const headers = (form.headers || '').trim();
  return {
    id: form.id || undefined,
    serverName: (form.serverName || '').trim(),
    displayName: (form.displayName || '').trim(),
    transportType,
    command: isStdio ? 'node' : undefined,
    args: isStdio ? (form.argsJson || '').trim() : undefined,
    url: isStdio ? undefined : (form.url || '').trim(),
    headers: headers || undefined,
    remark: (form.remark || '').trim(),
    enabled: form.enabled ? '1' : '0'
  };
}
