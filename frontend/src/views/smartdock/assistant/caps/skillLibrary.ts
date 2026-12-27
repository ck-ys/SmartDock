/**
 * Q14 / Q16 技能库纯函数（2026-12-16）：
 * - 4 个 ZCode 文档处理技能（docx/pdf/pptx/xlsx）与 4 个查看器（未移植·缺宿主）口径；
 * - 自助安装 / 外部导入 / 待审批 / 审计 / 策略响应的归一化与校验；
 * - 页面只做渲染与请求，业务判定全部收在这里便于单测（skillLibrary.test.ts）。
 *
 * 后端契约（固定）：
 * GET  /assistant/skill/library/sources
 * GET  /assistant/skill/library/available
 * POST /assistant/skill/library/install   { skillId, sourceId }
 * POST /assistant/skill/library/import    { skillId, name, description, content, source }
 * POST /assistant/skill/library/approve   { requestId, approve }
 * POST /assistant/skill/library/uninstall { skillId }
 * POST /assistant/skill/library/toggle    { skillId, enabled }
 * GET/POST /assistant/skill/library/self-install-policy
 */

export interface DocSkillMeta {
  id: string;
  name: string;
  description: string;
  fileCount: number;
  hasScripts: boolean;
  hasReferences: boolean;
}

/** ZCode 文档处理 4 件套（Q14-1：按各技能实物标注脚本/参考：xlsx 有脚本无 references，pptx 无 scripts/references） */
export const DOC_SKILLS: DocSkillMeta[] = [
  { id: 'docx', name: '文档（Word）', description: '生成、修改 Word 文档（.docx），保留样式与结构', fileCount: 42, hasScripts: true, hasReferences: true },
  { id: 'pdf', name: 'PDF', description: '读取、拆分、合并与生成 PDF，提取文字与表格', fileCount: 41, hasScripts: true, hasReferences: true },
  { id: 'pptx', name: '演示文稿（PPT）', description: '生成与修改演示文稿（.pptx），按大纲排版', fileCount: 4, hasScripts: false, hasReferences: false },
  { id: 'xlsx', name: '表格（Excel）', description: '读写表格（.xlsx），公式重算与数据整理', fileCount: 27, hasScripts: true, hasReferences: false }
];

/** 技能「谁能用」三档人话标签（替代旧「成员及以上 / 发布人及以上」说法） */
export const SKILL_ROLE_LABEL: Record<string, string> = {
  member: '成员可用',
  publisher: '发布人可用',
  admin: '仅管理员'
};

export function skillRoleLabel(role?: string | null): string {
  return (role ? SKILL_ROLE_LABEL[role] : '') || SKILL_ROLE_LABEL.member;
}

/** 文档技能徽标：按实物如实拼接脚本/参考，缺项不写（如 xlsx 缺参考只写含脚本，pptx 仅说明文档） */
export function docSkillAttrText(skill: Pick<DocSkillMeta, 'hasScripts' | 'hasReferences'>): string {
  const parts: string[] = [];
  if (skill.hasScripts) parts.push('含脚本');
  if (skill.hasReferences) parts.push('含参考');
  return parts.length ? parts.join(' · ') : '仅说明文档';
}

export const NOT_PORTED_REASON = '暂未提供';

/**
 * 技能版本只显示可读版本号：内置内容哈希（如 builtin_sha256_938ec9…）与
 * 内部标记（builtin / 纯长十六进制）不外露，返回空串表示不显示版本。
 */
export function readableSkillVersion(raw: unknown): string {
  const v = typeof raw === 'string' ? raw.trim() : '';
  if (!v) return '';
  if (/sha256/i.test(v) || /^builtin$/i.test(v)) return '';
  if (/^[0-9a-f]{16,}$/i.test(v)) return '';
  return v;
}

export interface NotPortedViewer {
  id: string;
  name: string;
  reason: typeof NOT_PORTED_REASON;
  detail: string;
}

/** 4 个查看器依赖 ZCode 桌面端文档查看侧栏 + MCP 工具宿主，本仓缺宿主不装（Q14-1） */
export const NOT_PORTED_VIEWERS: NotPortedViewer[] = [
  { id: 'docx-viewer', name: 'Word 查看器（docx-viewer）', reason: NOT_PORTED_REASON, detail: '依赖桌面端文档查看侧栏与 MCP 工具宿主，本仓缺查看面板，暂不移植' },
  { id: 'pdf-viewer', name: 'PDF 查看器（pdf-viewer）', reason: NOT_PORTED_REASON, detail: '依赖桌面端文档查看侧栏与 MCP 工具宿主，本仓缺查看面板，暂不移植' },
  { id: 'pptx-viewer', name: 'PPT 查看器（pptx-viewer）', reason: NOT_PORTED_REASON, detail: '依赖桌面端文档查看侧栏与 MCP 工具宿主，本仓缺查看面板，暂不移植' },
  { id: 'xlsx-viewer', name: '表格查看器（xlsx-viewer）', reason: NOT_PORTED_REASON, detail: '依赖桌面端文档查看侧栏与 MCP 工具宿主，本仓缺查看面板，暂不移植' }
];

export function docSkillMeta(id: string): DocSkillMeta | null {
  return DOC_SKILLS.find((s) => s.id === id) ?? null;
}

export function notPortedViewer(id: string): NotPortedViewer | null {
  return NOT_PORTED_VIEWERS.find((v) => v.id === id) ?? null;
}

/* ===== 归一化：兼容数组 / { items / available / sources } 包装与 camelCase / snake_case ===== */

type UnknownRec = Record<string, unknown>;

function isRecord(v: unknown): v is UnknownRec {
  return !!v && typeof v === 'object' && !Array.isArray(v);
}

function str(...vals: unknown[]): string {
  for (const v of vals) {
    if (typeof v === 'string' && v.trim()) return v.trim();
    if (typeof v === 'number' && Number.isFinite(v)) return String(v);
  }
  return '';
}

function listOf(raw: unknown, keys: string[]): unknown[] {
  if (Array.isArray(raw)) return raw;
  if (isRecord(raw)) {
    for (const k of keys) {
      if (Array.isArray(raw[k])) return raw[k] as unknown[];
    }
  }
  return [];
}

/** 布尔标记兼容 true / 1 / '1' / 非空数组 / 非空对象 */
function flag(obj: UnknownRec, keys: string[]): boolean {
  for (const k of keys) {
    if (!(k in obj)) continue;
    const v = obj[k];
    if (v === true || v === 1 || v === '1' || v === 'true') return true;
    if (Array.isArray(v)) return v.length > 0;
    if (isRecord(v)) return Object.keys(v).length > 0;
    if (typeof v === 'string' && v.trim() && v !== '0' && v !== 'false') return true;
  }
  return false;
}

function hasField(obj: UnknownRec, keys: string[]): boolean {
  return keys.some((k) => obj[k] !== undefined && obj[k] !== null);
}

export interface NormalizedSource {
  sourceId: string;
  name: string;
  description: string;
  enabled: boolean;
  official: boolean;
}

export function normalizeSources(raw: unknown): NormalizedSource[] {
  return listOf(raw, ['sources', 'items', 'list', 'rows'])
    .map((item): NormalizedSource | null => {
      if (typeof item === 'string') {
        const id = item.trim();
        return id ? { sourceId: id, name: id, description: '', enabled: true, official: false } : null;
      }
      if (!isRecord(item)) return null;
      const sourceId = str(item.sourceId, item.source_id, item.id, item.key, item.code, item.name);
      if (!sourceId) return null;
      const status = str(item.status).toLowerCase();
      const enabled = item.enabled === false || status === 'disabled' || status === 'off' ? false : true;
      const official = item.official === true || str(item.kind, item.type).toLowerCase() === 'official';
      return {
        sourceId,
        name: str(item.name, item.label, item.displayName, item.display_name, sourceId),
        description: str(item.description, item.desc),
        enabled,
        official
      };
    })
    .filter((v): v is NormalizedSource => v !== null);
}

export interface NormalizedAvailableSkill {
  skillId: string;
  name: string;
  description: string;
  sourceId: string;
  sourceName: string;
  version: string;
  sha256: string;
  hasScripts: boolean;
  hasReferences: boolean;
  hasAssets: boolean;
  hasConnector: boolean;
  hasMcp: boolean;
  needsApproval: boolean;
  installed: boolean;
  enabled: boolean;
}

/** 含脚本/参考/素材/连接器/MCP 或后端显式标记需审批 → 进待审批队列 */
export function needsApproval(item: {
  hasScripts?: boolean;
  hasReferences?: boolean;
  hasAssets?: boolean;
  hasConnector?: boolean;
  hasMcp?: boolean;
  needsApproval?: boolean;
  approvalRequired?: boolean;
}): boolean {
  return !!(item.needsApproval || item.approvalRequired || item.hasScripts || item.hasReferences || item.hasAssets || item.hasConnector || item.hasMcp);
}

export function normalizeAvailableSkills(raw: unknown): NormalizedAvailableSkill[] {
  return listOf(raw, ['available', 'skills', 'items', 'list', 'rows'])
    .map((item): NormalizedAvailableSkill | null => {
      if (!isRecord(item)) return null;
      const skillId = str(item.skillId, item.skill_id, item.id, item.name);
      if (!skillId) return null;
      const hasScripts = flag(item, ['hasScripts', 'has_scripts', 'scripts', 'containsScripts', 'contains_scripts']);
      const hasReferences = flag(item, ['hasReferences', 'has_references', 'references', 'containsReferences', 'contains_references']);
      const hasAssets = flag(item, ['hasAssets', 'has_assets', 'assets', 'containsAssets', 'contains_assets']);
      const hasConnector = flag(item, ['hasConnector', 'has_connector', 'connector', 'containsConnector']);
      const hasMcp = flag(item, ['hasMcp', 'has_mcp', 'mcp', 'containsMcp']);
      const explicit = item.needsApproval === true || item.needs_approval === true || item.approvalRequired === true || item.approval_required === true;
      const installed = item.installed === true || hasField(item, ['installedVersion', 'installed_version', 'installedAt', 'installed_at']);
      const status = str(item.status).toLowerCase();
      const enabled = item.enabled !== false && status !== 'disabled' && status !== 'off';
      const flags = { hasScripts, hasReferences, hasAssets, hasConnector, hasMcp };
      return {
        skillId,
        name: str(item.name, item.displayName, item.display_name, skillId),
        description: str(item.description, item.desc),
        sourceId: str(item.sourceId, item.source_id, item.source),
        sourceName: str(item.sourceName, item.source_name),
        version: str(item.version),
        sha256: str(item.sha256, item.hash, item.digest),
        ...flags,
        needsApproval: explicit || needsApproval(flags),
        installed,
        enabled
      };
    })
    .filter((v): v is NormalizedAvailableSkill => v !== null);
}

export interface NormalizedPendingRequest {
  requestId: string;
  skillId: string;
  name: string;
  description: string;
  source: string;
  version: string;
  sha256: string;
  requestedBy: string;
  requestedAt: string;
  riskNote: string;
}

export function normalizePendingRequests(raw: unknown): NormalizedPendingRequest[] {
  return listOf(raw, ['pendingRequests', 'pending_requests', 'pending', 'requests', 'approvals', 'items'])
    .map((item): NormalizedPendingRequest | null => {
      if (!isRecord(item)) return null;
      const requestId = str(item.requestId, item.request_id, item.id);
      const skillId = str(item.skillId, item.skill_id, item.skill);
      if (!requestId && !skillId) return null;
      return {
        requestId: requestId || skillId,
        skillId,
        name: str(item.name, item.displayName, item.display_name, skillId),
        description: str(item.description, item.desc),
        source: str(item.source, item.sourceId, item.source_id),
        version: str(item.version),
        sha256: str(item.sha256, item.hash, item.digest),
        requestedBy: str(item.requestedBy, item.requested_by, item.operator, item.userName),
        requestedAt: str(item.requestedAt, item.requested_at, item.createTime, item.create_time, item.time),
        riskNote: str(item.riskNote, item.risk_note, item.reason, item.summary)
      };
    })
    .filter((v): v is NormalizedPendingRequest => v !== null);
}

export interface NormalizedSkillAudit {
  id: string;
  action: string;
  skillId: string;
  name: string;
  operator: string;
  source: string;
  version: string;
  sha256: string;
  time: string;
}

export function normalizeSkillAudit(raw: unknown): NormalizedSkillAudit[] {
  return listOf(raw, ['audit', 'auditRecords', 'audit_records', 'records', 'installs', 'items'])
    .map((item): NormalizedSkillAudit | null => {
      if (!isRecord(item)) return null;
      const skillId = str(item.skillId, item.skill_id, item.skill);
      if (!skillId && !str(item.id)) return null;
      return {
        id: str(item.id, item.auditId, item.audit_id),
        action: str(item.action, item.type, item.event, 'install'),
        skillId,
        name: str(item.name, item.displayName, item.display_name, skillId),
        operator: str(item.operator, item.installedBy, item.installed_by, item.userName, item.user),
        source: str(item.source, item.sourceId, item.source_id),
        version: str(item.version),
        sha256: str(item.sha256, item.hash, item.digest),
        time: str(item.time, item.createTime, item.create_time, item.installedAt, item.installed_at)
      };
    })
    .filter((v): v is NormalizedSkillAudit => v !== null);
}

export interface NormalizedPolicy {
  allowSelfInstall: boolean;
  allowedSourceIds: string[];
  disableExternalImport: boolean;
}

export function normalizeSelfInstallPolicy(raw: unknown): NormalizedPolicy {
  if (!isRecord(raw)) {
    return { allowSelfInstall: true, allowedSourceIds: [], disableExternalImport: false };
  }
  // 后端 PolicyVo 字段为 enabled（允许成员自助安装）/ allowImport（允许外部导入）；同时兼容前端旧字段
  const allowSelfInstall =
    raw.allowSelfInstall === false ||
    raw.allow_self_install === false ||
    raw.selfInstallEnabled === false ||
    raw.enabled === false ||
    raw.enabled === 0
      ? false
      : true;
  const rawIds = raw.allowedSourceIds ?? raw.allowed_source_ids ?? raw.sourceWhitelist ?? raw.source_whitelist ?? raw.whitelist ?? [];
  const allowedSourceIds: string[] = [];
  if (Array.isArray(rawIds)) {
    for (const item of rawIds) {
      if (typeof item === 'string' && item.trim()) allowedSourceIds.push(item.trim());
      else if (isRecord(item)) {
        const id = str(item.sourceId, item.source_id, item.id, item.key);
        if (id) allowedSourceIds.push(id);
      }
    }
  }
  const disableExternalImport =
    raw.disableExternalImport === true ||
    raw.disable_external_import === true ||
    raw.allowImport === false ||
    raw.allow_import === false ||
    raw.allowImport === 0 ||
    raw.allow_import === 0;
  return { allowSelfInstall, allowedSourceIds: [...new Set(allowedSourceIds)], disableExternalImport };
}

/** 成员是否能看到「安装技能 / 从外部导入」入口（管理员保留治理视图） */
export function canShowSelfInstallEntry(canManage: boolean, policy: Pick<NormalizedPolicy, 'allowSelfInstall'>): boolean {
  return canManage || policy.allowSelfInstall;
}

/** 当前是否允许安装/导入动作（关闭自助安装后一律不可用；后端仍以 403 兜底） */
export function isSelfInstallEnabled(policy: Pick<NormalizedPolicy, 'allowSelfInstall'>): boolean {
  return policy.allowSelfInstall;
}

/** 外部粘贴导入是否可用：先要允许自助安装，再要未关闭外部导入 */
export function isExternalImportEnabled(policy: Pick<NormalizedPolicy, 'allowSelfInstall' | 'disableExternalImport'>): boolean {
  return policy.allowSelfInstall && !policy.disableExternalImport;
}

/** 可安装包属性徽标（按实际属性拼接，缺项不写） */
export function skillAssetAttrText(item: { hasScripts?: boolean; hasReferences?: boolean; hasAssets?: boolean }): string {
  const parts: string[] = [];
  if (item.hasScripts) parts.push('含脚本');
  if (item.hasReferences) parts.push('含参考');
  if (item.hasAssets) parts.push('含资源');
  return parts.join(' / ');
}

/** 来源白名单：空数组 = 不额外限制（所有启用来源）；非空只允许列出的来源 */
export function isSourceAllowed(policy: Pick<NormalizedPolicy, 'allowedSourceIds'>, sourceId: string): boolean {
  if (!sourceId) return false;
  if (!policy.allowedSourceIds.length) return true;
  return policy.allowedSourceIds.includes(sourceId);
}

/** 列表接口可能把待审批/审计/策略挂在同一份返回里（兼容后端返回形态） */
export function extractLibraryMeta(raw: unknown): { pending: unknown[]; audit: unknown[]; policy: unknown } {
  if (!isRecord(raw)) return { pending: [], audit: [], policy: null };
  const pending = raw.pendingRequests ?? raw.pending_requests ?? raw.pending ?? raw.approvals;
  const audit = raw.audit ?? raw.auditRecords ?? raw.audit_records ?? raw.records;
  const policy = raw.policy ?? raw.selfInstallPolicy ?? raw.self_install_policy ?? null;
  return {
    pending: Array.isArray(pending) ? pending : [],
    audit: Array.isArray(audit) ? audit : [],
    policy
  };
}

/* ===== 外部导入（Q16）：SKILL.md frontmatter 解析 + 表单校验（≤200KB） ===== */

export interface SkillImportForm {
  skillId: string;
  name: string;
  description: string;
  content: string;
  source: string;
}

const MAX_IMPORT_BYTES = 200 * 1024;
const SKILL_ID_RE = /^[a-z0-9][a-z0-9-]{0,63}$/;

function byteLength(text: string): number {
  if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(text).length;
  return unescape(encodeURIComponent(text)).length;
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

export function validateSkillImportForm(form: SkillImportForm): string | null {
  const skillId = (form.skillId || '').trim();
  if (!SKILL_ID_RE.test(skillId)) return '技能标识只支持小写英文 / 数字 / 中划线（≤64 位，如 weekly-report）';
  const name = (form.name || '').trim();
  if (!name) return '请填写技能名（≤32 字）';
  if (name.length > 32) return '技能名最多 32 个字，请精简后再试';
  if (!(form.description || '').trim()) return '请填写一句话说明（助手判断何时用它的唯一依据）';
  if (!(form.content || '').trim()) return '请粘贴 SKILL.md 正文或声明式清单 JSON';
  if (byteLength(form.content) > MAX_IMPORT_BYTES) return '导入内容超过 200KB 上限，请精简后再试';
  if (!(form.source || '').trim()) return '请选择或填写来源（只接受管理员配置的白名单来源）';
  return null;
}
