/**
 * 会话草稿仓（对齐 ZCode composerDraftStore 的口径 + Q2/Q3 作用域分格）：
 * - key = smartdock-agent-drafts:v1:<tenantId>:<userId>:<scope>:<draftScope>，
 *   draftScope 在草稿态固定为 draft，拿到真实 threadId 后迁到该 id；
 * - 只存非空白，删空即删键；
 * - tenantId/userId/scope 进 key，换账号或切作用域读不到对方草稿。
 */
import { resolveScope, resolveStoreIdentity, type IdentityInput } from './assistantScope';
import { scopedDraftsKey, type ScopeKey } from '@/utils/scopeContext';

function keyOf(identityInput: IdentityInput, draftScope: string, scopeInput?: ScopeKey): string {
  return scopedDraftsKey(resolveStoreIdentity(identityInput), resolveScope(scopeInput), draftScope);
}

export function readDraft(identity: IdentityInput, draftScope: string, scope?: ScopeKey): string {
  try {
    return localStorage.getItem(keyOf(identity, draftScope, scope)) ?? '';
  } catch {
    return '';
  }
}

export function writeDraft(identity: IdentityInput, draftScope: string, text: string, scope?: ScopeKey): void {
  try {
    const key = keyOf(identity, draftScope, scope);
    if (text.trim()) {
      localStorage.setItem(key, text);
    } else {
      localStorage.removeItem(key);
    }
  } catch {
    /* 存储不可用（隐私模式/配额满）忽略，草稿退化为内存态 */
  }
}

export function removeDraft(identity: IdentityInput, draftScope: string, scope?: ScopeKey): void {
  try {
    localStorage.removeItem(keyOf(identity, draftScope, scope));
  } catch {
    /* 忽略 */
  }
}

/** 草稿态 → 真实会话：把 draft 的内容搬到 threadId；目标已有内容则以目标为准，旧键必删。 */
export function migrateDraft(identity: IdentityInput, from: string, to: string, scope?: ScopeKey): void {
  if (!from || !to || from === to) {
    return;
  }
  try {
    const fromKey = keyOf(identity, from, scope);
    const toKey = keyOf(identity, to, scope);
    const text = localStorage.getItem(fromKey);
    if (text && !localStorage.getItem(toKey)) {
      localStorage.setItem(toKey, text);
    }
    if (text !== null) {
      localStorage.removeItem(fromKey);
    }
  } catch {
    /* 忽略 */
  }
}
