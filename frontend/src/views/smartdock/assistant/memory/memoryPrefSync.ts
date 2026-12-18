/**
 * 记忆开关「记住我的偏好」的两处开关同步（P2-08）。
 *
 * 真相源只有一个：服务端。设置页里同一个开关出现两处——上方概览卡（settings.vue）与下方记忆页（memory/index.vue），
 * 以前各存各的、各拉各的，一边关了另一边还显示开着。现在任一边保存成功就广播一次，另一边跟着变；
 * 事件只带服务端返回的布尔值，不带别的状态。用 window 事件是为了两个页面互不 import（记忆页还被旧后台单独用）。
 */

export const MEMORY_PREF_EVENT = 'assistant:memory-pref-changed';

type Bus = Pick<EventTarget, 'addEventListener' | 'removeEventListener' | 'dispatchEvent'>;

/** 保存成功后调用：enabled 用服务端返回值 */
export function broadcastMemoryPref(enabled: boolean, bus: Bus = window): void {
  bus.dispatchEvent(new CustomEvent(MEMORY_PREF_EVENT, { detail: { enabled } }));
}

/** 从事件里取 enabled；不是布尔的 detail 一律返回 null（不让坏事件把开关打乱） */
export function readMemoryPrefEvent(e: Event): boolean | null {
  const detail = (e as CustomEvent<{ enabled?: unknown }>).detail;
  return detail && typeof detail.enabled === 'boolean' ? detail.enabled : null;
}

/** 订阅另一边的开关变化；返回退订函数（离开页面时调） */
export function subscribeMemoryPref(handler: (enabled: boolean) => void, bus: Bus = window): () => void {
  const listener = (e: Event) => {
    const enabled = readMemoryPrefEvent(e);
    if (enabled !== null) handler(enabled);
  };
  bus.addEventListener(MEMORY_PREF_EVENT, listener);
  return () => bus.removeEventListener(MEMORY_PREF_EVENT, listener);
}
