/**
 * Q4.9 参数设置展示口径 + Q7.1 手机档横滑提示接线守卫。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { configValueText, isSecretConfigKey } from './configDisplay';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.9 参数设置展示口径', () => {
  it('默认密码不显示明文，只显示「已设置」', () => {
    expect(isSecretConfigKey('sys.user.initPassword')).toBe(true);
    expect(isSecretConfigKey('sys.account.captchaEnabled')).toBe(false);
    expect(configValueText('sys.user.initPassword', '123456')).toBe('已设置');
    expect(configValueText('sys.user.initPassword', '')).toBe('—');
    expect(configValueText('sys.user.initPassword', '123456')).not.toContain('123456');
  });

  it('true / false 裸值显示「是 / 否」，其他值原样保留', () => {
    expect(configValueText('sys.account.captchaEnabled', 'true')).toBe('是');
    expect(configValueText('sys.account.captchaEnabled', 'false')).toBe('否');
    expect(configValueText('sys.oss.previewListResource', 'true')).toBe('是');
    expect(configValueText('sys.user.initPassword2', 'abc')).toBe('abc');
  });
});

describe('Q4.9 参数设置接线', () => {
  it('列表参数键值列走展示函数；编辑默认密码用密码框', () => {
    expect(page).toContain('configValueText(scope.row.configKey, scope.row.configValue)');
    expect(page).toContain('isSecretConfigKey(form.configKey)');
    expect(page).toContain('type="password"');
  });
});

describe('Q7.1 参数设置 390 横滑提示', () => {
  it('表格上方有统一横滑提示与右侧渐隐', () => {
    expect(page).toContain('mobile-scroll-hint');
    expect(page).toContain('← 左右滑动查看全部列 →');
    expect(page).toContain('mobile-table-fade');
  });
});
