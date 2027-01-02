/**
 * 助手 REST 端点封装（批E Task E1）——批G 三控制器对照：
 * AssistantStatusController / AssistantConversationController / AssistantFeedbackController。
 * 全部走 utils/request.ts（鉴权/防重/错误 toast 统一）。
 */
import request, { download } from '@/utils/request';
import { threadHeaders } from './threadHeaders';

/** 悬浮球出现条件+今日概况数据源（G1 status 端点；灰球=enabled 无模型） */
export interface AssistantStatus {
  /** 快刀批 Q6：助手对外称呼（租户可改；后端两级默认合并后必有值）——nameState 全局态数据源 */
  name?: string;
  enabled: boolean;
  /** 有启用 CHAT 模型=true / 确实没有=false / 后端探测失败=null（前端归 unknown，不冒充「没模型」） */
  modelConfigured?: boolean | null;
  degraded: boolean;
  /** 平台转向 §3.4.5：账户与账单模块关着 = false（用量照记、不扣费；计费类限额不生效，联网日限额仍生效；旧后端不下发按开着算） */
  billingEnabled?: boolean;
  /** credits=积分订阅 / wallet=钱包按量（计费关闭时后端仍按 wallet 下发，显示要先看 billingEnabled） */
  billingMode?: 'credits' | 'wallet';
  dailyRoundLimitPerUser: number;
  dailyBudgetAmount: string;
  turnsUsedToday: number;
  remainingTurnsToday: number;
  /** 当前用户被管理员暂停助手（与租户级 enabled 独立的字段；工作台发送闸要看它） */
  quotaDisabled?: boolean;
  /** 批B B2：带 threadId 时返回——该会话末次模型调用 tokens（上下文环分子；null=空态） */
  contextTokens?: number | null;
  /** WP-F（2026-12-19）：联网搜索用量与限额（/assistant/status 返回；0=未开放，-1=不限；
   *  回合/会话/缓存常量字段由 WP-C 补，旧后端缺省=undefined 不误报） */
  websearchUsedToday?: number;
  websearchLimit?: number;
  websearchTurnLimit?: number;
  websearchSessionLimit?: number;
  websearchCacheMinutes?: number;
  websearchSessionUsed?: number;
}

export interface AssistantConversation {
  id: number | string;
  threadId: string;
  /** 迁移 2026-10-30_assistant_title_fragment_cleanup.sql 会把历史残片标题置 NULL，读取方须兜底 */
  title: string | null;
  lastMessageTime: string;
  status: string;
  /** Q4（业务批4）：后端瞬态回填——该会话有 RUNNING 中的 run（刷新后列表仍可标"正在回答…"） */
  running?: boolean;
  /** 项目任务标记（历史字段名 folder_task；图标接线板 Q1补-1，2026-12-18 起用，项目工作区 2026-12-20 起等同「项目任务」）：
   *  '1'=项目里的任务（挂了项目的都算：上传文件夹新建项目时建的那条任务、项目里新建的任务、项目里第一次发消息落的会话行），'0'/缺省=普通会话 */
  folderTask?: string;
  /** 项目工作区（2026-12-20 契约 §3.8）：所属项目 id；null/缺省=普通任务 */
  folderId?: number | string | null;
  /** 专家模式一期（2026-12-21）：会话首条消息绑定的专家 id；null/缺省=未绑定专家的普通会话。
   *  列表 / by-thread 都带；后端实体 Long，超过 JS 安全整数时按字符串处理，比较用 String() 归一 */
  expertId?: number | string | null;
  /** 专家团（第三期，2026-12-24 契约 §6.3）：会话首条消息绑定的专家团 id；null/缺省=未绑定团的普通会话。
   *  列表 / by-thread 都带；Long 按字符串处理，比较用 String() 归一 */
  teamId?: number | string | null;
  /** 最新 run 派生状态（RUNNING / SUCCESS / FAILED / null=无 run 记录）；与 running 同源 */
  lastRunStatus?: 'RUNNING' | 'SUCCESS' | 'FAILED' | null;
  /** Q6（2026-12-27）：归档时间（归档时写入；存量归档行回填 update_time；活跃会话为 null，契约 P2-6） */
  archivedAt?: string | null;
  /** Q10-16：置顶（服务端返回字符串 '1'/'0'，兼容布尔）；置顶行排在普通行之前 */
  isPinned?: string | boolean;
  /** Q10-17：未读（服务端按 lastMessageTime > lastReadAt 且有自动运行派生；仅列表/by-thread 返回） */
  unread?: boolean;
  /** Q10-17：最近已读时间（未读过为 null/缺省） */
  lastReadAt?: string | null;
  /** Q10-19：创建时间（按创建时间排序 / 分组用；DDL 可空，契约 P2-6） */
  createTime?: string | null;
}

export interface AssistantMessage {
  id: number | string;
  role: 'user' | 'assistant';
  content: string;
  model?: string;
  endReason?: string;
  totalTokens?: number;
  /** 工具步骤 JSON（批J-4/Q5-A/过程行 Q1-1）：纯数组 [{id,name,argsText,brief,status}] 或对象 {"steps":[...],"thinkSegs":[...],"textMark":{"seq":N}}——历史回放恢复回合 stat/步骤行/正文位置 */
  toolSteps?: string | null;
  /** LLM 追问建议 JSON 数组（批5 Q7-3，assistant 行才有）：["q1","q2","q3"]，空=静态池 */
  followupSuggestions?: string | null;
  createTime: string;
}

/**
 * 首条消息 forwardedProps 的增补字段（专家团第三期 2026-12-24 契约 §6.3）：
 * - 新会话首条带 teamId 时不再带 expertId（后端以主理人为会话专家）；
 * - 其余请求级标记（thinkTier / activeScope / autoLevel 等）仍由 useAssistant 统一注入。
 * AguiRunInput.forwardedProps 本体是 Record<string, unknown>（types.ts，未在本席范围），
 * 这里给出调用方组 fwd 时的共享类型，避免键名写错。
 */
export interface AssistantForwardedProps {
  expertId?: number | string;
  teamId?: string;
  [key: string]: unknown;
}

export interface AssistantAction {
  id: number | string;
  runId: string;
  threadId: string;
  toolName: string;
  argsJson?: string;
  status: string;
  resultSummary?: string;
  createTime: string;
}

/** 「这轮为什么没回答」问题行（2026-11-11 拍板 Q1-3）：code 七码 empty/rate/quota/quota_daily/timeout/auth/other；
 *  detail=后端已脱敏的服务商原文（仅管理员展开）；messageId=该轮用户提问行（回放挂靠锚点） */
export interface AssistantRunIssue {
  id: number | string;
  runId: string;
  threadId?: string | null;
  conversationId?: number | null;
  messageId?: number | null;
  code: string;
  detail?: string | null;
  createTime: string;
}

/** 会话全部问题行（历史回放：刷新/换设备后按 messageId 还原「这轮为什么没回答」） */
export function listConversationIssues(conversationId: number | string) {
  return request<AssistantRunIssue[]>({
    url: `/assistant/conversation/${conversationId}/issues`,
    method: 'get'
  });
}

/** 活体：按 runId 取最新问题行（空回答卡延时拉取，与追问侧车同节奏） */
export function getRunIssue(runId: string) {
  return request<AssistantRunIssue | null>({
    url: `/assistant/run/${runId}/issue`,
    method: 'get'
  });
}

/** 助手三态+用量（悬浮球出现条件=enabled && modelConfigured；拍板⑤ 未开=零加载；
 *  批B B2：threadId 可选——带上则返回 contextTokens（合并环上下文占用分子） */
export function getAssistantStatus(threadId?: string) {
  return request<AssistantStatus>({
    url: '/assistant/status',
    method: 'get',
    params: threadId ? { threadId } : undefined,
    headers: threadHeaders(threadId)
  });
}

/** 批 A Q6（2026-11-14 拍板案1）：本会话上下文构成——七桶占比（估算，0 桶后端已剔除不下发）
 *  + 总量/窗口（真值）。buckets 降序；系统提示词桶带逐段 subs；method 供脚注展示。 */
export interface ContextBreakdownSub {
  name: string;
  pct: number;
}

export interface ContextBreakdownBucket {
  key: string;
  label: string;
  /** 2026-11-15 Q6 框架板 Q3=2：段内字符数（客观量）；pct 由它折算，界面标「估算」 */
  chars: number;
  pct: number;
  lowConfidence: boolean;
  subs?: ContextBreakdownSub[] | null;
}

export interface ContextBreakdown {
  totalTokens?: number | null;
  windowTokens?: number | null;
  method: string;
  buckets: ContextBreakdownBucket[];
}

export function getAssistantContextBreakdown(threadId: string) {
  return request<ContextBreakdown>({
    url: '/assistant/status/context',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId)
  });
}

/** 批C Q8（2026-11-15）：常规偏好按人入库——换设备仍在。saved=false 表示本次返回的是默认值。 */
export interface AssistantUserPref {
  saved: boolean;
  sendKey: 'enter' | 'ctrl-enter';
  streamOutput: boolean;
  toolsOpen: boolean;
  autoRetry: boolean;
  motion: 'system' | 'full' | 'reduced';
  answerSize: 'standard' | 'large';
  askAutoContinue: boolean;
  /** 回答偏好（最多 200 字；空=默认风格）；老后端未返回时按空串兜底 */
  answerPreference: string;
}

export function getAssistantUserPref() {
  return request<AssistantUserPref>({
    url: '/assistant/user-pref',
    method: 'get'
  });
}

/** 首次回填只创建缺失的记录。之后只改传入项，回答偏好显式传空串才清空。 */
export type AssistantUserPrefSave =
  | ({ writeMode: 'patch' } & Partial<Omit<AssistantUserPref, 'saved'>>)
  | ({ writeMode?: 'initial'; answerPreference?: string } & Omit<AssistantUserPref, 'saved' | 'answerPreference'>);

export function saveAssistantUserPref(data: AssistantUserPrefSave) {
  return request<void>({
    // 旧服务忽略 writeMode 并按整份表单覆盖，局部写和首次回填必须使用独立地址。
    url: data.writeMode ? '/assistant/user-pref/changes' : '/assistant/user-pref',
    method: 'put',
    // 偏好按格串行，失败后允许立即重试同一个键。认证失效仍交给全局处理。
    headers: { repeatSubmit: false },
    custom: data.writeMode === 'patch' && data.sendKey ? { silentCodes: [500] } : undefined,
    data
  });
}

/** 业务反馈批1015b Q14：联网搜索配置读（密钥只出掩码；含平台默认开关状态） */
export function getWebsearchInfo() {
  return request<{ configured: boolean; maskedKey: string; configKey: string }>({
    url: '/assistant/admin/websearch',
    method: 'get'
  });
}

/* ===== 稳流② Q8②：运行健康（run 终态分布 + 追问失败分类分布，进程内累计） ===== */
export interface AssistantHealthReport {
  /** 本次启动时刻（Asia/Shanghai ISO 串）——计数窗口起点 */
  since: string;
  /** run 终态分布：key=status|reason（如 FINISHED|normal / INTERRUPTED|client-disconnect） */
  runOutcomes: Record<string, number>;
  /** 追问分布：succeeded/answer-too-short/pool-rejected/budget-gated/empty-raw/parse-failed/timeout/other */
  followupOutcomes: Record<string, number>;
}

export function getAssistantHealth() {
  return request<AssistantHealthReport>({ url: '/assistant/admin/health', method: 'get' });
}

/* ===== 能力① Q4：用户视角技能目录（5b 批题7甲：触发词已拆除，description=唯一触发面） ===== */
export interface AssistantSkillCatalogItem {
  id: string;
  name: string;
  desc: string;
  /** 展示用一句话摘要（后端下发：SKILL.md 元数据 summary 优先，其次内置文档技能目录，缺省空串） */
  summary?: string;
  minRole: 'member' | 'publisher' | 'admin';
  /** 平台转向 Q6-1：依赖模块未开时 false（不隐藏、前端标灰）；旧后端不下发，按可用处理 */
  available?: boolean;
  disabledReason?: string;
  moduleKey?: string;
  /** Q15：技能自身是否启用；旧后端不下发按启用处理 */
  enabled?: boolean;
  /** 后端补充 C1：行内版本号；旧后端不下发则不显示 */
  version?: string | null;
  /** 二期之三：内置通用技能（16 个随应用内置）；旧后端不下发按非通用处理 */
  generalBuiltin?: boolean;
}

export function getAssistantSkillCatalog(opts?: { silent?: boolean }) {
  return request<AssistantSkillCatalogItem[]>({
    url: '/assistant/skills',
    method: 'get',
    // 管理员技能库只是顺带读可用性；没有该权限/失败时不弹全局错误，按可用兜底
    custom: opts?.silent ? { silent: true } : undefined
  });
}

/* 2026-11-10 Q3=乙：技能库读到了、但其中有几条数据坏掉被跳过（失败条数，0=全部正常）。
   与目录同权限；单独一个端点是为了不动 /skills 的返回结构（前端列表契约零改动）。 */
export function getAssistantSkillFailures() {
  return request<{ failed: number }>({ url: '/assistant/skills/failures', method: 'get' });
}

/* 批3.5·题5：当前登录人最近用过的技能（真值来自使用统计表按人维度，倒序前8） */
export interface AssistantRecentSkill {
  skillId: string;
  useCount: number;
  lastUsedAt: string | null;
}

export function getAssistantRecentSkills() {
  return request<AssistantRecentSkill[]>({ url: '/assistant/skills/recent', method: 'get' });
}

/* 2026-11-05 工作台设置页（A3/题2 丙）：技能详情只读。
   与 /skills 同权限（smartdock:assistant:use）——目录里看得见才看得见详情，成员不用管理权限。 */
export interface AssistantSkillDetailView {
  id: string;
  name: string;
  desc: string;
  /** 展示用一句话摘要（后端下发；缺省空串） */
  summary?: string;
  minRole: 'member' | 'publisher' | 'admin';
  /** 技能说明书原文（SKILL.md 正文）；页面只取第一条编号清单做「它会怎么带你做」 */
  body: string;
  /** 平台转向 Q6-1：标灰技能同样可打开详情，带可用性 / 原因 / 所属模块（旧后端缺字段按可用） */
  available?: boolean;
  disabledReason?: string;
  moduleKey?: string;
}

export function getAssistantSkillDetailView(skillId: string) {
  return request<AssistantSkillDetailView>({
    url: `/assistant/skills/${encodeURIComponent(skillId)}`,
    method: 'get'
  });
}

/* ============ 5b 批：技能在线层管理（能力段「技能库」数据源；读=config 权限，写=skill:edit） ============ */

/** 管理列表行：生效内容（三层叠加后）∪ 停用行；source 标明这行从哪层来 */
export interface AssistantSkillAdminRow {
  skillId: string;
  displayName: string;
  /** 一句话说明——助手判断什么时候用这个技能的唯一依据（题7甲） */
  description: string;
  /** 展示用一句话摘要（后端下发；缺省空串） */
  summary?: string;
  minRole: 'member' | 'publisher' | 'admin';
  body: string;
  /** builtin=随版内置 / online-overwrite=在线覆写 / online-new=在线新增 / builtin-disabled=内置已停用 / online-disabled=新增已停用 */
  source: 'builtin' | 'online-overwrite' | 'online-new' | 'builtin-disabled' | 'online-disabled';
  /** 内置档名（空串=纯在线技能，没有内置基线）；覆写只升不降的比对基准 */
  builtinMinRole: string;
  /** 题2 案3：本租户累计取用次数（无统计=0） */
  useCount?: number;
  /** 题2 案3：最近一次被取用时间（无统计=null） */
  lastUsedAt?: string | null;
  /** 后端补充 C1：行内版本号；旧后端不下发则不显示 */
  version?: string | null;
  /** 二期之三：内置通用技能（只读随版内置）；旧后端不下发按非通用处理 */
  generalBuiltin?: boolean;
}

/** 详情出参：列表行 + 本租户在线行（编辑回填/恢复预览用；无在线行=undefined） */
export interface AssistantSkillDetail extends AssistantSkillAdminRow {
  online?: {
    skillId: string;
    displayName: string | null;
    description: string | null;
    minRole: string;
    body: string | null;
    disabled: number | null;
    updateTime: string | null;
  };
}

export function listAssistantSkillsAdmin() {
  return request<AssistantSkillAdminRow[]>({ url: '/assistant/skill/list', method: 'get' });
}

export function getAssistantSkillDetail(skillId: string) {
  return request<AssistantSkillDetail>({ url: `/assistant/skill/${skillId}`, method: 'get' });
}

/** 保存（新增/覆写/停用一体）：写后即时失效＋Redis 广播（题3=乙），下一轮新会话起生效 */
export function saveAssistantSkillAdmin(data: {
  skillId: string;
  displayName?: string | null;
  description: string;
  minRole: 'member' | 'publisher' | 'admin';
  body: string;
  disabled?: number;
}) {
  return request({ url: '/assistant/skill/save', method: 'post', data });
}

/** 删除在线行：内置技能=恢复出厂原文；在线新增技能=彻底删除（铁律#21：DELETE→POST） */
export function deleteAssistantSkillAdmin(skillId: string) {
  return request({ url: `/assistant/skill/${skillId}`, method: 'post' });
}

/** 业务反馈批1015b Q14：搜索连通测试（key 可选=先验新钥匙再替换；不带=测当前生效 key） */
export function testWebsearch(key?: string) {
  return request<{ ok: boolean; latencyMs?: number; message: string }>({
    url: '/assistant/admin/websearch/test',
    method: 'post',
    data: key ? { key } : {}
  });
}

/** 租户配置读（perm=smartdock:assistant:config；批F 管理端页数据源） */
export interface AssistantEffectiveConfig {
  rowPresent: boolean;
  enabled: boolean;
  dailyRoundLimitPerUser: number;
  dailyBudgetAmount: string;
  memoryEnabled: string;
  /** @deprecated 批A-1 起压缩触发线按模型窗口自动派生（见 compaction 块），本字段仅兼容旧库 */
  compactionTriggerTokens: number;
  /** 每人每日联网搜索次数上限（业务批3-④；后端 effective 记录序列化，缺省平台 20） */
  websearchLimitPerUser?: number;
  /** 每日摘要开关（Q5：'1'=每日 08:00 汇总昨天助手使用与自动化运行推给管理员，'0'=关） */
  digestEnabled?: string;
  /** 助手对外称呼（快刀批 Q6；后端合并平台默认，非空=租户已自定义） */
  assistantName?: string;
  /**
   * 企业默认每人每天积分上限（额度三级管控批 2026-11-26）。
   * 后端 null=没设（算上限时落到套餐建议值）——不是 0，别用 `?? 0` 兜底。
   * -1=不限；-2 读侧已归一成 null（写入时才会出现）。
   */
  dailyCreditLimitPerUser?: number | null;
  /** P1：租户级记忆选项对象（auto=回合结束后自动记，recall，consolidate；缺键按默认开/默认值） */
  memoryOptions?: Record<string, string> | null;
}

/** 压缩策略派生值（批A-1：按当前默认模型上下文窗口自动算，管理页只读展示） */
export interface AssistantCompactionPolicyView {
  /** true=按模型表 context_window 实算；false=窗口未知走 20 万兜底 */
  derived: boolean;
  contextWindow: number;
  triggerTokens: number;
  keepMessages: number;
}

export function getAssistantConfig() {
  return request<{ effective?: AssistantEffectiveConfig; compaction?: AssistantCompactionPolicyView }>({
    url: '/assistant/config',
    method: 'get'
  });
}

/**
 * 租户配置写载荷（AU-18）：entity AssistantConfig.enabled 是 String 码值（'1'/'0'），
 * 与读侧 effective.enabled 的 boolean 不是一回事——按读侧签名发 boolean true 会被
 * Jackson 序列化成 "true"，后端 "1".equals 判不中=租户静默判关。写 enabled 必须发 '1'/'0'。
 */
export interface AssistantConfigUpdate {
  enabled?: '1' | '0';
  dailyRoundLimitPerUser?: number;
  /** 业务批3-④：租户联网默认（0=全租户关停；管理页输入框未上，先 API/DB 口径） */
  websearchLimitPerUser?: number;
  dailyBudgetAmount?: string;
  memoryEnabled?: string;
  /** @deprecated 批A-1 起不再生效（触发线按模型窗口自动派生）；保留字段仅为兼容旧客户端 */
  compactionTriggerTokens?: number;
  /** Q5：每日摘要开关（'1'=每日 08:00 向管理员推送每日工作摘要） */
  digestEnabled?: '1' | '0';
  /** 快刀批 Q6：助手称呼——非空=改；''=清除回落平台默认；不发/undefined=保持现值 */
  assistantName?: string;
  /**
   * 企业默认每人每天积分上限（额度三级管控批 2026-11-26）。
   * 不发=保持现值；-2=清回「跟随套餐」；-1=不限；1..10000=上限。
   * 注意 0 不合法（积分列不给急停语义，后端 400）。
   */
  dailyCreditLimitPerUser?: number | null;
  /** P1：租户级记忆选项 JSON 字符串（如 '{"auto":"0"}'；后端把这次提交与原有键合并，没提到的键保持原值） */
  memoryOptions?: string;
  tenantId?: string;
}

/** 租户配置写（upsert；null 字段=保留现值——toggle 只传 enabled 安全） */
export function updateAssistantConfig(data: AssistantConfigUpdate) {
  // 2026-10-16 PUT→POST（铁律#21：WAF 只放行 GET/POST）
  return request({ url: '/assistant/config/edit', method: 'post', data });
}

/* ===== 上下文压缩：批A-1 起只剩自动通道（后端中间件按模型窗口派生阈值触发），
 * 手动「打包前文」入口与 /conversation/compact 端点已删除 ===== */

/* ===== 一键汇报导出（五需求批 R4b / Q7-A）：Word=结论+表格 / Excel=表格明细 ===== */
export function exportAssistantReport(data: { format: 'docx' | 'xlsx'; question: string; content: string }) {
  return request<Blob>({ url: '/assistant/report/export', method: 'post', data, responseType: 'blob' });
}

/* ===== 用户额度管理（业务批3-③ #16）===== */
/** 用户额度行（联表：用户/部门 + 覆盖行 + 今日回合 + 本月费用） */
export interface AssistantQuotaRow {
  userId: number | string;
  nickName: string;
  userName: string;
  deptName: string;
  roundLimitOverride: number | null;
  websearchLimitOverride: number | null;
  disabled: string;
  turnsUsedToday: number;
  effectiveRoundLimit: number;
  monthCost: number;
  /** 额度三级管控批：个人积分上限覆盖（null=跟随企业默认；-1=不限；-2 读侧已归一成 null） */
  creditLimitOverride?: number | null;
  /** 今天已花积分（只算 biz_type='DEDUCT' 的扣减行；订阅/加油包/调整不算） */
  creditsUsedToday?: number;
  /** 生效积分上限（四级链的结果；-1=不限） */
  effectiveCreditLimit?: number;
  /** 上限哪来的：personal / tenant / plan / platform */
  creditLimitSource?: string;
  /** Q21：显式「无限」档（仅 owner/平台管理员可开；只免按人每日回合/积分上限，照常记账） */
  unlimited?: boolean;
  /** 开启操作人 ID（撤销后后端清空） */
  unlimitedBy?: number | string | null;
  /** 开启时间（撤销后后端清空） */
  unlimitedAt?: string | null;
}

/** 用户额度分页（perm=smartdock:assistant:config） */
export function pageAssistantQuota(params: { keyword?: string; disabledOnly?: string; pageNum?: number; pageSize?: number }) {
  return request<{ rows: AssistantQuotaRow[]; total: number }>({ url: '/assistant/quota/page', method: 'get', params });
}

/** 重置某用户今日额度（perm=smartdock:assistant:quota:edit） */
export function resetAssistantQuota(userId: number | string) {
  return request({ url: '/assistant/quota/reset', method: 'post', data: { userId } });
}

/** 单人限额覆盖（null=清空跟随租户默认） */
export function updateAssistantQuotaLimits(data: {
  userId: number | string;
  roundLimit?: number | null;
  websearchLimit?: number | null;
  /** 额度三级管控批：null/不传=不动；-1=不限；-2=清回跟随企业默认；1..10000=上限 */
  creditLimit?: number | null;
}) {
  // 2026-10-16 PUT→POST（铁律#21：WAF 只放行 GET/POST）
  return request({ url: '/assistant/quota/limits', method: 'post', data });
}

/** 禁用/启用 */
export function setAssistantQuotaDisabled(userId: number | string, disabled: boolean) {
  return request({ url: `/assistant/quota/${disabled ? 'disable' : 'enable'}`, method: 'post', data: { userId } });
}

/** 显式「无限」开关（仅 owner/平台管理员可开；开启必须 confirm=true，撤销传 false） */
export function setAssistantQuotaUnlimited(userId: number | string, unlimited: boolean, confirm: boolean) {
  return request({ url: '/assistant/quota/unlimited', method: 'post', data: { userId, unlimited, confirm } });
}

/** Q6（2026-12-27）：会话列表排序取值 */
export type ConversationSort = 'lastMsgDesc' | 'lastMsgAsc' | 'createDesc' | 'createAsc' | 'archivedDesc' | 'archivedAsc';

/** status：ACTIVE=默认（抽屉/悬浮球兼容）；ARCHIVED=归档折叠条；ALL=会话页本地分组（批H P1-1）；folderId 可选=只列该项目下的任务（契约 §3.8） */
export function listConversations(params: {
  pageNum?: number;
  pageSize?: number;
  status?: 'ACTIVE' | 'ARCHIVED' | 'ALL';
  folderId?: number | string;
  /** Q6：标题模糊命中（可空） */
  keyword?: string;
  /** Q6：排序；默认 lastMsgDesc；归档管理页用 archivedDesc / archivedAsc */
  sort?: ConversationSort;
}) {
  return request({ url: '/assistant/conversation/list', method: 'get', params });
}

/**
 * Q13（2026-12-15 拍板）：新会话首次上传前先落一条草稿会话行，避免会话文件夹上传
 * 走到 WorkspaceFileService「会话不存在或无权访问」404。
 * 契约：POST /assistant/conversation/draft，data={threadId}（缺省回退 X-Thread-Id 头），
 * 幂等返回该 threadId 的本人会话行（含 id/threadId/status）；首条消息发送时后端转正。
 * 项目工作区（2026-12-20 契约 §3.7.1 / §5.1）：可选 folderId（字符串形式）——带它时建/补挂
 * 项目草稿，不传保持旧行为（普通草稿）。
 */
export function createDraftConversation(threadId: string, folderId?: number | string | null) {
  const data: Record<string, unknown> = { threadId };
  if (folderId != null && String(folderId).trim() !== '') {
    data.folderId = String(folderId);
  }
  return request<AssistantConversation>({
    url: '/assistant/conversation/draft',
    method: 'post',
    headers: threadHeaders(threadId),
    data
  });
}

/**
 * 图标接线板 Q1补-1（2026-12-18；当时叫「文件夹任务」，现在叫项目任务）：上传本地文件夹新建项目时先建一条项目任务
 * （正式会话行，folder_task='1'、title=用户确认的名称）。契约：POST /assistant/conversation/folder-task，
 * data={threadId, name}（threadId 缺省回退 X-Thread-Id 头）；幂等返回本人会话行。
 * 标静默：失败的提示由调用方（工作台上传编排）弹一条后端原话 / 中文兜底；不标的话请求封装还会再弹一条全局错误。
 */
export function createFolderTask(threadId: string, name: string) {
  return request<AssistantConversation>({
    url: '/assistant/conversation/folder-task',
    method: 'post',
    headers: threadHeaders(threadId),
    data: { threadId, name },
    custom: { silent: true }
  });
}

/** 按 threadId 取本人会话（2026-11-05 自动化通知深链：不在首屏 50 条里也能打开） */
export function getConversationByThread(threadId: string) {
  return request({ url: '/assistant/conversation/by-thread', method: 'get', params: { threadId } });
}

/** 历史消息。beforeId（2026-12-01 查漏板 G11）：按 id 游标向前翻「更早一页」，
 *  与 tail/pageNum 互斥，优先命中（长会话尾部 100 条之外的历史入口）。 */
export function listMessages(
  conversationId: number | string,
  params?: { limit?: number; pageNum?: number; tail?: boolean; beforeId?: number | string }
) {
  return request<AssistantMessage[]>({
    url: `/assistant/conversation/${conversationId}/messages`,
    method: 'get',
    params
  });
}

/** 业务批4 Q1：@ 引用候选任务（七路可见+relation 关系标注，query_my_missions 同源） */
export function mentionTasks(keyword?: string) {
  return request<Array<{ missionId: string; missionName: string; relation: string }>>({
    url: '/assistant/mention-tasks',
    method: 'get',
    params: keyword ? { keyword } : undefined
  });
}

/** 归档会话（软通道 status=ARCHIVED） */
export function archiveConversation(conversationId: number | string) {
  // 2026-10-16 DELETE→POST（铁律#21：WAF 只放行 GET/POST）
  return request({ url: `/assistant/conversation/${conversationId}`, method: 'post' });
}

/** 重命名会话（批D P2-7：POST title，1-60 字符）。传 opts.silent 时失败不弹全局提示，由调用方自己提示（只弹一条） */
export function renameConversation(conversationId: number | string, title: string, opts?: { silent?: boolean }) {
  return request({
    url: `/assistant/conversation/${conversationId}/title`,
    method: 'post',
    data: { title },
    custom: opts?.silent ? { silent: true } : undefined
  });
}

/** 恢复已归档会话（批D：ARCHIVED→ACTIVE） */
export function restoreConversation(conversationId: number | string) {
  return request({ url: `/assistant/conversation/${conversationId}/restore`, method: 'post' });
}

/** 会话 TODO 清单（ZCode 对齐 Q2，批A：打开会话恢复状态面板任务清单分区） */
export interface AssistantTodoItem {
  content: string;
  status: 'pending' | 'in_progress' | 'completed';
  priority: 'high' | 'medium' | 'low';
}

export function getConversationTodo(threadId: string) {
  return request<AssistantTodoItem[]>({
    url: '/assistant/conversation/todo',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId)
  });
}

/** G3-A1：MCP elicitation 反问卡（CUSTOM 'elicitation' 帧载荷，bridge cardPayload 同构） */
export interface AssistantElicitationCard {
  id: string;
  serverName: string;
  message: string;
  requestedSchema: Record<string, unknown>;
  /** 服务端下发的剩余可答时长（毫秒）——相对时长免疫两端时钟偏差，前端以 Date.now()+remainingMs 定本地到期时刻 */
  remainingMs: number;
}

/** G3-A1：反问作答——与权限 HITL 的 resume 分轨，独立端点回填三态
 *  （accept=提交表单 / decline=拒绝提供 / cancel=关闭） */
export function answerElicitation(threadId: string, id: string, action: 'accept' | 'decline' | 'cancel', content?: Record<string, unknown>) {
  return request({ url: '/assistant/elicitation/answer', method: 'post',
    headers: threadHeaders(threadId),
    data: { threadId, id, action, content: content ?? {} } });
}

/** 题12 案1：内置结构化反问卡（CUSTOM 'ask_user' 帧载荷，AssistantAskUserBridge.cardPayload 同构） */
export interface AssistantAskUserOption {
  label: string;
  description?: string;
}

export interface AssistantAskUserQuestion {
  question: string;
  header: string;
  options: AssistantAskUserOption[];
  multiSelect: boolean;
}

export interface AssistantAskUserCard {
  id: string;
  questions: AssistantAskUserQuestion[];
  /** 服务端下发的剩余可答时长（毫秒）——相对时长免疫两端时钟偏差 */
  remainingMs: number;
  /** Q4 甲：绝对到期时刻（epoch ms）；刷新后续走，不再回放旧帧的相对时长 */
  deadlineAt?: number;
  /** Q1 甲：首次有效交互后永久停表 */
  snoozed?: boolean;
  /** 建卡时的自动继续开关；false=不显示倒计时、到上限按 timeout 收尾 */
  autoContinue?: boolean;
  /** 倒计时只在这一窗口内出现（秒），ZCode 最后 60 秒才显示 */
  countdownWindowSeconds?: number;
}

/** 单题作答：picked=点选的预设项 label；other=「其它」补充文字（两者可同时有） */
export interface AssistantAskUserAnswer {
  header: string;
  question: string;
  picked: string[];
  other?: string;
}

/** Q4 甲：刷新续走——查当前会话队首反问卡（无卡返回 null）；带绝对到期时刻/停表状态 */
export function getPendingAskUser(threadId: string) {
  return request<AssistantAskUserCard | null>({
    url: '/assistant/ask/pending',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId)
  });
}

/** Q1 甲：首次有效交互停表（幂等；卡已失效返回 409，前端静默忽略） */
export function snoozeAskUser(threadId: string, id: string) {
  return request({ url: '/assistant/ask/snooze', method: 'post',
    headers: threadHeaders(threadId),
    data: { threadId, id } });
}

/** 题12 案1：结构化反问作答——内置工具在飞挂起，答完作为工具结果回到模型继续跑 */
export function answerAskUser(
  threadId: string,
  id: string,
  action: 'answer' | 'cancel',
  answers?: AssistantAskUserAnswer[]
) {
  return request({ url: '/assistant/ask/answer', method: 'post',
    headers: threadHeaders(threadId),
    data: { threadId, id, action, answers: answers ?? [] } });
}

/** 批5 Q7-3：本会话最新回答的 LLM 追问建议（回答完成后延时拉一次；空=回退静态池）。
 *  泛型=整个 body（request 层不脱壳，getConversationTodo 同款）；messageId 是字符串——
 *  雪花 19 位超 JS 安全整数，后端 BigNumberSerializer 序列化为 string */
export function getFollowups(threadId: string) {
  return request<{ code: number; msg: string; data: { messageId: number | string; followups: string[] } }>({
    url: '/assistant/conversation/followups',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId)
  });
}

/** 动作账本（断线重连恢复/催办进度数据源，G3） */
export function listActions(params: { runId?: string; threadId?: string }) {
  return request<AssistantAction[]>({
    url: '/assistant/action/list',
    method: 'get',
    params,
    headers: threadHeaders(params.threadId)
  });
}

/** 业务反馈批1015c Q15b：创建模板卡「猜你要建」推荐项 */
export interface TemplateRecommendItem {
  name: string;
  reason: string;
  /** true=应季系统预设兜底（零成本）；false=轻快模型生成（贴本租户品类） */
  preset: boolean;
}

/**
 * 猜你要建推荐（轻快模型按本租户近期模板+应季预设生成；失败后端回退预设清单，永不空）。
 * 模块级 60s 去重缓存（三审 P2）：创建卡在抽屉/会话页可能双实例挂载，重复开关卡
 * 也只打一次接口——期间数据不会变（后端按近期模板生成，分钟级新鲜度足够）。
 */
let templateRecCache: { at: number; key: string; req: Promise<{ data?: TemplateRecommendItem[] }> } | null = null;
const TEMPLATE_REC_TTL = 60_000;

export function getTemplateRecommendations(threadId?: string) {
  const now = Date.now();
  const key = threadId ?? '';
  // 键含 threadId（三审 P2）：透传 threadId 的调用不会被别的会话的缓存误喂
  if (templateRecCache && now - templateRecCache.at < TEMPLATE_REC_TTL && templateRecCache.key === key) {
    return templateRecCache.req;
  }
  const req = request<TemplateRecommendItem[]>({
    url: '/assistant/conversation/template-recommendations',
    method: 'get',
    params: threadId ? { threadId } : undefined,
    headers: threadHeaders(threadId),
    // 推荐是锦上添花（调用方 catch 里本来就写「失败不打扰」）：静默通道，
    // 后端缺此端点时不再每次打开模板卡都弹红色错误通知（2026-12-11 批 3 实测定性）
    custom: { silent: true }
  }) as Promise<{ data?: TemplateRecommendItem[] }>;
  // 失败清缓存须核对还是同一个 promise（三审 P2）：无条件清会把更新的在途请求误踢出缓存
  req.catch(() => {
    if (templateRecCache?.req === req) {
      templateRecCache = null;
    }
  });
  templateRecCache = { at: now, key, req };
  return req;
}

/** 管理端运行记录行（二站① AU-52：动作账本按租户分页+操作人昵称） */
export interface AssistantActionLogRow {
  id: number | string;
  toolName: string;
  status: string;
  resultSummary?: string;
  threadId?: string;
  userName?: string;
  createTime?: string;
}

/** 管理端运行记录（二站① AU-52 分页 + 2026-10-11 日常查询：keyword 模糊命中动作/结果摘要/操作人，status 精确，时间闭区间） */
export function listActionLog(params?: {
  pageNum?: number;
  pageSize?: number;
  keyword?: string;
  status?: string;
  beginTime?: string;
  endTime?: string;
}) {
  return request({ url: '/assistant/action/log', method: 'get', params });
}

/* ============ 三批③（2026-11-01）：写操作审计（独立菜单页，动作账本四维查询/CSV 导出） ============ */

/** 审计行 = 运行记录行 + 放行方式/操作人 id（args_json 不出网） */
export interface AssistantActionAuditRow extends AssistantActionLogRow {
  /** confirm=确认卡放行 / once=同类已确认 / auto=全自动 / allow=平台放行；REJECTED 行与历史行为空（页面显示「—」） */
  releaseMode?: string;
  userId?: number | string;
  /** Q22 跨租户操作留痕（BE-CORE 契约，旧后端可能不下发 → 页面兼容显示占位）：真实操作人 */
  operatorName?: string | null;
  /** 登录租户（操作人当时所在租户） */
  loginTenantId?: string | null;
  loginTenantName?: string | null;
  /** 目标租户（被操作的单位） */
  targetTenantId?: string | null;
  targetTenantName?: string | null;
  /** 操作人是否平台管理员（页面显示「平台管理员」文字徽标） */
  platformAdmin?: boolean | null;
  operatorIsPlatformAdmin?: boolean | null;
  operatorRole?: string | null;
}

/** 写操作审计分页（perm=smartdock:assistant:audit:query；keyword=成员昵称模糊，toolName/releaseMode 精确，时间闭区间） */
export function pageAssistantActionAudit(params: {
  pageNum?: number;
  pageSize?: number;
  keyword?: string;
  toolName?: string;
  releaseMode?: string;
  beginTime?: string;
  endTime?: string;
}) {
  return request<{ rows: AssistantActionAuditRow[]; total: number }>({
    url: '/assistant/action/audit/page',
    method: 'get',
    params
  });
}

/** 写操作审计 CSV 导出（与分页同筛选口径；列=时间/成员/工具/放行方式/状态/结果摘要，无工具参数） */
export function exportAssistantActionAudit(params: {
  keyword?: string;
  toolName?: string;
  releaseMode?: string;
  beginTime?: string;
  endTime?: string;
}) {
  const day = new Date().toISOString().slice(0, 10);
  return download('/assistant/action/audit/export', params, `助手写操作审计-${day}.csv`);
}

/* ============ 三批④（2026-11-01）：全自动完成卡撤回（删业务对象 + 账本 REVOKED 留痕） ============ */

/** 撤回 AI 自动执行的操作（perm=smartdock:assistant:use，仅本人行——save_memory 删记忆行 /
 *  create_task 删 DRAFT 任务；已发布任务后端 CAS 拒绝回人话）。
 *  id=动作账本行雪花 id（19 位超 JS 安全整数，字符串承载，后端 Long.parseLong 承接）。 */
export function revokeAssistantAction(id: string) {
  return request({ url: '/assistant/action/revoke', method: 'post', data: { id } });
}
/** 二站④ AU-53：本人长期记忆（记忆页真数据；memory:manage 权限）。
 *  ckys3 解锁板题7~题10（2026-11-12）：类型/出处/状态/最近使用随清单返回。
 *  记忆卡 P0（2026-12-20）：每行多出可选的 5 个字段，全部可空；为空时页面不显示对应块。 */
export interface AssistantMemoryRow {
  id: number | string;
  content: string;
  /** AI=模型记下 / AUTO=自动记下 / MANUAL=手动编辑；其它值（老数据）前端显示「手动添加」 */
  source?: string;
  createTime?: string;
  updateTime?: string;
  /** user=偏好 project=项目 team=协作 reference=参考 */
  memoryType?: string;
  /** 出处会话 id（null=查不到，前端显示「对话中沉淀」） */
  conversationId?: number | string | null;
  /** ACTIVE / SUPERSEDED（被同主题替代）/ ARCHIVED（90 天未用归档） */
  status?: string;
  supersededBy?: number | string | null;
  lastUsedAt?: string | null;
  archivedAt?: string | null;
  /** 记忆卡标题（≤40；空=老数据，前端用正文前 20 字兜底） */
  title?: string | null;
  /** 记忆卡摘要（≤80；空=老数据，前端显示正文） */
  summary?: string | null;
  /** 为什么记（≤300） */
  why?: string | null;
  /** 何时用（≤300） */
  appliesWhen?: string | null;
  /** 关联记忆编号，JSON 数组文本（如 "[\"7202…\"]"）；解析失败当空 */
  relatedIds?: string | null;
}

/** 记忆卡编辑表单（POST /assistant/memory/{id}/edit）：不传 = 不动，空串 = 清空 */
export interface AssistantMemoryEditBody {
  /** 必填 ≤200 */
  content: string;
  /** ≤40 */
  title?: string;
  /** ≤80 */
  summary?: string;
  /** ≤300 */
  why?: string;
  /** ≤300 */
  appliesWhen?: string;
  /** 关联记忆编号，≤20 个 */
  relatedIds?: string[];
}

/** P1：刚刚自动记下的条目（P0 阶段后端给空数组） */
export interface AssistantMemoryRecentAuto {
  memoryId: number | string;
  actionId?: string;
  title?: string | null;
  createTime?: string | null;
}

/** 记忆体检概览（GET /assistant/memory/overview）；P1 / P3 字段 P0 阶段为 null / 空数组 */
export interface AssistantMemoryOverview {
  tenantEnabled: boolean;
  userEnabled: boolean;
  activeCount: number;
  maxCount: number;
  catalogCount: number;
  catalogChars: number;
  /** P1：租户级自动记忆开关 */
  tenantAutoEnabled?: boolean | null;
  /** P1：今日自动调用数与上限 */
  autoCallsToday?: number | null;
  autoCallLimit?: number | null;
  /** P1：最近 30 分钟「刚刚自动记下」列表 */
  recentAuto?: AssistantMemoryRecentAuto[] | null;
  /** P3：自动整理最近时间与待处理预览批次数 */
  consolidation?: { lastAt?: string | null; pendingPreviewCount?: number | null } | null;
}

/** P3：自动整理前后的一版文字字段（后端快照 5 个字段，全部可空） */
export interface AssistantMemoryConsolidationFields {
  title?: string | null;
  summary?: string | null;
  content?: string | null;
  why?: string | null;
  appliesWhen?: string | null;
}

/** P3：被并入的记忆（列表里只列标题，完整正文放 title 属性） */
export interface AssistantMemoryConsolidationAbsorbed {
  id: number | string;
  title?: string | null;
  content?: string | null;
}

/** P3：一组合并（保留 keeper，被并入 absorbed） */
export interface AssistantMemoryConsolidationMerge {
  keeperId: number | string;
  keeperTitle?: string | null;
  before?: AssistantMemoryConsolidationFields | null;
  after?: AssistantMemoryConsolidationFields | null;
  absorbed?: AssistantMemoryConsolidationAbsorbed[] | null;
}

/** P3：归档的记忆 */
export interface AssistantMemoryConsolidationArchived {
  id: number | string;
  title?: string | null;
}

/** P3：规则去重去掉的一样（只显示正文前 60 字） */
export interface AssistantMemoryConsolidationGone {
  id: number | string;
  content?: string | null;
}

/** P3：一组规则去重（保留 keeper，去掉 gone） */
export interface AssistantMemoryConsolidationRuleDedup {
  keeperId: number | string;
  keeperTitle?: string | null;
  gone?: AssistantMemoryConsolidationGone[] | null;
}

/**
 * P3：一批自动整理记录（GET /assistant/memory/consolidation/list 的数组项）。
 * id 可能是字符串（雪花编号序列化成字符串），比较时统一下 String(...)。
 */
export interface AssistantMemoryConsolidationBatch {
  id: number | string;
  triggerReason?: string | null;
  mode?: string | null;
  status?: string | null;
  createdAt?: string | null;
  appliedAt?: string | null;
  restoredAt?: string | null;
  merges?: AssistantMemoryConsolidationMerge[] | null;
  archived?: AssistantMemoryConsolidationArchived[] | null;
  ruleDedup?: AssistantMemoryConsolidationRuleDedup[] | null;
  summaryText?: string | null;
}

export function listAssistantMemory() {
  return request({ url: '/assistant/memory/list', method: 'get' });
}

/** 题7/8：历史清单（被同主题替代 + 90 天归档） */
export function listAssistantMemoryHistory() {
  return request({ url: '/assistant/memory/history', method: 'get' });
}

/** 题7：条数用量（只算生效中）——保留不删，旧页面 / 设置页仍在用 */
export function getAssistantMemoryUsage() {
  return request({ url: '/assistant/memory/usage', method: 'get' });
}

/** 记忆体检概览（P0 定形：已记 / 上限 / 清单条数与字数；P1 / P3 字段先留位） */
export function getAssistantMemoryOverview() {
  return request({ url: '/assistant/memory/overview', method: 'get' });
}

/** P3：本人最近 20 批自动整理记录（按后端已排好序，前端不重排）
 *  silent:true —— 整理记录只是页面上的一块；后端 P3 未上线 / 404 时不能弹错打扰页面其余部分 */
export function listAssistantMemoryConsolidation() {
  return request({ url: '/assistant/memory/consolidation/list', method: 'get', custom: { silent: true } });
}

/** P3：把「待你看」的整理方案应用到记忆里（POST，返回 R<String> 人话结果） */
export function applyAssistantMemoryConsolidation(id: number | string) {
  return request({ url: '/assistant/memory/consolidation/' + id + '/apply', method: 'post' });
}

/** P3：丢弃一批「待你看」的整理方案（不改动任何记忆） */
export function discardAssistantMemoryConsolidation(id: number | string) {
  return request({ url: '/assistant/memory/consolidation/' + id + '/discard', method: 'post' });
}

/** P3：撤销一批已应用的整理（还原被合并 / 归档 / 去重的记忆） */
export function restoreAssistantMemoryConsolidation(id: number | string) {
  return request({ url: '/assistant/memory/consolidation/' + id + '/restore', method: 'post' });
}

/** 题7：编辑记忆（后端同闸：长度+脱敏+去重+属主；正文必填，5 个字段按需带）
 *  兼容旧调用：只传正文（字符串）时包成 { content } 提交。 */
export function editAssistantMemory(id: number | string, body: AssistantMemoryEditBody | string) {
  const data: AssistantMemoryEditBody = typeof body === 'string' ? { content: body } : body;
  return request({ url: '/assistant/memory/' + id + '/edit', method: 'post', data });
}

/** 题10：个人开关 */
export function getAssistantMemoryPref() {
  return request({ url: '/assistant/memory/pref', method: 'get' });
}

export function setAssistantMemoryPref(enabled: boolean) {
  return request({ url: '/assistant/memory/pref', method: 'post', data: { enabled } });
}

/** 题10：导出本人全部（含历史） */
export function exportAssistantMemory() {
  return request({ url: '/assistant/memory/export', method: 'get' });
}

/** 题10：清空本人全部（含历史；二次确认在前端） */
export function clearAssistantMemory() {
  return request({ url: '/assistant/memory/clear', method: 'post' });
}

export function removeAssistantMemory(id: number | string) {
  // 2026-10-16 DELETE→POST（铁律#21：WAF 只放行 GET/POST）
  return request({ url: '/assistant/memory/' + id, method: 'post' });
}

/** 点赞点踩（Q13：写 assistant_feedback，toast 由调用方确认） */
export function submitFeedback(data: { messageId?: number | string | null; rating: 'UP' | 'DOWN'; note?: string }) {
  return request({ url: '/assistant/feedback', method: 'post', data });
}

export function listFeedback(params?: { pageNum?: number; pageSize?: number }) {
  return request({ url: '/assistant/feedback/list', method: 'get', params });
}

/** AI 缺口批 Q10：反馈聚合统计（好评率/点踩原因分布/近4周趋势） */
export function getFeedbackStats(days = 28) {
  return request({ url: '/assistant/feedback/stats', method: 'get', params: { days } });
}

/** 会话附件（附件批 ATTACH：挂会话多轮追问；正文不回传，只回状态） */
export interface AssistantAttachmentItem {
  id: number | string;
  threadId: string;
  fileName: string;
  suffix: string;
  parseStatus: 'PENDING' | 'PARSING' | 'PARSED' | 'TRUNCATED' | 'FAILED';
  parseError?: string | null;
  lineCount?: number | null;
  createTime?: string;
}

/** 登记并同步解析（上传两步的第二步：通用 OSS 上传拿 ossId 后调这里） */
export function registerAssistantAttachment(data: { ossId: number | string; threadId: string }) {
  return request<AssistantAttachmentItem>({
    url: '/assistant/attachment/register',
    method: 'post',
    headers: threadHeaders(data.threadId),
    data
  });
}

/** 会话附件清单（旧→新；文件卡回放渲染） */
export function listAssistantAttachments(threadId: string) {
  return request<AssistantAttachmentItem[]>({
    url: '/assistant/attachment/list',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId)
  });
}

/** 移除会话附件（AU-05A：腾挂载位；属主软删——超限提示「先移除旧文件」的兑现通道） */
export function removeAssistantAttachment(attachmentId: number | string, threadId?: string) {
  // 2026-10-16 DELETE→POST（铁律#21：WAF 只放行 GET/POST）
  // 多实例批 2：移除同样要带会话标识，否则 require-header 模式下必 400
  return request({
    url: `/assistant/attachment/${attachmentId}`,
    method: 'post',
    headers: threadHeaders(threadId)
  });
}

/** C2 收藏跨设备：用户常用问句（新→旧，上限 6） */
export function listAssistantFavorites() {
  return request<string[]>({ url: '/assistant/favorite/list', method: 'get' });
}

/** 新增收藏（返回最新清单；上限/超长由服务层校验） */
export function addAssistantFavorite(content: string) {
  return request<string[]>({ url: '/assistant/favorite/add', method: 'post', data: { content } });
}

/** 删除收藏（返回最新清单） */
export function removeAssistantFavorite(content: string) {
  return request<string[]>({ url: '/assistant/favorite/remove', method: 'post', data: { content } });
}

/** G1 乙类#5：停止生成=服务端真取消（定向 interrupt 在跑 run；断连不打断不受影响）。
 *  2026-12-01 查漏板 G1：带上 runId，服务端只停对得上的那一轮——「立即发送」先停后发的
 *  请求晚到时，不能把刚发出去的新一轮误停。 */
export function stopAssistantRun(threadId: string, runId?: string) {
  return request({
    url: '/assistant/conversation/stop',
    method: 'post',
    params: { threadId, ...(runId ? { runId } : {}) },
    headers: threadHeaders(threadId)
  });
}

/** ②（2026-10-31）：计划卡点「取消」当场清闸（幂等，无 pending 也 R.ok）——
 *  原先要等下一条消息带 planDecision=cancel 才解闸，取消后立刻让助手做写操作会被硬拒 */
export function cancelAssistantPlan(threadId: string, planId?: string) {
  return request({
    url: '/assistant/plan/cancel',
    method: 'post',
    params: planId ? { threadId, planId } : { threadId },
    headers: threadHeaders(threadId)
  });
}

/** 计划卡状态查询（多实例批 4）：另一标签页确认/取消后，本页 3 秒内显示“已在另一处处理” */
export interface AssistantPlanState {
  status: 'pending' | 'confirmed' | 'cancelled' | 'adjusted' | 'expired' | 'none' | 'unavailable';
  planId?: string;
}

export function getAssistantPlanState(threadId: string) {
  return request<AssistantPlanState>({
    url: '/assistant/plan/state',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId),
    // 3 秒一次的后台轮询：失败静默，别连弹 100 次 toast
    custom: { silent: true }
  });
}

/** 二站-B 悬挂确认卡视图（换设备/刷新后重建 turn.hitl；空数组=无悬挂不重建） */
export interface PendingHitlItem {
  interruptId: string;
  toolName: string;
  argsJson: string;
  reason?: string;
}

/** 查询当前 thread 悬挂的 HITL 确认卡。
 *  只静默 403：无 run 的会话（新建 / 文件夹任务）后端按防探测返回 403，调用方按「无卡」继续回放，
 *  不能弹红错 toast（图标接线板 Q1补-1 活体验收抓到）；多实例 409「确认卡不在当前服务上」、
 *  401 / 500 / 网络错误必须照常提示（数据边界席 P1 回修）。 */
export function getPendingHitl(threadId: string) {
  return request<PendingHitlItem[]>({
    url: '/assistant/hitl/pending',
    method: 'get',
    params: { threadId },
    headers: threadHeaders(threadId),
    custom: { silentCodes: [403] }
  });
}

/** 批7 Q5/Q12-④：用户侧模型自选视图（smartdock:assistant:use 普通用户权限）
 *  Q3-A（2026-10-23）：options 与「允许用户自选」开关解耦，恒下发可编排清单；
 *  allowUserSwitch 只决定选择器是否可交互。key 全清空不下发（批8-3 口径）。 */
export interface AssistantModelChoice {
  allowUserSwitch: string;
  assistantDefaultConfigId: number | string | null;
  /** 批B step5 P1-1：默认模型 context_window（环分母不悬空；-1=未知哨兵，<=0 视作 null） */
  defaultContextWindow?: number;
  /** G2 问题②：默认模型名（只读徽标展示用，空串=未配置） */
  defaultModelName?: string;
  /** 默认行真不可用标记（默认行被裁出自选白名单仍可调用，非告警态） */
  defaultSelectable?: boolean;
  /** Q3-A：上次成功调用过的模型（默认缺失/关闭时沿用；空串/null=从未用过） */
  lastUsedConfigId?: number | string | null;
  lastUsedModelName?: string;
  options: import('@/api/smartdock/ai/types').AiConfigVO[];
}

/** 拉取用户侧模型自选视图（输入条模型选择器数据源，批7） */
export function getAssistantModelChoice() {
  return request<AssistantModelChoice>({ url: '/assistant/model-setting/model-choice', method: 'get' });
}

/** 管理页统计头（ZCode 对齐 Q4 批C）：全租户口径四计数 + 本月费用（perm=config） */
export interface AssistantAdminStats {
  conversations: number;
  messages: number;
  actions: number;
  feedbacks: number;
  /** 本月助手费用（元，钱包流水 OUT 合计） */
  monthCost: number | string;
}

export function getAssistantAdminStats() {
  return request<AssistantAdminStats>({ url: '/assistant/admin/stats', method: 'get' });
}

/** 能力全景（批A 端点，批C 管理页消费）：工具清单 + 系统提示词 + 租户配置只读 */
export interface AssistantPanoramaTool {
  name: string;
  displayName: string;
  category: string;
  /** 1=一期基础 / 2=二站 / 3=本期 */
  station: number;
  /** 需确认 / 自动执行 */
  behavior: string;
  minRoleLevel: number;
  gateDesc: string;
  /** 批1 Q1=B：租户覆盖档（空=未覆盖走默认） */
  toolGate?: string | null;
  /** 批1 Q1=B：生效档（-1=本租户已关闭，0=全员，1=发布人及以上，2=仅管理员） */
  effective?: number;
}

export interface AssistantPanorama {
  tools: AssistantPanoramaTool[];
  sysPrompt: string;
  /** 业务批7 Q9：技能库（➕ 面板技能目录，管理端只读展示） */
  skills?: AssistantPanoramaSkill[];
  tenantConfig: Record<string, unknown>;
}

/** 业务批7 Q9：技能库全景行（注入方式=会话选中才注入） */
export interface AssistantPanoramaSkill {
  id: string;
  name: string;
  description: string;
  minRoleLevel: number;
  injectNote: string;
  body: string;
}

export function getAssistantPanorama() {
  return request<AssistantPanorama>({ url: '/assistant/capability/panorama', method: 'get' });
}

/* ============ 批1 Q1=B：工具开关矩阵（租户级覆盖 off/member/admin，未配=默认内置档） ============ */

/** 管理端工具开关行（SPECS 内置档 + 租户覆盖 + 生效档合成；多工具同档共进退） */
export interface AssistantToolGateRow {
  toolNames: string[];
  displayName: string;
  category: string;
  gateDesc: string;
  builtinLevel: number;
  /** 租户覆盖：null/空=未覆盖走默认；off=关闭；member=全员；admin=仅管理员 */
  override: string | null;
  /** 生效档：-1=本租户已关闭，0=全员，1=发布人及以上，2=仅管理员 */
  effective: number;
  /** 代码强制项（内置 admin 档，UI 不可调） */
  locked: boolean;
  /** 执行前需用户确认（ASK 档） */
  askConfirm: boolean;
  /** 能力风险档（管理页一键推荐按此推档位）：low=只读无副作用 / mid=会落数据 / high=出网或接外部服务 */
  riskLevel: 'low' | 'mid' | 'high';
}

export function getAssistantToolGate() {
  return request<AssistantToolGateRow[]>({ url: '/assistant/toolgate', method: 'get' });
}

export function saveAssistantToolGate(gate: Record<string, string>) {
  return request({ url: '/assistant/toolgate', method: 'post', data: gate });
}

/* ============ 工作台设置页·工具清单（成员可读；题1-3 全甲 2026-11-05） ============ */

/** 只读工具行：状态由后端按「模型实际看不看得见」推导，前端只做配色不做翻译 */
export interface AssistantToolRow {
  /** 平台工具=工具方法名；外部服务=mcp:<serverName> */
  key: string;
  displayName: string;
  /** 一句人话（TOOL_META.userDesc；外部服务=备注+只读/可写） */
  userDesc: string;
  category: string;
  riskLevel: 'low' | 'mid' | 'high';
  /** ready=可用 / waiting=等租户开启 / off=已停用 / admin=管理员限定 */
  status: 'ready' | 'waiting' | 'off' | 'admin';
  statusText: string;
  whoCanUse: string;
  kind: 'platform' | 'mcp';
  /** 真实调用次数（近 90 天，排除挂载记录）：只有外部服务有账本，0=还没调用过；平台工具恒 null */
  calls: number | null;
}

export function getAssistantToolCatalog() {
  return request<AssistantToolRow[]>({ url: '/assistant/tools', method: 'get' });
}

/* ============ 批2 Q2=A：MCP 外部工具试点（管理台「外部工具」页签） ============ */

/** 服务行（headers 只回键名——G4-#1 起值 AES 加密落库，键名是管理面唯一可见信息） */
export interface AssistantMcpServerRow {
  id: string;
  serverName: string;
  displayName: string | null;
  transportType: 'STDIO' | 'STREAMABLE_HTTP' | 'SSE';
  command: string | null;
  args: string | null;
  url: string | null;
  headerKeys: string;
  enabled: string;
  /** '1'=只读（试点约束），'0'=可写 */
  readOnly?: string;
  remark: string | null;
  updateTime: string | null;
}

/** 审计行（挂载/调用双态） */
export interface AssistantMcpCallLog {
  id: string;
  tenantId: string;
  userId: string;
  serverName: string;
  toolName: string | null;
  action: string;
  status: string;
  durationMs: number | null;
  errorMsg: string | null;
  createTime: string;
}

/** 成员可见的外部服务行（旧板题 2 乙）：清单 + 真实调用过的工具名 + 现在能不能用 */
export interface AssistantMcpMemberRow {
  serverName: string;
  displayName: string;
  transportType: string;
  readOnly: string;
  status: string;
  statusText: string;
  whoCanUse: string;
  tools: string[];
}

/** 成员只读清单（perm=smartdock:assistant:use）：只回已启用的服务 */
export function listAssistantMcpMembers() {
  return request<AssistantMcpMemberRow[]>({ url: '/assistant/mcp/member-list', method: 'get' });
}

export function listAssistantMcpServers() {
  return request<AssistantMcpServerRow[]>({ url: '/assistant/mcp/list', method: 'get' });
}

export function saveAssistantMcpServer(data: Partial<AssistantMcpServerRow> & { headers?: string }) {
  return request({ url: '/assistant/mcp/save', method: 'post', data });
}

export function toggleAssistantMcpServer(id: string, enabled: string) {
  return request({ url: '/assistant/mcp/toggle', method: 'post', params: { id, enabled } });
}

export function deleteAssistantMcpServer(id: string) {
  return request({ url: '/assistant/mcp/delete', method: 'post', params: { id } });
}

export function pageAssistantMcpCallLog(params: {
  serverName?: string;
  /** true=只看真实调用与失败（排除建会话的挂载成功/失败记录） */
  realOnly?: boolean;
  pageNum: number;
  pageSize: number;
}) {
  return request<{
    rows: AssistantMcpCallLog[];
    total: number;
    /** 同筛选口径的三格计数：全部 / 挂载记录 / 真实调用 */
    stats?: { all: number; mounts: number; real: number };
  }>({ url: '/assistant/mcp/calllog', method: 'get', params });
}

/* ============ 批4 Q11：助手公告（管理台发布/撤回 + 用户侧横幅） ============ */

/** 用户侧：当前租户最新一条生效公告（无=null 不渲染横幅） */
export interface AssistantAnnouncement {
  id: string;
  title: string;
  content: string;
  /** NORMAL=普通 / MAINTENANCE=维护（警示色调） */
  style: 'NORMAL' | 'MAINTENANCE';
  publishTime: string;
}

/** 管理端公告行（含已撤回） */
export interface AssistantAnnouncementRow extends AssistantAnnouncement {
  status: string;
  publishBy?: string;
}

export function getAssistantAnnouncementActive() {
  return request<AssistantAnnouncement | null>({ url: '/assistant/announcement/active', method: 'get' });
}

export function listAssistantAnnouncements() {
  return request<{ rows: AssistantAnnouncementRow[]; total: number }>({
    url: '/assistant/announcement/admin/list',
    method: 'get'
  });
}

export function publishAssistantAnnouncement(data: { id?: string; title: string; content?: string; style?: string }) {
  return request({ url: '/assistant/announcement/admin/publish', method: 'post', data });
}

export function revokeAssistantAnnouncement(id: string) {
  return request({ url: '/assistant/announcement/admin/revoke', method: 'post', params: { id } });
}

/* ===== Q6 会话管理 ===== */

/** 删除会话（子计划 §5：POST /conversation/{id}/delete 软删 del_flag='2'，列表 / 归档 / by-thread 不再返回） */
export function deleteConversation(conversationId: number | string) {
  return request({ url: `/assistant/conversation/${conversationId}/delete`, method: 'post' });
}

/** 批量恢复已归档会话（POST /conversation/batch-restore，body { ids }，返回成功条数） */
export function batchRestoreConversations(ids: Array<number | string>) {
  return request<number>({ url: '/assistant/conversation/batch-restore', method: 'post', data: { ids } });
}

/** 批量删除会话（POST /conversation/batch-delete，body { ids }，软删，返回软删条数） */
export function batchDeleteConversations(ids: Array<number | string>) {
  return request<number>({ url: '/assistant/conversation/batch-delete', method: 'post', data: { ids } });
}

/** 删除本人全部已归档会话（POST /conversation/delete-all-archived，返回软删条数） */
export function deleteAllArchivedConversations() {
  return request<number>({ url: '/assistant/conversation/delete-all-archived', method: 'post' });
}

/* ===== Q8 编辑与分享 ===== */
// 2026-12-27 对齐 ZCode 工作包 E（契约见子计划 §5）。统一前缀 /assistant；写操作只作用于本人会话，异主 404。

export type EditWorkspaceMode = 'preserve' | 'rewind';

/** 回退预检：平台没有安全回退机制时 supported=false + 用户可读原因 */
export interface RewindPreflightVo {
  supported: boolean;
  reason?: string;
  blocked: boolean;
  files: Array<{ path: string; safe: boolean; reason?: string }>;
}

/** 回退预检（不改任何状态）：messageId 必须是该会话最后一条用户消息 */
export function rewindPreflight(conversationId: number | string, messageId: number | string) {
  return request<RewindPreflightVo>({
    url: `/assistant/conversation/${conversationId}/rewind/preflight`,
    method: 'post',
    data: { messageId },
    custom: { silent: true }
  });
}

/** 执行回退：该条及其后消息标记退出当前对话（append-only，不物理删）；workspaceMode=rewind 当前会被后端拒绝 */
export function rewindConversation(
  conversationId: number | string,
  messageId: number | string,
  workspaceMode: EditWorkspaceMode
) {
  return request<{ ok: boolean; cutCount: number }>({
    url: `/assistant/conversation/${conversationId}/rewind`,
    method: 'post',
    data: { messageId, workspaceMode },
    custom: { silent: true }
  });
}

export type SharePermissionVo = 'view' | 'import';

export interface ShareCreatePayload {
  conversationId: number | string;
  title?: string;
  permission: SharePermissionVo;
  expiresInDays?: 1 | 7 | 30 | 90;
  turnIndexes?: number[];
  confirmedNoSensitive: true;
}

export interface ConversationShareRow {
  id: number | string;
  conversationId: number | string;
  title: string;
  token: string;
  permission: string;
  turnIndexes?: number[] | null;
  expiresAt?: string | null;
  revokedAt?: string | null;
  lastAccessTime?: string | null;
  accessCount?: number | null;
  createTime?: string | null;
  revoked: boolean;
  expired: boolean;
}

/** 创建分享链接：返回 id / token / 公开页绝对地址 */
export function createConversationShare(data: ShareCreatePayload) {
  return request<{ id: number | string; token: string; url: string }>({
    url: '/assistant/share',
    method: 'post',
    data,
    custom: { silent: true }
  });
}

/** 我的分享（分页）：返回 { rows, total } */
export function listMyShares(params?: { keyword?: string; pageNum?: number; pageSize?: number }) {
  return request<{ rows: ConversationShareRow[]; total: number }>({
    url: '/assistant/share/mine',
    method: 'get',
    params
  });
}

/** 分享可选回合（服务端权威回合序号，与公开页/分享过滤同一口径） */
export interface ShareTurnOptionRow {
  index: number;
  messageId: number | string;
  prompt: string;
  summary: string;
  completed: boolean;
}

export function listConversationShareTurns(conversationId: number | string) {
  return request<ShareTurnOptionRow[]>({
    url: '/assistant/share/turns',
    method: 'get',
    params: { conversationId },
    custom: { silent: true }
  });
}

/** 撤销分享（链接立即失效；未过期可恢复） */
export function revokeConversationShare(id: number | string) {
  return request({ url: `/assistant/share/${id}/revoke`, method: 'post', custom: { silent: true } });
}

/** 恢复已撤销且未过期的分享 */
export function restoreConversationShare(id: number | string) {
  return request({ url: `/assistant/share/${id}/restore`, method: 'post', custom: { silent: true } });
}

/** 删除分享记录（不可恢复） */
export function deleteConversationShare(id: number | string) {
  return request({ url: `/assistant/share/${id}`, method: 'delete', custom: { silent: true } });
}

export interface PublicShareTurn {
  index: number;
  role: 'user' | 'assistant';
  content: string;
  createTime?: string;
}

export interface PublicShareVo {
  title: string;
  permission: string;
  expiresAt?: string | null;
  ownerNickname?: string;
  turns: PublicShareTurn[];
}

/** 公开只读页取数（免登；撤销 / 过期 / 不存在一律失败，不区分原因） */
export function getPublicShare(token: string) {
  return request<PublicShareVo>({
    url: `/assistant/public/share/${encodeURIComponent(token)}`,
    method: 'get',
    custom: { silent: true }
  });
}

/** 登录后导入分享（仅 permission=import 可用）：复制选中回合为我的新会话；threadId 用于工作台 ?thread= 深链直接打开 */
export function importPublicShare(token: string) {
  return request<{ conversationId: number | string; threadId?: string }>({
    url: `/assistant/public/share/${encodeURIComponent(token)}/import`,
    method: 'post',
    custom: { silent: true }
  });
}

/* ===== Q10 置顶与未读 ===== */
/** 置顶 / 取消置顶本人会话（服务端持久化，跨设备生效；草稿会话不允许置顶） */
export function pinConversation(id: number | string, pinned: boolean) {
  return request({ url: `/assistant/conversation/${id}/pin`, method: 'post', data: { pinned }, custom: { silent: true } });
}

/** 标记本人会话已读（打开会话 / 清除未读点；服务端更新 last_read_at） */
export function markConversationRead(id: number | string) {
  return request({ url: `/assistant/conversation/${id}/read`, method: 'post', custom: { silent: true } });
}

/** Q10-06：刷新恢复按 threadId 拉回不在首屏 50 条里的会话——找不到不弹全局错误，由调用方降级新草稿 */
export function getConversationByThreadSilent(threadId: string) {
  return request({
    url: '/assistant/conversation/by-thread',
    method: 'get',
    params: { threadId },
    custom: { silent: true }
  });
}
