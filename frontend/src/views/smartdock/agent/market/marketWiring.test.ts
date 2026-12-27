import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { MARKET_PATH, activeNavKey, agentSubviewLabel } from '../agentNav';

/**
 * 工单 F3 §5：扩展市场的接线守卫（读源码断言；node 环境没有 DOM，.vue 里的接线测不了行为）。
 *
 * 钉四件事：
 *   1. 路由表里真的有 `path: 'market'` 指向市场组件（modules 页「去扩展市场」按钮按「路由存在才显示」，
 *      路由没注册按钮就不出现——接线漏了整页等于没做）；
 *   2. 左栏 `marketReady: true`（false 时「扩展」分组整体隐藏，市场页做完入口没开 = 白做）；
 *   3. `agentSubviewLabel(MARKET_PATH)` 返回「扩展市场」（顶栏面包屑与主区无障碍标签共用）；
 *   4. 市场页源码里不出现五个业务模块名——市场表里没有业务模块，出现即范围漂移（工单 §5 防漂移条款）。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
// 本文件在 src/views/smartdock/agent/market/ 下，到 src/ 要往上四级
const SRC = path.join(HERE, '..', '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

describe('扩展市场接线', () => {
  it('路由表里有 path: market 指向市场组件，挂在 /agent 的 children 里', () => {
    const source = read('router/index.ts');
    expect(source).toContain("path: 'market'");
    expect(source).toContain('@/views/smartdock/agent/market/index.vue');
  });

  it('左栏入口：普通用户开着（marketReady=true），演示账号关掉（!userStore.demoAccount）', () => {
    const source = read('views/smartdock/agent/AgentSideNav.vue');
    expect(source).toContain('marketReady: !userStore.demoAccount');
    expect(source).not.toContain('marketReady: false');
  });

  it('子页标签：/agent/market 显示「扩展市场」，高亮 market 行', () => {
    expect(agentSubviewLabel(MARKET_PATH)).toBe('扩展市场');
    expect(agentSubviewLabel('/agent/modules')).toBe('业务模块');
    expect(activeNavKey(MARKET_PATH, '')).toBe('market');
  });

  it('市场页里没有五个业务模块名（防范围漂移；市场为空也绝不渲染业务模块卡片）', () => {
    const source = read('views/smartdock/agent/market/index.vue');
    for (const name of ['用户画像', '账户与账单', '风控中心', '任务中心', '文件安全']) {
      expect(source).not.toContain(name);
    }
  });

  it('声明式边界文案：市场只上架技能包/连接器/主题，不提供可执行或 UI 代码插件运行时', () => {
    for (const rel of ['views/smartdock/agent/market/index.vue', 'views/smartdock/agent/market/MarketDetailDrawer.vue']) {
      const source = read(rel);
      expect(source, rel).toContain('声明式资产');
      expect(source, rel).toContain('不提供可执行或 UI 代码插件运行时');
    }
  });
});

describe('F-2 / F-5 前后端契约对齐（读源码断言）', () => {
  it('F-2 extKey 示例符合后端键名规则，enabled 注释写明未装为 null / undefined', () => {
    const source = read('api/smartdock/market/types.ts');
    expect(source).toContain('meeting-notes-pack');
    expect(source).not.toContain('demo.weekly');
    expect(source).toContain('未装为 null / undefined');
    expect(source).toMatch(/builtin: boolean/);
    // 启停契约是布尔（true=启用 / false=停用），不能再退回 "0"/"1" 字符串
    expect(source).toMatch(/enabled\?: boolean/);
    expect(source).toContain('true 启用 / false 停用');
  });

  it('F-5 连接器详情把「地址」改叫「服务主机」，值只给协议 + 主机', () => {
    const source = read('views/smartdock/agent/market/MarketDetailDrawer.vue');
    expect(source).toContain('<dt>服务主机</dt>');
    expect(source).not.toContain('<dt>地址</dt>');
    const types = read('api/smartdock/market/types.ts');
    expect(types).toContain('只给「协议 + 主机（有端口带端口）」');
  });
});
