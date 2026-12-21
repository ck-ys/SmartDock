import { describe, expect, it, beforeEach } from 'vitest';
import {
  hasUnsavedDraft,
  mergeKeptDraft,
  setCarry,
  takeCarry,
  setKept,
  takeKept,
  peekKept,
  type DraftGuardSnapshot
} from './draftGuard';

const snap = (text: string): DraftGuardSnapshot => ({ text, attachments: [], capsules: [] });

describe('hasUnsavedDraft', () => {
  it('只有空白文字、没有附件与胶囊 → 无未发内容', () => {
    expect(hasUnsavedDraft({ text: '', attachments: [], capsules: [] })).toBe(false);
    expect(hasUnsavedDraft({ text: '   \n\t  ', attachments: [], capsules: [] })).toBe(false);
  });

  it('有非空白文字 → 有未发内容', () => {
    expect(hasUnsavedDraft({ text: ' 你好 ', attachments: [], capsules: [] })).toBe(true);
  });

  it('只有失败的胶囊也算未发内容', () => {
    expect(
      hasUnsavedDraft({
        text: '',
        attachments: [],
        capsules: [{ id: 'c1', phase: 'failed', error: '上传失败' }]
      })
    ).toBe(true);
  });

  it('有待发送附件也算未发内容', () => {
    expect(hasUnsavedDraft({ text: '', attachments: [{ id: 'a1' }], capsules: [] })).toBe(true);
  });

  it('缺省数组按空处理', () => {
    expect(hasUnsavedDraft({ text: '' })).toBe(false);
  });
});

/** 归属人 = 登录身份（租户 + 用户号）。A 是管理员，B 是同租户的普通成员 */
const A = { tenantId: '000000', userId: '1' };
const B = { tenantId: '000000', userId: '9100000001' };

describe('carry / kept 暂存区', () => {
  beforeEach(() => {
    setCarry(null, A);
    setKept(null, A);
  });

  it('carry 取出即清空，一次性', () => {
    setCarry(snap('甲'), A);
    expect(takeCarry(A)?.text).toBe('甲');
    expect(takeCarry(A)).toBeNull();
  });

  it('kept 可先 peek 再 take；peek 不清空', () => {
    setKept(snap('乙'), A);
    expect(peekKept(A)?.text).toBe('乙');
    expect(peekKept(A)?.text).toBe('乙');
    expect(takeKept(A)?.text).toBe('乙');
    expect(peekKept(A)).toBeNull();
  });

  it('carry 与 kept 互相独立', () => {
    setCarry(snap('甲'), A);
    setKept(snap('乙'), A);
    expect(takeCarry(A)?.text).toBe('甲');
    expect(peekKept(A)?.text).toBe('乙');
    setCarry(snap('丙'), A);
    expect(takeKept(A)?.text).toBe('乙');
    expect(takeCarry(A)?.text).toBe('丙');
  });

  it('暂存后修改原对象不会污染已存草稿', () => {
    const source: DraftGuardSnapshot = { text: '原文', attachments: [{ id: 'a1' }], capsules: [] };
    setKept(source, A);
    source.text = '改坏';
    source.attachments.push({ id: 'a2' });
    const got = takeKept(A);
    expect(got?.text).toBe('原文');
    expect(got?.attachments).toHaveLength(1);
  });
});

describe('暂存区按登录身份隔离（2026-12-20 阶段 4 审查真机查出：同一标签页换账号后，下一个账号看到并能恢复上一个账号的草稿）', () => {
  beforeEach(() => {
    setCarry(null, A);
    setKept(null, A);
  });

  it('kept：A 保留的草稿 B 看不到（提示行不出现）', () => {
    setKept(snap('管理员写的'), A);
    expect(peekKept(B)).toBeNull();
  });

  it('kept：B 点「恢复」拿不到 A 的草稿', () => {
    setKept(snap('管理员写的'), A);
    expect(takeKept(B)).toBeNull();
  });

  it('kept：换过账号就作废——B 碰过之后 A 自己也拿不回（不给任何人留下上一次登录的内容）', () => {
    setKept(snap('管理员写的'), A);
    expect(peekKept(B)).toBeNull();
    expect(peekKept(A)).toBeNull();
    expect(takeKept(A)).toBeNull();
  });

  it('kept：没人碰过时 A 回来仍能恢复自己的草稿', () => {
    setKept(snap('管理员写的'), A);
    expect(peekKept(A)?.text).toBe('管理员写的');
    expect(takeKept(A)?.text).toBe('管理员写的');
  });

  it('carry：只跟着同一个人走，B 取不到；被别人取过就作废', () => {
    setCarry(snap('换项目带走的文字'), A);
    expect(takeCarry(B)).toBeNull();
    expect(takeCarry(A)).toBeNull();
    setCarry(snap('换项目带走的文字'), A);
    expect(takeCarry(A)?.text).toBe('换项目带走的文字');
  });

  it('同一个用户号写成数字或字符串算同一个人；同号不同租户算两个人', () => {
    setKept(snap('甲'), { tenantId: '000000', userId: 1 });
    expect(peekKept({ tenantId: '000000', userId: '1' })?.text).toBe('甲');
    expect(peekKept({ tenantId: '100000', userId: '1' })).toBeNull();
  });

  it('没有登录身份（租户 / 用户号都空）读不到别人的草稿', () => {
    setKept(snap('甲'), A);
    expect(peekKept({})).toBeNull();
    expect(peekKept(undefined)).toBeNull();
  });
});

describe('mergeKeptDraft：输入区已有新内容时恢复保留的草稿', () => {
  it('两边都有文字：保留的在前、新写的接在后（空一行），谁都不丢', () => {
    const merged = mergeKeptDraft({ text: '要保留的文字', attachments: [], capsules: [] }, { text: '后来新写的文字' });
    expect(merged.text).toBe('要保留的文字\n\n后来新写的文字');
    expect(merged.attachments).toEqual([]);
    expect(merged.capsules).toEqual([]);
  });

  it('附件与胶囊两边合并，保留的在前', () => {
    const merged = mergeKeptDraft(
      { text: '', attachments: [{ id: 'k1' }], capsules: [{ id: 'kc' }] },
      { text: '', attachments: [{ id: 'c1' }, { id: 'c2' }], capsules: [{ id: 'cc' }] }
    );
    // 快照里的附件 / 胶囊是不限类型的数组（纯模块不认得上层的具体类型），这里只按 id 对顺序
    const ids = (rows: unknown[]): string[] => rows.map((r) => (r as { id: string }).id);
    expect(merged.text).toBe('');
    expect(ids(merged.attachments)).toEqual(['k1', 'c1', 'c2']);
    expect(ids(merged.capsules)).toEqual(['kc', 'cc']);
  });

  it('新写的只有空白：不留下空行，等于只放回保留的文字', () => {
    expect(mergeKeptDraft({ text: '旧', attachments: [], capsules: [] }, { text: '   \n ' }).text).toBe('旧');
  });

  it('不改入参（现有附件数组不被推入）', () => {
    const cur = { text: '新', attachments: [{ id: 'c1' }], capsules: [] as unknown[] };
    const before = cur.attachments.length;
    mergeKeptDraft({ text: '旧', attachments: [{ id: 'k1' }], capsules: [] }, cur);
    expect(cur.attachments.length).toBe(before);
  });
});
