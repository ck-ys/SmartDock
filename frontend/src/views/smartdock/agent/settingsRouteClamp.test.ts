import { describe, expect, it } from 'vitest';
import { clampSettingsSection, type ClampSettingsSectionCtx } from './settingsScope';

/**
 * P2-04：手输地址 / 外部链接带 ?s= 进设置页时，分节要按「权限 + 分节归属的作用域」纠偏，
 * 不能绕过左栏的规则（比如成员手输 ?s=skills&scope=tenant 把团队·公司的技能分节摆到租户作用域下）。
 */
function ctx(over: Partial<ClampSettingsSectionCtx>): ClampSettingsSectionCtx {
  return {
    runtimeAccess: 'edit',
    canAudit: true,
    canManageModels: true,
    sectionAllowed: () => true,
    fallback: 'general',
    ...over
  };
}

describe('按地址进来的分节纠偏（P2-04）', () => {
  it('正常分节原样通过', () => {
    expect(clampSettingsSection('skills', ctx({}))).toBe('skills');
    expect(clampSettingsSection('runtime', ctx({}))).toBe('runtime');
    expect(clampSettingsSection('general', ctx({}))).toBe('general');
  });

  it('环境页对当前身份不可见：落租户分节（与原行为一致）', () => {
    expect(clampSettingsSection('runtime', ctx({ runtimeAccess: 'hidden', fallback: 'tenant' }))).toBe('tenant');
  });

  it('没有审计权限：落所在作用域的默认分节', () => {
    expect(clampSettingsSection('audit', ctx({ canAudit: false, fallback: 'skills' }))).toBe('skills');
  });

  it('Q4-1 有意变更：普通成员 canManageModels=false 时 model 不再落回 fallback（成员可看只读模型页）', () => {
    expect(clampSettingsSection('model', ctx({ canManageModels: false, fallback: 'skills' }))).toBe('model');
    expect(clampSettingsSection('model', ctx({ canManageModels: false, sectionAllowed: (k) => k !== 'model', fallback: 'skills' }))).toBe('skills');
  });

  it('手输 ?s=skills&scope=tenant：分节不属于当前作用域，落默认分节，不许绕过左栏规则', () => {
    const onlyTenant = (k: string) => k === 'tenant' || k === 'deployment' || k === 'runtime';
    expect(clampSettingsSection('skills', ctx({ sectionAllowed: onlyTenant, fallback: 'tenant' }))).toBe('tenant');
    expect(clampSettingsSection('tools', ctx({ sectionAllowed: onlyTenant, fallback: 'tenant' }))).toBe('tenant');
  });

  it('默认分节自己也过一遍归属检查，循环兜底后原样返回（不死循环）', () => {
    // fallback 也不被允许：保持 fallback（调用方给的 fallback 一定是当前作用域的合法分节，这里只保证不乱跳、不卡死）
    expect(clampSettingsSection('skills', ctx({ sectionAllowed: () => false, fallback: 'tenant' }))).toBe('tenant');
  });

  it('纠偏优先级：先按权限落默认分节，再校验归属', () => {
    // 审计没权限 → 先落 fallback；fallback 又不属于当前作用域 → 仍是 fallback（与原行为相比只是多一道归属校验）
    expect(clampSettingsSection('audit', ctx({ canAudit: false, fallback: 'skills', sectionAllowed: (k) => k !== 'skills' }))).toBe('skills');
  });
});
