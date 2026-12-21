/**
 * 记忆数据变更广播（2026-12-21）。
 *
 * 背景：设置页上方「长期记忆」概览条（settings.vue 的 loadMemoryPanel）与下方内嵌的记忆页（memory/index.vue）
 * 各自拉一份概览。在记忆页里编辑 / 删除 / 撤销自动记下 / 清空 / 应用整理之后，记忆页自己的体检条刷新了，
 * 上方概览条却还停在旧数字（2026-12-21 真机端到端拍到的：下面 5 条、上面还写 6 条）。
 * 事件只当「变了，自己去拉」的信号，不带任何数据；用 window 事件是为了两个页面互不 import（旧后台也单独用记忆页）。
 */

export const MEMORY_CHANGED_EVENT = 'assistant:memory-changed';

type Bus = Pick<EventTarget, 'addEventListener' | 'removeEventListener' | 'dispatchEvent'>;

/** 记忆数据保存 / 删除 / 撤销 / 清空 / 应用整理成功之后调用 */
export function broadcastMemoryChanged(bus: Bus = window): void {
  bus.dispatchEvent(new CustomEvent(MEMORY_CHANGED_EVENT));
}

/** 订阅记忆变更；返回退订函数（离开页面时调） */
export function subscribeMemoryChanged(handler: () => void, bus: Bus = window): () => void {
  const listener = () => handler();
  bus.addEventListener(MEMORY_CHANGED_EVENT, listener);
  return () => bus.removeEventListener(MEMORY_CHANGED_EVENT, listener);
}
