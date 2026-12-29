import { describe, expect, it } from 'vitest';
import type { MarketItem } from '@/api/smartdock/market';
import { buildUpdateBar, cardAction, confirmText, emptyHint, filterTab, kindLabel, permissionHintText, type MarketAction } from './marketActions';

/**
 * 工单 F3 §5：marketActions 纯函数逐条钉住 §3.4 / §3.5 / §3.8 的口径。
 * 卡片动作的七种情形各一条；优先级里「不兼容 + 已装」的判断写死在用例里（见那条用例的注释）。
 */

function itemOf(over: Partial<MarketItem> = {}): MarketItem {
  return {
    extKey: 'demo.weekly',
    kind: 'SKILL_PACK',
    name: '周报生成',
    summary: '把 7 天的数据整理成周报',
    tags: ['周报'],
    version: '1.1.0',
    minAppVersion: '1.12.0',
    compatible: true,
    installed: false,
    updateAvailable: false,
    sourceKey: 'official',
    sourceName: '官方内容',
    canInstall: true,
    canManage: true,
    ...over
  };
}

describe('cardAction 七种情形', () => {
  it('情形 7：未装且可装 → 主按钮「安装」可点，无徽标', () => {
    const a = cardAction(itemOf());
    expect(a.primary).toMatchObject({ label: '安装', action: 'install', disabled: false });
    expect(a.primary?.reason).toBeUndefined();
    expect(a.badge).toBeUndefined();
    expect(a.secondary).toEqual([]);
  });

  it('情形 1：未装且不兼容 → 「安装」禁用，按钮下一行 = incompatibleReason，徽标「不兼容」', () => {
    const a = cardAction(itemOf({ compatible: false, incompatibleReason: '需要 SmartDock 1.13.0 及以上，当前 1.12.0' }));
    expect(a.primary).toMatchObject({ label: '安装', action: 'install', disabled: true, reason: '需要 SmartDock 1.13.0 及以上，当前 1.12.0' });
    expect(a.badge).toBe('不兼容');
  });

  it('情形 6：未装且没权限 → 「安装」禁用，下一行 = permissionHint；没给 hint 就写「没有安装权限」', () => {
    const withHint = cardAction(itemOf({ canInstall: false, permissionHint: '连接器由平台管理员安装' }));
    expect(withHint.primary).toMatchObject({ label: '安装', disabled: true, reason: '连接器由平台管理员安装' });

    const noHint = cardAction(itemOf({ canInstall: false }));
    expect(noHint.primary?.reason).toBe('没有安装权限');
  });

  it('情形 4：已装且启用 → 徽标「已启用」，主按钮「停用」+「卸载」', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.1.0', enabled: true }));
    expect(a.badge).toBe('已启用');
    expect(a.primary).toMatchObject({ label: '停用', action: 'toggle-off', disabled: false });
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall' }]);
  });

  it('情形 5：已装且停用 → 徽标「已停用」，主按钮「启用」+「卸载」', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.1.0', enabled: false }));
    expect(a.badge).toBe('已停用');
    expect(a.primary).toMatchObject({ label: '启用', action: 'toggle-on', disabled: false });
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall' }]);
  });

  it('情形 3：已装且有更新 → 徽标「可更新」，主按钮「更新」（副文案写新旧版本）+「卸载」', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true }));
    expect(a.badge).toBe('可更新');
    expect(a.primary).toMatchObject({ label: '更新', action: 'update', disabled: false, reason: '已装 1.0.0 → 新版 1.1.0' });
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall' }]);
  });

  it('情形 2：已装但来源已删 → 徽标「来源已删除」，只剩「卸载」，有人话说明', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.0.0', enabled: true, sourceMissing: true, updateAvailable: true }));
    expect(a.badge).toBe('来源已删除');
    expect(a.primary).toBeUndefined();
    expect(a.note).toBe('来源已删除，不能再更新；卸载前照常可用');
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall' }]);
  });

  it('优先级：不兼容 + 已装 → 走已装分支（已装优先于不兼容）', () => {
    // 判断依据：装都装上了，再给一枚点不了的「安装」按钮只会让人困惑；
    // 已装的启停 / 更新 / 卸载照常可用，版本兼容问题在详情抽屉的「要求」一行里警示（工单 §5 建议「已装优先于不兼容」）。
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.0.0', enabled: true, compatible: false, incompatibleReason: '需要 1.13.0 及以上' }));
    expect(a.badge).toBe('已启用');
    expect(a.primary).toMatchObject({ label: '停用', action: 'toggle-off' });
    expect(a.primary?.label).not.toBe('安装');
  });
});

describe('F-1 已装卡片按写权限禁用', () => {
  it('已装启用 + 无管理权限：主按钮「停用」禁用、「卸载」禁用，徽标仍显示「已启用」', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.1.0', enabled: true, canManage: false }));
    expect(a.primary).toMatchObject({ label: '停用', action: 'toggle-off', disabled: true, reason: '没有管理权限' });
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall', disabled: true }]);
    expect(a.badge).toBe('已启用');
  });

  it('已装 + 无管理权限 + 有更新：「更新」禁用，徽标仍显示「可更新」', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true, canManage: false }));
    expect(a.primary).toMatchObject({ label: '更新', action: 'update', disabled: true, reason: '没有管理权限' });
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall', disabled: true }]);
    expect(a.badge).toBe('可更新');
  });

  it('有管理权限：已装卡片照旧可点', () => {
    const a = cardAction(itemOf({ installed: true, installedVersion: '1.1.0', enabled: true, canManage: true }));
    expect(a.primary).toMatchObject({ label: '停用', action: 'toggle-off', disabled: false });
    expect(a.primary?.reason).toBeUndefined();
    expect(a.secondary).toEqual([{ label: '卸载', action: 'uninstall' }]);
  });
});

describe('F-3 未装 + 来源已删', () => {
  it('不给「安装」：按钮禁用、人话说明、徽标「来源已删除」', () => {
    const a = cardAction(itemOf({ sourceMissing: true }));
    expect(a.primary).toMatchObject({ label: '安装', action: 'install', disabled: true, reason: '来源已删除，不能再安装' });
    expect(a.badge).toBe('来源已删除');
    expect(a.secondary).toEqual([]);
  });
});

describe('kindLabel / buildUpdateBar / filterTab', () => {
  it('kindLabel 人话标签与主题卡不渲染市场动作', () => {
    expect(kindLabel('SKILL_PACK')).toBe('技能包');
    expect(kindLabel('CONNECTOR')).toBe('连接器');
    expect(kindLabel('THEME')).toBe('主题');
    const t = cardAction(itemOf({ kind: 'THEME', canInstall: true }));
    expect(t.primary).toBeUndefined();
    expect(t.secondary).toEqual([]);
  });

  it('buildUpdateBar：没有更新就是 0', () => {
    const bar = buildUpdateBar([itemOf(), itemOf({ extKey: 'x', installed: true, installedVersion: '1.0.0', enabled: true })]);
    expect(bar.count).toBe(0);
  });

  it('buildUpdateBar：≤3 个全列「名字 + 版本」', () => {
    const items = [
      itemOf({ name: '会议纪要', version: '1.3.0', installed: true, installedVersion: '1.2.0', enabled: true, updateAvailable: true }),
      itemOf({ name: 'PostgreSQL 连接器', version: '1.0.2', installed: true, installedVersion: '1.0.1', enabled: false, updateAvailable: true }),
      itemOf({ name: '暖纸主题', version: '1.1.0', installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true })
    ];
    const bar = buildUpdateBar(items);
    expect(bar.count).toBe(3);
    expect(bar.text).toBe('3 个扩展有更新：会议纪要 1.3.0、PostgreSQL 连接器 1.0.2、暖纸主题 1.1.0');
  });

  it('buildUpdateBar：>3 个只列前 3 个，尾巴写「等 N 个」', () => {
    const items = [1, 2, 3, 4, 5].map((n) =>
      itemOf({ name: `扩展${n}`, version: '2.0.0', installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true })
    );
    const bar = buildUpdateBar(items);
    expect(bar.count).toBe(5);
    expect(bar.text).toBe('5 个扩展有更新：扩展1 2.0.0、扩展2 2.0.0、扩展3 2.0.0 等 5 个');
  });

  it('filterTab：official 只留 official 源、installed 只留已装、all 全留（保序）', () => {
    const items = [
      itemOf({ extKey: 'a' }),
      itemOf({ extKey: 'b', sourceKey: 'team', sourceName: '团队自建' }),
      itemOf({ extKey: 'c', sourceKey: 'team', sourceName: '团队自建', installed: true, installedVersion: '1.0.0', enabled: true })
    ];
    expect(filterTab(items, 'official').map((i) => i.extKey)).toEqual(['a']);
    expect(filterTab(items, 'installed').map((i) => i.extKey)).toEqual(['c']);
    expect(filterTab(items, 'all').map((i) => i.extKey)).toEqual(['a', 'b', 'c']);
    const withTheme = [...items, itemOf({ extKey: 'theme-1', kind: 'THEME', installed: true, updateAvailable: true })];
    expect(filterTab(withTheme, 'all').map((i) => i.extKey)).toEqual(['a', 'b', 'c']);
    expect(filterTab(withTheme, 'official').map((i) => i.extKey)).toEqual(['a']);
    expect(filterTab(withTheme, 'installed').map((i) => i.extKey)).toEqual(['c']);
    expect(buildUpdateBar(withTheme).count).toBe(0);
  });
});

describe('confirmText 确认文案（§3.5，七种都带扩展名）', () => {
  it('安装技能包：写清会加几个技能（skillCount 由详情接口补）', () => {
    const c = confirmText('install', itemOf(), 3);
    expect(c.title).toContain('安装「周报生成」');
    expect(c.title).toContain('3 个技能');
    expect(c.danger).toBeUndefined();
  });

  it('安装连接器：说明装好是停用状态、由平台统一配置', () => {
    const c = confirmText('install', itemOf({ kind: 'CONNECTOR', name: 'PostgreSQL 连接器' }));
    expect(c.title).toContain('安装连接器「PostgreSQL 连接器」');
    expect(c.title).toContain('停用');
    expect(c.title).toContain('设置 → MCP');
    expect(c.title).toContain('对所有单位生效');
  });

  // 2026-12-27 对齐 ZCode 工作包 B（Q3-2）：主题卡不再说「工作台固定 ZCode 配色」（12-26 起已有 5 套主题）
  it('主题已下架：confirmText 兜底文案不再出现「仅保留记录」误导说法', () => {
    const c = confirmText('install', itemOf({ kind: 'THEME', name: '暖纸主题' }));
    expect(c.title).not.toContain('仅保留记录');
    expect(c.title).not.toContain('ZCode 配色');
  });

  it('停用 / 启用：停用说明技能会隐藏、记录保留；启用只问一句', () => {
    const off = confirmText('toggle-off', itemOf({ installed: true, enabled: true }));
    expect(off.title).toContain('停用「周报生成」');
    expect(off.title).toContain('使用记录保留');

    const on = confirmText('toggle-on', itemOf({ installed: true, enabled: false }));
    expect(on.title).toBe('启用「周报生成」？');
  });

  it('更新：写清新旧版本', () => {
    const c = confirmText('update', itemOf({ installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true }));
    expect(c.title).toContain('更新「周报生成」');
    expect(c.title).toContain('1.0.0 → 1.1.0');
  });

  it('卸载按类型分三种：技能包写移除几个技能且记录保留；连接器写删 MCP 行；主题写已统一到设置——确认按钮都标红', () => {
    const skill = confirmText('uninstall', itemOf({ installed: true, enabled: true }), 3);
    expect(skill.title).toContain('卸载「周报生成」');
    expect(skill.title).toContain('3 个技能');
    expect(skill.title).toContain('使用记录保留');
    expect(skill.danger).toBe(true);

    const connector = confirmText('uninstall', itemOf({ kind: 'CONNECTOR', name: 'PostgreSQL 连接器', installed: true, enabled: false }));
    expect(connector.title).toContain('卸载连接器「PostgreSQL 连接器」');
    expect(connector.title).toContain('MCP');
    expect(connector.danger).toBe(true);

    const theme = confirmText('uninstall', itemOf({ kind: 'THEME', name: '暖纸主题', installed: true, enabled: true }));
    expect(theme.title).toContain('卸载主题「暖纸主题」');
    expect(theme.title).not.toContain('仅保留记录');
    expect(theme.danger).toBe(true);
  });

  it('安装 / 更新 / 启停的确认按钮不标红', () => {
    expect(confirmText('install', itemOf()).danger).toBeUndefined();
    expect(confirmText('update', itemOf({ installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true })).danger).toBeUndefined();
    expect(confirmText('toggle-off', itemOf({ installed: true, enabled: true })).danger).toBeUndefined();
  });
});

describe('F-4 确认文案按类别说话', () => {
  it('停用连接器：外部服务从助手工具里卸下、审计保留、由平台统一配置', () => {
    const c = confirmText('toggle-off', itemOf({ kind: 'CONNECTOR', name: 'PostgreSQL 连接器', installed: true, enabled: true }));
    expect(c.title).toContain('停用连接器「PostgreSQL 连接器」');
    expect(c.title).toContain('从助手的工具里卸下');
    expect(c.title).toContain('调用审计保留');
    expect(c.title).toContain('对所有单位生效');
  });

  // 2026-12-27 工作包 B（Q3-2 / Q4）：主题四个动作都指向「设置 → 外观管理」；连接器指路改「设置 → MCP」（MCP 管理已收进设置分节）
  it('主题四个动作（安装 / 停用 / 启用 / 卸载）：都写明主题已统一在设置 → 外观管理，不再提固定配色', () => {
    const theme = (installed: boolean, enabled: boolean) => itemOf({ kind: 'THEME', name: '暖纸主题', installed, enabled });
    const cases: Array<[MarketAction, string]> = [
      ['install', '安装主题「暖纸主题」'],
      ['toggle-off', '停用主题「暖纸主题」'],
      ['toggle-on', '启用主题「暖纸主题」'],
      ['uninstall', '卸载主题「暖纸主题」']
    ];
    for (const [action, head] of cases) {
      const c = confirmText(action, theme(true, action !== 'toggle-on'));
      expect(c.title, action).toContain(head);
      expect(c.title, action).not.toContain('仅保留记录');
      expect(c.title, action).not.toContain('ZCode 配色');
    }
    expect(confirmText('uninstall', theme(true, true)).danger).toBe(true);
    expect(confirmText('toggle-off', theme(true, true)).danger).toBeUndefined();
  });

  it('启用连接器：挂进助手工具面、对所有单位生效、先到设置 MCP 配好', () => {
    const c = confirmText('toggle-on', itemOf({ kind: 'CONNECTOR', name: 'PostgreSQL 连接器', installed: true, enabled: false }));
    expect(c.title).toContain('启用连接器「PostgreSQL 连接器」');
    expect(c.title).toContain('工具面');
    expect(c.title).toContain('对所有单位生效');
    expect(c.title).toContain('设置 → MCP');
    expect(c.title).not.toContain('能力中心 → MCP');
  });

  it('更新连接器：只更新版本记录，地址和钥匙保持不变', () => {
    const c = confirmText(
      'update',
      itemOf({ kind: 'CONNECTOR', name: 'PostgreSQL 连接器', installed: true, installedVersion: '1.0.0', enabled: true, updateAvailable: true })
    );
    expect(c.title).toContain('更新连接器「PostgreSQL 连接器」');
    expect(c.title).toContain('只更新版本记录');
    expect(c.title).toContain('地址和钥匙保持不变');
  });
});

describe('emptyHint 空态提示（§3.8）', () => {
  it('有搜索词时劝换词，没有时劝换筛选；两句都把业务模块指回企业后台「平台运营 → 业务模块」', () => {
    expect(emptyHint('画像')).toContain('换个词试试');
    expect(emptyHint('画像')).toContain('业务模块请到企业后台「平台运营 → 业务模块」');
    expect(emptyHint('')).toContain('业务模块请到企业后台「平台运营 → 业务模块」');
    expect(emptyHint('')).not.toBe(emptyHint('画像'));
  });
});

describe('Q1.5 成员权限提示不暴露原始权限串', () => {
  it('permissionHintText 去掉括号与裸写的权限码，保留中文说明；全被删空时回退人话兜底', () => {
    expect(permissionHintText('需要「技能编辑」权限（smartdock:assistant:skill:edit）', '没有安装权限')).toBe('需要「技能编辑」权限');
    expect(permissionHintText('需要 smartdock:assistant:skill:edit 才能安装', '没有安装权限')).not.toContain('smartdock:');
    expect(permissionHintText('smartdock:assistant:skill:edit', '没有安装权限')).toBe('没有安装权限');
    expect(permissionHintText(undefined, '没有安装权限')).toBe('没有安装权限');
    expect(permissionHintText('连接器由平台管理员安装', '没有安装权限')).toBe('连接器由平台管理员安装');
  });

  it('cardAction 的未装/已装锁定原因均不含原始权限串', () => {
    const hint = '需要「技能编辑」权限（smartdock:assistant:skill:edit）';
    const install = cardAction(itemOf({ canInstall: false, permissionHint: hint }));
    expect(install.primary?.reason).toBe('需要「技能编辑」权限');
    expect(install.primary?.reason).not.toContain('smartdock:');
    const locked = cardAction(itemOf({ installed: true, canManage: false, enabled: true, permissionHint: hint }));
    expect(locked.primary?.reason).not.toContain('smartdock:');
  });

  it('市场页与详情抽屉不再出现主题分类选项/主题文案；主题卡经 marketVisibleItems 剔除', async () => {
    const fs = await import('node:fs');
    const path = await import('node:path');
    const index = fs.readFileSync(path.join(__dirname, 'index.vue'), 'utf8');
    const drawer = fs.readFileSync(path.join(__dirname, 'MarketDetailDrawer.vue'), 'utf8');
    expect(index).not.toContain('value="THEME"');
    expect(index).not.toContain('搜技能、连接器或主题');
    expect(index).not.toContain('（技能包、连接器、主题）');
    expect(drawer).not.toContain('（技能包、连接器、主题）');
    expect(index).toContain('marketVisibleItems(');
  });
});
