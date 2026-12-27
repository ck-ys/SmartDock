/**
 * Q10 轨迹行数据适配（2026-12-11 批 3）：把现有工具事件（name / verb / argsText /
 * brief / status）翻译成「类别 + 主文 + 次文」，不新增协议字段。
 *
 * <p>边界：事件没有 display / progress.fraction / parentToolCallId，这里只做分类、
 * 待办入参解析、MCP 工具名→服务名映射；不编造进度百分比与父子关系。</p>
 */
import { ACT } from './toolVerbs';

export type ToolCat = 'read' | 'exec' | 'write' | 'other';

/** 写操作优先判定（act_remind 是发催办、act_audit 是审核提交，都落账，算修改） */
const WRITE_RE = [
  /^write_file$/,
  /^edit_file$/,
  /^create_/,
  /^act_create_/,
  /^act_remind$/,
  /^act_forward$/,
  /^act_audit$/,
  /^save_memory$/,
  /^todo_write$/,
  /^doc_toolbox$/,
  /^convert_document$/
];
const EXEC_RE = [/^execute$/, /^job_output$/, /^run_/];
const READ_RE = [
  /^query_/,
  /^read_/,
  /^list_/,
  /^search_/,
  /^get_/,
  /^grep_/,
  /^glob_/,
  /^memory_read$/,
  /^load_skill_through_path$/,
  /^view_skill$/,
  /^web_search$/,
  /^knowledge_search$/,
  /^wait_subagents$/
];

export function toolCategory(name: string): ToolCat {
  const n = (name || '').trim();
  if (!n) {
    return 'other';
  }
  if (WRITE_RE.some((r) => r.test(n))) {
    return 'write';
  }
  if (EXEC_RE.some((r) => r.test(n))) {
    return 'exec';
  }
  if (READ_RE.some((r) => r.test(n))) {
    return 'read';
  }
  return 'other';
}

export interface TodoItemView {
  content: string;
  status: 'pending' | 'in_progress' | 'completed';
  priority: 'high' | 'medium' | 'low';
}

function tryJson(s: string): unknown {
  try {
    return JSON.parse(s);
  } catch {
    return null;
  }
}

/**
 * todo_write 入参：`{"todos":"[{\"content\":\"…\",\"status\":\"…\"}]"}`。
 * 兼容模型直接传数组（个别实现会越过 schema）；解析不出来返回 null，调用方降级为普通工具行。
 */
export function parseTodoArgs(argsText: string): TodoItemView[] | null {
  const raw = (argsText || '').trim();
  if (!raw.startsWith('{')) {
    return null;
  }
  const outer = tryJson(raw);
  if (!outer || typeof outer !== 'object' || Array.isArray(outer)) {
    return null;
  }
  const innerRaw = (outer as Record<string, unknown>).todos;
  const arr = typeof innerRaw === 'string' ? tryJson(innerRaw) : innerRaw;
  if (!Array.isArray(arr)) {
    return null;
  }
  const items: TodoItemView[] = [];
  for (const n of arr) {
    if (!n || typeof n !== 'object') {
      continue;
    }
    const o = n as Record<string, unknown>;
    const content = String(o.content ?? '').trim();
    if (!content) {
      continue;
    }
    const status = o.status === 'in_progress' || o.status === 'completed' ? o.status : 'pending';
    const priority = o.priority === 'high' || o.priority === 'low' ? o.priority : 'medium';
    items.push({ content, status, priority });
  }
  return items.length ? items : null;
}

export interface McpMemberLike {
  serverName: string;
  tools?: string[];
}

/**
 * 工具名→MCP 服务名。同名工具可能既在平台也在外部服务（filesystem 的 read_file），
 * 调用方必须先判平台工具；这里只负责账本数据的去重（一个工具名只认第一次出现的服务）。
 */
export function buildToolServerMap(rows: McpMemberLike[]): Record<string, string> {
  const map: Record<string, string> = {};
  for (const row of rows) {
    for (const tool of row.tools ?? []) {
      const name = String(tool || '').trim();
      if (name && !map[name]) {
        map[name] = row.serverName;
      }
    }
  }
  return map;
}

/* ===== Q9 过程行重构（2026-12-27 拍板 Q9 ★ 方案 1）纯函数 ===== */

/** D-22 / 一致性 P2-3：外部 MCP 工具动作名的中文映射（平台 ACT 未登记时用）：
 *  常见动词前缀 + 常见宾语词拼成「列目录 / 读文件 / 获取文件信息」这类短词；
 *  拼不出来退回中文动词，仍不认识统一「调用外部工具」——不再把 list_directory 机械直出成英文。
 *  Q3 口径：未知工具不直出英文；原始 name 仍在步骤数据里，不丢。 */
const MCP_VERB_CN: Record<string, string> = {
  list: '列', read: '读', write: '写', edit: '改', create: '建', update: '更新', delete: '删', remove: '删',
  move: '移动', copy: '复制', rename: '重命名', search: '搜索', find: '找', query: '查询', get: '获取',
  fetch: '获取', open: '打开', close: '关闭', run: '运行', execute: '执行', exec: '执行', call: '调用',
  check: '检查', test: '测试', show: '查看', view: '查看', describe: '查看'
};
const MCP_NOUN_CN: Record<string, string> = {
  directory: '目录', directories: '目录', dir: '目录', dirs: '目录', folder: '目录', folders: '目录',
  file: '文件', files: '文件', content: '内容', contents: '内容', text: '文本', info: '信息',
  tree: '目录树', allowed: '允许的', size: '大小', sizes: '大小', media: '媒体', search: '搜索',
  result: '结果', results: '结果', data: '数据', item: '条目', items: '条目', status: '状态',
  config: '配置', settings: '设置', record: '记录', records: '记录'
};

export function mcpActionLabel(name: string, verb?: string): string {
  const n = (name || '').trim();
  if (!n) {
    return '调用外部工具';
  }
  if (ACT[n]) {
    return ACT[n];
  }
  const v = (verb || '').trim();
  if (v && v !== n && v !== '调用工具' && /[一-鿿]/.test(v)) {
    return v;
  }
  const tokens = n.toLowerCase().split(/[_\-\s]+/).filter(Boolean);
  const headCn = MCP_VERB_CN[tokens[0] || ''];
  if (!headCn) {
    return '调用外部工具';
  }
  const rest = tokens.slice(1).map((t) => MCP_NOUN_CN[t]);
  if (rest.length && rest.every(Boolean)) {
    return headCn + rest.join('');
  }
  return headCn.length > 1 ? headCn : '调用外部工具';
}

/** Q9-03 / Q9-15：步骤终态词（ok 不挂词，由正常行样式承载） */
export function stepStatusWord(status: string | null | undefined): string {
  switch (status) {
    case 'err':
      return '失败';
    case 'denied':
      return '已拒绝';
    case 'stopped':
      return '已停止';
    case 'run':
      return '进行中';
    default:
      return '';
  }
}

/** Q9-19：历史时间按自然日分档——当天只显时分；昨天「昨天 HH:mm」；当年更早「M月D日 HH:mm」；
 *  跨年「YYYY年M月D日 HH:mm」；无效 / 0 返回空串（不拿打开页面时刻冒充历史时间）。 */
export function formatTurnTime(ts: number, now = Date.now()): string {
  if (!Number.isFinite(ts) || ts <= 0) {
    return '';
  }
  const d = new Date(ts);
  if (Number.isNaN(d.getTime())) {
    return '';
  }
  const n = new Date(now);
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  const startOfDay = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const dayDiff = Math.round((startOfDay(n) - startOfDay(d)) / 86_400_000);
  if (dayDiff === 0) {
    return hm;
  }
  if (dayDiff === 1) {
    return `昨天 ${hm}`;
  }
  if (d.getFullYear() === n.getFullYear()) {
    return `${d.getMonth() + 1}月${d.getDate()}日 ${hm}`;
  }
  return `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日 ${hm}`;
}

/** Q9-02 / Q9-06：执行类工具输出解析——兼容后端 JSON（stdout/stderr/exitCode/error）与纯文本 */
export function execOutputOf(raw: string | null | undefined): { text: string; exitCode: string | null; noOutput: boolean } {
  const s = String(raw ?? '').trim();
  if (!s) {
    return { text: '', exitCode: null, noOutput: true };
  }
  let parsed: unknown = null;
  try {
    parsed = JSON.parse(s);
  } catch {
    parsed = null;
  }
  if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
    const o = parsed as Record<string, unknown>;
    const exitRaw = o.exitCode ?? o.exit_code ?? o.code;
    const exitCode = exitRaw === null || exitRaw === undefined || exitRaw === '' ? null : String(exitRaw);
    const str = (k: string): string => (typeof o[k] === 'string' ? (o[k] as string).trim() : '');
    const stdout = str('stdout') || str('output');
    const stderr = str('stderr');
    const errMsg = str('error') || str('message');
    const parts: string[] = [];
    if (stdout) parts.push(stdout);
    if (stderr) parts.push(stderr);
    if (!stdout && !stderr && errMsg) parts.push(errMsg);
    const text = parts.join('\n');
    return { text, exitCode, noOutput: text.trim() === '' };
  }
  return { text: s, exitCode: null, noOutput: false };
}

export interface InlineDiffRow {
  type: 'same' | 'add' | 'del';
  oldNo?: number;
  newNo?: number;
  text: string;
}

export interface InlineDiff {
  path: string;
  added: number;
  removed: number;
  rows: InlineDiffRow[];
  truncated: boolean;
}

function splitDiffLinesForInline(text: string): string[] {
  const normalized = (text ?? '').replace(/\r\n?/g, '\n');
  if (!normalized) {
    return [];
  }
  const lines = normalized.split('\n');
  if (lines.length > 0 && lines[lines.length - 1] === '') {
    lines.pop();
  }
  return lines;
}

function diffRowsFor(oldLines: string[], newLines: string[]): InlineDiffRow[] {
  const rows: InlineDiffRow[] = [];
  let head = 0;
  while (head < oldLines.length && head < newLines.length && oldLines[head] === newLines[head]) {
    rows.push({ type: 'same', oldNo: head + 1, newNo: head + 1, text: oldLines[head] });
    head += 1;
  }
  let tailOld = oldLines.length - 1;
  let tailNew = newLines.length - 1;
  while (tailOld >= head && tailNew >= head && oldLines[tailOld] === newLines[tailNew]) {
    tailOld -= 1;
    tailNew -= 1;
  }
  const midOld = oldLines.slice(head, tailOld + 1);
  const midNew = newLines.slice(head, tailNew + 1);
  const n = midOld.length;
  const m = midNew.length;
  if (n > 0 && m > 0 && n * m <= 40_000) {
    const dp: Uint32Array[] = Array.from({ length: n + 1 }, () => new Uint32Array(m + 1));
    for (let i = n - 1; i >= 0; i--) {
      for (let j = m - 1; j >= 0; j--) {
        dp[i][j] = midOld[i] === midNew[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
    let i = 0;
    let j = 0;
    while (i < n && j < m) {
      if (midOld[i] === midNew[j]) {
        rows.push({ type: 'same', oldNo: head + i + 1, newNo: head + j + 1, text: midOld[i] });
        i += 1;
        j += 1;
      } else if (dp[i + 1][j] >= dp[i][j + 1]) {
        rows.push({ type: 'del', oldNo: head + i + 1, text: midOld[i] });
        i += 1;
      } else {
        rows.push({ type: 'add', newNo: head + j + 1, text: midNew[j] });
        j += 1;
      }
    }
    while (i < n) {
      rows.push({ type: 'del', oldNo: head + i + 1, text: midOld[i] });
      i += 1;
    }
    while (j < m) {
      rows.push({ type: 'add', newNo: head + j + 1, text: midNew[j] });
      j += 1;
    }
  } else {
    for (let i = 0; i < n; i++) {
      rows.push({ type: 'del', oldNo: head + i + 1, text: midOld[i] });
    }
    for (let j = 0; j < m; j++) {
      rows.push({ type: 'add', newNo: head + j + 1, text: midNew[j] });
    }
  }
  const tailCount = oldLines.length - 1 - tailOld;
  for (let k = 0; k < tailCount; k++) {
    rows.push({
      type: 'same',
      oldNo: tailOld + 2 + k,
      newNo: tailNew + 2 + k,
      text: oldLines[tailOld + 1 + k]
    });
  }
  return rows;
}

function parseArgsForDiff(raw: string | undefined): Record<string, unknown> | null {
  try {
    const o = JSON.parse(raw || '{}');
    return o && typeof o === 'object' && !Array.isArray(o) ? (o as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

/** Q9-06：编辑 / 写入行内 diff——入参 old_text/new_text 或 content 生成带行号的行差（≤400 行） */
export function buildInlineDiff(step: {
  name?: string;
  argsText?: string;
  resultFull?: string;
  brief?: string;
}): InlineDiff | null {
  const name = step.name || '';
  if (name !== 'edit_file' && name !== 'write_file') {
    return null;
  }
  const args = parseArgsForDiff(step.argsText);
  if (!args) {
    return null;
  }
  const pathRaw = [args.path, args.file_path, args.filePath, args.file].find((v) => typeof v === 'string' && v.trim());
  let path = typeof pathRaw === 'string' ? pathRaw.trim() : '';
  if (!path) {
    try {
      const res = JSON.parse(step.resultFull || step.brief || '{}') as { path?: unknown };
      if (typeof res?.path === 'string') {
        path = res.path;
      }
    } catch {
      /* 结果不是 JSON：路径留空 */
    }
  }
  let rows: InlineDiffRow[];
  if (name === 'edit_file') {
    if (typeof args.old_text !== 'string' || typeof args.new_text !== 'string') {
      return null;
    }
    rows = diffRowsFor(splitDiffLinesForInline(args.old_text), splitDiffLinesForInline(args.new_text));
  } else {
    if (typeof args.content !== 'string') {
      return null;
    }
    rows = splitDiffLinesForInline(args.content).map((line, i) => ({ type: 'add' as const, newNo: i + 1, text: line }));
  }
  const added = rows.filter((r) => r.type === 'add').length;
  const removed = rows.filter((r) => r.type === 'del').length;
  const truncated = rows.length > 400;
  return { path, added, removed, rows: truncated ? rows.slice(0, 400) : rows, truncated };
}

/** Q9-09：赞踩本地持久化（按会话 + 问题 + 回答做稳定键，刷新后仍能恢复） */
export type VoteRating = '' | 'UP' | 'DOWN';

export interface VoteStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem?(key: string): void;
}

export function voteStorageKey(threadId: string | undefined, question: string, answer: string): string {
  const raw = `${threadId || 'local'}\u0001${question || ''}\u0001${answer || ''}`;
  let h = 5381;
  for (let i = 0; i < raw.length; i++) {
    h = ((h << 5) + h + raw.charCodeAt(i)) | 0;
  }
  return `sd_assistant_vote_${(h >>> 0).toString(36)}_${raw.length}`;
}

export function toggleVote(current: VoteRating, rating: 'UP' | 'DOWN'): VoteRating {
  return current === rating ? '' : rating;
}

export function readVote(storage: VoteStorage | null | undefined, key: string): VoteRating {
  try {
    const v = storage?.getItem(key);
    return v === 'UP' || v === 'DOWN' ? v : '';
  } catch {
    return '';
  }
}

export function writeVote(storage: VoteStorage | null | undefined, key: string, vote: VoteRating): void {
  try {
    if (!storage) {
      return;
    }
    if (vote === 'UP' || vote === 'DOWN') {
      storage.setItem(key, vote);
    } else if (storage.removeItem) {
      storage.removeItem(key);
    } else {
      storage.setItem(key, '');
    }
  } catch {
    /* 存储不可用忽略：赞踩仍按内存态展示 */
  }
}
