import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { buildCapsOverviewItems, markCapsCountFailed } from './capsOverview';

describe('能力中心概览（Q4 方案 1；Q6-1 改真实动作名）纯函数', () => {
  const base = { skills: 30, tools: 24, mcp: 0, knowledge: 1, automation: 1 };

  it('五项能力按固定顺序展示，动作写明查看对象，去向仍为设置分节 / 自动化页', () => {
    const items = buildCapsOverviewItems({ counts: base, loading: false, canAutomation: true, canAudit: false });
    expect(items.map((i) => i.label)).toEqual(['技能', '工具', 'MCP', '知识库', '自动化']);
    expect(items.map((i) => i.to)).toEqual([
      '/agent/settings?s=skills',
      '/agent/settings?s=tools',
      '/agent/settings?s=mcp',
      '/agent/settings?s=knowledge',
      '/agent/automation'
    ]);
    expect(items.map((i) => i.actionLabel)).toEqual(['查看技能', '查看工具', '查看服务', '查看文档', '打开自动化']);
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

describe('Q6-1 D22 单卡失败不拿旧值冒充当前值', () => {
  const stale = { skills: 142, tools: 24, mcp: 0, knowledge: 1, automation: 1 };

  it('markCapsCountFailed 只清失败那一张卡，其他卡的成功值（含 0）保持不动', () => {
    const failed = markCapsCountFailed(stale, 'tools');
    expect(failed).toEqual({ ...stale, tools: null });
    expect(failed).not.toBe(stale);
    expect(failed.mcp).toBe(0);
    expect(failed.skills).toBe(142);

    const items = buildCapsOverviewItems({ counts: failed, loading: false, canAutomation: true, canAudit: false });
    expect(items.find((i) => i.key === 'tools')?.countText).toBe('读取失败');
    expect(items.find((i) => i.key === 'mcp')?.countText).toBe('0 个');
    expect(items.find((i) => i.key === 'skills')?.countText).toBe('142 个');
  });

  it('接线守卫：能力中心每路失败都用 markCapsCountFailed 清掉对应卡', () => {
    const vue = fs.readFileSync(path.join(__dirname, 'index.vue'), 'utf8');
    expect(vue).toContain('markCapsCountFailed(');
    const fn = vue.slice(vue.indexOf('async function loadOverviewCounts'), vue.indexOf('type SecKey'));
    expect(fn).toMatch(/markCapsCountFailed\(ovCounts\.value,\s*key\)/);
    expect(fn).toContain("run('skills'");
    expect(fn).toContain("run('tools'");
    expect(fn).toContain("run('mcp'");
    expect(fn).toMatch(/markCapsCountFailed\(ovCounts\.value,\s*'knowledge'\)/);
    expect(fn).toMatch(/markCapsCountFailed\(ovCounts\.value,\s*'automation'\)/);
    expect(fn).not.toMatch(/catch\s*\{\s*failed = true;\s*\}/);
  });

  it('接线守卫：能力页引导使用 Q6-1 指定文案，概览入口不再写「去设置管理」', () => {
    const vue = fs.readFileSync(path.join(__dirname, 'index.vue'), 'utf8');
    expect(vue).toContain('查看可用的技能、工具和知识库，或打开自动化。');
    expect(vue).not.toContain('技能、工具、MCP、知识库、自动化——数量一览，要改到「设置」里。');
    expect(vue).not.toContain('去设置管理');
  });
});

describe('Q1.2 知识库未配置不是读取失败', () => {
  const base = { skills: 3, tools: 2, mcp: 1, knowledge: 0, automation: 1 };

  it('knowledgeUnconfigured=true：知识库卡显示 0 个 · 尚未连接，按钮为「去配置」指向设置知识库分节，其余卡片不受影响', () => {
    const items = buildCapsOverviewItems({
      counts: base,
      loading: false,
      canAutomation: true,
      canAudit: false,
      knowledgeUnconfigured: true
    });
    const kb = items.find((i) => i.key === 'knowledge')!;
    expect(kb.count).toBe(0);
    expect(kb.countText).toBe('0 个 · 尚未连接');
    expect(kb.actionLabel).toBe('去配置');
    expect(kb.to).toBe('/agent/settings?s=knowledge');
    expect(items[0].countText).toBe('3 个');
  });

  it('isKbUnconfiguredError / 接线守卫：code 400「尚未配置知识库连接」映射未配置态，不置 ovFailed，成员 getKbConnection 返回 null 也走未配置态', async () => {
    const { isKbUnconfiguredError } = await import('./capsOverview');
    expect(isKbUnconfiguredError({ code: 400, message: '尚未配置知识库连接' })).toBe(true);
    expect(isKbUnconfiguredError({ code: 400, message: '请求参数错误' })).toBe(false);
    expect(isKbUnconfiguredError({ code: 502, message: '尚未配置知识库连接' })).toBe(false);
    expect(isKbUnconfiguredError(new Error('network'))).toBe(false);

    const fs = await import('node:fs');
    const path = await import('node:path');
    const vue = fs.readFileSync(path.join(__dirname, 'index.vue'), 'utf8');
    expect(vue).toContain('knowledgeUnconfigured');
    expect(vue).toContain('isKbUnconfiguredError(');
    expect(vue).toMatch(/if \(!res\) \{[\s\S]*?knowledgeUnconfigured[\s\S]*?\} else \{[\s\S]*?allowedKbIds/);
  });
});
