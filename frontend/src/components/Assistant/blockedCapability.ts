/**
 * 被挡说明卡纯函数（沙箱拍板 Q2 案 2 / 契约 §1-C）：
 * - 解析模型工具 `report_blocked_capability` 的返回 JSON（A/B 渲染说明卡，C 回退普通步骤，缺字段/坏 JSON 回退）；
 * - 从工具参数 `need` 取用户想做的事（缺失给空串）；
 * - 按钮提交状态机（防重复点击；成功「已登记」、失败「重试」）。
 */
import { parseToolJson } from './toolJson';

export const BLOCKED_CAPABILITY_TOOL = 'report_blocked_capability';

export interface BlockedCapabilityBlocked {
  state: 'A' | 'B';
  title: string;
  reason: string;
  outlets: string[];
  buttonLabel: string;
}

export type BlockedCapabilityParseResult = { kind: 'blocked'; card: BlockedCapabilityBlocked } | { kind: 'available' } | null;

function nonEmptyString(v: unknown): string | null {
  return typeof v === 'string' && v.trim() ? v : null;
}

/**
 * 解析工具返回（兼容后端双层编码 JSON，复用 parseToolJson）。
 * A/B 且 card 所需字段齐全 → blocked；C（recorded=false）→ available（调用方不渲染卡）；
 * 其它（缺字段 / 类型不对 / 坏 JSON）→ null，调用方回退普通工具步骤显示。
 * `message` 是给模型转述的指令，不进卡片，故不作为渲染必需字段。
 */
export function parseBlockedCapabilityResult(raw: string): BlockedCapabilityParseResult {
  if (typeof raw !== 'string' || !raw.trim()) {
    return null;
  }
  const parsed = parseToolJson(raw);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return null;
  }
  const obj = parsed as unknown as Record<string, unknown>;
  if (obj.ok !== true || obj.tool !== BLOCKED_CAPABILITY_TOOL) {
    return null;
  }
  const state = obj.state;
  if (state === 'C') {
    if (obj.recorded !== false) {
      return null;
    }
    return { kind: 'available' };
  }
  if (state !== 'A' && state !== 'B') {
    return null;
  }
  if (obj.recorded !== true) {
    return null;
  }
  const title = nonEmptyString(obj.title);
  const reason = nonEmptyString(obj.reason);
  const buttonLabel = nonEmptyString(obj.buttonLabel);
  if (!title || !reason || !buttonLabel) {
    return null;
  }
  if (!Array.isArray(obj.outlets) || obj.outlets.length === 0) {
    return null;
  }
  const outlets: string[] = [];
  for (const item of obj.outlets) {
    const s = nonEmptyString(item);
    if (!s) {
      return null;
    }
    outlets.push(s);
  }
  return {
    kind: 'blocked',
    card: { state, title, reason, outlets, buttonLabel }
  };
}

export interface BlockedStepLike {
  name?: string;
  resultFull?: string;
}

/** 步骤 → 可渲染的说明卡数据；不是该工具 / C 状态 / 字段不全都返回 null（回退普通工具行）。 */
export function blockedCardOfStep(step: BlockedStepLike | null | undefined): BlockedCapabilityBlocked | null {
  if (!step || step.name !== BLOCKED_CAPABILITY_TOOL) {
    return null;
  }
  const parsed = parseBlockedCapabilityResult(step.resultFull ?? '');
  return parsed && parsed.kind === 'blocked' ? parsed.card : null;
}

/** 工具参数里的 need（契约：`{"need":"..."}`）；缺失 / 坏 JSON / 非字符串给空串。 */
export function blockedNeedOfStep(step: { argsText?: string } | null | undefined): string {
  const raw = (step?.argsText ?? '').trim();
  if (!raw.startsWith('{')) {
    return '';
  }
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return '';
    }
    const need = (parsed as Record<string, unknown>).need;
    return typeof need === 'string' ? need : '';
  } catch {
    return '';
  }
}

export type NeedSubmitState = 'idle' | 'sending' | 'done' | 'error';
export type NeedSubmitEvent = 'click' | 'ok' | 'fail';

/** 只有在 idle / error 时允许点按钮（在飞防重复，成功后不可再点）。 */
export function canSubmitNeed(state: NeedSubmitState): boolean {
  return state === 'idle' || state === 'error';
}

export function nextNeedState(state: NeedSubmitState, event: NeedSubmitEvent): NeedSubmitState {
  if (event === 'click') {
    return canSubmitNeed(state) ? 'sending' : state;
  }
  if (event === 'ok') {
    return state === 'sending' ? 'done' : state;
  }
  if (event === 'fail') {
    return state === 'sending' ? 'error' : state;
  }
  return state;
}

/** 按钮内联状态文字：默认用后端 buttonLabel；成功「已登记」；失败「重试」。 */
export function needButtonText(state: NeedSubmitState, buttonLabel: string): string {
  if (state === 'done') {
    return '已登记';
  }
  if (state === 'error') {
    return '重试';
  }
  return buttonLabel;
}
