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
  bufText: '',
  shownLen: 0,
  streamDone: true,
  answerHtml: renderMd(answerMd),
  errorMsg: '',
  errorCode: '',
  costYuan: 0.12,
  costSource: 'PREPAID',
  costCredits: 12,
  costWalletYuan: null,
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
