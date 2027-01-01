/**
 * 能力中心概览（Q4 方案 1，2026-12-27）纯函数：只摆各能力数量与状态 + 入口。
 * 技能 / 工具 / MCP / 知识库去设置对应分节；自动化仍走工作台自动化页；审计保留入口指向现有审计页。
 */
export type CapsOverviewKey = 'skills' | 'tools' | 'mcp' | 'knowledge' | 'automation' | 'audit';

export interface CapsOverviewCounts {
  skills: number | null;
  tools: number | null;
  mcp: number | null;
  knowledge: number | null;
  automation: number | null;
}

export type CapsCountKey = keyof CapsOverviewCounts;

/**
 * Q6-1（D22）：单卡读取失败时清掉该卡上次数值（变成 null → 显示「读取失败」），
 * 不能把上一次的数字继续当真；其它卡的成功值（包括 0）原样保留。
 */
export function markCapsCountFailed(counts: CapsOverviewCounts, key: CapsCountKey): CapsOverviewCounts {
  return { ...counts, [key]: null };
}

export interface CapsOverviewInput {
  counts: CapsOverviewCounts;
  loading: boolean;
  canAutomation: boolean;
  canAudit: boolean;
  /** 知识库尚未配置连接（区别于读取故障）：卡片显示 0 个 · 尚未连接 + 去配置 */
  knowledgeUnconfigured?: boolean;
}

export interface CapsOverviewItem {
  key: CapsOverviewKey;
  label: string;
  icon: string;
  count: number | null;
  countText: string;
  actionLabel: string;
  to: string;
}

function countText(count: number | null, loading: boolean): string {
  if (loading) return '读取中…';
  if (count === null) return '读取失败';
  return `${count} 个`;
}

/** code=400 且提示「尚未配置知识库连接」= 租户还没配连接，不是接口坏了 */
export function isKbUnconfiguredError(err: unknown): boolean {
  const code = (err as { code?: unknown })?.code;
  const msg = String((err as { message?: unknown })?.message ?? (err as { msg?: unknown })?.msg ?? '');
  return Number(code) === 400 && msg.includes('尚未配置知识库连接');
}

export function buildCapsOverviewItems(input: CapsOverviewInput): CapsOverviewItem[] {
  const c = input.counts;
  const items: CapsOverviewItem[] = [
    {
      key: 'skills',
      label: '技能',
      icon: 'sparkles',
      count: c.skills,
      countText: countText(c.skills, input.loading),
      actionLabel: '查看技能',
      to: '/agent/settings?s=skills'
    },
    {
      key: 'tools',
      label: '工具',
      icon: 'wrench',
      count: c.tools,
      countText: countText(c.tools, input.loading),
      actionLabel: '查看工具',
      to: '/agent/settings?s=tools'
    },
    {
      key: 'mcp',
      label: 'MCP',
      icon: 'globe',
      count: c.mcp,
      countText: countText(c.mcp, input.loading),
      actionLabel: '查看服务',
      to: '/agent/settings?s=mcp'
    },
    {
      key: 'knowledge',
      label: '知识库',
      icon: 'book',
      count: input.knowledgeUnconfigured ? 0 : c.knowledge,
      countText: input.knowledgeUnconfigured && !input.loading ? '0 个 · 尚未连接' : countText(c.knowledge, input.loading),
      actionLabel: input.knowledgeUnconfigured ? '去配置' : '查看文档',
      to: '/agent/settings?s=knowledge'
    }
  ];
  if (input.canAutomation) {
    items.push({
      key: 'automation',
      label: '自动化',
      icon: 'timer',
      count: c.automation,
      countText: countText(c.automation, input.loading),
      actionLabel: '打开自动化',
      to: '/agent/automation'
    });
  }
  if (input.canAudit) {
    items.push({
      key: 'audit',
      label: '审计',
      icon: 'clipboard',
      count: null,
      countText: '查看记录',
      actionLabel: '查看审计',
      to: '/ai/assistant-audit'
    });
  }
  return items;
}
