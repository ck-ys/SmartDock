import { beforeEach, describe, expect, it, vi } from 'vitest';
import { effectScope } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ModuleKey, ModuleSwitchResult } from '@/api/smartdock/module';
import { useModuleStore } from '@/store/modules/module';
import { useOnModuleChange } from './useModuleChange';

// node 测试环境没有 window：把 store 依赖的接口模块整块替掉，不经过 axios / request.ts
vi.mock('@/api/smartdock/module', () => ({ getModuleCatalog: vi.fn() }));

/**
 * 模块开关 → 通知已挂载的界面重读（平台转向 STEP 3，2026-12-14）。
 *
 * useModuleStore 自己有 onChange + BroadcastChannel：同标签页开关、别的标签页开关都会走监听器。
 * 这个组合式函数只做两件事——登记监听、所在作用域销毁时自动取消（组件卸载后不许再发请求）。
 */

const AFTER_ALL_ON: Record<ModuleKey, boolean> = { profile: true, billing: true, risk: true, mission: true, file_security: true };

function result(after: Partial<Record<ModuleKey, boolean>>): ModuleSwitchResult {
  return { after: { ...AFTER_ALL_ON, ...after }, changed: [] };
}

describe('useOnModuleChange', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
  });

  it('模块开关一次，回调被叫一次（同标签页 applyResult）', () => {
    const spy = vi.fn();
    useOnModuleChange(spy);
    const store = useModuleStore();
    store.applyResult(result({ mission: false }));
    expect(spy).toHaveBeenCalledTimes(1);
    store.applyResult(result({ mission: true }));
    expect(spy).toHaveBeenCalledTimes(2);
  });

  it('作用域销毁后不再回调（组件卸载后不许再重读）', () => {
    const spy = vi.fn();
    const scope = effectScope();
    const off = scope.run(() => useOnModuleChange(spy))!;
    scope.stop();
    useModuleStore().applyResult(result({ profile: false }));
    expect(spy).not.toHaveBeenCalled();
    off();
  });

  it('手动取消后不再回调', () => {
    const spy = vi.fn();
    const off = useOnModuleChange(spy);
    off();
    useModuleStore().applyResult(result({ profile: false }));
    expect(spy).not.toHaveBeenCalled();
  });

  it('回调拿到的是补齐五键的 after（缺的键按 false）——和本地开关是同一段归一化', () => {
    const spy = vi.fn();
    useOnModuleChange(spy);
    // 只传一个键：store 会把其余四键补成 false 再通知
    useModuleStore().applyResult({ after: { profile: false } as Record<ModuleKey, boolean>, changed: [] });
    expect(spy).toHaveBeenCalledWith({ after: { profile: false, billing: false, risk: false, mission: false, file_security: false }, changed: [] });
  });
});
