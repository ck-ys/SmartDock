import { describe, expect, it } from 'vitest';
import { packIconComponent, packIconKey } from './packIcon';

describe('专家包图标映射（按 packageId 固定映射）', () => {
  it('十二个内置推荐包各对应固定图标', () => {
    expect(packIconKey('software-engineering')).toBe('Tools');
    expect(packIconKey('product-requirements')).toBe('ChatDotRound');
    expect(packIconKey('marketing-content')).toBe('Promotion');
    expect(packIconKey('thinking-decision')).toBe('CopyDocument');
    expect(packIconKey('academic-paper')).toBe('Reading');
    expect(packIconKey('research-insight')).toBe('Search');
    expect(packIconKey('health-medical')).toBe('FirstAidKit');
    expect(packIconKey('social-casework')).toBe('User');
    expect(packIconKey('finance-accounting')).toBe('Wallet');
    expect(packIconKey('enterprise-management')).toBe('OfficeBuilding');
    expect(packIconKey('document-office')).toBe('Document');
    expect(packIconKey('project-management')).toBe('Calendar');
  });

  it('取不到映射 / 空值 / 大小写或空格差异回落 Box', () => {
    expect(packIconKey('')).toBe('Box');
    expect(packIconKey(null)).toBe('Box');
    expect(packIconKey(undefined)).toBe('Box');
    expect(packIconKey('unknown-package')).toBe('Box');
    expect(packIconKey(' software-engineering ')).toBe('Tools');
    expect(packIconKey('SOFTWARE-ENGINEERING')).toBe('Box');
  });

  it('每个映射都能拿到真实组件对象（不返回 undefined）', () => {
    for (const id of [
      'software-engineering',
      'product-requirements',
      'marketing-content',
      'thinking-decision',
      'academic-paper',
      'research-insight',
      'health-medical',
      'social-casework',
      'finance-accounting',
      'enterprise-management',
      'document-office',
      'project-management',
      'unknown'
    ]) {
      const c = packIconComponent(id);
      expect(c, id).toBeTruthy();
    }
  });
});
