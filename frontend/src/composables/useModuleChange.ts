import { getCurrentScope, onScopeDispose } from 'vue';
import { useModuleStore, type ModuleChangePayload } from '@/store/modules/module';

/**
 * 模块开关 → 通知已挂载的界面重读（平台转向 STEP 3，2026-12-14）。
 *
 * useModuleStore 自己有 onChange + BroadcastChannel：同标签页开关、别的标签页开关都会走监听器。
 * 这里只做两件事——登记监听、所在作用域销毁时自动取消（组件卸载后不许再发请求）。
 * 回调原样拿到 store 的载荷（after = 补齐五键之后的状态，changed = 这次动了谁），要不要按模块挑着重读由调用方定。
 * 返回手动取消函数（作用域已销毁后再调一次也无害）；没有活动作用域时（比如在事件回调里临时登记）
 * 由调用方自己取消。
 */
export function useOnModuleChange(callback: (payload: ModuleChangePayload) => void): () => void {
  const moduleStore = useModuleStore();
  const off = moduleStore.onChange(callback);
  if (getCurrentScope()) {
    onScopeDispose(off);
  }
  return off;
}
