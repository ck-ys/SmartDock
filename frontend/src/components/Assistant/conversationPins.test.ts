import { beforeEach, describe, expect, it, vi } from 'vitest';
import { scopedPinsKey } from '@/utils/scopeContext';

const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => store.set(k, String(v)),
  removeItem: (k: string) => store.delete(k)
});

const { convPins, initConvPins, loadPins, syncConvPins, toggleConvPin } = await import('./conversationPins');

const U1 = { tenantId: 't1', userId: '1' };
const U2 = { tenantId: 't1', userId: '2' };

beforeEach(() => {
  store.clear();
  initConvPins(U1, 'personal');
  convPins.value = [];
});

describe('conversationPins', () => {
  it('新置顶排最前，再点取消', () => {
    toggleConvPin('a');
    toggleConvPin('b');
    expect(convPins.value).toEqual(['b', 'a']);
    toggleConvPin('b');
    expect(convPins.value).toEqual(['a']);
  });

  it('写盘与内存一致（key 带 tenantId:userId:scope）', () => {
    toggleConvPin('9');
    expect(JSON.parse(store.get(scopedPinsKey(U1, 'personal')) ?? '[]')).toEqual(['9']);
    expect(scopedPinsKey(U1, 'personal')).toBe('assistant:pins:t1:1:personal');
    expect(store.has('assistant:pins')).toBe(false);
  });

  it('脏值不炸列：对象/数字混入只留字符串', () => {
    store.set(scopedPinsKey(U1, 'personal'), '{"a":1}');
    expect(loadPins()).toEqual([]);
    store.set(scopedPinsKey(U1, 'personal'), '["x",1,null,{"y":2}]');
    expect(loadPins()).toEqual(['x']);
  });

  // E-10（2026-11-06）：全局键会把甲的置顶带给乙（列表里挂着别人会话 id）
  // 批 9（d142abf）把实现里的 LEGACY_KEY 从 `assistant:pins` 改名成 `dcs:assistant:pins`，
  // 本用例却仍往 `assistant:pins` 写"旧全局键"——那是改名后的**正常按用户键的初值**
  // （PIN_KEY 的默认值），实现当然不会删它，断言恒假。批 10（2026-11-22）按新口径改写：
  // 旧键 = `dcs:assistant:pins`，只删不迁。
  // Q2/Q3（2026-12-16）：新键=assistant:pins:t1:1:personal；全局 assistant:pins 保留原样。
  it('initConvPins 切到按身份+作用域键；旧全局键只删不迁（归属无法判定，不送给先登录者）', () => {
    store.set('dcs:assistant:pins', JSON.stringify(['legacy']));
    store.set('assistant:pins', JSON.stringify(['global']));
    store.delete(scopedPinsKey(U1, 'personal'));
    initConvPins(U1, 'personal');
    expect(loadPins()).toEqual([]);
    expect(store.has('dcs:assistant:pins')).toBe(false);
    expect(store.get('assistant:pins')).toBe(JSON.stringify(['global']));
  });

  it('Q10-16 syncConvPins：以服务端为准去重保序写盘，空列表清空', () => {
    syncConvPins([9, '3', 9, '', '7']);
    expect(convPins.value).toEqual(['9', '3', '7']);
    expect(JSON.parse(store.get(scopedPinsKey(U1, 'personal')) ?? '[]')).toEqual(['9', '3', '7']);
    syncConvPins([]);
    expect(convPins.value).toEqual([]);
    expect(JSON.parse(store.get(scopedPinsKey(U1, 'personal')) ?? '[]')).toEqual([]);
  });

  it('换账号看不到上一个人的置顶', () => {
    initConvPins(U1, 'personal');
    toggleConvPin('mine');
    initConvPins(U2, 'personal');
    expect(convPins.value).toEqual([]);
  });

  it('切作用域各存各的：company 与 personal 互不影响，切回读回', () => {
    toggleConvPin('p1');
    initConvPins(U1, 'company');
    expect(convPins.value).toEqual([]);
    toggleConvPin('c1');
    expect(JSON.parse(store.get(scopedPinsKey(U1, 'company')) ?? '[]')).toEqual(['c1']);
    initConvPins(U1, 'personal');
    expect(convPins.value).toEqual(['p1']);
  });

  it('GLM54 P2-5 存量迁移：本地有、服务端没有的置顶 id 首次同步时补 POST /pin，只迁一次', () => {
    toggleConvPin('9');
    toggleConvPin('8'); // 本地 ['8','9']
    const posted: string[] = [];
    const pin = (id: string) => {
      posted.push(id);
      return Promise.resolve();
    };
    syncConvPins(['7'], pin);
    expect(posted).toEqual(['8', '9']);
    // 本地表合并服务端 + 存量，等下次服务端回包带上 isPinned
    expect(convPins.value).toEqual(['7', '8', '9']);
    // 第二次同步不再重复补写，完全以服务端为准
    syncConvPins(['7'], pin);
    expect(posted).toEqual(['8', '9']);
    expect(convPins.value).toEqual(['7']);
  });

  it('GLM54 P2-5 迁移每格只做一次：换用户后新格仍会迁移自己的存量', () => {
    toggleConvPin('a');
    const posted: string[] = [];
    const pin = (id: string) => {
      posted.push(id);
      return Promise.resolve();
    };
    syncConvPins([], pin);
    expect(posted).toEqual(['a']);
    initConvPins(U2, 'personal');
    toggleConvPin('b');
    syncConvPins([], pin);
    expect(posted).toEqual(['a', 'b']);
  });
});
