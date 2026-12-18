import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { evaluateInviteInfo, normalizeInviteCode } from './registerInvite';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

describe('注册页邀请码判定', () => {
  it('邀请码做 trim 与数组归一，缺失返回空串', () => {
    expect(normalizeInviteCode('  abc  ')).toBe('abc');
    expect(normalizeInviteCode(['abc', 'def'])).toBe('abc');
    expect(normalizeInviteCode(undefined)).toBe('');
    expect(normalizeInviteCode(null)).toBe('');
  });

  it('只有有效邀请码且后端返回 valid=true 才算有效', () => {
    expect(evaluateInviteInfo('abc', { valid: true, tenantName: '演示单位', roleName: '普通成员', expireAt: '2026-12-17 10:00:00' })).toEqual({
      tenantName: '演示单位',
      roleName: '普通成员',
      expireAt: '2026-12-17 10:00:00'
    });
    expect(evaluateInviteInfo('abc', { valid: false, tenantName: '演示单位', roleName: '普通成员', expireAt: null })).toBeNull();
    expect(evaluateInviteInfo('', { valid: true, tenantName: '演示单位', roleName: '普通成员', expireAt: null })).toBeNull();
    expect(evaluateInviteInfo('abc', null)).toBeNull();
  });

  it('有效期缺失时回落 null，单位/角色缺失不显示空串', () => {
    expect(evaluateInviteInfo('abc', { valid: true, tenantName: '', roleName: '', expireAt: undefined }).expireAt).toBeNull();
    expect(evaluateInviteInfo('abc', { valid: true, tenantName: '', roleName: '', expireAt: undefined }).tenantName).toBe('—');
  });
});

describe('注册页接线守卫（新匿名邀请接口 + 无效码引导）', () => {
  it('注册页读取 ?invite= 并用新接口判定，有效展示单位/角色/有效期，提交带 inviteCode', () => {
    const page = read('views/register.vue');
    expect(page).toContain("import { getCodeImg, register, getInviteInfo } from '@/api/login';");
    expect(page).toContain('normalizeInviteCode(route.query.invite)');
    expect(page).toContain('evaluateInviteInfo(code, res?.data)');
    expect(page).toContain("register.inviteInvalidTip");
    expect(page).toContain('inviteInfo.tenantName');
    expect(page).toContain('inviteInfo.roleName');
    expect(page).toContain('inviteInfo.expireAt');
    expect(page).not.toContain('companyName');
    expect(page).toContain('register(registerForm.value)');
  });

  it('邀请信息接口更新为新契约字段，且中文无效码文案可读', () => {
    const api = read('api/login.ts');
    expect(api).toContain("url: '/auth/invite/info'");
    expect(api).toContain('AxiosPromise<InviteInfoVO>');
    const types = read('api/types.ts');
    for (const field of ['valid: boolean', 'tenantName: string', 'roleName: string', 'expireAt: string | null']) {
      expect(types).toContain(field);
    }
    const zh = read('lang/zh_CN.ts');
    expect(zh).toContain("inviteInvalidTip: '邀请链接无效或已过期，请联系管理员重新邀请'");
  });
});
