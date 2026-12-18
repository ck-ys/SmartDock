/**
 * 助手域作用域适配层（Q2/Q3/Q7 集成分口）。
 *
 * 组件与 store 共用：
 * - 从 userStore（tenantId/userId）取当前身份，缺省回落到 scopeContext 运行时身份；
 * - 进入工作台/抽屉/设置页时 sync 身份并触发旧 key 迁移（只迁本人键到 personal，幂等）；
 * - 所有 key 解析统一走 scopeContext 的 tenantId:userId:scope 分子。
 */
import {
  getActiveIdentity,
  getActiveScope,
  migrateLegacyKeys,
  normalizeIdentity,
  readSelectedTenantMirror,
  resolveActiveTenantForRequest,
  switchScope,
  type DeployModeLike,
  type ScopeIdentity,
  type ScopeKey,
  type StorageLike
} from '@/utils/scopeContext';

export type IdentityInput = Partial<ScopeIdentity> | string | number | null | undefined;

export interface UserIdentitySource {
  tenantId?: string | number | null;
  userId?: string | number | null;
}

/** 平台管理员选中租户（dynamic-tenant 镜像）优先于登录默认租户 */
export function activeTenantIdForUser(source: UserIdentitySource | null | undefined, storage?: StorageLike | null): string {
  const userId = String(source?.userId ?? '').trim();
  return resolveActiveTenantForRequest({
    defaultTenantId: source?.tenantId,
    mirrorTenantId: readSelectedTenantMirror(userId, storage)
  });
}

/** 从 userStore（或等价对象）取规范化身份（租户取实际选中租户，避免跨租户缓存串用） */
export function identityFromUser(source: UserIdentitySource | null | undefined, storage?: StorageLike | null): ScopeIdentity {
  return normalizeIdentity({
    tenantId: activeTenantIdForUser(source, storage),
    userId: String(source?.userId ?? '')
  });
}

/**
 * 解析身份入参：
 * - 对象：按对象字段（userId 为空时用当前运行时的 userId 兜底）；
 * - 字符串/数字：userId 覆盖运行时 userId，tenantId 取运行时身份（兼容旧调用）；
 * - 空：当前运行时身份。
 */
export function resolveIdentity(input?: IdentityInput): ScopeIdentity {
  const active = getActiveIdentity();
  if (input && typeof input === 'object') {
    const id = normalizeIdentity(input);
    return {
      tenantId: id.tenantId || active.tenantId,
      userId: id.userId || active.userId
    };
  }
  if (input === null || input === undefined || input === '') {
    return active;
  }
  return {
    tenantId: active.tenantId,
    userId: String(input).trim() || active.userId
  };
}

/** store 用：未登录 / 匿名场景保持旧版 anon 语义，避免空 userId 与别的格子相撞 */
export function resolveStoreIdentity(input?: IdentityInput): ScopeIdentity {
  const id = resolveIdentity(input);
  return { tenantId: id.tenantId, userId: id.userId || 'anon' };
}

export function resolveScope(scope?: ScopeKey | null): ScopeKey {
  return scope ?? getActiveScope();
}

export interface EnsureAssistantScopeOptions {
  deploymentMode?: DeployModeLike;
  storage?: StorageLike | null;
}

/**
 * 冷启动 / 进入工作台 / 设置壳：把当前用户身份同步到 scopeContext（当前作用域不变）并执行旧 key 迁移。
 * - 身份与 active 相同且作用域相同：switchScope 不前进 epoch、不广播；
 * - 身份变化（登录信息晚到 / 切单位 / 切账号）：switchScope 会广播 scope change，宿主按新格子重载；
 * - 迁移幂等：目标新键已存在不覆盖，旧键保留一个版本，全局键不动。
 */
export function ensureAssistantScope(
  identityInput?: IdentityInput,
  options: EnsureAssistantScopeOptions = {}
): ScopeIdentity {
  const identity = resolveIdentity(identityInput);
  if (!identity.userId) {
    return identity;
  }
  try {
    switchScope(getActiveScope(), {
      mode: 'keep',
      identity,
      deploymentMode: options.deploymentMode,
      storage: options.storage
    });
  } catch {
    // 作用域状态不可用时不阻断界面
  }
  try {
    migrateLegacyKeys(identity, options.storage);
  } catch {
    // 本机存储不可用时不阻断界面
  }
  return identity;
}
