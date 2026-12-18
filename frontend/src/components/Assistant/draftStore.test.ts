import { describe, expect, it, vi } from 'vitest';
import { scopedDraftsKey } from '@/utils/scopeContext';

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => store.set(k, String(v)),
  removeItem: (k: string) => store.delete(k)
});

const { migrateDraft, readDraft, removeDraft, writeDraft } = await import('./draftStore');

const U1 = { tenantId: 't1', userId: '1' };
const U2 = { tenantId: 't1', userId: '2' };
const key = (uid: string, draftScope: string) => `smartdock-agent-drafts:v1:t1:${uid}:personal:${draftScope}`;

describe('draftStore（批A/B：按用户、按会话、按作用域存草稿）', () => {
  it('写读一致；纯空白不落盘，删空即删键', () => {
    writeDraft(U1, 'draft', '明天见');
    expect(readDraft(U1, 'draft')).toBe('明天见');
    expect(store.has(scopedDraftsKey(U1, 'personal', 'draft'))).toBe(true);

    writeDraft(U1, 'draft', '   ');
    expect(store.has(key('1', 'draft'))).toBe(false);
    expect(readDraft(U1, 'draft')).toBe('');
  });

  it('换账号读不到对方草稿', () => {
    writeDraft(U1, 'draft', '甲的草稿');
    expect(readDraft(U2, 'draft')).toBe('');
  });

  it('切作用域读不到另一作用域草稿', () => {
    writeDraft(U1, 'draft', '个人草稿', 'personal');
    writeDraft(U1, 'draft', '公司草稿', 'company');
    expect(readDraft(U1, 'draft', 'personal')).toBe('个人草稿');
    expect(readDraft(U1, 'draft', 'company')).toBe('公司草稿');
    expect(readDraft(U1, 'draft', 'tenant')).toBe('');
  });

  it('草稿态拿到真实会话后迁过去：目标已有内容以目标为准，旧键必删', () => {
    writeDraft(U1, 'draft', '甲的草稿');
    migrateDraft(U1, 'draft', 't-100');
    expect(readDraft(U1, 't-100')).toBe('甲的草稿');
    expect(store.has(key('1', 'draft'))).toBe(false);

    writeDraft(U1, 'draft', '新草稿', 'company');
    writeDraft(U1, 't-200', '目标已有', 'company');
    migrateDraft(U1, 'draft', 't-200', 'company');
    expect(readDraft(U1, 't-200', 'company')).toBe('目标已有');
    expect(store.has(key('1', 'draft'))).toBe(false);
  });

  it('removeDraft 只删指定会话，不碰同用户其它草稿', () => {
    writeDraft(U1, 't-100', 'x');
    writeDraft(U1, 't-300', '留着');
    removeDraft(U1, 't-100');
    expect(readDraft(U1, 't-100')).toBe('');
    expect(readDraft(U1, 't-300')).toBe('留着');
  });

  it('存储不可用（隐私模式/配额满）不抛，退化为空串', () => {
    const original = globalThis.localStorage;
    const boom = () => {
      throw new Error('denied');
    };
    vi.stubGlobal('localStorage', { getItem: boom, setItem: boom, removeItem: boom });
    expect(readDraft(U1, 'draft')).toBe('');
    expect(() => writeDraft(U1, 'draft', 'x')).not.toThrow();
    expect(() => removeDraft(U1, 'draft')).not.toThrow();
    expect(() => migrateDraft(U1, 'draft', 't-9')).not.toThrow();
    vi.stubGlobal('localStorage', original);
  });
});
