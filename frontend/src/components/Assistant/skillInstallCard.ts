/**
 * 聊天安装确认卡纯函数（三张板并行 Q9 ★ 案 1 / 契约 §1.5，2026-12-17）。
 *
 * 解析模型工具 search_skill_library 的返回 JSON（只读查询，结构化建议），
 * 把三个 installMode 映射成动作文案，并解释服务端安装/申请结果。
 * 安全口径：
 * - 只认服务端返回的 status（installed / pending_approval）；其它状态一律按失败显示、可重试；
 * - reject_direct 不提供直装动作，MCP / 连接器只能到技能库提交申请等平台管理员审批；
 * - 未知动作 / 重复点击 / 迟到应答一律忽略，Reference 请求令牌（stepId + skillId + 序号）。
 */
import { parseToolJson } from './toolJson';

export const SKILL_SEARCH_TOOL = 'search_skill_library';
export const INSTALL_ACTION_ID = 'install_or_request';

export type SkillInstallMode = 'self_install' | 'approval_required' | 'reject_direct';

const INSTALL_MODES: SkillInstallMode[] = ['self_install', 'approval_required', 'reject_direct'];

export interface SkillInstallItem {
  skillId: string;
  name: string;
  description: string;
  source: string;
  version: string;
  sha256: string;
  hasScripts: boolean;
  requiresMcp: boolean;
  needsApproval: boolean;
  tenantId: string;
  tenantName: string;
  installMode: SkillInstallMode;
}

export interface SkillInstallCardData {
  tenantId: string;
  tenantName: string;
  items: SkillInstallItem[];
}

export type SkillInstallPhase = 'idle' | 'submitting' | 'installed' | 'pending_approval' | 'error';

export interface SkillInstallItemState {
  phase: SkillInstallPhase;
  /** 正在等待回应的请求令牌；只有与当前等待项匹配且未卸载/未换会话才落状态 */
  token: string | null;
  message: string;
  requestId?: string;
}

export interface InstallActionView {
  actionId: string | null;
  label: string;
  callApi: boolean;
  notice: string;
}

export interface InstallOutcome {
  kind: 'installed' | 'pending_approval' | 'error';
  status?: string;
  requestId?: string;
  message: string;
}

const ACTION_SELF: InstallActionView = {
  actionId: INSTALL_ACTION_ID,
  label: '安装并启用',
  callApi: true,
  notice: ''
};
const ACTION_APPROVAL: InstallActionView = {
  actionId: INSTALL_ACTION_ID,
  label: '生成申请',
  callApi: true,
  notice: ''
};
const ACTION_REJECT: InstallActionView = {
  actionId: null,
  label: '',
  callApi: false,
  notice: 'MCP / 连接器不在聊天框直装，请到技能库提交申请，由平台管理员审批'
};
const ACTION_UNKNOWN: InstallActionView = {
  actionId: null,
  label: '',
  callApi: false,
  notice: '未知安装方式，不在聊天框直接处理'
};

function str(v: unknown): string {
  return typeof v === 'string' ? v : '';
}

function bool(v: unknown): boolean {
  return v === true;
}

function asObject(v: unknown): Record<string, unknown> | null {
  return v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
}

function normalizeItem(raw: unknown, fallbackTenantId: string, fallbackTenantName: string): SkillInstallItem | null {
  const obj = asObject(raw);
  if (!obj) {
    return null;
  }
  const skillId = str(obj.skillId).trim();
  if (!skillId) {
    return null;
  }
  const modeRaw = str(obj.installMode);
  if (!(INSTALL_MODES as string[]).includes(modeRaw)) {
    return null;
  }
  const installMode = modeRaw as SkillInstallMode;
  return {
    skillId,
    name: str(obj.name).trim() || skillId,
    description: str(obj.description),
    source: str(obj.source),
    version: str(obj.version),
    sha256: str(obj.sha256),
    hasScripts: bool(obj.hasScripts),
    requiresMcp: bool(obj.requiresMcp),
    needsApproval: bool(obj.needsApproval),
    tenantId: str(obj.tenantId) || fallbackTenantId,
    tenantName: str(obj.tenantName) || fallbackTenantName,
    installMode
  };
}

/**
 * 解析 search_skill_library 的返回 JSON（兼容后端双层编码，复用 parseToolJson）。
 * 只有 ok===true 且 items 为非空数组、至少有一条 installMode 合法且带 skillId 的候选时返回数据；
 * 其它情况返回 null，调用方回退普通工具行（不崩、不冒充）。
 */
export function parseSkillInstallResult(raw: string, fallbackTenantId = '', fallbackTenantName = ''): SkillInstallCardData | null {
  if (typeof raw !== 'string' || !raw.trim()) {
    return null;
  }
  const parsed = parseToolJson(raw);
  const obj = asObject(parsed);
  if (!obj || obj.ok !== true) {
    return null;
  }
  if (!Array.isArray(obj.items) || obj.items.length === 0) {
    return null;
  }
  const tenantId = str(obj.tenantId) || fallbackTenantId;
  const tenantName = str(obj.tenantName) || fallbackTenantName;
  const items: SkillInstallItem[] = [];
  for (const entry of obj.items) {
    const item = normalizeItem(entry, tenantId, tenantName);
    if (item) {
      items.push(item);
    }
  }
  if (items.length === 0) {
    return null;
  }
  return { tenantId, tenantName, items };
}

export interface SkillInstallStepLike {
  name?: string;
  resultFull?: string;
}

/** 步骤 → 安装确认卡数据；不是该工具 / 解析失败 / 非 ok / 空清单返回 null（回退普通工具行） */
export function skillInstallCardOfStep(step: SkillInstallStepLike | null | undefined): SkillInstallCardData | null {
  if (!step || step.name !== SKILL_SEARCH_TOOL) {
    return null;
  }
  return parseSkillInstallResult(step.resultFull ?? '');
}

/** installMode → 动作视图（唯一决定按钮/说明的入口，未知值一律不给动作） */
export function installActionFor(mode: unknown): InstallActionView {
  if (mode === 'self_install') {
    return ACTION_SELF;
  }
  if (mode === 'approval_required') {
    return ACTION_APPROVAL;
  }
  if (mode === 'reject_direct') {
    return ACTION_REJECT;
  }
  return ACTION_UNKNOWN;
}

/** 只接受当前模式允许的动作标识；未知动作 / reject_direct 一律拒绝（不发写请求） */
export function acceptsInstallAction(actionId: unknown, mode: unknown): boolean {
  const action = installActionFor(mode);
  return action.callApi && action.actionId === actionId;
}

export function canSubmitInstall(phase: SkillInstallPhase): boolean {
  return phase === 'idle' || phase === 'error';
}

/** 按钮文案：提交中 / 已安装 / 已生成申请 / 重试 / 对应模式下的人话动作 */
export function installButtonText(mode: SkillInstallMode, phase: SkillInstallPhase): string {
  if (phase === 'submitting') {
    return '提交中…';
  }
  if (phase === 'installed') {
    return '已安装并启用';
  }
  if (phase === 'pending_approval') {
    return '已生成申请';
  }
  if (phase === 'error') {
    return '重试';
  }
  return installActionFor(mode).label;
}

export function displayModeLabel(mode: unknown): string {
  if (mode === 'self_install') {
    return '可自助安装';
  }
  if (mode === 'approval_required') {
    return '需审批（只生成申请）';
  }
  if (mode === 'reject_direct') {
    return '不在聊天框直装';
  }
  return '未知方式';
}

/** sha256 展示截断（title 由组件放全量） */
export function shortSha256(sha: string): string {
  const s = (sha ?? '').trim();
  if (!s) {
    return '—';
  }
  if (s.length <= 16) {
    return s;
  }
  return `${s.slice(0, 12)}…${s.slice(-4)}`;
}

/** 请求令牌：toolStep.id + skillId + 序号（序号全局递增，防重放/防并发覆盖） */
export function makeInstallToken(stepId: string, skillId: string, seq: number): string {
  return `${stepId}:${skillId}:${seq}`;
}

/** 只有仍匹配当前等待项、组件未卸载且未切换会话时才允许把应答落到 UI 状态 */
export function isCurrentInstallWaiter(
  waiter: SkillInstallItemState | null | undefined,
  token: string,
  alive: boolean,
  sameSession: boolean
): boolean {
  return alive && sameSession && !!waiter && waiter.phase === 'submitting' && waiter.token === token;
}

function unwrapActionResult(res: unknown): Record<string, unknown> | null {
  const obj = asObject(res);
  if (!obj) {
    return null;
  }
  const inner = asObject(obj.data);
  return inner ?? obj;
}

/**
 * 解释服务端安装/申请结果：只认 status === 'installed' / 'pending_approval'；
 * 其它 / 缺失一律按错误返回（绝不冒充已安装），保留服务端 message 供人话展示。
 */
export function interpretInstallResponse(res: unknown): InstallOutcome {
  const payload = unwrapActionResult(res);
  const status = str(payload?.status);
  if (status === 'installed') {
    return {
      kind: 'installed',
      status,
      message: '已安装并启用。安装不等于授权执行，工具权限仍受现有审批/租户开关限制。'
    };
  }
  if (status === 'pending_approval') {
    return {
      kind: 'pending_approval',
      status,
      requestId: str(payload?.requestId) || undefined,
      message: '已生成申请，等平台管理员审批（尚未启用）。'
    };
  }
  const serverMsg = str(payload?.message).trim() || str(payload?.msg).trim();
  return {
    kind: 'error',
    status,
    message: serverMsg ? `未生效：${serverMsg}` : '服务端没有返回可识别的安装状态，未生效，请重试。'
  };
}

/** 请求失败时的人话原因：优先后端 msg，其次异常 message，取不到给重试兜底 */
export function installErrorMessage(err: unknown): string {
  const e = err as { response?: { data?: { msg?: string } }; message?: string } | null;
  const msg = str(e?.response?.data?.msg).trim() || str(e?.message).trim();
  if (msg) {
    return `安装没成功：${msg.length > 120 ? `${msg.slice(0, 120)}…` : msg}（可以重试）`;
  }
  return '安装没成功，请稍后重试';
}
