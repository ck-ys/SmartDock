/**
 * 子智能体工作台状态与纯函数（WP-E）。
 *
 * 契约（2026-12-19 子智能体批，与后端 /assistant/subagent 运行/目录/事件接口一致）：
 * - 目录按 parentThreadId 分线程管理，running / ended 分开，ended 每页 20；
 * - 事件按 seq 合并去重，增量拉取（afterSeq）；
 * - 打开的只读子会话页签列表在本 store 里；失效 / 已删 run 的页签由 pruneDeadTabs 剪枝；
 * - 全部纯函数可单测；状态对象不依赖浏览器，轮询由 useSubagentPolling 注入。
 */
import { reactive } from 'vue';
import type {
  DirectoryVo,
  EventVo,
  RunVo,
  SubagentDiffRow,
  SubagentDispatchArgs,
  SubagentDispatchResult,
  SubagentEditedFile,
  SubagentEventsResponse,
  SubagentTimelineItem,
  SubagentTodoStatus,
  SubagentTodoView,
  SubagentTone,
  SubagentDotKind
} from './subagentTypes';

export type { DirectoryVo, EventVo, RunVo };

export type SubagentAnyStatus =
  | 'running'
  | 'waiting'
  | 'blocked'
  | 'completed'
  | 'failed'
  | 'cancelled'
  | 'lost';

const STATUS_LABEL: Record<string, string> = {
  running: '运行中',
  waiting: '等待中',
  blocked: '已阻塞',
  completed: '已完成',
  failed: '失败',
  cancelled: '已取消',
  lost: '已丢失'
};

const ACTIVE_STATUSES = new Set(['running', 'waiting', 'blocked']);
const TERMINAL_STATUSES = new Set(['completed', 'failed', 'cancelled', 'lost']);

export function statusLabel(status: string | null | undefined): string {
  return STATUS_LABEL[String(status ?? '')] ?? '未知';
}

export function isActiveStatus(status: string | null | undefined): boolean {
  return ACTIVE_STATUSES.has(String(status ?? ''));
}

export function isTerminalStatus(status: string | null | undefined): boolean {
  return TERMINAL_STATUSES.has(String(status ?? ''));
}

/** 只有活跃态（运行中 / 等待中 / 已阻塞）能停止；终态不可再迁 */
export function canStopRun(run: Pick<RunVo, 'status'> | null | undefined): boolean {
  return !!run && isActiveStatus(run.status);
}

/** 状态点档位：运行中蓝点 / 完成✓ / 失败红点 / 等待（含阻塞）灰点 / 取消丢失灰点 */
export function statusDotKind(status: string | null | undefined): SubagentDotKind {
  switch (String(status ?? '')) {
    case 'running':
      return 'run';
    case 'completed':
      return 'done';
    case 'failed':
      return 'fail';
    case 'waiting':
    case 'blocked':
      return 'wait';
    default:
      return 'off';
  }
}

const TONES: Record<SubagentTone, { words: string[]; rgb: [number, number, number] }> = {
  blue: { words: ['蓝', 'blue'], rgb: [47, 95, 208] },
  green: { words: ['绿', 'green'], rgb: [46, 157, 91] },
  orange: { words: ['橙', 'orange'], rgb: [217, 119, 6] },
  purple: { words: ['紫', 'purple'], rgb: [124, 92, 196] },
  cyan: { words: ['青', 'cyan'], rgb: [8, 145, 178] }
};

/** 头像色 5 档：中文色名 / 英文色名 / 十六进制色值都归一到已知档；未知回蓝 */
export function subagentTone(color: string | null | undefined): SubagentTone {
  const raw = String(color ?? '').trim().toLowerCase();
  if (!raw) {
    return 'blue';
  }
  for (const tone of Object.keys(TONES) as SubagentTone[]) {
    if (TONES[tone].words.some((w) => raw === w || raw.includes(w))) {
      return tone;
    }
  }
  const hex = raw.match(/^#([0-9a-f]{3}|[0-9a-f]{6})$/);
  if (hex) {
    const h = hex[1].length === 3 ? hex[1].split('').map((c) => c + c).join('') : hex[1];
    const rgb: [number, number, number] = [
      parseInt(h.slice(0, 2), 16),
      parseInt(h.slice(2, 4), 16),
      parseInt(h.slice(4, 6), 16)
    ];
    let best: SubagentTone = 'blue';
    let bestDist = Number.POSITIVE_INFINITY;
    for (const tone of Object.keys(TONES) as SubagentTone[]) {
      const p = TONES[tone].rgb;
      const d = (p[0] - rgb[0]) ** 2 + (p[1] - rgb[1]) ** 2 + (p[2] - rgb[2]) ** 2;
      if (d < bestDist) {
        bestDist = d;
        best = tone;
      }
    }
    return best;
  }
  return 'blue';
}

/** 时间字段可能是毫秒数或 ISO 字符串；解析不了回 0 */
export function timeMs(value: string | number | null | undefined): number {
  if (typeof value === 'number') {
    return Number.isFinite(value) ? value : 0;
  }
  if (typeof value === 'string' && value.trim()) {
    const direct = Number(value);
    if (Number.isFinite(direct) && /^\d+$/.test(value.trim())) {
      return direct;
    }
    const parsed = Date.parse(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

/** 耗时人话：0 秒 / 42 秒 / 1 分 5 秒 / 1 小时 2 分 */
export function formatElapsed(ms: number | null | undefined): string {
  if (typeof ms !== 'number' || !Number.isFinite(ms) || ms <= 0) {
    return '0 秒';
  }
  const total = Math.floor(ms / 1000);
  if (total < 60) {
    return `${total} 秒`;
  }
  const mins = Math.floor(total / 60);
  if (mins < 60) {
    const s = total % 60;
    return s > 0 ? `${mins} 分 ${s} 秒` : `${mins} 分`;
  }
  const hours = Math.floor(mins / 60);
  const m = mins % 60;
  return m > 0 ? `${hours} 小时 ${m} 分` : `${hours} 小时`;
}

/** 秒级时钟用的紧凑文本（详情行右侧显示 42 秒 等，与 formatElapsed 同源） */
export function formatElapsedShort(ms: number | null | undefined): string {
  return formatElapsed(ms);
}

/** 运行中按 now - startedAt；终态优先 elapsedMs，其次 endedAt - startedAt；缺时间字段回 0 */
export function runElapsedMs(run: Pick<RunVo, 'status' | 'startedAt' | 'endedAt' | 'elapsedMs'>, now: number): number {
  const started = timeMs(run.startedAt);
  if (isActiveStatus(run.status)) {
    return started > 0 && Number.isFinite(now) ? Math.max(0, now - started) : 0;
  }
  if (typeof run.elapsedMs === 'number' && run.elapsedMs > 0) {
    return run.elapsedMs;
  }
  const ended = timeMs(run.endedAt);
  if (started > 0 && ended > 0) {
    return Math.max(0, ended - started);
  }
  return 0;
}

function cleanLine(value: unknown): string {
  return typeof value === 'string' ? value.replace(/\s+/g, ' ').trim() : '';
}

/** 摘要行 / 目录行摘要：按状态选字段并压成单行 */
export function runSummaryText(run: Pick<RunVo, 'status' | 'latestAction' | 'taskText' | 'resultSummary' | 'errorMessage'>): string {
  const latest = cleanLine(run.latestAction);
  const task = cleanLine(run.taskText);
  const result = cleanLine(run.resultSummary);
  const error = cleanLine(run.errorMessage);
  switch (run.status) {
    case 'running':
    case 'waiting':
    case 'blocked':
      return latest || task;
    case 'completed':
      return result || latest || task;
    case 'failed':
      return error || result || latest || task;
    case 'cancelled':
      return latest || result || task || error;
    case 'lost':
      return latest || error || result || task;
    default:
      return latest || task;
  }
}

/** 合并 run 列表：按 runId 更新（新覆盖旧、字段合并），保留已有顺序并追加新项 */
export function mergeRuns(base: RunVo[], incoming: RunVo[]): RunVo[] {
  const out = base.map((r) => ({ ...r }));
  const index = new Map<string, number>();
  out.forEach((r, i) => index.set(r.runId, i));
  for (const r of incoming ?? []) {
    if (!r || !r.runId) {
      continue;
    }
    const i = index.get(r.runId);
    if (i === undefined) {
      index.set(r.runId, out.length);
      out.push({ ...r });
    } else {
      out[i] = { ...out[i], ...r };
    }
  }
  return out;
}

/** 目录分组：活跃按 startedAt 倒序、已结束按 endedAt 倒序；同 runId 去重后到者胜 */
export function groupDirectory(runs: RunVo[] | null | undefined): { running: RunVo[]; ended: RunVo[] } {
  const map = new Map<string, RunVo>();
  for (const r of runs ?? []) {
    if (r && r.runId) {
      map.set(r.runId, r);
    }
  }
  const all = [...map.values()];
  const running = all
    .filter((r) => isActiveStatus(r.status))
    .sort((a, b) => timeMs(b.startedAt) - timeMs(a.startedAt));
  const ended = all
    .filter((r) => isTerminalStatus(r.status))
    .sort((a, b) => timeMs(b.endedAt) - timeMs(a.endedAt));
  return { running, ended };
}

/** 事件按 seq 合并去重（同 seq 后到覆盖），升序返回 */
export function mergeEvents(prev: EventVo[], next: EventVo[]): EventVo[] {
  const map = new Map<number, EventVo>();
  for (const e of prev ?? []) {
    if (e && Number.isFinite(e.seq)) {
      map.set(e.seq, e);
    }
  }
  for (const e of next ?? []) {
    if (e && Number.isFinite(e.seq)) {
      map.set(e.seq, e);
    }
  }
  return [...map.values()].sort((a, b) => a.seq - b.seq);
}

/** 只保留仍然有效的子体页签：保留 openedRunIds 的顺序并去重 */
export function pruneDeadTabs(opened: string[], aliveIds: string[]): string[] {
  const alive = new Set(aliveIds ?? []);
  const seen = new Set<string>();
  const out: string[] = [];
  for (const id of opened ?? []) {
    if (!id || seen.has(id) || !alive.has(id)) {
      continue;
    }
    seen.add(id);
    out.push(id);
  }
  return out;
}

/** 轮询间隔：有活跃子体 1000ms；全部终态返回 null（停） */
export function nextPollDelay(runs: RunVo[] | null | undefined): number | null {
  return (runs ?? []).some((r) => isActiveStatus(r?.status)) ? 1000 : null;
}

/** 派活工具结果 JSON 解析（容错：坏 JSON / 空串返回 null，不抛错） */
export function parseDispatchResult(input: unknown): SubagentDispatchResult | null {
  let obj: unknown = input;
  if (typeof input === 'string') {
    const raw = input.trim();
    if (!raw) {
      return null;
    }
    obj = tryJson(raw);
    if (obj === undefined) {
      const s = raw.indexOf('{');
      const e = raw.lastIndexOf('}');
      if (s >= 0 && e > s) {
        obj = tryJson(raw.slice(s, e + 1));
      }
    }
    if (obj === undefined) {
      return null;
    }
  }
  // AGUI 工具结果 content 是双层编码 JSON（parse 一次仍是 JSON 字符串）：最多再解一层
  for (let i = 0; i < 2 && typeof obj === 'string'; i++) {
    const inner = tryJson(obj.trim());
    if (inner === undefined) {
      break;
    }
    obj = inner;
  }
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) {
    return null;
  }
  const o = obj as Record<string, unknown>;
  const out: SubagentDispatchResult = {};
  if (typeof o.status === 'string') {
    out.status = o.status;
  }
  if (o.runId != null && String(o.runId).trim()) {
    out.runId = String(o.runId).trim();
  }
  if (typeof o.name === 'string') {
    out.name = o.name;
  }
  if (typeof o.message === 'string') {
    out.message = o.message;
  }
  if (typeof o.resultSummary === 'string') {
    out.resultSummary = o.resultSummary;
  }
  return Object.keys(out).length > 0 ? out : null;
}

/** 历史回放的 dispatch 步骤只落 brief（工具结果前 120 字，resultFull 不落库）：
 *  brief 是截断的双层转义 JSON 串，按字段提取 runId/name/status/message，解析不出就返回 null。 */
export function parseDispatchBrief(input: unknown): SubagentDispatchResult | null {
  if (typeof input !== 'string' || !input.trim()) {
    return null;
  }
  const text = input.trim().replace(/\\"/g, '"');
  const out: SubagentDispatchResult = {};
  const status = text.match(/"status"\s*:\s*"([A-Za-z_]+)"/);
  if (status) {
    out.status = status[1];
  }
  const runId = text.match(/"runId"\s*:\s*"([^"\\]+)"/);
  if (runId) {
    out.runId = runId[1];
  }
  const name = text.match(/"name"\s*:\s*"([^"\\]+)"/);
  if (name) {
    out.name = name[1];
  }
  const message = text.match(/"message"\s*:\s*"([^"\\]+)/);
  if (message) {
    out.message = message[1];
  }
  return Object.keys(out).length > 0 ? out : null;
}

/** 从会话各轮工具步骤里解析 dispatch_subagent 产出的 runId（去重）。
 *  轮询空闲停表后靠它感知「本轮刚派了新活」并立刻唤醒一轮目录拉取；历史回放 resultFull 缺失时
 *  退回解析截断的 brief；不读坏 JSON、不编造。 */
export function dispatchRunIdsFromTurns(
  turns: readonly { steps?: readonly { name?: string; resultFull?: string; brief?: string }[] }[] | null | undefined
): string[] {
  const out: string[] = [];
  for (const turn of turns ?? []) {
    for (const step of turn?.steps ?? []) {
      if (step?.name !== 'dispatch_subagent') {
        continue;
      }
      const runId = parseDispatchResult(step.resultFull || '')?.runId ?? parseDispatchBrief(step.brief || '')?.runId;
      if (runId && !out.includes(runId)) {
        out.push(runId);
      }
    }
  }
  return out;
}

/** 派活工具入参解析（name/task），坏 JSON 返回 {} */
export function parseDispatchArgs(input: unknown): SubagentDispatchArgs {
  let obj: unknown = input;
  if (typeof input === 'string') {
    const raw = input.trim();
    if (!raw) {
      return {};
    }
    obj = tryJson(raw);
    if (obj === undefined) {
      const s = raw.indexOf('{');
      const e = raw.lastIndexOf('}');
      if (s >= 0 && e > s) {
        obj = tryJson(raw.slice(s, e + 1));
      }
    }
    if (obj === undefined) {
      return {};
    }
  }
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) {
    return {};
  }
  const o = obj as Record<string, unknown>;
  const out: SubagentDispatchArgs = {};
  if (typeof o.name === 'string' && o.name.trim()) {
    out.name = o.name.trim();
  }
  if (typeof o.task === 'string' && o.task.trim()) {
    out.task = o.task.trim();
  }
  return out;
}

function tryJson(raw: string): unknown | undefined {
  try {
    return JSON.parse(raw);
  } catch {
    return undefined;
  }
}

function normalizeDiffRow(row: unknown): SubagentDiffRow | null {
  if (!row || typeof row !== 'object') {
    return null;
  }
  const o = row as Record<string, unknown>;
  const type = o.type === 'add' || o.type === 'del' || o.type === 'same' ? o.type : null;
  if (!type) {
    return null;
  }
  return { type, text: typeof o.text === 'string' ? o.text : String(o.text ?? '') };
}

function normalizeDiffRows(rows: unknown): SubagentDiffRow[] {
  if (!Array.isArray(rows)) {
    return [];
  }
  const out: SubagentDiffRow[] = [];
  for (const r of rows) {
    const n = normalizeDiffRow(r);
    if (n) {
      out.push(n);
    }
  }
  return out;
}

/** 已编辑文件：从 file_edit 事件聚合（同路径累加行差、diff/版本取最新），无事件时回退 run.editedFiles */
export function runEditedFiles(run: Pick<RunVo, 'editedFiles'> | null | undefined, events: EventVo[] | null | undefined): SubagentEditedFile[] {
  const ordered = [...(events ?? [])].sort((a, b) => (a?.seq ?? 0) - (b?.seq ?? 0));
  const map = new Map<string, SubagentEditedFile>();
  for (const e of ordered) {
    if (!e || e.type !== 'file_edit') {
      continue;
    }
    const p = (e.payload ?? {}) as Record<string, unknown>;
    const path = typeof p.path === 'string' ? p.path.trim() : '';
    if (!path) {
      continue;
    }
    const added = Number.isFinite(Number(p.added)) ? Number(p.added) : 0;
    const removed = Number.isFinite(Number(p.removed)) ? Number(p.removed) : 0;
    const prev = map.get(path);
    const diff = Array.isArray(p.diff) ? normalizeDiffRows(p.diff) : prev?.diff ?? [];
    const version = Number.isFinite(Number(p.version)) && p.version != null ? Number(p.version) : prev?.version ?? null;
    map.set(path, {
      path,
      added: (prev?.added ?? 0) + added,
      removed: (prev?.removed ?? 0) + removed,
      version,
      diff
    });
  }
  if (map.size > 0) {
    return [...map.values()];
  }
  const fallback: SubagentEditedFile[] = [];
  for (const f of run?.editedFiles ?? []) {
    if (!f || typeof f.path !== 'string' || !f.path.trim()) {
      continue;
    }
    fallback.push({
      path: f.path,
      added: Number.isFinite(Number(f.added)) ? Number(f.added) : 0,
      removed: Number.isFinite(Number(f.removed)) ? Number(f.removed) : 0,
      version: typeof f.version === 'number' ? f.version : null,
      diff: normalizeDiffRows(f.diff)
    });
  }
  return fallback;
}

function normalizeTodoStatus(value: unknown): SubagentTodoStatus {
  const rawStatus = String(value ?? '').toLowerCase();
  if (rawStatus === 'completed') {
    return 'completed';
  }
  if (rawStatus === 'in_progress' || rawStatus === 'in-progress') {
    return 'in_progress';
  }
  return 'pending';
}

function normalizeTodoPriority(value: unknown): string {
  const rawPriority = String(value ?? '').toLowerCase();
  if (rawPriority === 'high' || rawPriority === 'medium' || rawPriority === 'low') {
    return rawPriority;
  }
  return 'medium';
}

function normalizeTodoItem(item: unknown): SubagentTodoView | null {
  if (!item || typeof item !== 'object') {
    return null;
  }
  const o = item as Record<string, unknown>;
  const content = typeof o.content === 'string' ? o.content.trim() : '';
  if (!content) {
    return null;
  }
  return {
    content,
    status: normalizeTodoStatus(o.status),
    priority: normalizeTodoPriority(o.priority)
  };
}

function normalizeTodos(items: unknown): SubagentTodoView[] {
  if (!Array.isArray(items)) {
    return [];
  }
  const out: SubagentTodoView[] = [];
  for (const item of items) {
    const n = normalizeTodoItem(item);
    if (n) {
      out.push(n);
    }
  }
  return out;
}

/** 待办：优先最新 todo 事件，回退 run.todoItems；非法项过滤、状态归一 */
export function runTodos(run: Pick<RunVo, 'todoItems'> | null | undefined, events: EventVo[] | null | undefined): SubagentTodoView[] {
  const ordered = [...(events ?? [])].sort((a, b) => (a?.seq ?? 0) - (b?.seq ?? 0));
  for (let i = ordered.length - 1; i >= 0; i--) {
    const e = ordered[i];
    if (e && e.type === 'todo' && Array.isArray((e.payload as Record<string, unknown>)?.items)) {
      return normalizeTodos((e.payload as Record<string, unknown>).items);
    }
  }
  return normalizeTodos(run?.todoItems);
}

function summarizeArgs(args: unknown): string {
  if (args == null) {
    return '';
  }
  let value: unknown = args;
  if (typeof args === 'string') {
    const raw = args.trim();
    if (!raw) {
      return '';
    }
    const parsed = tryJson(raw);
    if (parsed === undefined) {
      return raw.replace(/\s+/g, ' ').slice(0, 200);
    }
    value = parsed;
  }
  const parts: string[] = [];
  const push = (v: unknown) => {
    if (v == null) {
      return;
    }
    if (typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean') {
      const s = String(v).replace(/\s+/g, ' ').trim();
      if (s) {
        parts.push(s);
      }
    } else if (Array.isArray(v)) {
      v.forEach(push);
    } else if (typeof v === 'object') {
      Object.values(v as Record<string, unknown>).forEach(push);
    }
  };
  push(value);
  return parts.join(' · ').slice(0, 200);
}

/** 子会话事件流 → 只读时间线：合并连续文本、配对 tool_call/tool_result、带出 result/error */
export function buildChildTimeline(events: EventVo[] | null | undefined): SubagentTimelineItem[] {
  const ordered = [...(events ?? [])].sort((a, b) => (a?.seq ?? 0) - (b?.seq ?? 0));
  const out: SubagentTimelineItem[] = [];
  const pendingTools: Array<Extract<SubagentTimelineItem, { kind: 'tool' }>> = [];
  const byCall = new Map<string, Extract<SubagentTimelineItem, { kind: 'tool' }>>();
  const completedCalls = new Set<string>();
  let textBuf = '';
  let textSeq = 0;
  const flushText = () => {
    if (textBuf) {
      out.push({ kind: 'text', key: `text-${textSeq}`, text: textBuf });
      textBuf = '';
    }
  };
  for (const e of ordered) {
    if (!e) {
      continue;
    }
    const p = (e.payload ?? {}) as Record<string, unknown>;
    switch (e.type) {
      case 'text': {
        let delta = '';
        if (typeof p.delta === 'string') {
          delta = p.delta;
        } else if (p.delta != null) {
          delta = String(p.delta);
        }
        if (delta) {
          if (!textBuf) {
            textSeq = e.seq;
          }
          textBuf += delta;
        }
        break;
      }
      case 'tool_call': {
        const callId = typeof p.callId === 'string' ? p.callId : '';
        const rawTool = typeof p.tool === 'string' ? p.tool.trim() : '';
        // AgentScope 流式工具块会带 __fragment__ 占位并重复发同 callId：忽略片段、同名调用并成一行
        if (!rawTool || rawTool === '__fragment__') {
          break;
        }
        if (callId && completedCalls.has(callId)) {
          break;
        }
        flushText();
        const existing = callId ? byCall.get(callId) : undefined;
        if (existing) {
          const argsSummary = summarizeArgs(p.args);
          if (argsSummary) {
            existing.argsSummary = argsSummary;
          }
          break;
        }
        const line: Extract<SubagentTimelineItem, { kind: 'tool' }> = {
          kind: 'tool',
          key: `tool-${callId || e.seq}`,
          tool: rawTool,
          argsSummary: summarizeArgs(p.args),
          status: 'run'
        };
        out.push(line);
        pendingTools.push(line);
        if (callId) {
          byCall.set(callId, line);
        }
        break;
      }
      case 'tool_result': {
        const callId = typeof p.callId === 'string' ? p.callId : '';
        const tool = typeof p.tool === 'string' ? p.tool : '';
        let line = callId ? byCall.get(callId) : undefined;
        if (!line) {
          line = pendingTools.find((l) => l.status === 'run' && (!tool || l.tool === tool));
        }
        if (!line) {
          line = {
            kind: 'tool',
            key: `tool-result-${callId || e.seq}`,
            tool: tool || '工具',
            argsSummary: '',
            status: 'run'
          };
          out.push(line);
        }
        line.status = p.ok === false ? 'err' : 'ok';
        const dur = Number(p.durationMs);
        if (Number.isFinite(dur) && dur >= 0) {
          line.durationMs = dur;
        }
        if (typeof p.summary === 'string' && p.summary) {
          line.summary = p.summary;
        }
        if (callId) {
          byCall.delete(callId);
          completedCalls.add(callId);
        }
        break;
      }
      case 'result': {
        flushText();
        let text = '';
        if (typeof p.summary === 'string') {
          text = p.summary;
        } else if (typeof p.text === 'string') {
          text = p.text;
        }
        if (text) {
          out.push({ kind: 'result', key: `result-${e.seq}`, text });
        }
        break;
      }
      case 'error': {
        flushText();
        let text = '';
        if (typeof p.message === 'string') {
          text = p.message;
        } else if (typeof p.error === 'string') {
          text = p.error;
        }
        out.push({ kind: 'error', key: `error-${e.seq}`, text: text || '执行失败' });
        break;
      }
      default:
        break;
    }
  }
  flushText();
  return out;
}

/* ===== 响应式 store（按 parentThreadId 管理） ===== */

export interface SubagentStoreState {
  threadId: string;
  running: RunVo[];
  ended: RunVo[];
  endedTotal: number;
  hasMoreEnded: boolean;
  page: number;
  pageSize: number;
  openedRunIds: string[];
  eventsByRun: Record<string, EventVo[]>;
  eventsLastSeqByRun: Record<string, number>;
  eventsDoneByRun: Record<string, boolean>;
  eventsStatusByRun: Record<string, 'idle' | 'loading' | 'ok' | 'error'>;
  eventsErrorByRun: Record<string, string>;
  /** 单查 run 详情失败的非阻断错误（按 runId）；成功后清空，供宿主/后续 UI 提示 */
  detailErrorByRun: Record<string, string>;
  loading: boolean;
  loaded: boolean;
  loadError: string;
}

export interface ApplyDirectoryOptions {
  /** 追加已结束页（「再显示 20 个」第 2 页） */
  appendEnded?: boolean;
  /** 只更新已结束页，保留现有 running（拉 ended 分页时用） */
  keepRunning?: boolean;
  /** 已打开但详情还没回来的新开子会话 runId：目录刷新时保留其页签，不按首屏列表误剪 */
  pendingDetailIds?: string[];
}

type OpenedListener = (opened: string[]) => void;

function createSubagentStore() {
  const state = reactive<SubagentStoreState>({
    threadId: '',
    running: [],
    ended: [],
    endedTotal: 0,
    hasMoreEnded: false,
    page: 1,
    pageSize: 20,
    openedRunIds: [],
    eventsByRun: {},
    eventsLastSeqByRun: {},
    eventsDoneByRun: {},
    eventsStatusByRun: {},
    eventsErrorByRun: {},
    detailErrorByRun: {},
    loading: false,
    loaded: false,
    loadError: ''
  });
  const openedListeners = new Set<OpenedListener>();
  let refreshHandler: (() => void) | null = null;

  function notifyOpened(): void {
    const snapshot = state.openedRunIds.slice();
    for (const l of openedListeners) {
      try {
        l(snapshot);
      } catch {
        // 监听方异常不影响 store
      }
    }
  }

  function reset(): void {
    state.threadId = '';
    state.running = [];
    state.ended = [];
    state.endedTotal = 0;
    state.hasMoreEnded = false;
    state.page = 1;
    state.pageSize = 20;
    state.openedRunIds = [];
    state.eventsByRun = {};
    state.eventsLastSeqByRun = {};
    state.eventsDoneByRun = {};
    state.eventsStatusByRun = {};
    state.eventsErrorByRun = {};
    state.detailErrorByRun = {};
    state.loading = false;
    state.loaded = false;
    state.loadError = '';
    notifyOpened();
  }

  function setThread(threadId: string | null | undefined): void {
    const next = threadId || '';
    if (state.threadId === next) {
      return;
    }
    reset();
    state.threadId = next;
  }

  function applyDirectory(dir: Partial<DirectoryVo> | null | undefined, opts?: ApplyDirectoryOptions): void {
    const d = dir ?? {};
    if (!opts?.keepRunning) {
      const incomingRunning = Array.isArray(d.running) ? d.running.filter(Boolean) : [];
      state.running = mergeRuns([], incomingRunning).sort((a, b) => timeMs(b.startedAt) - timeMs(a.startedAt));
    }
    const incomingEnded = Array.isArray(d.ended) ? d.ended.filter(Boolean) : [];
    state.ended = opts?.appendEnded ? mergeRuns(state.ended, incomingEnded) : mergeRuns([], incomingEnded);
    state.endedTotal = typeof d.endedTotal === 'number' ? d.endedTotal : state.ended.length;
    state.hasMoreEnded = !!d.hasMoreEnded;
    if (typeof d.page === 'number' && d.page > 0) {
      state.page = d.page;
    }
    if (typeof d.pageSize === 'number' && d.pageSize > 0) {
      state.pageSize = d.pageSize;
    }
    const alive = [...state.running, ...state.ended].map((r) => r.runId);
    if (opts?.pendingDetailIds?.length) {
      alive.push(...opts.pendingDetailIds);
    }
    const pruned = pruneDeadTabs(state.openedRunIds, alive);
    if (pruned.length !== state.openedRunIds.length || pruned.some((id, i) => id !== state.openedRunIds[i])) {
      state.openedRunIds = pruned;
      notifyOpened();
    }
    state.loaded = true;
    state.loading = false;
    state.loadError = '';
  }

  /** 单查 run 详情（老 run 不在第一页时给摘要行 / 页签补数据），合入现有列表不丢其它项 */
  function upsertRun(run: RunVo | null | undefined): void {
    if (!run || !run.runId) {
      return;
    }
    if (isActiveStatus(run.status)) {
      state.ended = state.ended.filter((r) => r.runId !== run.runId);
      const exists = state.running.some((r) => r.runId === run.runId);
      state.running = exists ? mergeRuns(state.running, [run]) : [run, ...state.running];
    } else {
      state.running = state.running.filter((r) => r.runId !== run.runId);
      const exists = state.ended.some((r) => r.runId === run.runId);
      if (exists) {
        state.ended = mergeRuns(state.ended, [run]);
      } else {
        state.ended = [...state.ended, run];
        state.endedTotal = Math.max(state.endedTotal, state.ended.length);
      }
    }
  }

  function setLoading(loading: boolean): void {
    state.loading = loading;
    if (loading) {
      state.loadError = '';
    }
  }

  function setLoadError(message: string): void {
    state.loading = false;
    state.loadError = message || '加载失败';
  }

  function openChildTab(runId: string): void {
    if (!runId || state.openedRunIds.includes(runId)) {
      return;
    }
    state.openedRunIds = [...state.openedRunIds, runId];
    notifyOpened();
  }

  function closeChildTab(runId: string): void {
    if (!state.openedRunIds.includes(runId)) {
      return;
    }
    state.openedRunIds = state.openedRunIds.filter((id) => id !== runId);
    notifyOpened();
  }

  function eventsOf(runId: string): EventVo[] {
    return state.eventsByRun[runId] ?? [];
  }

  function applyEvents(runId: string, resp: Partial<SubagentEventsResponse> | null | undefined): void {
    if (!runId) {
      return;
    }
    const existing = state.eventsByRun[runId] ?? [];
    const incoming = Array.isArray(resp?.events) ? (resp!.events as EventVo[]) : [];
    const merged = mergeEvents(existing, incoming);
    state.eventsByRun = { ...state.eventsByRun, [runId]: merged };
    const lastSeq = merged.length > 0 ? merged[merged.length - 1].seq : state.eventsLastSeqByRun[runId] ?? 0;
    state.eventsLastSeqByRun = { ...state.eventsLastSeqByRun, [runId]: lastSeq };
    if (typeof resp?.done === 'boolean') {
      state.eventsDoneByRun = { ...state.eventsDoneByRun, [runId]: resp.done };
    } else if (state.eventsDoneByRun[runId] === undefined) {
      state.eventsDoneByRun = { ...state.eventsDoneByRun, [runId]: false };
    }
    state.eventsStatusByRun = { ...state.eventsStatusByRun, [runId]: 'ok' };
    state.eventsErrorByRun = { ...state.eventsErrorByRun, [runId]: '' };
  }

  function applyEventsError(runId: string, message: string): void {
    if (!runId) {
      return;
    }
    state.eventsStatusByRun = { ...state.eventsStatusByRun, [runId]: 'error' };
    state.eventsErrorByRun = { ...state.eventsErrorByRun, [runId]: message || '加载失败' };
  }

  function setDetailError(runId: string, message: string): void {
    if (!runId) {
      return;
    }
    state.detailErrorByRun = { ...state.detailErrorByRun, [runId]: message || '子会话详情加载失败' };
  }

  function clearDetailError(runId: string): void {
    if (!runId || !state.detailErrorByRun[runId]) {
      return;
    }
    state.detailErrorByRun = { ...state.detailErrorByRun, [runId]: '' };
  }

  /** 手动刷新时把已判完成的事件流重新标为待拉（配合轮询的终态稳定计数） */
  function markEventsPending(runId: string): void {
    if (!runId || state.eventsDoneByRun[runId] !== true) {
      return;
    }
    state.eventsDoneByRun = { ...state.eventsDoneByRun, [runId]: false };
  }

  function allRuns(): RunVo[] {
    const map = new Map<string, RunVo>();
    for (const r of state.running) {
      if (r && r.runId) {
        map.set(r.runId, r);
      }
    }
    for (const r of state.ended) {
      if (r && r.runId) {
        map.set(r.runId, r);
      }
    }
    return [...map.values()];
  }

  function findRun(runId: string | null | undefined): RunVo | undefined {
    if (!runId) {
      return undefined;
    }
    return state.running.find((r) => r.runId === runId) ?? state.ended.find((r) => r.runId === runId);
  }

  function subscribeOpenedRunIds(listener: OpenedListener): () => void {
    openedListeners.add(listener);
    return () => openedListeners.delete(listener);
  }

  function registerRefreshHandler(fn: (() => void) | null): void {
    refreshHandler = fn;
  }

  function requestRefresh(): void {
    refreshHandler?.();
  }

  return {
    state,
    reset,
    setThread,
    applyDirectory,
    upsertRun,
    setLoading,
    setLoadError,
    openChildTab,
    closeChildTab,
    eventsOf,
    applyEvents,
    applyEventsError,
    setDetailError,
    clearDetailError,
    markEventsPending,
    allRuns,
    findRun,
    subscribeOpenedRunIds,
    registerRefreshHandler,
    requestRefresh
  };
}

export const subagentStore = createSubagentStore();
export type SubagentStore = ReturnType<typeof createSubagentStore>;
