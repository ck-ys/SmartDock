import { describe, expect, it } from 'vitest';
import { toExternalHttpUrl } from '@/utils/validate';

describe('toExternalHttpUrl（外部控制台 iframe 地址门禁）', () => {
  it('只接受完整 http(s) 绝对地址', () => {
    expect(toExternalHttpUrl('http://127.0.0.1:9090/admin')).toBe('http://127.0.0.1:9090/admin');
    expect(toExternalHttpUrl('  https://console.example.com/x  ')).toBe('https://console.example.com/x');
    expect(toExternalHttpUrl('HTTPS://example.com')).toBe('HTTPS://example.com');
  });

  it('空值、同源相对路径与普通字符串一律回空串（不嵌回本站 SPA）', () => {
    expect(toExternalHttpUrl('')).toBe('');
    expect(toExternalHttpUrl('   ')).toBe('');
    expect(toExternalHttpUrl(undefined)).toBe('');
    expect(toExternalHttpUrl(null)).toBe('');
    expect(toExternalHttpUrl('/admin/applications')).toBe('');
    expect(toExternalHttpUrl('/snail-job')).toBe('');
    expect(toExternalHttpUrl('javascript:alert(1)')).toBe('');
    expect(toExternalHttpUrl('example.com')).toBe('');
    // 只有协议头、没有主机名的残缺地址也不许进 iframe（旧实现只看前缀会放行）
    expect(toExternalHttpUrl('http://')).toBe('');
    expect(toExternalHttpUrl('https://')).toBe('');
    expect(toExternalHttpUrl('http:///x')).toBe('');
    expect(toExternalHttpUrl('https://exa mple.com')).toBe('');
  });
});
