import { describe, expect, it } from 'vitest';
import {
  activeNavKey,
  agentSubviewLabel,
  buildAgentNav,
  canSeeCaps,
  isAgentSubview,
  CAPS_PATH,
  MODULES_PATH,
  MARKET_PATH,
  INBOX_PATH,
  type AgentNavInput
} from './agentNav';

/** 平台转向 Q12：工作台左栏四组——只验「有哪些行、去哪、亮哪行」 */

const SUPER = ['*:*:*'];
const MEMBER = ['smartdock:assistant:caps', 'smartdock:assistant:automation'];

function input(over: Partial<AgentNavInput> = {}): AgentNavInput {
  return {
    mode: 'solo',
    ctx: { isOwner: true, isSuperAdmin: false },
    permissions: SUPER,
    counts: { skills: 10, tools: 17, mcp: 0, automation: 1 },
    openModules: 1,
    totalModules: 5,
    marketReady: false,
    reach: () => true,
    ...over
  };
}

const keys = (rows: Array<{ key: string }>) => rows.map((r) => r.key);

describe('buildAgentNav · 能力组', () => {
  it('四行按 技能/工具/MCP/自动化 排，计数原样带出，0 也显示（MCP 0 是板图上的数）', () => {
    const nav = buildAgentNav(input());
    expect(keys(nav.capability)).toEqual(['skills', 'tools', 'mcp', 'automation']);
    expect(nav.capability.map((r) => r.count)).toEqual(['10', '17', '0', '1']);
    expect(nav.capability[0].to).toBe(`${CAPS_PATH}?s=skills`);
    expect(nav.capability[3].to).toBe('/agent/automation');
  });

  it('没取到计数就不显示数字位（null），不写 0 冒充「一个都没有」', () => {
    const nav = buildAgentNav(input({ counts: { skills: null, tools: undefined, mcp: 3, automation: 2 } }));
    expect(nav.capability.map((r) => r.count)).toEqual([null, null, '3', '2']);
  });

  it('成员只有能力中心权限：技能/工具/MCP 在，自动化没有自动化权限点就不出现', () => {
    const nav = buildAgentNav(input({ permissions: ['smartdock:assistant:caps'], ctx: { isOwner: false, isSuperAdmin: false } }));
    expect(keys(nav.capability)).toEqual(['skills', 'tools', 'mcp']);
    expect(nav.manage).toEqual([]);
  });

  it('既不是超管也没有能力中心权限：能力组为空（与能力中心页 allowed 同口径）', () => {
    const nav = buildAgentNav(input({ permissions: ['agentws:workspace:use'] }));
    expect(nav.capability).toEqual([]);
    expect(canSeeCaps(['agentws:workspace:use'])).toBe(false);
    expect(canSeeCaps(SUPER)).toBe(true);
  });
});

describe('buildAgentNav · 业务与扩展组', () => {
  it('「业务模块」永远在，计数写成「已开 / 总数」', () => {
    const nav = buildAgentNav(input());
    expect(keys(nav.business)).toEqual(['modules', 'inbox']);
    expect(nav.business[0].to).toBe(MODULES_PATH);
    expect(nav.business[0].count).toBe('1 / 5');
    expect(nav.business[0].title).toBe('1 / 5 个已打开');
  });

  it('待审收件箱入口按 fileReview:list 权限点显隐（超管恒有），模块开关不影响入口', () => {
    const superNav = buildAgentNav(input());
    expect(superNav.business[1]).toMatchObject({ key: 'inbox', label: '待审文件', to: INBOX_PATH, count: null });
    const reviewer = buildAgentNav(input({ permissions: ['agentws:workspace:use', 'smartdock:fileReview:list'] }));
    expect(keys(reviewer.business)).toEqual(['modules', 'inbox']);
    const plain = buildAgentNav(input({ permissions: ['agentws:workspace:use'] }));
    expect(keys(plain.business)).toEqual(['modules']);
  });

  it('模块目录没读出来：不带数，标题退回一句话', () => {
    const nav = buildAgentNav(input({ openModules: null }));
    expect(nav.business[0].count).toBeNull();
    expect(nav.business[0].title).toBe('五个业务模块开没开');
  });

  it('扩展市场：市场页没建好整组不出现（不留「即将上线」死入口）', () => {
    expect(buildAgentNav(input()).extension).toEqual([]);
    const nav = buildAgentNav(input({ marketReady: true }));
    expect(keys(nav.extension)).toEqual(['market']);
    expect(nav.extension[0].to).toBe(MARKET_PATH);
  });
});

describe('buildAgentNav · 管理组按形态收放 + 按菜单权限过滤', () => {
  it('Solo owner：模型与钥匙 / 用量与限额 / 系统设置，去处是旧后台页与工作台设置页', () => {
    const nav = buildAgentNav(input());
    expect(keys(nav.manage)).toEqual(['models', 'usage', 'settings']);
    expect(nav.manage.map((r) => r.to)).toEqual(['/tenant/ai-config', '/tenant/ai-usage', '/agent/settings']);
  });

  it('Shared owner 多一项成员；Org 把成员/租户/套餐/权限矩阵/审计排在前面', () => {
    expect(keys(buildAgentNav(input({ mode: 'shared' })).manage)).toEqual(['models', 'usage', 'settings', 'members']);
    expect(keys(buildAgentNav(input({ mode: 'org' })).manage)).toEqual([
      'members',
      'tenants',
      'packages',
      'matrix',
      'audit',
      'models',
      'usage',
      'settings'
    ]);
  });

  it('旧后台页面这个人没有菜单权限 → 那一行不显示；工作台自己的地址不问菜单', () => {
    const nav = buildAgentNav(
      input({
        mode: 'org',
        reach: (to) => to !== '/system/user' && !to.startsWith('/tenant/')
      })
    );
    // members(/system/user)、models、usage 被滤掉；audit(/agent/caps) 与 settings(/agent/settings) 不问菜单
    expect(keys(nav.manage)).toEqual(['tenants', 'packages', 'matrix', 'audit', 'settings']);
  });

  it('不是 owner 也不是超管：管理组整组为空', () => {
    const nav = buildAgentNav(input({ ctx: { isOwner: false, isSuperAdmin: false } }));
    expect(nav.manage).toEqual([]);
  });

  it('Org 下的「审计」行要能力中心权限：没有就不出现（免得点进去落 403）', () => {
    const perms = ['smartdock:assistant:automation', 'smartdock:assistant:config'];
    const nav = buildAgentNav(input({ mode: 'org', permissions: perms }));
    expect(keys(nav.manage)).toEqual(['members', 'tenants', 'packages', 'matrix', 'models', 'usage', 'settings']);
  });

  it('形态还没读出来（mode=null）：按 Solo 兜底算，不会闪出 Org 的八行再收回', () => {
    expect(keys(buildAgentNav(input({ mode: null })).manage)).toEqual(['models', 'usage', 'settings']);
  });
});

describe('子页判定与子页名（主区换子页 / 顶栏面包屑共用）', () => {
  it('/agent 本身不是子页；/agent/ 下的地址都是（/agent/settings 是另一个顶层页面，工作台积木根本不会渲染到它）', () => {
    expect(isAgentSubview('/agent')).toBe(false);
    expect(isAgentSubview('/agent/automation')).toBe(true);
    expect(isAgentSubview('/agent/modules')).toBe(true);
    expect(isAgentSubview('/agent/caps')).toBe(true);
    expect(isAgentSubview('/agent/settings')).toBe(true);
    expect(isAgentSubview('/ai/assistant')).toBe(false);
    expect(isAgentSubview('/agentx')).toBe(false);
  });

  it('子页名：四个子页各有名字，会话首页返回空串', () => {
    expect(agentSubviewLabel('/agent/automation/12')).toBe('自动化');
    expect(agentSubviewLabel('/agent/modules')).toBe('业务模块');
    expect(agentSubviewLabel('/agent/deployment')).toBe('部署形态');
    expect(agentSubviewLabel('/agent/caps')).toBe('能力中心');
    expect(agentSubviewLabel('/agent')).toBe('');
    expect(agentSubviewLabel('/agent/settings')).toBe('');
  });
});

describe('activeNavKey · 当前亮哪一行', () => {
  it('工作台子路由逐个对号', () => {
    expect(activeNavKey('/agent/automation', undefined)).toBe('automation');
    expect(activeNavKey('/agent/automation/12', undefined)).toBe('automation');
    expect(activeNavKey(CAPS_PATH, 'skills')).toBe('skills');
    expect(activeNavKey(CAPS_PATH, 'tools')).toBe('tools');
    expect(activeNavKey(CAPS_PATH, 'mcp')).toBe('mcp');
    expect(activeNavKey(CAPS_PATH, 'audit')).toBe('audit');
    expect(activeNavKey(MODULES_PATH, undefined)).toBe('modules');
    expect(activeNavKey(MARKET_PATH, undefined)).toBe('market');
    expect(activeNavKey('/agent/settings', undefined)).toBe('settings');
  });

  it('会话首页与能力中心里没有左栏对应的节：不亮任何一行', () => {
    expect(activeNavKey('/agent', undefined)).toBe('');
    expect(activeNavKey(CAPS_PATH, 'memory')).toBe('');
    expect(activeNavKey(CAPS_PATH, undefined)).toBe('');
    expect(activeNavKey(CAPS_PATH, ['skills'])).toBe('');
    expect(activeNavKey('/agent/deployment', undefined)).toBe('');
  });
});
