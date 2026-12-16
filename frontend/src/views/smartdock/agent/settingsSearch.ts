/**
 * 工作台设置页搜索索引（ZCode 参考模仿 Q3-1）。
 *
 * 只索引固定设置行（标题 + 说明 + 少量关键词），不索引动态资源、密钥或配置值。
 * 纯函数：空查询返回全部；命中不区分大小写；结果保持索引顺序。
 */
export type SettingsSearchSection = 'general' | 'appearance' | 'memory' | 'security' | 'deploy' | 'link';

export interface SettingsSearchEntry {
  id: string;
  section: SettingsSearchSection;
  title: string;
  desc: string;
  keywords?: string;
  /** section=link 时的去处（能力中心等） */
  to?: string;
}

export const SETTINGS_SECTION_LABEL: Record<SettingsSearchSection, string> = {
  general: '常规',
  appearance: '外观',
  memory: '记忆',
  security: '账号与安全',
  deploy: '部署',
  link: '能力中心'
};

export const SETTINGS_SEARCH_INDEX: SettingsSearchEntry[] = [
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
    desc: '助手查数据、调工具的过程明细默认摊开或收起',
    keywords: 'tool 工具调用 展开 过程'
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
    id: 'theme-mode',
    section: 'appearance',
    title: '主题',
    desc: '跟随系统 / 浅色 / 深色，只影响本机；工作台固定 ZCode 色板',
    keywords: 'theme 主题 外观 深色 浅色 跟随系统 dark light zcode'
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
    desc: '查看已记多少条，并跳到记忆页管理',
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
    desc: '修改当前账号的登录密码',
    keywords: 'password 密码 修改 安全'
  },
  {
    id: 'deployment-mode',
    section: 'deploy',
    title: '部署形态',
    desc: '切换 Solo / Shared / Org，查看升级与降级条件',
    keywords: 'deploy 部署 形态 solo shared org 升级 降级',
    to: '/agent/deployment'
  },
  {
    id: 'cap-skills',
    section: 'link',
    title: '技能',
    desc: '助手按需取用的操作手册',
    keywords: 'skill 技能 能力中心',
    to: '/agent/caps?s=skills'
  },
  {
    id: 'cap-tools',
    section: 'link',
    title: '工具',
    desc: '每一轮助手能拿到的工具与权限',
    keywords: 'tool 工具 能力中心',
    to: '/agent/caps?s=tools'
  },
  {
    id: 'cap-mcp',
    section: 'link',
    title: 'MCP 服务',
    desc: '外部服务挂了几个、谁能用',
    keywords: 'mcp 外部 服务 能力中心',
    to: '/agent/caps?s=mcp'
  },
  {
    id: 'cap-audit',
    section: 'link',
    title: '审计',
    desc: '写操作审计与工具调用日志',
    keywords: 'audit 审计 日志 能力中心',
    to: '/agent/caps?s=audit'
  }
];

export function filterSettingsSearch(query: string, index: SettingsSearchEntry[] = SETTINGS_SEARCH_INDEX): SettingsSearchEntry[] {
  const q = String(query ?? '').trim().toLowerCase();
  if (!q) return [...index];
  const words = q.split(/\s+/).filter(Boolean);
  return index.filter((e) => {
    const hay = `${e.title} ${e.desc} ${e.keywords ?? ''} ${SETTINGS_SECTION_LABEL[e.section]}`.toLowerCase();
    return words.every((w) => hay.includes(w));
  });
}
