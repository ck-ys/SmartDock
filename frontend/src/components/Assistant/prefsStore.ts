import { effectScope, reactive, ref, watch } from 'vue';
import type { AssistantUserPref, AssistantUserPrefSave } from '@/api/smartdock/assistant';
import { identityFromUser, resolveScope, resolveStoreIdentity, type IdentityInput } from './assistantScope';
import {
  getActiveIdentity,
  getActiveScope,
  scopeKey,
  scopedAssistantKey,
  scopedPrefsKey,
  subscribeScopeChange,
  type ScopeIdentity,
  type ScopeKey
} from '@/utils/scopeContext';

/** 常规 · 聊天行为（2026-12-25 起八项：原 C 七行 + 回答偏好）：按 tenantId:userId:scope 分格 localStorage，改完立即生效。 */
export type SendKey = 'enter' | 'ctrl-enter';
/** 动效强度：跟随系统 / 始终标准 / 始终减弱 */
export type MotionLevel = 'system' | 'full' | 'reduced';
export type AnswerSize = 'standard' | 'large';

export interface AgentPrefs {
  /** Enter 发送 / Ctrl+Enter 发送（Shift+Enter 始终换行） */
  sendKey: SendKey;
  /** 边生成边显示；关=等这一轮结束一次性出 */
  streamOutput: boolean;
  /** 工具调用/过程明细默认展开 */
  toolsOpen: boolean;
  /** 失败时自动重试（最多 1 次） */
  autoRetry: boolean;
  /** 动效强度：跟随系统 / 减弱 */
  motion: MotionLevel;
  /** 回答字号：标准 / 大 */
  answerSize: AnswerSize;
  /** 提问自动继续：5 分钟没答就继续（关=一直等） */
  askAutoContinue: boolean;
  /** 回答偏好（2026-12-25 顺手必修 6）：主助手回答风格/格式，最多 200 字；空=默认风格 */
  answerPreference: string;
}

/** 「上次使用时间」键：按作用域格分开——全局键会让甲看到乙的使用时间（E-10）。 */
export function lastUseKey(identity?: IdentityInput, scope?: ScopeKey): string {
  return scopedAssistantKey('lastUse', resolveStoreIdentity(identity), resolveScope(scope));
}

const DEFAULTS: AgentPrefs = {
  sendKey: 'enter',
  streamOutput: true,
  toolsOpen: false,
  autoRetry: true,
  motion: 'system',
  answerSize: 'standard',
  askAutoContinue: true,
  answerPreference: ''
};

/* 跟随系统：只在「跟随系统」档生效；系统偏好变了要当场翻转，不做成读取时一次性算死。 */
const mql =
  typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(prefers-reduced-motion: reduce)')
    : null;
export const systemReducedMotion = ref(!!mql?.matches);
mql?.addEventListener?.('change', (e) => {
  systemReducedMotion.value = e.matches;
});

/** 当前是否该走「减弱」：减弱档恒真；跟随系统看 OS；标准档恒假。 */
export function motionReduced(prefs: AgentPrefs): boolean {
  return prefs.motion === 'reduced' || (prefs.motion === 'system' && systemReducedMotion.value);
}

const fields = Object.keys(DEFAULTS) as (keyof AgentPrefs)[];
const syncScope = effectScope(true);
const cells = new Map<string, ReturnType<typeof createCell>>();
const syncByPrefs = new WeakMap<AgentPrefs, { pending: boolean; busy: boolean; retry: () => void }>();

function readLocal(key: string) {
  try {
    return JSON.parse(localStorage.getItem(key) || 'null');
  } catch {
    return null;
  }
}

/** 发送键单独标记。即使尚未到防抖时间，刷新后也能分清本机新选择与已同步的旧缓存。 */
interface PendingKey {
  id: string;
  value: SendKey;
  failed?: boolean;
  needsInitial?: boolean;
}
function readPending(key: string): PendingKey | null {
  const saved = readLocal(key);
  return typeof saved?.id === 'string' && (saved.value === 'enter' || saved.value === 'ctrl-enter') ? saved : null;
}

function createCell(identity: ScopeIdentity, scope: ScopeKey) {
  const key = scopedPrefsKey(identity, scope);
  const pendingKey = `${key}:sendKey`;
  const personal = scope === 'personal' && identity.userId !== 'anon';
  const prefs = reactive<AgentPrefs>({ ...DEFAULTS });
  const local = readLocal(key);
  for (const field of fields) {
    if (typeof local?.[field] === typeof DEFAULTS[field]) Object.assign(prefs, { [field]: local[field] });
  }
  if (prefs.sendKey !== 'ctrl-enter') prefs.sendKey = 'enter';
  let pending = personal ? readPending(pendingKey) : null;
  if (pending) prefs.sendKey = pending.value;
  const sync = reactive({ pending: !!pending, busy: false, retry });
  syncByPrefs.set(prefs, sync);

  let applying = false;
  let pulled = false;
  let generation = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;
  // 空缓存首读前尚不确定是否缺行。本页可以直接提交新改动，刷新后有了缓存则要先核实。
  let needsInitial = local ? pending?.needsInitial ?? true : undefined;
  let initial: AgentPrefs | undefined;
  let dirty: Partial<AgentPrefs> = {};
  let failed: Partial<AgentPrefs> = {};
  let sending = false;
  let queued = false;
  let volatile = false;
  let peerTimeout: ReturnType<typeof setTimeout> | undefined;
  // 记录拉取期间动过的字段，包括已先于 GET 完成的保存。
  const touched = new Set<keyof AgentPrefs>();

  function persist(values: Partial<AgentPrefs>) {
    try {
      // 只合入本次变动，保留另一标签刚保存的其他字段。
      localStorage.setItem(key, JSON.stringify({ ...readLocal(key), ...values }));
    } catch {
      /* 禁用存储时本次会话仍生效 */
    }
  }

  function apply(values: Partial<AgentPrefs>) {
    applying = true;
    try {
      Object.assign(prefs, values);
    } finally {
      applying = false;
    }
  }

  // detached watch 不随首次调用组件卸载。同步快照保证赋回远端值时不回推，也不会漏掉同一拍的手动修改。
  syncScope.run(() => watch(() => ({ ...prefs }), (next, prev) => {
    if (applying) return;
    const changes: Partial<AgentPrefs> = {};
    for (const field of fields) {
      if (prev[field] === next[field]) continue;
      Object.assign(changes, { [field]: next[field] });
      touched.add(field);
    }
    persist(changes);
    if (!personal) return;
    Object.assign(dirty, changes);
    if (changes.sendKey) markPending({ id: `${Date.now()}-${Math.random()}`, value: changes.sendKey });
    schedule();
  }, { flush: 'sync' }));

  function schedule() {
    clearTimeout(timer);
    timer = setTimeout(() => {
      timer = undefined;
      void flush();
    }, 800);
  }

  // 在动态加载、排队、跨标签等待之后重新核对当前请求会使用的身份。
  async function current(version: number) {
    if (version !== generation || getActiveScope() !== scope) return false;
    const active = getActiveIdentity();
    if (active.userId && scopedPrefsKey(active, scope) !== key) return false;
    if (typeof window === 'undefined') return true;
    const [{ useUserStore }, { getToken }] = await Promise.all([import('@/store/modules/user'), import('@/utils/auth')]);
    const user = useUserStore();
    // 偏好接口以登录租户为准。管理员临时选中其他单位时，只在该单位的本机格保留选择。
    return version === generation && getActiveScope() === scope && !!user.token && user.token === getToken()
      && String(user.tenantId ?? '') === identity.tenantId && scopedPrefsKey(identityFromUser(user), scope) === key;
  }

  function isLatest(edit: PendingKey) {
    return pending?.id === edit.id && (volatile || readPending(pendingKey)?.id === edit.id);
  }

  function markPending(edit: PendingKey) {
    clearTimeout(peerTimeout);
    pending = { ...edit, needsInitial: needsInitial !== false };
    sync.pending = true;
    sync.busy = !edit.failed;
    try {
      localStorage.setItem(pendingKey, JSON.stringify(pending));
      volatile = false;
    } catch {
      volatile = true;
    }
  }

  function retry() {
    if (!pending || sync.busy || !isLatest(pending)) return;
    touched.add('sendKey');
    dirty.sendKey = pending.value;
    markPending({ id: pending.id, value: pending.value });
    void flush(true);
  }

  // 有待迁移的旧缓存时，等首次查询确认是否缺行，再决定是否先回填。
  let firstRead: Promise<void> | undefined;
  async function flush(onlyKey = false) {
    if (sending) {
      queued = true;
      return;
    }
    sending = true;
    const version = generation;
    const edit = dirty.sendKey ? pending : null;
    const changes: Partial<AgentPrefs> = onlyKey ? {} : dirty;
    if (!onlyKey) dirty = {};
    delete dirty.sendKey;
    delete changes.sendKey;
    for (const field of fields) {
      if (field in changes) delete failed[field];
    }
    if (changes.answerPreference !== undefined) changes.answerPreference = changes.answerPreference.slice(0, 200);
    const reading = firstRead;
    // 每次只记本次失败的字段，避免发送键失败让已成功的字号在下一次打开设置时重发。
    async function save(data: AssistantUserPrefSave, selection?: PendingKey) {
      try {
        const { saveAssistantUserPref } = await import('@/api/smartdock/assistant');
        if (!(await current(version)) || (selection && !isLatest(selection))) return false;
        await saveAssistantUserPref(data);
        return true;
      } catch {
        if (version === generation && !selection) {
          if (data.writeMode === 'initial') pulled = false;
          failed = { ...failed, ...changes };
        }
        return false;
      }
    }
    try {
      if (reading) await reading;
      if (version !== generation) return;
      if (needsInitial && !initial && !pulled) await pull();
      if (version !== generation) return;
      if (needsInitial && !initial) {
        failed = { ...failed, ...changes };
        return;
      }
      if (initial) {
        const data: AssistantUserPrefSave = { ...initial, writeMode: 'initial' };
        if (data.answerPreference) data.answerPreference = data.answerPreference.slice(0, 200);
        else delete data.answerPreference;
        // 首次写入失败时保留快照。单字段请求不能抢先按缺省值创建记录。
        if (!(await save(data)) || version !== generation) return;
        needsInitial = false;
        initial = undefined;
      }
      if (Object.keys(changes).length) await save({ writeMode: 'patch', ...changes });
      if (!edit) return;
      const write = async () => {
        const ok = await save({ writeMode: 'patch', sendKey: edit.value }, edit);
        if (!ok || version !== generation || !isLatest(edit)) return;
        if (!volatile) localStorage.removeItem(pendingKey);
        pending = null;
        sync.pending = false;
      };
      // 同源标签按格串行。没有 Web Locks 的浏览器仍在发送和确认时核对最新标记。
      if (typeof navigator !== 'undefined' && navigator.locks) await navigator.locks.request(key, write);
      else await write();
    } catch {
      /* 锁或本机存储不可用，保留尚未确认的选择供本人重试。 */
    } finally {
      sending = false;
      if (edit && version === generation) {
        if (isLatest(edit)) markPending({ ...edit, failed: true });
        else if (!pending || edit.id === pending.id) sync.busy = false;
      }
      if (queued) {
        queued = false;
        void flush();
      }
    }
  }

  async function pull() {
    const version = generation;
    const snapshot = { ...prefs };
    const previous = readLocal(key);
    pulled = true;
    try {
      const { getAssistantUserPref } = await import('@/api/smartdock/assistant');
      if (!(await current(version))) return;
      const raw = (await getAssistantUserPref()) as unknown as { data?: AssistantUserPref } & AssistantUserPref;
      if (!(await current(version))) return;
      const remote = raw.data ?? raw;
      needsInitial = !remote.saved;
      if (!remote.saved) {
        // 重开时仍待本人重试的按键，不随其他字段的首次回填写回。
        initial = pending ? { ...snapshot, sendKey: DEFAULTS.sendKey } : snapshot;
        if (!pending || dirty.sendKey) schedule();
        return;
      }
      initial = undefined;
      const latest = readLocal(key);
      const values: Partial<AgentPrefs> = {};
      for (const field of fields) {
        if (touched.has(field) || (field === 'sendKey' && pending)) continue;
        if (latest?.[field] !== previous?.[field]) continue;
        Object.assign(values, { [field]: remote[field] ?? DEFAULTS[field] });
      }
      apply(values);
      persist(values);
    } catch {
      if (version === generation) pulled = false;
    }
  }

  function enter() {
    if (!personal) return;
    if (!pulled) {
      const reading = pull();
      firstRead = needsInitial ? reading : undefined;
    }
    if (Object.keys(failed).length) {
      dirty = { ...failed, ...dirty };
      failed = {};
      schedule();
    }
  }

  function cancel(clear: boolean) {
    generation++;
    clearTimeout(timer);
    queued = pulled = sync.busy = false;
    initial = firstRead = undefined;
    failed = clear ? {} : { ...failed, ...dirty };
    // 发送键由本人核对后重试，切回时仅自动补交其他尚未送出的改动。
    delete failed.sendKey;
    dirty = {};
    touched.clear();
    for (const field of fields) if (field in failed) touched.add(field);
    if (clear) {
      pending = null;
      sync.pending = false;
      apply(DEFAULTS);
    }
  }

  function onStorage(changed: string | null) {
    if (!changed || (changed === key && !readLocal(key))) {
      cancel(true);
    } else if (changed === pendingKey) {
      const incoming = readPending(pendingKey);
      if (incoming && incoming.id === pending?.id && incoming.failed === pending.failed) return;
      clearTimeout(peerTimeout);
      pending = incoming;
      volatile = false;
      sync.pending = !!pending;
      sync.busy = !!pending && !pending.failed;
      // 另一页仍在防抖或请求中。若它被关闭，超过请求超时后可在本页重试。
      if (sync.busy) peerTimeout = setTimeout(() => (sync.busy = false), 55000);
      delete dirty.sendKey;
      touched.add('sendKey');
      const value = pending?.value ?? readLocal(key)?.sendKey;
      if (value === 'enter' || value === 'ctrl-enter') apply({ sendKey: value });
    }
  }
  return { prefs, enter, cancel, onStorage };
}

subscribeScopeChange(event => {
  const active = scopeKey(event.identity, event.to);
  for (const [id, cell] of cells) {
    if (id !== active) cell.cancel(event.reason === 'reset' || (event.mode === 'clear' && id === scopeKey(event.identity, event.from)));
  }
});
if (typeof window !== 'undefined') {
  window.addEventListener('storage', event => {
    if (!event.key || event.key.startsWith('smartdock-agent-prefs:')) {
      for (const cell of cells.values()) cell.onStorage(event.key);
    }
  });
}

export function clearPrefSync(identity: ScopeIdentity, scope: ScopeKey) {
  cells.get(scopeKey(identity, scope))?.cancel(true);
}

export function sendKeySync(prefs: AgentPrefs) {
  return syncByPrefs.get(prefs)!;
}

/** 同一作用域格共用一份 reactive；仅本人的个人格与服务端同步。 */
export function getAgentPrefs(identityInput?: IdentityInput, scopeInput?: ScopeKey): AgentPrefs {
  const identity = resolveStoreIdentity(identityInput);
  const scope = resolveScope(scopeInput);
  const id = scopeKey(identity, scope);
  let cell = cells.get(id);
  if (!cell) {
    cell = createCell(identity, scope);
    cells.set(id, cell);
  }
  cell.enter();
  return cell.prefs;
}
