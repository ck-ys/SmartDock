import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import {
  getModuleCatalog,
  type ModuleCatalog,
  type ModuleChange,
  type ModuleKey,
  type ModuleSwitchResult,
  type ModuleVo
} from '@/api/smartdock/module';

/**
 * 业务模块 store（工单 F1 §4）：只存目录与加载状态，不 import 路由 / 权限 store
 * （避免循环依赖）；刷新路由这类事由外面注册的 onChange 监听器做。
 */
export const MODULE_ORDER: ModuleKey[] = ['profile', 'billing', 'risk', 'mission', 'file_security'];

/** 关模块的顺序：先下游、后上游（文件安全 → 任务 → 风控 → 计费 → 画像） */
const CLOSE_SEQUENCE: ModuleKey[] = ['file_security', 'mission', 'risk', 'billing', 'profile'];

const CHANNEL_NAME = 'smartdock:module';

export interface ModuleChangePayload {
  after: Record<ModuleKey, boolean>;
  changed: ModuleChange[];
}

export type ModuleChangeListener = (payload: ModuleChangePayload) => void;

export const useModuleStore = defineStore('module', () => {
  const modules = ref<ModuleVo[]>([]);
  const catalog = ref<Omit<ModuleCatalog, 'modules'> | null>(null);
  const loaded = ref(false);
  const loading = ref(false);
  const error = ref(false);

  const listeners = new Set<ModuleChangeListener>();
  let inFlight: Promise<void> | null = null;
  let channel: BroadcastChannel | null = null;
  let channelReady = false;
  /** 每次 reset 自增；在飞的请求回来时对不上号就作废，不把上一个账号的目录回填进来 */
  let epoch = 0;

  const isEnabled = (key: ModuleKey): boolean => modules.value.some((m) => m.moduleKey === key && m.enabled);
  const enabledCount = computed(() => modules.value.filter((m) => m.enabled).length);
  const isAllClosed = computed(() => modules.value.length > 0 && modules.value.every((m) => !m.enabled));
  const entryPath = (key: ModuleKey): string => modules.value.find((m) => m.moduleKey === key)?.entryPath ?? '';
  const canEdit = computed(() => catalog.value?.canEdit === true);
  const restorePoint = computed(() => catalog.value?.restorePoint ?? null);

  /** 五个 key 固定补齐；缺的按 false（后端 after 理论上是完整五键，防御一下） */
  function normalizeAfter(after: Record<ModuleKey, boolean> | null | undefined): Record<ModuleKey, boolean> {
    const out = {} as Record<ModuleKey, boolean>;
    for (const key of MODULE_ORDER) out[key] = after?.[key] === true;
    return out;
  }

  /** 按新状态重算「现在能不能直接关」：开着的、且没有开着的依赖者才能关 */
  function recomputeBlocked() {
    const enabled = normalizeAfter(
      modules.value.reduce(
        (acc, m) => {
          acc[m.moduleKey] = m.enabled;
          return acc;
        },
        {} as Record<ModuleKey, boolean>
      )
    );
    const depsOf = new Map<ModuleKey, ModuleKey[]>();
    for (const m of modules.value) depsOf.set(m.moduleKey, [...(m.dependsOn || [])]);
    modules.value = modules.value.map((m) => {
      const blockers = CLOSE_SEQUENCE.filter((key) => key !== m.moduleKey && enabled[key] === true && (depsOf.get(key) || []).includes(m.moduleKey));
      return {
        ...m,
        canDisable: m.enabled ? blockers.length === 0 : false,
        disableBlockedBy: blockers
      };
    });
  }

  function applyEnabled(after: Record<ModuleKey, boolean> | null | undefined): Record<ModuleKey, boolean> {
    const normalized = normalizeAfter(after);
    modules.value = modules.value.map((m) => ({ ...m, enabled: normalized[m.moduleKey] === true }));
    recomputeBlocked();
    return normalized;
  }

  function ensureChannel(): BroadcastChannel | null {
    if (channelReady) return channel;
    channelReady = true;
    if (typeof BroadcastChannel === 'undefined') return null;
    try {
      channel = new BroadcastChannel(CHANNEL_NAME);
      // node 测试环境：不 unref 会把进程挂住
      (channel as unknown as { unref?: () => void }).unref?.();
      channel.onmessage = (event: MessageEvent) => {
        const after = (event?.data as { after?: Record<ModuleKey, boolean> })?.after;
        if (!after || typeof after !== 'object') return;
        // 还没登录 / 还没拿到目录：广播不落地，免得退出登录后被别的标签页灌状态
        if (!loaded.value) return;
        const normalized = applyEnabled(after);
        // 别的标签页改的：本地监听器也过一遍，但不再广播回去（防来回弹）
        for (const listener of [...listeners]) {
          try {
            listener({ after: normalized, changed: [] });
          } catch {
            /* 单个监听器失败不影响其它 */
          }
        }
      };
    } catch {
      channel = null;
    }
    return channel;
  }

  function notify(payload: ModuleChangePayload, broadcast = true) {
    for (const listener of [...listeners]) {
      try {
        listener(payload);
      } catch {
        /* 单个监听器失败不影响其它 */
      }
    }
    if (!broadcast) return;
    const ch = ensureChannel();
    try {
      ch?.postMessage({ after: payload.after });
    } catch {
      /* 广播失败不影响本地状态 */
    }
  }

  /** 单飞：并发调用共享同一个在飞请求；失败置 error，不抛 */
  async function fetch(force = false): Promise<void> {
    if (!force && loaded.value) return;
    if (inFlight) return inFlight;

    const myEpoch = epoch;
    loading.value = true;
    error.value = false;
    inFlight = (async () => {
      try {
        const res = await getModuleCatalog();
        if (myEpoch !== epoch) return; // 换人登录：上一个账号的目录作废
        const data = (res as unknown as { data?: ModuleCatalog })?.data;
        if (!data || !Array.isArray(data.modules)) {
          error.value = true;
          return;
        }
        modules.value = data.modules;
        const { modules: _ignored, ...rest } = data;
        catalog.value = rest;
        loaded.value = true;
      } catch {
        // 失败不抛：页面用 error 展示，并发调用不产生未处理 rejection
        if (myEpoch === epoch) error.value = true;
      } finally {
        if (myEpoch === epoch) {
          loading.value = false;
          inFlight = null;
        }
      }
    })();
    return inFlight;
  }

  /** 换人登录 / 退出登录：清掉目录状态；监听器与广播通道保留（permission.ts 的监听只挂一次） */
  function reset() {
    epoch += 1;
    modules.value = [];
    catalog.value = null;
    loaded.value = false;
    loading.value = false;
    error.value = false;
    inFlight = null;
  }

  /** 开关 / 组合 / 恢复成功后，把后端返回的 after 落到本地 */
  function applyResult(result: ModuleSwitchResult) {
    if (!result) return;
    const after = applyEnabled(result.after);
    if (catalog.value) {
      catalog.value = {
        ...catalog.value,
        restorePoint: result.restoreAvailable ? (result.restorePoint ?? null) : null
      };
    }
    notify({ after, changed: result.changed ?? [] });
  }

  /** 登记「模块状态变了」的监听器；返回取消函数 */
  function onChange(listener: ModuleChangeListener): () => void {
    listeners.add(listener);
    ensureChannel();
    return () => {
      listeners.delete(listener);
    };
  }

  return {
    modules,
    catalog,
    loaded,
    loading,
    error,
    isEnabled,
    enabledCount,
    isAllClosed,
    entryPath,
    canEdit,
    restorePoint,
    fetch,
    applyResult,
    onChange,
    reset
  };
});
