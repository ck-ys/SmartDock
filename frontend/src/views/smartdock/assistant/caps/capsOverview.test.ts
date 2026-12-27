import { describe, expect, it } from 'vitest';
import { buildCapsOverviewItems } from './capsOverview';

describe('能力中心概览（Q4 方案 1）纯函数', () => {
  const base = { skills: 30, tools: 24, mcp: 0, knowledge: 1, automation: 1 };

  it('五项能力按固定顺序展示，四项去设置对应分节、自动化仍走 /agent/automation', () => {
    const items = buildCapsOverviewItems({ counts: base, loading: false, canAutomation: true, canAudit: false });
    expect(items.map((i) => i.label)).toEqual(['技能', '工具', 'MCP', '知识库', '自动化']);
    expect(items.map((i) => i.to)).toEqual([
      '/agent/settings?s=skills',
      '/agent/settings?s=tools',
      '/agent/settings?s=mcp',
      '/agent/settings?s=knowledge',
      '/agent/automation'
    ]);
    expect(items.slice(0, 4).every((i) => i.actionLabel === '去设置管理')).toBe(true);
    expect(items.map((i) => i.countText)).toEqual(['30 个', '24 个', '0 个', '1 个', '1 个']);
  });

  it('加载中显示「读取中…」，单项读失败显示「读取失败」', () => {
    const loading = buildCapsOverviewItems({ counts: { ...base, skills: null }, loading: true, canAutomation: true, canAudit: false });
    expect(loading[0].countText).toBe('读取中…');
    const failed = buildCapsOverviewItems({ counts: { ...base, tools: null }, loading: false, canAutomation: true, canAudit: false });
    expect(failed[1].countText).toBe('读取失败');
    const hidden = buildCapsOverviewItems({ counts: base, loading: false, canAutomation: false, canAudit: false });
    expect(hidden.map((i) => i.key)).not.toContain('automation');
  });

  it('审计没有设置分节：有审计权限时概览保留审计入口指向现有审计页', () => {
    const items = buildCapsOverviewItems({ counts: base, loading: false, canAutomation: true, canAudit: true });
    const audit = items.find((i) => i.key === 'audit');
    expect(audit).toBeDefined();
    expect(audit?.to).toBe('/ai/assistant-audit');
    const noAudit = buildCapsOverviewItems({ counts: base, loading: false, canAutomation: true, canAudit: false });
    expect(noAudit.some((i) => i.key === 'audit')).toBe(false);
  });
});
