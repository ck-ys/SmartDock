/**
 * @vitest-environment jsdom
 */
import { describe, expect, it, vi } from 'vitest';
import { MEMORY_PREF_EVENT, broadcastMemoryPref, readMemoryPrefEvent, subscribeMemoryPref } from './memoryPrefSync';

describe('记忆开关「记住我的偏好」两处开关同步（P2-08）', () => {
  it('一边广播，另一边订阅到的就是服务端返回的最新值', () => {
    const bus = new EventTarget();
    const seen: boolean[] = [];
    const off = subscribeMemoryPref((enabled) => seen.push(enabled), bus);
    broadcastMemoryPref(false, bus);
    broadcastMemoryPref(true, bus);
    expect(seen).toEqual([false, true]);
    off();
    broadcastMemoryPref(false, bus);
    expect(seen).toEqual([false, true]);
  });

  it('事件名固定，detail 里带 enabled 布尔值', () => {
    const bus = new EventTarget();
    let got: Event | null = null;
    bus.addEventListener(MEMORY_PREF_EVENT, (e) => {
      got = e;
    });
    broadcastMemoryPref(false, bus);
    expect(got).toBeInstanceOf(CustomEvent);
    expect(readMemoryPrefEvent(got as Event)).toBe(false);
  });

  it('不是布尔的 detail 一律忽略（不让坏事件把开关打乱）', () => {
    expect(readMemoryPrefEvent(new CustomEvent(MEMORY_PREF_EVENT, { detail: { enabled: 'yes' } }))).toBeNull();
    expect(readMemoryPrefEvent(new CustomEvent(MEMORY_PREF_EVENT, { detail: undefined }))).toBeNull();
    expect(readMemoryPrefEvent(new Event('click'))).toBeNull();
    // 订阅侧也不该被调用
    const bus = new EventTarget();
    const seen: boolean[] = [];
    subscribeMemoryPref((v) => seen.push(v), bus);
    bus.dispatchEvent(new CustomEvent(MEMORY_PREF_EVENT, { detail: { enabled: 1 } }));
    expect(seen).toEqual([]);
  });

  it('退订后不残留监听（离开设置页不漏监听器）', () => {
    const bus = new EventTarget();
    const spy = vi.fn();
    const off = subscribeMemoryPref(spy, bus);
    off();
    off(); // 重复退订不报错
    broadcastMemoryPref(true, bus);
    expect(spy).not.toHaveBeenCalled();
  });
});
