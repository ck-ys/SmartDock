import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { useSettingsStore } from '@/store/modules/settings';
import { syncRoutePalette, WORKBENCH_THEME_STORAGE_KEY } from '@/utils/theme';

/**
 * 2026-12-26 第二轮审查回修（两席各自独立点名同一条）：工作台主题在 store 里「存储 ↔ 内存 ↔ 页面」三条路径的行为。
 * - 恢复默认外观：清掉本机键的同时内存里的主题一起回默认——只清存储的话，不刷新直接回 /agent 仍按旧主题渲染；
 * - 从存储同步不写回：别的标签页清掉的键，不能被这个标签页又写回去；
 * - 没显式选过主题时，全局明暗一变就按迁移规则重算（与冷启动读出来的结果一致）；选过了不动。
 */
function installFakeDocument() {
  const attrs = new Map<string, string>();
  const classes = new Set<string>();
  const doc = {
    documentElement: {
      setAttribute: (k: string, v: unknown) => void attrs.set(k, String(v)),
      removeAttribute: (k: string) => void attrs.delete(k),
      getAttribute: (k: string) => attrs.get(k) ?? null,
      classList: {
        toggle: (name: string, force?: boolean) => {
          const on = force === undefined ? !classes.has(name) : !!force;
          if (on) classes.add(name);
          else classes.delete(name);
          return on;
        }
      },
      style: { removeProperty: (_name: string) => {} }
    }
  };
  return { attrs, classes, doc };
}

describe('settings store：工作台主题的恢复默认 / 存储同步 / 跟随全局重算', () => {
  const mem = new Map<string, string>();
  const storage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => void mem.set(k, String(v)),
    removeItem: (k: string) => void mem.delete(k),
    clear: () => mem.clear()
  };
  let attrs: Map<string, string> = new Map();
  let classes: Set<string> = new Set();

  /** 新建 store 并让路由状态停在 /agent（页面属性才会跟着主题走） */
  const boot = () => {
    setActivePinia(createPinia());
    const store = useSettingsStore();
    syncRoutePalette('/agent', 'zcode', store.workbenchTheme);
    return store;
  };

  beforeEach(() => {
    mem.clear();
    const fake = installFakeDocument();
    attrs = fake.attrs;
    classes = fake.classes;
    vi.stubGlobal('document', fake.doc);
    vi.stubGlobal('localStorage', storage);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('恢复默认外观：选了方案三 → 清掉本机键、内存与页面一起回原版 · 浅色（不刷新也生效）', () => {
    mem.set('app-theme-mode', 'light');
    const store = boot();
    store.setWorkbenchTheme('scheme-3');
    expect(attrs.get('data-ws-theme')).toBe('scheme-3');

    store.resetWorkbenchTheme();
    expect(mem.has(WORKBENCH_THEME_STORAGE_KEY)).toBe(false);
    expect(store.workbenchTheme).toBe('orig-light');
    expect(attrs.get('data-ws-theme')).toBe('orig-light');
    expect(classes.has('dark')).toBe(false);
  });

  it('恢复默认外观回到「没选过」：之后全局明暗是深色的老用户，默认就是迁过来的原版 · 深色', () => {
    mem.set('app-theme-mode', 'dark');
    const store = boot();
    store.setWorkbenchTheme('orig-light');
    store.resetWorkbenchTheme();
    expect(mem.has(WORKBENCH_THEME_STORAGE_KEY)).toBe(false);
    expect(store.workbenchTheme).toBe('orig-dark');
    expect(classes.has('dark')).toBe(true);
  });

  it('恢复默认外观不碰全局明暗：后台的明暗开关还是原样', () => {
    mem.set('app-theme-mode', 'dark');
    const store = boot();
    store.setWorkbenchTheme('scheme-1');
    store.resetWorkbenchTheme();
    expect(store.dark).toBe(true);
    expect(mem.get('app-theme-mode')).toBe('dark');
  });

  it('另一标签页清掉了主题键：这个标签页同步成默认，但不把键写回去', () => {
    mem.set('app-theme-mode', 'light');
    const store = boot();
    store.setWorkbenchTheme('scheme-3');
    expect(mem.get(WORKBENCH_THEME_STORAGE_KEY)).toBe('scheme-3');
    mem.delete(WORKBENCH_THEME_STORAGE_KEY);
    store.syncWorkbenchThemeFromStorage();
    expect(store.workbenchTheme).toBe('orig-light');
    expect(attrs.get('data-ws-theme')).toBe('orig-light');
    expect(mem.has(WORKBENCH_THEME_STORAGE_KEY)).toBe(false);
  });

  it('另一标签页选了别的主题：这个标签页跟着切，同样不改存储', () => {
    mem.set(WORKBENCH_THEME_STORAGE_KEY, 'scheme-1');
    const store = boot();
    mem.set(WORKBENCH_THEME_STORAGE_KEY, 'scheme-2');
    store.syncWorkbenchThemeFromStorage();
    expect(store.workbenchTheme).toBe('scheme-2');
    expect(attrs.get('data-ws-theme')).toBe('scheme-2');
    expect(mem.get(WORKBENCH_THEME_STORAGE_KEY)).toBe('scheme-2');
  });

  it('没显式选过主题：在后台切全局明暗，工作台主题按迁移规则跟着重算（不用刷新）', () => {
    const store = boot();
    expect(store.workbenchTheme).toBe('orig-light');
    store.setDark(true);
    expect(store.workbenchTheme).toBe('orig-dark');
    expect(classes.has('dark')).toBe(true);
    store.setDark(false);
    expect(store.workbenchTheme).toBe('orig-light');
    expect(classes.has('dark')).toBe(false);
    // 重算不落存储：仍然是「没选过」
    expect(mem.has(WORKBENCH_THEME_STORAGE_KEY)).toBe(false);
  });

  it('显式选过主题：切全局明暗不动工作台主题', () => {
    const store = boot();
    store.setWorkbenchTheme('scheme-2');
    store.setDark(true);
    expect(store.workbenchTheme).toBe('scheme-2');
    expect(classes.has('dark')).toBe(false);
    store.setDark(false);
    expect(store.workbenchTheme).toBe('scheme-2');
  });

  it('别的标签页改了全局明暗（storage 事件）：没选过主题时这边也重算', () => {
    // node 环境没有 window：建 store 前先装一个只记事件监听的假 window，拿到真实的 storage 监听函数再手动触发
    const handlers: Record<string, (e: { key: string }) => void> = {};
    vi.stubGlobal('window', { addEventListener: (type: string, fn: (e: { key: string }) => void) => void (handlers[type] = fn) });
    const store = boot();
    expect(typeof handlers.storage).toBe('function');
    mem.set('app-theme-mode', 'dark');
    handlers.storage({ key: 'app-theme-mode' });
    expect(store.dark).toBe(true);
    expect(store.workbenchTheme).toBe('orig-dark');
    // 选过主题的标签页收到同一事件：全局明暗变了，工作台主题不动
    store.setWorkbenchTheme('scheme-1');
    mem.set('app-theme-mode', 'light');
    handlers.storage({ key: 'app-theme-mode' });
    expect(store.dark).toBe(false);
    expect(store.workbenchTheme).toBe('scheme-1');
  });
});
