import { nextTick, reactive, ref, watch } from 'vue';
import type { AssistantUserPref, AssistantUserPrefSave } from '@/api/smartdock/assistant';
import { resolveScope, resolveStoreIdentity, type IdentityInput } from './assistantScope';
import {
  scopeKey,
  scopedAssistantKey,
  scopedPrefsKey,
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

const cache = new Map<string, AgentPrefs>();
const cellIdentity = new Map<string, { identity: ScopeIdentity; scope: ScopeKey }>();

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

function readCell(identity: ScopeIdentity, scope: ScopeKey): Partial<AgentPrefs> {
  try {
    const raw = localStorage.getItem(scopedPrefsKey(identity, scope));
    if (!raw) {
      return {};
    }
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

/** 同一作用域格共用一份 reactive；写入自动落盘（key 带 tenantId:userId:scope）。 */
export function getAgentPrefs(identityInput?: IdentityInput, scopeInput?: ScopeKey): AgentPrefs {
  const identity = resolveStoreIdentity(identityInput);
  const scope = resolveScope(scopeInput);
  const cell = scopeKey(identity, scope);
  cellIdentity.set(cell, { identity, scope });
  const hit = cache.get(cell);
  if (hit) {
    // 上次拉取失败过（pulled 已被清掉）：再进页面时补一次，不靠刷新整页
    if (scope === 'personal' && !pulled.has(cell)) void pullPrefs(cell, identity, scope, hit);
    // 上次推送失败过：同一格子再进页面时把当前值补推上去（换账号/作用域不串）
    flushPendingPush(cell, hit);
    return hit;
  }
  const prefs = reactive<AgentPrefs>({ ...DEFAULTS, ...readCell(identity, scope) });
  lastAnswerPref.set(cell, prefs.answerPreference ?? '');
  // detached scope：watch 不能挂在「首个调用它的组件」上——那个组件卸载后 watch 会停，
  // cache 里的这份 reactive 就成了哑对象（改了不落盘、不上云）。模块级 scope 与组件同生共死。
  syncScope.run(() => {
    watch(
      prefs,
      (v) => {
        try {
          localStorage.setItem(scopedPrefsKey(identity, scope), JSON.stringify(v));
        } catch {
          /* 存储不可用忽略；本次会话内仍生效 */
        }
        if (applyingRemote.has(cell)) {
          return; // 服务端赋回的值：不回推、不算本机改动
        }
        const nextAnswerPref = v.answerPreference ?? '';
        if (nextAnswerPref !== (lastAnswerPref.get(cell) ?? '')) {
          lastAnswerPref.set(cell, nextAnswerPref);
          answerPrefTouched.add(cell);
        }
        localEditSeq.set(cell, (localEditSeq.get(cell) ?? 0) + 1);
        // 批C Q8：改动防抖推账号层（断网时静默——localStorage 已存，下次改动或再次进页面时再推）
        // 服务端偏好接口目前只有用户维度（无 scope 维度），仅 personal 格与服务端同步，其余格纯本机隔离
        if (scope === 'personal' && identity.userId !== 'anon') {
          pushPrefs(v as AgentPrefs, cell, identity.userId);
        }
      },
      { deep: true }
    );
  });
  cache.set(cell, prefs);
  // 首次取到这个格子时拉一次服务端；拉不到就继续用本机（不打断使用）
  if (scope === 'personal') {
    void pullPrefs(cell, identity, scope, prefs);
    flushPendingPush(cell, prefs);
  }
  return prefs;
}

/* ===== 批C Q8（2026-11-15，2026-11-13 待办板已拍）：常规偏好（现八项）上账号 =====
   本机 localStorage 保留为离线兜底；登录用户额外与服务端同步：
   - 第一次取到某用户 → 异步拉一次；服务端没存过 → 把本机存量推上去（首次上云不丢设置）
   - 之后每次改动 800ms 防抖推服务端（其余七项全量覆盖，不合并——两台机器各改一半时以最后一次保存为准；
     这是板上写明的取舍：仅靠整份 PUT，不做逐字段合并/冲突检测）；回答偏好例外：只有本人本次改过
     （含显式清空）才带该字段，未改过时省略、由后端沿用库中原值——首屏拉取未完成/失败或陈旧标签页
     改别的开关时，不会把云端已填偏好顺手清空。
   - 从服务端赋回来的值不再反向推一次（applyingRemote 按格子记），避免自激回环
   匿名用户（未登录）只走 localStorage，不推服务端。 */
const SYNC_DELAY_MS = 800;
/** 模块级 detached scope：watch 不随调用组件卸载（否则 cache 里的 reactive 会变哑） */
const syncScope = effectScope(true);
const pulled = new Set<string>();
/** 正在应用服务端值的格子（按格子分桶：并发拉取时互不干扰） */
const applyingRemote = new Set<string>();
/** 每格一个防抖计时器：一格改动不会把另一格的待推送挤掉 */
const syncTimers = new Map<string, ReturnType<typeof setTimeout>>();
/** 本机改动计数（按格）：拉取在途时用户改了东西，回来的旧值不许覆盖 */
const localEditSeq = new Map<string, number>();
/** 推送失败后待补推的那一份（带格子与 userId，换账号/作用域不会串到别人名下） */
let pendingPush: { cell: string; userId: string; payload: AssistantUserPrefSave } | null = null;
/** 每格最多一条保存在途；在途时的新改动只留最近一份排队，等前一条结束再发（防旧请求后落库盖新值） */
const pushInFlight = new Set<string>();
const queuedPush = new Map<string, { userId: string; payload: AssistantUserPrefSave }>();
/** 每格回答偏好是否由用户改过（或本机非空存量待首次上云）：没改过时整份 PUT 省略该字段 */
const answerPrefTouched = new Set<string>();
/** 每格上次见到的回答偏好值：区分「改了回答偏好」与「只改了别的字段」 */
const lastAnswerPref = new Map<string, string>();

function toPayload(p: AgentPrefs, cell: string): AssistantUserPrefSave {
  const payload: AssistantUserPrefSave = {
    sendKey: p.sendKey,
    streamOutput: p.streamOutput,
    toolsOpen: p.toolsOpen,
    autoRetry: p.autoRetry,
    motion: p.motion,
    answerSize: p.answerSize,
    askAutoContinue: p.askAutoContinue
  };
  if (answerPrefTouched.has(cell)) {
    payload.answerPreference = (p.answerPreference ?? '').slice(0, 200);
  }
  return payload;
}

function sendPrefs(cell: string, userId: string, payload: AssistantUserPrefSave) {
  pushInFlight.add(cell);
  // 动态 import：本模块在 node 单测里也要能加载（静态 import 会把 axios/request 链一起拉进来）
  void import('@/api/smartdock/assistant')
    .then(({ saveAssistantUserPref }) => saveAssistantUserPref(payload))
    .then(() => {
      // 这次成功了：本人的待补推作废（同格更晚的请求在串行队列里，不会先失败再被这条误清）
      if (pendingPush?.cell === cell && pendingPush.userId === userId) {
        pendingPush = null;
      }
      // 带回答偏好保存成功且期间没有再改：后续改别的开关重新回到「省略该字段」
      const cur = (cache.get(cell)?.answerPreference ?? '').slice(0, 200);
      if (payload.answerPreference !== undefined && cur === payload.answerPreference) {
        answerPrefTouched.delete(cell);
      }
    })
    .catch(() => {
      // 断网 / 接口暂不可用（含动态 chunk 加载失败）：本机已存；记下来，下次进页面补推
      pendingPush = { cell, userId, payload };
    })
    .finally(() => {
      pushInFlight.delete(cell);
      const next = queuedPush.get(cell);
      if (next) {
        queuedPush.delete(cell);
        sendPrefs(cell, next.userId, next.payload);
      }
    });
}

function pushPrefs(p: AgentPrefs, cell: string, userId: string) {
  const prev = syncTimers.get(cell);
  if (prev) {
    clearTimeout(prev);
  }
  syncTimers.set(
    cell,
    setTimeout(() => {
      syncTimers.delete(cell);
      const payload = toPayload(p, cell);
      if (pushInFlight.has(cell)) {
        queuedPush.set(cell, { userId, payload });
        return;
      }
      sendPrefs(cell, userId, payload);
    }, SYNC_DELAY_MS)
  );
}

/** 同一格子再次进页面时，把上次没推成功的补上（payload 用当前值，比失败时那份更新） */
function flushPendingPush(cell: string, prefs: AgentPrefs) {
  if (!pendingPush || pendingPush.cell !== cell) {
    return;
  }
  const { userId } = pendingPush;
  pendingPush = null;
  pushPrefs(prefs, cell, userId);
}

async function pullPrefs(cell: string, identity: ScopeIdentity, scope: ScopeKey, prefs: AgentPrefs) {
  if (identity.userId === 'anon' || scope !== 'personal' || pulled.has(cell)) {
    return;
  }
  pulled.add(cell);
  const seq0 = localEditSeq.get(cell) ?? 0;
  try {
    const { getAssistantUserPref } = await import('@/api/smartdock/assistant');
    // 与 Composer 取构成数据同一套写法：拦截器可能已剥一层，两种形态都接住
    const raw = (await getAssistantUserPref()) as unknown as { data?: AssistantUserPref } | AssistantUserPref;
    const remote = (((raw as { data?: AssistantUserPref })?.data ?? raw) as AssistantUserPref);
    if (!remote.saved) {
      // 服务端还没有这人的行：把本机存量推上去（换设备前在这台机器设过的，第一次登录不丢）
      // 回答偏好本机为空就不带（后端落默认空串）；本机非空才显式带上，避免首次上云丢存量
      if ((prefs.answerPreference ?? '') !== '') {
        answerPrefTouched.add(cell);
      }
      pushPrefs(prefs, cell, identity.userId);
      return;
    }
    const sameCell = cellIdentity.get(cell)?.identity.userId === identity.userId;
    const remoteAnswerPref = remote.answerPreference ?? '';
    if ((localEditSeq.get(cell) ?? 0) !== seq0) {
      // 拉取在途时用户自己改过别的项：本地其它项优先，这次回来的旧值作废；
      // 但回答偏好若本次没动过，仍接住云端值（不回推），免得界面显示空串而云端其实有值
      if (sameCell && !answerPrefTouched.has(cell)) {
        applyingRemote.add(cell);
        lastAnswerPref.set(cell, remoteAnswerPref);
        try {
          prefs.answerPreference = remoteAnswerPref;
        } finally {
          await nextTick();
          applyingRemote.delete(cell);
        }
      }
      return;
    }
    // 作用域已切换 / 用户已切换：回来的旧值作废
    if (!sameCell) {
      return;
    }
    applyingRemote.add(cell);
    lastAnswerPref.set(cell, remoteAnswerPref);
    try {
      prefs.sendKey = remote.sendKey;
      prefs.streamOutput = remote.streamOutput;
      prefs.toolsOpen = remote.toolsOpen;
      prefs.autoRetry = remote.autoRetry;
      prefs.motion = remote.motion;
      prefs.answerSize = remote.answerSize;
      prefs.askAutoContinue = remote.askAutoContinue;
      prefs.answerPreference = remoteAnswerPref;
    } finally {
      // watch 默认 flush='pre'，回调在微任务里跑：同步块内撤闸等于没设过——
      // 必须等这一拍 watcher 真跑完再撤闸，否则每次拉取都会把刚拉到的值原样推回去。
      await nextTick();
      applyingRemote.delete(cell);
    }
  } catch {
    /* 拉不到就继续用本机；下次进页面会重试（pulled 已清掉，getAgentPrefs 命中缓存时补拉） */
    pulled.delete(cell);
  }
}
