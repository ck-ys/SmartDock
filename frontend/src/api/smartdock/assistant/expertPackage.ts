/**
 * 专家包导入与版本管理 API（二期之三 WP4；后端契约见 20261223 计划 §3.5）。
 *
 * 路径前缀 `/assistant/expert-package`；全部走 `@/utils/request`（不裸用 axios）。
 * 权限：list / detail 用 `smartdock:assistant:use`；install / import / update / rollback
 * 用 `smartdock:assistant:skill:edit`（界面按钮由父级 canManage 控制，不在这里判权限）。
 * 解包容错：响应拦截器成功时回 R 包装 `{ code, msg, data }`，AxiosResponse 再套一层；
 * 各 normalize* 同时接受驼峰 / 下划线字段（后端 VO 以联调为准），界面只认归一后的结构。
 * 安全口径：ZIP 不落盘执行；findings 里的脚本 / MCP / hooks 只会是告警（绝不放行执行）。
 * 真实加密密钥 / 内网地址不在这里出现；导入与更新由后端校验扫描令牌与内容指纹。
 */
import request from '@/utils/request';

const ROOT = '/assistant/expert-package';
const SILENT = { custom: { silent: true } } as const;

/** 上传 ZIP 大小上限：与后端 / Agent Plugins 1.1.0 校验一致（32 MB） */
export const MAX_PACKAGE_BYTES = 32 * 1024 * 1024;

export type ExpertPackageSourceKind = 'builtin' | 'zip';
export type ExpertPackageCertification = 'official' | 'verified' | 'self';
export type FindingLevel = 'hard' | 'warn' | 'info';

/** 质量记录里的基础自检项（与后端 ExpertPackageSelfCheckVo 逐字对齐） */
export interface ExpertPackageSelfCheck {
  id: string;
  label: string;
  ok: boolean;
  applicable: boolean;
  detail: string;
}

/** 质量记录里的版本更新条目（与后端 ExpertPackageUpdateRecordVo 逐字对齐） */
export interface ExpertPackageUpdateRecord {
  version: string;
  date: string;
  acceptance: string;
  selfCheck: string;
  changes: string[];
}

/** 单道验收题明细（与后端 ExpertPackageAcceptanceQuestionVo 对齐） */
export interface ExpertPackageAcceptanceQuestion {
  id: string;
  question: string;
  points: string[];
  covered: boolean;
}

/** 包级质量记录（与后端 ExpertPackageQualityVo 逐字对齐） */
export interface ExpertPackageQuality {
  acceptancePassed: number;
  acceptanceTotal: number;
  acceptanceMethod: string;
  acceptanceCheckedAt: string;
  acceptanceQuestions: ExpertPackageAcceptanceQuestion[];
  selfCheckPassed: number;
  selfCheckTotal: number;
  selfCheckCheckedAt: string;
  selfChecks: ExpertPackageSelfCheck[];
  updates: ExpertPackageUpdateRecord[];
}

/** 扫描 / 详情里的提示项：level=hard 整包拒收，warn 需用户确认，info 仅提示 */
export interface Finding {
  level: FindingLevel;
  code: string;
  message: string;
  path: string | null;
}

export interface BuiltinSkillBrief {
  skillId: string;
  name: string;
  description: string;
  version: string;
}

/** 内置通用技能分组（只读：首屏 4 个 + 总数，更多去技能库） */
export interface ExpertPackageBuiltinSkills {
  total: number;
  items: BuiltinSkillBrief[];
}

/**
 * 推荐专家包（list 返回；含协调补充的安装状态字段）：
 * `{ packageId, name, description, version, license, expertCount, skillCount, installed, installedVersion, currentVersion, hasUpdate, certification, cautious, disclaimer, prohibited, kbBindingRequired, quality }`
 */
export interface PackageSummary {
  packageId: string;
  name: string;
  displayName: string;
  description: string;
  version: string;
  license: string;
  expertCount: number;
  skillCount: number;
  installed: boolean;
  installedVersion: string;
  currentVersion: string;
  hasUpdate: boolean;
  /** 审慎包（由推荐目录元数据决定）：管理员点「安装」前需二次确认 */
  cautious: boolean;
  /** 来源分级（板 Q2-1）：official=官方精选 / verified=社区验证 / self=自导入 */
  certification?: ExpertPackageCertification;
  sourceRepo?: string;
  sourceCommit?: string;
  sourcePath?: string;
  qualityCheckedAt?: string;
  quality?: ExpertPackageQuality | null;
  disclaimer?: string;
  prohibited?: string[];
  kbBindingRequired?: boolean;
}

/** 已安装专家包（成员只读可见；回滚 / 更新仅管理员） */
export interface InstalledPackage {
  packageId: string;
  name: string;
  displayName: string;
  description: string;
  license: string;
  currentVersion: string;
  latestVersion: string;
  sourceKind: ExpertPackageSourceKind;
  /** 来源分级（后端新增；旧数据按来源兜底） */
  certification?: ExpertPackageCertification;
  sourceUrl: string;
  installedAt: string;
  installedBy: string;
  expertCount: number;
  skillCount: number;
  hasUpdate: boolean;
  localModified: boolean;
}

export interface ExpertPackageListResult {
  builtinSkills: ExpertPackageBuiltinSkills;
  recommendedPackages: PackageSummary[];
  installedPackages: InstalledPackage[];
}

export interface VersionSummary {
  version: string;
  contentHash: string;
  createdAt: string;
  createdBy: string;
  current: boolean;
  localModified: boolean;
  findingCount: number;
  note: string;
}

/** 包内技能条目（详情内容清单）：builtin=true 表示与应用内置技能同名，只引用不写入 */
export interface ExpertPackageSkill {
  skillId: string;
  displayName: string;
  description: string;
  minRole: string;
  version: string;
  locallyModified: boolean;
  disabled: boolean;
  hasScripts: boolean;
  builtin: boolean;
}

/** 包内专家条目（详情内容清单）：name 为中文显示名 */
export interface ExpertPackageExpert {
  slug: string;
  name: string;
  description: string;
  publishStatus: string;
  packageVersion: string;
  published: boolean;
}

export interface ExpertPackageDetail {
  /** 是否已安装（false=推荐包预览；旧后端缺省按已安装处理） */
  installed?: boolean;
  packageId: string;
  name: string;
  displayName: string;
  description: string;
  license: string;
  sourceKind: ExpertPackageSourceKind;
  sourceUrl: string;
  sourceRef: string;
  currentVersion: string;
  contentHash: string;
  installedAt: string;
  installedBy: string;
  localModified: boolean;
  localModifiedSkills: string[];
  expertCount: number;
  skillCount: number;
  latestBuiltinVersion: string;
  hasUpdate: boolean;
  versions: VersionSummary[];
  skills: ExpertPackageSkill[];
  experts: ExpertPackageExpert[];
  findings: Finding[];
  certification?: ExpertPackageCertification;
  sourceRepo?: string;
  sourceCommit?: string;
  sourcePath?: string;
  qualityCheckedAt?: string;
  quality?: ExpertPackageQuality | null;
  cautious?: boolean;
  disclaimer?: string;
  prohibited?: string[];
  kbBindingRequired?: boolean;
}

/** 导入扫描结果：不改业务数据表（会写扫描流水），scanToken 一次性有效 */
export interface ScanResult {
  scanToken: string;
  packageId: string;
  name: string;
  version: string;
  license: string;
  fileName: string;
  sizeBytes: number;
  structureOk: boolean;
  rejected: boolean;
  /** 审慎内容（审慎包，如健康与医疗 / 社工与个案 / 金融与财务）：导入确认时需额外确认（Q3-1） */
  cautious: boolean;
  expertCount: number;
  skillCount: number;
  scriptCount: number;
  mcpCount: number;
  hookCount: number;
  /** 压缩包统计（后端 C2）：缺哪个就 null，界面少写哪段 */
  expandedBytes: number | null;
  entryCount: number | null;
  maxCompressionRatio: number | null;
  /** 内容指纹（完整值放 title，界面只显前 12 位） */
  contentHash: string;
  /** 可选：包内专家名（后端没回就空数组，界面只写人数） */
  expertNames: string[];
  findings: Finding[];
}

export interface ImportConfirmBo {
  scanToken: string;
  confirmed: boolean;
}

export interface InstallExpertPackageOptions {
  /** 审慎包安装确认：只有显式 true 才带 cautiousConfirmed:true */
  cautiousConfirmed?: boolean;
}

export interface InstallPackageBo {
  packageId: string;
  cautiousConfirmed?: boolean;
}

export interface ImportConfirmResult {
  packageId: string;
  version: string;
  importedSkills: number;
  draftExperts: number;
  pendingApprovalSkills: number;
  status: string;
}

export interface UpdateSummary {
  addedExperts: string[];
  addedSkills: string[];
  modifiedExperts: string[];
  modifiedSkills: string[];
  localModifiedSkills: string[];
  publishedExperts: string[];
}

export interface UpdatePreviewInput {
  packageId: string;
  /** 上传 ZIP：需要选新版文件；内置推荐包不传（后端按市场比对） */
  file?: File | null;
}

export interface UpdatePreviewResult {
  packageId: string;
  currentVersion: string;
  newVersion: string;
  upToDate: boolean;
  /** 拒收：结构 / 安全硬性问题，或压缩统计超限；拒收时没有 scanToken，不能确认更新 */
  rejected: boolean;
  message: string;
  scanToken: string;
  currentHash: string;
  targetHash: string;
  license: string;
  /** 压缩包统计（后端 C2）：缺哪个就 null，界面少写哪段 */
  expandedBytes: number | null;
  entryCount: number | null;
  maxCompressionRatio: number | null;
  findings: Finding[];
  summary: UpdateSummary;
  /** 目标版本质量记录（内置推荐包升级时带，ZIP 升级 null） */
  targetQuality?: ExpertPackageQuality | null;
  targetQualityCheckedAt?: string;
}

export interface UpdateConfirmBo {
  packageId: string;
  scanToken?: string;
  confirmed: boolean;
  /** 默认 true：先备份当前版本快照再更新（可回滚） */
  backup: boolean;
  /** 已发布专家会生成新草稿、审核通过后才生效（发布覆盖 Q6-1） */
  acknowledgedRepublish?: boolean;
}

export interface RollbackBo {
  packageId: string;
  version: string;
  /** 目标快照内容指纹；同版本多次构建时可精确定位到要回滚的那份快照 */
  contentHash?: string;
  confirmed: boolean;
}

export interface RollbackResult {
  status: string;
  upToDate: boolean;
  version: string;
  currentVersion: string;
  message: string;
}

export interface UpdateSummaryRow {
  key: string;
  label: string;
  items: string[];
}

/* ===== 通用归一化工具 ===== */

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

function asRecord(v: unknown): Record<string, unknown> | null {
  return isRecord(v) ? v : null;
}

/** 解 R 包装 / AxiosResponse 包装；最多剥 4 层，避免环状对象死循环 */
export function unwrapPackageEnvelope(raw: unknown): unknown {
  let cur: unknown = raw;
  for (let i = 0; i < 4; i += 1) {
    const obj = asRecord(cur);
    if (!obj) return cur;
    if (obj.data === undefined || obj.data === null) return cur;
    const looksEnvelope = 'code' in obj || 'msg' in obj || Object.keys(obj).length === 1;
    if (!looksEnvelope) return cur;
    cur = obj.data;
  }
  return cur;
}

function str(v: unknown): string {
  if (typeof v === 'string') return v.trim();
  if (typeof v === 'number' && Number.isFinite(v)) return String(v);
  return '';
}

function num(v: unknown): number {
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '') {
    const n = Number(v);
    if (Number.isFinite(n)) return n;
  }
  return 0;
}

function numOrNull(v: unknown): number | null {
  if (v === null || v === undefined || v === '') return null;
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '') {
    const n = Number(v);
    if (Number.isFinite(n)) return n;
  }
  return null;
}

function boolFlag(v: unknown, fallback: boolean): boolean {
  if (v === true || v === false) return v;
  if (v === 1 || v === '1' || v === 'true' || v === 'TRUE') return true;
  if (v === 0 || v === '0' || v === 'false' || v === 'FALSE') return false;
  return fallback;
}

function toRecordList(raw: unknown): Record<string, unknown>[] {
  const value = unwrapPackageEnvelope(raw);
  if (Array.isArray(value)) return value.filter(isRecord);
  const obj = asRecord(value);
  if (!obj) return [];
  for (const key of ['items', 'list', 'rows', 'records', 'packages', 'experts', 'skills', 'data']) {
    const inner = obj[key];
    const unwrapped = unwrapPackageEnvelope(inner);
    if (Array.isArray(unwrapped)) return unwrapped.filter(isRecord);
  }
  return [];
}

function normalizeSourceKind(raw: unknown, hasZipSource: boolean): ExpertPackageSourceKind {
  const k = str(raw).toLowerCase();
  if (k === 'builtin' || k === 'zip') return k;
  if (k === 'upload' || k === 'uploaded' || k === 'import' || k === 'imported') return 'zip';
  return hasZipSource ? 'zip' : 'builtin';
}

function normalizeCertification(raw: unknown, fallback: ExpertPackageCertification): ExpertPackageCertification {
  const k = str(raw).toLowerCase();
  if (k === 'official' || k === 'verified' || k === 'self') return k;
  if (k === 'builtin') return 'official';
  if (k === 'zip' || k === 'upload' || k === 'uploaded' || k === 'import' || k === 'imported') return 'self';
  return fallback;
}

function normalizeStringArray(raw: unknown): string[] {
  if (typeof raw === 'string') {
    const s = raw.trim();
    return s ? [s] : [];
  }
  if (!Array.isArray(raw)) return [];
  const out: string[] = [];
  for (const item of raw) {
    if (typeof item === 'string') {
      const t = item.trim();
      if (t) out.push(t);
      continue;
    }
    const obj = asRecord(item);
    if (obj) {
      const t = str(obj.label ?? obj.name ?? obj.text ?? obj.value);
      if (t) out.push(t);
    }
  }
  return out;
}

/** 质量记录归一：缺省 / 空返回 null；同时吃驼峰与下划线 */
export function normalizeQuality(raw: unknown): ExpertPackageQuality | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const acceptanceQuestions = toRecordList(
    obj.acceptanceQuestions ?? obj.acceptance_questions ?? obj.questions
  ).map((r) => ({
    id: str(r.id),
    question: str(r.question),
    points: normalizeStringArray(r.points),
    covered: boolFlag(r.covered, false)
  }));
  const selfChecks = toRecordList(obj.selfChecks ?? obj.self_checks ?? obj.items).map((r) => ({
    id: str(r.id),
    label: str(r.label ?? r.name),
    ok: boolFlag(r.ok, false),
    applicable: boolFlag(r.applicable, true),
    detail: str(r.detail ?? r.reason)
  }));
  const updates = toRecordList(
    obj.updates ?? obj.updateRecords ?? obj.update_records ?? obj.versionHistory ?? obj.version_history
  ).map((r) => ({
    version: str(r.version),
    date: str(r.date ?? r.checkedAt ?? r.checked_at ?? r.updatedAt ?? r.updated_at),
    acceptance: str(r.acceptance ?? r.acceptanceResult ?? r.acceptance_result),
    selfCheck: str(r.selfCheck ?? r.self_check ?? r.selfCheckResult ?? r.self_check_result),
    changes: normalizeStringArray(r.changes ?? r.changeList ?? r.change_list)
  }));
  return {
    acceptancePassed: num(obj.acceptancePassed ?? obj.acceptance_passed ?? obj.passed),
    acceptanceTotal: num(obj.acceptanceTotal ?? obj.acceptance_total ?? obj.total),
    acceptanceMethod: str(obj.acceptanceMethod ?? obj.acceptance_method ?? obj.method),
    acceptanceCheckedAt: str(
      obj.acceptanceCheckedAt ??
        obj.acceptance_checked_at ??
        obj.acceptanceDate ??
        obj.acceptance_date ??
        obj.checkedAt ??
        obj.checked_at
    ),
    acceptanceQuestions,
    selfCheckPassed: num(obj.selfCheckPassed ?? obj.self_check_passed),
    selfCheckTotal: num(obj.selfCheckTotal ?? obj.self_check_total),
    selfCheckCheckedAt: str(obj.selfCheckCheckedAt ?? obj.self_check_checked_at ?? obj.checkedAt ?? obj.checked_at),
    selfChecks,
    updates
  };
}

/* ===== 纯函数：文件校验 / 展示文案 ===== */

export interface PackageFileCheck {
  ok: boolean;
  error?: string;
}

/** 文件校验：只收 .zip、≤ 32 MB、非空；错误文案直接给界面显示 */
export function validatePackageFile(file: { name?: string | null; size?: number | null } | null | undefined): PackageFileCheck {
  if (!file) return { ok: false, error: '请选择专家包 ZIP 文件' };
  const name = str(file.name);
  if (!name) return { ok: false, error: '请选择专家包 ZIP 文件' };
  if (!/\.zip$/i.test(name)) return { ok: false, error: '只支持 .zip 格式的专家包（Agent Plugins 1.1.0）' };
  const size = typeof file.size === 'number' && Number.isFinite(file.size) ? file.size : NaN;
  if (!Number.isFinite(size) || size < 0) return { ok: false, error: '文件大小未知，无法检查' };
  if (size === 0) return { ok: false, error: '文件为空，请重新导出专家包' };
  if (size > MAX_PACKAGE_BYTES) return { ok: false, error: `专家包超过 32 MB 上限（当前 ${formatPackageSize(size)}）` };
  return { ok: true };
}

export function formatPackageSize(bytes: number | null | undefined): string {
  const n = typeof bytes === 'number' && Number.isFinite(bytes) ? Math.max(0, bytes) : 0;
  if (n < 1024) return `${Math.round(n)} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  return `${(n / (1024 * 1024)).toFixed(1)} MB`;
}

/** 安装时间展示：2026-12-23T10:05:00+08:00 → 2026-12-23 10:05；空值用 — */
export function formatPackageDate(value: string | null | undefined): string {
  const s = str(value);
  if (!s) return '—';
  const m = /^(\d{4}-\d{2}-\d{2})(?:[ T](\d{2}:\d{2}))?/.exec(s);
  if (!m) return s;
  return m[2] ? `${m[1]} ${m[2]}` : m[1];
}

/** 版本号统一显示 v 前缀（v1.0.0 / 1.0.0 都显示 v1.0.0）；空值回空串 */
export function packageVersionTag(raw: string | null | undefined): string {
  const s = str(raw).replace(/^[vV]/, '');
  return s ? `v${s}` : '';
}

/** 长指纹只显示前 N 位（默认 12），超长加省略号；空值显示 — */
export function shortFingerprint(value: string | null | undefined, max = 12): string {
  const s = str(value);
  if (!s) return '—';
  if (s.length <= max) return s;
  return `${s.slice(0, max)}…`;
}

/** 推荐包分类：取 displayName 里「专家包」三个字的前半段；取不到回空串 */
export function packageCategoryLabel(displayName: string | null | undefined): string {
  const s = str(displayName);
  if (!s) return '';
  const idx = s.indexOf('专家包');
  if (idx > 0) return s.slice(0, idx).trim();
  return s.replace(/专家包/g, '').trim();
}

export function findingLevelText(level: FindingLevel | string | null | undefined): string {
  switch (String(level ?? '').toLowerCase()) {
    case 'hard':
    case 'error':
    case 'fatal':
      return '硬性拒收';
    case 'warn':
    case 'warning':
      return '需确认';
    default:
      return '提示';
  }
}

export function splitFindings(findings: Finding[] | null | undefined): { hard: Finding[]; warn: Finding[]; info: Finding[] } {
  const hard: Finding[] = [];
  const warn: Finding[] = [];
  const info: Finding[] = [];
  for (const f of Array.isArray(findings) ? findings : []) {
    if (!f) continue;
    if (f.level === 'hard') hard.push(f);
    else if (f.level === 'warn') warn.push(f);
    else info.push(f);
  }
  return { hard, warn, info };
}

export function packageSourceKindLabel(kind: ExpertPackageSourceKind | string | null | undefined): string {
  const k = String(kind ?? '').toLowerCase();
  if (k === 'builtin') return '随应用内置';
  if (k === 'zip' || k === 'upload' || k === 'uploaded') return '上传 ZIP';
  return '未知来源';
}

/** 来源分级显示名（板 Q2-1）：official=官方精选 / verified=社区验证 / self=自导入（未知按自导入） */
export function packageCertificationLabel(cert: ExpertPackageCertification | string | null | undefined): string {
  const k = String(cert ?? '').toLowerCase();
  if (k === 'official') return '官方精选';
  if (k === 'verified') return '社区验证';
  return '自导入';
}

/** 更新状态文字（不仅靠颜色）：可更新 v1.2.0 / 已是最新 */
export function packageUpdateStatusText(pkg: { hasUpdate?: boolean | null; latestVersion?: string | null } | null | undefined): string {
  if (pkg?.hasUpdate === true) {
    const tag = packageVersionTag(pkg.latestVersion);
    return tag ? `可更新 ${tag}` : '可更新';
  }
  return '已是最新';
}

function pickErrorText(raw: unknown, depth = 0): string {
  if (typeof raw === 'string') return raw.trim();
  if (depth > 3 || !isRecord(raw)) return '';
  for (const key of ['msg', 'message', 'error', 'errorMessage', 'error_message', 'detail']) {
    const val = raw[key];
    if (typeof val === 'string' && val.trim()) return val.trim();
  }
  for (const key of ['response', 'data']) {
    const nested = raw[key];
    if (typeof nested === 'string' && nested.trim()) return nested.trim();
    if (isRecord(nested)) {
      const text = pickErrorText(nested, depth + 1);
      if (text) return text;
    }
  }
  return '';
}

/** 取用户可读错误文案：优先后端 msg；网络/超时技术英文文案回落成业务兜底话 */
export function packageErrorMessage(error: unknown, fallback = '操作失败，请稍后重试'): string {
  const text = pickErrorText(error);
  if (!text) return fallback;
  if (/^(Network Error|Request failed with status code \d+)$/i.test(text)) return fallback;
  if (/^timeout of \d+ms exceeded$/i.test(text)) return fallback;
  return text;
}

/* ===== 归一化（后端字段驼峰/下划线都吃） ===== */

export function normalizeFindings(raw: unknown): Finding[] {
  const out: Finding[] = [];
  for (const item of Array.isArray(raw) ? raw : toRecordList(raw)) {
    if (typeof item === 'string') {
      const msg = item.trim();
      if (msg) out.push({ level: 'info', code: '', message: msg, path: null });
      continue;
    }
    if (!isRecord(item)) continue;
    const message = str(item.message ?? item.msg ?? item.detail ?? item.reason ?? item.title);
    const path = str(item.path ?? item.file ?? item.relPath ?? item.rel_path);
    if (!message && !path) continue;
    const lv = str(item.level ?? item.severity ?? item.type).toLowerCase();
    const level: FindingLevel =
      lv === 'hard' || lv === 'error' || lv === 'fatal' || lv === 'critical' || lv === 'reject'
        ? 'hard'
        : lv === 'warn' || lv === 'warning'
          ? 'warn'
          : 'info';
    out.push({
      level,
      code: str(item.code ?? item.rule ?? item.kind),
      message: message || '结构提示',
      path: path || null
    });
  }
  return out;
}

function normalizeBuildinSkill(raw: Record<string, unknown>): BuiltinSkillBrief | null {
  const skillId = str(raw.skillId ?? raw.skill_id ?? raw.id);
  const name = str(raw.displayName ?? raw.display_name ?? raw.name ?? raw.title);
  if (!skillId && !name) return null;
  return {
    skillId: skillId || name,
    name: name || skillId,
    description: str(raw.description ?? raw.desc),
    version: str(raw.version)
  };
}

function normalizeBuiltinSkills(raw: unknown): ExpertPackageBuiltinSkills {
  if (Array.isArray(raw)) {
    const items = raw.filter(isRecord).map(normalizeBuildinSkill).filter((x): x is BuiltinSkillBrief => x !== null);
    return { total: items.length, items };
  }
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return { total: 0, items: [] };
  const listRaw = obj.items ?? obj.skills ?? obj.list ?? obj.records ?? [];
  const items = (Array.isArray(listRaw) ? listRaw : toRecordList(listRaw))
    .filter(isRecord)
    .map(normalizeBuildinSkill)
    .filter((x): x is BuiltinSkillBrief => x !== null);
  const total = num(obj.total ?? obj.count ?? obj.totalCount ?? obj.total_count);
  return { total: Math.max(total, items.length), items };
}

export function normalizePackageSummary(raw: unknown): PackageSummary | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const packageId = str(obj.packageId ?? obj.package_id ?? obj.id);
  if (!packageId) return null;
  const installedVersion = str(obj.installedVersion ?? obj.installed_version);
  const currentVersion = str(obj.currentVersion ?? obj.current_version) || installedVersion;
  const version = str(obj.version ?? obj.latestVersion ?? obj.latest_version);
  const installedRaw = obj.installed ?? obj.isInstalled ?? obj.is_installed;
  const installed = installedRaw !== undefined ? boolFlag(installedRaw, false) : currentVersion !== '';
  return {
    packageId,
    name: str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title) || packageId,
    displayName: str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title),
    description: str(obj.description ?? obj.desc),
    version,
    license: str(obj.license ?? obj.licenseName ?? obj.license_name),
    expertCount: num(obj.expertCount ?? obj.expert_count),
    skillCount: num(obj.skillCount ?? obj.skill_count),
    installed,
    installedVersion,
    currentVersion,
    hasUpdate: boolFlag(obj.hasUpdate ?? obj.has_update ?? obj.updateAvailable ?? obj.update_available, false),
    cautious: boolFlag(obj.cautious ?? obj.requiresConfirm ?? obj.requires_confirm ?? obj.sensitive, false),
    certification: normalizeCertification(obj.certification, 'official'),
    sourceRepo: str(obj.sourceRepo ?? obj.source_repo),
    sourceCommit: str(obj.sourceCommit ?? obj.source_commit),
    sourcePath: str(obj.sourcePath ?? obj.source_path),
    qualityCheckedAt: str(obj.qualityCheckedAt ?? obj.quality_checked_at),
    quality: normalizeQuality(obj.quality ?? obj.qualityJson ?? obj.quality_json),
    disclaimer: str(obj.disclaimer ?? obj.cautiousDisclaimer ?? obj.cautious_disclaimer),
    prohibited: normalizeStringArray(obj.prohibited ?? obj.prohibitedList ?? obj.prohibited_list),
    kbBindingRequired: boolFlag(obj.kbBindingRequired ?? obj.kb_binding_required, false)
  };
}

export function normalizeInstalledPackage(raw: unknown): InstalledPackage | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const packageId = str(obj.packageId ?? obj.package_id ?? obj.id);
  if (!packageId) return null;
  const currentVersion = str(obj.currentVersion ?? obj.current_version ?? obj.installedVersion ?? obj.installed_version ?? obj.version);
  const latestVersion = str(obj.latestVersion ?? obj.latest_version ?? obj.targetVersion ?? obj.target_version ?? obj.version);
  const sourceUrl = str(obj.sourceUrl ?? obj.source_url);
  const sourceRef = str(obj.sourceRef ?? obj.source_ref);
  const sourceKind = normalizeSourceKind(obj.sourceKind ?? obj.source_kind ?? obj.source, Boolean(sourceUrl || sourceRef));
  return {
    packageId,
    name: str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title) || packageId,
    displayName: str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title),
    description: str(obj.description ?? obj.desc),
    license: str(obj.license ?? obj.licenseName ?? obj.license_name),
    currentVersion,
    latestVersion,
    sourceKind,
    certification: normalizeCertification(obj.certification, sourceKind === 'zip' ? 'self' : 'official'),
    sourceUrl,
    installedAt: str(obj.installedAt ?? obj.installed_at ?? obj.installTime ?? obj.install_time),
    installedBy: str(obj.installedBy ?? obj.installed_by ?? obj.operator ?? obj.operatorName ?? obj.operator_name),
    expertCount: num(obj.expertCount ?? obj.expert_count),
    skillCount: num(obj.skillCount ?? obj.skill_count),
    hasUpdate: boolFlag(obj.hasUpdate ?? obj.has_update ?? obj.updateAvailable ?? obj.update_available, false),
    localModified: boolFlag(obj.localModified ?? obj.local_modified, false)
  };
}

function normalizeVersionSummary(raw: unknown, currentVersion: string, currentHash: string): VersionSummary | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const version = str(obj.version ?? obj.packageVersion ?? obj.package_version);
  if (!version) return null;
  const contentHash = str(obj.contentHash ?? obj.content_hash ?? obj.hash);
  const isCurrent = obj.current !== undefined ? boolFlag(obj.current, false) : version === currentVersion;
  const findingRaw = obj.findings ?? obj.findingCount ?? obj.finding_count;
  return {
    version,
    contentHash,
    createdAt: str(obj.createdAt ?? obj.created_at ?? obj.createTime ?? obj.create_time),
    createdBy: str(obj.createdBy ?? obj.created_by ?? obj.operator ?? obj.operatorName ?? obj.operator_name),
    current: isCurrent || (currentVersion === '' && contentHash !== '' && contentHash === currentHash),
    localModified: boolFlag(obj.localModified ?? obj.local_modified, false),
    findingCount: Array.isArray(findingRaw) ? findingRaw.length : num(findingRaw),
    note: str(obj.note ?? obj.remark ?? obj.reason)
  };
}

function normalizeModifiedSkills(raw: unknown): string[] {
  if (!Array.isArray(raw)) {
    if (typeof raw === 'number' || typeof raw === 'string') return [];
    return [];
  }
  const out: string[] = [];
  for (const item of raw) {
    if (typeof item === 'string') {
      if (item.trim()) out.push(item.trim());
    } else if (isRecord(item)) {
      const name = str(item.name ?? item.skillName ?? item.skill_name ?? item.skillId ?? item.skill_id ?? item.id);
      if (name) out.push(name);
    }
  }
  return out;
}

function normalizePackageSkill(raw: unknown): ExpertPackageSkill | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const skillId = str(obj.skillId ?? obj.skill_id ?? obj.id);
  const displayName = str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title) || skillId;
  if (!skillId && !displayName) return null;
  return {
    skillId: skillId || displayName,
    displayName: displayName || skillId,
    description: str(obj.description ?? obj.desc),
    minRole: str(obj.minRole ?? obj.min_role),
    version: str(obj.version),
    locallyModified: boolFlag(obj.locallyModified ?? obj.locally_modified, false),
    disabled: boolFlag(obj.disabled, false),
    hasScripts: boolFlag(obj.hasScripts ?? obj.has_scripts, false),
    builtin: boolFlag(obj.builtin, false)
  };
}

function normalizePackageExpert(raw: unknown): ExpertPackageExpert | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const name = str(obj.name ?? obj.displayName ?? obj.display_name ?? obj.title);
  const slug = str(obj.slug ?? obj.expertSlug ?? obj.expert_slug ?? obj.id);
  if (!name && !slug) return null;
  return {
    slug: slug || name,
    name: name || slug,
    description: str(obj.description ?? obj.desc),
    publishStatus: str(obj.publishStatus ?? obj.publish_status ?? obj.status),
    packageVersion: str(obj.packageVersion ?? obj.package_version),
    published: boolFlag(obj.published, false)
  };
}

export function normalizeDetail(raw: unknown): ExpertPackageDetail | null {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return null;
  const packageId = str(obj.packageId ?? obj.package_id ?? obj.id);
  if (!packageId) return null;
  const installedRaw = obj.installed ?? obj.isInstalled ?? obj.is_installed;
  const installed = installedRaw !== undefined && installedRaw !== null ? boolFlag(installedRaw, true) : true;
  const currentVersion = str(obj.currentVersion ?? obj.current_version ?? obj.version);
  const contentHash = str(obj.contentHash ?? obj.content_hash);
  const installedAt = str(obj.installedAt ?? obj.installed_at ?? obj.installTime ?? obj.install_time);
  const installedBy = str(obj.installedBy ?? obj.installed_by);
  const sourceUrl = str(obj.sourceUrl ?? obj.source_url);
  const sourceRef = str(obj.sourceRef ?? obj.source_ref);
  const sourceKind = normalizeSourceKind(obj.sourceKind ?? obj.source_kind ?? obj.source, Boolean(sourceUrl || sourceRef));
  const versionsRaw = obj.versions ?? obj.versionList ?? obj.version_list ?? obj.snapshots ?? obj.versionSnapshots ?? obj.version_snapshots;
  const versions: VersionSummary[] = toRecordList(versionsRaw)
    .map((v) => normalizeVersionSummary(v, currentVersion, contentHash))
    .filter((v): v is VersionSummary => v !== null);
  if (installed && currentVersion && !versions.some((v) => v.version === currentVersion)) {
    versions.unshift({
      version: currentVersion,
      contentHash,
      createdAt: installedAt,
      createdBy: installedBy,
      current: true,
      localModified: false,
      findingCount: 0,
      note: ''
    });
  }
  const skills = toRecordList(obj.skills ?? obj.skillList ?? obj.skill_list)
    .map(normalizePackageSkill)
    .filter((x): x is ExpertPackageSkill => x !== null);
  const experts = toRecordList(obj.experts ?? obj.expertList ?? obj.expert_list)
    .map(normalizePackageExpert)
    .filter((x): x is ExpertPackageExpert => x !== null);
  return {
    installed,
    packageId,
    name: str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title) || packageId,
    displayName: str(obj.displayName ?? obj.display_name ?? obj.name ?? obj.title) || packageId,
    description: str(obj.description ?? obj.desc),
    license: str(obj.license ?? obj.licenseName ?? obj.license_name),
    sourceKind,
    sourceUrl,
    sourceRef,
    currentVersion,
    contentHash,
    installedAt,
    installedBy,
    localModified: boolFlag(obj.localModified ?? obj.local_modified, false),
    localModifiedSkills: normalizeModifiedSkills(obj.localModifiedSkills ?? obj.local_modified_skills),
    expertCount: num(obj.expertCount ?? obj.expert_count) || experts.length,
    skillCount: num(obj.skillCount ?? obj.skill_count) || skills.length,
    latestBuiltinVersion: str(obj.latestBuiltinVersion ?? obj.latest_builtin_version),
    hasUpdate: boolFlag(obj.hasUpdate ?? obj.has_update, false),
    versions,
    skills,
    experts,
    findings: normalizeFindings(obj.findings ?? obj.findings_json ?? obj.scanFindings ?? obj.scan_findings),
    certification: normalizeCertification(obj.certification, sourceKind === 'zip' ? 'self' : 'official'),
    sourceRepo: str(obj.sourceRepo ?? obj.source_repo),
    sourceCommit: str(obj.sourceCommit ?? obj.source_commit),
    sourcePath: str(obj.sourcePath ?? obj.source_path),
    qualityCheckedAt: str(obj.qualityCheckedAt ?? obj.quality_checked_at),
    quality: normalizeQuality(obj.quality ?? obj.qualityJson ?? obj.quality_json),
    cautious: boolFlag(obj.cautious ?? obj.cautiousRequired ?? obj.cautious_required, false),
    disclaimer: str(obj.disclaimer ?? obj.cautiousDisclaimer ?? obj.cautious_disclaimer),
    prohibited: normalizeStringArray(obj.prohibited ?? obj.prohibitedList ?? obj.prohibited_list),
    kbBindingRequired: boolFlag(obj.kbBindingRequired ?? obj.kb_binding_required, false)
  };
}

export function normalizeListResult(raw: unknown): ExpertPackageListResult {
  const obj = asRecord(unwrapPackageEnvelope(raw));
  if (!obj) return { builtinSkills: { total: 0, items: [] }, recommendedPackages: [], installedPackages: [] };
  const builtinRaw = obj.builtinSkills ?? obj.builtin_skills ?? obj.genericSkills ?? obj.generic_skills ?? obj.builtinSkillGroup ?? obj.builtin_skill_group;
  const recommendedRaw = obj.recommendedPackages ?? obj.recommended_packages ?? obj.recommended ?? obj.recommendedList ?? obj.recommended_list;
  const installedRaw = obj.installedPackages ?? obj.installed_packages ?? obj.installed ?? obj.installedList ?? obj.installed_list;
  return {
    builtinSkills: normalizeBuiltinSkills(builtinRaw),
    recommendedPackages: toRecordList(recommendedRaw)
      .map(normalizePackageSummary)
      .filter((x): x is PackageSummary => x !== null),
    installedPackages: toRecordList(installedRaw)
      .map(normalizeInstalledPackage)
      .filter((x): x is InstalledPackage => x !== null)
  };
}

function scanCount(obj: Record<string, unknown>, keys: string[]): number {
  const counts = asRecord(obj.counts);
  for (const key of keys) {
    if (obj[key] !== undefined && obj[key] !== null) return num(obj[key]);
    if (counts && counts[key] !== undefined && counts[key] !== null) return num(counts[key]);
  }
  return 0;
}

function optNum(v: unknown): number | null {
  if (v === undefined || v === null || v === '') return null;
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '') {
    const n = Number(v);
    if (Number.isFinite(n)) return n;
  }
  return null;
}

function normalizeNameList(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const out: string[] = [];
  for (const item of raw) {
    if (typeof item === 'string') {
      const s = item.trim();
      if (s) out.push(s);
    } else if (isRecord(item)) {
      const s = str(item.name ?? item.displayName ?? item.display_name ?? item.expertName ?? item.expert_name ?? item.title);
      if (s) out.push(s);
    }
  }
  return out;
}

export function normalizeScanResult(raw: unknown): ScanResult {
  const root = asRecord(unwrapPackageEnvelope(raw)) ?? {};
  const inner = asRecord(root.scanResult ?? root.scan_result ?? root.scan ?? root.result);
  const flat: Record<string, unknown> = inner ? { ...root, ...inner } : root;
  const findings = normalizeFindings(flat.findings ?? flat.findings_json ?? flat.items);
  const structRaw = flat.structureOk ?? flat.structure_ok ?? flat.schemaValid ?? flat.schema_valid ?? flat.valid;
  const structureOk = structRaw === undefined ? true : boolFlag(structRaw, true);
  let rejectedRaw: unknown;
  for (const key of ['rejected', 'blocked', 'reject']) {
    if (flat[key] !== undefined && flat[key] !== null) {
      rejectedRaw = flat[key];
      break;
    }
  }
  if (rejectedRaw === undefined) {
    if (flat.accept === false || flat.accepted === false) rejectedRaw = true;
    else if (flat.accept === true || flat.accepted === true) rejectedRaw = false;
  }
  const statusText = str(flat.status).toUpperCase();
  const rejectedFlag =
    rejectedRaw !== undefined ? boolFlag(rejectedRaw, false) : statusText === 'REJECTED' || statusText === 'REJECT';
  const rejected = rejectedFlag || !structureOk || findings.some((f) => f.level === 'hard');
  const expertNames =
    normalizeNameList(flat.expertNames ?? flat.expert_names).length > 0
      ? normalizeNameList(flat.expertNames ?? flat.expert_names)
      : normalizeNameList(flat.experts);
  return {
    scanToken: str(flat.scanToken ?? flat.scan_token ?? flat.token),
    packageId: str(flat.packageId ?? flat.package_id ?? flat.id),
    name: str(flat.name ?? flat.packageName ?? flat.package_name ?? flat.displayName ?? flat.display_name),
    version: str(flat.version ?? flat.packageVersion ?? flat.package_version),
    license: str(flat.license ?? flat.licenseName ?? flat.license_name),
    fileName: str(flat.fileName ?? flat.file_name ?? flat.originalFilename ?? flat.original_filename),
    sizeBytes: num(flat.sizeBytes ?? flat.size_bytes ?? flat.size),
    structureOk,
    rejected,
    cautious: boolFlag(flat.cautious ?? flat.requiresConfirm ?? flat.requires_confirm ?? flat.sensitive, false),
    expertCount: scanCount(flat, ['expertCount', 'expert_count', 'experts']),
    skillCount: scanCount(flat, ['skillCount', 'skill_count', 'skills']),
    scriptCount: scanCount(flat, ['scriptCount', 'script_count', 'scripts']),
    mcpCount: scanCount(flat, ['mcpCount', 'mcp_count', 'mcp']),
    hookCount: scanCount(flat, ['hookCount', 'hook_count', 'hooks']),
    expandedBytes: optNum(flat.expandedBytes ?? flat.expanded_bytes),
    entryCount: optNum(flat.entryCount ?? flat.entry_count),
    maxCompressionRatio: optNum(flat.maxCompressionRatio ?? flat.max_compression_ratio),
    contentHash: str(flat.contentHash ?? flat.content_hash ?? flat.fingerprint ?? flat.sha256),
    expertNames,
    findings
  };
}

export function normalizeImportResult(raw: unknown): ImportConfirmResult {
  const obj = asRecord(unwrapPackageEnvelope(raw)) ?? {};
  return {
    packageId: str(obj.packageId ?? obj.package_id),
    version: str(obj.version ?? obj.packageVersion ?? obj.package_version),
    importedSkills: num(obj.importedSkills ?? obj.imported_skills ?? obj.skillCount ?? obj.skill_count),
    draftExperts: num(obj.draftExperts ?? obj.draft_experts ?? obj.expertCount ?? obj.expert_count),
    pendingApprovalSkills: num(obj.pendingApprovalSkills ?? obj.pending_approval_skills ?? obj.pendingSkills ?? obj.pending_skills),
    status: str(obj.status) || 'IMPORTED'
  };
}

export function normalizeRollbackResult(raw: unknown): RollbackResult {
  const obj = asRecord(unwrapPackageEnvelope(raw)) ?? {};
  const status = str(obj.status ?? obj.action).toUpperCase();
  return {
    status,
    upToDate: status === 'UP_TO_DATE' || boolFlag(obj.upToDate ?? obj.up_to_date, false),
    version: str(obj.version ?? obj.targetVersion ?? obj.target_version),
    currentVersion: str(obj.currentVersion ?? obj.current_version),
    message: str(obj.message ?? obj.msg)
  };
}

function nameList(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const out: string[] = [];
  for (const item of raw) {
    if (typeof item === 'string') {
      if (item.trim()) out.push(item.trim());
    } else if (isRecord(item)) {
      const name = str(item.name ?? item.displayName ?? item.display_name ?? item.expertName ?? item.expert_name ?? item.skillName ?? item.skill_name ?? item.skillId ?? item.skill_id ?? item.id);
      if (name) out.push(name);
    }
  }
  return out;
}

function firstList(sources: unknown[], keys: string[]): string[] {
  for (const src of sources) {
    const obj = asRecord(src);
    if (!obj) continue;
    for (const key of keys) {
      if (obj[key] !== undefined && obj[key] !== null) return nameList(obj[key]);
    }
  }
  return [];
}

export function normalizeUpdatePreview(raw: unknown): UpdatePreviewResult {
  const root = asRecord(unwrapPackageEnvelope(raw)) ?? {};
  const inner = asRecord(root.preview ?? root.updatePreview ?? root.update_preview ?? root.result);
  const obj = inner ?? root;
  const sources = [obj.summary, obj.changes, obj.changeSummary, obj.change_summary, inner, root];
  return {
    packageId: str(obj.packageId ?? obj.package_id ?? root.packageId ?? root.package_id),
    currentVersion: str(obj.currentVersion ?? obj.current_version ?? obj.fromVersion ?? obj.from_version ?? root.currentVersion ?? root.current_version),
    newVersion: str(obj.newVersion ?? obj.new_version ?? obj.toVersion ?? obj.to_version ?? root.newVersion ?? root.new_version),
    upToDate: boolFlag(obj.upToDate ?? obj.up_to_date ?? root.upToDate ?? root.up_to_date, false),
    rejected: boolFlag(obj.rejected ?? obj.refuse ?? root.rejected, false),
    message: str(obj.message ?? obj.msg ?? root.message),
    scanToken: str(obj.scanToken ?? obj.scan_token ?? obj.token ?? root.scanToken ?? root.scan_token),
    currentHash: str(obj.currentHash ?? obj.current_hash ?? root.currentHash ?? root.current_hash),
    targetHash: str(obj.targetHash ?? obj.target_hash ?? obj.newHash ?? obj.new_hash ?? root.targetHash ?? root.target_hash),
    license: str(obj.license ?? obj.licenseName ?? obj.license_name ?? root.license ?? root.licenseName ?? root.license_name),
    expandedBytes: numOrNull(obj.expandedBytes ?? obj.expanded_bytes ?? root.expandedBytes ?? root.expanded_bytes),
    entryCount: numOrNull(obj.entryCount ?? obj.entry_count ?? root.entryCount ?? root.entry_count),
    maxCompressionRatio: numOrNull(
      obj.maxCompressionRatio ?? obj.max_compression_ratio ?? root.maxCompressionRatio ?? root.max_compression_ratio
    ),
    findings: normalizeFindings(obj.findings ?? obj.scanFindings ?? obj.scan_findings ?? root.findings),
    summary: {
      addedExperts: firstList(sources, ['addedExperts', 'added_experts', 'newExperts', 'new_experts']),
      addedSkills: firstList(sources, ['addedSkills', 'added_skills', 'newSkills', 'new_skills']),
      modifiedExperts: firstList(sources, ['modifiedExperts', 'modified_experts', 'updatedExperts', 'updated_experts']),
      modifiedSkills: firstList(sources, ['modifiedSkills', 'modified_skills', 'updatedSkills', 'updated_skills']),
      localModifiedSkills: firstList(sources, ['localModifiedSkills', 'local_modified_skills', 'localModified', 'local_modified']),
      publishedExperts: firstList(sources, ['publishedExperts', 'published_experts', 'republishExperts', 'republish_experts'])
    },
    targetQuality: normalizeQuality(
      obj.targetQuality ?? obj.target_quality ?? root.targetQuality ?? root.target_quality
    ),
    targetQualityCheckedAt: str(
      obj.targetQualityCheckedAt ?? obj.target_quality_checked_at ?? root.targetQualityCheckedAt ?? root.target_quality_checked_at
    )
  };
}

/**
 * 更新确认摘要四行：新增 / 修改 / 本地修改 / 许可证 · 扫描。
 * 没有内容的行返回空数组（界面写「无」）；许可证 · 扫描行始终有一句「{许可} · {N} 条需要确认」。
 */
export function updateSummaryRows(
  preview: (Pick<UpdatePreviewResult, 'summary'> & { findings?: Finding[] }) | null | undefined,
  opts?: { license?: string | null }
): UpdateSummaryRow[] {
  const s = preview?.summary;
  const added = Array.from(new Set([...(s?.addedExperts ?? []), ...(s?.addedSkills ?? [])]));
  const modified = Array.from(
    new Set([...(s?.modifiedExperts ?? []), ...(s?.modifiedSkills ?? []), ...(s?.publishedExperts ?? [])])
  );
  const localModified = Array.from(new Set([...(s?.localModifiedSkills ?? [])]));
  const warnCount = Array.isArray(preview?.findings) ? preview.findings.filter((f) => f && f.level === 'warn').length : 0;
  const license = str(opts?.license) || '未标注';
  return [
    { key: 'added', label: '新增', items: added },
    { key: 'modified', label: '修改', items: modified },
    { key: 'localModified', label: '本地修改', items: localModified },
    { key: 'licenseScan', label: '许可证 · 扫描', items: [`${license} · ${warnCount} 条需要确认`] }
  ];
}

/** 安装请求体：只带 packageId；审慎包显式确认时才带 cautiousConfirmed:true（非审慎包不含该键） */
export function buildInstallBo(packageId: string, opts?: InstallExpertPackageOptions): InstallPackageBo {
  const bo: InstallPackageBo = { packageId };
  if (opts?.cautiousConfirmed === true) bo.cautiousConfirmed = true;
  return bo;
}

/** 导入确认请求体：只带契约字段 { scanToken, confirmed }（审慎确认只在安装推荐包时校验） */
export function buildImportConfirmBo(input: { scanToken: string; confirmed?: boolean }): ImportConfirmBo {
  return { scanToken: input.scanToken, confirmed: input.confirmed === true };
}

/** 更新确认请求体：backup 默认 true（发布 Q6-1）；acknowledgedRepublish 仅在为 true 时带 */
export function buildUpdateConfirmBo(input: UpdateConfirmBo): UpdateConfirmBo {
  const bo: UpdateConfirmBo = {
    packageId: input.packageId,
    confirmed: input.confirmed === true,
    backup: input.backup !== false
  };
  if (input.scanToken) bo.scanToken = input.scanToken;
  if (input.acknowledgedRepublish === true) bo.acknowledgedRepublish = true;
  return bo;
}

/* ===== 请求函数 ===== */

export async function listExpertPackages(): Promise<ExpertPackageListResult> {
  const res = await request<unknown>({ url: `${ROOT}/list`, method: 'get', ...SILENT });
  return normalizeListResult(res);
}

export async function getExpertPackageDetail(packageId: string): Promise<ExpertPackageDetail> {
  const res = await request<unknown>({ url: `${ROOT}/detail`, method: 'get', params: { packageId }, ...SILENT });
  const detail = normalizeDetail(res);
  if (!detail) throw new Error('专家包详情格式异常');
  return detail;
}

/** 推荐包「安装」：POST /assistant/expert-package/install，body { packageId[, cautiousConfirmed:true] } */
export async function installExpertPackage(
  packageId: string,
  opts?: InstallExpertPackageOptions
): Promise<ImportConfirmResult> {
  const res = await request<unknown>({
    url: `${ROOT}/install`,
    method: 'post',
    data: buildInstallBo(packageId, opts),
    ...SILENT
  });
  return normalizeImportResult(res);
}

/** 导入第 2 步：上传 ZIP 扫描（multipart，字段 file）；不改业务数据表（会写扫描流水），返回一次性 scanToken */
export async function scanExpertPackageImport(file: File): Promise<ScanResult> {
  const form = new FormData();
  form.append('file', file);
  const res = await request<unknown>({
    url: `${ROOT}/import/scan`,
    method: 'post',
    data: form,
    headers: { repeatSubmit: false },
    ...SILENT
  });
  return normalizeScanResult(res);
}

/** 导入第 3 步：带 scanToken 确认导入为草稿（技能 / 专家草稿，不自动发布） */
export async function confirmExpertPackageImport(bo: ImportConfirmBo): Promise<ImportConfirmResult> {
  const res = await request<unknown>({ url: `${ROOT}/import/confirm`, method: 'post', data: bo, ...SILENT });
  return normalizeImportResult(res);
}

/** 检查更新 / 更新预览：内置包 JSON { packageId }；ZIP 包 multipart（packageId + file） */
export async function previewExpertPackageUpdate(input: UpdatePreviewInput): Promise<UpdatePreviewResult> {
  if (input.file) {
    const form = new FormData();
    form.append('packageId', input.packageId);
    form.append('file', input.file);
    const res = await request<unknown>({
      url: `${ROOT}/update/preview`,
      method: 'post',
      data: form,
      headers: { repeatSubmit: false },
      ...SILENT
    });
    return normalizeUpdatePreview(res);
  }
  const res = await request<unknown>({
    url: `${ROOT}/update/preview`,
    method: 'post',
    data: { packageId: input.packageId },
    ...SILENT
  });
  return normalizeUpdatePreview(res);
}

/** 更新确认：先备份旧快照再切新版；已发布专家只生成新草稿（发布覆盖 Q6-1） */
export async function confirmExpertPackageUpdate(bo: UpdateConfirmBo): Promise<void> {
  await request<unknown>({ url: `${ROOT}/update/confirm`, method: 'post', data: bo, ...SILENT });
}

/** 回滚到历史版本快照（先快照当前版本，再恢复目标；需二次确认）；返回真实结果（可能已是目标版本） */
export async function rollbackExpertPackage(bo: RollbackBo): Promise<RollbackResult> {
  const res = await request<unknown>({ url: `${ROOT}/rollback`, method: 'post', data: bo, ...SILENT });
  return normalizeRollbackResult(res);
}
