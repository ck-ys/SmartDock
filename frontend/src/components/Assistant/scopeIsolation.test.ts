/**
 * 作用域集成分口（Q2/Q3/Q7）：本机缓存分 key 隔离、旧 key 迁移幂等、clearScope 只清当前格。
 * 覆盖两个用户 × 两个作用域：prefs / drafts / pins / favs / skill / lastUse / webOn / thread。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { nextTick } from 'vue';

class MemStorage {
  private map = new Map<string, string>();
  get length() {
    return this.map.size;
  }
  key(i: number) {
    return [...this.map.keys()][i] ?? null;
  }
  getItem(k: string) {
    return this.map.has(k) ? (this.map.get(k) as string) : null;
  }
  setItem(k: string, v: string) {
    this.map.set(k, String(v));
  }
  removeItem(k: string) {
    this.map.delete(k);
  }
  keys() {
    return [...this.map.keys()];
  }
}

const storage = new MemStorage();
vi.stubGlobal('localStorage', storage);

// 同步测试引用的 API mock（favStore 顶层 import 了 assistant API）
vi.mock('@/api/smartdock/assistant', () => ({
  addAssistantFavorite: vi.fn(async (q: string) => ({ data: [q] })),
  listAssistantFavorites: vi.fn(async () => ({ data: [] as string[] })),
  removeAssistantFavorite: vi.fn(async () => ({ data: [] as string[] })),
  getAssistantUserPref: vi.fn(async () => ({ data: { saved: false } })),
  saveAssistantUserPref: vi.fn(async () => undefined)
}));

const {
  clearScope,
  migrateLegacyKeys,
  resetScopeRuntimeForTests,
  scopedAssistantKey,
  scopedDraftsKey,
  scopedFavsKey,
  scopedPinsKey,
  scopedPrefsKey,
  switchScope
} = await import('@/utils/scopeContext');
const { getAgentPrefs, lastUseKey } = await import('./prefsStore');
const { migrateDraft, readDraft, removeDraft, writeDraft } = await import('./draftStore');
const { convPins, initConvPins, loadPins, toggleConvPin } = await import('./conversationPins');
const { readFavsCache, writeFavsCache, favsKeyOf, favsMigratedKeyOf, initFavsScope } = await import('./favStore');
const { applyRemoteCatalog, readSkillId, writeSkillId } = await import('./skillState');
const { readWebOn, webOnKey, writeWebOn } = await import('./webOnState');

const U1 = { tenantId: 't1', userId: '7' };
const U2 = { tenantId: 't1', userId: '8' };
const U3 = { tenantId: 't2', userId: '7' };

beforeEach(() => {
  storage.removeItem('__never__');
  resetScopeRuntimeForTests();
  // 清空存储（MemStorage 没有 clear 方法，逐个删）
  for (const k of storage.keys()) storage.removeItem(k);
});

afterEach(() => {
  resetScopeRuntimeForTests();
});

describe('本机缓存分 key 隔离：两作用域 / 两用户 / 两租户互不串', () => {
  it('prefs：personal 与 company 各存一份；改 company 不影响 personal；两用户互不串', async () => {
    const A1 = { tenantId: 'ta', userId: '1' };
    const A2 = { tenantId: 'ta', userId: '2' };
    const B1 = { tenantId: 'tb', userId: '1' };
    const p1 = getAgentPrefs(A1, 'personal');
    const p1c = getAgentPrefs(A1, 'company');
    const p2 = getAgentPrefs(A2, 'personal');
    p1.answerSize = 'large';
    p1c.motion = 'reduced';
    p2.sendKey = 'ctrl-enter';
    await nextTick();
    expect(storage.getItem(scopedPrefsKey(A1, 'personal'))).toContain('"large"');
    expect(storage.getItem(scopedPrefsKey(A1, 'company'))).toContain('"reduced"');
    expect(getAgentPrefs(A1, 'personal').answerSize).toBe('large');
    expect(getAgentPrefs(A1, 'personal').motion).toBe('system');
    expect(getAgentPrefs(A1, 'company').motion).toBe('reduced');
    expect(getAgentPrefs(A1, 'company').answerSize).toBe('standard');
    expect(getAgentPrefs(A2, 'personal').sendKey).toBe('ctrl-enter');
    expect(getAgentPrefs(A1, 'personal').sendKey).toBe('enter');
    expect(storage.getItem('smartdock-agent-prefs:v1:1')).toBeNull();
    expect(lastUseKey(A1, 'personal')).toBe('assistant:lastUse:ta:1:personal');
    expect(lastUseKey(A1, 'company')).toBe('assistant:lastUse:ta:1:company');
    expect(lastUseKey(B1, 'personal')).not.toBe(lastUseKey(A1, 'personal'));
  });

  it('drafts：按身份+作用域+会话分 key；迁移草稿不碰别的作用域', () => {
    writeDraft(U1, 'draft', '甲的草稿', 'personal');
    writeDraft(U1, 'draft', '公司草稿', 'company');
    writeDraft(U2, 'draft', '乙的草稿', 'personal');
    expect(readDraft(U1, 'draft', 'personal')).toBe('甲的草稿');
    expect(readDraft(U1, 'draft', 'company')).toBe('公司草稿');
    expect(readDraft(U2, 'draft', 'personal')).toBe('乙的草稿');
    expect(storage.getItem(scopedDraftsKey(U1, 'personal', 'draft'))).toBe('甲的草稿');

    migrateDraft(U1, 'draft', 'thread-1', 'personal');
    expect(readDraft(U1, 'draft', 'personal')).toBe('');
    expect(readDraft(U1, 'thread-1', 'personal')).toBe('甲的草稿');
    expect(readDraft(U1, 'draft', 'company')).toBe('公司草稿');

    removeDraft(U1, 'thread-1', 'personal');
    expect(readDraft(U1, 'thread-1', 'personal')).toBe('');
    expect(storage.getItem(scopedDraftsKey(U1, 'personal', 'thread-1'))).toBeNull();
  });

  it('pins：initConvPins 按身份+作用域切键；旧通用键只删不迁，不污染新格', () => {
    storage.setItem('dcs:assistant:pins', '["legacy"]');
    storage.setItem('assistant:pins', '["global"]');
    initConvPins(U1, 'personal');
    convPins.value = [];
    toggleConvPin('c1');
    expect(JSON.parse(storage.getItem(scopedPinsKey(U1, 'personal')) ?? '[]')).toEqual(['c1']);
    expect(storage.getItem('dcs:assistant:pins')).toBeNull();
    // 全局旧键保留原样（不归第一个登录账号）
    expect(storage.getItem('assistant:pins')).toBe('["global"]');

    initConvPins(U1, 'company');
    expect(convPins.value).toEqual([]);
    toggleConvPin('c2');
    expect(JSON.parse(storage.getItem(scopedPinsKey(U1, 'company')) ?? '[]')).toEqual(['c2']);

    initConvPins(U2, 'personal');
    expect(loadPins()).toEqual([]);
    toggleConvPin('c3');
    expect(JSON.parse(storage.getItem(scopedPinsKey(U2, 'personal')) ?? '[]')).toEqual(['c3']);
    expect(JSON.parse(storage.getItem(scopedPinsKey(U1, 'personal')) ?? '[]')).toEqual(['c1']);

    initConvPins(U1, 'personal');
    expect(convPins.value).toEqual(['c1']);
  });

  it('favs：本机缓存与迁移标识按作用域分 key；全局 assistant:favs 不动', () => {
    storage.setItem('assistant:favs', '["global"]');
    storage.setItem('assistant:favs:migrated', '1');
    writeFavsCache(['a1', 'a2'], U1, 'personal');
    writeFavsCache(['b1'], U1, 'company');
    writeFavsCache(['x1'], U2, 'personal');
    expect(favsKeyOf(U1, 'personal')).toBe(scopedFavsKey(U1, 'personal'));
    expect(favsMigratedKeyOf(U1, 'personal')).toBe(scopedFavsKey(U1, 'personal', 'migrated'));
    expect(readFavsCache(U1, 'personal')).toEqual(['a1', 'a2']);
    expect(readFavsCache(U1, 'company')).toEqual(['b1']);
    expect(readFavsCache(U2, 'personal')).toEqual(['x1']);
    expect(jsonAt(scopedFavsKey(U1, 'personal'))).toEqual(['a1', 'a2']);
    expect(storage.getItem('assistant:favs')).toBe('["global"]');
    expect(storage.getItem('assistant:favs:migrated')).toBe('1');

    initFavsScope(U1, 'company');
    expect(readFavsCache(U1, 'company')).toEqual(['b1']);
  });

  it('skill / webOn：会话键带 tenantId:userId:scope；不同格互不干扰', () => {
    applyRemoteCatalog([{ id: 'data-reading', name: '数据解读', desc: '', minRole: 'member' }]);
    const s = storage as unknown as { getItem: (k: string) => string | null; setItem: (k: string, v: string) => void; removeItem: (k: string) => void };
    writeSkillId(U1, 'th-1', 'data-reading', s, 'personal');
    expect(readSkillId(U1, 'th-1', s, 'personal')).toBe('data-reading');
    expect(storage.getItem('assistant:skill:t1:7:personal:th-1')).toBe('data-reading');
    expect(readSkillId(U1, 'th-1', s, 'company')).toBeNull();
    expect(readSkillId(U2, 'th-1', s, 'personal')).toBeNull();
    expect(storage.getItem('assistant:skill:7:th-1')).toBeNull();

    expect(webOnKey(U1, 'th-1', 'personal')).toBe('assistant:webOn:t1:7:personal:th-1');
    writeWebOn(U1, 'th-1', false, s, 'personal');
    expect(readWebOn(U1, 'th-1', s, 'personal')).toBe(false);
    expect(readWebOn(U1, 'th-1', s, 'company')).toBe(true);
    expect(readWebOn(U2, 'th-1', s, 'personal')).toBe(true);
  });
});

function jsonAt(key: string): unknown {
  const raw = storage.getItem(key);
  return raw ? JSON.parse(raw) : null;
}

describe('旧 key 迁移幂等 + clearScope 只清当前格 + 切作用域后的隔离', () => {
  it('旧键迁移只迁本人键到 personal（新键已存在不覆盖、重复迁移幂等），store 读到迁移后的值', () => {
    const M = { tenantId: 'tm', userId: '7' };
    storage.setItem('smartdock-agent-prefs:v1:7', '{"answerSize":"large"}');
    storage.setItem('smartdock-agent-drafts:v1:7:draft', '旧草稿');
    storage.setItem('assistant:pins:7', '["legacy-pin"]');
    storage.setItem('assistant:skill:7:th-1', 'data-reading');
    storage.setItem('assistant:lastUse:7', '2026-12-16T00:00:00.000Z');
    storage.setItem('assistant:favs', '["global-fav"]');
    storage.setItem('smartdock-agent-prefs:v1:8', '{"answerSize":"standard"}');

    const first = migrateLegacyKeys(M, storage);
    expect(first.migrated.length).toBeGreaterThanOrEqual(5);
    expect(first.skipped).toEqual([]);
    // 旧键本版保留
    expect(storage.getItem('smartdock-agent-prefs:v1:7')).toBe('{"answerSize":"large"}');
    // 全局键不归第一个登录者
    expect(storage.getItem(scopedFavsKey(M, 'personal'))).toBeNull();
    expect(storage.getItem('assistant:favs')).toBe('["global-fav"]');

    // 重复迁移幂等（目标已存在 skip，不再 migrated；存储值不变）
    const second = migrateLegacyKeys(M, storage);
    expect(second.migrated).toEqual([]);
    expect(second.skipped.length).toBeGreaterThanOrEqual(5);
    expect(storage.getItem(scopedPrefsKey(M, 'personal'))).toBe('{"answerSize":"large"}');

    // store 通过新 key 读到迁移值
    expect(getAgentPrefs(M, 'personal').answerSize).toBe('large');
    expect(readDraft(M, 'draft', 'personal')).toBe('旧草稿');
    initConvPins(M, 'personal');
    expect(convPins.value).toEqual(['legacy-pin']);
    applyRemoteCatalog([{ id: 'data-reading', name: '数据解读', desc: '', minRole: 'member' }]);
    expect(readSkillId(M, 'th-1', storage, 'personal')).toBe('data-reading');
    expect(lastUseKey(M, 'personal')).toBe('assistant:lastUse:tm:7:personal');
  });

  it('目标新键已存在时不覆盖（保留新数据）', () => {
    const M2 = { tenantId: 'tm2', userId: '7' };
    storage.setItem('smartdock-agent-prefs:v1:7', '{"answerSize":"small"}');
    storage.setItem(scopedPrefsKey(M2, 'personal'), '{"answerSize":"large"}');
    const res = migrateLegacyKeys(M2, storage);
    expect(res.migrated).toEqual([]);
    expect(res.skipped.map((x) => x.from)).toContain('smartdock-agent-prefs:v1:7');
    expect(storage.getItem(scopedPrefsKey(M2, 'personal'))).toBe('{"answerSize":"large"}');
  });

  it('clearScope 清当前用户当前作用域新键 + 对应旧键：别的作用域/别的用户/无关键不动', () => {
    const C1 = { tenantId: 'tc', userId: '7' };
    const C2 = { tenantId: 'tc', userId: '8' };
    writeDraft(C1, 'draft', 'p', 'personal');
    writeDraft(C1, 'draft', 'c', 'company');
    writeDraft(C2, 'draft', 'u2', 'personal');
    storage.setItem('smartdock-agent-drafts:v1:7:draft', 'legacy');
    storage.setItem('smartdock-agent-drafts:v1:8:draft', 'other-legacy');
    storage.setItem('unrelated', 'keep');
    const res = clearScope(C1, 'personal', { storage });
    expect(res.key).toBe('tc:7:personal');
    expect(storage.getItem(scopedDraftsKey(C1, 'personal', 'draft'))).toBeNull();
    expect(readDraft(C1, 'draft', 'company')).toBe('c');
    expect(readDraft(C2, 'draft', 'personal')).toBe('u2');
    expect(storage.getItem('smartdock-agent-drafts:v1:7:draft')).toBeNull();
    expect(storage.getItem('smartdock-agent-drafts:v1:8:draft')).toBe('other-legacy');
    expect(storage.getItem('unrelated')).toBe('keep');
  });

  it('切作用域后 active identity/scope 更新，stores 写新格不写旧格；旧格数据仍在', () => {
    const S = { tenantId: 'ts', userId: '7' };
    switchScope('personal', { identity: S, deploymentMode: 'org' });
    expect(storage.getItem(scopedAssistantKey('thread', S, 'personal'))).toBeNull();
    writeDraft(S, 'draft', '个人草稿');
    expect(storage.getItem(scopedDraftsKey(S, 'personal', 'draft'))).toBe('个人草稿');

    switchScope('company', { identity: S, deploymentMode: 'org' });
    expect(readDraft(S, 'draft')).toBe('');
    writeDraft(S, 'draft', '公司草稿');
    expect(storage.getItem(scopedDraftsKey(S, 'company', 'draft'))).toBe('公司草稿');
    expect(storage.getItem(scopedDraftsKey(S, 'personal', 'draft'))).toBe('个人草稿');

    switchScope('personal', { identity: S, deploymentMode: 'org' });
    expect(readDraft(S, 'draft')).toBe('个人草稿');
  });
});
