/**
 * 登录页「进入演示」横条入口（演示入口简化板 v2.0 Q2-1 / Q3-1 / Q4-1，2026-12-25 回执「全部按最佳推荐」）。
 *
 * 三件事钉死：① 入口只在后端演示开关开着时出现（正式站登录页与现在一致）；
 * ② 只出 1 条浅色横条，任何位置都不写演示密码；③ 点它必须先过协议勾选门禁，再发演示登录请求。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { resolveDemoEntry } from './demoEntry';

describe('resolveDemoEntry · 开关关着就不出入口', () => {
  it('开关开着：原样返回配置', () => {
    const cfg = { enabled: true, username: 'demo' };
    expect(resolveDemoEntry(cfg)).toBe(cfg);
  });
  it('开关关着：null', () => {
    expect(resolveDemoEntry({ enabled: false, username: 'demo' })).toBeNull();
  });
  it('没读到 / 字段类型不对：null（只认明确的 true）', () => {
    expect(resolveDemoEntry(undefined)).toBeNull();
    expect(resolveDemoEntry(null)).toBeNull();
    expect(resolveDemoEntry({} as never)).toBeNull();
    expect(resolveDemoEntry({ enabled: 'true', username: 'demo' } as never)).toBeNull();
  });
});

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const form = read('./LoginForm.vue');
const api = read('../../../api/login.ts');
const types = read('../../../api/types.ts');
const userInfoTypes = read('../../../api/system/user/types.ts');
const zh = read('../../../lang/zh_CN.ts');
const en = read('../../../lang/en_US.ts');

function blockFrom(src: string, marker: string): string {
  const start = src.indexOf(marker);
  expect(start, `找不到 ${marker}`).toBeGreaterThan(-1);
  const open = src.indexOf('{', start);
  expect(open, `${marker} 后没有 {`).toBeGreaterThan(start);
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}') {
      depth--;
      if (depth === 0) return src.slice(open, i + 1);
    }
  }
  throw new Error('block not closed: ' + marker);
}

describe('接口封装与类型 · 不吐也不传密码', () => {
  it('demoLogin 只带 clientId，不含账号 / 密码 / 验证码', () => {
    const body = blockFrom(api, 'function demoLogin(');
    expect(body).toContain("url: '/auth/demo/login'");
    expect(body).toContain('isToken: false');
    expect(body).toContain('repeatSubmit: false');
    expect(body).toContain('data: { clientId }');
    for (const banned of ['username', 'password', 'code', 'grant_type', 'tenantId']) {
      expect(body).not.toContain(banned);
    }
  });
  it('DemoConfig 类型里没有 password 字段', () => {
    const block = types.match(/export interface DemoConfig \{[\s\S]*?\}/)?.[0] ?? '';
    expect(block).toContain('enabled: boolean;');
    expect(block).not.toContain('password');
    expect(userInfoTypes).toMatch(/demoAccount\?: boolean/);
  });
});

describe('LoginForm.vue · 浅色横条 + 协议门禁 + 零密码', () => {
  it('入口挂在 v-if="demo" 下，只有一条 .login-demo__strip 横条，文案是「演示环境」+「进入演示 →」', () => {
    expect(form).toMatch(/<div v-if="demo" class="login-demo">/);
    expect(form).toContain('class="login-demo__strip"');
    expect(form).toContain("t('login.demoTag')");
    expect(form).toContain("t('login.demoEnter')");
  });
  it('演示区域里绝不出现 password 展示或 demo.password 读取（零密码落地）', () => {
    const start = form.indexOf('<div v-if="demo" class="login-demo">');
    const end = form.indexOf('</div>', start) + 6;
    expect(form.slice(start, end)).not.toContain('password');
    expect(form).not.toContain('demo.password');
    expect(form).not.toContain('demoOr');
  });
  it('横条是 type=button：不触发表单提交（否则会走普通登录校验、报「请输入账号」）', () => {
    const start = form.indexOf('class="login-demo__strip"');
    expect(start).toBeGreaterThan(-1);
    expect(form.slice(start - 120, start)).toContain('type="button"');
  });
  it('initDemo 只在 resolveDemoEntry 说可以时才给出入口，且挂载时调用了它', () => {
    const body = blockFrom(form, 'const initDemo = ');
    expect(body).toContain('demo.value = resolveDemoEntry(res?.data)');
    expect(form).toMatch(/onMounted\(\(\) => \{[\s\S]{0,200}initDemo\(\);/);
  });
  it('点横条先过协议勾选门禁，再置 loading', () => {
    const body = blockFrom(form, 'const handleDemoLogin = ');
    const verify = body.indexOf('if (!agreementRef.value?.verify()) return;');
    const loading = body.indexOf('demoLoading.value = true;');
    expect(verify).toBeGreaterThan(-1);
    expect(loading).toBeGreaterThan(verify);
  });
  it('拿到凭证走 acceptToken，不写「记住的账号」，成功后与普通登录同一个跳转', () => {
    const body = blockFrom(form, 'const handleDemoLogin = ');
    expect(body).toContain('userStore.acceptToken(res.data.access_token)');
    expect(body).toContain("router.push(redirect.value || '/')");
    expect(body).not.toContain('saveRememberedLogin');
    expect(body).not.toContain('localStorage');
  });
});

describe('文案 · 中英文同一组键且不含密码键', () => {
  it('横条文案是新口径（进入演示 → / 演示环境 / 不用注册）', () => {
    expect(zh).toContain("demoEnter: '进入演示 →'");
    expect(zh).toContain("demoTag: '演示环境'");
    expect(zh).toContain("demoHint: '不用注册'");
    for (const key of ['demoEnter', 'demoLogging', 'demoTag', 'demoHint']) {
      expect(zh).toMatch(new RegExp(`\\b${key}: '`));
      expect(en).toMatch(new RegExp(`\\b${key}: '`));
    }
    for (const dead of ['demoPassword:', 'demoOr:', 'demoAccount:']) {
      expect(zh).not.toContain(dead);
      expect(en).not.toContain(dead);
    }
  });
});
