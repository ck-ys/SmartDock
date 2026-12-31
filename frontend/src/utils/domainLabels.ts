/**
 * 跨页「内部代码 → 人话」共享映射表（2026-12-29 页面缺陷审查 Q4/Q8 批）。
 *
 * 病根：同一类内部枚举在不同页面各写一份映射，漏一处就把数据库/后端的裸值直接
 * 印到用户眼前（服务码、风险事件、字段名、表名、事件名等）。
 * 口径：只做纯函数展示映射；未识别的值保留原文，不瞎编，不改变接口传参。
 */

export const SERVICE_CODE_LABELS: Readonly<Record<string, string>> = {
  AI_ASSISTANT_CHAT: 'AI 助手对话',
  AI_PROFILE_SCORE: '画像评分',
  AI_PROFILE_DIAGNOSE: '画像诊断',
  AI_FIELD_GENERATE: '字段生成',
  AI_SCORE_ENHANCE: '评分润色',
  AI_SCORE_RULE_RECOMMEND: '评分规则推荐',
  AI_PROFILE_EMBEDDING: '向量化',
  ADMIN_GIFT: '开户赠送',
  AI_CREDIT_SUBSCRIBE: '套餐与加油包订阅扣款',
  AI_CREDIT_BOOST: '加油包购买'
};

export const serviceCodeLabel = (code?: string | null): string => {
  const raw = String(code ?? '').trim();
  if (!raw) return '—';
  return SERVICE_CODE_LABELS[raw] || raw;
};

export const RISK_EVENT_TYPE_LABELS: Readonly<Record<string, string>> = {
  SENSITIVE_WORD: '敏感词命中',
  REPORTED: '人工举报',
  LOGIN_FAIL: '登录失败',
  HIGH_FREQ_API: '接口高频请求',
  UPLOAD_ABUSE: '上传滥用',
  TASK_CONTENT_RISK: '任务内容风险',
  FILE_REJECTED: '文件审核驳回'
};

export const riskEventTypeLabel = (type?: string | null): string => {
  const raw = String(type ?? '').trim();
  if (!raw) return '—';
  return RISK_EVENT_TYPE_LABELS[raw] || raw;
};

export const RISK_RULE_SCOPE_LABELS: Readonly<Record<string, string>> = {
  GLOBAL: '全局兜底策略',
  EVENT: '按事件类型累计'
};

export const riskRuleScopeLabel = (scope?: string | null): string => {
  const raw = String(scope ?? '').trim();
  if (!raw) return '—';
  return RISK_RULE_SCOPE_LABELS[raw] || '按事件类型累计';
};

export const SENSITIVE_CATEGORY_LABELS: Readonly<Record<string, string>> = {
  GENERAL: '通用',
  POLITICS: '涉政',
  ABUSE: '滥用'
};

export const sensitiveCategoryLabel = (category?: string | null): string => {
  const raw = String(category ?? '').trim();
  if (!raw) return '通用';
  return SENSITIVE_CATEGORY_LABELS[raw] || raw;
};

export const WHITELIST_TYPE_LABELS: Readonly<Record<string, string>> = {
  IP: 'IP 地址',
  USER: '用户白名单',
  DOMAIN: '域名'
};

export const whitelistTypeLabel = (type?: string | null): string => {
  const raw = String(type ?? '').trim();
  if (!raw) return '—';
  return WHITELIST_TYPE_LABELS[raw] || raw;
};

export const PROFILE_CALC_MODE_LABELS: Readonly<Record<string, string>> = {
  EVENT_AGG: '事件聚合',
  STRATEGY: '业务规则计算'
};

export const profileCalcModeLabel = (mode?: string | null): string => {
  const raw = String(mode ?? '').trim();
  if (!raw) return '—';
  return PROFILE_CALC_MODE_LABELS[raw] || raw;
};

export const PROFILE_RULE_STATUS_LABELS: Readonly<Record<string, string>> = {
  PUBLISHED: '已发布',
  DRAFT: '草稿',
  ARCHIVED: '已归档',
  DISABLED: '已停用'
};

export const profileRuleStatusLabel = (status?: string | null): string => {
  const raw = String(status ?? '').trim();
  if (!raw) return '—';
  return PROFILE_RULE_STATUS_LABELS[raw] || raw;
};

export const PROFILE_CONDITION_OP_LABELS: Readonly<Record<string, string>> = {
  GTE: '不低于',
  LTE: '不高于',
  GT: '高于',
  LT: '低于',
  EQ: '等于',
  NEQ: '不等于',
  IN: '属于',
  NOT_IN: '不属于',
  CONTAINS: '包含'
};

export const profileConditionOpLabel = (op?: string | null): string => {
  const raw = String(op ?? '').trim();
  if (!raw) return '—';
  return PROFILE_CONDITION_OP_LABELS[raw] || raw;
};

export const PROFILE_FIELD_LABELS: Readonly<Record<string, string>> = {
  totalScore: '总分',
  eventCount: '事件数',
  lastEventDays: '距上次事件天数'
};

export const profileFieldLabel = (field?: string | null): string => {
  const raw = String(field ?? '').trim();
  if (!raw) return '—';
  if (PROFILE_FIELD_LABELS[raw]) return PROFILE_FIELD_LABELS[raw];
  if (raw.startsWith('dimension.')) return `维度：${raw.slice('dimension.'.length)}`;
  if (raw.startsWith('property.')) return `属性：${raw.slice('property.'.length)}`;
  return raw;
};

export const PROFILE_IDENTITY_TYPE_LABELS: Readonly<Record<string, string>> = {
  user: '用户',
  anonymous: '访客'
};

export const profileIdentityTypeLabel = (type?: string | null): string => {
  const raw = String(type ?? '').trim();
  if (!raw) return '—';
  return PROFILE_IDENTITY_TYPE_LABELS[raw] || raw;
};

export const PROFILE_OPERATOR_LABELS: Readonly<Record<string, string>> = {
  AVG: '平均',
  SUM: '求和',
  MAX: '最大',
  MIN: '最小',
  COUNT: '计数',
  RATE: '比率'
};

export const profileOperatorLabel = (operator?: string | null): string => {
  const raw = String(operator ?? '').trim();
  if (!raw) return '—';
  return PROFILE_OPERATOR_LABELS[raw] || raw;
};

export const PROFILE_WINDOW_LABELS: Readonly<Record<string, string>> = {
  'rolling-30d': '近 30 天滚动',
  'rolling-7d': '近 7 天滚动',
  'all-time': '全部时间'
};

export const profileWindowLabel = (window?: string | null): string => {
  const raw = String(window ?? '').trim();
  if (!raw) return '—';
  return PROFILE_WINDOW_LABELS[raw] || raw;
};

export const ANALYTICS_EVENT_LABELS: Readonly<Record<string, string>> = {
  page_view: '页面浏览',
  search: '搜索',
  keyword: '搜索词',
  'user.login': '登录系统',
  'user.logout': '退出系统',
  page_leave: '离开页面',
  file_upload: '上传文件',
  task_submit: '提交任务'
};

export const analyticsEventLabel = (name?: string | null): string => {
  const raw = String(name ?? '').trim();
  if (!raw) return '—';
  if (ANALYTICS_EVENT_LABELS[raw]) return ANALYTICS_EVENT_LABELS[raw];
  if (raw.startsWith('dcs.')) return '业务采集事件';
  return raw;
};

export const ANALYTICS_DEVICE_LABELS: Readonly<Record<string, string>> = {
  desktop: '电脑',
  mobile: '手机',
  tablet: '平板',
  unknown: '未识别设备'
};

export const analyticsDeviceLabel = (device?: string | null): string => {
  const raw = String(device ?? '').trim().toLowerCase();
  if (!raw || raw === '(未知)' || raw === 'unknown') return '未识别设备';
  return ANALYTICS_DEVICE_LABELS[raw] || raw;
};

export const ANALYTICS_BROWSER_LABELS: Readonly<Record<string, string>> = {
  chrome: 'Chrome',
  safari: 'Safari',
  edge: 'Edge',
  firefox: 'Firefox',
  wechat: '微信内置浏览器'
};

export const analyticsBrowserLabel = (browser?: string | null): string => {
  const raw = String(browser ?? '').trim();
  if (!raw || raw === '(未知)' || raw.toLowerCase() === 'unknown') return '未识别浏览器';
  return ANALYTICS_BROWSER_LABELS[raw.toLowerCase()] || raw;
};

export const CLEANUP_TABLE_LABELS: Readonly<Record<string, string>> = {
  assistant_message: '助手消息',
  assistant_conversation: '助手会话',
  assistant_attachment: '会话附件',
  assistant_compaction: '上下文压缩记录',
  assistant_run_issue: '运行异常记录',
  assistant_memory: '助手记忆',
  assistant_memory_auto_task: '记忆整理任务',
  assistant_memory_consolidation_batch: '记忆整理批次',
  assistant_memory_pref: '记忆偏好设置',
  assistant_user_pref: '用户偏好设置',
  notice: '站内消息',
  automation: '自动化任务',
  automation_run: '自动化运行记录',
  assistant_subagent_run: '子智能体运行记录',
  assistant_subagent_event: '子智能体事件',
  assistant_web_search_log: '联网搜索日志',
  assistant_action_anonymized: '已匿名化操作记录',
  assistant_run_anonymized: '已匿名化运行记录'
};

export const cleanupTableLabel = (table?: string | null): string => {
  const raw = String(table ?? '').trim();
  if (!raw) return '未命名数据';
  return CLEANUP_TABLE_LABELS[raw] || raw;
};

export const NOTICE_TYPE_LABELS: Readonly<Record<string, string>> = {
  TASK_PUBLISHED: '新任务',
  SUBMITTED: '新提交',
  AUDIT_RESULT: '审核结果',
  TASK_DIGEST: '每日摘要',
  DAILY_DIGEST: '每日摘要',
  FILE_REVIEW_REJECT: '文件驳回',
  WALLET_LOW_BALANCE: '余额提醒',
  WALLET_EXHAUSTED: '余额耗尽',
  WALLET_RECONCILE_MISMATCH: '对账异常',
  PROFILE_REACH: '画像复核提醒',
  MODEL_HEALTH_DOWN: '模型异常',
  CREDIT_SUBSCRIPTION_EXPIRING: '订阅提醒',
  CREDIT_WEEK_EXHAUSTED: '额度提醒',
  CREDIT_WEEK_LOW: '额度提醒',
  CREDIT_BOTH_ZERO: '额度提醒',
  CREDIT_TANK_LOW: '额度提醒',
  CREDIT_BOOST_EXPIRING: '加油包到期',
  AUTOMATION: '自动化'
};

export const noticeTypeLabel = (type?: string | null): string => {
  const raw = String(type ?? '').trim();
  if (!raw) return '通知';
  return NOTICE_TYPE_LABELS[raw] || '通知';
};
