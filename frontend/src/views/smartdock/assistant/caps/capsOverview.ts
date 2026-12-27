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

export interface CapsOverviewInput {
  counts: CapsOverviewCounts;
  loading: boolean;
  canAutomation: boolean;
  canAudit: boolean;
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

export function buildCapsOverviewItems(input: CapsOverviewInput): CapsOverviewItem[] {
  const c = input.counts;
  const items: CapsOverviewItem[] = [
    {
      key: 'skills',
      label: '技能',
      icon: 'sparkles',
      count: c.skills,
      countText: countText(c.skills, input.loading),
      actionLabel: '去设置管理',
      to: '/agent/settings?s=skills'
    },
    {
      key: 'tools',
      label: '工具',
      icon: 'wrench',
      count: c.tools,
      countText: countText(c.tools, input.loading),
      actionLabel: '去设置管理',
      to: '/agent/settings?s=tools'
    },
    {
      key: 'mcp',
      label: 'MCP',
      icon: 'globe',
      count: c.mcp,
      countText: countText(c.mcp, input.loading),
      actionLabel: '去设置管理',
      to: '/agent/settings?s=mcp'
    },
    {
      key: 'knowledge',
      label: '知识库',
      icon: 'book',
      count: c.knowledge,
      countText: countText(c.knowledge, input.loading),
      actionLabel: '去设置管理',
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
