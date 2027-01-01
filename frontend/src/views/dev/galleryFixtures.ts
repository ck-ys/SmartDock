/**
 * DEV 画廊夹具（2026-12-11 批 3）：Q6/Q10 视觉验收共用，全部写死、不发请求。
 * 同一份夹具同时供「完整画廊」与「前后对比画廊」使用，保证前后截图只有代码差异。
 */
import type {
  AssistantAskUserCard,
  AssistantElicitationCard
} from '@/api/smartdock/assistant';
import type { AssistantStep, AssistantTurn, HitlAsk, ThinkSeg } from '@/components/Assistant/useAssistant';
import { renderMd } from '@/components/Assistant/md';

export const stampMs = Date.now() - 120_000;

const baseStep: AssistantStep = {
  id: '',
  name: '',
  verb: '',
  argsText: '',
  brief: '',
  resultFull: '',
  status: 'ok',
  startedAt: 0,
  durMs: 0
};
export function mkStep(p: Partial<AssistantStep> & Pick<AssistantStep, 'id' | 'name' | 'verb'>): AssistantStep {
  return { ...baseStep, ...p };
}

export const confirmAsk: HitlAsk = {
  interruptId: 'gallery-thread:call-exec-1',
  pendingIds: ['gallery-thread:call-exec-1'],
  toolName: 'execute',
  toolInput: { command: 'python3 scripts/check.py --quick', timeout: 30 },
  reason: '这条命令会在工作目录里运行 Python 脚本',
  message: '',
  cardState: 'pending'
};

export const askCard: AssistantAskUserCard = {
  id: 'ask-gallery-1',
  remainingMs: 300_000,
  autoContinue: false,
  questions: [
    {
      question: '周报先看哪一段？',
      header: '周报范围',
      multiSelect: false,
      options: [
        { label: '本周全部任务', description: '含草稿与已完成' },
        { label: '只看到期', description: '只看快到期与已逾期' },
        { label: '只看失败', description: '只看执行失败与退回' }
      ]
    }
  ]
};

export const planFixture = {
  planId: 'plan-gallery-20261211-0001',
  title: '把本周待办整理成周报并写入 notes/weekly-report.md',
  steps: [
    { label: '汇总本周待办', state: 'done' as const },
    { label: '整理成周报结构', state: 'pending' as const },
    { label: '写入文件并回执', state: 'pending' as const }
  ],
  status: 'pending' as const
};

export const formAsk: HitlAsk = {
  interruptId: 'gallery-thread:call-form-1',
  pendingIds: ['gallery-thread:call-form-1'],
  toolName: 'act_create_mission',
  toolInput: {
    mission_name: '季度数据核对',
    mission_type: 1,
    begin_time: '2026-12-12 09:00:00',
    end_time: '2026-12-19 18:00:00',
    description: '核对四季度画像与行为分析口径'
  },
  reason: '创建任务会进入任务列表并通知负责人',
  cardState: 'pending'
};

export const templateAsk: HitlAsk = {
  interruptId: 'gallery-thread:call-template-1',
  pendingIds: ['gallery-thread:call-template-1'],
  toolName: 'act_create_template',
  toolInput: {
    template_name: '周报模板',
    fields_json: JSON.stringify([
      { name: '本周完成', type: 'textarea', required: true },
      { name: '风险与卡点', type: 'textarea', required: false },
      { name: '下周计划', type: 'textarea', required: true }
    ]),
    description: '每周五提交的固定周报结构',
    visibility: 'PRIVATE'
  },
  reason: '模板会进入模板中心，签发后其他同事可使用',
  cardState: 'pending'
};

export const elicitCard: AssistantElicitationCard = {
  id: 'elicit-gallery-1',
  serverName: 'filesystem',
  message: '要把周报写到哪个目录？外部工具需要先确认目录与是否包含子目录。',
  remainingMs: 300_000,
  requestedSchema: {
    type: 'object',
    required: ['folder'],
    properties: {
      folder: { type: 'string', title: '目录', description: '相对仓库根的目录路径' },
      recursive: { type: 'boolean', title: '包含子目录' }
    }
  }
};

export const dataStep = mkStep({
  id: 's-data',
  name: 'query_my_todos',
  verb: '查询待办',
  argsText: '{"status":"pending"}',
  brief: '3 条',
  status: 'ok',
  durMs: 860,
  resultFull: JSON.stringify({
    asOf: new Date(stampMs).toISOString(),
    total: 3,
    rows: [
      { missionName: '季度数据核对', todoType: '审核', topicName: '画像口径', dueTime: '2026-12-12 18:00' },
      { missionName: '周报提交', todoType: '填报', topicName: '本周进展', dueTime: '2026-12-11 20:00' },
      { missionName: '模型钥匙轮换', todoType: '审批', topicName: '安全合规', dueTime: '2026-12-15 10:00' }
    ]
  })
});

export const chartSpec = JSON.stringify({
  type: 'bar',
  title: '各状态任务量',
  unit: '个',
  data: [
    { name: '进行中', value: 12 },
    { name: '草稿', value: 7 },
    { name: '已完成', value: 23 }
  ]
});

export const todoStep = mkStep({
  id: 's-todo-row',
  name: 'todo_write',
  verb: '更新待办',
  argsText: JSON.stringify({
    todos: JSON.stringify([
      { content: '汇总本周待办', status: 'completed' },
      { content: '整理周报结构', status: 'completed' },
      { content: '写入 notes/weekly-report.md', status: 'in_progress' },
      { content: '通知负责人', status: 'pending' }
    ])
  }),
  brief: '',
  status: 'ok',
  durMs: 18
});

export const mcpStep = mkStep({
  id: 's-mcp-row',
  name: 'search_files',
  verb: '搜索文件',
  argsText: '{"pattern":"*.md"}',
  brief: '找到 3 个匹配文件',
  status: 'ok',
  durMs: 1200
});

export const mcpErrStep = mkStep({
  id: 's-mcp-err',
  name: 'list_issues',
  verb: '列议题',
  argsText: '{"repo":"smart-dock"}',
  brief: '',
  resultFull: JSON.stringify({ message: '连接超时：github MCP 服务在 30 秒内没有响应' }),
  status: 'err',
  durMs: 301
});

export const mcpParams = [{ k: 'pattern', raw: '"*.md"', v: '*.md' }];

function mkSeg(p: Partial<ThinkSeg> & Pick<ThinkSeg, 'id' | 'text' | 'seq'>): ThinkSeg {
  return { done: true, startedAt: stampMs, durMs: 3200, ...p };
}

const turnSteps: AssistantStep[] = [
  mkStep({
    id: 's-1',
    name: 'query_my_todos',
    verb: '查询待办',
    argsText: '{"status":"pending"}',
    brief: '3 条',
    status: 'ok',
    durMs: 860,
    seq: 2,
    resultFull: dataStep.resultFull
  }),
  mkStep({
    id: 's-2',
    name: 'query_mission_list',
    verb: '查询任务',
    argsText: '{"status":"RUNNING"}',
    brief: '',
    status: 'ok',
    durMs: 640,
    seq: 3
  }),
  mkStep({
    id: 's-3',
    name: 'execute',
    verb: '运行脚本',
    argsText: '{"command":"python3 scripts/summarize.py"}',
    brief: '退出码 0',
    status: 'ok',
    durMs: 1400,
    seq: 4
  }),
  mkStep({
    id: 's-4',
    name: 'todo_write',
    verb: '更新待办',
    argsText: todoStep.argsText,
    brief: '',
    status: 'ok',
    durMs: 18,
    seq: 5
  }),
  mkStep({
    id: 's-5',
    name: 'write_file',
    verb: '写文件',
    argsText: '{"path":"notes/weekly-report.md"}',
    brief: '写入 40 行',
    status: 'ok',
    durMs: 220,
    seq: 6,
    resultFull: JSON.stringify({
      ok: true,
      path: 'notes/weekly-report.md',
      name: 'weekly-report.md',
      bytes: 1180,
      lines: 40,
      version: 2,
      modifiedAt: stampMs,
      message: '已写入 notes/weekly-report.md（第 2 版）'
    })
  }),
  mkStep({
    id: 's-5b',
    name: 'write_file',
    verb: '写文件',
    argsText: '{"path":"notes/meeting.md"}',
    brief: '写入 3 行',
    status: 'ok',
    durMs: 120,
    seq: 6.1,
    resultFull: JSON.stringify({
      ok: true,
      path: 'notes/meeting.md',
      name: 'meeting.md',
      bytes: 48,
      lines: 3,
      version: 1,
      modifiedAt: stampMs,
      message: '已写入 notes/meeting.md（第 1 版）'
    })
  }),
  mkStep({
    id: 's-5c',
    name: 'edit_file',
    verb: '改文件',
    argsText: '{"path":"notes/weekly-report.md","old_text":"风险：无","new_text":"风险：数据库迁移待复核"}',
    brief: '替换 1 处',
    status: 'ok',
    durMs: 160,
    seq: 6.2,
    resultFull: JSON.stringify({
      ok: true,
      path: 'notes/weekly-report.md',
      name: 'weekly-report.md',
      bytes: 1260,
      lines: 42,
      version: 3,
      backup: true,
      modifiedAt: stampMs,
      message: '已改好 notes/weekly-report.md（第 3 版，替换 1 处）'
    })
  }),
  mkStep({
    id: 's-5d',
    name: 'write_file',
    verb: '写文件',
    argsText: '{"path":"notes/archive.md"}',
    brief: '',
    status: 'err',
    durMs: 90,
    seq: 6.3,
    resultFull: JSON.stringify({ ok: false, message: '磁盘配额已满，这份没有写成' })
  }),
  mkStep({
    id: 's-6',
    name: 'query_audit_log',
    verb: '查询审计',
    argsText: '{"limit":20}',
    brief: '',
    resultFull: JSON.stringify({ message: '权限不足：缺少 audit:log:list 查询权限' }),
    status: 'err',
    durMs: 180,
    seq: 7
  })
];

const answerMd = [
  '周报已生成并写入 [weekly-report.md](notes/weekly-report.md)，共 42 行。',
  '',
  '| 任务 | 状态 | 数量 |',
  '| --- | --- | --- |',
  '| 季度核对 | 审核中 | 12 |',
  '| 周报提交 | 已完成 | 3 |',
  '',
  '```mermaid',
  'graph TD; A[待办] --> B[汇总]; B --> C[写入文件];',
  '```',
  '',
  '另一份 [不存在的文件](notes/missing.md) 只在正文里，不会出预览卡。'
].join('\n');

export const turnFixture: AssistantTurn = {
  id: 'turn-gallery-1',
  question: '帮我把本周待办整理成周报，写到 notes/weekly-report.md。',
  phase: 'done',
  thinkText: '先查待办，再做汇总。注意周报只写已完成与进行中，风险单独一段。',
  thinkDone: true,
  thinkActive: true,
  thinkDurMs: 3200,
  thinkSegs: [
    mkSeg({
      id: 'seg-1',
      text: '先查待办，再做汇总。注意周报只写已完成与进行中，风险单独一段。',
      seq: 1,
      durMs: 3200
    })
  ],
  steps: turnSteps,
  textSegs: [{ id: 'tx-1', text: answerMd, seq: 8, done: true }],
  bufText: '',
  shownLen: answerMd.length,
  streamDone: true,
  answerHtml: renderMd(answerMd),
  errorMsg: '',
  errorCode: '',
  costYuan: 0.12,
  costSource: 'PREPAID',
  costCredits: 12,
  costWalletYuan: null,
  costEstimated: false,
  costInputTokens: null,
  costOutputTokens: null,
  tokens: 4820,
  memInjected: { count: 1, chars: 96 },
  memUpdated: [],
  stamp: new Date(stampMs).toISOString(),
  startedAt: stampMs,
  durMs: 8600,
  toolCalls: turnSteps.length,
  hitl: null,
  plan: null,
  elicitations: [],
  askUsers: [],
  askReceipts: []
};

/* ===== 2026-12-20 过程行时间线（Q1–Q7）视觉验收样例 =====
 * 15 项穿插样例 = 拍板页「同一套数据」：思考 → 合并行（10 查 2 跑 4 改）→ 待办 2/7 → 合并行（11 查 3 跑 1 改）
 * → 正文 → 纯改文件行（3 个文件名）→ 待办 4/7 → 思考 → 合并行（3 查 3 跑 7 改）→ 正文 → 单步「已执行 1 命令」
 * → 待办 5/7 → 合并行（2 跑 1 改）→ 正文 → 单步「已读取 guide-1440-rev.png」。
 * 只用于 DEV 画廊（生产构建不注册路由），不发请求、不写数据。 */

const P1 = '先把改法定下来：示例命令补上缺的参数，长图改成通栏排、不再挤成两栏；其余页面只改错字，不动版式。';
const P2 = '正文已经全部换完，现在收尾：补两处旧叫法、把检查脚本升到新版再跑一遍，然后逐张读图核对。';
const P3 = '检查已全部通过：两种屏宽都没有横向溢出，59 张图全部加载，13 类故意制造的故障全部被拦到。';

const PLAN_T1 = [
  '确认需求与范围',
  '列出要重出的图',
  '重出 21 张最佳方案 UI 图（1440+390，自动版状态）与 6 张 1:1 细节截图',
  '重出 21 张全状态 UI 图',
  '补 6 张 1:1 细节截图',
  '画 4 张流程图',
  '逐张读图核对'
];
const PLAN_T2 = [
  '确认需求与范围',
  '列出要改的节',
  '页头改 v1.3',
  '术语改 v1.3',
  '使用手册改 v1.3：页头/术语/示例命令/长图排法逐节重写',
  '示例命令改 v1.3',
  '长图排法改通栏'
];
const PLAN_T3 = [
  '确认需求与范围',
  '列出要改的期望值',
  '检查脚本改 v1.3 期望值',
  '跑 1440',
  '跑 390',
  '检查脚本改 v1.3 期望值并跑 1440/390 + 变量对照',
  '变量对照'
];

const H_OLD_TEXT = ['旧文案一', '旧文案二', '旧文案三'].join('\n');
const H_NEW_TEXT = Array.from({ length: 12 }, (_, i) => `新文案${i + 1}`).join('\n');

function fileOk(path: string, extra: Record<string, unknown> = {}): string {
  return JSON.stringify({
    ok: true,
    path,
    name: path.split('/').pop(),
    bytes: 1200,
    lines: 40,
    version: 2,
    modifiedAt: stampMs,
    message: `已写入 ${path}`,
    ...extra
  });
}

function readStepAt(id: string, path: string, seq: number): AssistantStep {
  return mkStep({
    id,
    name: 'read_file',
    verb: '读文件',
    argsText: JSON.stringify({ path }),
    brief: '',
    status: 'ok',
    durMs: 120,
    seq,
    resultFull: fileOk(path)
  });
}

function searchStepAt(id: string, pattern: string, seq: number): AssistantStep {
  return mkStep({
    id,
    name: 'search_files',
    verb: '搜索文件',
    argsText: JSON.stringify({ pattern }),
    brief: '4 处',
    status: 'ok',
    durMs: 90,
    seq,
    resultFull: JSON.stringify({ ok: true, matches: 4 })
  });
}

function execStepAt(id: string, command: string, seq: number): AssistantStep {
  return mkStep({
    id,
    name: 'execute',
    verb: '运行脚本',
    argsText: JSON.stringify({ command }),
    brief: '退出码 0',
    status: 'ok',
    durMs: 800,
    seq,
    resultFull: JSON.stringify({ ok: true, exitCode: 0, stdout: 'ok' })
  });
}

function editStepAt(
  id: string,
  path: string,
  seq: number,
  status: AssistantStep['status'] = 'ok',
  oldText = '旧内容',
  newText = '新内容'
): AssistantStep {
  return mkStep({
    id,
    name: 'edit_file',
    verb: '改文件',
    argsText: JSON.stringify({ path, old_text: oldText, new_text: newText }),
    brief: '',
    status,
    durMs: 140,
    seq,
    resultFull: status === 'run' ? '' : fileOk(path, { version: 3, message: `已改好 ${path}` })
  });
}

function todoAt(id: string, seq: number, list: string[], doneCount: number): AssistantStep {
  const items = list.map((content, i) => ({
    content,
    status: i < doneCount ? 'completed' : i === doneCount ? 'in_progress' : 'pending'
  }));
  return mkStep({
    id,
    name: 'todo_write',
    verb: '更新待办',
    argsText: JSON.stringify({ todos: JSON.stringify(items) }),
    brief: '',
    status: 'ok',
    durMs: 18,
    seq
  });
}

function buildInterleaved(): { steps: AssistantStep[]; textSeqs: [number, number, number]; think2Seq: number } {
  const out: AssistantStep[] = [];
  let s = 2;
  // A 组：10 查阅 + 2 命令 + 4 文件 = 16 步（seq 2–17）
  ['guide.md', 'readme.md', 'check.cjs', 'style.scss', 'zh-CN.ts', 'index.html', 'docs/guide.md'].forEach((p, i) =>
    out.push(readStepAt(`a-r${i}`, p, s++))
  );
  out.push(searchStepAt('a-s1', '长图', s++));
  out.push(
    mkStep({
      id: 'a-w1',
      name: 'web_search',
      verb: '联网搜索',
      argsText: '{"query":"通栏排版规范"}',
      brief: '3 条',
      status: 'ok',
      durMs: 500,
      seq: s++,
      resultFull: '{"results":[]}'
    })
  );
  out.push(
    mkStep({
      id: 'a-l1',
      name: 'list_files',
      verb: '列文件',
      argsText: '{}',
      brief: '12 个文件',
      status: 'ok',
      durMs: 40,
      seq: s++,
      resultFull: '{"files":[]}'
    })
  );
  out.push(execStepAt('a-e1', 'node gate.cjs --vw 1440', s++));
  out.push(execStepAt('a-e2', 'node gate.cjs --vw 390', s++));
  ['guide.md', 'check.cjs', 'style.scss', 'index.html'].forEach((p, i) => out.push(editStepAt(`a-ed${i}`, p, s++)));
  // 待办 2/7（seq 18）
  out.push(todoAt('t-1', s++, PLAN_T1, 2));
  // B 组：11 查阅 + 3 命令 + 1 文件 = 15 步（seq 19–33）
  ['guide-terms.html', 'guide-best.html', 'readme.md', 'zh-CN.ts', 'docs/guide.md', 'check.cjs', 'style.scss', 'index.html'].forEach(
    (p, i) => out.push(readStepAt(`b-r${i}`, p, s++))
  );
  out.push(searchStepAt('b-s1', '旧叫法', s++));
  out.push(
    mkStep({
      id: 'b-w1',
      name: 'web_search',
      verb: '联网搜索',
      argsText: '{"query":"旧叫法 替换"}',
      brief: '2 条',
      status: 'ok',
      durMs: 420,
      seq: s++,
      resultFull: '{"results":[]}'
    })
  );
  out.push(
    mkStep({
      id: 'b-l1',
      name: 'list_files',
      verb: '列文件',
      argsText: '{}',
      brief: '12 个文件',
      status: 'ok',
      durMs: 40,
      seq: s++,
      resultFull: '{"files":[]}'
    })
  );
  out.push(execStepAt('b-e1', 'node gate.cjs --vw 1440', s++));
  out.push(execStepAt('b-e2', 'node gate.cjs --vw 390', s++));
  out.push(execStepAt('b-e3', 'node count-assets.cjs', s++));
  out.push(editStepAt('b-ed1', 'guide.md', s++));
  // 正文 p1（seq 34）
  const p1 = s++;
  // C 组：纯改文件 3 步（seq 35–37）
  ['guide-header.html', 'guide-terms.html', 'guide-best.html'].forEach((p, i) => out.push(editStepAt(`c-ed${i}`, p, s++)));
  // 待办 4/7（seq 38）；思考 2（seq 39）
  out.push(todoAt('t-2', s++, PLAN_T2, 4));
  const think2Seq = s++;
  // D 组：3 查阅 + 3 命令 + 7 文件 = 13 步（seq 40–52）
  ['guide-header.html', 'docs/guide.md', 'readme.md'].forEach((p, i) => out.push(readStepAt(`d-r${i}`, p, s++)));
  out.push(execStepAt('d-e1', 'node gate.cjs --vw 1440', s++));
  out.push(execStepAt('d-e2', 'node gate.cjs --vw 390', s++));
  out.push(execStepAt('d-e3', 'node gate.cjs --all', s++));
  ['guide-header.html', 'guide-terms.html', 'guide-best.html', 'readme.md', 'check.cjs', 'style.scss', 'zh-CN.ts'].forEach((p, i) =>
    out.push(editStepAt(`d-ed${i}`, p, s++))
  );
  // 正文 p2（seq 53）
  const p2 = s++;
  // 单步「已执行 1 命令」（seq 54）
  out.push(execStepAt('g-1', 'node gate.cjs --mut break-anchor', s++));
  // 待办 5/7（seq 55）
  out.push(todoAt('t-3', s++, PLAN_T3, 5));
  // H 组：2 命令 + 1 改文件（seq 56–58；live 样例会把 h-ed1 改成运行中）
  out.push(execStepAt('h-e1', 'node gate.cjs --all', s++));
  out.push(execStepAt('h-e2', 'node gate.cjs --mut drop-option', s++));
  out.push(editStepAt('h-ed1', 'zh-CN.ts', s++, 'ok', H_OLD_TEXT, H_NEW_TEXT));
  // 正文 p3（seq 59）；单步「已读取 guide-1440-rev.png」（seq 60）
  const p3 = s++;
  out.push(readStepAt('r-1', 'guide-1440-rev.png', s++));
  return { steps: out, textSeqs: [p1, p2, p3], think2Seq };
}

const interleavedBuilt = buildInterleaved();
const interleavedAnswer = [P1, P2, P3].join('\n\n');

export const turnInterleavedFixture: AssistantTurn = {
  ...turnFixture,
  id: 'turn-gallery-interleaved',
  question: '给使用手册补图并改 v1.3。',
  phase: 'done',
  thinkText: '先确认范围与要改的图，再逐节动手。\n\n正文改完，收尾补旧叫法并跑检查。',
  thinkDone: true,
  thinkActive: true,
  thinkDurMs: 15000,
  thinkSegs: [
    mkSeg({ id: 'iseg-1', text: '先确认范围与要改的图，再逐节动手。', seq: 1, durMs: 6000 }),
    mkSeg({ id: 'iseg-2', text: '正文改完，收尾补旧叫法并跑检查。', seq: interleavedBuilt.think2Seq, durMs: 9000 })
  ],
  steps: interleavedBuilt.steps,
  textSegs: [
    { id: 'itx-1', text: P1, seq: interleavedBuilt.textSeqs[0], done: true },
    { id: 'itx-2', text: P2, seq: interleavedBuilt.textSeqs[1], done: true },
    { id: 'itx-3', text: P3, seq: interleavedBuilt.textSeqs[2], done: true }
  ],
  bufText: interleavedAnswer,
  shownLen: interleavedAnswer.length,
  streamDone: true,
  answerHtml: renderMd(interleavedAnswer),
  durMs: 92000,
  toolCalls: interleavedBuilt.steps.length
};

const liveSteps = interleavedBuilt.steps
  .filter((st) => typeof st.seq === 'number' && st.seq <= 58)
  .map((st) => (st.id === 'h-ed1' ? { ...st, status: 'run' as const, resultFull: '' } : st));
const liveAnswer = [P1, P2].join('\n\n');

export const turnLiveFixture: AssistantTurn = {
  ...turnInterleavedFixture,
  id: 'turn-gallery-live',
  phase: 'acting',
  steps: liveSteps,
  textSegs: [
    { id: 'itx-1', text: P1, seq: interleavedBuilt.textSeqs[0], done: true },
    { id: 'itx-2', text: P2, seq: interleavedBuilt.textSeqs[1], done: true }
  ],
  bufText: liveAnswer,
  shownLen: liveAnswer.length,
  streamDone: true,
  answerHtml: renderMd(liveAnswer),
  durMs: 0,
  startedAt: Date.now() - 112000,
  toolCalls: liveSteps.length
};
