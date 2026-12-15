import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 强制改密门成功路径的接线守卫（平台转向 P2 修复，2026-12-14）。
 *
 * <p>违反该口径的后果是活体才看得见的：改密成功后服务端已踢掉全部会话，若这里走
 * {@code userStore.logout()} 会先撞 401 弹「登录状态已过期」框；若忘了清本地，页面会停在
 * 一个 token 已失效、标记仍为 true 的死循环里。node 环境没有 @vue/test-utils，组件事件
 * 跑不起来，这里按仓内既有约定读 SFC 源码钉接线顺序；清本地行为本身由
 * {@code store/modules/user.session.test.ts} 用真 store 行为测试覆盖。</p>
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const source = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8');

describe('PwdChangeGate · 改密成功后的会话清理接线', () => {
  it('调用接口 → 清标记 → clearSession → 回登录页，顺序不能反', () => {
    const updateAt = source.indexOf('await updateUserPwd(');
    const flagAt = source.indexOf('applyPwdFlag(userStore, false)');
    const clearAt = source.indexOf('userStore.clearSession()');
    const loginAt = source.indexOf("router.replace('/login')");

    expect(updateAt).toBeGreaterThan(-1);
    expect(flagAt).toBeGreaterThan(updateAt);
    expect(clearAt).toBeGreaterThan(flagAt);
    expect(loginAt).toBeGreaterThan(clearAt);
  });

  it('只清本地，不调用登出接口（会话已被服务端踢掉，登出会先撞 401）', () => {
    expect(source).toContain('userStore.clearSession()');
    expect(source).not.toContain('userStore.logout()');
    expect(source).not.toContain('logoutApi');
  });

  it('软提示也一起关掉（密码已换，不再是出厂默认密码）', () => {
    expect(source).toContain('userStore.defaultPwdPrompt = false');
  });
});
