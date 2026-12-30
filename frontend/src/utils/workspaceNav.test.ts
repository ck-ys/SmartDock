import { describe, expect, it } from 'vitest';
import {
  AGENT_PATH,
  BACKEND_HOME_PATH,
  BACKEND_LAST_PATH_KEY,
  canUseAgentWorkspace,
  hasBackendMenus,
  isAgentPath,
  landingPath,
  moduleOfPath,
  pathWithinBase,
  readBackendPath,
  rememberBackendPath
} from './workspaceNav';

describe('canUseAgentWorkspace / landingPath', () => {
  it('有工作台权限点或超管通配才能进智能体', () => {
    expect(canUseAgentWorkspace(['agentws:workspace:use'])).toBe(true);
    expect(canUseAgentWorkspace(['*:*:*'])).toBe(true);
    expect(canUseAgentWorkspace(['smartdock:task:list'])).toBe(false);
    expect(canUseAgentWorkspace([])).toBe(false);
    expect(canUseAgentWorkspace(undefined)).toBe(false);
  });

  it('默认落地：能进智能体的进智能体，其余进旧后台首页', () => {
    expect(landingPath(['agentws:workspace:use'])).toBe(AGENT_PATH);
    expect(landingPath(['smartdock:task:list'])).toBe(BACKEND_HOME_PATH);
    expect(landingPath(undefined)).toBe(BACKEND_HOME_PATH);
  });

  it('智能体自己的地址：/agent、/agent/modules、/agent/settings 都算', () => {
    expect(isAgentPath('/agent')).toBe(true);
    expect(isAgentPath('/agent/modules')).toBe(true);
    expect(isAgentPath('/agent/settings')).toBe(true);
    expect(isAgentPath('/agent/caps?s=skills'.split('?')[0])).toBe(true);
    expect(isAgentPath('/agent-foo')).toBe(false);
    expect(isAgentPath('/index')).toBe(false);
  });

  it('智能体以外的页面一个都不算（配色只优化智能体工作台，其余页面不动——色板就按这条判）', () => {
    // 旧企业后台（常量路由与菜单页）
    expect(isAgentPath('/index')).toBe(false);
    expect(isAgentPath('/tenant/ai-config')).toBe(false);
    expect(isAgentPath('/system/user')).toBe(false);
    expect(isAgentPath('/403')).toBe(false);
    expect(isAgentPath('/user/profile')).toBe(false);
    // 登录家族与整屏页
    expect(isAgentPath('/login')).toBe(false);
    expect(isAgentPath('/register')).toBe(false);
    expect(isAgentPath('/bootstrap')).toBe(false);
    expect(isAgentPath('/agreement/user')).toBe(false);
    expect(isAgentPath('/401')).toBe(false);
    expect(isAgentPath('/404')).toBe(false);
    expect(isAgentPath('/')).toBe(false);
    expect(isAgentPath('')).toBe(false);
    // 旧后台里的 AI 助手页不是工作台
    expect(isAgentPath('/ai/assistant')).toBe(false);
  });

  it('首帧前只有地址栏：去掉部署前缀再判（本仓前缀是 /，等于不裁）', () => {
    expect(pathWithinBase('/agent', '/')).toBe('/agent');
    expect(pathWithinBase('/tenant/ai-config', '/')).toBe('/tenant/ai-config');
    expect(pathWithinBase('/', '/')).toBe('/');
    expect(pathWithinBase('/app/agent/settings', '/app/')).toBe('/agent/settings');
    expect(pathWithinBase('/app', '/app/')).toBe('/');
    expect(pathWithinBase('/app', '/app')).toBe('/');
    // 地址不在前缀底下：原样交回，交给 isAgentPath 判成「不是工作台」
    expect(pathWithinBase('/agent', '/app/')).toBe('/agent');
    expect(pathWithinBase('', '/')).toBe('/');
  });
});

describe('moduleOfPath', () => {
  it('五个模块的企业后台地址各归各的', () => {
    expect(moduleOfPath('/insight/profile')).toBe('profile');
    expect(moduleOfPath('/insight/profile-segments?x=1')).toBe('profile');
    expect(moduleOfPath('/profile-detail/dcs/1')).toBe('profile');
    expect(moduleOfPath('/tenant/account-billing?tab=ledger')).toBe('billing');
    expect(moduleOfPath('/tenant/ai-credit')).toBe('billing');
    expect(moduleOfPath('/tenant/pricing-center')).toBe('billing');
    expect(moduleOfPath('/risk/dashboard')).toBe('risk');
    expect(moduleOfPath('/risk/config/content-config')).toBe('risk');
    expect(moduleOfPath('/smartdock/mission')).toBe('mission');
    expect(moduleOfPath('/smartdock/mission/detail/1')).toBe('mission');
    expect(moduleOfPath('/review-task')).toBe('mission');
    // 画像运维 / 合规中心：旧 /monitor 与现 /system 路径都归 profile（菜单 12001/12010 的 module_key）
    expect(moduleOfPath('/monitor/profile-ops')).toBe('profile');
    expect(moduleOfPath('/monitor/compliance?tab=deletion')).toBe('profile');
    expect(moduleOfPath('/system/profile-ops')).toBe('profile');
    expect(moduleOfPath('/system/compliance')).toBe('profile');
  });

  it('文件安全挂在风控目录下，要先认成文件安全而不是风控', () => {
    expect(moduleOfPath('/risk/file-review')).toBe('file_security');
  });

  it('核心页面不属于任何模块', () => {
    expect(moduleOfPath('/system/user')).toBeNull();
    expect(moduleOfPath('/index')).toBeNull();
    expect(moduleOfPath('/tenant/ai-config')).toBeNull();
    expect(moduleOfPath('/agent')).toBeNull();
    expect(moduleOfPath('')).toBeNull();
  });

  it('页面型前缀不做近似匹配，尾斜杠不算另一页', () => {
    expect(moduleOfPath('/tenant/ai-credit-x')).toBeNull();
    expect(moduleOfPath('/tenant/ai-credit/')).toBe('billing');
    expect(moduleOfPath('/smartdock/missionary')).toBeNull();
  });
});

/** 单测没有 localStorage：用一个 Map 顶上 */
function fakeStorage() {
  const map = new Map<string, string>();
  return {
    map,
    getItem: (k: string) => map.get(k) ?? null,
    setItem: (k: string, v: string) => void map.set(k, v)
  };
}

describe('rememberBackendPath / readBackendPath', () => {
  it('只记后台地址：智能体、登录、错误页都不记', () => {
    const s = fakeStorage();
    rememberBackendPath('/system/user?pageNum=2', s);
    expect(readBackendPath(s)).toBe('/system/user?pageNum=2');
    rememberBackendPath('/agent', s);
    rememberBackendPath('/agent/modules', s);
    rememberBackendPath('/login?redirect=%2F', s);
    rememberBackendPath('/403', s);
    expect(readBackendPath(s)).toBe('/system/user?pageNum=2');
  });

  it('没记过返回空串；没有 localStorage 也不报错', () => {
    const s = fakeStorage();
    expect(readBackendPath(s)).toBe('');
    expect(s.map.has(BACKEND_LAST_PATH_KEY)).toBe(false);
    expect(() => rememberBackendPath('/system/user', null)).not.toThrow();
    expect(readBackendPath(null)).toBe('');
  });

  it('不合法的地址不记', () => {
    const s = fakeStorage();
    rememberBackendPath('system/user', s);
    rememberBackendPath('', s);
    expect(readBackendPath(s)).toBe('');
  });
});

describe('hasBackendMenus', () => {
  it('动态菜单里有一条不隐藏的就算有后台可进', () => {
    expect(hasBackendMenus([{ hidden: true }, { hidden: false }])).toBe(true);
    expect(hasBackendMenus([{ hidden: true }])).toBe(false);
    expect(hasBackendMenus([])).toBe(false);
    expect(hasBackendMenus(undefined)).toBe(false);
  });
});
