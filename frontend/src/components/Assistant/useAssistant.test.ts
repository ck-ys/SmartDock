/**
 * 助手回合状态机单测（批E Task E2）。
 * 判据：AGUI 事件桥（思考/工具/正文/终态/HITL interrupt）；打字机合帧追赶；
 * 队列六条（排队/草稿自动排队/暂停收敛/答完回执/提前/移除）；停止幂等；须知门拦截。
 */
import { describe, expect, it, vi, beforeEach } from 'vitest';
import type { AguiHandlers } from '@/api/smartdock/assistant/types';

// 可控假客户端：测试手动驱动 handlers 与 done
let liveHandlers: AguiHandlers | null = null;
let resolveDone: ((r: 'finished' | 'error' | 'stopped' | 'disconnected') => void) | null = null;
let stopCalls = 0;
let lastInput: { resume?: Array<{ interruptId: string; status: string }>; forwardedProps?: Record<string, unknown> } | null = null;
/** OCR 回修：捕获 client 选项，供测试触发断流重试（onRetry） */
let clientOpts: { onRetry?: (attempt: number, delayMs: number, reason?: 'network' | 'stall') => void } | null = null;
/** G1（2026-12-01 查漏板）：停止请求上行的 [threadId, runId]——验「只停对得上的那一轮」 */
const stopRunCalls: Array<[string, string | undefined]> = vi.hoisted(() => []);
/** Q7 D3 回执签发次数：用于验证 30 分钟缓存复用，不强制每轮换票 */
const ticketIssue = vi.hoisted(() => ({ calls: 0 }));
// 项目工作区（FE-2）：useAssistant 现引入 folderWorkspaceStore→folder API→request→router→window；node 环境需挡住这条请求链，断言不变
vi.mock('@/api/smartdock/assistant/folder', () => ({
  listFolders: vi.fn(async () => []),
  getFolderInfo: vi.fn(async () => null),
  renameFolder: vi.fn(),
  pinFolder: vi.fn(),
  archiveFolder: vi.fn(),
  updateFolderIcon: vi.fn()
}));
vi.mock('@/api/smartdock/ai', () => ({
  issueAssistantFullAccessTicket: async () => {
    ticketIssue.calls += 1;
    return { code: 200, data: { ticket: 'tk-test', expiresAt: Date.now() + 1_800_000, ttlSeconds: 1800 } };
  }
}));
vi.mock('@/utils/auth', () => ({ getToken: () => 'test-token' }));
vi.mock('@/api/smartdock/assistant/aguiClient', () => ({
  createAguiClient: (_opts: unknown) => {
    clientOpts = _opts as typeof clientOpts;
    return {
    startTurn: (_input: unknown, handlers: AguiHandlers) => {
      liveHandlers = handlers;
      lastInput = _input as { resume?: Array<{ interruptId: string; status: string }>; forwardedProps?: Record<string, unknown> };
      const done = new Promise<'finished' | 'error' | 'stopped' | 'disconnected'>((resolve) => {
        resolveDone = resolve;
      });
      return {
        stop: () => {
          stopCalls += 1;
        },
        done
      };
    }
    };
  }
}));
// 思考链路批(1008)：REST 桶 '@/api/smartdock/assistant' 会拉起 utils/request→router→window
// （node 环境无 window，文件级导入失败=存量假红）——mock 掉恢复本文件可运行
// 稳流① Q8①：追问拉取可控应答器（聚焦补拉用例）
let todoResponder: (() => unknown) | null = null;
let followupResponder: ((threadId?: string) => unknown) | null = null;
/** G6 多审回修：RAW 错误对账用的计划状态应答器 */
let planStateResponder: (() => unknown) | null = null;
/** 第四档收尾卡的撤回：记下撤回请求打到哪个账本行 */
const revokeCalls: string[] = vi.hoisted(() => []);
vi.mock('@/api/smartdock/assistant', () => ({
  getPendingHitl: async () => ({ data: [] as unknown[] }),
  getConversationTodo: async () => (todoResponder ? todoResponder() : { code: 200, msg: 'ok', data: [] }),
  getFollowups: async (threadId?: string) => (followupResponder ? followupResponder(threadId) : { code: 200, msg: 'ok', data: {} }),
  getAssistantPlanState: async () =>
    planStateResponder ? planStateResponder() : { code: 200, msg: 'ok', data: { status: 'none' } },
  stopAssistantRun: async (threadId: string, runId?: string) => {
    stopRunCalls.push([threadId, runId]);
  },
  revokeAssistantAction: async (id: string) => {
    revokeCalls.push(id);
    return { code: 200, msg: '操作成功', data: '已撤回' };
  }
}));

import { useAssistant, retryAfterFromMessage } from './useAssistant';
import { clearFullAccessTicket } from './fullAccessTicket';
import { filePanel } from './filePanel';
import { autoDoneView } from './autoDoneCard';

/** 手动帧时钟：收集 tick 由测试驱动（打字机合帧） */
function manualTicker() {
  const ticks: Array<() => void> = [];
  return {
    ticker: (fn: () => void) => {
      ticks.push(fn);
      return () => undefined;
    },
    drain: () => {
      // 同一 tick 反复执行到收敛（模拟 rAF 多帧；追赶 35%/帧）
      while (ticks.length > 0) {
        const fn = ticks.shift() as () => void;
        for (let i = 0; i < 200; i++) {
          fn();
        }
      }
    }
  };
}

function setup() {
  liveHandlers = null;
  lastInput = null;
  const t = manualTicker();
  const toasts: string[] = [];
  let draft = '';
  const a = useAssistant({
    ticker: t.ticker,
    onToast: (x) => toasts.push(x),
    getDraft: () => draft,
    clearDraft: () => {
      draft = '';
    }
  });
  return { a, toasts, drain: t.drain, setDraft: (s: string) => (draft = s) };
}

async function waitStart() {
  await vi.waitFor(() => expect(liveHandlers).toBeTruthy());
}

function finishTurn() {
  resolveDone?.('finished');
}

/** 手动停止：真实 client 停止路径 resolve 'stopped'，fake 同口径 */
function stopTurn() {
  resolveDone?.('stopped');
}

/** 批W2：非 act_ 的 ASK 工具帧（真实 metadata 形态，reason=tool_call）——自主权
 *  机器只对这类工具生效（act_* 写操作 SPEC §3.1' 一律强制确认，见下方专项用例）。
 *  写文件拍板板 Q7-1 的用例（文件末尾）也用它造 write_file / edit_file / list_files 的卡 */
function interruptAskTool(toolName: string, callId: string, effectiveAutoLevel = 'full') {
  liveHandlers!.onFinished?.({
    type: 'interrupt',
    interrupts: [
      {
        id: `th-1:${callId}`,
        toolCallId: callId,
        reason: 'tool_call',
        message: '确认执行',
        metadata: { toolName, toolInput: {}, effectiveAutoLevel }
      }
    ]
  });
}

beforeEach(() => {
  todoResponder = null;
  followupResponder = null;
  planStateResponder = null;
  lastInput = null;
  liveHandlers = null;
  clientOpts = null;
  resolveDone = null;
  stopCalls = 0;
  stopRunCalls.length = 0;
  ticketIssue.calls = 0;
  clearFullAccessTicket();
  vi.clearAllTimers();
});

describe('AGUI 事件桥', () => {
  it('完整回合：思考→工具→正文→RUN_FINISHED 渲染 md', async () => {
    const { a, drain } = setup();
    a.state.gateDone = true;
    a.send('我有哪些待办？');
    await Promise.resolve();
    const turn = a.cur()!;
    expect(turn.phase).toBe('thinking');

    liveHandlers!.onReasoningDelta?.('m1', '用户想查待办，');
    liveHandlers!.onReasoningDelta?.('m1', '调用 query_my_todos');
    liveHandlers!.onReasoningEnd?.('m1');
    expect(turn.thinkText).toContain('query_my_todos');
    expect(turn.thinkDone).toBe(true);

    liveHandlers!.onToolStart?.('tc1', 'query_my_todos');
    liveHandlers!.onToolArgs?.('tc1', '{"status":"PENDING"}');
    liveHandlers!.onToolResult?.('tc1', '{"total":3,"items":[]}');
    expect(turn.steps).toHaveLength(1);
    expect(turn.steps[0].verb).toBe('查待办');
    expect(turn.steps[0].status).toBe('ok');

    liveHandlers!.onTextStart?.('m2', 'assistant');
    liveHandlers!.onTextDelta?.('m2', '你有 **3 条**待办');
    liveHandlers!.onTextEnd?.('m2');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    drain();
    expect(turn.phase).toBe('done');
    expect(turn.answerHtml).toContain('<strong>3 条</strong>');
    expect(a.historyRef.filter((m) => m.role === 'user')).toHaveLength(1);
  });

  it('断流重试重放正文：清掉旧 messageId→段映射，按重放内容重建正文段（OCR P1）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('重试正文');
    await Promise.resolve();
    const turn = a.cur()!;
    // 同类输入覆盖两段交错：两段都在未闭合时被重试打断
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextDelta?.('m1', '旧的半截');
    liveHandlers!.onTextStart?.('m2', 'assistant');
    liveHandlers!.onTextDelta?.('m2', '旧的第二段');
    expect(turn.textSegs).toHaveLength(2);

    // AU-10 断流重试：onRetry 清空本轮累积，客户端随后用同一组 handlers 全量重播
    clientOpts!.onRetry?.(1, 100, 'network');
    expect(turn.textSegs).toHaveLength(0);
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextDelta?.('m1', '重放后的正文');
    liveHandlers!.onTextStart?.('m2', 'assistant');
    liveHandlers!.onTextDelta?.('m2', '重放后的第二段');

    expect(turn.textSegs).toHaveLength(2);
    expect(turn.textSegs.map((s) => s.text)).toEqual(['重放后的正文', '重放后的第二段']);
  });

  it('工具失败判定与 RUN_ERROR 终态', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('查逾期');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onToolStart?.('tc9', 'query_deadline_alerts');
    liveHandlers!.onToolResult?.('tc9', '{"error":"TIMEOUT"}');
    expect(turn.steps[0].status).toBe('err');
    liveHandlers!.onRunError?.('查询超时了', 'TIMEOUT');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.phase).toBe('error');
    // 常规「失败自动重试」默认开：首轮失败会标注，再以新回合重跑一次（最多 1 次）
    expect(turn.errorMsg).toBe('查询超时了（已自动重试一次）');
  });

  it('二站 T4：契约错误按 code 精确识别 → 人话 toast 指路重发（禁止文本匹配）', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('继续催');
    await Promise.resolve();
    const turn = a.cur()!;
    // T0 实测帧：code=AGUI_INTERRUPT_CONTRACT_ERROR，message 是框架英文原文——不得透给用户
    liveHandlers!.onRunError?.('Thread has unresolved interrupts; RunAgentInput.resume must address all of them', 'AGUI_INTERRUPT_CONTRACT_ERROR');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.phase).toBe('error');
    expect(turn.errorMsg).toBe('上一次的确认已失效，再发一遍就好');
    expect(toasts).toContain('上一次的确认已失效，再发一遍就好');
    // 普通错误话术不受影响（同 message 不同 code 不误判）
    const { a: a2 } = setup();
    a2.state.gateDone = true;
    a2.send('再问');
    await Promise.resolve();
    const turn2 = a2.cur()!;
    liveHandlers!.onRunError?.('Thread has unresolved interrupts; RunAgentInput.resume must address all of them', 'PROVIDER_ERROR');
    resolveDone?.('error');
    await vi.waitFor(() => expect(a2.state.sending).toBe(false));
    expect(turn2.errorMsg).toContain('unresolved interrupts');
  });

  it('业务批7 Q16-③：重启毒化暂停错（无 code 英文帧）→ 窄前缀兜底人话 + 收卡', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('论文mcp有哪些');
    await Promise.resolve();
    const turn = a.cur()!;
    // 用户实测帧：CallExecution 深处抛出、不带结构化 code——code 精确匹配够不到
    liveHandlers!.onRunError?.(
      'Agent is paused for human-in-the-loop confirmation: the following tool call(s) are in ASKING state [web_search (id=call_ee727af)]',
      'RUN_ERROR'
    );
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.phase).toBe('error');
    expect(turn.errorMsg).toBe('上一步的确认卡住了，再发一遍就好');
    expect(toasts).toContain('上一步的确认卡住了，再发一遍就好');
    // 相似但不同源的英文错误不误判（前缀必须严格命中）
    const { a: a3 } = setup();
    a3.state.gateDone = true;
    a3.send('再问');
    await Promise.resolve();
    const turn3 = a3.cur()!;
    liveHandlers!.onRunError?.('An agent is paused for maintenance window', 'OTHER');
    resolveDone?.('error');
    await vi.waitFor(() => expect(a3.state.sending).toBe(false));
    expect(turn3.errorMsg).toContain('maintenance window');
  });

  it('Q7-B：429 限流写入 retryAfterAt 与倒计时起点，不自动重试', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('再问一次');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onRunError?.('请求太频繁', '429', { retryAfter: 12, status: 429 });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.phase).toBe('error');
    expect(turn.errorCode).toBe('429');
    expect(turn.errorMsg).toBe('请求太频繁，被限流了');
    expect(turn.retryAfterAt).toBeTruthy();
    const left = (turn.retryAfterAt as number) - Date.now();
    expect(left).toBeGreaterThan(9000);
    expect(left).toBeLessThanOrEqual(12000);
    expect(toasts).toContain('请求太频繁，被限流了');
    expect(a.state.turns).toHaveLength(1);
  });

  it('Q7-B 回修：每日额度/管理员暂停的 429 保留原文、不设倒计时、不标限流', async () => {
    const cases = [
      '今日对话额度已用完（每人每日 20 回合），明日 0 点自动恢复',
      '本租户今日 AI 助手预算已用完，明日 0 点自动恢复',
      '管理员已暂停你的 AI 助手使用，如有疑问请联系管理员',
      '今天的个人积分已用完了（100 积分），明日 0 点恢复。'
    ];
    for (const msg of cases) {
      const { a } = setup();
      a.state.gateDone = true;
      a.send('再问一次');
      await Promise.resolve();
      const turn = a.cur()!;
      liveHandlers!.onRunError?.(msg, '429');
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
      expect(turn.phase).toBe('error');
      expect(turn.errorMsg).toBe(msg);
      expect(turn.rateLimited).toBe(false);
      expect(turn.retryAfterAt).toBeUndefined();
    }
  });

  it('Q7-B 回修：服务商频率上限的 429 仍按限流处理（带 429 字样不误判为额度拦截）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('再问一次');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onRunError?.('模型额度或频率已到上限（服务商回了 429）。可以在输入框敲「/模型」换一个模型，或稍后再试', '429');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.rateLimited).toBe(true);
    expect(turn.errorMsg).toBe('请求太频繁，被限流了');
    expect(turn.retryAfterAt).toBeTruthy();
  });

  it('D6 合并：无 Retry-After 响应头时读文案里的「约 N 秒」，响应头优先', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('再问一次');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onRunError?.('当前使用人数较多，请稍后再试（约 8 秒后再试）', '429');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.rateLimited).toBe(true);
    const left = (turn.retryAfterAt as number) - Date.now();
    expect(left).toBeGreaterThan(6000);
    expect(left).toBeLessThanOrEqual(8000);

    expect(retryAfterFromMessage('模型额度或频率已到上限（服务商回了 429），约 12 秒后可再试')).toBe(12);
    expect(retryAfterFromMessage('没有秒数')).toBeUndefined();

    const { a: a2 } = setup();
    a2.state.gateDone = true;
    a2.send('再问一次');
    await Promise.resolve();
    const turn2 = a2.cur()!;
    liveHandlers!.onRunError?.('当前使用人数较多，请稍后再试（约 30 秒后再试）', '429', { retryAfter: 5, status: 429 });
    finishTurn();
    await vi.waitFor(() => expect(a2.state.sending).toBe(false));
    const left2 = (turn2.retryAfterAt as number) - Date.now();
    expect(left2).toBeGreaterThan(3000);
    expect(left2).toBeLessThanOrEqual(5000);
  });

  it('HITL interrupt：RUN_FINISHED 真实形态 interrupts[].id → waiting + 确认卡数据', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('催一下 022 班');
    await Promise.resolve();
    const turn = a.cur()!;
    // 真实 SSE 帧形态（agentscope 2.0.3 Jackson）：outcome.interrupts[0].id = threadId:toolCallId
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [{ id: 'th-1:call_00_abc', toolCallId: 'call_00_abc', reason: 'act_remind', message: '将给 12 人发催办' }]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.phase).toBe('waiting');
    // resume 契约键=Interrupt.id 复合键（E2E 实证：纯 toolCallId 会被服务端 must-cover 拒）
    expect(turn.hitl?.interruptId).toBe('th-1:call_00_abc');
    expect(turn.hitl?.pendingIds).toEqual(['th-1:call_00_abc']);
    expect(turn.hitl?.reason).toBe('act_remind');
    expect(turn.hitl?.message).toContain('12 人');
  });

  it('弃卡改问防御分支：新回合创建须扫掉旧 pending 确认卡（E2E 2026-10-10 实证；稳流① 2026-10-20 改道）', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('催一下 022 班');
    await Promise.resolve();
    const turnA = a.cur()!;
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [{ id: 'th-1:call_00_z', toolCallId: 'call_00_z', reason: 'act_remind', message: '确认执行' }]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turnA.phase).toBe('waiting');
    expect(turnA.hitl?.cardState).toBe('pending');
    // 波B(d7753e3 2026-10-19)起 send() 有 pending 卡直接拦（停靠区锁输入框口径）——
    // 先验证拦截生效，再改走仍开放的队列直发口（queueGo→runTurn 不过 send 闸）
    a.send('直接再问一句');
    expect(a.cur()).toBe(turnA);
    expect(toasts).toContain('请先确认或取消上面的操作，再继续提问');
    a.state.queue.push({ text: '一句话回答：天空为什么是蓝色', pendingId: 9001 });
    a.queueGo(0);
    await Promise.resolve();
    const turnB = a.cur()!;
    expect(turnB).not.toBe(turnA);
    resolveDone?.('finished');
    await vi.waitFor(() => expect(turnB.phase).toBe('done'));
    // 旧 pending 卡不得留屏成僵尸（runTurn 入口 sweep——glm53 P2-4 双待确认卡防线）
    expect(turnA.hitl?.cardState).toBe('done');
    expect(turnA.hitl?.cancelled).toBe(true);
  });

  it('CF-1：interrupt metadata 带 toolName/toolInput（字符串形态归一）→ 确认卡富卡数据', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('催一下数学作业');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-1:call_00_rem',
          toolCallId: 'call_00_rem',
          reason: 'tool_call',
          message: '确认执行 act_remind',
          metadata: {
            'agentscope.interruptKind': 'permission_confirm',
            toolName: 'act_remind',
            toolInput: '{"mission_id":"2092652290059091970","topic_id":"204","message":"请尽快提交"}'
          }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.hitl?.toolName).toBe('act_remind');
    expect(turn.hitl?.toolInput).toEqual({
      mission_id: '2092652290059091970',
      topic_id: '204',
      message: '请尽快提交'
    });
  });

  it('CF-1 精度防线：dcsToolInput 字符串镜像优先；无镜像且 19 位 id 是 JSON 数字（前端必被取整）→ toolInput 置空降级通用卡', async () => {
    // ① 镜像在场：topic_id 数字形态也不影响，取镜像的精确字符串
    const { a } = setup();
    a.state.gateDone = true;
    a.send('催一下数学作业');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-1:call_00_rem',
          metadata: {
            toolName: 'act_remind',
            toolInput: { mission_id: '2092652290059091970', topic_id: 2080604413476536300 },
            dcsToolInput: { mission_id: '2092652290059091970', topic_id: '2080604413476536326' }
          }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.hitl?.toolInput).toEqual({
      mission_id: '2092652290059091970',
      topic_id: '2080604413476536326'
    });

    // ② 镜像缺失 + topic_id 数字：editedArgs 回声不可信 → toolInput 必须为空（富卡降级）
    const { a: a2 } = setup();
    a2.state.gateDone = true;
    a2.send('再催');
    await Promise.resolve();
    const turn2 = a2.cur()!;
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-2:call_00_rem',
          metadata: {
            toolName: 'act_remind',
            toolInput: { mission_id: '2092652290059091970', topic_id: 2080604413476536300 }
          }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a2.state.sending).toBe(false));
    expect(turn2.hitl?.toolInput).toBeUndefined();
  });

  it('批W3 回修：审核卡（镜像全字符串形态）remark 编辑 → editedArgs 全量替换回传 remark 键', async () => {
    // 三审 dsflash P0 语境补充：dcsToolInput 镜像把 pass 变 "false" 字符串——
    // 本用例钉住镜像形态下 remark 编辑链（editedArgs 以镜像为底座全量替换）
    const { a } = setup();
    a.state.gateDone = true;
    a.send('帮我退回这条提交');
    await Promise.resolve();
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-1:call_00_aud',
          toolCallId: 'call_00_aud',
          reason: 'tool_call',
          message: '确认执行',
          metadata: {
            toolName: 'act_audit',
            dcsToolInput:
              '{"mission_id":"2102341964054724610","trace_id":"2102341982388027394","submission_batch_id":"2102605923840184321","expected_submission_version":"1","pass":"false","remark":""}'
          }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    const hitl = a.cur()!.hitl!;
    expect(hitl.toolName).toBe('act_audit');
    // 镜像全字符串：pass 到卡层是 "false"（ConfirmCard 判定归一在组件层，此处钉数据形态）
    expect(hitl.toolInput?.pass).toBe('false');
    void a.resolveHitl(true, false, { remark: '表格第3行工号有误，请核对后重新提交' });
    await Promise.resolve();
    expect(lastInput?.resume).toEqual([
      {
        interruptId: 'th-1:call_00_aud',
        status: 'resolved',
        payload: {
          approved: true,
          editedArgs: {
            mission_id: '2102341964054724610',
            trace_id: '2102341982388027394',
            submission_batch_id: '2102605923840184321',
            expected_submission_version: '1',
            pass: 'false',
            remark: '表格第3行工号有误，请核对后重新提交'
          }
        }
      }
    ]);
  });

  it('批F2 表单卡：act_create_mission typed 镜像五字段 → formCreate 全量替换（蛇形键+mission_type 保持 number）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('帮我建一个信息收集任务');
    await Promise.resolve();
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-1:call_00_cre',
          toolCallId: 'call_00_cre',
          reason: 'tool_call',
          metadata: {
            toolName: 'act_create_mission',
            dcsToolInput: '{"mission_name":"办公用品需求表","mission_type":1,"begin_time":"2026-10-13 09:00","end_time":"","description":"季度需求摸底"}'
          }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    const hitl = a.cur()!.hitl!;
    expect(hitl.toolName).toBe('act_create_mission');
    // 批W3 镜像保型：mission_type 是 number（字符串会绑 @ToolParam Integer 静默 null）
    expect(hitl.toolInput?.mission_type).toBe(1);
    void a.resolveHitl(true, false, {
      formCreate: {
        missionName: '办公用品需求表（修订）',
        missionType: 2,
        beginTime: '',
        endTime: '2026-10-20 18:00:00',
        description: ''
      }
    });
    await Promise.resolve();
    // 五键蛇形全量替换（editedArgs 整体替换语义；空串=字段留空，后端 lenient 判空）
    expect(lastInput?.resume).toEqual([
      {
        interruptId: 'th-1:call_00_cre',
        status: 'resolved',
        payload: {
          approved: true,
          editedArgs: {
            mission_name: '办公用品需求表（修订）',
            mission_type: 2,
            begin_time: '',
            end_time: '2026-10-20 18:00:00',
            description: ''
          }
        }
      }
    ]);
  });

  it('批F 回修 P2-2：表单卡镜像缺失（无 dcsToolInput/toolInput）→ formCreate 五键仍构造完整 editedArgs，不静默丢弃', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('帮我建任务');
    await Promise.resolve();
    // 镜像缺失形态：metadata 只有 toolName（无 toolInput 镜像）——用户卡面编辑的字段
    // 若依赖镜像做底会被静默丢弃，按模型原始参数落库（glm53 批F 审查 P2-2）
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-1:call_00_nomirror',
          toolCallId: 'call_00_nomirror',
          reason: 'tool_call',
          metadata: { toolName: 'act_create_mission' }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    const hitl = a.cur()!.hitl!;
    expect(hitl.toolName).toBe('act_create_mission');
    expect(hitl.toolInput).toBeUndefined();
    void a.resolveHitl(true, false, {
      formCreate: {
        missionName: '无镜像场景任务',
        missionType: 1,
        beginTime: '2026-10-14 08:00:00',
        endTime: '2026-10-30 23:59:00',
        description: '全量直构'
      }
    });
    await Promise.resolve();
    // formCreate 五键即工具完整参数面——脱离 toolInput 前置条件直接构造
    expect(lastInput?.resume).toEqual([
      {
        interruptId: 'th-1:call_00_nomirror',
        status: 'resolved',
        payload: {
          approved: true,
          editedArgs: {
            mission_name: '无镜像场景任务',
            mission_type: 1,
            begin_time: '2026-10-14 08:00:00',
            end_time: '2026-10-30 23:59:00',
            description: '全量直构'
          }
        }
      }
    ]);
  });

  it('CF-1：确认卡编辑（删人+附言）→ resume payload.editedArgs 全量替换（键与 @ToolParam 同名）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('催一下数学作业');
    await Promise.resolve();
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        {
          id: 'th-1:call_00_rem',
          toolCallId: 'call_00_rem',
          metadata: {
            toolName: 'act_remind',
            toolInput: { mission_id: '2092652290059091970', topic_id: '204', message: '原始附言' }
          }
        }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    a.resolveHitl(true, false, { message: '改过的附言', targetUserIds: [101, 102] });
    await Promise.resolve();
    expect(lastInput?.resume).toEqual([
      {
        interruptId: 'th-1:call_00_rem',
        status: 'resolved',
        payload: {
          approved: true,
          editedArgs: {
            mission_id: '2092652290059091970',
            topic_id: '204',
            message: '改过的附言',
            target_user_ids: '101,102'
          }
        }
      }
    ]);
  });

  it('三审 P1-2：一 run 挂 2 interrupt → resume 全量覆盖（点击卡 resolved，未展示卡 cancelled）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('催办并发通知');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        { id: 'th-1:call_00_aaa', toolCallId: 'call_00_aaa', reason: 'act_remind', message: '将给 12 人发催办' },
        { id: 'th-1:call_01_bbb', toolCallId: 'call_01_bbb', reason: 'act_notify', message: '将发 3 条通知' }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.hitl?.pendingIds).toEqual(['th-1:call_00_aaa', 'th-1:call_01_bbb']);
    // 服务端 resume 集合全等校验（must-cover）：只回一张卡的 id 会被拒
    a.resolveHitl(true);
    await Promise.resolve();
    expect(lastInput?.resume).toEqual([
      { interruptId: 'th-1:call_00_aaa', status: 'resolved', payload: { approved: true } },
      { interruptId: 'th-1:call_01_bbb', status: 'cancelled' }
    ]);
    // 取消路径：全部 cancelled
    const { a: a2 } = setup();
    a2.state.gateDone = true;
    a2.send('再催');
    await Promise.resolve();
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [
        { id: 'th-2:call_00_ccc', toolCallId: 'call_00_ccc' },
        { id: 'th-2:call_01_ddd', toolCallId: 'call_01_ddd' }
      ]
    });
    finishTurn();
    await vi.waitFor(() => expect(a2.state.sending).toBe(false));
    a2.resolveHitl(false);
    await Promise.resolve();
    expect(lastInput?.resume).toEqual([
      { interruptId: 'th-2:call_00_ccc', status: 'cancelled' },
      { interruptId: 'th-2:call_01_ddd', status: 'cancelled' }
    ]);
  });

  it('打字机：delta 入 buffer，合帧追赶至全文后渲染', async () => {
    const { a, drain } = setup();
    a.state.gateDone = true;
    a.send('长回答');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextDelta?.('m1', '一'.repeat(100));
    liveHandlers!.onTextEnd?.('m1');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    drain();
    expect(turn.shownLen).toBe(100);
    expect(turn.answerHtml).toContain('一'.repeat(100));
  });
});

describe('队列六条（v3.18）', () => {
  it('BN-3 暂停后续发=立即派发队首（runTurn 直发，不等下一轮）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('第二问');
    expect(a.state.queue.map((q) => q.text)).toEqual(['第二问']);
    // 模拟用户中断：队列暂停
    a.state.queuePaused = true;
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    // 续发：queueResume 立即取队首发送
    a.queueResume();
    expect(a.state.queue.length).toBe(0);
    expect(a.state.queuePaused).toBe(false);
    expect(a.state.turns[a.state.turns.length - 1].question).toBe('第二问');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('③发送中排队不静默吞；答完自动逐条补发；⑥全部答完回执', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('第二问');
    a.send('第三问');
    expect(a.state.queue.map((q) => q.text)).toEqual(['第二问', '第三问']);
    expect(toasts[0]).toContain('已排队');

    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    // 200ms 后补发队首
    await new Promise((r) => setTimeout(r, 260));
    expect(a.state.queue.map((q) => q.text)).toEqual(['第三问']);
    expect(a.cur()!.question).toBe('第二问');
    // 收尾第二问 → 第三问 → 全部答完
    for (let i = 0; i < 2; i++) {
      liveHandlers!.onFinished?.(undefined);
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
      await new Promise((r) => setTimeout(r, 260));
    }
    expect(toasts.some((t) => t.includes('已全部答完'))).toBe(true);
    expect(a.state.queue).toHaveLength(0);
  });

  it('①答完补发队首前草稿自动排进队尾（字永远不丢）', async () => {
    const { a, toasts, setDraft } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('排队问');
    setDraft('我正在打的半句话');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 260));
    expect(a.state.queue.map((q) => q.text)).toEqual(['我正在打的半句话']);
    expect(toasts.some((t) => t.includes('已自动排队，不会丢'))).toBe(true);
  });

  it('②暂停态删光队列自动收敛恢复发送', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('q1');
    a.send('q2');
    a.stop(true);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(a.state.queuePaused).toBe(true);
    a.queueDrop(1);
    a.queueDrop(0);
    expect(a.state.queuePaused).toBe(false);
    expect(toasts.some((t) => t.includes('队列已清空'))).toBe(true);
  });

  it('④✎ 编辑排队消息：目标原位冻结，原草稿暂存不入队；保存原位替换 / 取消恢复；「立即」= 抢占', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('q1');
    a.send('q2');
    expect(a.queueEdit(0, '原草稿')).toBe('q1');
    expect(a.state.queue.map((q) => q.text)).toEqual(['q1', 'q2']);
    expect(a.state.queueEditing?.stashDraft).toBe('原草稿');
    // 编辑态冻结：不能立即发 / 调序越过正在编辑的那条
    a.queueGo(0);
    a.queueMove(0, 1);
    expect(a.state.queue.map((q) => q.text)).toEqual(['q1', 'q2']);
    // 取消：队列不变、恢复暂存草稿
    expect(a.queueEditCancel()).toBe('原草稿');
    expect(a.state.queueEditing).toBeNull();
    // 再次编辑并原位提交：不落到队尾，恢复暂存草稿
    a.queueEdit(1, '第二份草稿');
    expect(a.queueEditSubmit('q2 改')).toBe('第二份草稿');
    expect(a.state.queue.map((q) => q.text)).toEqual(['q1', 'q2 改']);
    expect(a.state.queueEditing).toBeNull();
    // 调序上移 / 立即抢占
    a.queueMove(1, -1);
    expect(a.state.queue.map((q) => q.text)).toEqual(['q2 改', 'q1']);
    a.queueGo(1); // sending 中：q1 不排队，停当前轮后抢在前面发
    expect(toasts.some((t) => t.includes('已停当前回答'))).toBe(true);
    expect(a.state.queue.map((q) => q.text)).toEqual(['q2 改']);
  });

  it('GLM54 P2：答完时队首正在编辑 → 自动续跑冻结；保存后自动续上队首，暂存草稿排回队尾', async () => {
    const { a, toasts, setDraft } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('q1');
    a.send('q2');
    // 进入编辑：宿主把目标原文回填输入框
    setDraft(a.queueEdit(0, '原草稿'));
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 260));
    // 队首正在编辑 → 冻结不续跑
    expect(a.state.queue.map((q) => q.text)).toEqual(['q1', 'q2']);
    expect(a.state.sending).toBe(false);
    // 保存并重发：原位替换，宿主回填暂存草稿；自动续跑队首（编辑正文不被当草稿再排一遍）
    setDraft(a.queueEditSubmit('q1 改'));
    await vi.waitFor(() => expect(a.state.sending).toBe(true));
    expect(a.cur()!.question).toBe('q1 改');
    expect(a.state.queue.map((q) => q.text)).toEqual(['q2', '原草稿']);
    expect(toasts.some((t) => t.includes('已自动排队，不会丢'))).toBe(true);
  });

  it('GLM54 P2：编辑中点取消 → 同样自动续跑队首，暂存草稿排回队尾', async () => {
    const { a, setDraft } = setup();
    a.state.gateDone = true;
    a.send('第一问');
    await Promise.resolve();
    a.send('q1');
    a.send('q2');
    setDraft(a.queueEdit(0, '原草稿'));
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 260));
    expect(a.state.queue.map((q) => q.text)).toEqual(['q1', 'q2']);
    // 取消：队列不变，宿主回填暂存草稿 → 续跑队首 q1
    setDraft(a.queueEditCancel());
    await vi.waitFor(() => expect(a.state.sending).toBe(true));
    expect(a.cur()!.question).toBe('q1');
    expect(a.state.queue.map((q) => q.text)).toEqual(['q2', '原草稿']);
  });
});

describe('停止与门', () => {
  it('停止幂等：连点无害，回合收敛 stopped 且部分回答保留', async () => {
    const { a, drain } = setup();
    a.state.gateDone = true;
    a.send('慢问题');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextDelta?.('m1', '部分回答');
    a.stop();
    a.stop();
    a.stop();
    stopTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    drain();
    expect(turn.phase).toBe('stopped');
    expect(turn.bufText).toBe('部分回答');
  });

  it('G1：停止带当前轮 runId（服务端只停对得上的那一轮）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('第一轮');
    await Promise.resolve();
    const rid = a.cur()!.runId;
    a.stop();
    await vi.waitFor(() => expect(stopRunCalls.length).toBe(1));
    expect(stopRunCalls[0]).toEqual([a.state.threadId, rid]);
  });

  it('▶ 继续说完=按原问题重发', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('原问题');
    await Promise.resolve();
    a.stop();
    stopTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    a.resumeSay();
    await Promise.resolve();
    expect(a.state.turns).toHaveLength(2);
    expect(a.cur()!.question).toBe('原问题');
  });

  it('须知门拦截首问，同意后原问题自动继续', async () => {
    const { a } = setup();
    a.send('我的待办');
    expect(a.state.turns).toHaveLength(0);
    expect(a.state.gatePendQ).toBe('我的待办');
    a.gateOk();
    await Promise.resolve();
    expect(a.state.gateDone).toBe(true);
    expect(a.cur()!.question).toBe('我的待办');
  });

  it('须知门同意后自动继续时透传挂起的 forwardedProps（专家首条 expertId 不在门后丢）', async () => {
    const { a } = setup();
    a.send('合同里付款条款有什么风险？');
    expect(a.state.turns).toHaveLength(0);
    a.gateOk({ expertId: 88 });
    await Promise.resolve();
    expect(a.state.gateDone).toBe(true);
    expect(a.cur()!.question).toBe('合同里付款条款有什么风险？');
    expect(lastInput!.forwardedProps?.expertId).toBe(88);
  });

  it('须知门放行保留挂起时的 stamp 与全部 fwd（思考档位/模型 pin/本条技能不因门卡丢失）', async () => {
    const { a } = setup();
    a.send('帮我审这份合同', '⚡ 快速', { thinkTier: 'fast', modelConfigId: 7, mentionedSkillIds: ['contract-review'] });
    expect(a.state.turns).toHaveLength(0);
    // 专家补带与门卡前暂存的 fwd 合并，不覆盖已存的 thinkTier/modelConfigId/mentionedSkillIds
    a.gateOk({ expertId: 88, thinkTier: 'fast', modelConfigId: 7, mentionedSkillIds: ['contract-review'] }, undefined, '⚡ 快速');
    await Promise.resolve();
    expect(a.cur()!.stamp).toBe('⚡ 快速');
    expect(lastInput!.forwardedProps).toMatchObject({
      expertId: 88,
      thinkTier: 'fast',
      modelConfigId: 7,
      mentionedSkillIds: ['contract-review']
    });
  });

  it('须知门放行带附件：gateOk 的 attachments 随 send/runTurn 落到本回合，不被丢掉（2026-12-26 活体审查 P2）', async () => {
    const { a } = setup();
    a.send('帮我审这份合同');
    expect(a.state.turns).toHaveLength(0);
    const att = [{ name: '合同.pdf', size: 1024 }];
    a.gateOk({ expertId: 88 }, att, '⚡ 快速');
    await Promise.resolve();
    expect(a.cur()!.attachments).toEqual(att);
    expect(lastInput).toBeTruthy();
  });

  it('会话重置清理点：先清队列再停回合', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('在途问');
    await Promise.resolve();
    a.send('排队问');
    a.resetForNewSession();
    expect(a.state.queue).toHaveLength(0);
    expect(a.state.queuePaused).toBe(false);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('批H P1-3：流式中切会话——旧回合迟到的收尾不写进新会话', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('旧会话问题');
    await Promise.resolve();
    liveHandlers!.onTextDelta?.('m1', '旧会话回复'); // 旧回复已流到（切会话前最后一帧）
    a.send('旧会话排队问'); // sending 中进队列
    a.rebuildFromHistory(
      [
        { role: 'user', content: '新会话首问' },
        { role: 'assistant', content: '新会话答' }
      ],
      'newthread-abcdef123456'
    );
    // 切换即收敛：队列清空、sending 立即复位（abort settle 可能滞后数秒）
    expect(a.state.queue).toHaveLength(0);
    expect(a.state.sending).toBe(false);
    expect(a.historyRef).toHaveLength(2);
    finishTurn(); // 旧回合 abort 退避后才 settle 的迟到收尾
    await Promise.resolve();
    await Promise.resolve();
    // 旧回复不落账新 history；排队消息不以新 thread 补发；sending 不被翻动
    expect(a.historyRef).toHaveLength(2);
    expect(a.historyRef.every((m) => m.content.startsWith('新会话'))).toBe(true);
    expect(a.state.sending).toBe(false);
  });
});

describe('S-23 帧压测门槛（3000+ 帧放行路径）', () => {
  it('TEXT 3000 delta + REASONING 3000 delta 洪流：buffer 不丢字、合帧追赶收敛', async () => {
    const { a, drain } = setup();
    a.state.gateDone = true;
    a.send('压测问题');
    await Promise.resolve();
    const turn = a.cur()!;
    const t0 = Date.now();
    for (let i = 0; i < 3000; i++) {
      liveHandlers!.onTextDelta?.('m1', '字帧' + i + '；');
    }
    for (let i = 0; i < 3000; i++) {
      liveHandlers!.onReasoningDelta?.('m0', '思' + i);
    }
    const ingestMs = Date.now() - t0;
    liveHandlers!.onTextEnd?.('m1');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    const t1 = Date.now();
    drain();
    const convergeMs = Date.now() - t1;
    // 6000 帧全量入 buffer（不丢字），追赶渲染收敛
    expect(turn.bufText.startsWith('字帧0；')).toBe(true);
    expect(turn.bufText.endsWith('字帧2999；')).toBe(true);
    expect(turn.bufText.length).toBeGreaterThan(19000);
    expect(turn.thinkText.endsWith('思2999')).toBe(true);
    expect(turn.thinkText.length).toBeGreaterThan(13000);
    expect(turn.shownLen).toBe(turn.bufText.length);
    expect(turn.answerHtml.length).toBeGreaterThan(0);
    // 粗门槛：摄入与收敛各 <5s（node 环境 CI 余量；真实浏览器 rAF 60ms/帧由合帧比例保证）
    expect(ingestMs).toBeLessThan(5000);
    expect(convergeMs).toBeLessThan(5000);
  });
});

describe('E5 会话重建', () => {
  it('rebuildFromHistory：user/assistant 交替回放只读回合+history 镜像同步', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { role: 'user', content: '我有哪些待办？' },
      { role: 'assistant', content: '你有 **3 条**待办' },
      { role: 'user', content: '第二个是什么？' },
      { role: 'assistant', content: '是一条**逾期**任务' }
    ]);
    expect(a.state.turns).toHaveLength(2);
    const t1 = a.state.turns[0];
    expect(t1.question).toBe('我有哪些待办？');
    expect(t1.answerHtml).toContain('<strong>3 条</strong>');
    expect(t1.phase).toBe('done');
    expect(t1.shownLen).toBe(t1.bufText.length);
    expect(a.state.turns[1].bufText).toBe('是一条**逾期**任务');
    // history 镜像=4 条（下轮 AGUI 全量重传底账）
    expect(a.historyRef).toHaveLength(4);
    expect(a.historyRef[0].role).toBe('user');
    expect(a.historyRef[3].content).toBe('是一条**逾期**任务');
    // 重建后：新手毕业+须知门视为已同意
    expect(a.state.newbieUse).toBe(2);
    expect(a.state.gateDone).toBe(true);
    // 重建后续问：历史追加重传
    a.state.gateDone = true;
    a.send('第三个呢？');
    expect(a.historyRef).toHaveLength(5);
  });

  it('批J-4：assistant 消息带 toolSteps 时恢复回合步骤与调用计数（stat 不再「0/1 未调用」）', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { role: 'user', content: '谁还没交？' },
      {
        role: 'assistant',
        content: '未交 3 人',
        toolSteps: JSON.stringify([
          { id: 'call-1', name: 'query_my_missions', argsText: '{"status":"PENDING_COMPLETE"}', brief: '{"total":2', status: 'ok' },
          { id: 'call-2', name: 'query_unsubmitted', argsText: '{"mission_id":"1506"}', brief: '{"error":"TIMEOUT"', status: 'err' }
        ])
      }
    ]);
    const t = a.state.turns[0];
    expect(t.steps).toHaveLength(2);
    expect(t.toolCalls).toBe(2);
    expect(t.steps[0].verb).toBe('查任务');
    expect(t.steps[0].status).toBe('ok');
    expect(t.steps[1].name).toBe('query_unsubmitted');
    expect(t.steps[1].status).toBe('err');
    // 非法 JSON / 缺 name 的行静默跳过，不炸回放
    a.rebuildFromHistory([
      { role: 'user', content: 'x' },
      { role: 'assistant', content: 'y', toolSteps: 'not-json' }
    ]);
    expect(a.state.turns[0].steps).toHaveLength(0);
    expect(a.state.turns[0].toolCalls).toBe(0);
  });

  it('Q5-A：toolSteps 对象形态恢复思考段（seq 交错+总耗时=各段和）；旧纯数组不带思考段', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { role: 'user', content: '查一下逾期' },
      {
        role: 'assistant',
        content: '逾期 2 条',
        toolSteps: JSON.stringify({
          steps: [{ id: 'call-1', name: 'query_overdue', argsText: '', brief: 'ok', status: 'ok', seq: 1 }],
          thinkSegs: [
            { id: 'rm-1', text: '先查逾期名单', startMs: 1000, durMs: 3000, seq: 0 },
            { id: 'rm-2', text: '再交叉核对截止时间', startMs: 5000, durMs: 2000, seq: 2 }
          ]
        })
      }
    ]);
    const t = a.state.turns[0];
    expect(t.thinkSegs).toHaveLength(2);
    expect(t.thinkSegs[0].text).toBe('先查逾期名单');
    expect(t.thinkSegs[0].seq).toBe(0);
    expect(t.steps[0].seq).toBe(1);
    expect(t.thinkSegs[1].seq).toBe(2);
    expect(t.thinkDurMs).toBe(5000);
    // 旧纯数组形态：steps 恢复、思考段恒空（零迁移兼容）
    a.rebuildFromHistory([
      { role: 'user', content: 'x' },
      { role: 'assistant', content: 'y', toolSteps: JSON.stringify([{ id: 'c1', name: 'n', argsText: '', brief: '', status: 'ok' }]) }
    ]);
    expect(a.state.turns[0].steps).toHaveLength(1);
    expect(a.state.turns[0].thinkSegs).toHaveLength(0);
    expect(a.state.turns[0].thinkDurMs).toBe(0);
  });

  it('newSession 逃生口：turns 清空且 history 镜像同步清空（旧指令带入新 thread=幽灵重放，E2E 实证）', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { role: 'user', content: '请调用 act_remind 催办 1506' },
      { role: 'assistant', content: '已安排' }
    ]);
    expect(a.historyRef).toHaveLength(2);
    const oldThread = a.state.threadId;
    a.newSession();
    expect(a.state.turns).toHaveLength(0);
    expect(a.historyRef).toHaveLength(0);
    expect(a.state.threadId).not.toBe(oldThread);
    // 新会话续问：history 只含本轮 user 消息，不带旧会话指令
    a.state.gateDone = true;
    a.send('你好');
    expect(a.historyRef).toHaveLength(1);
    expect(a.historyRef[0].content).toBe('你好');
  });

  describe('HITL 取消 resume 契约（E2E 实证回归锁）', () => {
    it('取消也发 cancelled resume 清服务端 interrupt（纯本地收卡=下轮全拒）', async () => {
      const { a } = setup();
      a.state.gateDone = true;
      a.send('催一下');
      await Promise.resolve();
      liveHandlers!.onFinished?.({
        type: 'interrupt',
        interrupts: [{ id: 'th-1:tc1', toolCallId: 'tc1', message: '确认催办' }]
      });
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
      a.resolveHitl(false);
      await Promise.resolve();
      expect(lastInput?.resume).toEqual([{ interruptId: 'th-1:tc1', status: 'cancelled' }]);
      // 服务端确认取消（模型简短回复）
      liveHandlers!.onFinished?.(undefined);
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
      // 原等待回合（倒数第二个）的确认卡收敛为「已取消」
      const waitingTurn = a.state.turns[a.state.turns.length - 2];
      expect(waitingTurn.hitl?.cardState).toBe('done');
      expect(waitingTurn.hitl?.cancelled).toBe(true);
    });

    it('确认发 resolved resume + 新回合渲染', async () => {
      const { a } = setup();
      a.state.gateDone = true;
      a.send('催一下');
      await Promise.resolve();
      liveHandlers!.onFinished?.({
        type: 'interrupt',
        interrupts: [{ id: 'th-2:tc2', toolCallId: 'tc2', message: '确认催办' }]
      });
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
      a.resolveHitl(true);
      await Promise.resolve();
      expect(lastInput?.resume).toEqual([{ interruptId: 'th-2:tc2', status: 'resolved', payload: { approved: true } }]);
      expect(a.state.turns[a.state.turns.length - 1].question).toContain('（确认执行）');
      liveHandlers!.onFinished?.(undefined);
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
    });
  });
});

describe('运行模式（Q3-1 四项照 ZCode：ask/self/plan/full）', () => {
  function interruptRemind() {
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [{ id: 'th-1:call_00_abc', toolCallId: 'call_00_abc', reason: 'act_remind', message: '将给 12 人发催办' }]
    });
  }

  it('完全访问：非 act 工具 interrupt 到达即自动确认执行（resume 带 approved payload+toast 提示）', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('确认导出这份报表');
    await waitStart();
    interruptAskTool('confirm_export', 'call_00_abc');
    finishTurn();
    // runTurn 尾部检测 autoOk → 自动 resolveHitl(true)：sending 回升（resume 轮启动）
    await vi.waitFor(() => expect(a.state.turns[a.state.turns.length - 1].question).toContain('（确认执行）'));
    expect(lastInput?.resume).toEqual([{ interruptId: 'th-1:call_00_abc', status: 'resolved', payload: { approved: true } }]);
    expect(toasts.some((t) => t.includes('完全访问'))).toBe(true);
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('完全访问回执 30 分钟缓存复用：连续两轮发送只申请一次，不每轮强制换票', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('第一轮');
    await waitStart();
    expect(lastInput?.forwardedProps?.fullAccessTicket).toBe('tk-test');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    a.send('第二轮');
    await waitStart();
    expect(lastInput?.forwardedProps?.fullAccessTicket).toBe('tk-test');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(ticketIssue.calls).toBe(1);
  });

  it('完全访问确认补跑复用同一回执：主发送与 resume 合计只申请一次', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('确认导出这份报表');
    await waitStart();
    interruptAskTool('confirm_export', 'call_00_tkt');
    finishTurn();
    await vi.waitFor(() => expect(a.state.turns[a.state.turns.length - 1].question).toContain('（确认执行）'));
    await vi.waitFor(() => expect(lastInput?.resume).toEqual([{ interruptId: 'th-1:call_00_tkt', status: 'resolved', payload: { approved: true } }]));
    expect(lastInput?.forwardedProps?.fullAccessTicket).toBe('tk-test');
    expect(ticketIssue.calls).toBe(1);
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(ticketIssue.calls).toBe(1);
  });

  it('自主：同类确认过一次后，下一次 interrupt 自动放行（toolName=稳定同类键，批W2）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'self';
    a.send('确认导出这份报表');
    await Promise.resolve();
    interruptAskTool('confirm_export', 'call_00_x1');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    // 档1 下不勾 remember 直接确认，也算「同类问过一次」→ 入 autoApproved（键=工具名）
    void a.resolveHitl(true, false);
    await Promise.resolve();
    expect(a.state.autoApproved).toContain('confirm_export');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    // 第二轮同工具 interrupt（新 callId）→ 按工具名匹配自动确认
    a.send('再导出一次');
    await Promise.resolve();
    interruptAskTool('confirm_export', 'call_00_x2');
    finishTurn();
    await vi.waitFor(() => expect(lastInput?.resume).toEqual([{ interruptId: 'th-1:call_00_x2', status: 'resolved', payload: { approved: true } }]));
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('档0 勾「本会话内不再逐次确认」：只入 autoApproved 不升全局档，下一轮自动放行（业务批7 Q14：勾选不再改写跨会话偏好）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('确认导出这份报表');
    await Promise.resolve();
    interruptAskTool('confirm_export', 'call_00_y1');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    void a.resolveHitl(true, true);
    await Promise.resolve();
    expect(a.state.autoApproved).toContain('confirm_export');
    // k3 P2-3：勾选承诺「本会话内」——autoLevel 保持 always（升档+persist 属越权副作用，已摘除）
    expect(a.state.autoLevel).toBe('ask');
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.send('再导出一次');
    await Promise.resolve();
    interruptAskTool('confirm_export', 'call_00_y2');
    finishTurn();
    await vi.waitFor(() => expect(lastInput?.resume).toEqual([{ interruptId: 'th-1:call_00_y2', status: 'resolved', payload: { approved: true } }]));
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('题9 案1（2026-10-31）：act_* 写操作同样适用三档——auto 档直接放行，不再一刀切强制确认', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('帮我通过这条提交');
    await waitStart();
    // metadata 形态（真实帧）：toolName=act_audit
    interruptAskTool('act_audit', 'call_00_aud');
    finishTurn();
    // 拍板口径：三档对所有写类工具一视同仁（auto=直接执行）——不再有 act_ 前缀二道闸
    await vi.waitFor(() =>
      expect(lastInput?.resume).toEqual([
        { interruptId: 'th-1:call_00_aud', status: 'resolved', payload: { approved: true } }
      ])
    );
    expect(toasts.some((t) => t.includes('完全访问'))).toBe(true);
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('题9 案1：旧形态帧缺后端生效档位：完全访问档不自动确认（fail-closed 等用户点）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('催一下 022 班');
    await waitStart();
    interruptRemind();
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 30));
    expect(a.cur()!.phase).toBe('waiting');
    expect(a.cur()!.hitl?.cardState).toBe('pending');
    expect(lastInput?.resume).toBeUndefined();
  });

  it('后端降级为 ask：即使本地缓存回执还在，也不替用户自动确认', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('确认导出这份报表');
    await waitStart();
    interruptAskTool('confirm_export', 'call_00_down', 'ask');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 30));
    expect(a.cur()!.phase).toBe('waiting');
    expect(a.cur()!.hitl?.cardState).toBe('pending');
    expect(lastInput?.resume).toBeUndefined();
    expect(toasts.some((t) => t.includes('完全访问'))).toBe(false);
  });

  it('题9 案1：act_create_mission（表单卡）在 auto 档同样直接放行', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('帮我建个任务');
    await waitStart();
    interruptAskTool('act_create_mission', 'call_00_cre');
    finishTurn();
    await vi.waitFor(() =>
      expect(lastInput?.resume).toEqual([
        { interruptId: 'th-1:call_00_cre', status: 'resolved', payload: { approved: true } }
      ])
    );
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('默认 always 且未 remember：interrupt 停在确认卡不自动执行', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('催一下 022 班');
    await Promise.resolve();
    interruptRemind();
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 30));
    expect(a.cur()!.phase).toBe('waiting');
    expect(a.cur()!.hitl?.cardState).toBe('pending');
  });

  it('newSession 清 autoApproved 但不重置 autoLevel（全局偏好）；setAutoLevel 切档即清积累', () => {
    const { a } = setup();
    a.state.autoApproved.push('act_remind');
    a.state.autoLevel = 'full';
    a.newSession();
    expect(a.state.autoApproved).toEqual([]);
    expect(a.state.autoLevel).toBe('full'); // 原型口径：自主权跨会话保留
    a.state.autoApproved.push('act_remind');
    a.setAutoLevel('ask');
    expect(a.state.autoLevel).toBe('ask');
    expect(a.state.autoApproved).toEqual([]); // 切档即重置（autoDid=false 同义）
  });
});

describe('运行模式刷新后不回退（Q3-1，2026-12-10：四项照 ZCode，旧档位按表迁移）', () => {
  it('落盘的 fileauto 重建后迁移成 self（不能悄悄退回「先问」）', () => {
    // 这个测试文件跑在 node 环境（没有 localStorage）：临时垫一个最小的存储，
    // 让「刷新后从存储恢复档位」这条路径真的走一遍
    const saved = new Map<string, string>();
    const stub = {
      getItem: (k: string) => saved.get(k) ?? null,
      setItem: (k: string, v: string) => void saved.set(k, String(v)),
      removeItem: (k: string) => void saved.delete(k)
    };
    const g = globalThis as unknown as { localStorage?: unknown };
    const previous = g.localStorage;
    g.localStorage = stub;
    const key = 'assistant:thread:fileauto-test';
    try {
      stub.setItem(key.replace(':thread:', ':autoLevel:'), 'fileauto');
      const a = useAssistant({ persistKey: key });
      expect(a.state.autoLevel).toBe('self');
    } finally {
      if (previous === undefined) {
        delete g.localStorage;
      } else {
        g.localStorage = previous;
      }
    }
  });

  const restore = (saved: string) => {
    const savedMap = new Map<string, string>();
    const stub = {
      getItem: (k: string) => savedMap.get(k) ?? null,
      setItem: (k: string, v: string) => void savedMap.set(k, String(v)),
      removeItem: (k: string) => void savedMap.delete(k)
    };
    const g = globalThis as unknown as { localStorage?: unknown };
    const previous = g.localStorage;
    g.localStorage = stub;
    try {
      const key = 'assistant:thread:migrate-test';
      stub.setItem(key.replace(':thread:', ':autoLevel:'), saved);
      return useAssistant({ persistKey: key }).state.autoLevel;
    } finally {
      if (previous === undefined) {
        delete g.localStorage;
      } else {
        g.localStorage = previous;
      }
    }
  };

  it('旧档位按表迁移：always→ask / once→self / auto→full，新四项原样保留', () => {
    expect(restore('always')).toBe('ask');
    expect(restore('once')).toBe('self');
    expect(restore('auto')).toBe('full');
    expect(restore('fileauto')).toBe('self');
    expect(restore('ask')).toBe('ask');
    expect(restore('self')).toBe('self');
    expect(restore('plan')).toBe('plan');
    expect(restore('full')).toBe('full');
    expect(restore('乱填的值')).toBe('ask');
  });
});

describe('写文件永远弹卡：auto 档也不替你点（写文件拍板板 Q7-1，2026-12-04）', () => {
  /** 走完一张挂着的卡：同意 → resume 轮 → 收尾。用例之间不留下挂着的卡 */
  async function drain(a: ReturnType<typeof useAssistant>) {
    liveHandlers = null;
    void a.resolveHitl(true);
    await waitStart();
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  }

  it('写文件 / 改文件 / 列目录：完全访问档下卡照样停着等人点，不发 resume、不弹「完全访问」提示', async () => {
    for (const tool of ['write_file', 'edit_file', 'list_files']) {
      const { a, toasts } = setup();
      a.state.gateDone = true;
      a.state.autoLevel = 'full';
      a.send('把对比写成文件');
      await waitStart();
      interruptAskTool(tool, `call_00_${tool}`);
      finishTurn();
      await vi.waitFor(() => expect(a.state.sending).toBe(false));
      await new Promise((r) => setTimeout(r, 30));

      expect(a.cur()!.phase, tool).toBe('waiting');
      expect(a.cur()!.hitl?.cardState, tool).toBe('pending');
      expect(lastInput?.resume, tool).toBeUndefined();
      expect(toasts.some((t) => t.includes('完全访问')), tool).toBe(false);
      await drain(a);
    }
  });

  it('对照：同一个完全访问档下，名单外的工具照旧自动放行（上一条不是因为档位没生效）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('确认导出这份报表');
    await waitStart();
    interruptAskTool('confirm_export', 'call_00_ctl');
    finishTurn();
    await vi.waitFor(() => expect(lastInput?.resume).toEqual([{ interruptId: 'th-1:call_00_ctl', status: 'resolved', payload: { approved: true } }]));
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('卡上没带工具名（metadata 与 reason 都缺）：完全访问档也不替你点——证明不了它不是写文件', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('把对比写成文件');
    await waitStart();
    liveHandlers!.onFinished?.({ type: 'interrupt', interrupts: [{ id: 'th-1:call_00_nn', toolCallId: 'call_00_nn', message: '确认执行', metadata: { effectiveAutoLevel: 'full' } }] });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 30));

    expect(a.cur()!.hitl?.cardState).toBe('pending');
    expect(lastInput?.resume).toBeUndefined();
    await drain(a);
  });

  it('卡上没带 toolName、reason 里写着工具名：按 reason 认——reason 是 write_file 时不放行', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.state.autoLevel = 'full';
    a.send('把对比写成文件');
    await waitStart();
    liveHandlers!.onFinished?.({ type: 'interrupt', interrupts: [{ id: 'th-1:call_00_rn', toolCallId: 'call_00_rn', reason: 'write_file', message: '确认执行', metadata: { effectiveAutoLevel: 'full' } }] });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    await new Promise((r) => setTimeout(r, 30));

    expect(a.cur()!.hitl?.cardState).toBe('pending');
    expect(lastInput?.resume).toBeUndefined();
    await drain(a);
  });
});

describe('HITL 跨 run 步骤归属（批J 三审补测）', () => {
  it('resume 轮的 onToolResult 回填被打断的原回合步骤', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('查未交名单');
    await Promise.resolve();
    const turn1 = a.cur()!;
    liveHandlers!.onToolStart?.('tcH', 'query_unsubmitted');
    expect(turn1.steps).toHaveLength(1);
    // 中断轮结束（确认卡待决，步骤无结果）
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    // resume 轮：新回合（自身无步骤）
    a.send('确认执行');
    await Promise.resolve();
    const turn2 = a.cur()!;
    expect(turn2).not.toBe(turn1);
    expect(turn2.steps).toHaveLength(0);
    // 结果事件的 toolCallId 属于被打断的原回合——必须跨回合回填而非丢弃
    liveHandlers!.onToolResult?.('tcH', '{"total":145,"rows":[]}');
    expect(turn1.steps[0].status).toBe('ok');
    expect(turn1.steps[0].resultFull).toContain('"total":145');
    expect(turn2.steps).toHaveLength(0); // 不得错挂到 resume 回合
  });
});

describe('TODO 清单（ZCode 对齐 Q2；k3 P2-5 补测）', () => {
  it('onCustom todo 整表替换：白名单归一 + 缺字段过滤 + 20 条截断', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('分三步做');
    await Promise.resolve();
    liveHandlers!.onCustom?.('todo', {
      items: [
        { content: '查名单', status: 'in_progress', priority: 'high' },
        { content: '汇总', status: 'bogus', priority: 'nope' },
        { status: 'pending', priority: 'low' },
        42
      ]
    });
    expect(a.state.todoItems).toHaveLength(2);
    expect(a.state.todoItems[0]).toMatchObject({ content: '查名单', status: 'in_progress', priority: 'high' });
    expect(a.state.todoItems[1]).toMatchObject({ content: '汇总', status: 'pending', priority: 'medium' });
    // 二帧整表替换：25 条 → 只留 20（后端 MAX_ITEMS 同上限，双保险）
    const many = Array.from({ length: 25 }, (_, i) => ({ content: '第' + i + '步', status: 'pending', priority: 'low' }));
    liveHandlers!.onCustom?.('todo', { items: many });
    expect(a.state.todoItems).toHaveLength(20);
    expect(a.state.todoItems[0].content).toBe('第0步');
    // 非数组载荷：不炸不清
    liveHandlers!.onCustom?.('todo', { items: 'not-array' });
    expect(a.state.todoItems).toHaveLength(20);
    // 终态后（sending=false）残余帧不写会话级槽（k3 P1-1 守卫）
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    liveHandlers!.onCustom?.('todo', { items: [{ content: '迟到的旧帧', status: 'pending', priority: 'low' }] });
    expect(a.state.todoItems).toHaveLength(20);
  });

  it('loadTodo 解包 res.data（request 整包 body 取法）', async () => {
    const { a } = setup();
    todoResponder = () => ({
      code: 200,
      msg: '操作成功',
      data: [
        { content: '查未交名单', status: 'completed', priority: 'high' },
        { content: '给催办建议', status: 'pending', priority: 'medium' }
      ]
    });
    await a.loadTodo('th-x');
    expect(a.state.todoItems).toHaveLength(2);
    expect(a.state.todoItems[0]).toMatchObject({ content: '查未交名单', status: 'completed' });
  });

  it('loadTodo 代数守卫：会话已切换的晚归响应不写（k3 P1-1）', async () => {
    const { a } = setup();
    let release!: (v: unknown) => void;
    todoResponder = () => new Promise((r) => (release = r));
    const p = a.loadTodo('th-old');
    a.newSession(); // 切会话：convGen+1 且 todoItems 已清
    expect(a.state.todoItems).toHaveLength(0);
    release({ code: 200, data: [{ content: '旧会话清单', status: 'pending', priority: 'low' }] });
    await p;
    expect(a.state.todoItems).toHaveLength(0);
  });
});

describe('追问拉取（稳流① Q8①：90s 窗口 + 聚焦/回页补拉）', () => {
  it('focus 事件在轮询间隔内触发 → 立即补拉写入，不等下一轮 attempt', async () => {
    vi.useFakeTimers();
    // node 的 globalThis 非 EventTarget（生产代码的 addEventListener 守卫正是为此）——
    // 挂一个事件总线替身驱动 focus/visibilitychange 路径，测毕还原
    const bus = new EventTarget();
    const g = globalThis as unknown as Record<string, unknown>;
    const savedAdd = g.addEventListener;
    const savedRemove = g.removeEventListener;
    const savedDispatch = g.dispatchEvent;
    g.addEventListener = bus.addEventListener.bind(bus);
    g.removeEventListener = bus.removeEventListener.bind(bus);
    g.dispatchEvent = bus.dispatchEvent.bind(bus);
    try {
      const { a } = setup();
      a.state.gateDone = true;
      // 本用例专属 threadId：同文件更早的回合可能还挂着真实 3.5s 追问定时器，
      // 它们打过来时 threadId 仍是 th-1；按 threadId 过滤，避免旧定时器污染 calls
      a.state.threadId = 'th-focus-window-123456';
      // 场景=侧车已写完（库里已有数据），轮询 3.5s 间隔还没到点——用户回页面立刻可见
      let calls = 0;
      followupResponder = (threadId) => {
        if (threadId !== 'th-focus-window-123456') return { code: 200, msg: 'ok', data: {} };
        calls += 1;
        return { code: 200, msg: 'ok', data: { followups: ['查未交名单汇总', '怎么催信息部', '对比上周进度'] } };
      };
      a.send('查一下进度');
      await Promise.resolve();
      const turn = a.cur()!;
      resolveDone?.('finished');
      await vi.waitFor(() => expect(turn.phase).toBe('done'));
      // attempt#1 的 3.5s 间隔只走过 1s——轮询还没到点，用户回到页面触发 focus
      vi.advanceTimersByTime(1_000);
      expect(turn.followups).toBeUndefined();
      globalThis.dispatchEvent(new Event('focus'));
      await vi.waitFor(() => expect(turn.followups).toHaveLength(3));
      expect(turn.followups).toEqual(['查未交名单汇总', '怎么催信息部', '对比上周进度']);
      expect(calls).toBe(1);
      // 到手后监听自摘：再派 focus 不再发请求
      globalThis.dispatchEvent(new Event('focus'));
      await Promise.resolve();
      expect(calls).toBe(1);
    } finally {
      if (savedAdd === undefined) {
        delete g.addEventListener;
      } else {
        g.addEventListener = savedAdd;
      }
      if (savedRemove === undefined) {
        delete g.removeEventListener;
      } else {
        g.removeEventListener = savedRemove;
      }
      if (savedDispatch === undefined) {
        delete g.dispatchEvent;
      } else {
        g.dispatchEvent = savedDispatch;
      }
      vi.useRealTimers();
    }
  });
});

describe('ckys3 题1：工具进度帧（CUSTOM tool_progress）', () => {
  it('运行中步骤按 toolCallId 回填 progress 小字；终态后迟到帧不覆盖', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('看下近 30 天访问趋势');
    await Promise.resolve();
    const turn = a.cur()!;

    liveHandlers!.onToolStart?.('tc-p1', 'analytics_trend');
    liveHandlers!.onCustom?.('tool_progress', {
      toolCallId: 'tc-p1',
      toolName: 'analytics_trend',
      text: '执行中·已用时 2 秒'
    });
    expect(turn.steps[0].status).toBe('run');
    expect(turn.steps[0].progress).toBe('执行中·已用时 2 秒');

    // 终态结算后迟到的进度帧不得回写（渲染层只认 run 期间，数据层同样守位）
    liveHandlers!.onToolResult?.('tc-p1', '{"rows":[]}');
    liveHandlers!.onCustom?.('tool_progress', {
      toolCallId: 'tc-p1',
      toolName: 'analytics_trend',
      text: '执行中·已用时 4 秒'
    });
    expect(turn.steps[0].status).toBe('ok');
    expect(turn.steps[0].progress).toBe('执行中·已用时 2 秒');

    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('跨回合对行：resume 轮的进度帧回填原回合步骤（同 onToolResult 惯用法）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('先查漏斗');
    await Promise.resolve();
    const t1 = a.cur()!;
    liveHandlers!.onToolStart?.('tc-old', 'query_funnel');
    // 该步骤没等到结果就收尾（interrupt 场景残影），status 仍是 run
    liveHandlers!.onFinished?.(undefined);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.send('继续');
    await Promise.resolve();
    const t2 = a.cur()!;
    liveHandlers!.onCustom?.('tool_progress', {
      toolCallId: 'tc-old',
      toolName: 'query_funnel',
      text: '执行中·已用时 6 秒'
    });
    // 当前回合没有 tc-old → 扫历史回合回填，且不误挂到新回合
    expect(t1.steps[0].progress).toBe('执行中·已用时 6 秒');
    expect(t2.steps.some((s) => s.id === 'tc-old')).toBe(false);

    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('空文本与找不到步骤的帧静默丢弃（不新增步骤行）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('随便问问');
    await Promise.resolve();
    const turn = a.cur()!;

    liveHandlers!.onCustom?.('tool_progress', { toolCallId: 'tc-x', toolName: 'n', text: '' });
    liveHandlers!.onCustom?.('tool_progress', { toolCallId: 'tc-y', toolName: 'n', text: '执行中·已用时 2 秒' });
    liveHandlers!.onCustom?.('tool_progress', '不是对象');
    expect(turn.steps).toHaveLength(0);

    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('三审席2 P2 回修：HITL 挂起（waiting）清进度小字，步骤保持 run 供续跑', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('先查漏斗');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onToolStart?.('tc-w', 'query_funnel');
    liveHandlers!.onCustom?.('tool_progress', {
      toolCallId: 'tc-w', toolName: 'query_funnel', text: '执行中·已用时 4 秒'
    });
    expect(turn.steps[0].progress).toBe('执行中·已用时 4 秒');
    // interrupt 收尾 → waiting：进度小字清、status 仍 run
    liveHandlers!.onFinished?.({
      type: 'interrupt',
      interrupts: [{ id: 't1:tc-w', toolCallId: 'tc-w', reason: '需要确认' }]
    });
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(turn.phase).toBe('waiting');
    expect(turn.steps[0].status).toBe('run');
    expect(turn.steps[0].progress).toBeUndefined();
  });
});

/* 2026-12-01 查漏板：切单位重置（G5）/ 计划确认失败退回（G6）/ 加载更早（G11） */
describe('查漏板 2026-12-01', () => {
  it('G5：切单位重置助手会话（回合清空、threadId 换新、停请求打旧会话）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('问一句');
    await Promise.resolve();
    const oldTid = a.state.threadId;
    const oldRid = a.cur()!.runId;
    expect(a.state.turns.length).toBe(1);
    a.resetForTenantChange();
    expect(a.state.turns.length).toBe(0);
    expect(a.state.threadId).not.toBe(oldTid);
    // 多审 P2：import() 的 .then 晚于 newSession，必须用同步快照的旧 threadId
    await vi.waitFor(() => expect(stopRunCalls.length).toBeGreaterThanOrEqual(1));
    // 2026-12-02 多审（glm54/dspro P2）：旧实现先显式 stop(true)、newSession 内又 stop(false)，
    // 本地断流会发生两次（stopCalls=2）。旧断言用 waitFor(===1) 在第一条网络请求到达时即通过，
    // 看不到第二次；这里直接数本地 stop 调用，恰好 1 才算过（修前此处是 2，必红）。
    expect(stopCalls).toBe(1);
    expect(stopRunCalls[0]).toEqual([oldTid, oldRid]);
    stopTurn();
    await Promise.resolve();
  });

  it('G6：确认随消息失败且服务端没收到 → 卡片退回待确认，下一次发送再带上', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    expect(turn.plan?.status).toBe('pending');
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.notePlanDecision('confirm', 'p1');
    expect(turn.plan?.status).toBe('confirmed');
    a.send('按计划做');
    await Promise.resolve();
    // 409=数字 code：只证明这次没进 resolver，不证明计划状态没变（取消端点/另一标签页
    // 可独立改）——先查一次 /plan/state 对账；默认应答 status=none → 按没收到退回
    liveHandlers!.onRunError?.('服务端拒绝了这次请求', '409');
    await vi.waitFor(() => expect(turn.plan?.status).toBe('pending'));
    expect(toasts.some((t) => t.includes('计划确认没发出去'))).toBe(true);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.send('重试');
    await Promise.resolve();
    expect(lastInput?.forwardedProps?.planDecision).toBe('confirm');
  });

  it('G6：断网且一个帧都没收到 → 退回待确认；收到过任意帧再断线 → 不回退', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    const planTurn = a.cur()!;
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    // ① 断网：请求没送达，一个回应帧都没有 → 卡片退回待确认
    a.notePlanDecision('confirm', 'p1');
    a.send('按计划做');
    await Promise.resolve();
    resolveDone?.('disconnected');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(planTurn.plan?.status).toBe('pending');
    expect(toasts.some((t) => t.includes('计划确认没发出去'))).toBe(true);

    // ② 只收到 RUN_STARTED 就断线（多审 P2 回归）：服务端已受理，不能退回——
    //    旧判据看「有没有正文/工具/思考」，这个窗口里三者全空会被误判成「没送达」
    a.notePlanDecision('confirm', 'p1');
    a.send('再按计划做');
    await Promise.resolve();
    liveHandlers!.onFrame?.();
    resolveDone?.('disconnected');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(planTurn.plan?.status).toBe('confirmed');

    // ③ 已收到正文再断线：同样不回退
    a.notePlanDecision('confirm', 'p1');
    a.send('还按计划做');
    await Promise.resolve();
    liveHandlers!.onFrame?.();
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextDelta?.('m1', '处理中');
    resolveDone?.('disconnected');
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(planTurn.plan?.status).toBe('confirmed');
  });

  it('G6：RAW 业务错误（无 code）→ 查计划状态对账：仍待确认才退回，已过期按服务端真值', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    const planTurn = a.cur()!;
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    // ① 服务端仍是 pending（确认没进去）→ 退回待确认，重试能再带上
    a.notePlanDecision('confirm', 'p1');
    a.send('按计划做');
    await Promise.resolve();
    a.cur()!.autoRetried = true; // 关掉 800ms 自动重试，避免测试结束后的定时器串场
    planStateResponder = () => ({ code: 200, msg: 'ok', data: { status: 'pending', planId: 'p1' } });
    liveHandlers!.onRunError?.('这张计划卡已经处理过了，请刷新后再试');
    await vi.waitFor(() => expect(planTurn.plan?.status).toBe('pending'));
    expect(toasts.some((t) => t.includes('计划确认没发出去'))).toBe(true);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    // ② 服务端已过期（409 对账后）→ 按服务端真值刷成已过期，不把决策挂回去反复撞 409
    a.notePlanDecision('confirm', 'p1');
    a.send('再按计划做');
    await Promise.resolve();
    a.cur()!.autoRetried = true;
    planStateResponder = () => ({ code: 200, msg: 'ok', data: { status: 'expired', planId: 'p1' } });
    const before = toasts.filter((t) => t.includes('计划确认没发出去')).length;
    liveHandlers!.onRunError?.('这张计划卡已经处理过了，请刷新后再试');
    await vi.waitFor(() => expect(planTurn.plan?.status).toBe('expired'));
    expect(toasts.filter((t) => t.includes('计划确认没发出去')).length).toBe(before);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
  });

  it('G6（2026-12-02 多审）：数字 code 失败但对账发现服务端已取消 → 按真值刷卡，不退回', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    const planTurn = a.cur()!;
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.notePlanDecision('confirm', 'p1');
    a.send('按计划做');
    await Promise.resolve();
    planStateResponder = () => ({ code: 200, msg: 'ok', data: { status: 'cancelled', planId: 'p1' } });
    liveHandlers!.onRunError?.('服务端拒绝了这次请求', '409');
    await vi.waitFor(() => expect(planTurn.plan?.status).toBe('cancelled'));
    // 服务端已经取消：不该再把「确认」挂回队列（否则下一条消息又撞一次）
    expect(toasts.some((t) => t.includes('计划确认没发出去'))).toBe(false);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.send('下一句');
    await Promise.resolve();
    expect(lastInput?.forwardedProps?.planDecision).toBeUndefined();
  });

  it('G6（2026-12-02 多审）：对账请求本身失败 → 退回待确认并挂回决策（未知时不丢）', async () => {
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    const planTurn = a.cur()!;
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.notePlanDecision('confirm', 'p1');
    a.send('按计划做');
    await Promise.resolve();
    a.cur()!.autoRetried = true; // 关掉 800ms 自动重试，避免测试结束后的定时器串场
    planStateResponder = () => {
      throw new Error('network down');
    };
    liveHandlers!.onRunError?.('连接中断', '');
    await vi.waitFor(() => expect(planTurn.plan?.status).toBe('pending'));
    expect(toasts.some((t) => t.includes('计划确认没发出去'))).toBe(true);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.send('重试');
    await Promise.resolve();
    expect(lastInput?.forwardedProps?.planDecision).toBe('confirm');
  });

  it('G6（2026-12-02 多审）：对账晚归时回合上的决策已被清空 → 仍退回并挂回，下一条再带上', async () => {
    // 自动重试会复用同一回合并把 planDecisionSent 清空；旧实现的对账在异步回来后再读回合
    // 字段，读到的永远是 null → 卡片停在「已确认」、决策静默丢失（既不退回也不重发）
    const { a, toasts } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    const planTurn = a.cur()!;
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.notePlanDecision('confirm', 'p1');
    a.send('按计划做');
    await Promise.resolve();
    let resolveState: ((v: unknown) => void) | null = null;
    planStateResponder = () => new Promise((r) => (resolveState = r));
    liveHandlers!.onRunError?.('服务端拒绝了这次请求', '409');
    // 模拟自动重试已把决策取走（真实路径由 800ms 重试触发；这里直接模拟那一瞬间的状态）
    a.cur()!.planDecisionSent = null;
    resolveState!({ code: 200, msg: 'ok', data: { status: 'pending', planId: 'p1' } });
    await vi.waitFor(() => expect(planTurn.plan?.status).toBe('pending'));
    expect(toasts.some((t) => t.includes('计划确认没发出去'))).toBe(true);
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));

    a.send('重试');
    await Promise.resolve();
    expect(lastInput?.forwardedProps?.planDecision).toBe('confirm');
  });

  it('G11：更早一页游标与并到前面重放', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { id: 101, role: 'user', content: 'q101' },
      { id: 102, role: 'assistant', content: 'a102' }
    ]);
    expect(a.earliestHistoryId()).toBe(101);
    a.prependEarlierHistory([
      { id: 99, role: 'user', content: 'q99' },
      { id: 100, role: 'assistant', content: 'a100' }
    ]);
    expect(a.earliestHistoryId()).toBe(99);
    expect(a.state.turns.length).toBe(2);
    expect(a.state.turns[0].question).toBe('q99');
  });

  it('G11：雪花 id 是字符串，游标原样保留（Number() 丢精度会指错位置）', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { id: '9000000000000000151', role: 'user', content: 'q' },
      { id: '9000000000000000152', role: 'assistant', content: 'a' }
    ]);
    expect(a.earliestHistoryId()).toBe('9000000000000000151');
  });

  it('G11（2026-12-02 多审）：已确认的计划卡不再算「翻页会丢的状态」，待确认/已挂决策才算', async () => {
    // 旧口径把 confirmed 也算「忙」：确认过一次的计划卡永远留在回合里 → 「加载更早」永久被拒
    const { a } = setup();
    a.state.gateDone = true;
    a.send('出个计划');
    await Promise.resolve();
    liveHandlers!.onCustom?.('plan', { planId: 'p1', title: '计划', steps: [{ label: '新增一条', state: 'pending' }] });
    expect(a.hasVolatilePlanState()).toBe(true); // 待回答的卡：重放会把它清掉
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    a.notePlanDecision('confirm', 'p1');
    expect(a.hasVolatilePlanState()).toBe(true); // 点了确认还没发出去：决策会被清掉
    a.send('按计划做');
    await Promise.resolve();
    expect(a.hasVolatilePlanState()).toBe(false); // 决策已随请求上行，卡面只是历史展示
    finishTurn();
    await vi.waitFor(() => expect(a.state.sending).toBe(false));
    expect(a.hasVolatilePlanState()).toBe(false);
  });

  it('G11：游标按会话核对——A 会话的游标不能被 B 会话拿去翻页（多审 P2）', () => {
    const { a } = setup();
    a.rebuildFromHistory(
      [
        { id: 101, role: 'user', content: 'q101' },
        { id: 102, role: 'assistant', content: 'a102' }
      ],
      'thread-aaaaaaaa',
      [],
      'conv-1'
    );
    expect(a.earliestHistoryId('conv-1')).toBe(101);
    // 宿主切到另一个会话但单例里还是 A 的历史镜像（竞态/晚归）→ 不许给游标
    expect(a.earliestHistoryId('conv-2')).toBeNull();
    // 不传 convId（旧调用）保持原行为
    expect(a.earliestHistoryId()).toBe(101);
    // 翻页前插不改变所属会话
    a.prependEarlierHistory([{ id: 99, role: 'user', content: 'q99' }]);
    expect(a.earliestHistoryId('conv-1')).toBe(99);
    expect(a.earliestHistoryId('conv-2')).toBeNull();
  });
});

describe('第四档收尾卡「已自动执行 N 项操作」（写文件总板 v1.2 Q7-1；第二轮多审 hy4fh P1-1 回修）', () => {
  const FILE_ITEM = {
    id: '13',
    toolName: 'write_file',
    summary: '已写入 b.md（第 1 版，旧内容已留底）（文件 b.md#v1）',
    undo: 'remove',
    reason: '',
    path: 'b.md'
  };
  const MEMORY_ITEM = { id: '9', toolName: 'save_memory', summary: '已记住一件事（记录 #5）' };

  it('onCustom auto_done：每一项带着「怎么撤」进回合；坏值不带、老形状（存记忆）照旧', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('帮我改一下文件');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onCustom?.('auto_done', {
      items: [
        { id: '11', toolName: 'write_file', summary: '已写入 a.md（文件 a.md#v2）', undo: 'none', reason: '这个文件在后面又被改过', path: 'a.md' },
        FILE_ITEM,
        MEMORY_ITEM,
        { id: '12', toolName: 'write_file', summary: 'x', undo: 42, reason: '不是字符串的撤回方式', path: 'c.md' }
      ]
    });
    expect(turn.autoDone).toHaveLength(4);
    expect(turn.autoDone![0]).toMatchObject({ id: '11', undo: 'none', reason: '这个文件在后面又被改过', path: 'a.md' });
    expect(turn.autoDone![1]).toMatchObject({ id: '13', undo: 'remove', path: 'b.md' });
    expect(turn.autoDone![2].undo).toBeUndefined();
    expect(turn.autoDone![3].undo, '不认识的撤回方式不带，按老形状显示').toBeUndefined();
    expect(turn.autoDone![3].path).toBeUndefined();
  });

  it('一轮里自动改了 12 个文件：12 项都在卡上（第 11、12 项的撤回按钮不许静默消失），重放同一帧不翻倍', async () => {
    // glm54 P2-4：原来只留前 10 项——卡头写「已自动执行 10 项操作」，第 11 项起连撤回按钮一起没了
    const { a } = setup();
    a.state.gateDone = true;
    a.send('帮我把这 12 个文件都改一下');
    await Promise.resolve();
    const turn = a.cur()!;
    const items = Array.from({ length: 12 }, (_, i) => ({
      id: String(100 + i),
      toolName: 'write_file',
      summary: `已写入 f${i}.md（文件 f${i}.md#v1）`,
      undo: 'remove' as const,
      reason: '',
      path: `f${i}.md`
    }));
    liveHandlers!.onCustom?.('auto_done', { items });
    expect(turn.autoDone).toHaveLength(12);
    expect(turn.autoDone!.map((x) => x.id)).toEqual(items.map((x) => x.id));
    expect(turn.autoDone![11]).toMatchObject({ id: '111', undo: 'remove', path: 'f11.md' });

    // 续看重放会把同一帧再送一遍：按 id 去重，不许变 24 项
    liveHandlers!.onCustom?.('auto_done', { items });
    expect(turn.autoDone).toHaveLength(12);
  });

  it('撤回一个自动改文件的项：条目移除、文件栏跟着变（回到当前版重拉内容 + 清单重拉）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('帮我改一下文件');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onCustom?.('auto_done', { items: [FILE_ITEM] });
    const lists: string[] = [];
    filePanel.registerLoaders({
      list: async (threadId: string) => {
        lists.push(threadId);
        return [];
      }
    });
    filePanel.setThread('th-file-undo');
    await filePanel.refreshList(); // 切会话自己会拉一次清单：等它回来，下面数的才是「撤回」触发的那一次
    lists.length = 0;
    filePanel.state.open = true;
    filePanel.state.mode = 'saved';
    filePanel.state.path = 'b.md';
    filePanel.state.version = 1;
    const tickBefore = filePanel.state.contentTick;
    revokeCalls.length = 0;

    await a.revokeAutoDone('13');

    expect(revokeCalls).toEqual(['13']);
    expect(turn.autoDone ?? []).toHaveLength(0);
    expect(filePanel.state.version, '撤回是一次新写入：文件栏回到当前版').toBeNull();
    expect(filePanel.state.contentTick).toBe(tickBefore + 1);
    expect(lists).toEqual(['th-file-undo']);
    filePanel.setThread(null);
    filePanel.registerLoaders({ list: undefined });
  });

  it('撤回存记忆那种老形状的项：不碰文件栏', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('记一下');
    await Promise.resolve();
    liveHandlers!.onCustom?.('auto_done', { items: [MEMORY_ITEM] });
    filePanel.registerLoaders({
      list: async () => {
        throw new Error('存记忆的撤回不该重拉文件清单');
      }
    });
    filePanel.setThread('th-memory-undo');
    const tickBefore = filePanel.state.contentTick;
    revokeCalls.length = 0;

    await a.revokeAutoDone('9');

    expect(revokeCalls).toEqual(['9']);
    expect(filePanel.state.contentTick).toBe(tickBefore);
    filePanel.setThread(null);
    filePanel.registerLoaders({ list: undefined });
  });

  it('同一文件改两次：撤完后一次，前一次仍显示「后面又被改过」、不给按钮（卡没刷新不是病——后端也会拒）', async () => {
    // glm54 P2-6 证伪：撤回在存储层是「把旧内容当成新的一版写回去」（版本号往前走），前一次产出的那一版
    // 回不到「当前版」，再撤它照样被拒。所以卡上保持原样是对的；后端那头由 AssistantActionFileUndoTest 钉着。
    const { a } = setup();
    a.state.gateDone = true;
    a.send('同一个文件帮我改两处');
    await Promise.resolve();
    const turn = a.cur()!;
    const earlier = {
      id: '21',
      toolName: 'write_file',
      summary: '已写入 a.md（文件 a.md#v2）',
      undo: 'none',
      reasonCode: 'superseded',
      reason: '这个文件在后面又被改过，不能只撤这一条；要退回请在文件栏的「历史版本」里挑一版恢复',
      path: 'a.md'
    };
    const later = { id: '22', toolName: 'edit_file', summary: '已改好 a.md（文件 a.md#v3）', undo: 'restore', reason: '', path: 'a.md' };
    liveHandlers!.onCustom?.('auto_done', { items: [earlier, later] });
    filePanel.registerLoaders({ list: async () => [] });
    filePanel.setThread('th-file-undo');
    await filePanel.refreshList();
    revokeCalls.length = 0;

    await a.revokeAutoDone('22');

    expect(revokeCalls).toEqual(['22']);
    expect(turn.autoDone).toHaveLength(1);
    expect(turn.autoDone![0]).toMatchObject({ id: '21', undo: 'none', reasonCode: 'superseded' });
    const view = autoDoneView(turn.autoDone![0], {});
    expect(view.stuck).toBe(true);
    expect(view.note).toBe('后面又被改过');
    filePanel.setThread(null);
    filePanel.registerLoaders({ list: undefined });
  });
});



describe('过程行时间线（2026-12-20 拍板 Q1-1）：正文分段 textSegs 与存档 textMark', () => {
  it('实时：两段正文中间夹工具——各成一段、seq 与工具共用计数器递增、段末标 done 但不定稿', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('查一下');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextDelta?.('m1', '第一段');
    liveHandlers!.onTextEnd?.('m1');
    liveHandlers!.onToolStart?.('tc1', 'query_my_todos');
    liveHandlers!.onToolResult?.('tc1', '{"total":1}');
    liveHandlers!.onTextStart?.('m2', 'assistant');
    liveHandlers!.onTextDelta?.('m2', '第二段');
    liveHandlers!.onTextEnd?.('m2');
    expect(turn.textSegs).toHaveLength(2);
    expect(turn.textSegs[0]).toMatchObject({ text: '第一段', done: true });
    expect(turn.textSegs[1]).toMatchObject({ text: '第二段', done: true });
    expect(turn.textSegs[1].seq).toBeGreaterThan(turn.textSegs[0].seq);
    expect(turn.steps[0].seq).toBeGreaterThan(turn.textSegs[0].seq);
    expect(turn.steps[0].seq).toBeLessThan(turn.textSegs[1].seq);
    expect(turn.streamDone).toBe(false);
    expect(turn.bufText).toBe('第一段第二段');
  });

  it('实时：delta 先于 START 到达也不丢内容（补建一段）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('查一下');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onTextDelta?.('m1', '没有开始帧的正文');
    expect(turn.textSegs).toHaveLength(1);
    expect(turn.textSegs[0].text).toBe('没有开始帧的正文');
    expect(turn.textSegs[0].done).toBe(false);
    liveHandlers!.onTextEnd?.('m1');
    expect(turn.textSegs[0].done).toBe(true);
  });

  it('实时：两段正文按 messageId 各归各段（交错 START 不串段）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('查一下');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextStart?.('m2', 'assistant');
    liveHandlers!.onTextDelta?.('m1', 'A');
    liveHandlers!.onTextDelta?.('m2', 'B');
    liveHandlers!.onTextEnd?.('m1');
    liveHandlers!.onTextEnd?.('m2');
    expect(turn.textSegs.map((s) => s.text)).toEqual(['A', 'B']);
    expect(turn.textSegs.map((s) => s.done)).toEqual([true, true]);
  });

  it('实时：空正文消息（START+END 无字）不留下空段', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('查一下');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onTextStart?.('m1', 'assistant');
    liveHandlers!.onTextEnd?.('m1');
    expect(turn.textSegs).toHaveLength(0);
  });

  it('回放：同一回合混着旧行（无 textMark）与新行（有 textMark）时旧正文不丢', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { role: 'user', content: '问题' },
      { role: 'assistant', content: '旧卡前句', toolSteps: JSON.stringify([{ id: 'c0', name: 'n', argsText: '', brief: '', status: 'ok' }]) },
      {
        role: 'assistant',
        content: '新卡后总结',
        toolSteps: JSON.stringify({ steps: [], thinkSegs: [], textMark: { seq: 3 } })
      }
    ]);
    const t = a.state.turns[0];
    expect(t.textSegs.map((s) => s.text).sort()).toEqual(['新卡后总结', '旧卡前句'].sort());
    expect(t.textSegs.some((s) => s.text === '旧卡前句' && s.seq === Number.MAX_SAFE_INTEGER)).toBe(true);
    expect(t.textSegs.some((s) => s.text === '新卡后总结' && s.seq === 3)).toBe(true);
  });

  it('回放：带 textMark 的存档按 seq 恢复正文段；老数据（无 textMark）合成单段排最后', () => {
    const { a } = setup();
    a.rebuildFromHistory([
      { role: 'user', content: '问题' },
      {
        role: 'assistant',
        content: '先查一下',
        toolSteps: JSON.stringify({ steps: [], thinkSegs: [], textMark: { seq: 0 } })
      },
      {
        role: 'assistant',
        content: '查完了',
        toolSteps: JSON.stringify({
          steps: [{ id: 'c1', name: 'query_my_todos', argsText: '', brief: '', status: 'ok', seq: 2 }],
          thinkSegs: [],
          textMark: { seq: 3 }
        })
      }
    ]);
    const t = a.state.turns[0];
    expect(t.textSegs).toHaveLength(2);
    expect(t.textSegs[0]).toMatchObject({ text: '先查一下', seq: 0, done: true });
    expect(t.textSegs[1]).toMatchObject({ text: '查完了', seq: 3, done: true });
    expect(t.bufText).toBe('先查一下' + String.fromCharCode(10) + String.fromCharCode(10) + '查完了');
    expect(t.steps[0].seq).toBe(2);
    // 老数据：无 textMark → 不拆段，渲染层按单段排最后（textSegs 为空）
    a.rebuildFromHistory([
      { role: 'user', content: '问题' },
      { role: 'assistant', content: '老回答', toolSteps: JSON.stringify([{ id: 'c1', name: 'n', argsText: '', brief: '', status: 'ok' }]) }
    ]);
    expect(a.state.turns[0].textSegs).toEqual([]);
    expect(a.state.turns[0].bufText).toBe('老回答');
  });
});

describe('Q9-17：运行中长参数不再按 400 字截断（所有工具统一 64K 上限，运行中也能看完整参数）', () => {
  it('超过 400 字的 edit_file 入参流式到达后仍是完整 JSON；普通工具 1000 字也保留（≤64K 封顶）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('改文件');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onToolStart?.('tc-edit', 'edit_file');
    const longOld = Array.from({ length: 40 }, (_, i) => `旧行${i}`).join('\n');
    const longNew = Array.from({ length: 42 }, (_, i) => `新行${i}`).join('\n');
    const payload = JSON.stringify({ path: 'docs/zh-CN.ts', old_text: longOld, new_text: longNew });
    expect(payload.length).toBeGreaterThan(400);
    // 按 100 字一段流式到达
    for (let i = 0; i < payload.length; i += 100) {
      liveHandlers!.onToolArgs?.('tc-edit', payload.slice(i, i + 100));
    }
    const step = turn.steps[0];
    expect(step.argsText.length).toBe(payload.length);
    const parsed = JSON.parse(step.argsText) as { path?: string; old_text?: string; new_text?: string };
    expect(parsed.path).toBe('docs/zh-CN.ts');
    expect(parsed.old_text).toBe(longOld);
    expect(parsed.new_text).toBe(longNew);

    liveHandlers!.onToolStart?.('tc-query', 'query_my_todos');
    liveHandlers!.onToolArgs?.('tc-query', 'x'.repeat(1000));
    const q = turn.steps.find((s) => s.id === 'tc-query')!;
    expect(q.argsText.length).toBe(1000);
    // 超 64K 才封顶
    liveHandlers!.onToolStart?.('tc-huge', 'execute');
    liveHandlers!.onToolArgs?.('tc-huge', 'y'.repeat(70_000));
    const huge = turn.steps.find((s) => s.id === 'tc-huge')!;
    expect(huge.argsText.length).toBe(64_000);
  });
});

describe('Q9-03 / Q9-19 / Q9-22：tool_denied 独立状态、历史时间与模型、确认补跑轮标记', () => {
  it('tool_denied 把对应步骤标 denied（不是 err），找不到步骤也补一条 denied', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('写文件');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onToolStart?.('tc-deny', 'write_file');
    liveHandlers!.onToolArgs?.('tc-deny', '{"path":"a.md"}');
    liveHandlers!.onCustom?.('tool_denied', { toolCallId: 'tc-deny', toolName: 'write_file', message: '计划阶段不执行写操作' });
    const ds = turn.steps.find((s) => s.id === 'tc-deny')!;
    expect(ds.status).toBe('denied');
    expect(ds.resultFull).toBe('计划阶段不执行写操作');
    liveHandlers!.onCustom?.('tool_denied', { toolCallId: 'tc-missing', toolName: 'execute', message: '被拒' });
    const added = turn.steps.find((s) => s.id === 'tc-missing')!;
    expect(added.status).toBe('denied');
    expect(added.resultFull).toBe('被拒');
  });

  it('点停止后残留 run 步骤标 stopped（不冒充运行中/完成）', async () => {
    const { a } = setup();
    a.state.gateDone = true;
    a.send('跑命令');
    await Promise.resolve();
    const turn = a.cur()!;
    liveHandlers!.onToolStart?.('tc-run', 'execute');
    liveHandlers!.onToolArgs?.('tc-run', '{"command":"node long.cjs"}');
    expect(turn.steps[0].status).toBe('run');
    a.stop();
    stopTurn();
    await vi.waitFor(() => expect(turn.phase).toBe('stopped'));
    expect(turn.steps[0].status).toBe('stopped');
  });

  it('历史重建：startedAt 取消息 createTime（缺失为 0 不伪造），模型从 assistant 行回填', async () => {
    const { a } = setup();
    const created = '2026-12-26 09:05:00';
    a.rebuildFromHistory(
      [
        { role: 'user', content: '昨天的问题', createTime: created },
        { role: 'assistant', content: '昨天的回答', createTime: created, model: 'model-a' },
        { role: 'user', content: '今天的问题', createTime: '2026-12-27 10:00:00' },
        { role: 'assistant', content: '今天的回答', createTime: '2026-12-27 10:00:01', model: 'model-b' }
      ],
      'thread-history-1'
    );
    expect(a.state.turns).toHaveLength(2);
    expect(a.state.turns[0].startedAt).toBe(new Date(2026, 11, 26, 9, 5, 0).getTime());
    expect(a.state.turns[0].model).toBe('model-a');
    expect(a.state.turns[1].startedAt).toBe(new Date(2026, 11, 27, 10, 0, 0).getTime());
    expect(a.state.turns[1].model).toBe('model-b');
    // 没有 createTime 的历史行不伪造当前时刻
    a.rebuildFromHistory([{ role: 'user', content: '无时间' }, { role: 'assistant', content: '答' }], 'thread-history-2');
    expect(a.state.turns[0].startedAt).toBe(0);
  });
});

describe('外接知识库（二期之二 WP4-B）：knowledge_search 引用合并 / 降级 / 阻断 / 空结果', () => {
  async function startTurn(question = '员工年假有几天？') {
    const ctx = setup();
    ctx.a.state.gateDone = true;
    ctx.a.send(question);
    await Promise.resolve();
    return { ...ctx, turn: ctx.a.cur()! };
  }

  it('工具步骤显示「查询知识库」；OK 结果（双层编码）按 index 合并、过滤危险 URL 与越界编号', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onToolStart?.('tc-k1', 'knowledge_search');
    expect(turn.steps[0].verb).toBe('查询知识库');
    const payload = {
      tool: 'knowledge_search',
      status: 'ok',
      references: [
        { index: 2, fileName: '考勤与休假制度.docx', snippet: '年假申请提前 3 个工作日', page: 3, kbName: '制度手册', score: 0.79, sourceUrl: 'https://kb.example.com/2' },
        { index: 1, fileName: '员工手册2026.pdf', snippet: '满 1 年不满 10 年 5 天', page: 12, kbName: '制度手册', score: 0.86, sourceUrl: 'javascript:alert(1)' },
        { index: 11, fileName: '越界.pdf', snippet: '不应展示' },
        { index: 0, fileName: '非法.pdf', snippet: '不应展示' }
      ]
    };
    liveHandlers!.onToolResult?.('tc-k1', JSON.stringify(JSON.stringify(payload)));
    expect(turn.steps[0].status).toBe('ok');
    expect(turn.knowledgeStatus).toBe('OK');
    expect(turn.knowledgeSources?.map((s) => s.index)).toEqual([1, 2]);
    expect(turn.knowledgeSources?.[0].sourceUrl).toBeUndefined();
    expect(turn.knowledgeSources?.[1].sourceUrl).toBe('https://kb.example.com/2');
    expect(turn.knowledgeSources?.[0].page).toBe(12);
  });

  it('多次检索合并：同 index 后到覆盖、按编号升序、最多 10 条', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onToolStart?.('tc-k1', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-k1',
      JSON.stringify({ tool: 'knowledge_search', status: 'OK', references: [{ index: 1, fileName: 'old.pdf', snippet: 'old' }, { index: 2, fileName: 'b.pdf', snippet: 'b' }] })
    );
    liveHandlers!.onToolStart?.('tc-k2', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-k2',
      JSON.stringify({
        tool: 'knowledge_search',
        status: 'OK',
        references: [
          { index: 1, fileName: 'new.pdf', snippet: 'new' },
          ...[3, 4, 5, 6, 7, 8, 9, 10, 11].map((i) => ({ index: i, fileName: `f${i}.pdf`, snippet: `s${i}` }))
        ]
      })
    );
    expect(turn.knowledgeSources?.length).toBe(10);
    expect(turn.knowledgeSources?.map((s) => s.index)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]);
    expect(turn.knowledgeSources?.[0].fileName).toBe('new.pdf');
  });

  it('EMPTY：不伪造引用、状态记为 EMPTY、工具步骤不算失败', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onToolStart?.('tc-empty', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-empty',
      JSON.stringify({ tool: 'knowledge_search', status: 'EMPTY', references: [{ index: 1, fileName: 'fake.pdf', snippet: '不应被采用' }] })
    );
    expect(turn.knowledgeStatus).toBe('EMPTY');
    expect(turn.knowledgeSources ?? []).toEqual([]);
    expect(turn.steps[0].status).toBe('ok');
  });

  it('DEGRADED：即使带 references 也不合并、状态记为 DEGRADED', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onToolStart?.('tc-deg', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-deg',
      JSON.stringify({ tool: 'knowledge_search', status: 'DEGRADED', message: '知识库暂不可用', references: [{ index: 1, fileName: 'fake.pdf', snippet: '不应被采用' }] })
    );
    expect(turn.knowledgeStatus).toBe('DEGRADED');
    expect(turn.knowledgeSources ?? []).toEqual([]);
    expect(turn.steps[0].status).toBe('err');
  });

  it('BLOCKED：清空既有引用、状态记为 BLOCKED', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onToolStart?.('tc-ok', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-ok',
      JSON.stringify({ tool: 'knowledge_search', status: 'OK', references: [{ index: 1, fileName: 'a.pdf', snippet: 'a' }] })
    );
    expect(turn.knowledgeSources?.length).toBe(1);
    liveHandlers!.onToolStart?.('tc-blk', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-blk',
      JSON.stringify({ tool: 'knowledge_search', status: 'BLOCKED', message: '知识库不可用，本次未回答，请稍后重试' })
    );
    expect(turn.knowledgeStatus).toBe('BLOCKED');
    expect(turn.knowledgeSources ?? []).toEqual([]);
  });

  it('run 错误事件：识别知识库阻断 / 降级，普通错误不受影响', async () => {
    const blocked = await startTurn();
    blocked.turn.autoRetried = true;
    liveHandlers!.onRunError?.('知识库不可用，本次未回答，请稍后重试', 'KNOWLEDGE_BLOCKED');
    expect(blocked.turn.knowledgeStatus).toBe('BLOCKED');
    finishTurn();
    await vi.waitFor(() => expect(blocked.a.state.sending).toBe(false));

    const degraded = await startTurn();
    degraded.turn.autoRetried = true;
    liveHandlers!.onRunError?.('知识库暂不可用', 'KNOWLEDGE_UNAVAILABLE');
    expect(degraded.turn.knowledgeStatus).toBe('DEGRADED');
    finishTurn();
    await vi.waitFor(() => expect(degraded.a.state.sending).toBe(false));

    const plain = await startTurn();
    plain.turn.autoRetried = true;
    liveHandlers!.onRunError?.('模型调用超时', 'TIMEOUT');
    expect(plain.turn.knowledgeStatus ?? null).toBeNull();
    finishTurn();
    await vi.waitFor(() => expect(plain.a.state.sending).toBe(false));
  });

  it('普通对话与 web_search 来源不受影响', async () => {
    const { turn } = await startTurn('今天天气');
    liveHandlers!.onToolStart?.('tc-w', 'web_search');
    liveHandlers!.onToolResult?.(
      'tc-w',
      JSON.stringify({ status: 'OK', rows: [{ name: '示例', url: 'https://example.com/a', siteName: 'example.com' }] })
    );
    expect(turn.citations).toEqual([{ title: '示例', url: 'https://example.com/a', siteName: 'example.com' }]);
    expect(turn.knowledgeSources ?? []).toEqual([]);
    expect(turn.knowledgeStatus ?? null).toBeNull();
  });
});

describe('Q1 系统先查知识库：CUSTOM knowledge_pre_search 事件', () => {
  async function startTurn(question = '员工年假有几天？') {
    const ctx = setup();
    ctx.a.state.gateDone = true;
    ctx.a.send(question);
    await Promise.resolve();
    return { ...ctx, turn: ctx.a.cur()! };
  }

  it('OK：写入预查标记与状态，按 index 合并引用，过滤危险 URL 与越界/非法项', async () => {
    const { turn } = await startTurn();
    expect(turn.knowledgePreSearch ?? false).toBe(false);
    liveHandlers!.onCustom?.('knowledge_pre_search', {
      status: 'OK',
      query: '员工年假有几天',
      references: [
        { index: 2, fileName: '考勤与休假制度.docx', snippet: '年假申请提前 3 个工作日', page: 3, kbName: '制度手册', score: 0.79 },
        { index: 1, fileName: '员工手册2026.pdf', snippet: '满 1 年不满 10 年 5 天', page: 12, kbName: '制度手册', score: 0.86, sourceUrl: 'javascript:alert(1)' },
        { index: 11, fileName: '越界.pdf', snippet: '不应展示' },
        { index: 0, fileName: '非法.pdf', snippet: '不应展示' },
        null
      ]
    });
    expect(turn.knowledgePreSearch).toBe(true);
    expect(turn.knowledgeStatus).toBe('OK');
    expect(turn.knowledgeSources?.map((s) => s.index)).toEqual([1, 2]);
    expect(turn.knowledgeSources?.[0].sourceUrl).toBeUndefined();
    expect(turn.knowledgeSources?.[1].page).toBe(3);
  });

  it('EMPTY / DEGRADED 不合并引用；BLOCKED 清空既有引用并走阻断状态', async () => {
    const empty = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', {
      status: 'EMPTY',
      references: [{ index: 1, fileName: 'fake.pdf', snippet: '不应被采用' }]
    });
    expect(empty.turn.knowledgePreSearch).toBe(true);
    expect(empty.turn.knowledgeStatus).toBe('EMPTY');
    expect(empty.turn.knowledgeSources ?? []).toEqual([]);

    const degraded = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', {
      status: 'DEGRADED',
      references: [{ index: 1, fileName: 'fake.pdf', snippet: '不应被采用' }]
    });
    expect(degraded.turn.knowledgePreSearch).toBe(true);
    expect(degraded.turn.knowledgeStatus).toBe('DEGRADED');
    expect(degraded.turn.knowledgeSources ?? []).toEqual([]);

    const blocked = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', {
      status: 'OK',
      references: [{ index: 1, fileName: 'a.pdf', snippet: 'a' }]
    });
    expect(blocked.turn.knowledgeSources?.length).toBe(1);
    liveHandlers!.onCustom?.('knowledge_pre_search', {
      status: 'BLOCKED',
      references: [{ index: 2, fileName: 'b.pdf', snippet: 'b' }]
    });
    expect(blocked.turn.knowledgePreSearch).toBe(true);
    expect(blocked.turn.knowledgeStatus).toBe('BLOCKED');
    expect(blocked.turn.knowledgeSources ?? []).toEqual([]);
  });

  it('OK 但无合法引用按 EMPTY 处理，不假报命中', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', { status: 'OK', references: 'oops' });
    expect(turn.knowledgePreSearch).toBe(true);
    expect(turn.knowledgeStatus).toBe('EMPTY');
    expect(turn.knowledgeSources ?? []).toEqual([]);
  });

  it('非法/缺失字段事件被忽略；旧后端不发明该事件时保持现状', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', null);
    liveHandlers!.onCustom?.('knowledge_pre_search', 'garbage');
    liveHandlers!.onCustom?.('knowledge_pre_search', { status: 'WEIRD', references: [{ index: 1, fileName: 'a.pdf' }] });
    liveHandlers!.onCustom?.('knowledge_pre_search', { references: [{ index: 1, fileName: 'a.pdf' }] });
    liveHandlers!.onCustom?.('knowledge_pre_search', []);
    expect(turn.knowledgePreSearch ?? false).toBe(false);
    expect(turn.knowledgeStatus ?? null).toBeNull();
    expect(turn.knowledgeSources ?? []).toEqual([]);
  });

  it('事件值可为 JSON 字符串（含双层编码）', async () => {
    const { turn } = await startTurn();
    const payload = { status: 'OK', query: '年假', references: [{ index: 1, fileName: 'a.pdf', snippet: 's' }] };
    liveHandlers!.onCustom?.('knowledge_pre_search', JSON.stringify(payload));
    expect(turn.knowledgePreSearch).toBe(true);
    expect(turn.knowledgeStatus).toBe('OK');
    expect(turn.knowledgeSources?.map((s) => s.index)).toEqual([1]);

    const second = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', JSON.stringify(JSON.stringify(payload)));
    expect(second.turn.knowledgePreSearch).toBe(true);
    expect(second.turn.knowledgeSources?.map((s) => s.index)).toEqual([1]);
  });

  it('预查后再自查 knowledge_search：来源按既有规则合并去重（同 index 后到覆盖），仍保留系统先查标记', async () => {
    const { turn } = await startTurn();
    liveHandlers!.onCustom?.('knowledge_pre_search', {
      status: 'OK',
      references: [{ index: 1, fileName: 'pre.pdf', snippet: 'pre' }]
    });
    expect(turn.knowledgeStatus).toBe('OK');
    liveHandlers!.onToolStart?.('tc-k1', 'knowledge_search');
    liveHandlers!.onToolResult?.(
      'tc-k1',
      JSON.stringify({
        tool: 'knowledge_search',
        status: 'OK',
        references: [
          { index: 1, fileName: 'tool.pdf', snippet: 'tool' },
          { index: 2, fileName: 'extra.pdf', snippet: 'extra' }
        ]
      })
    );
    expect(turn.knowledgePreSearch).toBe(true);
    expect(turn.knowledgeStatus).toBe('OK');
    expect(turn.knowledgeSources?.map((s) => s.index)).toEqual([1, 2]);
    expect(turn.knowledgeSources?.[0].fileName).toBe('tool.pdf');
  });
});
