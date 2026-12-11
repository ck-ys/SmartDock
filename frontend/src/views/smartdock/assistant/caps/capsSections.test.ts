import { describe, expect, it } from 'vitest';
import { CAP_SECTIONS, auditCardCount, isCapSection, legacyCapsSection, normalizeCapSection, shouldPrefetchSkillCount } from './capsSections';

/**
 * Q7 能力中心分节口径（纯函数）：
 * 六节顺序固定、旧设置页深链只认四个老值、审计/自动化按权限裁剪。
 */
describe('能力中心分节口径', () => {
  it('六节顺序固定：技能、工具、MCP、记忆、审计、自动化', () => {
    expect(CAP_SECTIONS).toEqual(['skills', 'tools', 'mcp', 'memory', 'audit', 'automation']);
    for (const s of CAP_SECTIONS) expect(isCapSection(s)).toBe(true);
    expect(isCapSection('overview')).toBe(false);
    expect(isCapSection(null)).toBe(false);
  });

  it('旧设置页深链：skills / tools / mcp / audit 转到同分节，general 与 memory 不转', () => {
    expect(legacyCapsSection('skills')).toBe('skills');
    expect(legacyCapsSection('tools')).toBe('tools');
    expect(legacyCapsSection('mcp')).toBe('mcp');
    expect(legacyCapsSection('audit')).toBe('audit');
    expect(legacyCapsSection('memory')).toBeNull();
    expect(legacyCapsSection('general')).toBeNull();
  });

  it('按权限裁剪：无审计权看不到 audit，无自动化权看不到 automation', () => {
    const opts = { canAudit: false, canAutomation: true };
    expect(normalizeCapSection('audit', opts)).toBeNull();
    expect(normalizeCapSection('automation', opts)).toBe('automation');
    expect(normalizeCapSection('tools', opts)).toBe('tools');
    expect(normalizeCapSection('audit', { canAudit: true, canAutomation: false })).toBe('audit');
    expect(normalizeCapSection('automation', { canAudit: true, canAutomation: false })).toBeNull();
  });

  it('非法值一律 null（页面回默认分节并清地址）', () => {
    expect(normalizeCapSection('', { canAudit: true, canAutomation: true })).toBeNull();
    expect(normalizeCapSection('skills ', { canAudit: true, canAutomation: true })).toBeNull();
    expect(normalizeCapSection(undefined, { canAudit: true, canAutomation: true })).toBeNull();
  });

  it('审计节计数跟实际卡片走：只有一项权限就是 1 张，两项都有才是 2 张', () => {
    expect(auditCardCount(true, true)).toBe(2);
    expect(auditCardCount(true, false)).toBe(1);
    expect(auditCardCount(false, true)).toBe(1);
    expect(auditCardCount(false, false)).toBe(0);
  });

  it('首屏就是技能节且可编辑时不预取技能数（SkillLibrary 会回传）', () => {
    expect(shouldPrefetchSkillCount('skills', true)).toBe(false);
    expect(shouldPrefetchSkillCount('skills', false)).toBe(true);
    expect(shouldPrefetchSkillCount('tools', true)).toBe(true);
  });
});
