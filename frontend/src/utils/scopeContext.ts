/**
 * 设置作用域上下文（Q2/Q3/Q7 拍板：个人 / 团队·公司 / 租户）。
 *
 * 不依赖 Vue / Pinia / Router / axios，便于 request.ts、设置页和纯函数单测共用：
 * - 统一 current scope 与请求头：X-Active-Scope / X-Active-Tenant
 * - 按 tenantId:userId:scope 分 key 持久化偏好 / 草稿 / 收藏 / 置顶 / 上次现场
 * - 切换默认 keep：取消旧作用域在途请求、epoch 前进、迟到响应由调用方按 epoch 丢弃
 * - 清空是手动入口：只清当前用户当前作用域的本机缓存，不触碰服务端与别的格子
 * - 旧 key 只迁本人名下键到 personal；全局键（如 assistant:favs）不归第一个登录账号
 */

export type ScopeKey = 'personal' | 'company' | 'tenant';

export const SCOPE_KEYS: readonly ScopeKey[] = ['personal', 'company', 'tenant'];

export const SCOPE_LABELS: Record<ScopeKey, string> = {
  personal: '个人',
  company: '团队·公司',
  tenant: '租户'
};

export const SCOPE_SHORT_LABELS: Record<ScopeKey, string> = {
  personal: '个人',
  company: '团队',
  tenant: '租户'
};

export type DeployModeLike = 'solo' | 'shared' | 'org' | string | null | undefined;

export interface ScopeIdentity {
  tenantId: string;
  userId: string;
}

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
  key?(index: number): string | null;
  readonly length?: number;
}

export type ScopedKind = 'prefs' | 'drafts' | 'favs' | 'pins' | 'scene';

export type SwitchMode = 'keep' | 'clear';

export interface SwitchScopeOptions {
  mode?: SwitchMode;
  deploymentMode?: DeployModeLike;
  identity?: Partial<ScopeIdentity>;
  storage?: StorageLike | null;
}

export interface SwitchScopeResult {
  accepted: boolean;
  from: ScopeKey;
  to: ScopeKey;
  cancelled: number;
  epoch: number;
  cleared?: string[];
}

export interface ClearScopeResult {
  key: string;
  scope: ScopeKey;
  removed: string[];
}

export interface LegacyMigrationResult {
  migrated: Array<{ from: string; to: string }>;
  skipped: Array<{ from: string; reason: 'target-exists' }>;
}

function trimPart(value: unknown): string {
  return String(value ?? '').trim();
}

export function normalizeIdentity(identity?: Partial<ScopeIdentity> | null): ScopeIdentity {
  return {
    tenantId: trimPart(identity?.tenantId),
    userId: trimPart(identity?.userId)
  };
}

/** 作用域存储的分子统一为 tenantId:userId:scope */
export function scopeKey(identity: Partial<ScopeIdentity> | null | undefined, scope: ScopeKey): string {
  const id = normalizeIdentity(identity);
  return `${id.tenantId}:${id.userId}:${scope}`;
}

export function availableScopes(mode: DeployModeLike): ScopeKey[] {
  if (mode === 'solo') return ['personal', 'tenant'];
  return [...SCOPE_KEYS];
}

/**
 * 冷启动默认个人；企业后台设置入口带 ?scope=tenant 落租户；
 * Solo 没有公司共享层，?scope=company 回退个人。
 */
export function resolveDefaultScope(input: { queryScope?: unknown; deploymentMode?: DeployModeLike }): ScopeKey {
  const q = typeof input.queryScope === 'string' ? input.queryScope.trim() : '';
  if (q === 'tenant') return 'tenant';
  if (q === 'company') return input.deploymentMode === 'solo' ? 'personal' : 'company';
  return 'personal';
}

export function scopedPrefsKey(identity: Partial<ScopeIdentity>, scope: ScopeKey): string {
  return `smartdock-agent-prefs:v1:${scopeKey(identity, scope)}`;
}

export function scopedDraftsKey(identity: Partial<ScopeIdentity>, scope: ScopeKey, draftScope = 'draft'): string {
  const base = `smartdock-agent-drafts:v1:${scopeKey(identity, scope)}`;
  return draftScope ? `${base}:${draftScope}` : base;
}

export function scopedFavsKey(identity: Partial<ScopeIdentity>, scope: ScopeKey, suffix = ''): string {
  const base = `assistant:favs:${scopeKey(identity, scope)}`;
  return suffix ? `${base}:${suffix}` : base;
}

export function scopedPinsKey(identity: Partial<ScopeIdentity>, scope: ScopeKey, suffix = ''): string {
  const base = `assistant:pins:${scopeKey(identity, scope)}`;
  return suffix ? `${base}:${suffix}` : base;
}

export function scopedSceneKey(identity: Partial<ScopeIdentity>, scope: ScopeKey): string {
  return `smartdock-agent-scene:v1:${scopeKey(identity, scope)}`;
}

/**
 * 助手侧其他本机键统一形状：assistant:<name>:<tenantId>:<userId>:<scope>[:<suffix>][:...]。
 * 与 migrateLegacyKeys 的目标形状一致：
 * assistant:lastUse:7 -> assistant:lastUse:t1:7:personal；
 * assistant:skill:7:thread-1 -> assistant:skill:t1:7:personal:thread-1。
 */
export function scopedAssistantKey(
  name: string,
  identity: Partial<ScopeIdentity>,
  scope: ScopeKey,
  suffix = ''
): string {
  const base = `assistant:${name}:${scopeKey(identity, scope)}`;
  return suffix ? `${base}:${suffix}` : base;
}

export function scopedKindKey(
  kind: ScopedKind,
  identity: Partial<ScopeIdentity>,
  scope: ScopeKey,
  suffix = ''
): string {
  if (kind === 'prefs') return suffix ? `${scopedPrefsKey(identity, scope)}:${suffix}` : scopedPrefsKey(identity, scope);
  if (kind === 'drafts') return scopedDraftsKey(identity, scope, suffix);
  if (kind === 'favs') return scopedFavsKey(identity, scope, suffix);
  if (kind === 'pins') return scopedPinsKey(identity, scope, suffix);
  return suffix ? `${scopedSceneKey(identity, scope)}:${suffix}` : scopedSceneKey(identity, scope);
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

export function readScopedJson<T>(
  kind: ScopedKind,
  identity: Partial<ScopeIdentity>,
  scope: ScopeKey,
  storage: StorageLike | null | undefined,
  fallback: T,
  suffix = ''
): T {
  const store = resolveStorage(storage);
  if (!store) return fallback;
  try {
    const raw = store.getItem(scopedKindKey(kind, identity, scope, suffix));
    if (raw == null) return fallback;
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

export function writeScopedJson(
  kind: ScopedKind,
  identity: Partial<ScopeIdentity>,
  scope: ScopeKey,
  value: unknown,
  storage?: StorageLike | null,
  suffix = ''
): void {
  const store = resolveStorage(storage);
  if (!store) return;
  try {
    store.setItem(scopedKindKey(kind, identity, scope, suffix), JSON.stringify(value));
  } catch {
    // 配额满 / 隐私模式：忽略缓存写入，不阻断主流程
  }
}

export interface LastScene {
  section?: string;
  threadId?: string;
  draft?: string;
  position?: number;
  [key: string]: unknown;
}

export function saveLastScene(
  identity: Partial<ScopeIdentity>,
  scope: ScopeKey,
  scene: LastScene,
  storage?: StorageLike | null
): void {
  writeScopedJson('scene', identity, scope, scene, storage);
}

export function loadLastScene<T extends LastScene = LastScene>(
  identity: Partial<ScopeIdentity>,
  scope: ScopeKey,
  storage?: StorageLike | null
): T | null {
  const value = readScopedJson<T | null>('scene', identity, scope, storage, null);
  return value && typeof value === 'object' ? value : null;
}

function enumerateKeys(store: StorageLike): string[] {
  const keys: string[] = [];
  if (typeof store.key === 'function' && typeof store.length === 'number') {
    for (let i = 0; i < store.length; i += 1) {
      const k = store.key(i);
      if (typeof k === 'string') keys.push(k);
    }
  }
  return keys;
}

function keyBelongsToScope(key: string, sk: string): boolean {
  return key === sk || key.startsWith(`${sk}:`) || key.endsWith(`:${sk}`) || key.includes(`:${sk}:`);
}

/**
 * 手动清空当前作用域本机缓存：删带当前 tenantId:userId:scope 的新键 +
 * 当前作用域（personal 格）下属于本人的旧 userId 键；不删他人键、全局旧键与服务端状态。
 */
export function clearScope(
  identityInput: Partial<ScopeIdentity>,
  scope: ScopeKey,
  options: { storage?: StorageLike | null } = {}
): ClearScopeResult {
  const identity = normalizeIdentity(identityInput);
  const sk = scopeKey(identity, scope);
  const store = resolveStorage(options.storage);
  const removed: string[] = [];
  if (!store) return { key: sk, scope, removed };
  const keys = enumerateKeys(store);
  for (const k of keys) {
    const scopedHit = keyBelongsToScope(k, sk);
    const legacyHit = scope === 'personal' && !!identity.userId && planLegacyMigration(k, identity) !== null;
    if (!scopedHit && !legacyHit) continue;
    try {
      store.removeItem(k);
      removed.push(k);
    } catch {
      // 单个键删除失败不影响其余键
    }
  }
  return { key: sk, scope, removed };
}

// ---------------------------------------------------------------------------
// 旧 key 迁移：只迁当前用户名下的旧键到 personal；全局键/他人键/未知键全部保留
// ---------------------------------------------------------------------------

function planLegacyMigration(
  key: string,
  identity: ScopeIdentity
): { to: string } | null {
  const uid = identity.userId;
  if (!uid) return null;

  // 1) 偏好 / 上次现场：smartdock-agent-prefs:v1:<uid> / smartdock-agent-scene:v1:<uid>
  if (key === `smartdock-agent-prefs:v1:${uid}`) {
    return { to: scopedPrefsKey(identity, 'personal') };
  }
  if (key === `smartdock-agent-scene:v1:${uid}`) {
    return { to: scopedSceneKey(identity, 'personal') };
  }

  // 2) 草稿：smartdock-agent-drafts:v1:<uid>:<draftScope>
  const draftPrefix = `smartdock-agent-drafts:v1:${uid}:`;
  if (key.startsWith(draftPrefix)) {
    const rest = key.slice(draftPrefix.length);
    if (rest) return { to: scopedDraftsKey(identity, 'personal', rest) };
    return null;
  }

  // 3) 助手侧以 userId 为第二段的旧键：
  //    assistant:<name>:<uid> 或 assistant:<name>:<uid>:<rest>
  //    包括 pins / lastUse / lastAsk / modelPin / skill / webOn / thread / gateOk 等。
  //    注意：assistant:favs、assistant:favs:migrated、assistant:pins 等全局键没有 userId 段，不会命中。
  //    modelPin 旧键带 threadId，迁移后会落到带后缀的键；Composer.readPin 用 adoptLegacyModelPin 收回并删除。
  if (key.startsWith('assistant:')) {
    const parts = key.split(':');
    if (parts.length >= 3 && parts[1] && parts[2] === uid) {
      const name = parts[1];
      const rest = parts.slice(3).join(':');
      const base = `assistant:${name}:${scopeKey(identity, 'personal')}`;
      return { to: rest ? `${base}:${rest}` : base };
    }
  }

  return null;
}

/**
 * 迁移旧版只带 userId 的键到 tenantId:userId:personal。
 * - 目标新键已存在时不覆盖（保留新数据）
 * - 旧键本版保留、不删除（下一版清理）
 * - 全局键 / 他人键 / 未知归属键一律不动
 */
export function migrateLegacyKeys(
  identityInput: Partial<ScopeIdentity>,
  storage?: StorageLike | null
): LegacyMigrationResult {
  const identity = normalizeIdentity(identityInput);
  const result: LegacyMigrationResult = { migrated: [], skipped: [] };
  const store = resolveStorage(storage);
  if (!store || !identity.userId) return result;

  for (const key of enumerateKeys(store)) {
    const plan = planLegacyMigration(key, identity);
    if (!plan || plan.to === key) continue;
    try {
      const existing = store.getItem(plan.to);
      if (existing != null) {
        result.skipped.push({ from: key, reason: 'target-exists' });
        continue;
      }
      const value = store.getItem(key);
      if (value == null) continue;
      store.setItem(plan.to, value);
      result.migrated.push({ from: key, to: plan.to });
    } catch {
      // 单键失败不阻断其他迁移
    }
  }
  return result;
}

// ---------------------------------------------------------------------------
// 运行时状态：当前作用域、epoch、在途请求取消登记
// ---------------------------------------------------------------------------

type InflightHandle = {
  cancel?: () => void;
  abort?: () => void;
};

type InflightRecord = {
  cancel: () => void;
  unregister: () => void;
};

const inflightRecords = new Map<ScopeKey, Set<InflightRecord>>();

let activeScopeState: ScopeKey = 'personal';
let activeIdentityState: ScopeIdentity = { tenantId: '', userId: '' };
let scopeEpoch = 1;

export function getActiveScope(): ScopeKey {
  return activeScopeState;
}

export function getActiveIdentity(): ScopeIdentity {
  return { ...activeIdentityState };
}

export function registerInflight(scope: ScopeKey, handle: InflightHandle): () => void {
  let active = true;
  let record: InflightRecord;
  const unregister = () => {
    active = false;
    inflightRecords.get(scope)?.delete(record);
  };
  const cancel = () => {
    if (!active) return;
    active = false;
    try {
      if (typeof handle.cancel === 'function') handle.cancel();
      else if (typeof handle.abort === 'function') handle.abort();
    } catch {
      // 取消失败不阻断切换
    }
  };
  record = { cancel, unregister };
  const records = inflightRecords.get(scope) ?? new Set<InflightRecord>();
  records.add(record);
  inflightRecords.set(scope, records);
  return () => unregister();
}

export function trackInflightScope(_scope: ScopeKey, unregister: () => void): () => void {
  // registerInflight 已按 scope 登记；保留该入口给调用方显式标注所属作用域
  return unregister;
}

export function cancelInflight(scope: ScopeKey): number {
  const records = inflightRecords.get(scope);
  if (!records || records.size === 0) return 0;
  const list = [...records];
  records.clear();
  let count = 0;
  for (const record of list) {
    try {
      record.cancel();
    } catch {
      // 忽略单个请求取消异常
    }
    count += 1;
  }
  return count;
}

export function currentScopeEpoch(): number {
  return scopeEpoch;
}

export function isScopeEpochCurrent(epoch: number): boolean {
  return epoch === scopeEpoch;
}

export interface ScopeChangeEvent {
  from: ScopeKey;
  to: ScopeKey;
  epoch: number;
  identity: ScopeIdentity;
  cancelled: number;
  mode: SwitchMode;
  reason: 'scope' | 'identity' | 'reset';
}

export type ScopeChangeListener = (event: ScopeChangeEvent) => void;

const scopeChangeListeners = new Set<ScopeChangeListener>();

/**
 * 轻量作用域切换订阅（不依赖 Vue / Pinia）：
 * - 真正切作用域（from !== to）或同一作用域下身份变化（换账号/换租户）时广播一次；
 * - 订阅返回退订函数；单个监听器抛错不影响其余监听器与切换结果。
 */
export function subscribeScopeChange(listener: ScopeChangeListener): () => void {
  scopeChangeListeners.add(listener);
  return () => {
    scopeChangeListeners.delete(listener);
  };
}

function emitScopeChange(event: ScopeChangeEvent): void {
  for (const listener of [...scopeChangeListeners]) {
    try {
      listener(event);
    } catch {
      // 单个监听器异常不阻断切换流程
    }
  }
}

function sameIdentity(a: ScopeIdentity, b: ScopeIdentity): boolean {
  return a.tenantId === b.tenantId && a.userId === b.userId;
}

/**
 * 切换作用域（默认 keep）：
 * - 取消旧作用域在途请求
 * - 只切数据源，不弹窗、不自动清空旧作用域缓存
 * - 同作用域但身份变化（换账号/换租户）：同样取消旧在途、epoch 前进并广播（新格子重载）
 * - mode=clear 时额外清当前用户旧作用域本机缓存（只在本机，不动服务端）
 * - Solo / Shared / Org 下目标作用域不可用则拒绝
 */
export function switchScope(target: ScopeKey, options: SwitchScopeOptions = {}): SwitchScopeResult {
  const from = activeScopeState;
  const available = availableScopes(options.deploymentMode);
  if (!SCOPE_KEYS.includes(target) || !available.includes(target)) {
    return { accepted: false, from, to: from, cancelled: 0, epoch: scopeEpoch };
  }
  const identity = normalizeIdentity(options.identity ?? activeIdentityState);
  const identityChanged = !sameIdentity(identity, activeIdentityState);
  activeIdentityState = identity;
  if (target === from && !identityChanged) {
    return { accepted: true, from, to: target, cancelled: 0, epoch: scopeEpoch };
  }
  // 同作用域仅身份变化：不取消旧作用域在途句柄（保持既有语义），由 epoch 前进让调用方丢弃迟到结果
  const cancelled = target !== from ? cancelInflight(from) : 0;
  let cleared: string[] | undefined;
  if (options.mode === 'clear') {
    cleared = clearScope(identity, from, { storage: options.storage }).removed;
  }
  activeScopeState = target;
  scopeEpoch += 1;
  const mode: SwitchMode = options.mode === 'clear' ? 'clear' : 'keep';
  const result: SwitchScopeResult = {
    accepted: true,
    from,
    to: target,
    cancelled,
    epoch: scopeEpoch,
    ...(cleared ? { cleared } : {})
  };
  emitScopeChange({
    from,
    to: target,
    epoch: scopeEpoch,
    identity: { ...identity },
    cancelled,
    mode,
    reason: target !== from ? 'scope' : 'identity'
  });
  publishScopeSync('switch', target, identity);
  return result;
}

export interface ResetScopeSessionResult {
  cancelled: number;
  cleared: string[];
  epoch: number;
}

/**
 * 登出/切换账号：取消旧在途、清本人本机缓存（各作用域格，含草稿与本人旧键）、重置运行态回个人空身份。
 * 不触碰他人缓存与服务端数据；epoch 前进并广播 reset，让当前标签页与
 * 多标签页都丢弃旧身份数据。
 */
export function resetScopeSession(
  options: { identity?: Partial<ScopeIdentity> | null; storage?: StorageLike | null } = {}
): ResetScopeSessionResult {
  const identity = normalizeIdentity(options.identity ?? activeIdentityState);
  const from = activeScopeState;
  const cancelled = cancelInflight(from);
  const cleared = new Set<string>();
  if (identity.userId) {
    // 登录租户与当前运行态镜像租户可能不同（平台管理员切租户）：同一个人两处格子的缓存都要清
    const identities: ScopeIdentity[] = [identity];
    if (
      activeIdentityState.userId === identity.userId &&
      activeIdentityState.tenantId &&
      activeIdentityState.tenantId !== identity.tenantId
    ) {
      identities.push({ ...activeIdentityState });
    }
    for (const id of identities) {
      for (const scope of SCOPE_KEYS) {
        for (const key of clearScope(id, scope, { storage: options.storage }).removed) {
          cleared.add(key);
        }
      }
    }
  }
  activeScopeState = 'personal';
  activeIdentityState = { tenantId: '', userId: '' };
  scopeEpoch += 1;
  emitScopeChange({
    from,
    to: 'personal',
    epoch: scopeEpoch,
    identity: { tenantId: '', userId: '' },
    cancelled,
    mode: 'keep',
    reason: 'reset'
  });
  publishScopeSync('reset', 'personal', { tenantId: '', userId: '' });
  return { cancelled, cleared: [...cleared], epoch: scopeEpoch };
}

export function resetScopeRuntimeForTests(): void {
  activeScopeState = 'personal';
  activeIdentityState = { tenantId: '', userId: '' };
  scopeEpoch = 1;
  inflightRecords.clear();
  scopeChangeListeners.clear();
}

// ---------------------------------------------------------------------------
// 多标签页同步（storage 事件 + BroadcastChannel；纯对象消息带版本号）
// ---------------------------------------------------------------------------

export const SCOPE_SYNC_STORAGE_KEY = 'smartdock-scope-sync:v1';
export const SCOPE_SYNC_CHANNEL = 'smartdock-scope-sync';

export interface ScopeSyncPayload {
  v: 1;
  kind: 'switch' | 'reset';
  scope: ScopeKey;
  identity: ScopeIdentity;
  ts: number;
  source: string;
}

const TAB_SOURCE = `tab-${Math.random().toString(36).slice(2)}-${Date.now().toString(36)}`;
type SyncChannelLike = {
  postMessage: (msg: unknown) => void;
  close?: () => void;
  onmessage: ((ev: { data: unknown }) => void) | null;
};
let syncChannel: SyncChannelLike | null = null;
let syncInstalled = false;

function ensureBroadcastChannel(): SyncChannelLike | null {
  if (syncChannel) return syncChannel;
  try {
    const Ctor = (globalThis as { BroadcastChannel?: new (name: string) => SyncChannelLike }).BroadcastChannel;
    if (typeof Ctor !== 'function') return null;
    const ch = new Ctor(SCOPE_SYNC_CHANNEL);
    ch.onmessage = (ev) => {
      applyRemoteScopeSync(ev.data);
    };
    syncChannel = ch;
  } catch {
    syncChannel = null;
  }
  return syncChannel;
}

function publishScopeSync(kind: 'switch' | 'reset', scope: ScopeKey, identity: ScopeIdentity): void {
  const payload: ScopeSyncPayload = {
    v: 1,
    kind,
    scope,
    identity: { ...identity },
    ts: Date.now(),
    source: TAB_SOURCE
  };
  try {
    const store = resolveStorage();
    store?.setItem(SCOPE_SYNC_STORAGE_KEY, JSON.stringify(payload));
  } catch {
    // 存储不可用不影响本页状态
  }
  try {
    ensureBroadcastChannel()?.postMessage(payload);
  } catch {
    // 频道不可用不影响本页状态
  }
}

function parseSyncPayload(raw: unknown): ScopeSyncPayload | null {
  let value: unknown = raw;
  if (typeof raw === 'string') {
    try {
      value = JSON.parse(raw);
    } catch {
      return null;
    }
  }
  if (!value || typeof value !== 'object') return null;
  const p = value as Partial<ScopeSyncPayload>;
  if (p.v !== 1) return null;
  if (p.kind !== 'switch' && p.kind !== 'reset') return null;
  if (typeof p.scope !== 'string' || !SCOPE_KEYS.includes(p.scope as ScopeKey)) return null;
  if (!p.identity || typeof p.identity !== 'object') return null;
  return {
    v: 1,
    kind: p.kind,
    scope: p.scope as ScopeKey,
    identity: normalizeIdentity(p.identity),
    ts: typeof p.ts === 'number' ? p.ts : 0,
    source: typeof p.source === 'string' ? p.source : ''
  };
}

/** 应用其它标签页广播来的作用域变更；本页自己发出的消息回环忽略，同状态不重复广播 */
export function applyRemoteScopeSync(raw: unknown): boolean {
  const payload = parseSyncPayload(raw);
  if (!payload) return false;
  if (payload.source && payload.source === TAB_SOURCE) return false;
  const nextScope = payload.kind === 'reset' ? 'personal' : payload.scope;
  const nextIdentity = payload.kind === 'reset' ? { tenantId: '', userId: '' } : payload.identity;
  const from = activeScopeState;
  if (nextScope === activeScopeState && sameIdentity(nextIdentity, activeIdentityState)) {
    return false;
  }
  const cancelled = nextScope !== from ? cancelInflight(from) : 0;
  activeScopeState = nextScope;
  activeIdentityState = nextIdentity;
  scopeEpoch += 1;
  emitScopeChange({
    from,
    to: nextScope,
    epoch: scopeEpoch,
    identity: { ...nextIdentity },
    cancelled,
    mode: 'keep',
    reason: nextScope !== from ? 'scope' : payload.kind === 'reset' || !nextIdentity.userId ? 'reset' : 'identity'
  });
  return true;
}

/** 安装跨标签页监听（浏览器只装一次；node 单测环境跳过） */
export function installScopeSync(): void {
  if (syncInstalled) return;
  if (typeof window === 'undefined' || typeof window.addEventListener !== 'function') return;
  syncInstalled = true;
  window.addEventListener('storage', (e: StorageEvent) => {
    if (e.key !== SCOPE_SYNC_STORAGE_KEY || !e.newValue) return;
    applyRemoteScopeSync(e.newValue);
  });
  ensureBroadcastChannel();
}

if (typeof window !== 'undefined') {
  installScopeSync();
}

// ---------------------------------------------------------------------------
// 请求头
// ---------------------------------------------------------------------------

/** 原始 fetch/XHR 用：按当前运行态作用域与身份租户组装请求头 */
export function currentScopeHeaders(fallbackTenantId?: unknown): Record<string, string> {
  const identity = getActiveIdentity();
  return buildScopeHeaders(getActiveScope(), identity.tenantId || fallbackTenantId);
}

export function buildScopeHeaders(scope: ScopeKey, tenantId: unknown): Record<string, string> {
  return {
    'X-Active-Scope': scope,
    'X-Active-Tenant': trimPart(tenantId)
  };
}

/**
 * 请求头里的当前租户：平台管理员切到选中租户时镜像值优先，否则回默认租户。
 * 调用方传 readTenantMirror(userId) 的结果（非平台管理员自然为空）。
 */
export function resolveActiveTenantForRequest(input: {
  defaultTenantId?: unknown;
  mirrorTenantId?: unknown;
}): string {
  const mirror = trimPart(input.mirrorTenantId);
  if (mirror) return mirror;
  return trimPart(input.defaultTenantId);
}

/** 读取动态租户镜像（与 composables/tenantMirror 同一个 key；不 import 它以免 request.ts 循环依赖） */
export function readSelectedTenantMirror(userId: unknown, storage?: StorageLike | null): string {
  const uid = trimPart(userId);
  if (!uid) return '';
  const store = resolveStorage(storage);
  if (!store) return '';
  try {
    return trimPart(store.getItem(`dynamic-tenant:${uid}`));
  } catch {
    return '';
  }
}
