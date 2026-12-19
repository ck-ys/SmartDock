/**
 * Q10 轨迹行数据适配（2026-12-11 批 3）：把现有工具事件（name / verb / argsText /
 * brief / status）翻译成「类别 + 主文 + 次文」，不新增协议字段。
 *
 * <p>边界：事件没有 display / progress.fraction / parentToolCallId，这里只做分类、
 * 待办入参解析、MCP 工具名→服务名映射；不编造进度百分比与父子关系。</p>
 */

export type ToolCat = 'read' | 'exec' | 'write' | 'other';

const CAT_LABEL: Record<ToolCat, string> = {
  read: '查阅',
  exec: '执行',
  write: '修改',
  other: '其它'
};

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
const READ_RE = [/^query_/, /^read_/, /^list_/, /^search_/, /^get_/, /^web_search$/, /^wait_subagents$/];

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

export function categoryLabel(cat: ToolCat): string {
  return CAT_LABEL[cat] ?? CAT_LABEL.other;
}

/** 组头文案：按出现顺序统计「查阅 2 · 执行 1 · 修改 1」，空类别不写 */
export function categorySummary(names: string[]): string {
  const order: ToolCat[] = ['read', 'exec', 'write', 'other'];
  const counts: Record<ToolCat, number> = { read: 0, exec: 0, write: 0, other: 0 };
  names.forEach((n) => {
    counts[toolCategory(n)] += 1;
  });
  return order
    .filter((c) => counts[c] > 0)
    .map((c) => `${categoryLabel(c)} ${counts[c]}`)
    .join(' · ');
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
