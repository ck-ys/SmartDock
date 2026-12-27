import { ref } from 'vue';
import { resolveScope, resolveStoreIdentity, type IdentityInput } from './assistantScope';
import { scopedPinsKey, type ScopeKey } from '@/utils/scopeContext';

/**
 * 会话置顶（localStorage 一期，跨设备同步登记二站）。
 *
 * 2026-11-04 批C 三席交叉实证：会话页与抽屉各自 `ref` 初始化、各自把整数组写回，
 * 同一标签页不触发 storage 事件 → A 处置顶、B 处再置顶会把 A 覆盖掉（静默丢用户数据）。
 * 收成一个模块级单例：两宿主读同一个 ref，写盘也只剩一处。
 *
 * E-10（2026-11-06）：键按用户分开——全局键会把甲的置顶带给乙（列表里挂着别人会话 id）。
 * Q2/Q3（2026-12-16）：键再按 tenantId:userId:scope 分格——切作用域各存各的，切回还在。
 * 宿主 setup 里调 initConvPins(identity, scope) 切键；scope 切换时宿主按新作用域重调。
 */
let PIN_KEY = '';
let PIN_CELL = '';
const LEGACY_KEY = 'dcs:assistant:pins'; // 批9 前的旧全局键,只删不迁(升级清理)

export function loadPins(): string[] {
  if (!PIN_KEY) {
    return [];
  }
  try {
    const raw = JSON.parse(localStorage.getItem(PIN_KEY) ?? '[]');
    // 只认字符串数组：旧版本/手工改过的对象形态会让 includes 直接抛，一脏值炸整列
    return Array.isArray(raw) ? raw.filter((x): x is string => typeof x === 'string') : [];
  } catch {
    return [];
  }
}

export const convPins = ref<string[]>(loadPins());

/**
 * 按当前身份 + 作用域切键并重读。
 * 未初始化身份前不读写旧全局 assistant:pins（避免把无归属键当成本人数据）。
 * 旧全局键**只删不迁**：它没有归属信息，升级后先登录的人不一定是当初置顶的人——
 * 迁给先登录者等于把甲的会话 id 挂到乙名下，与本批「换账号不串」正好相反。
 * 代价是升级后旧置顶失联一次（低频动作，重按一下即可）。
 */
export function initConvPins(identityInput?: IdentityInput, scopeInput?: ScopeKey) {
  const identity = resolveStoreIdentity(identityInput);
  const scope = resolveScope(scopeInput);
  const cell = `${identity.tenantId}:${identity.userId}:${scope}`;
  const next = scopedPinsKey(identity, scope);
  if (next === PIN_KEY && cell === PIN_CELL) {
    // 同格重调：仍清理旧全局键（幂等），内存态不闪
    try {
      if (localStorage.getItem(LEGACY_KEY) != null) {
        localStorage.removeItem(LEGACY_KEY);
      }
    } catch {
      // 存储不可用：内存态照常
    }
    return;
  }
  PIN_KEY = next;
  PIN_CELL = cell;
  try {
    if (localStorage.getItem(LEGACY_KEY) != null) {
      localStorage.removeItem(LEGACY_KEY);
    }
  } catch {
    // 存储不可用：内存态照常
  }
  convPins.value = loadPins();
}

export function toggleConvPin(id: string) {
  if (!PIN_KEY) {
    return;
  }
  const key = String(id);
  convPins.value = convPins.value.includes(key) ? convPins.value.filter((x) => x !== key) : [key, ...convPins.value];
  try {
    localStorage.setItem(PIN_KEY, JSON.stringify(convPins.value));
  } catch {
    // 隐私模式/配额满：内存态仍生效，不阻断置顶动作
  }
}

/**
 * Q10-16：服务端列表回包（isPinned）为准同步本地置顶表（去重保序写盘）。
 * 未初始化身份键前不读写——不是本人格就不碰存储。
 * GLM54 P2-5：带 pin 回调时做一次性存量迁移——本地有、服务端没有的旧置顶补 POST /pin，
 * 迁完在该格写标记，之后完全以服务端为准（不重复补写）。
 */
export function syncConvPins(ids: ReadonlyArray<string | number>, pin?: (id: string) => Promise<unknown>) {
  if (!PIN_KEY) {
    return;
  }
  const server: string[] = [];
  for (const raw of ids ?? []) {
    const key = String(raw ?? '').trim();
    if (key && !server.includes(key)) {
      server.push(key);
    }
  }
  let localOnly: string[] = [];
  if (pin) {
    const migratedKey = `${PIN_KEY}:migrated`;
    let migrated = false;
    try {
      migrated = localStorage.getItem(migratedKey) === '1';
    } catch {
      migrated = true; // 存储不可用：不迁移，直接按服务端为准
    }
    if (!migrated) {
      localOnly = convPins.value.filter((x) => !server.includes(x));
      try {
        localStorage.setItem(migratedKey, '1');
      } catch {
        // 写不了标记：本次仍补写，下次重试
      }
      for (const id of localOnly) {
        void pin(id).catch(() => undefined);
      }
    }
  }
  const next = [...server];
  for (const id of localOnly) {
    if (!next.includes(id)) {
      next.push(id);
    }
  }
  convPins.value = next;
  try {
    localStorage.setItem(PIN_KEY, JSON.stringify(next));
  } catch {
    // 隐私模式/配额满：内存态仍生效
  }
}

// 另一标签页改了置顶 → 本页同步（同页双宿主由上面的单例 ref 保证）
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (e) => {
    if (PIN_KEY && e.key === PIN_KEY) {
      convPins.value = loadPins();
    }
  });
}
