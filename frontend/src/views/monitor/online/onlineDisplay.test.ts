/**
 * Q4.28 在线用户：操作系统可读名 / 内网IP 改局域网地址 + Q7.1 手机档横滑提示。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { loginLocationText, osDisplayName } from './onlineDisplay';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.28 在线用户展示兜底', () => {
  it('操作系统显示可读系统名，不再整句照搬英文 or 句', () => {
    expect(osDisplayName('Windows 10 or Windows Server 2016')).toBe('Windows 10 / Server 2016');
    expect(osDisplayName('Windows 7 or Windows Server 2008 R2')).toBe('Windows 7 / Server 2008 R2');
    expect(osDisplayName('Mac OS X')).toBe('macOS');
    expect(osDisplayName('Linux')).toBe('Linux');
    expect(osDisplayName('')).toBe('未知');
    expect(osDisplayName('Unknown')).toBe('未知');
  });

  it('内网IP 改局域网地址，其他地点保留', () => {
    expect(loginLocationText('内网IP')).toBe('局域网地址');
    expect(loginLocationText('北京市')).toBe('北京市');
    expect(loginLocationText('')).toBe('—');
  });

  it('页面列走展示函数，源码不再直接写内网IP', () => {
    expect(page).toContain('osDisplayName(scope.row.os)');
    expect(page).toContain('loginLocationText(scope.row.loginLocation)');
    expect(page).not.toContain('内网IP');
  });
});

describe('Q7.1 在线用户 390 横滑提示', () => {
  it('表格上方有统一横滑提示与右侧渐隐', () => {
    expect(page).toContain('mobile-scroll-hint');
    expect(page).toContain('← 左右滑动查看全部列 →');
    expect(page).toContain('mobile-table-fade');
  });
});
