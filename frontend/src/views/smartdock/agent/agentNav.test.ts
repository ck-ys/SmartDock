import { describe, expect, it } from 'vitest';
import {
  activeNavKey,
  agentSubviewLabel,
  buildAgentNav,
  canSeeCaps,
  isAgentSubview,
  CAPS_PATH,
  SETTINGS_PATH,
  MODULES_PATH,
  MARKET_PATH,
  INBOX_PATH,
  type AgentNavInput
} from './agentNav';

/** 2026-12-15 用户纠偏：左栏对齐 ZCode 极简——只留智能体自己的三行，业务与后台管理入口回企业后台 */

const SUPER = ['*:*:*'];
const MEMBER = ['smartdock:assistant:caps', 'smartdock:assistant:automation'];

function input(over: Partial<AgentNavInput> = {}): AgentNavInput {
  return {
    permissions: SUPER,
    marketReady: true,
    ...over
  };
}

const keys = (rows: Array<{ key: string }>) => rows.map((r) => r.key);

describe('buildAgentNav · ZCode 极简三行', () => {
  it('超管：自动化 / 能力中心 / 扩展市场，按 ZCode 的导航顺序排', () => {
    const nav = buildAgentNav(input());
    expect(keys(nav.primary)).toEqual(['automation', 'caps', 'market']);
    expect(nav.primary[0].to).toBe('/agent/automation');
    expect(SETTINGS_PATH).toBe('/agent/settings');
    expect(CAPS_PATH).toBe('/agent/caps');
    expect(nav.primary[1].to).toBe('/agent/caps?s=skills');
    expect(nav.primary[2].to).toBe(MARKET_PATH);
  });

  it('成员只有能力中心权限：只出现能力中心，不出现自动化与扩展市场以外的业务行', () => {
    const nav = buildAgentNav(input({ permissions: ['smartdock:assistant:caps'] }));
    expect(keys(nav.primary)).toEqual(['caps', 'market']);
  });

  it('普通工作台成员（无能力中心/自动化权限）：只剩扩展市场；没有任何业务模块/管理入口', () => {
    const nav = buildAgentNav(input({ permissions: ['agentws:workspace:use'] }));
    expect(keys(nav.primary)).toEqual(['market']);
    expect(canSeeCaps(['agentws:workspace:use'])).toBe(false);
    expect(canSeeCaps(SUPER)).toBe(true);
  });

  it('扩展市场页没建好时整行不出现（不留「即将上线」死入口）', () => {
    expect(buildAgentNav(input({ marketReady: false })).primary.map((r) => r.key)).toEqual(['automation', 'caps']);
  });

  it('自动化 / 能力中心权限都有：两行都在（自动化排第一）', () => {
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
    expect(isAgentSubview('/agent/settings')).toBe(true);
    expect(isAgentSubview('/ai/assistant')).toBe(false);
    expect(isAgentSubview('/agentx')).toBe(false);
  });

  it('子页名：各子页各有名字；设置整页不返回子页名', () => {
    expect(agentSubviewLabel('/agent/automation/12')).toBe('自动化');
    expect(agentSubviewLabel('/agent/modules')).toBe('业务模块');
    expect(agentSubviewLabel('/agent/market')).toBe('扩展市场');
    expect(agentSubviewLabel('/agent/review-inbox')).toBe('待审文件');
    expect(agentSubviewLabel('/agent/deployment')).toBe('部署形态');
    expect(agentSubviewLabel('/agent/caps')).toBe('能力中心');
    expect(agentSubviewLabel('/agent')).toBe('');
    expect(agentSubviewLabel('/agent/settings')).toBe('');
  });
});

describe('activeNavKey · 当前亮哪一行', () => {
  it('左栏三行逐个对号：能力中心分节在 /agent/caps 下都亮「能力中心」这一行', () => {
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

  it('不在左栏的子页（业务模块 / 待审文件 / 部署形态）与会话首页不亮任何一行', () => {
    expect(activeNavKey('/agent', undefined)).toBe('');
    expect(activeNavKey(MODULES_PATH, undefined)).toBe('');
    expect(activeNavKey(INBOX_PATH, undefined)).toBe('');
    expect(activeNavKey('/agent/deployment', undefined)).toBe('');
    expect(activeNavKey('/agent/settings', undefined)).toBe('');
  });

  it('左栏能力中心指向独立页 /agent/caps?s=skills；设置整页不再顶替能力中心', () => {
    const nav = buildAgentNav(input());
    expect(JSON.stringify(nav.primary)).toContain('/agent/caps?s=skills');
    expect(JSON.stringify(nav.primary)).not.toContain('/agent/settings');
    expect(JSON.stringify(nav.primary)).not.toContain('/agent/deployment');
  });
});
