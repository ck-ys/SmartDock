import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

const page = fs.readFileSync(path.resolve(__dirname, 'thirdParty.vue'), 'utf8');

// Q4.22 个人中心第三方应用：品牌名/中文名规范化，统一「账号」写法
describe('thirdParty.vue Q4.22', () => {
  it('第三方应用名使用规范中文/品牌名', () => {
    expect(page).toContain('>微信<');
    expect(page).toContain('>TopIAM<');
    expect(page).toContain('>GitHub<');
    expect(page).toContain('>MaxKey<');
    expect(page).toContain('>Gitee<');
    expect(page).not.toContain('>WeiXin<');
    expect(page).not.toContain('>TopIam<');
    expect(page).not.toContain('>Github<');
  });

  it('统一使用「账号」而非「帐号」', () => {
    expect(page).not.toContain('帐号');
    expect(page).toContain('第三方账号');
    expect(page).toContain('使用 TopIAM 账号授权登录');
  });
});
