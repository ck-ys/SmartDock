/**
 * Q4.10 客户端管理：术语改中文 + 客户端密钥掩码。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { maskClientSecret } from './clientDisplay';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.10 客户端密钥掩码', () => {
  it('密钥不明文展示，空值给占位', () => {
    expect(maskClientSecret('pc123')).toBe('••••••');
    expect(maskClientSecret('app123')).toBe('••••••');
    expect(maskClientSecret('pc123')).not.toContain('pc123');
    expect(maskClientSecret('')).toBe('—');
    expect(maskClientSecret(undefined)).toBe('—');
  });

  it('列表与表单都不再出现「客户端key / 客户端秘钥」', () => {
    expect(page).not.toContain('客户端key');
    expect(page).not.toContain('客户端秘钥');
    expect(page).toContain('客户端标识');
    expect(page).toContain('客户端密钥');
  });

  it('列表密钥列走掩码函数，表单密钥框是密码框', () => {
    expect(page).toContain('maskClientSecret(scope.row.clientSecret)');
    expect(page).toContain('type="password"');
  });
});
