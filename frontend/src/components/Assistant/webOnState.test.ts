import { describe, expect, it } from 'vitest';
import { readWebOn, webOnKey, writeWebOn, type KVLike } from './webOnState';

/** node 环境无 localStorage——内存桩 */
function memStorage(): KVLike & { map: Map<string, string> } {
  const map = new Map<string, string>();
  return {
    map,
    getItem: (k) => (map.has(k) ? (map.get(k) as string) : null),
    setItem: (k, v) => void map.set(k, v),
    removeItem: (k) => void map.delete(k)
  };
}

const U1 = { tenantId: 't1', userId: 'u1' };
const U2 = { tenantId: 't1', userId: 'u2' };

describe('webOnState 联网开关单一真源（题10 案1：默认自动，可停用）', () => {
  it('默认自动：无键=自动，空 threadId=自动，旧值 1 仍算自动', () => {
    const s = memStorage();
    expect(readWebOn(U1, 't1', s)).toBe(true);
    expect(readWebOn(U1, '', s)).toBe(true);
    s.map.set(webOnKey(U1, 't1', 'personal'), '1');
    expect(readWebOn(U1, 't1', s)).toBe(true);
  });

  it('只有显式 0 算停用', () => {
    const s = memStorage();
    s.map.set(webOnKey(U1, 't1', 'personal'), '0');
    expect(readWebOn(U1, 't1', s)).toBe(false);
  });

  it('开关写入：开=删键不留残值；关=写 0 显式停用（键带 tenantId:userId:scope）', () => {
    const s = memStorage();
    writeWebOn(U1, 't1', false, s, 'personal');
    expect(webOnKey(U1, 't1', 'personal')).toBe('assistant:webOn:t1:u1:personal:t1');
    expect(s.map.get('assistant:webOn:t1:u1:personal:t1')).toBe('0');
    expect(readWebOn(U1, 't1', s, 'personal')).toBe(false);
    writeWebOn(U1, 't1', true, s, 'personal');
    expect(s.map.has('assistant:webOn:t1:u1:personal:t1')).toBe(false);
    expect(readWebOn(U1, 't1', s, 'personal')).toBe(true);
  });

  it('会话/用户/作用域分键互不干扰', () => {
    const s = memStorage();
    writeWebOn(U1, 't1', false, s, 'personal');
    expect(readWebOn(U1, 't2', s, 'personal')).toBe(true);
    expect(readWebOn(U2, 't1', s, 'personal')).toBe(true);
    expect(readWebOn(U1, 't1', s, 'company')).toBe(true);
    writeWebOn(U2, 't1', false, s, 'personal');
    writeWebOn(U1, 't1', true, s, 'personal');
    expect(readWebOn(U2, 't1', s, 'personal')).toBe(false);
    expect(readWebOn(U1, 't1', s, 'personal')).toBe(true);
  });

  it('storage 抛异常=保守关（读不到停用记录就别出网）/静默忽略不炸', () => {
    const boom: KVLike = {
      getItem: () => {
        throw new Error('quota exceeded');
      },
      setItem: () => {
        throw new Error('quota exceeded');
      },
      removeItem: () => {
        throw new Error('quota exceeded');
      }
    };
    expect(readWebOn(U1, 't1', boom)).toBe(false);
    expect(() => writeWebOn(U1, 't1', false, boom)).not.toThrow();
  });
});
