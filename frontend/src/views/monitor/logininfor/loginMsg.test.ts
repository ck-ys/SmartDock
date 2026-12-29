/**
 * Q4.14 登录日志：英文操作描述前端兜底成中文，不遮盖其他值。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { loginMsgText } from './loginMsg';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.14 登录日志操作描述兜底', () => {
  it('Exit successful 映射为退出成功，其他值原样保留', () => {
    expect(loginMsgText('Exit successful')).toBe('退出成功');
    expect(loginMsgText('  Exit successful  ')).toBe('退出成功');
    expect(loginMsgText('登录成功')).toBe('登录成功');
    expect(loginMsgText('Exit failed')).toBe('Exit failed');
    expect(loginMsgText('')).toBe('');
    expect(loginMsgText(undefined)).toBe('');
  });

  it('描述列走兜底映射函数', () => {
    expect(page).toContain('loginMsgText(scope.row.msg)');
  });
});
