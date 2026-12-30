import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { canSyncTenantPackage, licenseNumberText, syncTenantPackageTooltip } from './tenantPresentation';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('Q3.2 租户管理 · 套餐为空时同步套餐置灰并给引导', () => {
  it('套餐库为空时不可同步；有套餐且租户已绑套餐才可同步', () => {
    expect(canSyncTenantPackage(0, { packageId: 1 })).toBe(false);
    expect(canSyncTenantPackage(2, { packageId: '' })).toBe(false);
    expect(canSyncTenantPackage(2, { packageId: null })).toBe(false);
    expect(canSyncTenantPackage(2, { packageId: 101 })).toBe(true);
  });

  it('置灰原因说人话', () => {
    expect(syncTenantPackageTooltip(0, { packageId: null })).toContain('当前没有套餐');
    expect(syncTenantPackageTooltip(2, { packageId: '' })).toContain('还没有绑定套餐');
    expect(syncTenantPackageTooltip(2, { packageId: 101 })).toBe('同步套餐');
  });

  it('页面接线：挂载即加载套餐、空套餐时出引导、按钮按判断禁用且请求前守卫', () => {
    const page = read('views/system/tenant/index.vue');
    expect(page).toContain("import { canSyncTenantPackage, licenseNumberText, syncTenantPackageTooltip } from './tenantPresentation';");
    expect(page).toMatch(/onMounted\(\(\) => \{[\s\S]{0,160}getTenantPackage\(\)/);
    expect(page).toContain('当前没有套餐');
    expect(page).toContain('套餐列表暂时读不到');
    expect(page).toContain('packageError');
    expect(page).toContain('去创建套餐');
    expect(page).toContain("router.push('/tenant/tenantPackage')");
    expect(page).toContain(':disabled="!canSyncTenantPackage(packageList.length, scope.row)"');
    expect(page).toContain('if (!canSyncTenantPackage(packageList.value.length, row))');
  });
});

describe('Q8.5 租户社会信用代码 0 显示未填写', () => {
  it('0 / 空 / 空白显示「未填写」，正常值原样显示', () => {
    expect(licenseNumberText('0')).toBe('未填写');
    expect(licenseNumberText(0)).toBe('未填写');
    expect(licenseNumberText('')).toBe('未填写');
    expect(licenseNumberText('  ')).toBe('未填写');
    expect(licenseNumberText(null)).toBe('未填写');
    expect(licenseNumberText('91310000MA1K123456')).toBe('91310000MA1K123456');
  });

  it('页面接线：社会信用代码列走 licenseNumberText', () => {
    const page = read('views/system/tenant/index.vue');
    expect(page).toContain('licenseNumberText(scope.row.licenseNumber)');
  });
});
