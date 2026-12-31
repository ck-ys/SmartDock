/**
 * Q6-1 审慎提示（2026-12-31 拍板 Q6-1）：纯函数 + 元数据补取。
 *
 * - 灰字文案：`⚠ {专家名} · 仅作辅助参考，不替代专业机构或持证人员的判断`（仅 cautious=true 输出）
 * - 已读键：`assistant:cautiousNoticeSeen:v1:<tenant>:<userId>:<scope>:<expertId>`（按账号+作用域+专家隔离）
 * - 免责声明 / 禁止项：优先列表带来的元数据；缺失且带专家 id 时调 getExpert 补取；
 *   失败 / 空值返回空边界（不抛错，不渲染空块）——文案本身不改写
 */
import { getExpert } from '@/api/smartdock/assistant/expert';
import { scopeKey, type ScopeIdentity, type ScopeKey, type StorageLike } from '@/utils/scopeContext';

export interface CautiousExpertLike {
  id?: number | string | null;
  name?: string | null;
  cautious?: boolean | null;
  disclaimer?: string | null;
  prohibited?: string[] | null;
}

export interface CautiousBoundary {
  disclaimer: string;
  prohibited: string[];
}

export const CAUTIOUS_HINT_SUFFIX = '仅作辅助参考，不替代专业机构或持证人员的判断';

export function cleanCautiousText(v: unknown): string {
  return typeof v === 'string' ? v.trim() : '';
}

export function cleanProhibitedList(v: unknown): string[] {
  if (typeof v === 'string') {
    const s = v.trim();
    return s ? [s] : [];
  }
  if (!Array.isArray(v)) return [];
  const out: string[] = [];
  for (const item of v) {
    if (typeof item === 'string' && item.trim()) out.push(item.trim());
  }
  return out;
}

export function isCautiousExpert(expert?: CautiousExpertLike | null): boolean {
  return expert?.cautious === true;
}

export function expertHasOwnBoundary(expert?: CautiousExpertLike | null): boolean {
  if (!expert) return false;
  return cleanCautiousText(expert.disclaimer) !== '' || cleanProhibitedList(expert.prohibited).length > 0;
}

export function hasCautiousExpertId(expert?: CautiousExpertLike | null): boolean {
  const id = expert?.id;
  return id !== null && id !== undefined && String(id).trim() !== '';
}

/** 输入框下方灰字行（板面原文）；非审慎专家返回空串（不渲染） */
export function cautiousHintText(expert?: CautiousExpertLike | null): string {
  if (!expert || expert.cautious !== true) return '';
  const name = cleanCautiousText(expert.name) || '该专家';
  return `⚠ ${name} · ${CAUTIOUS_HINT_SUFFIX}`;
}

/** 本机已读键：assistant:cautiousNoticeSeen:v1:<tenant>:<userId>:<scope>:<expertId>；空专家 id 返回空串 */
export function cautiousNoticeSeenKey(
  identity: Partial<ScopeIdentity> | null | undefined,
  scope: ScopeKey,
  expertId: number | string | null | undefined
): string {
  const id = String(expertId ?? '').trim();
  if (!id) return '';
  return `assistant:cautiousNoticeSeen:v1:${scopeKey(identity, scope)}:${id}`;
}

function resolveStorage(storage?: StorageLike | null): StorageLike | null {
  if (storage) return storage;
  try {
    if (typeof localStorage !== 'undefined') return localStorage as StorageLike;
  } catch {
    // 隐私模式 / SSR 无 localStorage：按无缓存处理
  }
  return null;
}

export function hasSeenCautiousNotice(
  identity: Partial<ScopeIdentity> | null | undefined,
  scope: ScopeKey,
  expertId: number | string | null | undefined,
  storage?: StorageLike | null
): boolean {
  const key = cautiousNoticeSeenKey(identity, scope, expertId);
  if (!key) return false;
  const store = resolveStorage(storage);
  if (!store) return false;
  try {
    return store.getItem(key) === '1';
  } catch {
    return false;
  }
}

export function markCautiousNoticeSeen(
  identity: Partial<ScopeIdentity> | null | undefined,
  scope: ScopeKey,
  expertId: number | string | null | undefined,
  storage?: StorageLike | null
): void {
  const key = cautiousNoticeSeenKey(identity, scope, expertId);
  if (!key) return;
  const store = resolveStorage(storage);
  if (!store) return;
  try {
    store.setItem(key, '1');
  } catch {
    // 配额满 / 隐私模式：忽略写入，不阻断主流程
  }
}

/**
 * 取免责声明 / 禁止项：优先列表带来的元数据；缺失且带专家 id 时调 getExpert 补取；
 * 补取失败 / 空值返回空边界（不抛错、不渲染空块）。
 */
export async function loadCautiousBoundary(expert?: CautiousExpertLike | null): Promise<CautiousBoundary> {
  if (!expert || expert.cautious !== true) return { disclaimer: '', prohibited: [] };
  const own: CautiousBoundary = {
    disclaimer: cleanCautiousText(expert.disclaimer),
    prohibited: cleanProhibitedList(expert.prohibited)
  };
  if (own.disclaimer || own.prohibited.length) return own;
  if (!hasCautiousExpertId(expert)) return { disclaimer: '', prohibited: [] };
  try {
    const d = await getExpert(expert.id as number | string);
    return {
      disclaimer: cleanCautiousText(d?.disclaimer),
      prohibited: cleanProhibitedList(d?.prohibited)
    };
  } catch {
    return { disclaimer: '', prohibited: [] };
  }
}
