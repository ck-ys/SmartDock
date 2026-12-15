/**
 * 「模块未开启」事件总线（工单 F1 §3.5）：全站只有一个入口。
 * request.ts 识别到 403 MODULE_DISABLED 后 emit，Host.vue 在当前内容区淡入内联空态。
 * 同一个「模块 + 页面」2 秒内只发一次：一页里几个接口一起失败时不叠一摞事件。
 * 去重要带上页面（主审补，2026-12-14）：Host 一换路由就收起，若只按模块去重，
 * 用户 2 秒内换到同模块的另一个页面、那页的接口也失败，事件被吞掉——新页面就是一片空白、没有任何说明。
 */
export interface ModuleDisabledEvent {
  moduleKey: string;
  /** 出错接口的地址（只给人看，不参与去重） */
  path: string;
  /** 出错时所在的页面（路由 fullPath）；去重按「模块 + 页面」算 */
  page?: string;
}

export type ModuleDisabledListener = (event: ModuleDisabledEvent) => void;

const THROTTLE_MS = 2000;

const listeners = new Set<ModuleDisabledListener>();
const lastEmitAt = new Map<string, number>();

/** 登记监听器；返回取消函数 */
export function onModuleDisabled(listener: ModuleDisabledListener): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** 广播「这个模块没开」；同一个「模块 + 页面」2 秒内只发一次 */
export function emitModuleDisabled(event: ModuleDisabledEvent): void {
  const key = throttleKey(event);
  const now = Date.now();
  const last = lastEmitAt.get(key) ?? 0;
  if (now - last < THROTTLE_MS) return;
  lastEmitAt.set(key, now);
  for (const listener of [...listeners]) {
    try {
      listener({ moduleKey: String(event?.moduleKey ?? ''), path: String(event?.path ?? ''), page: event?.page });
    } catch {
      /* 单个监听器失败不影响其它 */
    }
  }
}

function throttleKey(event: ModuleDisabledEvent | undefined | null): string {
  return `${String(event?.moduleKey ?? '')}\n${String(event?.page ?? '')}`;
}
