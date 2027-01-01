/**
 * 联网搜索会话级开关存取（题10 案1，2026-10-31：默认可用=模型自主判断，可停用）。
 *
 * 单一真源=localStorage `assistant:webOn:<tenantId>:<userId>:<scope>:<threadId>`（Q2/Q3 分格）：
 * 无键=自动（模型按问题自己判断搜不搜），'0'=用户在本会话显式停用。
 * 2026-12-19 改规：输入框与设置不再提供联网开关（内置 web_search 默认自动可用），
 * 本模块运行时已不接线，仅保留旧本地存储读写兼容与纯函数单测。
 *
 * 抽纯函数模块=node 环境 vitest 可测（无 DOM，storage 由调用方注入）。
 */
import { resolveScope, resolveStoreIdentity, type IdentityInput } from './assistantScope';
import { scopedAssistantKey, type ScopeKey } from '@/utils/scopeContext';

/** storage 抽象：window.localStorage 或测试桩 */
export interface KVLike {
  getItem(k: string): string | null;
  setItem(k: string, v: string): void;
  removeItem(k: string): void;
}

/** 会话分键（webOn 仍带 threadId；Q5-1 起 modelPin 改为 tenant:userId:scope 无 threadId，两者不再同款） */
export function webOnKey(identity: IdentityInput, threadId: string, scope?: ScopeKey): string {
  return scopedAssistantKey('webOn', resolveStoreIdentity(identity), resolveScope(scope), threadId);
}

/**
 * 读开关：只有显式 '0' 才算停用，无键/其它值=自动（默认可用）。
 * storage 异常=保守关——读不到用户是否停用过，宁可不把内容发出去。
 */
export function readWebOn(identity: IdentityInput, threadId: string, storage: KVLike, scope?: ScopeKey): boolean {
  if (!threadId) {
    return true;
  }
  try {
    return storage.getItem(webOnKey(identity, threadId, scope)) !== '0';
  } catch {
    return false;
  }
}

/** 写开关：开=删键（无键即默认自动，不留 '1' 残值）；关=写 '0' 显式停用 */
export function writeWebOn(
  identity: IdentityInput,
  threadId: string,
  on: boolean,
  storage: KVLike,
  scope?: ScopeKey
): void {
  if (!threadId) {
    return;
  }
  try {
    const key = webOnKey(identity, threadId, scope);
    if (on) {
      storage.removeItem(key);
    } else {
      storage.setItem(key, '0');
    }
  } catch {
    /* 存储不可用忽略（内存 ref 仍是即时状态源，仅持久化失败） */
  }
}
