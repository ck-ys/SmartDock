/**
 * 登录页「记住我」：只记单位 / 账号 / 勾选态，绝不把明文密码写进 localStorage。
 *
 * 背景（业务走向板 D1 · 2026-12-16）：旧版勾选「记住我」会把 password 原样写进
 * localStorage，同机任何人打开 DevTools 就能读到。这里用内存 storage 替身验证读写语义，
 * 并用源码守卫钉住 LoginForm.vue 不得再出现 password 的读写键。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { readRememberedLogin, saveRememberedLogin } from './rememberedLogin';

function memStorage(init: Record<string, string> = {}) {
  const map = new Map(Object.entries(init));
  return {
    map,
    getItem: (k: string) => (map.has(k) ? (map.get(k) as string) : null),
    setItem: (k: string, v: string) => void map.set(k, v),
    removeItem: (k: string) => void map.delete(k)
  };
}

describe('rememberedLogin · 记住我不存密码', () => {
  it('勾选记住我：只落 tenantId / username / rememberMe，且不写 password', () => {
    const s = memStorage();
    saveRememberedLogin(s, { tenantId: '000000', username: 'admin', password: 'secret123' } as any, true);
    expect(s.map.get('tenantId')).toBe('000000');
    expect(s.map.get('username')).toBe('admin');
    expect(s.map.get('rememberMe')).toBe('true');
    expect(s.map.has('password')).toBe(false);
  });

  it('不勾选记住我：三个键全部清掉，顺带清掉历史遗留的 password 键', () => {
    const s = memStorage({ tenantId: '000000', username: 'admin', rememberMe: 'true', password: 'legacy-plain' });
    saveRememberedLogin(s, { tenantId: '000000', username: 'admin', password: 'secret123' } as any, false);
    expect(s.map.has('tenantId')).toBe(false);
    expect(s.map.has('username')).toBe(false);
    expect(s.map.has('rememberMe')).toBe(false);
    expect(s.map.has('password')).toBe(false);
  });

  it('勾选记住我也要把历史遗留的 password 键清掉', () => {
    const s = memStorage({ password: 'legacy-plain' });
    saveRememberedLogin(s, { tenantId: '000000', username: 'admin', password: 'secret123' } as any, true);
    expect(s.map.has('password')).toBe(false);
  });

  it('读取：即使库里还有旧 password 键，也只回单位/账号/勾选态，密码恒为空串', () => {
    const s = memStorage({ tenantId: '000000', username: 'admin', rememberMe: 'true', password: 'legacy-plain' });
    const r = readRememberedLogin(s);
    expect(r).toEqual({ tenantId: '000000', username: 'admin', rememberMe: true, password: '' });
    expect(s.map.has('password')).toBe(false);
  });

  it('读取空 storage：返回默认值（tenantId 000000 / 空账号），不抛错', () => {
    const s = memStorage();
    expect(readRememberedLogin(s)).toEqual({ tenantId: '000000', username: '', rememberMe: false, password: '' });
  });
});

describe('rememberedLogin · LoginForm.vue 源码守卫', () => {
  const src = readFileSync(resolve(__dirname, './LoginForm.vue'), 'utf-8');

  it('不再出现 password 的 localStorage 读写键', () => {
    expect(src).not.toMatch(/localStorage\.(getItem|setItem|removeItem)\(\s*['"]password['"]/);
  });

  it('doLogin 不再调用 saveRememberedLogin 以外的散落 localStorage 写入', () => {
    // 允许 LAST_TENANT_KEY 的读写；tenantId / username / password / rememberMe 的散落写入必须消失
    expect(src).not.toMatch(/localStorage\.setItem\(\s*['"](password|rememberMe)['"]/);
  });
});
