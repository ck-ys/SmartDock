/**
 * 助手回合状态机（批E Task E2，原型 §2.2 回合生命周期的 Vue 化）。
 *
 * <p>职责：AGUI SSE 事件 → 回合模型（thinking/acting/writing/done/stopped/error/waiting）；
 * 队列六条（v3.18）；停止幂等；打字机 S-23（buffer+60ms 合帧追赶）；HITL 等待态。
 * 视觉与 DOM 全部在组件层，本文件只做状态。</p>
 *
 * <p>纪律锚点：</p>
 * <ul>
 *   <li>AGUI 每轮重传全量 messages 历史（本地 turns 镜像维护）；runId 每轮 uuid；</li>
 *   <li>RUN_FINISHED outcome.type=interrupt = HITL 暂停（确认卡数据源，E3）；</li>
 *   <li>四处清理点：会话切换/重置前先清队列再停回合（防 drain 定时器把排队消息带进新会话）；</li>
 *   <li>onUnmounted 由组件层调用 dispose()——断流+清定时器（S-38）。</li>
 * </ul>
 */
import { reactive } from 'vue';
import { ElMessageBox } from 'element-plus';
import { autoResolveAllowed } from './hitlAuto';
import { ACT, toolVerb } from './toolVerbs';
import { normalizeUsageAmount, normalizeUsageCount } from './turnUsage';
import {
  canSubmitEdit,
  cutHistoryForEdit,
  cutTurnsForEdit,
  editErrorMessage,
  loadedConfigOfTurn,
  matchEditTarget,
  workspaceRewindOption,
  type EditSession
} from './editState';
import { beginQueueEdit, cancelQueueEdit, moveQueueItem, submitQueueEdit, type QueueEditState } from './queueEdit';
import { getAgentPrefs, lastUseKey } from './prefsStore';
import { resolveStoreIdentity, type IdentityInput } from './assistantScope';
import {
  getActiveIdentity,
  getActiveScope,
  scopedAssistantKey,
  subscribeScopeChange,
  type ScopeIdentity,
  type ScopeKey
} from '@/utils/scopeContext';
import { createAguiClient, type AguiClientOptions, type AguiTurnHandle } from '@/api/smartdock/assistant/aguiClient';
import {
  getPendingHitl,
  getPendingAskUser,
  getConversationTodo,
  getFollowups,
  getRunIssue,
  revokeAssistantAction,
  getAssistantPlanState,
  getConversationByThread,
  listMessages,
  rewindPreflight,
  rewindConversation,
  type AssistantRunIssue,
  type PendingHitlItem
} from '@/api/smartdock/assistant';
import type { AguiResume } from '@/api/smartdock/assistant/types';
import { humanizeAiError } from '@/utils/aiErrorText';
import type { AguiHandlers, AguiMessage, AguiRunInput } from '@/api/smartdock/assistant/types';
import { renderMd, renderStream } from './md';
import { parseToolJson } from './toolJson';
import {
  knowledgeStatusFromRunError,
  mergeKnowledgeReferences,
  parseKnowledgePreSearchEvent,
  parseKnowledgeSearchResult,
  type KnowledgeReference,
  type KnowledgeSearchStatus
} from './knowledgeRefs';
import { filePanel } from './filePanel';
import { folderWorkspace } from './folderWorkspaceStore';
import { OPENING_BLOCKED_MSG, shouldBlockSendForOpening } from './assistantOpening';
import { LEGACY_TEXT_SEQ } from './textSegs';
import { ensureFullAccessTicket } from './fullAccessTicket';
import type { ExpertTeamRunPlanStepVo, TeamPlanEventValue } from '@/api/smartdock/assistant/expertTeam';
/** CUSTOM `team_plan` 事件名：与 api/smartdock/assistant/expertTeam.ts 的 TEAM_PLAN_EVENT 同值。
 *  这里用局部字面量只为 type-only 引入契约类型，避免把 request/scroll-to 依赖带进 node 环境的纯函数测试。 */
const TEAM_PLAN_EVENT = 'team_plan';

function parseTeamPlanVersion(raw: unknown): number | null {
  if (typeof raw === 'number' && Number.isFinite(raw)) return raw;
  if (raw === null || raw === undefined) return null;
  const n = Number(raw);
  return Number.isFinite(n) ? n : null;
}

/** 批5 Q7-3：追问拉取递进间隔（侧车写库实测比 done 慢 2~8s）。
 *  业务反馈批1015b Q2：累计窗口 18s→30s——侧车生成允许跑到 45s，前端 18s 就放弃
 *  会永远等不到慢生成（刷新反而看得到）。
 *  稳流① Q8①（2026-10-20）：30s→90s——侧车 45s 超时 × 单线程池 8 深队列，忙时
 *  30s 窗口在队列里还没轮到；90s 兜住两轮生成周期，且配合聚焦/回页补拉（见
 *  scheduleFollowupPull），离开页面期间到手的建议回来立刻可见 */
const FOLLOWUP_PULL_DELAYS = [3500, 5500, 9000, 12000, 16000, 20000, 24000];

/** 2026-11-11 拍板 Q4-2：问题行拉取间隔——终态写赢后异步落行（终态 UPDATE + issue
 *  INSERT 两次 DB 往返），1.5s 首拉通常已可见，三轮兜底后放弃（回放走会话问题行仍能还原） */
const ISSUE_PULL_DELAYS = [1500, 4000, 9000];

/**
 * 项目工作区（契约 §6.1）：当前草稿 / 会话所属项目随每条 run 上行；没接工作台的宿主共享状态恒为空白草稿 → 永远不带。
 * 草稿态取 draftFolderId；非草稿且共享状态指向当前会话取 threadFolderId；否则不带（不串别的会话项目）。
 */
export function folderIdForRun(
  ws: { draftMode: boolean; draftFolderId: string | null; threadId: string | null; threadFolderId: string | null },
  curThreadId: string
): string | null {
  if (ws.draftMode) return ws.draftFolderId;
  return ws.threadId === curThreadId ? ws.threadFolderId : null;
}

/** 2026-11-11 拍板 Q3-2/Q4-2：原因码 → 空回答卡人话 + 下一步动作。文案只在这张表，
 *  TurnBlock（卡片）与 StatPanel（状态行）共用；后端只发七码（含 quota_daily），改文案不动后端。
 *  unknown 码不进表（表里查不到走旧通用文案，向前兼容后端新增码） */
export const ASSISTANT_ISSUE_COPY: Record<
  string,
  { text: string; action: 'retry' | 'wait' | 'quota' | 'admin' | 'quotaDaily' }
> = {
  empty: { text: '服务商返回了空回答（这次没有正文）', action: 'retry' },
  rate: { text: '请求太频繁，被限流了', action: 'wait' },
  quota: { text: '这个模型的余额或配额用完了', action: 'quota' },
  quota_daily: { text: '这个模型今天的免费次数已用完，明天恢复', action: 'quotaDaily' },
  timeout: { text: '模型这次响应超时', action: 'retry' },
  auth: { text: '模型的钥匙无效或已过期', action: 'admin' },
  other: { text: '这次没有返回内容，原因未识别', action: 'retry' }
};

/**
 * Q4：当天免费额度用完（quota_daily）识别——后端用 RUN_ERROR 码 quota_daily，或
 * 429 但文案是固定中文话术（全局异常路径）；它不是限流，不能进 60 秒倒计时/自动重试。
 */
export function isQuotaDailyError(code: string | undefined, msg: string | undefined): boolean {
  const c = String(code ?? '');
  if (c === 'quota_daily') {
    return true;
  }
  // 中文日额度话术优先于 code 判断：上游即便给了 rate 码，文案是今天的免费次数已用完也不走限流等待
  return /今天的免费(?:额度|次数)已用完/.test(msg || '');
}

/**
 * Q7-B：429 不全是限流。后端每日额度 / 企业预算 / 个人积分 / 管理员暂停也回 429，
 * 但它们是不同的人话与下一步（没有 Retry-After、不能倒计时重试）；只有真正的限流
 * 或服务商频率上限才走等待横幅。判定顺序：先排除前置拦截原文，再认限流语义。
 */
export function isRateLimitError(
  msg: string | undefined,
  code: string | undefined,
  status?: number | string
): boolean {
  const c = String(code ?? '');
  const text = msg || '';
  if (c === 'rate') {
    return true;
  }
  if (/管理员已暂停|今日对话额度已用完|预算已用完|个人积分|积分不足|余额不足|今天的免费(?:额度|次数)已用完/.test(text)) {
    return false;
  }
  if (/限流|太频繁|too many requests|rate ?limit|请求频率/i.test(text)) {
    return true;
  }
  return c === '429' || String(status ?? '') === '429';
}

/**
 * D6 合并（2026-12-15）：后端 429 文案带「约 N 秒后再试」时作为 Retry-After 的兜底。
 * RuoYi 全局异常走 HTTP 200 + body.code，前端拿不到响应头；没有秒数再由调用方回落 60 秒。
 */
export function retryAfterFromMessage(msg?: string): number | undefined {
  const m = /(?:约\s*)?(\d{1,4})\s*秒/.exec(msg || '');
  if (!m) {
    return undefined;
  }
  const n = Number(m[1]);
  return Number.isFinite(n) && n > 0 ? Math.min(n, 300) : undefined;
}

/** 计划停靠区「开始执行」发的固定文案（后端只认 planDecision+planId，文案给人看） */
export const PLAN_CONFIRM_TEXT = '按刚才的计划开始执行';

/** 工具名 → 人话动词词典 ACT 与查表函数 toolVerb：2026-12-27 对齐 ZCode 工作包 B 挪到 ./toolVerbs 纯模块
 *  （node 环境的守卫测试要直接引用）。这里原样转出 ACT，TurnBlock / audit / admin 三处的 import 不变 */
export { ACT };

/** 账本状态→中文（批I 账本两列：真实落库值 DONE/EXECUTING/FAILED/REJECTED/PENDING/REVOKED——
 *  会话页旧按不存在的 SUCCESS 判色永不命中+英文直出；admin 页与 session 页共用此表） */
export const LOG_ST: Record<string, { label: string; type: 'success' | 'warning' | 'danger' | 'info' }> = {
  DONE: { label: '已完成', type: 'success' },
  EXECUTING: { label: '执行中', type: 'warning' },
  FAILED: { label: '失败', type: 'danger' },
  REJECTED: { label: '已拒绝', type: 'info' },
  PENDING: { label: '待执行', type: 'info' },
  /** 三批④（2026-11-01）：完成卡撤回留痕行（审计页可见，业务对象已删） */
  REVOKED: { label: '已撤回', type: 'info' }
};
export function logSt(status: string): { label: string; type: 'success' | 'warning' | 'danger' | 'info' } {
  return LOG_ST[status] ?? { label: status || '—', type: 'info' };
}

export interface AssistantStep {
  id: string;
  name: string;
  verb: string;
  argsText: string;
  brief: string;
  /** 全量工具结果（批C：业务卡/来源折叠条/图表卡渲染地基；20KB 封顶防长回合内存膨胀） */
  resultFull: string;
  /** Q9-03：拒绝 / 已停止独立于失败（tool_denied → denied；停止时残留 run → stopped） */
  status: 'run' | 'ok' | 'err' | 'denied' | 'stopped';
  /** ckys3 题1：执行中工具的真实进度小字（后端 tool_progress 帧按 toolCallId 对行回填；
   *  只在 status==='run' 期间渲染，终态定格不动——慢工具不再干转圈无解释） */
  progress?: string;
  /** Q10 单步耗时：创建记 startedAt，终态结算 durMs；回放重建行恒 0（无真值不显示） */
  startedAt: number;
  durMs: number;
  /** R3(2026-10-10 拍板A) 全局事件序：与 ThinkSeg.seq 同一计数器，时间线交错渲染的排序键；
   *  回放重建行无值（undefined）= 排在 live 项之后按插入序兜底 */
  seq?: number;
}

/** R3(2026-10-10 拍板A) 思考分段：AGUI 的 REASONING_START/END 可与工具调用交错多次到达，
 *  旧单累加器把所有段拼成一坨且先后顺序丢失；每段独立计时/收合，seq 驱动与工具行交错。
 *  旧数据/回放无 thinkSegs → 渲染层用 thinkText 合成单段兜底（零迁移）。 */
export interface ThinkSeg {
  id: string;
  text: string;
  done: boolean;
  /** 段起点（REASONING_START 时刻）；回放合成段恒 0 */
  startedAt: number;
  /** 段耗时（REASONING_START→END）；0=未知（回放/无标记） */
  durMs: number;
  /** 全局事件序（模块级单调递增，跨 resume 轮不回卷） */
  seq: number;
}

/** 过程行时间线（2026-12-20 拍板 Q1-1）：一段正文（按 AGUI TEXT_MESSAGE_START/END 分段）。
 *  seq 与 ThinkSeg.seq / AssistantStep.seq 共用同一全局计数器——渲染层据此把正文插在它发生的位置；
 *  老数据（存档无 textMark）不拆段，渲染层按「过程在前、正文在后」兜底。 */
export interface TextSeg {
  id: string;
  text: string;
  /** 全局事件序（模块级单调递增，跨 resume 轮不回卷） */
  seq: number;
  /** 该段 TEXT_MESSAGE_END 已到 */
  done: boolean;
}

/** HITL 确认卡数据（RUN_FINISHED interrupt outcome 提取；resume=interruptId+status 契约） */
export interface HitlAsk {
  /** resume 契约键=Interrupt.id（threadId:toolCallId 复合，服务端 keySet 逐字匹配；E2E 实证纯 toolCallId 会被 must-cover 拒） */
  interruptId: string;
  /** 本轮全部悬挂 id（三审 P1-2：一 run 可挂 2 个，服务端要求 resume 集合全等——只回一张卡的 id 会被拒） */
  pendingIds: string[];
  /** 框架 interrupt metadata 自带工具名（CF-1）：act_remind → 富卡形态（chips/附言/证据行） */
  toolName?: string;
  /** 模型原始工具入参（CF-1）：metadata.toolInput（Map 或 JSON 字符串两形态，提取时归一） */
  toolInput?: Record<string, unknown>;
  reason?: string;
  message?: string;
  /** 后端本轮实际生效档位（interrupt metadata.effectiveAutoLevel）：完全访问自动确认必须以它为准，
   *  缺失/降级 ask 时绝不代点（防本地缓存回执失效时绕过服务端降级） */
  effectiveAutoLevel?: string;
  /** 确认卡状态：pending 待确认 → run 已确认执行中（本轮 resume 的 turn 完成后收 done） */
  cardState: 'pending' | 'run' | 'done';
  /** 取消路径标记（卡态 done 时区分「已执行/已取消」） */
  cancelled?: boolean;
  /** 079：确认后点停止标记——工具是否真执行未知，卡面不得断言「已执行完成」 */
  stopped?: boolean;
}

/** CF-1 确认卡编辑回执：经框架 editedArgs 全量替换回传工具入参（javap 实证 AguiMessageConverter） */
export interface HitlEdits {
  /** 附言（催办留言）最终文本 */
  message?: string;
  /** 删人后的保留名单（subjectUserId 集合）；undefined=不改动（全量） */
  targetUserIds?: Array<number | string>;
  /** 批W2：转发备注 / 审核备注·退回原因（act_forward / act_audit 卡） */
  remark?: string;
  /** 批F2 表单卡（act_create_mission）：五字段即工具完整参数面，直接构造 editedArgs
   *  整体替换（不依赖 toolInput 镜像做底——glm53 批F 审查 P2-2 回修）；键名蛇形对齐
   *  @ToolParam；空串=该字段留空 */
  formCreate?: {
    missionName: string;
    missionType: number;
    beginTime: string;
    endTime: string;
    description: string;
  };
  /** 五需求批 R4a 表单卡（act_create_template）：四键即工具完整参数面，直接构造
   *  editedArgs 整体替换（formCreate 同模式）；fieldsJson 由 TemplateCard 序列化，
   *  键名蛇形对齐 @ToolParam */
  formTemplate?: {
    templateName: string;
    fieldsJson: string;
    description: string;
    visibility: 'PRIVATE' | 'PUBLIC';
  };
}

/** 题8 甲：一行反问回执（结局 + 逐题问答）。outcome 四态对齐 ZCode：
 *  answered=答了 / cancelled=忽略或弃卡 / timeout=超时未答（后端按自动继续收尾） */
/** 专家团派工计划（第三期，2026-12-24 W4）：CUSTOM team_plan 事件驱动，与 plan 卡同通道 */
export type TeamPlanCardStatus = 'pending' | 'cancelled' | 'running' | 'completed' | 'partial' | 'failed' | 'expired';

export interface AssistantTeamPlan {
  teamRunId: string;
  teamId: string;
  teamName: string;
  leadName?: string;
  members: ExpertTeamRunPlanStepVo[];
  question?: string | null;
  status: TeamPlanCardStatus;
  /** 用户点了「改计划」：只聚焦输入框 + 预填，不发任何请求；新计划到达时本卡置 expired */
  adjustRequested?: boolean;
}

export interface AssistantAskReceipt {
  id: string;
  questions: import('@/api/smartdock/assistant').AssistantAskUserCard['questions'];
  outcome: 'answered' | 'cancelled' | 'timeout' | 'skipped';
  answers: import('@/api/smartdock/assistant').AssistantAskUserAnswer[];
  /** 工具执行失败（模型调 ask_user 本身报错）——行首仍是「已询问」，旁边挂「执行失败」 */
  failed?: boolean;
  /** 失败原因（悬停「执行失败」看，可复制） */
  failReason?: string;
}

export interface AssistantTurn {
  id: string;
  /** Q8 消息编辑：这条用户消息在消息表里的行 id（历史回放从消息行取；本页刚发出的回合没有=null，
   *  进编辑时现查）。编辑回退只能用真实行 id，前端回合号不行。 */
  msgId?: string | number | null;
  /** Q9-13：历史消息行的模型名（消息表 model 字段；用来在相邻轮模型变化时画分隔线，活体轮暂无） */
  model?: string;
  /** Q9-22：确认 / 取消确认卡触发的补跑轮——不画用户气泡、不建导航刻度 */
  confirmResume?: boolean;
  question: string;
  phase: 'thinking' | 'acting' | 'writing' | 'waiting' | 'done' | 'stopped' | 'error';
  /** 思考行（档位只改请求参数，展示数据驱动：模型真返回 reasoning 才有内容） */
  thinkText: string;
  thinkDone: boolean;
  /** 思考链路批(1008 用户报障)：REASONING_START 已到——闸关/模型无思考内容时
   *  也凭结构标记显示「正在思考…」占位，不再要求 thinkText 非空才渲染 */
  thinkActive: boolean;
  /** 批8-3 回修（k3 P1-5）：纯思考段耗时（REASONING_START→END），0=未知（回放/无思考）——
   *  「已思考 · N 秒」曾用整轮 durMs（含工具+撰写）系统性夸大；
   *  R3(2026-10-10) 多段化后=各段 durMs 之和 */
  thinkDurMs: number;
  /** R3(2026-10-10 拍板A) 思考分段：与工具步按事件序交错渲染；thinkText 仍同步维护全量拼接
   *  （旧消费方零改动） */
  thinkSegs: ThinkSeg[];
  /** 过程行时间线：正文分段（与 thinkSegs/steps 按 seq 交错）；老数据回放为空 */
  textSegs: TextSeg[];
  steps: AssistantStep[];
  /** 打字机：bufText=网络增量累积；shownLen=已显示长度（60ms 合帧追赶） */
  bufText: string;
  shownLen: number;
  streamDone: boolean;
  answerHtml: string;
  errorMsg: string;
  /** AU-35(1008)：AGUI RUN_ERROR 的结构化 code（错误卡按 code+文案双保险判定挂起中断类） */
  errorCode: string;
  /** 业务批(1015) Q9：人话化错误背后的原始报错（超时/内部类映射后原文收进折叠详情，排错可查现场） */
  errorDetail?: string;
  /** Q13：本条用户消息携带的附件卡片（仅展示；实际附件挂在本会话上由后端读取） */
  attachments?: Array<{ name: string; size?: number }>;
  /** 常规 · 失败自动重试：本轮原始请求（由 runTurn 写入，最多重试一次） */
  retryPayload?: { q: string; stamp: string; fwd: Record<string, unknown> };
  /** 重试深度（0=首轮，1=自动重试轮；≥1 不再重试） */
  retryDepth?: number;
  /** 已自动重试过（防同一轮重复调度） */
  autoRetried?: boolean;
  /** Q7-B：429 限流——Retry-After 倒计时截止时刻（毫秒）；倒计时结束前禁用重试，且不自动重发 */
  retryAfterAt?: number;
  /** Q7-B：是否真·限流（与每日额度/管理员暂停/个人积分等 429 前置拦截区分） */
  rateLimited?: boolean;
  /** 本轮 runId（排错/续看用；自动重试会换新 runId，靠 resumeRound 防重复落用户消息） */
  runId?: string;
  /** 2026-11-11 拍板 Q3-2：「这轮为什么没回答」原因码（empty/rate/quota/quota_daily/timeout/auth/other）；
   *  活体=空回答卡延时拉 /run/{runId}/issue，回放=按问题行 messageId 挂回。无原因的空回答不设 */
  issueCode?: string;
  /** 原因背后的服务商原文（后端已脱敏）——仅管理员可展开（TurnBlock/StatPanel 按 superadmin 判） */
  issueDetail?: string | null;
  costYuan: number | null;
  tokens: number | null;
  /** 计费批 Q5：本轮扣费来源明细（后端 cost_meta 下发；1 积分 = 1 分钱） */
  costSource: '' | 'WALLET' | 'PREPAID' | 'PREPAID+WALLET' | 'NONE';
  costCredits: number;
  costWalletYuan: number | null;
  costEstimated: boolean;
  costInputTokens: number | null;
  costOutputTokens: number | null;
  /** ckys3 解锁板题9（2026-11-12）：本轮注入了几条记忆/多少字（CUSTOM memory_turn）；
   *  null=没命中或拿不到 run 上下文→不显示（不猜、不硬凑） */
  memInjected: { count: number; chars: number } | null;
  /** ckys3 解锁板题8：本轮被同主题覆盖的旧记忆（旧→新），渲染「记忆已更新」小卡 */
  memUpdated: Array<{ from: string; to: string }>;
  stamp: string;
  startedAt: number;
  durMs: number;
  toolCalls: number;
  hitl: HitlAsk | null;
  /** 计划卡（P1-3）：CUSTOM plan 事件驱动；后端无触发源时恒 null 不渲染。
   *  多实例批 4：planId 用于精确确认/取消（旧卡重复点击返回 409）；status 由
   *  /plan/state 轮询回填（另一标签页确认后本页旧卡自动置灰）。 */
  plan: {
    planId?: string;
    title?: string;
    steps: Array<{ label: string; state: 'pending' | 'run' | 'done' | 'edit' }>;
    status?: 'pending' | 'confirmed' | 'cancelled' | 'adjusted' | 'expired';
  } | null;
  /** 专家团派工计划（第三期）：CUSTOM team_plan 事件驱动；同会话更早的 pending 置 expired；
   *  状态由 TeamPlanCard（确认/取消）+ 轮询回填。历史回放不重放 CUSTOM 帧 → 恒 null（由开团记录重建）。 */
  teamPlan?: AssistantTeamPlan | null;
  /** G6（2026-12-01 查漏板）：本轮随消息上行带走的计划决策——发送失败且服务端没收到时
   *  用它把卡片退回「待确认」并挂回 planDecisionNext，点发送重试会再带一次 */
  planDecisionSent?: { kind: 'confirm' | 'cancel' | 'adjust'; planId?: string } | null;
  /** 2026-12-02 多审（hy4fh P2）：发这一轮时的会话代数——旧回合的晚归错误/对账不得把
   *  决策挂回已经切走的新会话（切会话会清空 planDecisionNext 并递增 convGen）。 */
  convGenAtSend?: number;
  /** G3-A1：MCP elicitation 反问卡（CUSTOM 'elicitation' 帧，run 内挂起随本回合走）；
   *  作答走独立端点不走 resolveHitl；过期前端本地收卡（后端超时 CANCEL 兜底闭环） */
  elicitations: import('@/api/smartdock/assistant').AssistantElicitationCard[];
  /** 题12 案1：内置结构化反问卡（CUSTOM 'ask_user' 帧，run 内挂起随本回合走）；
   *  作答走独立端点，答完工具结果回到模型继续跑，过期本地收卡 */
  askUsers: import('@/api/smartdock/assistant').AssistantAskUserCard[];
  /** 题8 甲（2026-11-06）：反问回执——卡消失后留一行「已询问」，展开看逐题问答。
   *  与 askUsers 的区别：askUsers 是「还在等你答」，回执是「已经问过、结局是什么」 */
  askReceipts: AssistantAskReceipt[];
  /** 三批④（2026-11-01）：全自动档完成通知卡（CUSTOM 'auto_done' 帧——仅 auto 档且
   *  RUN_FINISHED 非 interrupt 收尾时后端按 run 查可撤行下发；save_memory/create_task
   *  才有行）。id=动作账本行 id（撤回端点锚点）；卡片随回合内存态走——刷新后历史回放
   *  不重放 CUSTOM 帧=卡片消失，属预期（对齐 plan/todo 帧口径）；撤回走 revokeAutoDone。
   *  写文件总板 v1.2 Q7-1（2026-12-06）：第四档「自动改文件」也走这张卡，每项带「怎么撤」（undo） */
  autoDone?: import('./autoDoneCard').AutoDoneItem[];
  /** 批5 Q7-3：LLM 生成的贴题追问（侧车异步回写消息行）；空=前端回退角色静态池 */
  followups?: string[];
  /** 自查回修：追问侧车三次拉取全部落空才置 true——「本轮未生成贴题追问」灰字只在这之后显示，
   *  否则每次回答后 3.5s+ 窗口内都会误报"未生成"（dspro 实测侧车普遍慢于 done+3.5s） */
  followupsSettled?: boolean;
  /** 业务批(1015) Q6：联网搜索来源卡（live 回合从 web_search 结果结构化提取；
   *  历史回放不落 resultFull 故不重建——与 DataCard 同限） */
  citations?: Array<{ title: string; url: string; siteName?: string }>;
  /** 外接知识库（二期之二 WP4-B）：knowledge_search 结构化来源卡（编号按工具 index，最多 10 条；
   *  历史回放不落 resultFull 故不重建，与 citations 同限） */
  knowledgeSources?: KnowledgeReference[];
  /** 本轮知识库检索状态：OK / EMPTY / DEGRADED / BLOCKED；null/undefined=未调用过知识库 */
  knowledgeStatus?: KnowledgeSearchStatus | null;
  /** 2026-12-31 Q1：本轮由系统先查知识库（CUSTOM knowledge_pre_search）——
   *  true 时 TurnBlock 用系统先查专用状态行 / 尾注；false/undefined=旧流程（模型自查） */
  knowledgePreSearch?: boolean;
  /** 批6-#2：回答被中断标记——历史回放消费 end_reason（partial=仍在生成/刚断连，
   *  truncated=终局中断），气泡尾部亮「回答被中断」徽标；正常轮恒 false */
  interrupted?: boolean;
  /** 批17 Q2：本回合之前发生过上下文压缩（role=system 行驱动）——回合上方渲染
   *  「已压缩」分隔条；beforeTokens/afterTokens 供"省下约 X%"人话 */
  compactedBefore?: { beforeTokens?: number | null; afterTokens?: number | null } | null;
  /** 批A 回修（三审 P1）：本回合之前自动压缩已熔断（连续失败/压完立刻又满）——
   *  回合上方渲染橙色警示条；reason 供人话文案 */
  compactionBlockedBefore?: { reason?: string } | null;
}

export interface AssistantState {
  turns: AssistantTurn[];
  sending: boolean;
  /** B2（2026-12-16）：打开/切换会话加载历史中——禁发、界面显示加载骨架，避免拿旧 threadId 发串会话 */
  opening: boolean;
  /** 队列（v3.18）：排队消息同时上屏灰气泡（Q2A），pending=尚未转正 */
  queue: { text: string; pendingId: number }[];
  queuePaused: boolean;
  /** Q10-01：正在编辑的排队消息（目标项原位冻结；草稿暂存在编辑态里，不入队） */
  queueEditing: QueueEditState | null;
  /** R1（2026-10-13）：disabled=管理员已停用该用户的助手（批③ 用户额度禁用闸）——
   *  后端 /status 早已返回 quotaDisabled，此前前端零消费（被禁用户打开助手零提示） */
  banner: '' | 'offline' | 'auth' | 'quota' | 'degraded' | 'disabled';
  gateDone: boolean;
  gatePendQ: string;
  newbieUse: number;
  threadId: string;
  /** 草稿态：新建后还没发出第一条消息。true 时左栏不插临时行、草稿走固定 draft 作用域；
   *  发出第一条（runTurn）或打开真实会话（rebuildFromHistory）即落 false。 */
  draftMode: boolean;
  /** Q13（2026-12-15）：草稿会话行已由上传前置创建（createDraftConversation）落库；
   *  文件栏/会话文件夹上传可用真实 threadId，不再被映射成空串。 */
  draftCreated: boolean;
  /** 当前会话是否归档（AU-36）：三宿主共享的发送闸——宿主打开会话时写入，resetForNewSession 复位 */
  curConvArchived: boolean;
  /** 同类免确认积累（档1「同类只问一次」）：存确认过的工具名（如 act_remind）；切档/新会话即清 */
  autoApproved: string[];
  /** 运行模式（Q3-1，2026-12-10 照 ZCode 四项）：ask=先问 / self=自主 / plan=计划 / full=完全访问 */
  autoLevel: 'ask' | 'self' | 'plan' | 'full';
  /** T-2(1008 拍板B)：思考过程总显示开关——false=每回合思考块默认收起（点哪条开哪条），
   *  true=全部默认展开；按用户持久化，由设置页「过程显示」开关驱动 */
  showThink: boolean;
  /** 会话级 TODO 清单（ZCode 对齐 Q2，批B）：todo CUSTOM 帧实时更新 / 打开会话
   *  GET /conversation/todo 恢复；新会话清空。不随回合清——它跨回合存活直到整表替换 */
  todoItems: import('@/api/smartdock/assistant').AssistantTodoItem[];
  /** 批17 Q2：尾部悬挂的压缩标记（system 行是最后一条消息、其后还没有新回合时，
   *  MsgFlow 在消息流末尾渲染分隔条；一旦有新回合即转为该回合的 compactedBefore） */
  lastCompaction?: { beforeTokens?: number | null; afterTokens?: number | null } | null;
  /** 批A 回修（三审 P1）：尾部悬挂的「自动压缩已暂停」标记（同 lastCompaction 机制） */
  lastCompactionBlocked?: { reason?: string } | null;
  /** Q8 消息编辑（照 ZCode）：底栏编辑态会话；null = 普通输入。只有最后一条用户消息能进。 */
  editing: EditSession | null;
}

export interface UseAssistantOptions extends AguiClientOptions {
  /** 会话持久化键位（传 userId —— E5 刷新/重进按人恢复 threadId） */
  persistKey?: string;
  /** 作用域集成（Q2/Q3/Q7）：传 identity 时持久化键按 tenantId:userId:scope 分格 */
  identity?: Partial<ScopeIdentity>;
  scope?: ScopeKey;
  /** 组件层注入：输入框草稿（队列六条①「草稿自动排队」用） */
  getDraft?: () => string;
  clearDraft?: () => void;
  onToast?: (text: string, kind?: 'ok' | 'err' | 'info') => void;
  /** 打字机帧时钟（默认 rAF 不可用时 setInterval；测试注入 immediate） */
  ticker?: (fn: () => void, ms: number) => () => void;
  /** 会话重载注入：历史消息重建（E5） */
  history?: AguiMessage[];
}

/**
 * 组件层可变绑定（单例化后组件挂卸时可重设；工厂模式下=options 的可变子集）。
 * 全屏覆盖层/会话页/抽屉三宿主共用同一 store 时，草稿与 toast 归「当前可见宿主」。
 */
export type AssistantBindings = Pick<UseAssistantOptions, 'getDraft' | 'clearDraft' | 'onToast' | 'onAuthFailure'>;

function uuid(): string {
  return typeof crypto !== 'undefined' && crypto.randomUUID ? crypto.randomUUID() : 'r-' + Date.now() + '-' + Math.random().toString(36).slice(2);
}

/** 工具结果失败判别（B0 契约：TIMEOUT 也出 JSON 不抛异常——按 error 字段判） */
function resultFailed(content: string): boolean {
  // AU-47(1008)：web_search 族错误信封=顶层 "status" 非 OK（DISABLED/BAD_REQUEST/UPSTREAM_ERROR/ERROR），
  // 与 MissionTools 的 error/errorType 键家族不同——不能对整串正则 "status"：
  // 任务行级字段也叫 status（IN_PROGRESS 等任务态），会误伤正常步骤。只解析顶层信封判定
  try {
    const env = JSON.parse(content) as { status?: unknown };
    if (typeof env.status === 'string' && env.status !== 'OK') {
      return true;
    }
  } catch {
    /* 非合法 JSON（纯文本/截断）走下方旧启发式 */
  }
  return /"(error|code)"\s*:\s*("(?!(0|OK|ok)[^0-9a-zA-Z])|TIMEOUT|5\d\d)/.test(content) && /error|超时|失败/.test(content);
}

/** 批J-4+Q5-A（2026-10-10 拍板）+ 过程行 Q1-1（2026-12-20）：toolSteps 持久化 JSON → 步骤+思考段+正文位置。
 *  旧纯数组=仅步骤（零迁移）；新对象 {"steps":[...],"thinkSegs":[...],"textMark":{"seq":N}} 双取，
 *  textMark.seq=本轮正文起始序号（缺省/无该键=老对话，正文排最后兜底）；
 *  seq 透传（后端同 thread 单调计数器）——时间线按真实时序交错恢复；
 *  verb 走 ACT 词典同款映射；resultFull 留空（持久化侧不落）。 */
function parsePersistedTurnSteps(raw: unknown): { steps: AssistantStep[]; thinks: ThinkSeg[]; textMark: number | null } {
  if (typeof raw !== 'string' || !raw) {
    return { steps: [], thinks: [], textMark: null };
  }
  try {
    const parsed = JSON.parse(raw) as unknown;
    const root = parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Record<string, unknown>) : null;
    const stepsArr = (Array.isArray(parsed) ? parsed : root?.steps) as Array<Record<string, unknown>> | undefined;
    const steps: AssistantStep[] = Array.isArray(stepsArr)
      ? stepsArr
          .filter((s) => s && typeof s.name === 'string' && s.name)
          .map((s) => ({
            id: typeof s.id === 'string' && s.id ? s.id : 'h-' + Math.random().toString(36).slice(2),
            name: String(s.name),
            verb: toolVerb(String(s.name)),
            argsText: typeof s.argsText === 'string' ? s.argsText : '',
            brief: typeof s.brief === 'string' ? s.brief : '',
            resultFull: '',
            status: (s.status === 'ok' || s.status === 'err' || s.status === 'denied' || s.status === 'stopped'
              ? s.status
              : 'run') as AssistantStep['status'],
            startedAt: 0,
            durMs: 0,
            seq: typeof s.seq === 'number' ? s.seq : undefined
          }))
      : [];
    const thinksArr = root?.thinkSegs as Array<Record<string, unknown>> | undefined;
    const thinks: ThinkSeg[] = Array.isArray(thinksArr)
      ? thinksArr
          .filter((s) => s && (typeof s.id === 'string' || typeof s.text === 'string'))
          .map((s, i) => ({
            id: typeof s.id === 'string' && s.id ? s.id : 'ht' + i,
            text: typeof s.text === 'string' ? s.text : '',
            done: true,
            // durMs 无真值（未闭合段）时不用 epoch startMs——否则 segLabel 的
            // Date.now()-startedAt 兜底会显示天文秒数（三席审查回修；后端已同步补实耗）
            startedAt: typeof s.startMs === 'number' && typeof s.durMs === 'number' && s.durMs > 0 ? s.startMs : 0,
            durMs: typeof s.durMs === 'number' ? s.durMs : 0,
            seq: typeof s.seq === 'number' ? s.seq : i
          }))
      : [];
    const markRaw = (root?.textMark as Record<string, unknown> | undefined)?.seq;
    const textMark = typeof markRaw === 'number' && Number.isFinite(markRaw) ? markRaw : null;
    return { steps, thinks, textMark };
  } catch {
    return { steps: [], thinks: [], textMark: null };
  }
}

let seq = 0;

/** R3(2026-10-10) 全局事件序：thinkSegs 与 steps 共用的单调计数器——模块级而非回合级，
 *  防 HITL resume 轮新建 handlers 闭包后 seq 回卷与打断前的段/步碰撞（时间线乱序） */
let evSeq = 0;

/** ckys3 题1 三审席2 P2：回合离开直播相位（waiting/停止/断线）时清运行中步骤的
 *  进度小字——挂起等待期间不再显示「执行中·已用时」，resume 后由新节拍重写；
 *  步骤 status 保持 run（resume 续跑既有语义不变） */
function clearRunProgress(turn: { steps: Array<{ status: string; progress?: string }> }) {
  for (const s of turn.steps) {
    if (s.status === 'run' && s.progress) {
      s.progress = undefined;
    }
  }
}

/** 新回合骨架（runTurn / resolveHitl 共用） */
function emptyTurn(question: string): AssistantTurn {
  return {
    id: 't' + ++seq,
    question,
    phase: 'thinking',
    thinkText: '',
    thinkDone: false,
    thinkActive: false,
    thinkDurMs: 0,
    thinkSegs: [],
    textSegs: [],
    steps: [],
    bufText: '',
    shownLen: 0,
    streamDone: false,
    answerHtml: '',
    errorMsg: '',
    errorCode: '',
    errorDetail: '',
    rateLimited: false,
    retryAfterAt: undefined,
    costYuan: null,
    tokens: null,
    costSource: '',
    costCredits: 0,
    costWalletYuan: null,
    costEstimated: false,
    costInputTokens: null,
    costOutputTokens: null,
    memInjected: null,
    memUpdated: [],
    stamp: '',
    attachments: [],
    startedAt: Date.now(),
    durMs: 0,
    toolCalls: 0,
    hitl: null,
    plan: null,
    teamPlan: null,
    elicitations: [],
    askUsers: [],
    askReceipts: [],
    knowledgeSources: [],
    knowledgeStatus: null,
    knowledgePreSearch: false
  };
}

/**
 * 三审 P1（2026-11-07）：自动重试前把**同一个回合**清回起点——保留 id/问题/重试标记，
 * 其余流内容全清。此前重试直接 runTurn 新建回合，导致界面多一条同问题气泡、
 * history 与后端各多一条 user 消息（本批 E-3 刚堵住的重复落库换了个入口回来）。
 * 重试换**新 runId**（旧 run 已登记，复用必撞后端 409）；是否跳过 user 落库由调用方
 * 按「上一发有没有真到服务端」决定，经 forwardedProps.resumeRound 上行（后端 E-3 同款口径）。
 */
function resetTurnForRetry(turn: AssistantTurn) {
  const keepId = turn.id;
  const keepPayload = turn.retryPayload;
  const keepAttachments = turn.attachments;
  Object.assign(turn, emptyTurn(turn.question), {
    id: keepId,
    retryPayload: keepPayload,
    attachments: keepAttachments,
    retryDepth: 1,
    autoRetried: true
  });
}

/**
 * 批6-#2 回修（m3 P0-2）：远端轮询跨组件去重——抽屉（layout 常驻）与会话页
 * 可能先后对同一 threadId 挂 3s 轮询（双发 listConversations + 双份重建互相顶替）。
 * 模块级占用表：先到者盯，后到者跳过挂载（对方收敛时重建的是共享 turns，
 * 本组件响应式自动跟随，功能无损）。
 */
const remoteWatchThreads = new Set<string>();
export function tryAcquireRemoteWatch(threadId: string): boolean {
  if (remoteWatchThreads.has(threadId)) {
    return false;
  }
  remoteWatchThreads.add(threadId);
  return true;
}
export function releaseRemoteWatch(threadId: string): void {
  remoteWatchThreads.delete(threadId);
}

function mapAutoLevel(raw: string | null): AssistantState['autoLevel'] {
  if (raw === 'ask' || raw === 'self' || raw === 'plan' || raw === 'full') {
    return raw;
  }
  if (raw === 'once' || raw === 'fileauto') {
    return 'self';
  }
  if (raw === 'auto') {
    return 'full';
  }
  return 'ask';
}

export function useAssistant(options: UseAssistantOptions = {}) {
  const history: AguiMessage[] = options.history ?? [];
  // E5 会话重建：threadId 按 persistKey 持久化（刷新/重进续同一会话——后端按 threadId 记忆）
  let persistKey: string | undefined = options.persistKey;
  let scopedMode = options.identity !== undefined;
  let currentScope: ScopeKey = options.scope ?? getActiveScope();
  let currentIdentity: ScopeIdentity = scopedMode
    ? resolveStoreIdentity(options.identity)
    : { tenantId: '', userId: persistKey ? persistKey.split(':').pop() || 'anon' : 'anon' };
  if (!persistKey && scopedMode) {
    persistKey = scopedAssistantKey('thread', currentIdentity, currentScope);
  }
  // E-10（2026-11-06）：存储读取统一走 try——隐私模式/配额满时 getItem 会抛，
  // 裸读会让整个 useAssistant setup 炸掉（界面整块空白）；setItem 早就都包了 try，读写要对称
  const safeGet = (k: string): string | null => {
    try {
      return localStorage.getItem(k);
    } catch {
      return null;
    }
  };
  const savedThread = persistKey ? safeGet(persistKey) : null;
  /** Q10-06：初始 threadId 来自本地持久化（刷新恢复）——首屏 50 条外要拉回历史或清成新草稿 */
  const restoredFromStorage = Boolean(savedThread && savedThread.length > 8);
  let prefs = scopedMode
    ? getAgentPrefs(currentIdentity, currentScope)
    : getAgentPrefs(currentIdentity.userId || 'anon');
  const lastUseStorageKey = (): string =>
    scopedMode ? lastUseKey(currentIdentity, currentScope) : lastUseKey(currentIdentity.userId || 'anon');
  // Q5：手选模型按「租户 + 账号 + 范围」记忆，不再带 threadId——新任务沿用上次手选
  const modelPinKeyFor = (): string => scopedAssistantKey('modelPin', currentIdentity, currentScope);
  // 组件层可变绑定（工厂模式=直接取 options；单例模式=bind 栈顶）：
  // 批H P1-5 栈化——会话页 bind 抢占后路由离开，抽屉（layout 常驻不重挂）拿不回
  // getDraft。改为 push/pop：卸载方 unbind() 弹栈自动归还上一任；空栈=无宿主接管
  const bindings: AssistantBindings = { ...options };
  const bindStack: AssistantBindings[] = [];
  function applyBindTop() {
    const top = bindStack[bindStack.length - 1];
    bindings.getDraft = top?.getDraft;
    bindings.clearDraft = top?.clearDraft;
    bindings.onToast = top?.onToast;
    bindings.onAuthFailure = top?.onAuthFailure;
  }
  const state = reactive<AssistantState>({
    turns: [],
    sending: false,
    opening: false,
    queue: [],
    queuePaused: false,
    queueEditing: null,
    banner: '',
    gateDone: (() => (persistKey ? safeGet(persistKey.replace(':thread:', ':gateOk:')) === '1' : false))(),
    gatePendQ: '',
    newbieUse: 0,
    threadId: savedThread && savedThread.length > 8 ? savedThread : uuid(),
    draftMode: true,
    draftCreated: false,
    autoApproved: [],
    // 自主权档位持久化（Q9 拍板）：按用户分键（与 persistKey 同源派生），刷新不回 always
    autoLevel: mapAutoLevel(persistKey ? safeGet(persistKey.replace(':thread:', ':autoLevel:')) : null),
    // T-2(1008)：思考过程总显示——同源派生键持久化，默认收起（思考是配菜答案是主菜）
    showThink: (() => (persistKey ? safeGet(persistKey.replace(':thread:', ':thinkShow:')) === '1' : false))(),
    // ZCode 对齐 Q2（批B）：会话 TODO 清单（todo CUSTOM 帧/打开会话恢复写）
    todoItems: [],
    curConvArchived: false,
    editing: null
  });
  if (persistKey) {
    try {
      localStorage.setItem(persistKey, state.threadId);
    } catch {
      /* 存储不可用忽略 */
    }
  }
  let handle: AguiTurnHandle | null = null;
  // 题5 续看：attach 流控制器（单槽——新 attach 顶旧 attach；runTurn 发起时主动断开）
  let attachCtl: AbortController | null = null;
  let wasStopped = false;
  /** Q7 D3：本次运行有效领到了完全访问回执；拿不到票时前端不得再自点确认卡（后端已降级 ask） */
  let fullAccessConfirmedForRun = false;
  /** 队列「立即」抢占中：停掉当前轮后要发的那条（由 consumeQueue 在收尾时消费，
   *  不能 stop 后立刻 runTurn——sending 还没落，硬发会把状态机搅乱） */
  let preemptText: string | null = null;
  let qDrained = 0;
  let pendingIdSeq = 1;
  let stopTicker: (() => void) | null = null;
  // 会话代数（批H P1-3）：newSession/rebuildFromHistory 时递增。在途回合收尾发现代数
  // 已变=会话已被切换/重开，旧回合的 history 落账/队列补发/sending 复位整体作废——
  // 否则退避重试数秒后才 settle 的旧收尾会把旧会话内容写进新 thread（消息串会话）
  let convGen = 0;

  const toast = (t: string, kind?: 'ok' | 'err' | 'info') => bindings.onToast?.(t, kind);
  const ticker =
    options.ticker ??
    ((fn: () => void, ms: number) => {
      if (typeof requestAnimationFrame === 'function') {
        let alive = true;
        const loop = () => {
          if (!alive) {
            return;
          }
          fn();
          setTimeout(loop, ms);
        };
        setTimeout(loop, ms);
        return () => {
          alive = false;
        };
      }
      const id = setInterval(fn, ms);
      return () => clearInterval(id);
    });

  /** 正文段 messageId→段 映射按回合持有：断流重试复用同一 handlers，onRetry 须清映射，
   *  否则重放同 messageId 的 START 会跳过建段、delta 写进已脱离 turn.textSegs 的旧段（OCR P1） */
  const segMaps = new WeakMap<AssistantTurn, Map<string, TextSeg>>();

  const client = createAguiClient({
    ...options,
    onRetry: (attempt: number, delayMs: number, reason?: 'network' | 'stall') => {
      // AU-10: 断流重试=同一轮全量重播，attempt1 已 append 的 delta 会整段再来一遍——
      // 重置本轮累积（文本/思考分段/工具步骤/打字机游标），否则回答双拼
      const t = cur();
      if (t) {
        t.bufText = '';
        t.shownLen = 0;
        t.answerHtml = '';
        t.thinkText = '';
        t.thinkDone = false;
        t.thinkActive = false;
        t.thinkDurMs = 0;
        t.thinkSegs = [];
        t.textSegs = [];
        segMaps.get(t)?.clear();
        t.steps = [];
        t.toolCalls = 0;
      }
      // goal 加固 G1：停滞（连接活着但无帧）与断网分开话术——停滞常意味着上游模型挂起
      toast(`${reason === 'stall' ? '连接停滞' : '网络断了'}，正在重连（第 ${attempt} 次）…`, 'info');
      options.onRetry?.(attempt, delayMs, reason);
    },
    onAuthFailure: (d) => {
      // R1（回修 dspro P2-1）：禁用态是管理员意志，网络/鉴权事件不得静默解除只读
      if (state.banner !== 'disabled') {
        state.banner = 'auth';
      }
      bindings.onAuthFailure?.(d);
    },
    onDisconnected: () => {
      if (state.banner !== 'disabled') {
        state.banner = 'offline';
      }
      options.onDisconnected?.(0);
    }
  });

  /** R1（回修 dspro P1-3）：禁用统一闸——队列续发/立即发送/继续说完/须知门/确认卡等
   *  路径不走组件层 onSend，在此收口（runTurn 入口 + resolveHitl 批准前置），
   *  后端 assertEnabled 429 兜底不变；toast 与红横幅同文案 */
  function assertUsable(): boolean {
    if (state.banner === 'disabled') {
      toast('管理员已暂停你的 AI 助手使用，如有疑问请联系管理员', 'err');
      return false;
    }
    return true;
  }

  /** 当前回合（打字机/统计面板消费） */
  const cur = (): AssistantTurn | null => (state.turns.length > 0 ? state.turns[state.turns.length - 1] : null);

  /** 正文渲染兜底：渲染器异常不能打断打字机（否则 typingRunning 卡 true，后续消息不再渲染） */
  const renderAnswer = (text: string): string => {
    try {
      return renderMd(text);
    } catch {
      return renderStream(text);
    }
  };

  /** 打字机推进：60ms 合帧追赶（每帧 ≥2 字、按剩余 35% 追赶，3000 帧不积压）；流收尾后全量 md 渲染 */
  const tick = () => {
    const t = cur();
    if (!t) {
      return;
    }
    if (t.shownLen < t.bufText.length) {
      // 常规 · 流式输出关：先攒着，等这一轮收尾时一次性全量出（减少滚动抖动）
      if (prefs.streamOutput) {
        const remain = t.bufText.length - t.shownLen;
        t.shownLen = Math.min(t.bufText.length, t.shownLen + Math.max(2, Math.ceil(remain * 0.35)));
      } else if (t.streamDone) {
        t.shownLen = t.bufText.length;
      }
    }
    if (t.streamDone && t.shownLen >= t.bufText.length && !t.answerHtml) {
      t.answerHtml = renderAnswer(t.bufText);
      stopTypingLoop();
    }
  };
  let typingRunning = false;
  const ensureTypingLoop = () => {
    if (!typingRunning) {
      typingRunning = true;
      stopTicker = ticker(tick, 60);
    }
  };
  const stopTypingLoop = () => {
    if (typingRunning) {
      typingRunning = false;
      stopTicker?.();
      stopTicker = null;
    }
  };

  /** AGUI 事件 → 回合模型 */
  /** H3：旧 pending 确认卡清扫——新一轮正常收尾（或契约失效报错）时，此前回合残留的
   * pending 卡已不可能再被 resume（服务端只认最新轮 must-cover 全等），置 done+cancelled
   * 防「待确认」僵尸卡永久挂着（刷新回放还会被 restorePendingHitl 误当悬挂轮复活）。 */
  function sweepStaleHitlCards(exceptTurn?: AssistantTurn) {
    for (const t of state.turns) {
      if (t !== exceptTurn && t.hitl && t.hitl.cardState === 'pending') {
        t.hitl.cardState = 'done';
        t.hitl.cancelled = true;
      }
      // G3 三审回修（dsflash P2-13）：反问卡是 run 内挂起（tools/call 在飞）——run
      // 终态/契约失效即死卡（作答必得「已失效」），与 HITL 不同没有 resume 续命，全清
      t.elicitations = [];
      // 题8 甲：run 已结束，还挂着的反问卡不可能再作答——转成回执行（别无声消失）
      for (const c of t.askUsers) {
        t.askReceipts.push({ id: c.id, questions: c.questions, outcome: 'cancelled', answers: [] });
      }
      t.askUsers = [];
    }
  }

  /** 反问卡作答/超时收卡（TurnBlock @done 上浮；id 全局唯一跨回合安全移除） */
  function removeElicitationCard(id: string) {
    for (const t of state.turns) {
      if (t.elicitations.length > 0) {
        t.elicitations = t.elicitations.filter((c) => c.id !== id);
      }
    }
  }

  /**
   * 题12 案1 + 题8 甲（2026-11-06）：结构化反问卡收卡——不再静默移除，落一行回执
   * （已询问 · N 个问题 / 未回答，已自动继续 / 未提供回答），展开可回看逐题问答。
   */
  function finishAskUserCard(
    id: string,
    outcome: AssistantAskReceipt['outcome'] = 'cancelled',
    answers: AssistantAskReceipt['answers'] = []
  ) {
    for (const t of state.turns) {
      const card = t.askUsers.find((c) => c.id === id);
      if (!card) {
        continue;
      }
      t.askReceipts.push({ id, questions: card.questions, outcome, answers });
      t.askUsers = t.askUsers.filter((c) => c.id !== id);
      return;
    }
  }

  /**
   * 三批④（2026-11-01）：完成卡撤回——调独立端点删业务对象（save_memory 删记忆行 /
   * create_task 删 DRAFT 任务）+ 账本 REVOKED 留痕；成功移除该条+toast，
   * 失败提示由 request 层统一弹后端人话（如「任务已发布或已推进，不能撤回」——
   * 双弹教训 k3 P2），条目保留可看清失败原因。id 全局唯一跨回合安全移除。
   */
  async function revokeAutoDone(id: string) {
    // 先记下这一项：条目移除之后就找不到了，而撤完还要让文件栏跟着变（第四档的写 / 改文件）
    let undone: import('./autoDoneCard').AutoDoneItem | undefined;
    for (const t of state.turns) {
      undone ??= t.autoDone?.find((a) => a.id === id);
    }
    try {
      const res = await revokeAssistantAction(id);
      for (const t of state.turns) {
        if (t.autoDone?.length) {
          t.autoDone = t.autoDone.filter((a) => a.id !== id);
        }
      }
      // 后端回的话说清撤了什么（「已撤回：a.md 恢复成第 2 版」）；没带回话就还是「已撤回」
      const said = (res as { data?: unknown } | undefined)?.data;
      toast(typeof said === 'string' && said ? said : '已撤回', 'ok');
      if (undone?.path && (undone.undo === 'restore' || undone.undo === 'remove')) {
        await filePanel.onFileUndone(undone.path);
      }
    } catch {
      /* 失败 toast 交给 request 层（后端人话已弹）；此处只保住条目不误删 */
    }
  }

  /**
   * Q2 甲（2026-11-07 拍板）：思考增量 16ms 合帧。
   * 直连 SSE 时每个 delta 都写响应式字段 → 思考区每帧重排（展开态一跳一跳）。
   * 这里按「段 id → 待落账文本」缓冲，16ms 一次写回；结构事件（开新段/结束/工具/正文/收尾）
   * 先冲刷，保证时间线与文本顺序不错位。单测同步调用时靠结构事件与收尾兜底，不用等定时器。
   */
  type ThinkBuffer = { pending: Map<string, string>; timer: ReturnType<typeof setTimeout> | null };
  const thinkBuffers = new Map<string, ThinkBuffer>();
  function bufferOf(turn: AssistantTurn): ThinkBuffer {
    let b = thinkBuffers.get(turn.id);
    if (!b) {
      b = { pending: new Map(), timer: null };
      thinkBuffers.set(turn.id, b);
    }
    return b;
  }
  function flushThink(turn: AssistantTurn) {
    const b = thinkBuffers.get(turn.id);
    if (!b) {
      return;
    }
    if (b.timer) {
      clearTimeout(b.timer);
      b.timer = null;
    }
    if (b.pending.size === 0) {
      return;
    }
    for (const [segId, text] of b.pending) {
      const seg = turn.thinkSegs.find((s) => s.id === segId);
      if (seg) {
        seg.text += text;
      }
      turn.thinkText += text;
    }
    b.pending.clear();
  }
  function queueThink(turn: AssistantTurn, segId: string, delta: string) {
    const b = bufferOf(turn);
    b.pending.set(segId, (b.pending.get(segId) ?? '') + delta);
    if (!b.timer) {
      b.timer = setTimeout(() => flushThink(turn), 16);
    }
  }

  function handlers(turn: AssistantTurn): AguiHandlers {
    // 正文段按 messageId 归属（多段/交错 START 不串段；空 id 退回当前最后一段）
    let segByMsg = segMaps.get(turn);
    if (!segByMsg) {
      segByMsg = new Map<string, TextSeg>();
      segMaps.set(turn, segByMsg);
    }
    return {
      // R3(2026-10-10 拍板A)：思考分段——START 到达即开新段（上一段已 done 才开，防重复 START 双段）；
      // 段的 seq 取模块级 evSeq（与 onToolStart 同一计数器，跨 resume 轮单调不回卷），
      // 渲染层据此把每段思考插在它发生的时刻（think①→工具①→think②），不再拼成一坨置顶
      onReasoningStart: () => {
        flushThink(turn); // 上一段的尾巴先落账，避免「新段已开、旧段还在缓冲」
        const last = turn.thinkSegs[turn.thinkSegs.length - 1];
        if (!last || last.done) {
          /* Q16 首段起点取回合起点：START 事件常比 phase=thinking 晚 2–6 秒到达（模型先想再吐字），
             段起点记成事件到达时间 → 同一轮里状态条说「13 秒」、思考块说「7 秒」，两个秒数打架。
             首段代表「这一轮的思考」，从回合起算；工具之后开的后续段仍按自己的到达时间算。 */
          const startAt = turn.thinkSegs.length === 0 ? turn.startedAt || Date.now() : Date.now();
          turn.thinkSegs.push({ id: 'th' + ++seq, text: '', done: false, startedAt: startAt, durMs: 0, seq: evSeq++ });
        }
        turn.thinkActive = true;
      },
      onReasoningDelta: (_id, delta) => {
        let last = turn.thinkSegs[turn.thinkSegs.length - 1];
        if (!last) {
          // 协议容错：delta 先于 START 到达（或重试重置后）——补建段，不丢内容
          const startAt = turn.thinkSegs.length === 0 ? turn.startedAt || Date.now() : Date.now();
          last = { id: 'th' + ++seq, text: '', done: false, startedAt: startAt, durMs: 0, seq: evSeq++ };
          turn.thinkSegs.push(last);
        }
        queueThink(turn, last.id, delta);
        turn.thinkActive = true;
      },
      onReasoningEnd: () => {
        flushThink(turn);
        const last = turn.thinkSegs[turn.thinkSegs.length - 1];
        if (last && !last.done) {
          last.done = true;
          last.durMs = last.startedAt > 0 ? Date.now() - last.startedAt : 0;
        }
        turn.thinkDone = true;
        turn.thinkActive = false;
        // R3：总耗时=各段之和（旧实现只记最后一段）
        turn.thinkDurMs = turn.thinkSegs.reduce((sum, s) => sum + (s.durMs || 0), 0) || turn.thinkDurMs;
      },
      onToolStart: (id, name) => {
        flushThink(turn);
        turn.phase = turn.phase === 'writing' ? 'writing' : 'acting';
        turn.steps.push({
          id,
          name,
          verb: toolVerb(name),
          argsText: '',
          brief: '',
          resultFull: '',
          status: 'run',
          startedAt: Date.now(),
          durMs: 0,
          seq: evSeq++
        });
        turn.toolCalls += 1;
      },
      onToolArgs: (id, delta) => {
        const s = turn.steps.find((x) => x.id === id);
        if (!s) {
          return;
        }
        // Q9-17：运行中也要能核对完整参数（参数详情不再只取前 8 个、不截 400 字）——
        // 所有工具统一放宽到 64K（流式入参正常远小于此；详情原文展示另有 UI 限制）。
        const cap = 64_000;
        if (s.argsText.length < cap) {
          s.argsText = (s.argsText + delta).slice(0, cap);
        }
      },
      onToolResult: (id, content) => {
        flushThink(turn);
        let s = turn.steps.find((x) => x.id === id);
        if (!s) {
          // HITL resume 轮：结果事件的 toolCallId 属于被打断的原回合步骤——回填原步骤，
          // 否则确认型 rows 工具（query_unsubmitted）的 resultFull 永远落空，DataCard 不渲染
          for (let i = state.turns.length - 1; i >= 0 && !s; i--) {
            s = state.turns[i].steps.find((x) => x.id === id);
          }
        }
        if (s) {
          const kRes = s.name === 'knowledge_search' ? parseKnowledgeSearchResult(content, s.name) : null;
          if (kRes) {
            s.status = kRes.status === 'OK' || kRes.status === 'EMPTY' ? 'ok' : 'err';
          } else {
            s.status = resultFailed(content) ? 'err' : 'ok';
          }
          s.brief = content.slice(0, 120);
          // Q9-02：展开结果要看完整输出（错误全文 / 执行输出 / 写入结果）——上限放宽到 200KB 防极端内存膨胀
          s.resultFull = content.length <= 200_000 ? content : content.slice(0, 200_000) + '…';
          // Q10 单步耗时：终态结算（startedAt 0=回放/跨轮回填行无真值，保持 0 不显示）
          s.durMs = s.startedAt > 0 ? Date.now() - s.startedAt : 0;
          // 外接知识库（二期之二 WP4-B）：解析 knowledge_search 结构化结果；只在 OK 时合并引用，
          // EMPTY / DEGRADED / BLOCKED 不伪造引用，只记录状态供消息流展示提示 / 阻断卡
          if (kRes) {
            if (kRes.status === 'OK') {
              turn.knowledgeSources = mergeKnowledgeReferences(turn.knowledgeSources, kRes.references);
              turn.knowledgeStatus = turn.knowledgeSources.length > 0 ? 'OK' : 'EMPTY';
            } else if (kRes.status === 'EMPTY') {
              if ((turn.knowledgeSources?.length ?? 0) === 0) {
                turn.knowledgeStatus = 'EMPTY';
              }
            } else if (kRes.status === 'BLOCKED') {
              turn.knowledgeStatus = 'BLOCKED';
              turn.knowledgeSources = [];
            } else {
              turn.knowledgeStatus = 'DEGRADED';
            }
          }
          // 业务批(1015) Q6：web_search 结果提取来源卡数据（title/url/siteName）——协议白名单
          // （http/https）+8 条上限+解析失败静默；正文外链维持纯文本，受控来源卡是唯一外链出口
          if (s.name === 'web_search') {
            try {
              // 2026-11-09 实测修正：后端这里的 content 是**双层编码** JSON（parse 一次得到
              // 字符串，真机看到 `"{\"asOf\":...}"`）——原来只 JSON.parse 一次，rows 永远取不到，
              // 来源区在真环境下从未出现过。统一走 parseToolJson（双层兼容 + 雪花 ID 保真）。
              const j = parseToolJson(content) as { rows?: Array<{ name?: string; url?: string; siteName?: string }> } | null;
              const picked = (j?.rows ?? [])
                .filter((r) => typeof r?.url === 'string' && /^https?:\/\//i.test(r.url))
                .map((r) => ({
                  title: String(r.name ?? r.url ?? ''),
                  url: r.url as string,
                  siteName: typeof r.siteName === 'string' ? r.siteName : undefined
                }));
              // 自查回修(dspro P2)：一轮多次 web_search（先宽搜再补搜是常见行为）按 URL 合并去重，
              // 覆盖式赋值会把前一组来源整丢；解析失败保持已有来源不清空
              const merged = [...(turn.citations ?? [])];
              for (const c of picked) {
                if (!merged.some((o) => o.url === c.url)) {
                  merged.push(c);
                }
              }
              turn.citations = merged.slice(0, 8);
            } catch {
              /* 非法 JSON：保持已有来源 */
            }
          }
        }
      },
      onTextStart: (id) => {
        flushThink(turn);
        // Q1-1：每段正文单独记一段（seq 与思考/工具共用计数器），渲染层按 seq 插在发生位置
        // 同 messageId 重复 START（重连重放）不另开空段
        if (id && !segByMsg.has(id)) {
          const seg: TextSeg = { id: 'tx' + ++seq, text: '', seq: evSeq++, done: false };
          turn.textSegs.push(seg);
          segByMsg.set(id, seg);
        }
        if (turn.phase !== 'writing') {
          turn.phase = 'writing';
        }
        ensureTypingLoop();
      },
      onTextDelta: (id, delta) => {
        turn.bufText += delta;
        // 协议容错：delta 先于 START 到达（或重试重置后）——补建一段，不丢内容
        let seg = id ? segByMsg.get(id) : undefined;
        if (!seg) {
          const lastSeg = turn.textSegs[turn.textSegs.length - 1];
          if (lastSeg && !lastSeg.done) {
            seg = lastSeg;
          } else {
            seg = { id: 'tx' + ++seq, text: '', seq: evSeq++, done: false };
            turn.textSegs.push(seg);
          }
          if (id) {
            segByMsg.set(id, seg);
          }
        }
        seg.text += delta;
      },
      onTextEnd: (id) => {
        // PD-1(2026-10-07 试点走查): 不在此置 streamDone——多段消息(卡前句+卡后总结)每段
        // 都触发 TEXT_MESSAGE_END, 第一段就定稿(answerHtml 一旦生成不再刷新)会把卡后段
        // 锁在 bufText 里永不渲染; 定稿唯一驱动=onFinished(interrupt/normal 两分支都已置位)
        const seg = (id ? segByMsg.get(id) : undefined) ?? turn.textSegs[turn.textSegs.length - 1];
        if (seg && !seg.done) {
          if (!seg.text) {
            // 空正文消息（START+END 没有字）不留在时间线
            const at = turn.textSegs.indexOf(seg);
            if (at >= 0) {
              turn.textSegs.splice(at, 1);
            }
          } else {
            seg.done = true;
          }
        }
        if (id) {
          segByMsg.delete(id);
        }
      },
      onCustom: (name, value) => {
        if (name === 'cost_meta' && value && typeof value === 'object') {
          const v = value as {
            yuan?: unknown;
            tokens?: unknown;
            credits?: number;
            walletYuan?: unknown;
            source?: string;
            estimated?: boolean;
            inputTokens?: unknown;
            outputTokens?: unknown;
          };
          turn.costYuan = normalizeUsageAmount(v.yuan);
          turn.tokens = normalizeUsageCount(v.tokens);
          turn.costEstimated = v.estimated === true;
          turn.costInputTokens = normalizeUsageCount(v.inputTokens);
          turn.costOutputTokens = normalizeUsageCount(v.outputTokens);
          turn.costCredits = typeof v.credits === 'number' ? v.credits : 0;
          turn.costWalletYuan = normalizeUsageAmount(v.walletYuan);
          turn.costSource =
            v.source === 'WALLET' || v.source === 'PREPAID' || v.source === 'PREPAID+WALLET' || v.source === 'NONE'
              ? v.source
              : '';
        } else if (name === 'knowledge_pre_search') {
          // 2026-12-31 Q1 系统先查知识库（CUSTOM 事件）：审慎专家回答前由后端先检索并下发
          // 状态与引用；容错解析，非法/缺失事件忽略（旧后端不发该事件时保持既有模型自查流程）
          const pre = parseKnowledgePreSearchEvent(value);
          if (pre) {
            turn.knowledgePreSearch = true;
            if (pre.status === 'OK') {
              // 只在 OK 时合并引用（编号去重 / 最多 10 条，规则与模型自查 knowledge_search 一致）
              turn.knowledgeSources = mergeKnowledgeReferences(turn.knowledgeSources, pre.references);
              turn.knowledgeStatus = turn.knowledgeSources.length > 0 ? 'OK' : 'EMPTY';
            } else if (pre.status === 'BLOCKED') {
              turn.knowledgeStatus = 'BLOCKED';
              turn.knowledgeSources = [];
            } else if (pre.status === 'DEGRADED') {
              turn.knowledgeStatus = 'DEGRADED';
            } else if ((turn.knowledgeSources?.length ?? 0) === 0) {
              turn.knowledgeStatus = 'EMPTY';
            }
          }
        } else if (name === 'memory_turn' && value && typeof value === 'object') {
          // ckys3 解锁板题8/题9：本轮记忆可见（注入条数/字数 + 同主题覆盖的 旧→新）
          const v = value as {
            injectedCount?: number;
            injectedChars?: number;
            updated?: Array<{ from?: string; to?: string }>;
          };
          if (typeof v.injectedCount === 'number' && v.injectedCount > 0) {
            turn.memInjected = { count: v.injectedCount, chars: v.injectedChars ?? 0 };
          }
          if (Array.isArray(v.updated)) {
            turn.memUpdated = v.updated
              .filter((u) => u && typeof u.from === 'string' && typeof u.to === 'string')
              .slice(0, 3)
              .map((u) => ({ from: String(u.from), to: String(u.to) }));
          }
        } else if (name === 'plan' && value && typeof value === 'object') {
          // 计划卡（P1-3 拍板补做）：CUSTOM plan 事件带步骤数组；后端无触发源期间组件就绪不出现
          const v = value as { planId?: unknown; title?: string; steps?: Array<{ label?: unknown; state?: unknown }> };
          const steps = (Array.isArray(v.steps) ? v.steps : [])
            .filter((s) => s && typeof s.label === 'string' && s.label)
            .slice(0, 8)
            .map((s) => ({
              label: String(s.label),
              state: (['pending', 'run', 'done', 'edit'].includes(String(s.state)) ? String(s.state) : 'pending') as
                | 'pending'
                | 'run'
                | 'done'
                | 'edit'
            }));
          if (steps.length > 0) {
            const planId = typeof v.planId === 'string' && v.planId ? v.planId : undefined;
            // 无编号的卡不能进入停靠区：后端缺 planId 时 confirm/cancel 会变成
            // “消费本线程任意一张待确认计划”（旧守卫删掉后不能靠文本兜底）。
            if (!planId) {
              toast('计划卡缺少编号，请重新让助手出一次计划', 'info');
              return;
            }
            // Q5-A：新计划到达后，同会话更早的待确认卡统一标失效——
            // 历史仍可回看，但只有最新一张进输入框停靠区可操作。
            for (const t of state.turns) {
              if (t !== turn && t.plan && (!t.plan.status || t.plan.status === 'pending')) {
                t.plan.status = 'expired';
              }
            }
            turn.plan = { planId, title: typeof v.title === 'string' ? v.title : undefined, steps, status: 'pending' };
            // 多实例批 4：另一标签页/另一实例确认或取消后，本页旧卡要跟着置灰
            if (planId) {
              watchPlanStatus(planId, state.threadId);
            }
          }
        } else if (name === TEAM_PLAN_EVENT && value && typeof value === 'object') {
          // 专家团（第三期，2026-12-24 W4）：CUSTOM team_plan → turn.teamPlan（派工计划卡数据源）
          const v = value as Partial<TeamPlanEventValue> & {
            members?: Array<Partial<ExpertTeamRunPlanStepVo>>;
          };
          const teamRunId = typeof v.teamRunId === 'string' ? v.teamRunId.trim() : '';
          const teamId = v.teamId !== undefined && v.teamId !== null ? String(v.teamId).trim() : '';
          const teamName = typeof v.teamName === 'string' ? v.teamName.trim() : '';
          const members: ExpertTeamRunPlanStepVo[] = (Array.isArray(v.members) ? v.members : [])
            .filter((m) => !!m && typeof m === 'object' && String(m.name ?? '').trim() && String(m.task ?? '').trim())
            .slice(0, 8)
            .map((m) => ({
              expertId: m.expertId !== undefined && m.expertId !== null ? String(m.expertId) : '',
              name: String(m.name),
              color: m.color ?? null,
              icon: m.icon ?? null,
              task: String(m.task),
              version: parseTeamPlanVersion(m.version)
            }));
          if (teamRunId && teamId && members.length > 0) {
            // 新计划到达：同会话更早的待确认计划置失效（只有最新一张可操作）
            for (const t of state.turns) {
              if (t !== turn && t.teamPlan && t.teamPlan.status === 'pending') {
                t.teamPlan.status = 'expired';
              }
            }
            turn.teamPlan = {
              teamRunId,
              teamId,
              teamName: teamName || '专家团',
              ...(typeof v.leadName === 'string' && v.leadName.trim() ? { leadName: v.leadName.trim() } : {}),
              members,
              question: typeof v.question === 'string' ? v.question : null,
              status: 'pending'
            };
          }
        } else if (name === 'model_degrade' && value && typeof value === 'object') {
          // 2026-10-31 题5 案1：自选模型失效回退默认链时后端不再静默——提示「为什么模型变了」
          const v = value as { message?: unknown };
          if (typeof v.message === 'string' && v.message) toast(v.message, 'info');
        } else if (name === 'tool_denied' && value && typeof value === 'object') {
          // 题8 案1（三席回修）：计划态硬拒的可视化——中间件自产的工具结果事件框架不发布，
          // 后端改走本帧；把对应步骤标「已拒绝」，找不到步骤就补一条，避免工具卡永远转圈
          const v = value as { toolCallId?: unknown; toolName?: unknown; message?: unknown };
          const did = typeof v.toolCallId === 'string' ? v.toolCallId : '';
          const dname = typeof v.toolName === 'string' ? v.toolName : '';
          const dmsg = typeof v.message === 'string' && v.message ? v.message : '计划阶段不执行写操作';
          let ds = did ? turn.steps.find((x) => x.id === did) : undefined;
          if (!ds && did) {
            for (let i = state.turns.length - 1; i >= 0 && !ds; i--) {
              ds = state.turns[i].steps.find((x) => x.id === did);
            }
          }
          if (ds) {
            ds.status = 'denied';
            ds.brief = dmsg;
            ds.resultFull = dmsg;
            ds.durMs = ds.startedAt > 0 ? Date.now() - ds.startedAt : 0;
          } else {
            turn.steps.push({
              id: did || `denied-${evSeq}`,
              name: dname,
              verb: toolVerb(dname),
              argsText: '',
              brief: dmsg,
              resultFull: dmsg,
              status: 'denied',
              startedAt: Date.now(),
              durMs: 0,
              seq: evSeq++
            });
          }
          toast('计划还没确认，这一步写操作已拒绝', 'info');
        } else if (name === 'tool_progress' && value && typeof value === 'object') {
          // ckys3 题1 案1：慢工具执行中的真实进度小字（后端节拍器只报真实经过时间，不编步骤）。
          // 按 toolCallId 对行回填，只在 run 期间生效——终态帧（ok/err）到达后迟到进度不再覆盖。
          const v = value as { toolCallId?: unknown; toolName?: unknown; text?: unknown };
          const text = typeof v.text === 'string' && v.text ? v.text : '';
          if (text) {
            const pid = typeof v.toolCallId === 'string' ? v.toolCallId : '';
            let ps = pid ? turn.steps.find((x) => x.id === pid) : undefined;
            if (!ps && pid) {
              for (let i = state.turns.length - 1; i >= 0 && !ps; i--) {
                ps = state.turns[i].steps.find((x) => x.id === pid);
              }
            }
            if (ps && ps.status === 'run') {
              ps.progress = text;
            }
          }
        } else if (name === 'elicitation' && value && typeof value === 'object') {
          // G3-A1：MCP 外部工具执行中反问（server 侧在飞挂起，run 保持 RUNNING）——
          // 卡随本回合渲染，作答走独立端点（不走 resolveHitl/resume）；多 server 可同时反问
          const v = value as { id?: unknown; serverName?: unknown; message?: unknown; requestedSchema?: unknown; remainingMs?: unknown };
          if (typeof v.id === 'string' && v.id) {
            turn.elicitations.push({
              id: v.id,
              serverName: typeof v.serverName === 'string' ? v.serverName : '',
              message: typeof v.message === 'string' ? v.message : '',
              requestedSchema: (v.requestedSchema && typeof v.requestedSchema === 'object' ? v.requestedSchema : {}) as Record<string, unknown>,
              remainingMs: typeof v.remainingMs === 'number' ? v.remainingMs : 300_000
            });
          }
        } else if (name === 'ask_user' && value && typeof value === 'object') {
          // 题12 案1 + Q4 甲：内置结构化反问（ask_user 工具在飞挂起，run 保持 RUNNING）——
          // 卡片随本回合渲染，作答走独立端点；同一 id 的重复帧（即时推帧 + 事件批兜底）
          // 只更新时长/停表状态，不再重复插卡。
          const v = value as {
            id?: unknown; questions?: unknown; remainingMs?: unknown; deadlineAt?: unknown;
            snoozed?: unknown; autoContinue?: unknown; countdownWindowSeconds?: unknown;
          };
          if (typeof v.id === 'string' && v.id) {
            const existing = turn.askUsers.find((c) => c.id === v.id);
            if (existing) {
              if (typeof v.remainingMs === 'number') existing.remainingMs = v.remainingMs;
              if (typeof v.deadlineAt === 'number') existing.deadlineAt = v.deadlineAt;
              if (typeof v.snoozed === 'boolean') existing.snoozed = v.snoozed;
              if (typeof v.autoContinue === 'boolean') existing.autoContinue = v.autoContinue;
              if (typeof v.countdownWindowSeconds === 'number') existing.countdownWindowSeconds = v.countdownWindowSeconds;
            } else {
              const qs = (Array.isArray(v.questions) ? v.questions : [])
                .filter((q) => q && typeof q === 'object')
                .slice(0, 4)
                .map((q) => {
                  const one = q as { question?: unknown; header?: unknown; options?: unknown; multiSelect?: unknown };
                  return {
                    question: typeof one.question === 'string' ? one.question : '',
                    header: typeof one.header === 'string' && one.header ? one.header : '请选择',
                    options: (Array.isArray(one.options) ? one.options : [])
                      .filter((o) => o && typeof o === 'object')
                      .slice(0, 4)
                      .map((o) => {
                        const op = o as { label?: unknown; description?: unknown };
                        return {
                          label: typeof op.label === 'string' ? op.label : '',
                          ...(typeof op.description === 'string' && op.description ? { description: op.description } : {})
                        };
                      })
                      .filter((o) => o.label),
                    multiSelect: one.multiSelect === true
                  };
                })
                .filter((q) => q.question && q.options.length >= 2);
              if (qs.length > 0) {
                turn.askUsers.push({
                  id: v.id,
                  questions: qs,
                  remainingMs: typeof v.remainingMs === 'number' ? v.remainingMs : 300_000,
                  ...(typeof v.deadlineAt === 'number' ? { deadlineAt: v.deadlineAt } : {}),
                  ...(typeof v.snoozed === 'boolean' ? { snoozed: v.snoozed } : {}),
                  ...(typeof v.autoContinue === 'boolean' ? { autoContinue: v.autoContinue } : {}),
                  ...(typeof v.countdownWindowSeconds === 'number' ? { countdownWindowSeconds: v.countdownWindowSeconds } : {})
                });
              }
            }
          }
        } else if (name === 'todo' && value && typeof value === 'object') {
          // ZCode 对齐 Q2（批B）：todo_write 整表替换清单——enricher 转发帧，
          // 会话级状态（跨回合存活，新清单整体替换）
          const v = value as { items?: Array<{ content?: unknown; status?: unknown; priority?: unknown }> };
          const items = (Array.isArray(v.items) ? v.items : [])
            .filter((it) => it && typeof it.content === 'string' && it.content)
            .slice(0, 20)
            .map((it) => ({
              content: String(it.content),
              status: (['pending', 'in_progress', 'completed'].includes(String(it.status)) ? String(it.status) : 'pending') as
                | 'pending'
                | 'in_progress'
                | 'completed',
              priority: (['high', 'medium', 'low'].includes(String(it.priority)) ? String(it.priority) : 'medium') as 'high' | 'medium' | 'low'
            }));
          // k3 P1-1 回修：todo 帧写的是会话级全局槽（非 turn 对象级）——切换会话的
          // 同批残余帧不得写入（resetForNewSession 后 sending 已复位）
          if (items.length > 0 && state.sending) {
            state.todoItems = items;
          }
        } else if (name === 'auto_done' && value && typeof value === 'object') {
          // 三批④（2026-11-01）：全自动完成通知——后端 RUN_FINISHED 非 interrupt 收尾时按 run
          // 查账本下发；坏载荷忽略、按 id 去重（续看重放路径重复帧不双记）
          // 写文件总板 v1.2 Q7-1：第四档的写 / 改文件每项带「怎么撤」——只认 restore / remove / none
          // 三个值，别的一律不带（按存记忆那种老形状显示）
          // 不在这里截断：每一项都带撤回按钮，截断 = 卡头少报数 + 第 11 项起撤回入口静默消失（glm54 P2-4）
          const v = value as {
            items?: Array<{ id?: unknown; toolName?: unknown; summary?: unknown; undo?: unknown; reasonCode?: unknown; reason?: unknown; path?: unknown }>;
          };
          const text = (x: unknown): string | undefined => (typeof x === 'string' && x ? x : undefined);
          const items = (Array.isArray(v.items) ? v.items : [])
            .filter((it) => it && typeof it.id === 'string' && it.id && typeof it.toolName === 'string' && it.toolName)
            .map((it) => {
              const item: import('./autoDoneCard').AutoDoneItem = {
                id: String(it.id),
                toolName: String(it.toolName),
                summary: text(it.summary)
              };
              if (it.undo === 'restore' || it.undo === 'remove' || it.undo === 'none') {
                item.undo = it.undo;
                item.reasonCode = text(it.reasonCode);
                item.reason = text(it.reason);
                item.path = text(it.path);
              }
              return item;
            });
          if (items.length > 0) {
            const seen = new Set((turn.autoDone ?? []).map((a) => a.id));
            const merged = [...(turn.autoDone ?? [])];
            for (const it of items) {
              if (!seen.has(it.id)) {
                merged.push(it);
              }
            }
            turn.autoDone = merged;
          }
        } else if (name === 'dcs-resume-truncated') {
          // 题5 续看溢出提示帧（后端 attach 首帧）：单轮事件超保留窗 4096——重放从中间
          // 开始，头部内容稍后从历史消息看全文（终态后轮询重开拉全量）
          toast('本回合内容较长，续看从中间开始，开头稍后可在历史消息看全文', 'info');
        }
      },
      onStall: async () => {
        // 稳流① Q1（拍板 A②）：600s 无帧（含 20s 心跳都没到=链路真断）不再自动重发
        // ——重发撞 409 防双计费；裁决交用户。继续等=再挂一个看门狗窗；停止=按手动停止收口
        try {
          await ElMessageBox.confirm('等了很久还没有新内容，连接可能出了问题。继续等待，还是停止这一轮？', '还在等待回复', {
            confirmButtonText: '继续等待',
            cancelButtonText: '停止',
            type: 'warning'
          });
          toast('继续等待中——若仍无进展可随时点「停止」结束本轮', 'info');
          return 'keep-waiting';
        } catch {
          // 三审回修（dsflash P2-5）：看门狗停止与手动停止同口径——走 stop() 才会发服务端
          // 真取消（只 return 'stop' 是本地断流，后端还要吃满 60s 收割窗）
          stop();
          return 'stop';
        }
      },
      onFinished: (outcome) => {
        flushThink(turn);
        thinkBuffers.delete(turn.id);
        // PD-5(2026-10-07 试点走查): SDK 错误=RAW 帧转 onRunError 后仍会紧跟 RUN_FINISHED
        // 收尾(如准入闸限流 429), error 态在此直接收尾——不得被 FINISHED 盖回 done「已回答」
        if (turn.phase === 'error') {
          ensureTypingLoop();
          return;
        }
          turn.streamDone = true;
          if (outcome && (outcome as { type?: string }).type === 'interrupt') {
            // HITL 暂停：确认卡数据提取。真实形态（agentscope 2.0.3 Jackson）=
            // {type:'interrupt', interrupts:[{id:'threadId:toolCallId', reason, message, toolCallId…}]}
            // resume 契约键=id（E2E 实证：取顶层 toolCallId 得空串 → must-cover 拒）；顶层形态仅旧 mock 兼容
            turn.phase = 'waiting';
            // ckys3 题1 三审席2 P2：挂起等待时清进度小字——「执行中·已用时」在等确认期间
            // 不该继续挂（resume 后新节拍重写，旧数字还会倒退）；步骤 status 仍 run（续跑语义）
            clearRunProgress(turn);
          const o = outcome as Record<string, unknown>;
          const interrupts = Array.isArray(o.interrupts) ? (o.interrupts as Array<Record<string, unknown>>) : [];
          const first = interrupts.length > 0 ? interrupts[0] : o;
          // 三审 P1-2：全量收集本轮悬挂 id（服务端 resume 集合全等；卡只展示第一张，
          // 未展示的确认在 resume 轮被拒后模型会重新询问出新卡）
          const allIds = interrupts.map((it) => String(it?.id ?? '')).filter((id) => id !== '');
          // CF-1：框架 PermissionConfirmEventConverter 把 toolName/toolInput 放进 interrupt
          // metadata（javap 实证）。入参取值优先 dcsToolInput（后端 enricher 注入的全字符串
          // 镜像——19 位雪花 ID 以 JSON 数字形态到达时前端必被取整，E2E 实证 …326→…300）；
          // 无镜像且 toolInput 含不安全数字时富卡降级（editedArgs 回声必须逐字精确）
          const meta = (first.metadata ?? {}) as Record<string, unknown>;
          const normalizeInput = (raw: unknown): Record<string, unknown> | undefined => {
            if (typeof raw === 'string') {
              try {
                const parsed = JSON.parse(raw);
                if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                  return parsed as Record<string, unknown>;
                }
              } catch {
                /* 非法 JSON 视为无入参 */
              }
              return undefined;
            }
            return raw && typeof raw === 'object' && !Array.isArray(raw) ? (raw as Record<string, unknown>) : undefined;
          };
          let toolInput = normalizeInput(meta.dcsToolInput) ?? normalizeInput(meta.toolInput);
          if (toolInput && !meta.dcsToolInput) {
            const unsafeId = ['mission_id', 'topic_id'].some((k) => typeof toolInput?.[k] === 'number' && !Number.isSafeInteger(toolInput[k]));
            if (unsafeId) {
              toolInput = undefined;
            }
          }
          turn.hitl = {
            interruptId: String(first.id ?? o.toolCallId ?? ''),
            pendingIds: allIds.length > 0 ? allIds : [String(first.id ?? o.toolCallId ?? '')],
            toolName: typeof meta.toolName === 'string' ? meta.toolName : undefined,
            toolInput,
            reason: (first.reason ?? o.toolCallName) as string | undefined,
            message: (first.message ?? o.message) as string | undefined,
            effectiveAutoLevel: typeof meta.effectiveAutoLevel === 'string' ? meta.effectiveAutoLevel : undefined,
            cardState: 'pending'
          };
        } else {
          turn.phase = 'done';
          sweepStaleHitlCards(turn);
        }
        ensureTypingLoop();
      },
      onRunError: (msg, code, meta) => {
        const codeStr0 = String(code ?? '');
        // 外接知识库（二期之二 WP4-B）：run 错误事件里的知识库阻断 / 降级（普通错误不误伤）
        const kbStatus = knowledgeStatusFromRunError(msg, code);
        if (kbStatus) {
          turn.knowledgeStatus = kbStatus;
          if (kbStatus === 'BLOCKED') {
            turn.knowledgeSources = [];
          }
        }
        const isQuotaDaily = isQuotaDailyError(code, msg);
        const isRate = !isQuotaDaily && isRateLimitError(msg, code, meta?.status);
        // 二站 T4：契约错误=thread 悬挂 interrupt 未被 resume 覆盖（后端入口自动解锁的
        // 残余窗口，预期极少）——按结构化 code 精确识别（T0 实测帧字段），禁止文本匹配；
        // 人话指路「再发一遍」（拍板 Q3=A），重发时后端自动解锁接管
        if (isQuotaDaily) {
          // Q4：当天免费额度用完不是限流，不设倒计时、不进 60 秒提示、不自动重试；
          // 只写专属原因码与原文，由消息流的专属提示卡接管
          turn.issueCode = 'quota_daily';
          turn.errorMsg = ASSISTANT_ISSUE_COPY.quota_daily.text;
          turn.errorDetail = msg || '';
          turn.rateLimited = false;
          turn.retryAfterAt = undefined;
        } else if (isRate) {
          // Q7-B：限流独立收口——解析 Retry-After（无头时读文案里的「约 N 秒」，再不行按 60 秒），
          // 不倒计时自动重发，倒计时结束由用户主动点重试；避免撞 429 继续烧配额
          const hint = meta?.retryAfter ?? retryAfterFromMessage(msg) ?? 60;
          const waitSec = Math.max(1, Math.min(3600, Math.round(hint)));
          turn.retryAfterAt = Date.now() + waitSec * 1000;
          turn.rateLimited = true;
          turn.errorMsg = ASSISTANT_ISSUE_COPY.rate.text;
          turn.errorDetail = msg || '';
          toast(ASSISTANT_ISSUE_COPY.rate.text, 'err');
        } else if (codeStr0 === 'AGUI_INTERRUPT_CONTRACT_ERROR') {
          toast('上一次的确认已失效，再发一遍就好', 'err');
          turn.errorMsg = '上一次的确认已失效，再发一遍就好';
          // H3：契约失效=服务端已不认旧卡，本轮之外挂着的 pending 卡一并收掉（含 resume 轮
          // 失败时原回合的卡——否则卡回 pending 再点还是 409 死循环）
          sweepStaleHitlCards(turn);
        } else if (msg && msg.startsWith('Agent is paused for human-in-the-loop')) {
          // 业务批7 Q16-③：重启后旧确认挂起毒化 thread（CallExecution 深处抛出、无结构化
          // code 可依）——T4 的 code 精确匹配够不到这里，窄前缀兜底不误伤其它报错。
          // 后端 Q16-① 启动自愈上线后此帧属残余极态；文案指路「再发一遍」与 T4 同口径
          toast('上一步的确认卡住了，再发一遍就好', 'err');
          turn.errorMsg = '上一步的确认卡住了，再发一遍就好';
          sweepStaleHitlCards(turn);
        } else {
          // 业务批(1015) Q9：AgentScope/Reactor 库层超时与内部错误原文（英文长串）不再直出吓
          // 用户；业务反馈批1015c Q9 收敛为全站公共映射 humanizeAiError（聊天错误卡与 AI
          // 用量管理页错误列共用）——超时优先、INTERNAL_ERROR 兜底码不误报网络问题
          const h = humanizeAiError(msg, code);
          turn.errorMsg = h.chat;
          turn.errorDetail = h.detail;
        }
        turn.errorCode = isRate ? '429' : isQuotaDaily ? 'quota_daily' : code || '';
        turn.phase = 'error';        // G6（2026-12-01 查漏板）：计划确认随这条消息上行。服务端没收到时卡片不能停在「已确认」。
        // 2026-12-02 多审回修：
        // ① 旧回合的晚归错误不得把决策挂回已切走的新会话（代数不符直接不碰共享决策位）；
        // ② 数字 code 只证明「本次没进 resolver」，不证明「计划状态没变」（取消端点/另一标签页
        //    可独立改状态）——数字与空 code 都走一次 /plan/state 对账；非数字=RUN_ERROR 已受理不动。
        const codeStr = String(turn.errorCode || '');
        const serverAccepted = codeStr !== '' && !/^\d+$/.test(codeStr);
        const sameGen = turn.convGenAtSend === undefined || turn.convGenAtSend === convGen;
        if (sameGen && turn.planDecisionSent?.planId && (codeStr === '' || /^\d+$/.test(codeStr))) {
          reconcilePlanDecision(turn);
        }
        clearRunProgress(turn); // 挂起在途工具的进度小字不再说「执行中」（三审席2 P2）
        // AU-23: 错误轮同样收尾——否则打字机光标永久闪烁、部分文本永不渲染 md、ticker 不停
        turn.streamDone = true;
        ensureTypingLoop();
        // 常规 · 失败自动重试（最多 1 次）：契约/暂停/鉴权/限流类不重试，避免把不可恢复错误再打一遍
        const retryable =
          !isRate &&
          !isQuotaDaily &&
          code !== 'AGUI_INTERRUPT_CONTRACT_ERROR' &&
          !(msg && msg.startsWith('Agent is paused for human-in-the-loop')) &&
          !['401', '403', '409', '429'].includes(String(code || ''));
        if (prefs.autoRetry && retryable && (turn.retryDepth ?? 0) < 1 && turn.retryPayload && !turn.autoRetried) {
          const payload = turn.retryPayload;
          turn.autoRetried = true;
          turn.errorMsg = `${turn.errorMsg || '连接断开'}（已自动重试一次）`;
          // 三审 P1：非数字 code = 服务端真发过 RUN_ERROR 帧（这一轮已登记、user 消息已落库），
          // 重试带 resumeRound 让后端跳过二次落库；数字 code = HTTP 前置拒绝（429 等，多发生在落库前），
          // 仍按普通轮落一次消息。
          const retryFwd = serverAccepted ? { ...payload.fwd, resumeRound: true } : payload.fwd;
          let waits = 0;
          const go = () => {
            if (state.sending) {
              if (++waits < 20) {
                setTimeout(go, 300);
              }
              return;
            }
            // 复用原回合重试（同一气泡）——新建回合会让界面/history 各多一条同问题的 user 消息
            void runTurn(payload.q, payload.stamp, retryFwd, 1, turn);
          };
          setTimeout(go, 800);
        }
      }
    };
  }

  /** 题5 续看（B批甲案）：刷新/断线后把正在生成的一轮重挂真流——命中服务端进程缓冲则
   *  打字机续播（重放已生成帧+续播到终态），未命中/失败静默回退 3s 轮询兜底（终态后由
   *  watcher 重开会话拉持久化真历史）。只负责「看得到」：不置 sending、不写 history
   *  镜像、不发取消；用户发起新回合时 attachCtl 断开让位。由持有 remoteWatch 锁的
   *  watcher 在占位翻 thinking 后调用一次（抽屉/会话页互斥，不会双流）。
   *  已知取舍：sending=false 期间到达的 todo CUSTOM 帧会被 handlers 的防串写守卫丢弃
   *  （刷新恢复场景任务清单待重开会话补齐，不影响消息本体）。 */
  function attachRunning(turn: AssistantTurn): boolean {
    if (!state.threadId || !client.attach) {
      return false;
    }
    attachCtl?.abort();
    const ctl = new AbortController();
    attachCtl = ctl;
    // 续看流停滞（600s 无帧）不弹用户裁决框——断开交还轮询兜底，刷新后的恢复保持静默
    client
      .attach(state.threadId, { ...handlers(turn), onStall: () => 'stop' })
      .done.then((r) => {
        if (attachCtl === ctl) {
          attachCtl = null;
        }
        // 防御：流收口但终态帧缺失（半截回放）——按完成收尾，轮询随即将重开拉全量
        if (r === 'finished' && !['done', 'waiting', 'error', 'stopped'].includes(turn.phase)) {
          turn.phase = 'done';
          turn.streamDone = true;
          ensureTypingLoop();
        }
      })
      .catch(() => {
        if (attachCtl === ctl) {
          attachCtl = null;
        }
      });
    return true;
  }

  /** 题5 续看：在途回合占位翻转——尾回合换成新空回合（保留问题与压缩标记）并挂真流。
   *  返回新占位（不满足条件返回 null：空会话/尾回合非 done）。在途回合占位有两种
   *  形态：纯问题无文字，或已分段落库的部分正文（N-05 侧车分段，重载时尾回合常带
   *  半篇回答）。后者直接 attach 会把重放帧追加成重复文本，必须清零由重放从零重建。
   *  判错的兜底：未命中缓冲回 JSON → 轮询 3s 内重开重建，自愈。 */
  function resumeStreamingPlaceholder(): AssistantTurn | null {
    const tail = state.turns[state.turns.length - 1] ?? null;
    if (!tail || tail.phase !== 'done') {
      return null;
    }
    const fresh = reactive(emptyTurn(tail.question));
    fresh.compactedBefore = tail.compactedBefore ?? null;
    fresh.compactionBlockedBefore = tail.compactionBlockedBefore ?? null;
    state.turns[state.turns.length - 1] = fresh;
    attachRunning(fresh);
    return fresh;
  }

  /** 思考链路批(1008 用户报障)：thinkTier 单一真源注入——档位存于 Composer 的
   *  assistant:thinkLevel:{userId}（与 persistKey 同源派生）。此前只有 Composer
   *  正常发送链带 thinkTier，快捷提问/欢迎卡/队列补发/须知门放行/resume 等内部路径
   *  全丢（10-08 日志实证 38 个请求 forwardedProps 全空）→ 统一在 runTurn 出口注入，
   *  调用方显式传入的 fwd 优先 */
  function currentThinkTier(): string {
    if (!persistKey) {
      return 'balanced';
    }
    try {
      const saved = Number(localStorage.getItem(persistKey.replace(':thread:', ':thinkLevel:')));
      const tiers = ['fast', 'balanced', 'deep'];
      return Number.isInteger(saved) && saved >= 0 && saved < tiers.length ? tiers[saved] : 'balanced';
    } catch {
      return 'balanced';
    }
  }

  /** 批7 Q12-④ 同款单一真源 + Q5：模型 pin 存于 Composer 的
   *  assistant:modelPin:<tenant>:<user>:<scope>（按租户+账号+范围，不分会话/新任务）——
   *  须知门放行/队列补发/快捷提问等内部路径不走 Composer fwdProps，统一在 runTurn
   *  出口注入（与 currentThinkTier 同坑同修，2026-10-09 E2E 实证放行路径丢参） */
  function currentModelPin(): string | null {
    try {
      const v = localStorage.getItem(modelPinKeyFor());
      return v && v.length > 0 ? v : null;
    } catch {
      return null;
    }
  }

  /**
   * 题8 案1（三席回修）：计划卡三键意图——后端硬闸只在用户明确动作后解除，
   * 不再按回合边界自动放。确认/改计划/取消都由宿主点击时显式上报，不信自然语言文案。
   */
  let planDecisionNext: { kind: 'confirm' | 'cancel' | 'adjust'; planId?: string } | null = null;
  /** 宿主计划卡动作时调用（带上这张卡的 planId，旧卡重复点击会被后端 409 挡住） */
  function notePlanDecision(kind: 'confirm' | 'cancel', planId?: string) {
    // 无编号不动作：建卡处已拒收无 planId 的计划，这里是第二道防线（回放重建等路径若放开）
    if (!planId) {
      toast('计划卡缺少编号，请重新让助手出一次计划', 'info');
      return;
    }
    planDecisionNext = { kind, planId };
    // 四审回修（dspro-P2-2）：点击当下先乐观置位。此前只有 3s 轮询会写 confirmed/cancelled，
    // 用户确认 A 后模型在首个 tick 前又出计划 B，轮询看到 planId 不匹配会把 A 误标“已过期”。
    applyPlanStatus(planId, kind === 'confirm' ? 'confirmed' : 'cancelled');
  }
  /** 输入框停靠区「改一下」：带本卡 planId 发一句反馈，不把整份计划回填输入框 */
  function notePlanAdjust(planId?: string) {
    if (!planId) {
      toast('计划卡缺少编号，请重新让助手出一次计划', 'info');
      return;
    }
    planDecisionNext = { kind: 'adjust', planId };
    applyPlanStatus(planId, 'adjusted');
  }
  /**
   * ②（2026-10-31）：点「取消」当场通知服务端清闸——不等下一条消息的 planDecision 兜底，
   * 取消后立刻让助手做写操作即放行。fire-and-forget：失败静默（stop 同款），
   * 收卡不被网络问题阻塞；兜底链路（notePlanDecision→下一条消息）原样保留。
   */
  function cancelPlanOnServer(planId?: string): Promise<boolean> {
    // 先把 threadId 取出来：动态 import 期间切会话时不能把取消打到新会话
    const threadId = state.threadId;
    if (!threadId) {
      return Promise.resolve(false);
    }
    return import('@/api/smartdock/assistant')
      .then((m) => m.cancelAssistantPlan(threadId, planId))
      .then(() => true)
      .catch(() => false);
  }
  function takePlanDecision(): { kind: 'confirm' | 'cancel' | 'adjust'; planId?: string } | null {
    const v = planDecisionNext;
    planDecisionNext = null;
    return v;
  }

  /** G11（2026-12-02 多审 dspro P1）：翻页会重放历史、清掉内存里的计划卡与暂存决策。
   *  只有「待回答的计划卡」和「点了确认还没发出去」（planDecisionNext）是真会丢的东西；
   *  已确认/已取消的卡只是历史展示，不该永久堵住翻页（旧口径把 confirmed 也算进来，
   *  一张确认过的计划卡能让「加载更早」永远提示忙）。 */
  function hasVolatilePlanState(): boolean {
    if (planDecisionNext !== null) {
      return true;
    }
    return state.turns.some((t) => t.plan?.status === 'pending');
  }

  /** 计划状态轮询定时器（planId → timer）；会话重置/销毁时统一清 */
  const planPollTimers = new Map<string, ReturnType<typeof setTimeout>>();
  /** 四审回修（dsflash-P2-9）：正在轮询的 planId 登记表——定时器在 tick 间会短暂为空，
   *  只靠 planPollTimers.has 挡不住同一张卡的重复渲染/重放再起一条链。 */
  const planPolling = new Set<string>();
  /** 轮询代次：clear 时自增，在途 tick 回来发现代次变了就不再重排（防清理被复活） */
  let planPollGen = 0;
  const PLAN_POLL_MS = 3000;
  const PLAN_POLL_MAX = 100;

  /** 把某个 planId 的最新状态回填到所有回合（旧卡跨标签页同步） */
  function applyPlanStatus(planId: string, status: 'pending' | 'confirmed' | 'cancelled' | 'adjusted' | 'expired') {
    for (const t of state.turns) {
      if (t.plan?.planId === planId) {
        // 三审回修（dsflash-P2-5）：模型确认后重新 submit_plan 时，thread 里会出现新 planId，
        // 旧卡轮询会拿到「不匹配→expired」；已经确认/取消/改过的卡不能被降级覆写成“已过期”。
        if (status === 'expired' && (t.plan.status === 'confirmed' || t.plan.status === 'cancelled' || t.plan.status === 'adjusted')) {
          continue;
        }
        t.plan.status = status;
      }
    }
  }

  /**
   * 多实例批 4：轮询 /plan/state。本页确认/取消后接口会立刻返回非 pending；
   * 另一标签页确认也靠它把本页旧卡置灰。只轮询有 planId 的卡，最多 5 分钟。
   */
  function watchPlanStatus(planId: string, threadId: string) {
    if (!planId || !threadId || planPollTimers.has(planId) || planPolling.has(planId)) {
      return;
    }
    planPolling.add(planId);
    let ticks = 0;
    const myGen = planPollGen;
    const stopPoll = () => {
      planPolling.delete(planId);
      planPollTimers.delete(planId);
    };
    const tick = async () => {
      // 二审回修（三席共识 P2）：会话已重置/销毁——在途请求回来也不再重排，
      // 否则 clearPlanPollers 清掉的是旧 timer，这里会把它复活继续打旧 thread
      if (myGen !== planPollGen) {
        stopPoll();
        return;
      }
      if (ticks++ >= PLAN_POLL_MAX) {
        stopPoll();
        return;
      }
      try {
        const raw = (await getAssistantPlanState(threadId)) as unknown as {
          data?: { status?: string; planId?: string };
          status?: string;
          planId?: string;
        };
        const body = raw?.data ?? raw;
        const st = body?.status;
        // 三审 P2：状态必须对得上这张卡；thread 已换成新计划时，旧卡直接标过期，
        // 不能把新计划的 confirmed/cancelled 贴到旧卡上
        if (body?.planId && body.planId !== planId) {
          applyPlanStatus(planId, 'expired');
          stopPoll();
          return;
        }
        if (st === 'confirmed' || st === 'cancelled' || st === 'adjusted' || st === 'expired') {
          applyPlanStatus(planId, st);
          stopPoll();
          return;
        }
        if (st === 'none') {
          // 处理结果只保留 5 分钟；超时后不再轮询，避免无意义空转
          stopPoll();
          return;
        }
      } catch {
        /* 网络抖动：下一轮再试 */
      }
      if (myGen !== planPollGen) {
        stopPoll();
        return;
      }
      planPollTimers.set(planId, setTimeout(tick, PLAN_POLL_MS));
    };
    planPollTimers.set(planId, setTimeout(tick, PLAN_POLL_MS));
  }

  function clearPlanPollers() {
    planPollGen += 1;
    for (const timer of planPollTimers.values()) {
      clearTimeout(timer);
    }
    planPollTimers.clear();
    planPolling.clear();
  }

  /**
   * Q15（2026-12-15 拍板）：技能改为消息级提及——请求里的 mentionedSkillIds 由 Composer 按本条
   * 消息的 chip 放入 fwd，不再读旧会话级 localStorage 键、也不在 runTurn/resolveHitl 隐式补 skillId。
   */

  /** G6（2026-12-01 多审回修）：把随消息上行、但确认服务端没收到的计划决策退回待确认。
   *  下一次发送（含自动重试）会再带上这次确认。
   *  2026-12-02 多审回修：pd 由调用方传入——自动重试会复用同一回合并把 planDecisionSent
   *  清空，异步对账晚归时不能再回读回合字段（否则退回静默失效）；跨会话的晚归直接丢弃。 */
  function revertPlanDecision(
    turn: AssistantTurn,
    pdOverride?: { kind: 'confirm' | 'cancel' | 'adjust'; planId?: string } | null
  ) {
    if (turn.convGenAtSend !== undefined && turn.convGenAtSend !== convGen) {
      return;
    }
    const pd = pdOverride ?? turn.planDecisionSent;
    if (!pd?.planId) {
      return;
    }
    planDecisionNext = planDecisionNext ?? pd;
    applyPlanStatus(pd.planId, 'pending');
    toast('计划确认没发出去，卡片已退回「待确认」——点发送重试会带上这次确认', 'err');
  }

  /** G6（2026-12-01 多审回修）：服务端对账得到的真值优先——直接落状态，不走「已确认不降级」
   *  守卫（那条守卫防的是旧卡轮询误伤；这里是我们刚发的决策被服务端判过期，卡面必须说实话）。 */
  function forcePlanStatus(planId: string, status: 'pending' | 'confirmed' | 'cancelled' | 'adjusted' | 'expired') {
    for (const t of state.turns) {
      if (t.plan?.planId === planId) {
        t.plan.status = status;
      }
    }
  }

  /** G6（2026-12-01 多审回修）：RAW 业务错误（无 code）或带数字 code 的失败，服务端都可能已受理，
   *  不能盲目退回——查一次计划状态：仍是 pending 才退回重试；已 confirmed/cancelled/expired 就按
   *  服务端真值刷卡。这样「卡已过期/已处理」的 409 不会把决策挂回去反复撞 409。
   *  2026-12-02 多审回修：pd 由调用方传入并贯穿异步链（自动重试会清 turn.planDecisionSent）；
   *  会话代数取发这一轮时的快照——晚归的对账不得动已经切走的新会话；
   *  对账本身失败时退回待确认——「服务端到底收没收到」未知，让用户重试是唯一不丢决策的路。 */
  function reconcilePlanDecision(
    turn: AssistantTurn,
    pdOverride?: { kind: 'confirm' | 'cancel' | 'adjust'; planId?: string } | null
  ) {
    const pd = pdOverride ?? turn.planDecisionSent;
    const tid = state.threadId;
    if (!pd?.planId || !tid) {
      return;
    }
    const myGen = turn.convGenAtSend ?? convGen;
    void getAssistantPlanState(tid)
      .then((raw) => {
        if (myGen !== convGen) {
          return;
        }
        const body =
          (raw as unknown as { data?: { status?: string; planId?: string } })?.data ??
          (raw as unknown as { status?: string; planId?: string });
        const st = body?.status;
        if (body?.planId && body.planId !== pd.planId) {
          forcePlanStatus(pd.planId, 'expired');
          return;
        }
        if (st === 'confirmed' || st === 'cancelled' || st === 'adjusted' || st === 'expired') {
          forcePlanStatus(pd.planId, st);
          return;
        }
        // pending / 空 / 未知状态（含旧后端不支持对账接口）：按「没收到」处理，退回待确认
        revertPlanDecision(turn, pd);
      })
      .catch(() => {
        if (myGen !== convGen) {
          return;
        }
        revertPlanDecision(turn, pd);
      });
  }

  /** 发起一轮（runTurn；history 镜像同步 user 消息）。fwd=请求级标记（思考档位等，AGUI forwardedProps 通道） */
  async function runTurn(
    q: string,
    stamp = '',
    fwd: Record<string, unknown> = {},
    retryDepth = 0,
    reuse?: AssistantTurn,
    attachments?: Array<{ name: string; size?: number }>
  ) {
    // R1：禁用统一闸（队列续发/立即发送/继续说完/须知门均汇入此处，见 assertUsable）
    if (!assertUsable()) {
      return;
    }
    // 三审 P1：自动重试复用原回合（不新增气泡/不重推 history/不换 runId）
    const turn = reuse ?? reactive<AssistantTurn>(emptyTurn(q));
    if (reuse) {
      resetTurnForRetry(reuse);
    } else {
      turn.retryPayload = { q, stamp, fwd };
      turn.retryDepth = retryDepth;
      if (attachments?.length) {
        turn.attachments = attachments;
      }
    }
    // 计划决策由宿主点击时显式写入 planDecisionNext（不信自然语言文案）；
    // 这里只取一次并随请求上行，不带=计划卡仍挂着，后端继续硬拒写操作。
    const planDecision = takePlanDecision();
    // G6：记在本回合上——发送失败（服务端没收到）时按它退回卡片并挂回决策
    turn.planDecisionSent = planDecision;
    // 2026-12-02 多审（hy4fh P2）：记下会话代数——旧回合的晚归错误/对账不得把决策挂回新会话
    turn.convGenAtSend = convGen;
    // 决策重新随消息上行（首次点击已是该状态，重试/失败重发时把卡片恢复回来）——幂等
    if (planDecision?.planId) {
      applyPlanStatus(
        planDecision.planId,
        planDecision.kind === 'confirm' ? 'confirmed' : planDecision.kind === 'cancel' ? 'cancelled' : 'adjusted'
      );
    }
    turn.stamp = stamp;
    if (!reuse) {
      // 二审 P1：尾部悬挂的压缩/熔断标记由新回合接管（否则横幅永远漂在最新回答下面）
      // 重试轮已接管过，不再二次消费（否则横幅会跟着重试再挂一遍）
      if (state.lastCompaction) {
        turn.compactedBefore = state.lastCompaction;
        state.lastCompaction = null;
      }
      if (state.lastCompactionBlocked) {
        turn.compactionBlockedBefore = state.lastCompactionBlocked;
        state.lastCompactionBlocked = null;
      }
      state.turns.push(turn);
    }
    // glm53 P2-4：新回合开始=此前回合的 pending 卡已不可能再被 resume（服务端只认最新轮
    // must-cover 全等）——入口即扫，防「弃卡改问后新回合又挂 interrupt」双待确认卡同屏
    sweepStaleHitlCards(turn);
    state.sending = true;
    // 新回合开始重置「本轮已停止」幂等标记，避免上一轮的点停把这一轮也变成 no-op
    wasStopped = false;
    // 第一条发出去即不再是草稿态：后端 ensureConversation 会落库，草稿作用域切到 threadId
    if (!reuse) {
      state.draftMode = false;
      state.draftCreated = false;
    }
    // 题5：新回合发起即断开续看流（旧 run 仍在服务端跑，其结果下次重开可见——与轮询兜底同口径）
    attachCtl?.abort();
    if (!reuse) {
      state.newbieUse += 1;
      history.push({ id: 'u' + seq, role: 'user', content: q });
    }
    if (persistKey) {
      try {
        localStorage.setItem(persistKey, state.threadId);
      } catch {
        /* 忽略 */
      }
    }

    // Q7 D3：完全访问必须随请求带服务端签发的风险确认回执；拿不到就不带，
    // 后端解析器按缺回执降级「逐项确认」（fail-closed，不接受前端自报布尔）
    const fullAccessTicket = state.autoLevel === 'full' ? await ensureFullAccessTicket() : '';
    fullAccessConfirmedForRun = state.autoLevel === 'full' && !!fullAccessTicket;
    if (state.autoLevel === 'full' && !fullAccessTicket) {
      toast('完全访问确认已失效，本轮按逐项确认运行', 'err');
    }
    const effectiveAutoLevel = fullAccessConfirmedForRun || state.autoLevel !== 'full' ? state.autoLevel : 'ask';
    const input: AguiRunInput = {
      // 重试轮换新 runId（旧 run 已登记，复用必 409）；重复落库由 resumeRound 挡
      runId: uuid(),
      threadId: state.threadId,
      messages: [...history],
      state: {},
      forwardedProps: {
        thinkTier: currentThinkTier(),
        // 题9 案1（2026-10-31）：自主权档位随请求上行——后端按档位重建权限规则，不再只存前端
        autoLevel: effectiveAutoLevel,
        // Q8/Q19（2026-12-17）：作用域随本条 run 上行——后端只为 /agui/run 读 forwardedProps.activeScope
        // （白名单归一，非法值回落 tenant）；缺失会让运行时作用域回落租户
        activeScope: getActiveScope(),
        ...(fullAccessTicket ? { fullAccessTicket } : {}),
        ...(currentModelPin() ? { modelConfigId: currentModelPin() } : {}),
        // C 七行·提问自动继续：永远显式带值——后端按它决定反问卡等 5 分钟自动继续，还是等到超时
        askAutoContinue: prefs.askAutoContinue,
        ...(planDecision ? { planDecision: planDecision.kind, ...(planDecision.planId ? { planId: planDecision.planId } : {}) } : {}),
        ...(folderIdForRun(folderWorkspace, state.threadId)
          ? { folderId: folderIdForRun(folderWorkspace, state.threadId) }
          : {}),
        ...fwd,
        // Q15：仅本条消息附带的技能（mentionedSkillIds: string[]），fwd 由 Composer 精确传入；下一条不继承
        ...(Array.isArray(fwd?.mentionedSkillIds) && (fwd.mentionedSkillIds as unknown[]).length
          ? { mentionedSkillIds: (fwd.mentionedSkillIds as string[]).slice(0, 5) }
          : {})
      }
    };
    turn.runId = input.runId;
    const myGen = convGen;
    // 多审 P2：记「有没有收到过任意一帧」——断线时区分「请求没送达」与「已受理后断流」
    let sawFrame = false;
    const hs = handlers(turn);
    hs.onFrame = () => {
      sawFrame = true;
    };
    const myHandle = client.startTurn(input, hs);
    handle = myHandle;
    const result = await myHandle.done;
    // 归属守卫：仅当 handle 仍属于本回合才清（新回合可能已接管共享槽位）
    if (handle === myHandle) {
      handle = null;
    }
    // 代数守卫：会话已切换/重开 → 旧回合收尾整体作废（不落账/不补发/不动 sending）
    if (myGen !== convGen) {
      return;
    }
    turn.durMs = Date.now() - turn.startedAt;
    // 题12 案1（三席 P1）：run 已到终态，未作答的反问卡已不可能被模型用上——
    // 后端停止时已按取消收尾，前端再留着只会让用户点出一笔「成功但模型收不到」的假提交
    // 题8 甲：收尾时仍未回答的卡 → 回执（正常路径早已作答并转回执，这里兜超时/断线）
    for (const c of turn.askUsers) {
      turn.askReceipts.push({ id: c.id, questions: c.questions, outcome: 'cancelled', answers: [] });
    }
    turn.askUsers = [];
    // assistant 回复入 history 镜像（AGUI 每轮全量重传——多轮上下文；E2E 实证缺此步二轮即失忆）
    if (turn.bufText && !turn.hitl) {
      history.push({ id: 'a' + seq, role: 'assistant', content: turn.bufText });
    }
    if (result === 'stopped') {
      turn.phase = wasStopped ? 'stopped' : turn.phase;
      if (wasStopped) {
        clearRunProgress(turn); // 停止时挂起工具的进度小字同步清（三审席2 P2）
        // Q9-03：停止后残留的 run 步骤标「已停止」，不再冒充运行中或已完成
        for (const s of turn.steps) {
          if (s.status === 'run') {
            s.status = 'stopped';
          }
        }
      }
      turn.streamDone = true;
      ensureTypingLoop();
    } else if (result === 'finished' && !['done', 'waiting', 'error', 'stopped'].includes(turn.phase)) {
      // 无终态事件的静默完成（防御口径）
      turn.phase = 'done';
      turn.streamDone = true;
      // E2E 实证（弃卡改问+SSE 重连，2026-10-10）：文本帧到达但终态 handler 未触发走此
      // 分支——此前回合挂着的 pending 确认卡同步收掉（服务端同 thread 已自动解锁跑完
      // 新轮，旧卡必失效；不扫=僵尸卡留屏直到手动刷新）
      sweepStaleHitlCards(turn);
      ensureTypingLoop();
    } else if (result === 'disconnected') {
      // G6（2026-12-01 多审回修）：断线也分两种。一个帧都没收到 = 请求大概率没送达
      // （服务端不知道你确认过），退回计划卡；收到过任意帧（含 RUN_STARTED）再断 = 服务端
      // 已受理，不能退（重复确认会被 409 拒）。
      if (!sawFrame && turn.planDecisionSent?.planId) {
        revertPlanDecision(turn);
      }
      if (!turn.errorMsg) {
        turn.errorMsg = '连接已断开，内容可能不完整';
        if (turn.phase !== 'done' && turn.phase !== 'error') {
          turn.phase = 'error';
        }
      }
      // AU-23: 断线轮收尾（部分文本定稿渲染 md+停光标），与错误轮同口径
      turn.streamDone = true;
      ensureTypingLoop();
    }
    state.sending = false;
    // 三档自主权（原型 autoPop）：档1=该工具确认过一次即放行；档2=确认卡一律自动确认。
    // 后端仍走完整 resume 契约+审计，前端只省掉「问你」这一步
    const lastTurn = cur();
    // 批5 Q7-3：正常完结的回合延时拉 LLM 追问建议（侧车异步回写，通常 2~4s 出；
    // 空/失败/超时一律保持静态池——追问是锦上添花）
    if (lastTurn && lastTurn.phase === 'done') {
      scheduleFollowupPull(lastTurn);
    }
    // 2026-11-11 Q3-2：零正文零工具的轮次延时问服务端「为什么」（内部自判，非空轮直接
    // 跳过）。error 轮也要问——活体实证：服务商故障时框架不出 RUN_ERROR 只关流，前端
    // 走 'disconnected'→phase='error'，只认 done 会把这批轮挡在门外（卡面要等刷新才出）
    if (lastTurn && (lastTurn.phase === 'done' || lastTurn.phase === 'error')) {
      scheduleIssuePull(lastTurn);
    }
    const hitlKey = lastTurn?.hitl ? hitlToolKey(lastTurn.hitl) : '';
    // 题9 案1（2026-10-31 拍板）：撤批W2 的「act_ 一律不自动放行」——档位改由后端权限规则
    // 真执行（全自动=写类也放行 / 同类只问一次=同名确认过即放行），前端只省掉「问你」这一步；
    // 真正做到等价，前端不能留旧的一刀切，否则卡照弹、档位还是装饰
    const backendFull = lastTurn?.hitl?.effectiveAutoLevel === 'full';
    const autoOk =
      lastTurn?.hitl &&
      lastTurn.hitl.cardState === 'pending' &&
      // 写文件拍板板 Q7-1（2026-12-04）：写文件三件永远弹卡——后端登记 ASK 也挡不住全自动档
      // 这一关替你点确认，所以名单里的工具在这里直接不放行（hitlAuto.ts 与后端守卫同源）。
      // 卡上没带 toolName 时按 reason 认；两个都没有也不放行
      autoResolveAllowed(lastTurn.hitl.toolName, lastTurn.hitl.reason) &&
      // 业务批7 Q14：勾过「本会话不再逐次确认」的 key 直接放行——不再叠加档位门槛
      //（原 `autoLevel==='once' &&` 门槛使"每次都问"档勾选形同虚设；勾选升档会改写全局
      // 偏好、与卡面「本会话内」文案冲突——resolveHitl 里的升档段已同步摘除，k3 P2-3 修正史实）。
      // Q19/03C P0 #5：完全访问还要求后端本轮实际生效档位=full（缓存回执失效时后端降级 ask，
      // 前端不得凭本地 cached ticket 自动点确认——必须由后端在 interrupt metadata 回传生效档位）
      ((state.autoLevel === 'full' && fullAccessConfirmedForRun && backendFull)
        || (!!hitlKey && state.autoApproved.includes(hitlKey)));
    if (result === 'finished' && autoOk) {
      toast(state.autoLevel === 'full' && fullAccessConfirmedForRun && backendFull
        ? '已按「完全访问」直接执行，完成见回答（点输入条档位可调回）' : '同类操作只问一次：已自动确认执行', 'ok');
      resolveHitl(true);
      return;
    }
    const stoppedThisTurn = wasStopped;
    wasStopped = false;
    consumeQueue(stoppedThisTurn);
  }

  /** 确认卡 → 工具名键（批W2：metadata.toolName 优先=稳定同类键；旧形态 reason=工具名；
   *  都没有才落 toolCallId 段——跨轮次会变，仅作最后兜底） */
  function hitlToolKey(h: HitlAsk): string {
    if (h.toolName) {
      return h.toolName;
    }
    if (h.reason && ACT[h.reason]) {
      return h.reason;
    }
    const seg = h.interruptId.split(':')[1];
    return seg || h.reason || '';
  }

  /** 队列六条④前的统一消费口（v3.18）：草稿自动排队→补发队首→全部答完回执 */
  /** 是否存在未处理的确认（停靠区期间输入框锁定） */
  function hasPendingHitl(): boolean {
    return state.turns.some((t) => t.hitl?.cardState === 'pending');
  }

  /** 与停靠区同源的取卡口径——反向找最近一张 pending 卡。
   *  resume 失败时原卡回 pending，而 cur() 是刚 push 的 resume 回合（hitl=null）——
   *  旧口径 cur() 会静默 return，卡点不动+输入框被锁=会话死锁。 */
  function pendingHitlTurn(): AssistantTurn | null {
    for (let i = state.turns.length - 1; i >= 0; i--) {
      if (state.turns[i].hitl?.cardState === 'pending') return state.turns[i];
    }
    return null;
  }

  /**
   * Q8 消息编辑（板 20261227 Q8 ★ 方案 1，照 ZCode editUserQuery）：只有最后一条用户消息能编辑。
   * 进入 = 底栏进编辑态（原消息下方「正在下方编辑」）、暂存当前草稿；提交 = 回退到这条并按新输入重跑，
   * 之后的回答退出当前对话（库里 append-only 保留旧记录、不物理删）。
   * 返回 false = 当前不让编辑（发送中 / 加载中 / 待确认 / 不是最后一轮 / 正在回答），宿主不用提示。
   */
  async function beginEdit(turn: AssistantTurn): Promise<boolean> {
    if (!turn || state.editing) {
      return false;
    }
    if (state.sending || state.opening) return false;
    if (pendingHitlTurn()) return false;
    if (cutTurnsForEdit(state.turns, turn.id) === null) return false;
    const running = state.turns.at(-1);
    if (running && (running.phase === 'thinking' || running.phase === 'acting' || running.phase === 'writing' || running.phase === 'waiting')) {
      return false;
    }
    const gen = convGen;
    state.editing = {
      turnId: turn.id,
      question: turn.question,
      messageId: turn.msgId ?? null,
      conversationId: null,
      existingAttachments: turn.attachments?.length ?? 0,
      originalAttachments: (turn.attachments ?? []).slice(),
      draftStash: bindings.getDraft?.() ?? '',
      workspaceMode: 'preserve',
      preflight: null,
      preflightLoading: true,
      preflightError: '',
      submitting: false,
      submitError: '',
      loadedConfig: loadedConfigOfTurn(turn)
    };
    // 现查会话 id / 最后一条用户消息行 id + 「同时重置文件」预检；查不到只影响提交，不拦进入编辑
    void loadEditTarget(gen);
    return true;
  }

  /** 现查这条会话在库里的会话 id 与最后一条用户消息行 id，并核对就是要编辑的那条（见 matchEditTarget）；
   *  顺带拉「同时重置文件」预检。切了会话（代数变了）或已退出编辑的晚归结果一律丢弃。 */
  async function loadEditTarget(gen: number) {
    const edit = state.editing;
    if (!edit) {
      return;
    }
    try {
      const convBody = (await getConversationByThread(state.threadId)) as unknown as { data?: { id?: string | number } | null };
      const convId = convBody?.data?.id ?? null;
      if (gen !== convGen || state.editing !== edit) {
        return;
      }
      edit.conversationId = convId === undefined ? null : convId;
      if (edit.conversationId === null || edit.conversationId === '') {
        edit.preflightError = '没找到这段对话，请刷新页面后再编辑';
        return;
      }
      const msgs = (await listMessages(edit.conversationId, { limit: 100, tail: true })) as unknown as {
        data?: Array<{ id?: string | number; role: string; content: string }>;
      };
      if (gen !== convGen || state.editing !== edit) {
        return;
      }
      const match = matchEditTarget(msgs?.data ?? [], { msgId: edit.messageId, question: edit.question });
      if (match.ok === false) {
        edit.preflightError = match.reason;
        return;
      }
      edit.messageId = match.messageId;
      const pf = (await rewindPreflight(edit.conversationId, match.messageId)) as unknown as {
        data?: { supported: boolean; reason?: string; blocked: boolean; files?: Array<{ path: string; safe: boolean; reason?: string }> };
      };
      if (gen !== convGen || state.editing !== edit) {
        return;
      }
      edit.preflight = pf?.data ? { ...pf.data, files: pf.data.files ?? [] } : null;
    } catch (e) {
      if (gen !== convGen || state.editing !== edit) {
        return;
      }
      edit.preflightError = editErrorMessage(e);
    } finally {
      if (gen === convGen && state.editing === edit) {
        edit.preflightLoading = false;
      }
    }
  }

  /** 取消编辑：退出编辑态，把进入时暂存的草稿交还给宿主放回输入框 */
  function cancelEdit(): string {
    const stash = state.editing?.draftStash ?? '';
    state.editing = null;
    return stash;
  }

  /**
   * 提交编辑：先让后端把这条及其后的回答标出当前对话（旧记录不物理删），成功才切掉本地旧回合；
   * 后端失败 = 整体拦住，留在编辑态并把原因显示在编辑条上（对话和文件都不变）。
   * 返回 ok=true 时编辑态已退出，新文本由宿主走自己的发送入口发出（归档闸 / 须知门 / 专家首条都在那边）；
   * stash = 进入时暂存的草稿，由宿主放回输入框。
   */
  async function submitEdit(
    text: string,
    attachments?: Array<{ name: string; size?: number }>
  ): Promise<{ ok: boolean; stash: string }> {
    const edit = state.editing;
    if (!edit) {
      return { ok: false, stash: '' };
    }
    const q = text.trim();
    if (!canSubmitEdit({ text: q, attachmentCount: attachments?.length ?? 0 })) return { ok: false, stash: edit.draftStash };
    if (edit.submitting) {
      return { ok: false, stash: edit.draftStash };
    }
    if (edit.conversationId === null || edit.conversationId === '' || edit.messageId === null) {
      edit.submitError = edit.preflightError || '没找到这条消息，请刷新页面后再编辑';
      return { ok: false, stash: edit.draftStash };
    }
    // 本地再核一次「还是最后一轮」：等预检的工夫里又发了消息就不许退
    if (cutTurnsForEdit(state.turns, edit.turnId) === null) {
      edit.submitError = '这段对话里有了新消息，请刷新后再编辑';
      return { ok: false, stash: edit.draftStash };
    }
    if (edit.workspaceMode === 'rewind' && workspaceRewindOption(edit).disabled) {
      // 勾选框本身已禁用，这里只兜住程序化提交：任一文件不可安全回退就整体拦住
      edit.submitError = workspaceRewindOption(edit).reason || '存在无法安全回退的文件，这次没有重置';
      return { ok: false, stash: edit.draftStash };
    }
    edit.submitting = true;
    edit.submitError = '';
    const gen = convGen;
    try {
      await rewindConversation(edit.conversationId, edit.messageId, edit.workspaceMode);
    } catch (e) {
      if (gen !== convGen || state.editing !== edit) {
        return { ok: false, stash: edit.draftStash };
      }
      edit.submitting = false;
      edit.submitError = editErrorMessage(e);
      return { ok: false, stash: edit.draftStash };
    }
    // 审阅回修 P2-4：等回退接口的工夫里切了会话或退出了编辑 → 晚归结果丢弃（别切错当前会话的回合）
    if (gen !== convGen || state.editing !== edit) {
      return { ok: false, stash: edit.draftStash };
    }
    const cut = cutTurnsForEdit(state.turns, edit.turnId);
    if (cut) {
      state.turns = cut.kept;
    }
    // 本地 history 镜像 / 原始消息镜像同步截断：旧回答不再随下一轮上行，也不会被当成「更早一页」
    const h = cutHistoryForEdit(history);
    history.length = 0;
    history.push(...h.kept);
    rawHistory = cutHistoryForEdit(rawHistory).kept;
    edit.submitting = false;
    const stash = edit.draftStash;
    state.editing = null;
    return { ok: true, stash };
  }

  function consumeQueue(wasStoppedTurn = false) {
    // 待确认期间冻结队列——否则 interrupt 刚挂起就被下一条消息冲掉
    if (hasPendingHitl()) {
      return;
    }
    // 抢占补发优先：用户点了「立即」，这条必须抢在所有排队项前面
    if (preemptText) {
      const text = preemptText;
      preemptText = null;
      runTurn(text);
      return;
    }
    // 暂停态不自动续发（批H P2-13）：「队列已暂停待手动恢复」的 UI 承诺与自动补发矛盾
    if (state.queuePaused) {
      return;
    }
    if (state.queue.length === 0) {
      if (qDrained > 0 && !state.queuePaused && !wasStoppedTurn) {
        toast(`排队 ${qDrained} 条已全部答完 ✓`);
      }
      qDrained = 0;
      return;
    }
    // Q10-01：正在编辑的排队项原位冻结——轮到它时暂停自动续跑，后面的项保持顺序等待
    const editingId = state.queueEditing?.pendingId;
    if (editingId != null && state.queue[0]?.pendingId === editingId) {
      return;
    }
    // ①答完补发队首前，输入框草稿自动排进队尾（字永远不丢）；
    //    编辑排队消息时输入框里是编辑正文（不是用户新草稿），不能把它当草稿再排一遍
    const draft = editingId != null ? '' : (bindings.getDraft?.() ?? '').trim();
    if (draft) {
      state.queue.push({ text: draft, pendingId: pendingIdSeq++ });
      bindings.clearDraft?.();
      toast(`你打的「${draft.slice(0, 16)}」已自动排队，不会丢`);
    }
    const next = state.queue.shift()!;
    syncQueueEditing();
    qDrained += 1;
    const myGen = convGen;
    setTimeout(() => {
      if (myGen !== convGen) {
        return; // 排定补发期间会话被切换 → 该条作废（rebuild 已清队列，勿以新 thread 发出）
      }
      if (state.sending) {
        // 上一轮未收敛完又塞回去（防丢）
        state.queue.unshift(next);
        return;
      }
      runTurn(next.text);
    }, 200);
  }

  /**
   * 发送入口（队列语义）：sending 中=排队不静默吞；灰气泡同步上屏（Q2A）。
   * fwd=请求级标记（思考档位等，随 forwardedProps 透传）。
   */
  function send(
    question: string,
    stamp = '',
    fwd: Record<string, unknown> = {},
    attachments?: Array<{ name: string; size?: number }>
  ) {
    const q = question.trim();
    if (!q) {
      return;
    }
    // B2（2026-12-16）：会话历史还在加载时禁发——state.threadId 还是旧会话，发出去就会串线
    if (shouldBlockSendForOpening(state.opening)) {
      toast(OPENING_BLOCKED_MSG, 'info');
      return;
    }
    // 有未处理的确认时禁止新消息——发新轮会冲掉服务端 interrupt，
    // 停靠区只能确认或取消（输入框此时已收起，这里挡快捷问/主动卡/程序化入口）
    if (hasPendingHitl()) {
      // 三审回修（dsflash-P2-3）：消息被拦下没发出去，计划卡意图不能留到下一次发送
      // （否则一条无关提问会带着 confirm+planId 把计划闸消费掉）
      planDecisionNext = null;
      toast('请先确认或取消上面的操作，再继续提问', 'info');
      return;
    }
    // 全屏「今日概况」行的 🕒 上次使用时间（抽屉/全屏/会话页统一走本入口）
    try {
      localStorage.setItem(lastUseStorageKey(), new Date().toISOString());
    } catch {
      /* 存储不可用忽略 */
    }
    if (!state.gateDone) {
      state.gatePendQ = q;
      return; // 组件层弹须知门，gateOk() 后重发
    }
    // DP-6 原型 lastAsk：最近一问（hero 召回行「上次你问到」；按用户分键，与 persistKey 同源）
    if (persistKey) {
      try {
        localStorage.setItem(persistKey.replace(':thread:', ':lastAsk:'), q);
      } catch {
        /* 存储不可用忽略 */
      }
    }
    if (state.sending) {
      state.queue.push({ text: q, pendingId: pendingIdSeq++ });
      toast('已排队——不打断当前回答，答完自动发出', 'ok');
      return;
    }
    runTurn(q, stamp, fwd, 0, undefined, attachments);
  }

  /**
   * 停止（幂等，无拒绝窗）：误触兜底=部分回答保留+可继续；pauseQueue 后队列冻结待手动恢复。
   */
  function stop(pauseQueue = true) {
    // B1：同一轮重复点停（宿主确认后 stop + 内部 reset 的 stop）只执行一次，避免重复断流/重复请求
    if (!state.sending || wasStopped) {
      return;
    }
    wasStopped = true;
    if (pauseQueue && state.queue.length > 0) {
      state.queuePaused = true;
    }
    handle?.stop();
    // G1 乙类#5：服务端真取消（fire-and-forget——本地断流照旧先行，后端秒级落终态
    // 而非等 60s 收割；失败静默：会话已不在/已停=幂等无事发生）
    // 2026-12-01 查漏板 G1：带上本轮 runId——「立即发送」先停后发的请求若晚到，
    // 服务端只停对得上的那一轮，不会误停刚发出去的新轮。
    if (state.threadId) {
      // 2026-12-01 多审 P2：threadId 必须同步快照——import() 的 .then 是微任务，
      // 切单位/新会话会在同一个同步块里把 state.threadId 换成新值，晚读会把停请求
      // 打到新会话上（旧 run 反而没人停）。
      const tid = state.threadId;
      const activeRunId = cur()?.runId;
      import('@/api/smartdock/assistant')
        .then((m) => m.stopAssistantRun(tid, activeRunId))
        .catch((e: any) => {
          // 四审回修（dsflash-P2-5）：409=这轮在另一台实例上，本机没有它的现场。本地已断流，
          // 但对端还在出字——必须让人知道要刷新回去再停，不能只弹一条通用错误。
          const code = e?.code ?? e?.response?.data?.code;
          if (code === 409) {
            toast('这轮回答在另一台服务上，刷新页面后再点停止', 'err');
          }
        });
    }
  }

  /** 「▶ 继续说完」：按原问题重新请求（SSE 停止=流中断，服务端无续帧协议） */
  function resumeSay() {
    const t = cur();
    if (!t) {
      return;
    }
    send(t.question);
  }

  /** 队列条三项操作：✎ 进入编辑（原位冻结、草稿暂存，不再把草稿 push 进队列） /
   *  ↗ 提前 / ✕ 移除；②暂停态收敛 */
  function queueEdit(i: number, draft = ''): string {
    if (state.queueEditing) {
      toast('请先保存或取消正在编辑的排队消息', 'info');
      return '';
    }
    const r = beginQueueEdit(state.queue, i, draft);
    if (!r.editing) {
      return '';
    }
    state.queueEditing = r.editing;
    toast('正在编辑排队消息（原草稿已暂存，取消后恢复）', 'info');
    return r.editText;
  }
  /** GLM54 P2-3：编辑收尾后队列空闲（不在生成、未暂停）就自动续跑队首。
   *  延到微任务：宿主在本函数返回后才 setDraft(恢复暂存草稿)，同步 consumeQueue 会把输入框里
   *  还在的编辑正文当新草稿再排一遍（consumeQueue 读 bindings.getDraft()）。 */
  function resumeQueueAfterEdit() {
    if (state.sending || state.queuePaused) {
      return;
    }
    queueMicrotask(() => {
      if (state.sending || state.queuePaused) {
        return;
      }
      consumeQueue();
    });
  }
  /** Q10-01：保存对排队消息的修改——原位替换并恢复进入编辑前暂存的草稿 */
  function queueEditSubmit(text: string): string {
    if (!state.queueEditing) {
      return '';
    }
    const r = submitQueueEdit(state.queue, state.queueEditing, text);
    state.queue = r.queue;
    state.queueEditing = null;
    toast('已更新排队消息', 'ok');
    resumeQueueAfterEdit();
    return r.restoredDraft;
  }
  /** Q10-01：取消编辑——队列不变，恢复暂存草稿 */
  function queueEditCancel(): string {
    const had = !!state.queueEditing;
    const r = cancelQueueEdit(state.queueEditing);
    state.queueEditing = null;
    if (had) {
      resumeQueueAfterEdit();
    }
    return r.restoredDraft;
  }
  /** Q10-21：排队消息上移 / 下移；正在编辑的那条冻结不可调序 */
  function queueMove(i: number, delta: number) {
    const editing = state.queueEditing;
    if (editing) {
      const targetIndex = i + delta;
      const frozenIndex = state.queue.findIndex((x) => x.pendingId === editing.pendingId);
      if (frozenIndex === i || frozenIndex === targetIndex) {
        toast('正在编辑的排队消息暂不能调序，请先保存或取消', 'info');
        return;
      }
    }
    const next = moveQueueItem(state.queue, i, delta);
    if (next === state.queue) {
      return;
    }
    state.queue = next;
    if (editing) {
      const at = next.findIndex((x) => x.pendingId === editing.pendingId);
      if (at >= 0) {
        state.queueEditing = { ...editing, index: at };
      }
    }
  }
  /**
   * 队列「立即」：不排了，马上发这条——正在生成就先停掉当前轮再发。
   * 与 ZCode sendQueuedNow 同义（源码注释原话：preempts active turn）。
   */
  function queueGo(i: number) {
    if (i < 0 || i >= state.queue.length) {
      return;
    }
    if (state.queueEditing && state.queue[i]?.pendingId === state.queueEditing.pendingId) {
      toast('正在编辑的排队消息暂不能立即发送，请先保存或取消', 'info');
      return;
    }
    // B2：会话加载中不允许队列插队触发新回合
    if (shouldBlockSendForOpening(state.opening)) {
      toast(OPENING_BLOCKED_MSG, 'info');
      return;
    }
    // 注意：这里不拦 pending 确认卡——「弃卡改问」是既有防御路径（旧卡由 runTurn 入口
    // sweepStaleHitlCards 收掉，E2E 2026-10-10 实证），拦了会让队列消息永远发不出去
    const [item] = state.queue.splice(i, 1);
    syncQueueEditing();
    state.queuePaused = false;
    if (!state.sending) {
      collapsePausedIfEmpty();
      runTurn(item.text);
      return;
    }
    // 先停当前轮（本机断流 + 服务端真取消），收尾时 consumeQueue 把这条发出去
    preemptText = item.text;
    stop(false);
    toast('已停当前回答，马上发这条', 'ok');
  }
  function queueDrop(i: number) {
    if (state.queueEditing && state.queue[i]?.pendingId === state.queueEditing.pendingId) {
      toast('正在编辑的排队消息暂不能移除，请先保存或取消', 'info');
      return;
    }
    state.queue.splice(i, 1);
    syncQueueEditing();
    collapsePausedIfEmpty();
    // BN-18 原型口径：移除有回执（队列清空恢复的 toast 由 collapsePausedIfEmpty 出）
    if (state.queue.length > 0) {
      toast('已从队列移除', 'ok');
    }
  }
  /** 队列增删 / 调序后，按 pendingId 把编辑态下标重新对齐（条目被移走则退出编辑态） */
  function syncQueueEditing() {
    const e = state.queueEditing;
    if (!e) {
      return;
    }
    const at = state.queue.findIndex((x) => x.pendingId === e.pendingId);
    if (at < 0) {
      state.queueEditing = null;
      return;
    }
    if (at !== e.index) {
      state.queueEditing = { ...e, index: at };
    }
  }
  function queueResume() {
    // B2：会话加载中不恢复队列（避免拿旧 threadId 起跑）
    if (shouldBlockSendForOpening(state.opening)) {
      toast(OPENING_BLOCKED_MSG, 'info');
      return;
    }
    state.queuePaused = false;
    // BN-3 原型口径：恢复即取队首立即发送（此刻必不在发送中——暂停态=已停）；队空则只复位
    if (!state.sending && state.queue.length > 0) {
      const [item] = state.queue.splice(0, 1);
      runTurn(item.text);
    }
  }
  function collapsePausedIfEmpty() {
    if (state.queuePaused && state.queue.length === 0) {
      state.queuePaused = false;
      toast('队列已清空，恢复正常发送', 'ok');
    }
  }

  /** 须知门放行（同意后原问题自动继续）。思考链路批(1008)：同意结果按用户落
   *  localStorage（同源派生键）——此前只存内存，每次刷新/重开浏览器首问必再弹门。
   *  fwd：挂起期间未发出的请求级标记（如专家模式首条消息的 expertId）随放行重发带上 */
  function gateOk(
    fwd: Record<string, unknown> = {},
    attachments?: Array<{ name: string; size?: number }>,
    stamp = ''
  ) {
    // B2：加载期先把须知门放行记下来，别把挂起的问题清空后发不出去
    if (shouldBlockSendForOpening(state.opening)) {
      toast(OPENING_BLOCKED_MSG, 'info');
      return;
    }
    state.gateDone = true;
    if (persistKey) {
      try {
        localStorage.setItem(persistKey.replace(':thread:', ':gateOk:'), '1');
      } catch {
        /* 存储不可用忽略——内存态本会话仍有效 */
      }
    }
    const q = state.gatePendQ;
    state.gatePendQ = '';
    if (q) {
      send(q, stamp, fwd, attachments);
    }
  }

  /**
   * HITL 确认/取消（E3）：resume 契约=RunAgentInput.resume[{interruptId=Interrupt.id, status}]。
   * 确认 → resume 轮（不 push 新 user 消息——ConfirmResult 由服务端 converter 合成），
   * 原确认卡转 run 态；resume 轮完成时回执 done。取消 → cancelled 不报错，卡收回执。
   * remember=true 且批准 → 工具名入 state.autoApproved（本会话同工具不再逐次确认）。
   */
  async function resolveHitl(approved: boolean, remember = false, edits?: HitlEdits) {
    // 题5：resume 起新流（后端同 runId 换汇）——旧续看流若还挂着先断开让位
    attachCtl?.abort();
    attachCtl = null;
    // 波 0.1（多审 P1-B）：确认卡可能不属于最后一个回合——H2 确认轮失败回滚 pending 后，
    // cur() 是失败的 resume 回合（hitl 为空），盲取会让停靠区唯一可见的确认/取消静默失效。
    // 取卡口径与停靠区同源：优先最近一张 pending 卡，取不到再回退 cur()；
    // 两头都没有时给一次人话提示而非静默吞掉点击
    const turn = pendingHitlTurn() ?? cur();
    if (!turn?.hitl) {
      toast('确认卡已处理或失效，稍等片刻再试', 'info');
      return;
    }
    if (state.sending) {
      return;
    }
    // R1：批准类确认卡也走禁用闸（本路径 client.startTurn 不经 runTurn；取消放行——
    //  清服务端 interrupt 属收尾不是新发送）
    if (approved && !assertUsable()) {
      return;
    }
    // 取消也必须发 cancelled resume 清服务端 interrupt——纯本地收卡会让 thread 挂着
    // unresolved interrupt，后续全轮被「RunAgentInput.resume must address all of them」拒（E2E 实证）
    turn.hitl.cardState = 'run';
    if (!approved) {
      turn.hitl.cancelled = true;
    } else {
      const key = hitlToolKey(turn.hitl);
      // 题9 案1：动作类同样记「同类已确认」——不再一刀切排除（后端按 autoLevel 同步放行）
      if (key && !state.autoApproved.includes(key)) {
        // 档1 确认即记同类（第二次起免问）；档0 勾「本会话内不再逐次确认」也记
        //（k3 P2-3：勾选不再升档改全局偏好——消费端 autoOk 已按 autoApproved 放行，
        // 升档+persistAutoLevel 属「本会话内」文案之外的越权副作用，整段摘除）
        if (state.autoLevel === 'self' || remember) {
          state.autoApproved.push(key);
        }
      }
    }
    const resumeTurn = reactive<AssistantTurn>({
      ...emptyTurn(turn.question),
      question: (approved ? '（确认执行）' : '（已取消）') + turn.question,
      // Q9-22：补跑轮沿用原轮用户气泡归属，不新增气泡 / 导航刻度
      confirmResume: true
    });
    state.turns.push(resumeTurn);
    state.sending = true;
    wasStopped = false;
    const resumeTicket = state.autoLevel === 'full' ? await ensureFullAccessTicket() : '';
    fullAccessConfirmedForRun = state.autoLevel === 'full' && !!resumeTicket;
    if (state.autoLevel === 'full' && !resumeTicket) {
      toast('完全访问确认已失效，本轮按逐项确认运行', 'err');
    }
    const resumeEffectiveAutoLevel = fullAccessConfirmedForRun || state.autoLevel !== 'full' ? state.autoLevel : 'ask';
    const input: AguiRunInput = {
      runId: uuid(),
      threadId: state.threadId,
      messages: [...history],
      state: {},
      // HITL 确认后的补跑也是一次 /agui/run——参数必须带全，否则确认补跑会静默回落默认值。
      // modelPin/thinkTier 不注入=确认补跑静默回落默认模型（用户 pin 了可用模型、
      // 默认模型故障时确认必挂；批7 快捷提问丢参同族）——与 runTurn 出口同款参数统一注入
      forwardedProps: {
        thinkTier: currentThinkTier(),
        autoLevel: resumeEffectiveAutoLevel,
        // Q8/Q19（2026-12-17）：确认补跑同样走 /agui/run，作用域必须随本条 forwardedProps 同源注入
        activeScope: getActiveScope(),
        ...(resumeTicket ? { fullAccessTicket: resumeTicket } : {}),
        ...(currentModelPin() ? { modelConfigId: currentModelPin() } : {}),
        // E-3（2026-11-06）：确认/取消补跑＝resume 轮，不是用户新写的一句话——
        // 后端只认这个标记，据此跳过 user 消息落库（否则库里重复一条原问题）
        ...(folderIdForRun(folderWorkspace, state.threadId)
          ? { folderId: folderIdForRun(folderWorkspace, state.threadId) }
          : {}),
        resumeRound: true,
        askAutoContinue: prefs.askAutoContinue
      }
    };
    // 2026-12-02 多审（dspro P2）：补跑同样是独立 run——记下 runId，空回答卡拉 /run/{runId}/issue
    // 与「停止」定向都靠它（此前 resume 轮的 runId 从不上报，停止可能停错一轮）
    resumeTurn.runId = input.runId;
    const myGen = convGen;
    // 三审 P1-2：resume 必须覆盖本轮全部悬挂（服务端集合全等校验）——点击卡按用户意图
    // resolved/cancelled，其余未展示卡一律 cancelled（确认轮被拒的工具模型会重新询问）。
    // payload.approved=true 是批准的必要条件（jar 反汇编 isApproved：仅 status=resolved 不带
    // payload 判 denied → 工具不执行，模型回复「已取消」——E2E 实证）；取消走 isCancelled 短路
    const hitlIds = [...new Set([...turn.hitl.pendingIds, turn.hitl.interruptId])].filter((x) => x !== '');
    // CF-1：确认卡编辑（删人/附言）→ payload.editedArgs 全量替换工具入参
    // （javap 实证 AguiMessageConverter：editedArgs 非空即覆盖，键须与 @ToolParam 同名）。
    // editedArgs 是整体替换——CF-1 路径必须有完整精确的原始入参做底（toolInput 缺失/
    // 不安全时不带 editedArgs，服务端按模型原始参数执行）。
    // 表单卡（formCreate）例外：五键即工具完整参数面，不依赖 toolInput 镜像做底
    // （glm53 批F 审查 P2-2：镜像缺失时卡面编辑被静默丢弃，用户改的字段没生效）
    const formCreate = approved ? edits?.formCreate : undefined;
    // R4a 表单卡（act_create_template）：与 formCreate 同模式——四键即完整参数面
    const formTemplate = approved ? edits?.formTemplate : undefined;
    const editedArgs: Record<string, unknown> | undefined = formCreate
      ? {
          mission_name: formCreate.missionName,
          // mission_type 发 number——字符串绑 @ToolParam Integer 静默 null（批W3 镜像保型教训）
          mission_type: formCreate.missionType,
          begin_time: formCreate.beginTime,
          end_time: formCreate.endTime,
          description: formCreate.description
        }
      : formTemplate
        ? {
            template_name: formTemplate.templateName,
            fields_json: formTemplate.fieldsJson,
            description: formTemplate.description,
            visibility: formTemplate.visibility
          }
        : approved && edits && turn.hitl.toolInput
          ? (() => {
              const merged: Record<string, unknown> = { ...turn.hitl.toolInput };
              if (edits.message !== undefined) {
                merged.message = edits.message;
              }
              if (edits.targetUserIds) {
                merged.target_user_ids = edits.targetUserIds.join(',');
              }
              if (edits.remark !== undefined) {
                merged.remark = edits.remark;
              }
              return merged;
            })()
          : undefined;
    // 把实际执行的参数回写到卡上——停靠区收卡后卡组件销毁，回执详情是新实例，
    // 只能靠 toolInput 还原「当时改成了什么」（否则回执只显示模型原始值，改过的附言/名单丢失）
    if (approved && editedArgs) {
      turn.hitl.toolInput = { ...(turn.hitl.toolInput ?? {}), ...editedArgs };
    }
    const resumePayload = (hitlIds.length > 0 ? hitlIds : [turn.hitl.interruptId]).map(
      (id): AguiResume =>
        id === turn.hitl!.interruptId
          ? {
              interruptId: id,
              status: approved ? 'resolved' : 'cancelled',
              ...(approved ? { payload: { approved: true, ...(editedArgs ? { editedArgs } : {}) } } : {})
            }
          : { interruptId: id, status: 'cancelled' }
    );
    const myHandle = client.startTurn(
      {
        ...input,
        resume: resumePayload
      },
      handlers(resumeTurn)
    );
    handle = myHandle;
    const result = await myHandle.done;
    if (handle === myHandle) {
      handle = null;
    }
    if (myGen !== convGen) {
      return;
    }
    resumeTurn.durMs = Date.now() - resumeTurn.startedAt;
    // 确认轮的工具结果由 onToolResult 回填到原回合步骤（被打断时步骤建在原回合）——
    // 来源条/DataCard 随答案走：把带结果的步骤并入 resume 轮（引用同对象，不双写）
    for (const s of turn.steps) {
      if (s.resultFull && !resumeTurn.steps.some((x) => x.id === s.id)) {
        resumeTurn.steps.push(s);
        resumeTurn.toolCalls += 1;
      }
    }
    if (resumeTurn.bufText) {
      history.push({ id: 'a' + seq, role: 'assistant', content: resumeTurn.bufText });
    }
    if (result === 'stopped') {
      resumeTurn.phase = 'stopped';
      clearRunProgress(resumeTurn); // 停止/断线时挂起工具进度小字清掉（三审席2 P2，同主轮）
      for (const s of [...resumeTurn.steps, ...turn.steps]) {
        if (s.status === 'run') {
          s.status = 'stopped';
        }
      }
    } else if (result === 'finished' && !['done', 'waiting', 'error', 'stopped'].includes(resumeTurn.phase)) {
      resumeTurn.phase = 'done';
      resumeTurn.streamDone = true;
      ensureTypingLoop();
    } else if (result === 'disconnected' && !resumeTurn.errorMsg) {
      resumeTurn.errorMsg = '连接已断开，执行结果未知，请到系统页面核实';
      resumeTurn.phase = 'error';
      clearRunProgress(resumeTurn);
      resumeTurn.streamDone = true; // AU-23: 同主轮口径收尾
      ensureTypingLoop();
    }
    // H2：确认轮失败（非契约类，如断网/限流）时卡回 pending 可重试——无条件置 done 会把
    // 「待确认」吞成「已确认执行」，用户以为执行了实际没有；取消路径（cancelled=true）不回弹
    if (resumeTurn.phase === 'error' && !turn.hitl.cancelled) {
      turn.hitl.cardState = 'pending';
    } else {
      turn.hitl.cardState = 'done';
      // 079：确认后点停止——执行结果未知，卡面按 stopped 标记走中性文案，不断言已完成
      turn.hitl.stopped = resumeTurn.phase === 'stopped';
    }
    // 批5 回修（审查 P2）：HITL 确认轮是写操作主路径，done 后同样拉追问——
    // 原实现只在 runTurn 主轮拉，确认轮生成的追问本会话永不显示（刷新才见）
    if (resumeTurn.phase === 'done') {
      scheduleFollowupPull(resumeTurn);
    }
    // 2026-11-11 Q3-2：确认/续跑轮同样可能零正文（内部自判，非空轮直接跳过；
    // error 轮同问，口径与 runTurn 主轮一致——框架对服务商故障只关流不出 RUN_ERROR）
    if (resumeTurn.phase === 'done' || resumeTurn.phase === 'error') {
      scheduleIssuePull(resumeTurn);
    }
    state.sending = false;
    consumeQueue(false);
  }

  /** 四处清理点（会话切换/重置）：先清队列再停回合（防 drain 定时器带进新会话） */
  /**
   * 新建会话逃生口：thread 卡死（刷新丢 pending 确认卡→「unresolved interrupts」全拒，
   * E2E 实证）时换 threadId 重开。挂起 interrupt 的服务端恢复=后端 pending 端点（P2 登记）。
   */
  function newSession(opts?: { skipStop?: boolean }) {
    resetForNewSession(opts);
    stopTypingLoop();
    state.turns = [];
    state.newbieUse = 0;
    state.autoApproved = []; // 工具级免确认积累随会话重置
    state.todoItems = []; // ZCode 对齐 Q2：新会话不带旧清单
    // 二审 P1：压缩/熔断标记绝不带进新会话（新会话=新 agent，未熔断）
    state.lastCompaction = null;
    state.lastCompactionBlocked = null;
    // autoLevel 是跨会话的全局偏好（原型口径），新会话不重置
    history.length = 0; // 历史镜像同步清空——旧会话指令带入新 thread 会幽灵重放（E2E 实证）
    rawHistory = []; // G11：更早一页的游标随会话清空
    rawHistoryConvId = null;
    state.threadId = uuid();
    if (persistKey) {
      try {
        localStorage.setItem(persistKey, state.threadId);
      } catch {
        /* 忽略 */
      }
    }
  }

  /** ZCode 对齐 Q2（批B）：打开会话恢复 TODO 清单（宿主切换 thread 时调；失败静默=空清单兜底） */
  async function loadTodo(threadId: string) {
    // k3 P1-1 回修：代数守卫（restorePendingHitl 同款）——连点/跨宿主/慢响应下，
    // A 会话的晚归响应不得把清单写进已切换的 B 会话面板（catch 清空同理只许落在同代会话）
    const myGen = convGen;
    try {
      // request 层返回整个 body（{code,msg,data}——与宿主 listMessages 同款取法）
      const body = (await getConversationTodo(threadId)) as unknown as {
        data?: Array<{ content?: unknown; status?: unknown; priority?: unknown }>;
      };
      const arr = body?.data;
      const items = (Array.isArray(arr) ? arr : [])
        .filter((it) => it && typeof it.content === 'string' && it.content)
        .map((it) => ({
          content: String(it.content),
          status: (['pending', 'in_progress', 'completed'].includes(String(it.status)) ? String(it.status) : 'pending') as
            | 'pending'
            | 'in_progress'
            | 'completed',
          priority: (['high', 'medium', 'low'].includes(String(it.priority)) ? String(it.priority) : 'medium') as 'high' | 'medium' | 'low'
        }));
      if (myGen === convGen) {
        state.todoItems = items;
      }
    } catch {
      if (myGen === convGen) {
        state.todoItems = [];
      }
    }
  }

  /** 追问定论：侧车拉取窗口走完仍无结果即定论（业务反馈批1015c Q10 删静态兜底池后，
   *  "未生成"不再显示任何灰字/通用问题——贴题追问宁缺毋滥，followupsSettled 保留给回放与测试判定） */
  function settleFollowups(turn: AssistantTurn) {
    turn.followupsSettled = true;
  }

  function resetForNewSession(opts?: { skipStop?: boolean }) {
    convGen += 1;
    // 多实例批 4：切会话/销毁时停掉旧卡的状态轮询，别让旧线程的定时器继续跑
    clearPlanPollers();
    // 三审 P2：未发出的计划决策不能跨会话残留（否则新会话第一条消息被 409）
    planDecisionNext = null;
    // 题5：续看流随会话重置断开让位（旧回合占位即将被清/换，attach 不得再写任何 turn）
    attachCtl?.abort();
    attachCtl = null;
    // k3 P1-1 回修：切会话/新会话即清任务清单——旧会话清单不得残留到新面板
    // （loadTodo 晚归响应被上面的代数守卫拦下，不会回填旧值）
    state.todoItems = [];
    // E-11（2026-11-06）：队列随会话清空是必要语义，但不能静默——用户以为那几条已发出去
    if (state.queue.length > 0) {
      toast(`已切到别的会话，${state.queue.length} 条排队消息不会发出（可在原会话里重发）`, 'info');
    }
    state.queue = [];
    state.queuePaused = false;
    state.queueEditing = null;
    preemptText = null;
    qDrained = 0;
    if (!opts?.skipStop) {
      stop(false);
    }
    // 旧回合收尾已被代数守卫拦下（不再复位 sending）——重置即复位，UI 不停留发送态
    state.sending = false;
    // B2：切会话/新会话/重建都清 opening，避免残留加载态把新会话输入框锁死
    state.opening = false;
    // 幂等标记随重置清位：下一轮 runTurn / resolveHitl 开始时会重新置 false
    wasStopped = false;
    state.curConvArchived = false;
    state.draftMode = true;
    state.draftCreated = false;
    // Q8：编辑态只属于当时那个会话——切走 / 新会话即退出；进入编辑时暂存的草稿由输入框按原会话还原（见 Composer 编辑缓冲）
    state.editing = null;
  }

  /** 三档自主权切换（批I-2 原型 autoPop）：切档即重置同类积累（原型 autoDid=false 同义） */
  function setAutoLevel(lv: AssistantState['autoLevel']) {
    state.autoLevel = lv;
    state.autoApproved = [];
    persistAutoLevel();
  }

  /** 档位持久化（Q9）：切档与「记住我的选择」隐式降档都落盘 */
  function persistAutoLevel() {
    if (!persistKey) {
      return;
    }
    try {
      localStorage.setItem(persistKey.replace(':thread:', ':autoLevel:'), state.autoLevel);
    } catch {
      /* 存储不可用忽略 */
    }
  }

  /** T-2(1008 拍板B)：思考过程总显示开关——落偏好 + 即时生效（现存回合的思考块随 watch 联动展开/收起） */
  function setThinkShow(v: boolean) {
    state.showThink = v;
    if (persistKey) {
      try {
        localStorage.setItem(persistKey.replace(':thread:', ':thinkShow:'), v ? '1' : '0');
      } catch {
        /* 存储不可用忽略 */
      }
    }
  }

  /**
   * 分支（原型 branchHere）：从某回合切新会话——原会话在库里原样保留（新 threadId 不动它），
   * 前文完整带过来（只读回放到该回合+history 镜像同步，下轮模型有上下文）。
   */
  function branchFrom(turn: AssistantTurn) {
    const idx = state.turns.indexOf(turn);
    if (idx < 0) {
      return;
    }
    const msgs: Array<{ role: string; content: string }> = [];
    for (let i = 0; i <= idx; i++) {
      const t = state.turns[i];
      msgs.push({ role: 'user', content: t.question });
      if (t.bufText && !t.hitl) {
        msgs.push({ role: 'assistant', content: t.bufText });
      }
    }
    newSession();
    rebuildFromHistory(msgs);
    toast('已从这里分支——原会话保留，前文我记住了', 'ok');
  }

  /**
   * E5 会话重建：按后端消息回放只读回合 + history 镜像同步（供下轮 AGUI 全量重传）。
   *
   * <p>批J-4：assistant 消息带 toolSteps（enricher 落库的工具步骤 JSON）时恢复
   * turn.steps 与 toolCalls——历史回合 stat 不再「0/1 未调用工具」；resultFull
   * 持久化侧不落库（体积/PII 面），回放后业务卡不重渲染，属已知边界。</p>
   *
   * <p>threadId 同步（glm53 审查 P1-4）：切换到另一条会话时必须连同换 threadId 并重写持久键，
   * 否则恢复的是新会话内容、发送仍落旧 thread——消息写串会话。</p>
   */
  /** 批5 Q7-3：done 回合延时拉取追问建议；侧车写库普遍比 done+3.5s 慢（E2E 实测差 2s），
   * 一次拉取常拿空 → 3.5s/9s/18s 三次递进重试，拉到即停。
   * 七席审查 P1 回修——结构判定替代活性 phase 判定：
   * ①stillMine=本回合仍是 turns 尾巴且处终态——重连把 phase 翻 error 不再断链（生成结果白丢）；
   * ②用户重发/切会话后本回合不再是尾巴 → 在途回调全废（防旧回合错挂新回合的追问），
   * 顺带涵盖 convGen 守卫语义（切会话重建 turns，旧 turn 必非尾巴）。 */
  function scheduleFollowupPull(turn: AssistantTurn) {
    const tid = state.threadId;
    if (!tid || tid.length <= 8) {
      return;
    }
    const stillMine = () => state.turns[state.turns.length - 1] === turn && ['done', 'error', 'stopped'].includes(turn.phase);
    const done = () => !stillMine() || !!turn.followups?.length;
    // 稳流① Q8①：聚焦/回页即拉（90s 窗口内切回来不等下一个轮询间隔）；声明前置供 pull 引用
    const detachFocusPull = () => {
      if (typeof globalThis.removeEventListener === 'function') {
        globalThis.removeEventListener('focus', onFocusPull);
        globalThis.removeEventListener('visibilitychange', onFocusPull);
      }
    };
    /** 单次拉取：onEmpty=空结果继续策略；onFail=请求失败收尾策略；均由调用方按轮次给 */
    const pull = (onEmpty?: () => void, onFail?: () => void) => {
      // 全防御：同步抛（测试环境无 request）与异步 rejection 都不得逃逸——
      // 假定时器场景一个抛错会打断同批 timer 队列（队列补发实测被打断的教训）
      try {
        getFollowups(tid)
          .then((res) => {
            if (done()) {
              detachFocusPull();
              return;
            }
            // request 层返回整个 body（{code,msg,data}——getConversationTodo 同款取法）
            const items = (res as unknown as { data?: { followups?: string[] } })?.data?.followups;
            if (Array.isArray(items) && items.length > 0) {
              turn.followups = items.filter((x) => typeof x === 'string').slice(0, 3);
              detachFocusPull();
              return;
            }
            onEmpty?.();
          })
          .catch(() => onFail?.());
      } catch {
        onFail?.();
      }
    };
    const attempt = (idx: number) => {
      // globalThis 而非 window：vitest 是 node 环境（queue 用例实锤 window 引用同步抛）
      globalThis.setTimeout(() => {
        if (done()) {
          detachFocusPull();
          return;
        }
        // 侧车尚未写完（常见）或模型输出不合规（少数）：空结果还有额度就再等一轮；
        // 最后一轮仍空 → 定论"未生成"，灰字标注才允许显示，不再糊弄；
        // 请求失败=静默停轮（回退静态池，最后一次失败也不再试）——attempt 语义与旧版逐字对齐
        const last = idx + 1 >= FOLLOWUP_PULL_DELAYS.length;
        const settleIfEmpty = () => {
          if (!turn.followups?.length) {
            settleFollowups(turn);
          }
          detachFocusPull();
        };
        pull(
          () => (last ? settleIfEmpty() : attempt(idx + 1)),
          () => (last ? settleIfEmpty() : undefined)
        );
      }, FOLLOWUP_PULL_DELAYS[idx]);
    };
    const onFocusPull = () => {
      if (done() || turn.followupsSettled) {
        detachFocusPull();
        return;
      }
      // 拉到即写；空/失败不打断 attempt 序列自己的收尾节奏
      pull();
    };
    if (typeof globalThis.addEventListener === 'function') {
      globalThis.addEventListener('focus', onFocusPull);
      globalThis.addEventListener('visibilitychange', onFocusPull);
    }
    attempt(0);
  }

  /**
   * 2026-11-11 拍板 Q3-2：空回答轮的问题行拉取——done 且零正文零工具时按 runId 问
   * 服务端「这轮为什么没回答」，拿到原因码/原文写回回合。终态写赢后异步落行（终态
   * 回写 + issue insert 两次 DB 往返），1.5s 首拉通常已可见；三轮兜底后放弃（回放
   * 时仍会经会话问题行还原，不丢）。竞态防护沿用 scheduleFollowupPull 的 stillMine。
   */
  function scheduleIssuePull(turn: AssistantTurn) {
    const runId = turn.runId;
    if (!runId) {
      return;
    }
    const stillMine = () => state.turns[state.turns.length - 1] === turn && ['done', 'error', 'stopped'].includes(turn.phase);
    const needIssue = () =>
      stillMine() &&
      !turn.bufText &&
      !turn.answerHtml &&
      turn.steps.length === 0 &&
      (!turn.issueCode || (turn.issueCode === 'quota_daily' && !turn.issueDetail));
    const attemptIssue = (idx: number) => {
      globalThis.setTimeout(() => {
        if (!needIssue()) {
          return;
        }
        try {
          getRunIssue(runId)
            .then((res) => {
              const row = (res as unknown as { data?: AssistantRunIssue | null })?.data;
              if (row && stillMine()) {
                if (!turn.issueCode) {
                  turn.issueCode = row.code;
                  turn.issueDetail = row.detail ?? null;
                  if (row.code === 'rate' && !turn.rateLimited && !turn.retryAfterAt) {
                    // 2026-12-31 Q4：框架吞掉普通 429 时前端只收到断流+问题行，按原 60 秒兜底
                    // 补回限流等待态（倒计时不自动重发，等完由用户点「再问一次」）
                    turn.rateLimited = true;
                    turn.retryAfterAt = Date.now() + 60_000;
                    turn.errorMsg = ASSISTANT_ISSUE_COPY.rate.text;
                  }
                } else if (turn.issueCode === 'quota_daily' && !turn.issueDetail && row.code === 'quota_daily') {
                  turn.issueDetail = row.detail ?? null;
                }
              }
            })
            .catch(() => {
              /* 静默：回放路径仍会经会话问题行还原 */
            });
        } catch {
          /* 测试环境无 request：静默 */
        }
        if (idx + 1 < ISSUE_PULL_DELAYS.length) {
          attemptIssue(idx + 1);
        }
      }, ISSUE_PULL_DELAYS[idx]);
    };
    attemptIssue(0);
  }

  /** G11（2026-12-01 查漏板）：最近一次回放用的原始消息页——「加载更早」按它最早一条 id
   *  向前翻，并把更早一页并到前面整体重放。只存只读副本，live 回合不写它。 */
  type HistoryMsg = {
    id?: number | string;
    role: string;
    content: string;
    totalTokens?: number;
    toolSteps?: string | null;
    followupSuggestions?: string | null;
    endReason?: string | null;
    createTime?: string | null;
    model?: string | null;
  };
  let rawHistory: HistoryMsg[] = [];
  /** G11（2026-12-01 多审 P2）：rawHistory 属于哪个会话——抽屉与工作台共用单例，
   *  游标必须按会话核对；不核会把 A 会话的游标拿去翻 B 会话（翻出错会话的更早消息）。 */
  let rawHistoryConvId: string | null = null;

  /** Q9-19：历史消息 createTime（后端 GMT+8 墙上时间字符串）→ 毫秒；缺失 / 解析失败返回 0（不冒充打开页面的时刻） */
  function parseHistoryTime(raw?: string | null): number {
    if (!raw || typeof raw !== 'string') {
      return 0;
    }
    const s = raw.trim();
    if (!s) {
      return 0;
    }
    const t = Date.parse(s.includes('T') ? s : s.replace(' ', 'T'));
    return Number.isFinite(t) ? t : 0;
  }

  function rebuildFromHistory(
    messages: Array<{
      id?: number | string;
      role: string;
      content: string;
      totalTokens?: number;
      toolSteps?: string | null;
      followupSuggestions?: string | null;
      endReason?: string | null;
      createTime?: string | null;
      model?: string | null;
    }>,
    threadId?: string,
    issues?: AssistantRunIssue[],
    convId?: string | null
  ) {
    rawHistory = [...messages];
    rawHistoryConvId = convId ?? null;
    // 先按新会话收敛（批H P1-3）：清队列+代数递增（在途回合收尾作废）+sending 复位
    // （stop 的 abort settle 可能滞后数秒——重建的是只读视图，UI 不应停留在旧回合的发送态）
    resetForNewSession();
    // 打开的是真实会话（含空会话）：草稿态结束，草稿作用域切到 threadId
    state.draftMode = false;
    state.draftCreated = false;
    if (threadId && threadId.length > 8) {
      state.threadId = threadId;
      if (persistKey) {
        try {
          localStorage.setItem(persistKey, threadId);
        } catch {
          /* 存储不可用忽略 */
        }
      }
    }
    state.turns = [];
    history.length = 0;
    let cur: AssistantTurn | null = null;
    // 问题行挂靠表：messageId → 行（后端落问题时锚定该轮 user 消息行 id）
    const issueMap = new Map<string, AssistantRunIssue>(
      (issues ?? []).filter((i) => i.messageId !== null && i.messageId !== undefined).map((i) => [String(i.messageId), i]));
    // 批17 Q2：role=system 的压缩标记行——挂到下一个回合（compactedBefore 上方渲染分隔条）；
    // 若其后暂无新回合则挂在 state.lastCompaction（尾部悬挂分隔条）。content 形如
    // {"type":"compaction","beforeTokens":N,"afterTokens":N}；解析失败静默忽略（非压缩 system 行）。
    // 批A 回修（三审 P1）：{"type":"compaction_blocked","reason":…} 同机制挂警示条——
    // 熔断后用户必须能看到「自动压缩已暂停」，否则上下文悄悄失控只剩莫名报错
    let pendingCompaction: { beforeTokens?: number | null; afterTokens?: number | null } | null = null;
    let pendingBlocked: { reason?: string } | null = null;
    state.lastCompaction = null;
    state.lastCompactionBlocked = null;
    for (const m of messages) {
      const content = m.content ?? '';
      if (m.role === 'system') {
        try {
          const parsed = JSON.parse(content) as { type?: string; beforeTokens?: number | null; afterTokens?: number | null; reason?: string };
          if (parsed?.type === 'compaction') {
            pendingCompaction = { beforeTokens: parsed.beforeTokens ?? null, afterTokens: parsed.afterTokens ?? null };
          } else if (parsed?.type === 'compaction_blocked' || parsed?.type === 'compaction_failed') {
            // 二审 P2：compaction_failed=单次没压成（未熔断）；compaction_blocked=已熔断停手
            pendingBlocked = { reason: parsed.type === 'compaction_failed' ? 'summary_failed_once' : parsed.reason };
          }
        } catch {
          /* 非压缩标记的 system 行忽略 */
        }
      } else if (m.role === 'user') {
        cur = reactive<AssistantTurn>(emptyTurn(content));
        cur.phase = 'done';
        cur.bufText = '';
        cur.msgId = m.id ?? null;
        // Q9-19：历史回合时间取消息行 createTime（缺省 0 不显示，不拿打开页面的时刻冒充）
        cur.startedAt = parseHistoryTime(m.createTime);
        // 2026-11-11 拍板 Q3-2：问题行按 messageId 挂回本回合——刷新/换设备后
        // 「这轮为什么没回答」与活体同一句话（空回合 endReason 恒空，此前无从还原）
        const iss = issueMap.get(String(m.id ?? ''));
        if (iss) {
          cur.issueCode = iss.code;
          cur.issueDetail = iss.detail ?? null;
        }
        if (pendingCompaction) {
          cur.compactedBefore = pendingCompaction;
          pendingCompaction = null;
        }
        if (pendingBlocked) {
          cur.compactionBlockedBefore = pendingBlocked;
          pendingBlocked = null;
        }
        state.turns.push(cur);
        history.push({ id: 'hu' + history.length, role: 'user', content });
      } else if (m.role === 'assistant' && cur) {
        // N-05（业务批4 回修）：连续 assistant 行（侧车分段落库/停顿续写）不再互相覆盖——
        // 追加合并（\n\n 分段），shownLen/answerHtml 按合并后重算；首行走原路径
        cur.bufText = cur.bufText ? cur.bufText + '\n\n' + content : content;
        cur.shownLen = cur.bufText.length;
        cur.streamDone = true;
        // Q9-13 / Q9-19：历史行带模型名与时间（模型切换分隔线 / 时间分档的数据源）
        if (m.model) {
          cur.model = m.model;
        }
        if (!cur.startedAt) {
          cur.startedAt = parseHistoryTime(m.createTime);
        }
        // 批6-#2：中断回答可判（end_reason=partial/truncated）——徽标+不再假装完整答案
        cur.interrupted = cur.interrupted || m.endReason === 'partial' || m.endReason === 'truncated';
        // m3 P0-1 回修：渲染合并后全文——首条 message 时 renderMd(content) 与 bufText 等价，
        // 第二条起若只渲 content 会把首段回答从气泡里无声吃掉
        cur.answerHtml = renderAnswer(cur.bufText);
        cur.durMs = 0;
        const { steps, thinks, textMark } = parsePersistedTurnSteps(m.toolSteps);
        // Q1-1：存档带正文位置（textMark=该段正文起始 seq）→ 记一段；老数据无 textMark 不拆段，
        // 渲染层按单段正文排最后兜底（不猜、不补）。
        // 同一回合混着旧行（无 textMark）与新行（有 textMark）时旧行正文不能丢：
        // 旧行记成兜底段（seq=最大排最后），回合里全是旧行时下面统一清空走聚合兜底。
        if (content) {
          if (textMark !== null) {
            cur.textSegs.push({ id: 'htx' + ++seq, text: content, seq: textMark, done: true });
          } else {
            cur.textSegs.push({ id: 'htx' + ++seq, text: content, seq: LEGACY_TEXT_SEQ, done: true });
          }
        }
        // m3 P1-4 回修：段/步合并而非覆盖（seq=后端同 thread 单调计数器，跨消息不回卷不碰撞），
        // 覆盖会让首段的思考段与工具步在重建视图里丢失
        cur.steps = [...cur.steps, ...steps];
        cur.toolCalls = cur.steps.length;
        // 批5 Q7-3：LLM 追问建议随历史回放（脏数据忽略回退静态池）
        if (m.followupSuggestions) {
          try {
            const arr = JSON.parse(m.followupSuggestions);
            if (Array.isArray(arr) && arr.length > 0) {
              cur.followups = arr.filter((x) => typeof x === 'string').slice(0, 3);
            }
          } catch {
            /* 回退静态池 */
          }
        }
        // Q5-A：思考段随回放恢复（seq 与 steps 同计数器，时间线交错）；总耗时=各段和
        // （m3 P1-4/P2-3 回修：思考段合并累加不覆盖、总耗时=各段和；镜像推合并后全文，
        // 否则第二段覆盖首段思考、下一轮 AGUI 重传缺首段上下文）
        cur.thinkSegs = [...cur.thinkSegs, ...thinks];
        cur.thinkDurMs = cur.thinkDurMs + thinks.reduce((sum, s) => sum + (s.durMs || 0), 0);
        history.push({ id: 'ha' + history.length, role: 'assistant', content: cur.bufText });
      }
    }
    // 批17 Q2：循环结束时仍挂着的压缩标记=system 行之后还没有新回合——尾部悬挂渲染
    if (pendingCompaction) {
      state.lastCompaction = pendingCompaction;
    }
    if (pendingBlocked) {
      state.lastCompactionBlocked = pendingBlocked;
    }
    // 整轮全是旧行（无一段带 textMark）：清空分段，保持老数据走聚合 answerHtml 单段兜底
    for (const t of state.turns) {
      if (t.textSegs.length > 0 && t.textSegs.every((s) => s.seq === LEGACY_TEXT_SEQ)) {
        t.textSegs = [];
      }
    }
    state.newbieUse = state.turns.length;
    // 须知同意是粘性的（AU-16）：空会话重建（保 threadId 首发落原行）不得把已同意用户打回首见门
    state.gateDone = state.gateDone || state.turns.length > 0;
    // 二站-B（C2，2026-10-07）：换设备/刷新后确认卡随会话内存态丢失——查悬挂缓存
    // （与框架 pending 同寿）重建尾部回合的确认卡；分支场景查新 threadId 天然为空。
    // 未显式传 threadId（抽屉重开恢复）时用 persistKey 已还原的 state.threadId
    const restoreTid = threadId && threadId.length > 8 ? threadId : state.threadId;
    if (restoreTid && restoreTid.length > 8) {
      void restorePendingHitl(restoreTid);
      // Q4 甲：反问卡刷新续走——查 pending 补卡/续时，不再依赖重放旧帧
      void restorePendingAskUser(restoreTid);
    }
  }

  /** G11（2026-12-01 查漏板）：当前历史镜像里最早一条消息的 id——「加载更早」的游标。
   *  原样返回：后端 Long 经 BigNumberSerializer 是字符串，雪花 id 超出 JS 安全整数，
   *  一旦 Number() 会丢精度（活体实测 9000000000000000151 → 9000000000000000000，
   *  游标指到全部消息之前，翻页永远空）。无历史 / 没有 id（历史回放前）→ null。
   *  convId 传入时必须与 rawHistory 所属会话一致，否则 null（多审 P2：跨宿主串游标）。 */
  function earliestHistoryId(convId?: string | null): number | string | null {
    if (convId !== undefined && convId !== null && rawHistoryConvId !== null && rawHistoryConvId !== convId) {
      return null;
    }
    const id = rawHistory[0]?.id;
    if (id === undefined || id === null || id === '') {
      return null;
    }
    return id;
  }

  /** G11：把更早一页并到历史镜像前部并整体重放（宿主「加载更早的消息」调）。
   *  issues 传原会话问题行——已挂的「为什么没回答」不能因为翻页丢。 */
  function prependEarlierHistory(older: HistoryMsg[], issues?: AssistantRunIssue[]) {
    if (older.length === 0) {
      return;
    }
    // 2026-12-02 多审（dsflash P2）：rebuildFromHistory 会复位「已归档」标记并清空待办清单——
    // 同会话往前翻一页不该把这两样弄丢，重放后按原值补回并重拉清单
    const archived = state.curConvArchived;
    const tid = state.threadId;
    rawHistory = [...older, ...rawHistory];
    rebuildFromHistory(rawHistory, tid, issues, rawHistoryConvId);
    state.curConvArchived = archived;
    if (tid) {
      void loadTodo(tid);
    }
  }

  /**
   * Q4 甲：刷新后补反问卡——查后端当前队首卡（带绝对到期时刻/停表状态），
   * 补到尾部回合；已有同 id 卡则只更新时长，避免重复插卡。
   */
  async function restorePendingAskUser(threadId: string) {
    const myGen = convGen;
    try {
      const raw = (await getPendingAskUser(threadId)) as unknown as
        | { data?: import('@/api/smartdock/assistant').AssistantAskUserCard | null }
        | import('@/api/smartdock/assistant').AssistantAskUserCard
        | null;
      const card = raw && typeof raw === 'object' && 'data' in raw
        ? (raw as { data?: import('@/api/smartdock/assistant').AssistantAskUserCard | null }).data
        : (raw as import('@/api/smartdock/assistant').AssistantAskUserCard | null);
      if (!card || !card.id || myGen !== convGen) {
        return;
      }
      const last = state.turns[state.turns.length - 1];
      if (!last) {
        return;
      }
      const existing = last.askUsers.find((c) => c.id === card.id);
      if (existing) {
        Object.assign(existing, card);
        return;
      }
      last.askUsers.push(card);
    } catch (e) {
      // 无卡/409/网络异常都按「没有待答反问」处理，不阻塞历史回放
      const code = (e as { code?: number })?.code;
      if (code) {
        console.warn(`[assistant] 待答反问探测被拒(code=${code})，按无卡继续回放`);
      }
    }
  }

  /**
   * 二站-B 悬挂卡重建：尾部 user 回合（无 assistant 跟随=悬挂轮）恢复 turn.hitl
   * 待确认态。resume 契约照旧走 resolveHitl（interruptId=复合键集合全等）；
   * argsJson 截断非法 JSON 时不带编辑底（服务端按模型原始参数执行）。
   */
  async function restorePendingHitl(threadId: string) {
    // H4：代数必须在 await 之前捕获——旧位置在 await 之后取恒等于当前值，
    // 后续比对永假=守卫失效（会话切换期间恢复的卡会挂到新会话头上）
    const myGen = convGen;
    try {
      // request 拦截器成功路径返回 R 包装——data ?? 本体双兼容（Composer 同款口径）
      const raw = (await getPendingHitl(threadId)) as unknown as { data?: unknown };
      const items = (Array.isArray(raw?.data) ? raw.data : raw) as PendingHitlItem[];
      if (!Array.isArray(items) || items.length === 0) {
        return;
      }
      const last = state.turns[state.turns.length - 1];
      // 悬挂缓存有卡=thread 末态即悬挂（后续新消息会被 resume must-cover 拒），
      // 尾部 turn 就是卡归属轮——ACT 类卡常先流名单文本再挂（bufText 非空不排除）；
      // 已有卡/无回合才跳过
      if (!last || last.hitl) {
        return;
      }
      if (myGen !== convGen) {
        return;
      }
      let toolInput: Record<string, unknown> | undefined;
      try {
        const parsed = items[0].argsJson ? (JSON.parse(items[0].argsJson) as unknown) : null;
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          toolInput = parsed as Record<string, unknown>;
        }
      } catch {
        /* args 超 400 截断非合法 JSON：不带编辑底 */
      }
      last.hitl = {
        interruptId: items[0].interruptId,
        pendingIds: items.map((i) => i.interruptId).filter(Boolean),
        toolName: items[0].toolName || undefined,
        toolInput,
        reason: items[0].reason,
        cardState: 'pending'
      };
      last.phase = 'waiting';
    } catch (e) {
      // AU-41(1008)：403=他人确认卡/越权探测（BusinessError.code），与"无挂起卡"（空数组静默）
      // 必须可区分——不判码会被当成无卡继续走，排错时两态无法分辨；记 warn 不阻塞回放
      const code = (e as { code?: number })?.code;
      if (code) {
        console.warn(`[assistant] 挂起确认探测被拒(code=${code})，按无卡继续回放`);
      }
    }
  }

  /**
   * AU-35(1008 拍板A)：错误卡「恢复挂起的确认」——LangGraph 同款 re-surface 模式。
   * 复用悬挂缓存 peek（restorePendingHitl）把挂着的确认卡拉回当前错误回合重建；
   * 成功=错误卡撤下转等待确认（会话不废）；无可恢复=提示走「新建会话」兜底。
   */
  async function recoverInterrupt(): Promise<void> {
    const turn = cur();
    if (!turn || !state.threadId || state.sending) {
      return;
    }
    const before = turn.hitl;
    await restorePendingHitl(state.threadId);
    if (turn.hitl && turn.hitl !== before) {
      turn.errorMsg = '';
      turn.errorCode = '';
      turn.errorDetail = '';
      turn.phase = 'waiting';
      toast('已恢复挂起的确认，接着答就行', 'ok');
    } else if (!turn.hitl) {
      toast('没有找到可恢复的确认——请用「新建会话」重新开始', 'err');
    }
  }

  /**
   * S-38 硬销毁（登出/换人）：断流+清定时器+清回合。
   * 单例模式下抽屉关闭【不】调它——收起面板回答照常在后台收敛，重开即续（原型 stash 语义）。
   */
  function dispose() {
    resetForNewSession();
    stopTypingLoop();
    state.turns = [];
    rawHistory = [];
    rawHistoryConvId = null;
  }

  /**
   * 切单位（2026-12-01 查漏板 G5）：页面数据全换成新单位了，助手缓存还按「谁在用」存着——
   * 不重置的话抽屉里仍是上一个单位的会话，下一条消息却已带新单位。停掉在途轮并开新会话
   * （threadId 换新、回合/历史/队列清空）；抽屉宿主监听同一事件把自己收起。
   */
  function resetForTenantChange() {
    // 2026-12-02 多审（glm54/dspro P2）：不再先显式 stop(true)——newSession→resetForNewSession
    // 内部就会 stop(false)，两次调用会打两次停止请求（且都读旧 threadId，第二次纯属浪费）。
    newSession();
  }

  /**
   * 作用域/身份切换（Q2/Q3/Q7）：取消旧在途、清旧作用域内存态（convGen 递增让迟到回调作废），
   * 切到新 tenantId:userId:scope 持久化格并恢复该格 threadId / 须知门 / 自主权档 / 过程显示。
   * 同一格重复调用无副作用；不删除旧格缓存与服务端数据。
   */
  function applyScopeChange(nextIdentityInput?: IdentityInput, nextScopeInput?: ScopeKey) {
    const nextIdentity = resolveStoreIdentity(nextIdentityInput);
    const nextScope = nextScopeInput ?? getActiveScope();
    const nextPersistKey = scopedAssistantKey('thread', nextIdentity, nextScope);
    if (scopedMode && nextPersistKey === persistKey && nextScope === currentScope) {
      return;
    }
    if (handle) {
      try {
        handle.stop();
      } catch {
        /* 已收口 */
      }
      handle = null;
    }
    attachCtl?.abort();
    attachCtl = null;
    resetForNewSession({ skipStop: true });
    stopTypingLoop();
    state.turns = [];
    history.length = 0;
    rawHistory = [];
    rawHistoryConvId = null;
    state.newbieUse = 0;
    state.autoApproved = [];
    state.gatePendQ = '';
    state.banner = '';
    state.lastCompaction = null;
    state.lastCompactionBlocked = null;
    fullAccessConfirmedForRun = false;

    currentIdentity = nextIdentity;
    currentScope = nextScope;
    scopedMode = true;
    persistKey = nextPersistKey;
    prefs = getAgentPrefs(currentIdentity, currentScope);
    const saved = safeGet(persistKey);
    state.threadId = saved && saved.length > 8 ? saved : uuid();
    try {
      localStorage.setItem(persistKey, state.threadId);
    } catch {
      /* 存储不可用忽略 */
    }
    state.gateDone = safeGet(persistKey.replace(':thread:', ':gateOk:')) === '1';
    state.autoLevel = mapAutoLevel(safeGet(persistKey.replace(':thread:', ':autoLevel:')));
    state.showThink = safeGet(persistKey.replace(':thread:', ':thinkShow:')) === '1';
  }

  return {
    state,
    /** Q10-06：刷新初始化时 threadId 是否来自持久化（工作台据此处理首屏 50 条外恢复） */
    restoredFromStorage,
    cur,
    send,
    stop,
    attachRunning,
    resumeStreamingPlaceholder,
    removeElicitationCard,
    finishAskUserCard,
    /** 三批④：全自动完成卡撤回（TurnBlock 撤回按钮经 getAssistant 单例自治直达） */
    revokeAutoDone,
    resumeSay,
    resolveHitl,
    setAutoLevel,
    /** 题8（三席回修）：宿主计划卡动作时上报，下一次请求带 planDecision 解闸 */
    notePlanDecision,
    /** 2026-11-02 停靠区：「改一下」带本卡 planId 发一句反馈，不再回填整份计划 */
    notePlanAdjust,
    /** ②（2026-10-31）：宿主取消计划卡时当场清服务端闸（失败静默，planDecision 仍兜底） */
    cancelPlanOnServer,
    queueEdit,
    queueEditSubmit,
    queueEditCancel,
    queueMove,
    queueGo,
    queueDrop,
    queueResume,
    gateOk,
    rebuildFromHistory,
    /** G11：更早一页游标 + 前插重放（宿主「加载更早的消息」） */
    earliestHistoryId,
    prependEarlierHistory,
    /** G11（2026-12-02 多审）：翻页会丢的内存态——待回答计划卡 / 已点但还没发出的决策 */
    hasVolatilePlanState,
    recoverInterrupt,
    setThinkShow,
    newSession,
    loadTodo,
    /** Q8 消息编辑：进入 / 取消 / 提交（见各函数注释） */
    beginEdit,
    cancelEdit,
    submitEdit,
    branchFrom,
    resetForNewSession,
    dispose,
    resetForTenantChange,
    applyScopeChange,
    /** 单例多宿主切换：bind 压栈生效（当前可见宿主接管草稿/toast/鉴权回调） */
    bind: (b: AssistantBindings) => {
      bindStack.push(b);
      applyBindTop();
    },
    /** bind 的逆操作（组件卸载时调）：按身份弹（宿主持有 bind 时的引用传回），
     * 不匹配的卸载序不再误弹别人的绑定（会话页先卸载时旧盲 pop 会把还开着的抽屉弹掉）；
     * 不传参数=弹栈顶（兜底兼容） */
    unbind: (b?: AssistantBindings) => {
      if (b) {
        const i = bindStack.lastIndexOf(b);
        if (i >= 0) {
          bindStack.splice(i, 1);
        }
      } else {
        bindStack.pop();
      }
      applyBindTop();
    },
    /** 测试/重建用：历史镜像 */
    historyRef: history
  };
}

/**
 * 单例池（PROTO PARITY 批A0）：抽屉/全屏覆盖层/会话页三宿主共享同一会话状态机。
 * 按 userId 缓存；disposeAssistant=登出硬销毁。工厂函数 useAssistant 保持可独立实例化（测试用）。
 */
const assistantPool = new Map<string, ReturnType<typeof useAssistant>>();

/** 切单位广播只绑一次（2026-12-01 查漏板 G5）：池里所有实例一起重置。
 *  只在本模块的池入口绑定，直接 useAssistant() 的测试实例不碰 window。 */
let tenantListenerBound = false;
function bindTenantResetListener() {
  if (tenantListenerBound || typeof window === 'undefined') {
    return;
  }
  tenantListenerBound = true;
  window.addEventListener('tenant-changed', () => {
    assistantPool.forEach((a) => a.resetForTenantChange());
  });
}

/** 作用域切换广播：同用户实例原地切格重载；登出/换账号销毁旧实例（下次按新身份创建） */
let poolScopeListenerBound = false;
function bindPoolScopeListener() {
  if (poolScopeListenerBound) {
    return;
  }
  poolScopeListenerBound = true;
  subscribeScopeChange((ev) => {
    for (const [key, a] of [...assistantPool]) {
      if (ev.reason === 'reset' || (ev.identity.userId && ev.identity.userId !== key)) {
        a.dispose();
        assistantPool.delete(key);
      } else {
        a.applyScopeChange(ev.identity, ev.to);
      }
    }
  });
}

export function getAssistant(userId: string | number | Partial<ScopeIdentity>): ReturnType<typeof useAssistant> {
  const active = getActiveIdentity();
  const obj = typeof userId === 'object' && userId !== null ? userId : null;
  const uid = obj ? String(obj.userId ?? '') : String(userId ?? '');
  const key = uid || active.userId || '0';
  const tenantId = obj ? String(obj.tenantId ?? active.tenantId ?? '') : active.tenantId;
  let a = assistantPool.get(key);
  if (!a) {
    a = useAssistant({ identity: { tenantId, userId: key }, scope: getActiveScope() });
    assistantPool.set(key, a);
  } else {
    a.applyScopeChange({ tenantId: tenantId || active.tenantId || '', userId: key }, getActiveScope());
  }
  bindTenantResetListener();
  bindPoolScopeListener();
  return a;
}

export function disposeAssistant(userId: string | number) {
  const key = String(userId ?? '0');
  assistantPool.get(key)?.dispose();
  assistantPool.delete(key);
}
