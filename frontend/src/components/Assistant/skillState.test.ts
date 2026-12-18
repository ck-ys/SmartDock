/**
 * 能力① Q4（2026-10-20）：技能目录动态化纯函数单测；Q7 触发词匹配已随 5b 批题7 甲
 * （2026-10-28 拍板）拆除——助手什么时候用技能由后端一句话说明喂模型判断，前端不再匹配。
 * 模块级 skillCatalog ref 状态会影响 readSkillId/writeSkillId——各用例用完复位兜底目录。
 */
import { afterEach, describe, expect, it } from 'vitest';
import {
  SKILL_CATALOG,
  skillCatalog,
  applyRemoteCatalog,
  readSkillId,
  writeSkillId,
  removeLegacySkillKeys,
  type KVLike
} from './skillState';

/** Map 伪装 KVLike（getItem/setItem/removeItem 三件套） */
function kv(): KVLike & { store: Map<string, string> } {
  const store = new Map<string, string>();
  return {
    store,
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => store.set(k, v),
    removeItem: (k) => store.delete(k)
  };
}

afterEach(() => {
  skillCatalog.value = SKILL_CATALOG;
});

describe('技能目录动态化（applyRemoteCatalog）', () => {
  it('远端行替换目录：tile 按兜底补齐', () => {
    applyRemoteCatalog([
      { id: 'data-reading', name: '数据解读', desc: '新描述', minRole: 'member' },
      { id: 'brand-new', name: '全新技能', desc: '', minRole: 'publisher' }
    ]);
    expect(skillCatalog.value).toHaveLength(2);
    expect(skillCatalog.value[0]).toMatchObject({ id: 'data-reading', desc: '新描述', tile: '读' });
    expect(skillCatalog.value[1]).toMatchObject({ id: 'brand-new', tile: '全' });

  });

  it('空/畸形输入保持兜底目录不动', () => {
    applyRemoteCatalog(null);
    applyRemoteCatalog([]);
    expect(skillCatalog.value).toEqual(SKILL_CATALOG);

  });

  it('远端新技能 id 能落库选中（动态目录生效后 write/read 闭环）', () => {
    applyRemoteCatalog([{ id: 'brand-new', name: '全新技能', desc: '', minRole: 'member' }]);
    const s = kv();
    const U1 = { tenantId: 't1', userId: '1' };
    writeSkillId(U1, 'th-x', 'brand-new', s);
    expect(readSkillId(U1, 'th-x', s)).toBe('brand-new');
    expect(s.store.has('assistant:skill:t1:1:personal:th-x')).toBe(true);
    expect(s.store.has('assistant:skill:1:th-x')).toBe(false);
    // 目录回落后脏值读到即清（dsflash P2 口径不变）
    skillCatalog.value = SKILL_CATALOG;
    expect(readSkillId(U1, 'th-x', s)).toBeNull();
    expect(s.store.has('assistant:skill:t1:1:personal:th-x')).toBe(false);
  });

  it('技能选择按 tenantId:userId:scope 分格：两个作用域、两个用户互不串', () => {
    applyRemoteCatalog([{ id: 'data-reading', name: '数据解读', desc: '', minRole: 'member' }]);
    const s = kv();
    const U1 = { tenantId: 't1', userId: '1' };
    const U2 = { tenantId: 't1', userId: '2' };
    writeSkillId(U1, 'th-1', 'data-reading', s, 'personal');
    expect(readSkillId(U1, 'th-1', s, 'personal')).toBe('data-reading');
    expect(readSkillId(U1, 'th-1', s, 'company')).toBeNull();
    expect(readSkillId(U2, 'th-1', s, 'personal')).toBeNull();
    writeSkillId(U1, 'th-1', 'data-reading', s, 'company');
    expect(s.store.get('assistant:skill:t1:1:personal:th-1')).toBe('data-reading');
    expect(s.store.get('assistant:skill:t1:1:company:th-1')).toBe('data-reading');
  });
});

describe('Q12/Q15 技能可用性透传与旧会话级键清理', () => {
  it('applyRemoteCatalog 保留 available / disabledReason / enabled（旧后端缺省按可用启用）', () => {
    applyRemoteCatalog([
      { id: 'a', name: '技能A', desc: 'x', minRole: 'member', available: false, disabledReason: '模块未启用', enabled: true },
      { id: 'b', name: '技能B', desc: 'y', minRole: 'member', enabled: false, available: true },
      { id: 'legacy', name: '旧行', desc: '', minRole: 'member' }
    ]);
    expect(skillCatalog.value[0]).toMatchObject({ available: false, disabledReason: '模块未启用', enabled: true });
    expect(skillCatalog.value[1]).toMatchObject({ available: true, enabled: false });
    expect(skillCatalog.value[2]).toMatchObject({ available: true, enabled: true });
  });

  it('静态兜底目录项也标默认可用启用', () => {
    expect(SKILL_CATALOG.every((s) => s.available === true && s.enabled === true)).toBe(true);
  });

  it('清理旧的会话级技能 localStorage 键，不误删其它键或新作用域键', () => {
    const map = new Map<string, string>([
      ['assistant:skill:1:th-a', 'data-reading'],
      ['assistant:skill:1:th-b', 'urge-wording'],
      ['assistant:skill:t1:1:personal:th-a', 'data-reading'],
      ['assistant:skill:t1:1:company:th-b', 'urge-wording'],
      ['assistant:modelPin:1:th-a', 'm1'],
      ['other', 'keep']
    ]);
    const storage = {
      get length() {
        return map.size;
      },
      key: (i: number) => Array.from(map.keys())[i] ?? null,
      getItem: (k: string) => map.get(k) ?? null,
      removeItem: (k: string) => void map.delete(k)
    };
    expect(removeLegacySkillKeys(storage)).toBe(2);
    expect(Array.from(map.keys())).toEqual([
      'assistant:skill:t1:1:personal:th-a',
      'assistant:skill:t1:1:company:th-b',
      'assistant:modelPin:1:th-a',
      'other'
    ]);
  });
});

