/**
 * 常用问句收藏（原型 favBar：⭐ 收藏的回答问法，输入框上方常驻 chips+✕ 删；上限 6 条显 4 条）。
 *
 * C2 收藏跨设备（2026-10-07）：服务端为真相（assistant_favorite，用户级），
 * 本机缓存与一次性迁移标识按 tenantId:userId:scope 分格（Q2/Q3 2026-12-16）：
 * - 只读写当前作用域格的 assistant:favs:<tenantId>:<userId>:<scope>；
 * - 旧全局键 assistant:favs / assistant:favs:migrated 不归第一个登录账号、原样保留；
 * - 切作用域时清旧格内存态并换读新格，旧在途响应按代号丢弃。
 */
import { ref } from 'vue';
import { addAssistantFavorite, listAssistantFavorites, removeAssistantFavorite } from '@/api/smartdock/assistant';
import { unwrap } from './util';
import { resolveScope, resolveStoreIdentity, type IdentityInput } from './assistantScope';
import { scopedFavsKey, type ScopeIdentity, type ScopeKey } from '@/utils/scopeContext';

const MAX = 6;

export function favsKeyOf(identity?: IdentityInput, scope?: ScopeKey): string {
  return scopedFavsKey(resolveStoreIdentity(identity), resolveScope(scope));
}

export function favsMigratedKeyOf(identity?: IdentityInput, scope?: ScopeKey): string {
  return scopedFavsKey(resolveStoreIdentity(identity), resolveScope(scope), 'migrated');
}

export function readFavsCache(identity?: IdentityInput, scope?: ScopeKey): string[] {
  try {
    const raw = localStorage.getItem(favsKeyOf(identity, scope));
    const arr = raw ? (JSON.parse(raw) as unknown) : [];
    return Array.isArray(arr) ? (arr as string[]).filter((x) => typeof x === 'string').slice(0, MAX) : [];
  } catch {
    return [];
  }
}

export function writeFavsCache(list: string[], identity?: IdentityInput, scope?: ScopeKey): void {
  try {
    localStorage.setItem(favsKeyOf(identity, scope), JSON.stringify(list.filter((x) => typeof x === 'string').slice(0, MAX)));
  } catch {
    /* 存储不可用忽略 */
  }
}

interface FavCell {
  cell: string;
  identity: ScopeIdentity;
  scope: ScopeKey;
}

function makeCell(identityInput?: IdentityInput, scopeInput?: ScopeKey): FavCell {
  const identity = resolveStoreIdentity(identityInput);
  const scope = resolveScope(scopeInput);
  return { cell: `${identity.tenantId}:${identity.userId}:${scope}`, identity, scope };
}

let currentCell: FavCell = makeCell();
let cellSeq = 0;
const favs = ref<string[]>(readFavsCache(currentCell.identity, currentCell.scope));

/** 服务端清单回写（API 返回即真相，统一截 MAX 前缀防超限脏数据） */
function applyRemote(list: string[] | null | undefined, ctx: FavCell = currentCell) {
  if (ctx.cell !== currentCell.cell) {
    return;
  }
  if (Array.isArray(list)) {
    const next = list.filter((x) => typeof x === 'string').slice(0, MAX);
    favs.value = next;
    writeFavsCache(next, ctx.identity, ctx.scope);
  }
}

let bootPromise: Promise<void> | null = null;

/** 首启：拉服务端清单 + 当前格存量合并上传（一次性，成功后标记迁移完成） */
async function bootstrap() {
  const gen = cellSeq;
  const ctx = currentCell;
  const localCache = readFavsCache(ctx.identity, ctx.scope);
  try {
    const remote = unwrap<string[]>(await listAssistantFavorites());
    if (gen !== cellSeq || ctx.cell !== currentCell.cell) {
      return; // 切作用域/切账号：旧响应整包丢弃
    }
    applyRemote(remote, ctx);
    const migrated = localStorage.getItem(favsMigratedKeyOf(ctx.identity, ctx.scope)) === '1';
    if (!migrated) {
      // 只合并当前格的本机存量；旧全局 assistant:favs 不归第一个登录账号
      for (const q of localCache) {
        if (gen !== cellSeq || ctx.cell !== currentCell.cell) {
          return;
        }
        const r = await addAssistantFavorite(q);
        if (gen !== cellSeq || ctx.cell !== currentCell.cell) {
          return;
        }
        applyRemote(unwrap<string[]>(r), ctx);
      }
      if (gen === cellSeq && ctx.cell === currentCell.cell) {
        try {
          localStorage.setItem(favsMigratedKeyOf(ctx.identity, ctx.scope), '1');
        } catch {
          /* 存储不可用忽略 */
        }
      }
    }
  } catch {
    /* 未登录/断网：保留当前格本机缓存（已加载）；服务端恢复后下次进入再拉 */
    if (gen === cellSeq) {
      bootPromise = null;
    }
  }
}

/** 惰性首拉（首个消费组件挂载时触发一次） */
function ensureBoot() {
  if (!bootPromise) {
    bootPromise = bootstrap();
  }
}

/** 切换作用域/身份：清旧格内存态，换读新格本机缓存；旧在途响应由 cellSeq 丢弃 */
export function initFavsScope(identityInput?: IdentityInput, scopeInput?: ScopeKey): void {
  const next = makeCell(identityInput, scopeInput);
  if (next.cell === currentCell.cell) {
    return;
  }
  currentCell = next;
  cellSeq += 1;
  bootPromise = null;
  favs.value = readFavsCache(next.identity, next.scope);
}

/** 作用域切换后重新拉新格服务端清单（清空旧内存态由 initFavsScope 负责） */
export function reloadFavs(): void {
  bootPromise = null;
  favs.value = readFavsCache(currentCell.identity, currentCell.scope);
  ensureBoot();
}

export function resetFavsForTests(): void {
  currentCell = makeCell();
  cellSeq += 1;
  bootPromise = null;
  favs.value = readFavsCache(currentCell.identity, currentCell.scope);
}

export function useFavs(identityInput?: IdentityInput, scopeInput?: ScopeKey) {
  if (identityInput !== undefined || scopeInput !== undefined) {
    initFavsScope(identityInput, scopeInput);
  }
  ensureBoot();
  return {
    favs,
    has: (q: string) => favs.value.includes(q),
    add: (q: string) => {
      const t = q.trim();
      if (!t || favs.value.includes(t) || favs.value.length >= MAX) {
        return false;
      }
      const gen = cellSeq;
      const ctx = currentCell;
      const before = [...favs.value];
      favs.value = [t, ...favs.value];
      writeFavsCache(favs.value, ctx.identity, ctx.scope);
      addAssistantFavorite(t)
        .then((r) => {
          if (gen !== cellSeq) {
            return;
          }
          applyRemote(unwrap<string[]>(r), ctx);
        })
        .catch(() => {
          if (gen !== cellSeq) {
            return;
          }
          favs.value = before;
          writeFavsCache(before, ctx.identity, ctx.scope);
        });
      return true;
    },
    remove: (q: string) => {
      const gen = cellSeq;
      const ctx = currentCell;
      const before = [...favs.value];
      favs.value = favs.value.filter((x) => x !== q);
      writeFavsCache(favs.value, ctx.identity, ctx.scope);
      removeAssistantFavorite(q)
        .then((r) => {
          if (gen !== cellSeq) {
            return;
          }
          applyRemote(unwrap<string[]>(r), ctx);
        })
        .catch(() => {
          if (gen !== cellSeq) {
            return;
          }
          favs.value = before;
          writeFavsCache(before, ctx.identity, ctx.scope);
        });
    }
  };
}
