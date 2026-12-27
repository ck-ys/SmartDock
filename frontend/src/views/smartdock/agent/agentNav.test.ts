import { describe, expect, it } from 'vitest';
import {
  activeNavKey,
  agentSubviewLabel,
  buildAgentNav,
  canSeeCaps,
  canSeeExperts,
  isAgentSubview,
  CAPS_PATH,
  SETTINGS_PATH,
  MODULES_PATH,
  MARKET_PATH,
  INBOX_PATH,
  EXPERTS_PATH,
  type AgentNavInput
} from './agentNav';

/**
 * 2026-12-15 用户纠偏：左栏对齐 ZCode 极简——只留智能体自己的入口，业务与后台管理入口回企业后台。
 * 2026-12-21 用户回执子板 Q1-3：左栏加一级「专家」，排导航第一。
 */

const SUPER = ['*:*:*'];
const MEMBER = ['smartdock:assistant:caps', 'smartdock:assistant:automation'];
const USE = 'smartdock:assistant:use';

function input(over: Partial<AgentNavInput> = {}): AgentNavInput {
  return {
    permissions: SUPER,
    marketReady: true,
    ...over
  };
}

const keys = (rows: Array<{ key: string }>) => rows.map((r) => r.key);

describe('buildAgentNav · ZCode 极简四行（专家 / 自动化 / 能力中心 / 扩展市场）', () => {
  it('超管：专家 / 自动化 / 能力中心 / 扩展市场，专家排导航第一', () => {
    const nav = buildAgentNav(input());
    expect(keys(nav.primary)).toEqual(['experts', 'automation', 'caps', 'market']);
    expect(nav.primary[0].to).toBe(EXPERTS_PATH);
    expect(EXPERTS_PATH).toBe('/agent/experts');
    expect(nav.primary[1].to).toBe('/agent/automation');
    expect(SETTINGS_PATH).toBe('/agent/settings');
    expect(CAPS_PATH).toBe('/agent/caps');
    expect(nav.primary[2].to).toBe('/agent/caps');
    expect(nav.primary[3].to).toBe(MARKET_PATH);
  });

  it('无 smartdock:assistant:use 权限（且非超管）不出现专家行', () => {
    const nav = buildAgentNav(input({ permissions: ['agentws:workspace:use'] }));
    expect(keys(nav.primary)).toEqual(['market']);
    expect(canSeeExperts(['agentws:workspace:use'])).toBe(false);
    expect(canSeeExperts([])).toBe(false);
    expect(canSeeExperts([USE])).toBe(true);
    expect(canSeeExperts(SUPER)).toBe(true);
  });

  it('成员有 use 权限：专家行出现且排第一，其余行按权限照旧', () => {
    const nav = buildAgentNav(input({ permissions: [USE, 'smartdock:assistant:caps'] }));
    expect(keys(nav.primary)).toEqual(['experts', 'caps', 'market']);
  });

  it('成员只有能力中心权限：只出现能力中心（与扩展市场），不出现自动化与专家', () => {
    const nav = buildAgentNav(input({ permissions: ['smartdock:assistant:caps'] }));
    expect(keys(nav.primary)).toEqual(['caps', 'market']);
  });

  it('普通工作台成员（无能力中心/自动化/助手使用权限）：只剩扩展市场；没有任何业务模块/管理入口', () => {
    const nav = buildAgentNav(input({ permissions: ['agentws:workspace:use'] }));
    expect(keys(nav.primary)).toEqual(['market']);
    expect(canSeeCaps(['agentws:workspace:use'])).toBe(false);
    expect(canSeeCaps(SUPER)).toBe(true);
  });

  it('扩展市场页没建好时整行不出现（不留「即将上线」死入口）', () => {
    expect(buildAgentNav(input({ marketReady: false })).primary.map((r) => r.key)).toEqual(['experts', 'automation', 'caps']);
  });

  it('自动化 / 能力中心权限都有：两行都在（自动化排第一；专家行要 use 权限）', () => {
    const nav = buildAgentNav(input({ permissions: MEMBER, marketReady: false }));
    expect(keys(nav.primary)).toEqual(['automation', 'caps']);
  });

  it('任何情况下都不返回业务模块、待审文件、模型与钥匙、成员、租户、套餐、权限矩阵等业务行', () => {
    const nav = buildAgentNav(input({ permissions: SUPER }));
    const allTo = nav.primary.map((r) => r.to);
    for (const forbidden of [MODULES_PATH, INBOX_PATH, '/tenant/ai-config', '/tenant/ai-usage', '/system/user', '/system/tenant']) {
      expect(allTo).not.toContain(forbidden);
    }
  });
});

describe('子页判定与子页名（主区换子页 / 顶栏面包屑共用）', () => {
  it('/agent 本身不是子页；/agent/ 下的地址都是（/agent/settings 是另一个顶层页面，工作台积木根本不会渲染到它）', () => {
    expect(isAgentSubview('/agent')).toBe(false);
    expect(isAgentSubview('/agent/automation')).toBe(true);
    expect(isAgentSubview('/agent/modules')).toBe(true);
    expect(isAgentSubview('/agent/caps')).toBe(true);
    expect(isAgentSubview('/agent/experts')).toBe(true);
    expect(isAgentSubview('/agent/settings')).toBe(true);
    expect(isAgentSubview('/ai/assistant')).toBe(false);
    expect(isAgentSubview('/agentx')).toBe(false);
  });

  it('子页名：各子页各有名字（/agent/experts → 专家）；设置整页不返回子页名', () => {
    expect(agentSubviewLabel('/agent/automation/12')).toBe('自动化');
    expect(agentSubviewLabel('/agent/modules')).toBe('业务模块');
    expect(agentSubviewLabel('/agent/market')).toBe('扩展市场');
    expect(agentSubviewLabel('/agent/experts')).toBe('专家');
    expect(agentSubviewLabel('/agent/experts/anything')).toBe('专家');
    expect(agentSubviewLabel('/agent/review-inbox')).toBe('待审文件');
    expect(agentSubviewLabel('/agent/deployment')).toBe('部署形态');
    expect(agentSubviewLabel('/agent/caps')).toBe('能力中心');
    expect(agentSubviewLabel('/agent')).toBe('');
    expect(agentSubviewLabel('/agent/settings')).toBe('');
  });
});

describe('activeNavKey · 当前亮哪一行', () => {
  it('左栏四行逐个对号：专家页亮「专家」行；能力中心分节在 /agent/caps 下都亮「能力中心」这一行', () => {
    expect(activeNavKey('/agent/experts', undefined)).toBe('experts');
    expect(activeNavKey(EXPERTS_PATH, undefined)).toBe('experts');
    expect(activeNavKey('/agent/automation', undefined)).toBe('automation');
    expect(activeNavKey('/agent/automation/12', undefined)).toBe('automation');
    expect(activeNavKey(CAPS_PATH, 'skills')).toBe('caps');
    expect(activeNavKey(CAPS_PATH, 'tools')).toBe('caps');
    expect(activeNavKey(CAPS_PATH, 'mcp')).toBe('caps');
    expect(activeNavKey(CAPS_PATH, 'audit')).toBe('caps');
    expect(activeNavKey(CAPS_PATH, undefined)).toBe('caps');
    expect(activeNavKey('/agent/caps', 'skills')).toBe('caps');
    expect(activeNavKey('/agent/settings', 'skills')).toBe('');
    expect(activeNavKey(MARKET_PATH, undefined)).toBe('market');
  });

  it('不在左栏的子页（业务模块 / 待审文件 / 部署形态）与会话首页不亮任何一行（对话页的新任务按钮高亮由宿主自己判）', () => {
    expect(activeNavKey('/agent', undefined)).toBe('');
    expect(activeNavKey(MODULES_PATH, undefined)).toBe('');
    expect(activeNavKey(INBOX_PATH, undefined)).toBe('');
    expect(activeNavKey('/agent/deployment', undefined)).toBe('');
    expect(activeNavKey('/agent/settings', undefined)).toBe('');
  });

  it('左栏能力中心指向独立页 /agent/caps（不再带 ?s=skills 被重定向到设置页）；设置整页不再顶替能力中心', () => {
    const nav = buildAgentNav(input());
    expect(JSON.stringify(nav.primary)).toContain('/agent/caps');
    expect(JSON.stringify(nav.primary)).not.toContain('?s=skills');
    expect(JSON.stringify(nav.primary)).not.toContain('/agent/settings');
    expect(JSON.stringify(nav.primary)).not.toContain('/agent/deployment');
  });

  it('DSFlash D-12：左栏 tooltip 不写作用域词（专家 tooltip 改为「可用的专家」）', () => {
    const nav = buildAgentNav(input());
    expect(nav.primary[0].title).toBe('可用的专家');
    expect(JSON.stringify(nav)).not.toContain('同租户');
  });
});
