/**
 * 工作台设置页搜索索引（ZCode 参考模仿 Q3-1；Q4-1 起全部条目留在设置壳内分节，不再有外链）。
 *
 * 只索引固定设置行（标题 + 说明 + 少量关键词），不索引动态资源、密钥或配置值。
 * 纯函数：空查询返回全部；命中不区分大小写；结果保持索引顺序。
 */
export type SettingsSearchSection =
  | 'general'
  | 'model'
  | 'appearance'
  | 'memory'
  | 'security'
  | 'data'
  | 'tenant'
  | 'deployment'
  | 'subagents'
  | 'behavior'
  | 'skills'
  | 'tools'
  | 'mcp'
  | 'knowledge'
  | 'audit'
  | 'runtime';

export interface SettingsSearchEntry {
  id: string;
  section: SettingsSearchSection;
  title: string;
  desc: string;
  keywords?: string;
}

export interface SettingsSearchFilterOptions {
  /** cap-audit 按 canAudit 过滤（无权限不显示） */
  canAudit?: boolean;
  /** 环境与运行：hidden 时从搜索隐藏（租户管理员 / 普通成员） */
  runtimeAccess?: 'edit' | 'readonly' | 'hidden';
  /** Q4-1 起模型设置对普通成员也是真实只读页，不再按 canManageModels 过滤；保留字段兼容调用方 */
  canManageModels?: boolean;
}

export const SETTINGS_SECTION_LABEL: Record<SettingsSearchSection, string> = {
  general: '常规',
  model: '模型设置',
  appearance: '外观',
  memory: '记忆',
  security: '账号与安全',
  data: '数据与统计',
  tenant: '租户管理',
  deployment: '部署',
  subagents: '子智能体',
  behavior: '行为与工具',
  skills: '技能',
  tools: '工具',
  mcp: 'MCP',
  knowledge: '知识库',
  audit: '审计',
  runtime: '沙箱环境'
};

export const SETTINGS_SEARCH_INDEX: SettingsSearchEntry[] = [
  {
    id: 'answer-preference',
    section: 'general',
    title: '回答偏好',
    desc: '告诉主助手平时怎么回答你（最多 200 字），写进主助手提示词',
    keywords: '人设 persona 偏好 风格 语气 格式 简短 提示词'
  },
  {
    id: 'send-key',
    section: 'general',
    title: '发送键',
    desc: 'Enter 发送或 Ctrl+Enter 发送；另一种组合始终换行',
    keywords: 'enter ctrl 回车 换行'
  },
  {
    id: 'stream-output',
    section: 'general',
    title: '流式输出',
    desc: '边生成边出字，或等这一轮跑完一次性显示',
    keywords: 'stream 流式 输出 滚动'
  },
  {
    id: 'tools-open',
    section: 'general',
    title: '工具调用默认展开',
    desc: '助手查数据、调工具的过程行默认摊开或收起明细',
    keywords: 'tool 工具调用 展开 过程 过程明细'
  },
  {
    id: 'show-thinking',
    section: 'general',
    title: '过程显示',
    desc: '展开每条回复的思考过程，或默认收起点哪条开哪条',
    keywords: 'think 思考 过程 显示 展开 折叠 回复'
  },
  {
    id: 'auto-retry',
    section: 'general',
    title: '失败时自动重试',
    desc: '网络抖动或服务临时 5xx 时自动再试 1 次',
    keywords: 'retry 重试 失败 网络'
  },
  {
    id: 'motion',
    section: 'general',
    title: '动效强度',
    desc: '跟随系统、标准或减弱，控制折叠滑入等动画',
    keywords: 'motion 动画 动效 减少动态效果'
  },
  {
    id: 'answer-size',
    section: 'general',
    title: '回答字号',
    desc: '只放大助手的回答正文，不改用户消息和按钮',
    keywords: 'font 字号 大号 正文'
  },
  {
    id: 'ask-auto-continue',
    section: 'general',
    title: '提问自动继续',
    desc: '助手反问且你没空答时，5 分钟后按稳妥默认继续',
    keywords: 'ask 提问 自动继续 反问'
  },
  {
    id: 'model-settings',
    section: 'model',
    title: '模型设置',
    desc: '管理员可配钥匙、拉取或添加模型、启停模型；普通成员只读查看可用模型',
    keywords: 'model provider api key 模型 厂商 钥匙 接入 上下文'
  },
  {
    id: 'theme-mode',
    section: 'appearance',
    title: '主题',
    desc: '5 套工作台外观主题，只保存本机；企业后台与登录页不跟随',
    keywords: 'theme 主题 外观 深色 浅色 dark light zcode 原版 方案一 方案二 方案三 纸墨 冷白'
  },
  {
    id: 'memory-enabled',
    section: 'memory',
    title: '记住我的偏好',
    desc: '关掉后不再把记忆发给模型，也不保存新的',
    keywords: 'memory 记忆 偏好 开关'
  },
  {
    id: 'memory-usage',
    section: 'memory',
    title: '记忆条数',
    desc: '查看已记多少条，并在设置壳内管理记忆',
    keywords: 'memory 记忆 条数 上限'
  },
  {
    id: 'default-pwd-reminder',
    section: 'security',
    title: '默认密码提醒',
    desc: '关闭或恢复登录时对默认密码的提醒',
    keywords: 'password 密码 默认密码 提醒 安全'
  },
  {
    id: 'change-password',
    section: 'security',
    title: '登录密码',
    desc: '在账号与安全分节内修改当前账号的登录密码',
    keywords: 'password 密码 修改 安全'
  },
  {
    id: 'data-retention',
    section: 'security',
    title: '我的数据保留多久',
    desc: '消息、会话、写操作记录和工作区文件的保留期，以及导出或删除我的数据',
    keywords: 'retention 保留 过期 清理 导出 删除 我的数据 安全 隐私'
  },
  {
    id: 'clear-local-cache',
    section: 'security',
    title: '清空本机缓存',
    desc: '定位到本机缓存设置，清空前仍需确认。',
    keywords: 'cache 缓存 清空 本机 浏览器 本地 偏好 草稿 收藏 上次现场'
  },
  {
    id: 'my-shares',
    section: 'data',
    title: '分享',
    desc: '管理分享出去的对话链接：停止、恢复或删除',
    keywords: 'share 分享 链接 导入 只读 撤销 停止 对话'
  },
  {
    id: 'tenant-admin-links',
    section: 'tenant',
    title: '租户管理',
    desc: '租户模型与钥匙、成员与角色、额度设计、计费与钱包等管理入口',
    keywords: 'tenant 租户 管理 成员 角色 额度 计费 钱包 模型 钥匙 平台'
  },
  {
    id: 'deployment-mode',
    section: 'deployment',
    title: '部署形态',
    desc: '在设置壳内切换单人部署 / 团队部署 / 组织部署，查看升级与降级条件',
    keywords: 'deploy 部署 形态 solo shared org 升级 降级 平台级'
  },
  {
    id: 'cap-subagents',
    section: 'subagents',
    title: '子智能体',
    desc: '管理员可新建、编辑、启停或删除子智能体；成员只读可见本租户自定义与内置子智能体',
    keywords: 'subagent 子智能体 子代理 派活 自定义 内置 模型 推理档 工具 提示词 AGENTS'
  },
  {
    id: 'cap-behavior',
    section: 'behavior',
    title: '行为与工具',
    desc: '子智能体是否总在后台运行，以及联网搜索今日用量与每回合、每会话上限（只读）',
    keywords: 'behavior 行为 工具 后台运行 联网 搜索 用量 额度 配额 websearch'
  },
  {
    id: 'cap-skills',
    section: 'skills',
    title: '技能',
    desc: '助手按需取用的操作手册；成员只读可见，管理员可搜索、启停、导入外部技能或新建',
    keywords: 'skill 技能 技能库 导入 新建 启停 来源 只读'
  },
  {
    id: 'cap-tools',
    section: 'tools',
    title: '工具',
    desc: '每一轮助手能拿到的工具与权限；不可单独启停，只受接口权限与租户开关控制',
    keywords: 'tool 工具 风险 权限 只读 调用 能力中心'
  },
  {
    id: 'cap-mcp',
    section: 'mcp',
    title: 'MCP',
    desc: '外部服务（MCP）给助手带来的额外能力；平台级配置，管理员可注册、启停与删除，成员只读可见',
    keywords: 'mcp 外部 服务 注册 连接 平台级 只读 能力中心'
  },
  {
    id: 'cap-knowledge',
    section: 'knowledge',
    title: '知识库',
    desc: '连接外部知识库（WeKnora），选择允许专家使用的知识库，并在本页上传、查看解析状态或删除文档',
    keywords: 'knowledge kb 知识库 外接 连接 WeKnora RAGFlow MaxKB Langchain-Chatchat QAnything API Key 工作空间 文档 上传 解析 删除 重试'
  },
  {
    id: 'cap-audit',
    section: 'audit',
    title: '审计',
    desc: '写操作审计与工具调用日志',
    keywords: 'audit 审计 日志 能力中心'
  },
  {
    id: 'cap-runtime',
    section: 'runtime',
    title: '沙箱环境',
    desc: '查看沙箱状态、试跑一次与最近结果；总开关与资源参数在企业后台配置',
    keywords: 'runtime sandbox 环境 运行 沙箱 试跑 状态 监控 指标 cpu 内存 磁盘 软上限'
  }
];

export function filterSettingsSearch(
  query: string,
  index: SettingsSearchEntry[] = SETTINGS_SEARCH_INDEX,
  options: SettingsSearchFilterOptions = {}
): SettingsSearchEntry[] {
  let pool = index;
  if (options.canAudit === false) {
    pool = pool.filter((e) => e.section !== 'audit' && e.id !== 'cap-audit');
  }
  if (options.runtimeAccess === 'hidden') {
    pool = pool.filter((e) => e.section !== 'runtime' && e.id !== 'cap-runtime');
  }
  const q = String(query ?? '').trim().toLowerCase();
  if (!q) return [...pool];
  const words = q.split(/\s+/).filter(Boolean);
  return pool.filter((e) => {
    const hay = `${e.title} ${e.desc} ${e.keywords ?? ''} ${SETTINGS_SECTION_LABEL[e.section]}`.toLowerCase();
    return words.every((w) => hay.includes(w));
  });
}
