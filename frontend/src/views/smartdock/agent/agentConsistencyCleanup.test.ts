import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildSettingsNavGroups } from './settingsNavGroups';

/**
 * 2026-12-27 智能体工作台对齐 ZCode · 工作包 B（Q3 六处一致性清理 + Q4 能力中心概览）接线守卫。
 * 只读源码 / 调纯函数；不依赖浏览器。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');
const ROOT = path.resolve(FRONTEND, '..');
const read = (...parts: string[]) => fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');

const settings = read('src/views/smartdock/agent/settings.vue');
const memoryPage = read('src/views/smartdock/assistant/memory/index.vue');
const marketActions = read('src/views/smartdock/agent/market/marketActions.ts');
const modelPanel = read('src/views/smartdock/agent/ModelSettingsPanel.vue');
const expertsIndex = read('src/views/smartdock/agent/experts/index.vue');
const expertDialog = read('src/views/smartdock/agent/experts/ExpertDetailDialog.vue');
const capsIndex = read('src/views/smartdock/assistant/caps/index.vue');
const skillLibraryVue = read('src/views/smartdock/assistant/caps/SkillLibrary.vue');
const skillInstallVue = read('src/views/smartdock/assistant/caps/SkillInstallPanel.vue');
const skillLibraryTs = read('src/views/smartdock/assistant/caps/skillLibrary.ts');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('Q3-1 记忆页开关跟随租户总开关', () => {
  it('关闭时开关禁用并显示长期记忆未开启说明', () => {
    const row = fnBody(settings, 'data-set-row="memory-enabled"', 'data-set-row="memory-auto"');
    expect(settings).toContain(':disabled="!canManageMemory || memLoading || !memTenantEnabled"');
    expect(row).toContain('长期记忆未开启：由管理员在后台开启后可用');
    // 租户关闭时不再用用户偏好把开关点亮
    const load = fnBody(settings, 'async function loadMemoryPanel(', 'async function onToggleMemPref(');
    expect(load).toMatch(/memPrefOn\.value = memTenantEnabled\.value && pref\?\.enabled !== false;/);
  });

  it('记忆页空态说明去掉「当前租户」作用域词', () => {
    expect(memoryPage).not.toContain('当前租户');
    expect(memoryPage).toContain('长期记忆由管理员统一管理');
  });
});

describe('Q3-2 扩展市场主题卡文案', () => {
  it('主题确认文案统一指向设置 → 外观管理，不再提固定 ZCode 配色', () => {
    expect(marketActions).not.toContain('ZCode 配色');
    const themeTheme = marketActions.slice(marketActions.indexOf("if (item.kind === 'THEME')"));
    expect(themeTheme).toContain('主题已统一在设置 → 外观管理，本卡仅保留记录');
  });

  it('官方目录 JSON 两张历史主题卡同步新口径，不再出现固定配色旧口径', () => {
    const catalogPath = path.join(ROOT, 'backend/ruoyi-admin/src/main/resources/market/official-catalog.json');
    const catalog = fs.readFileSync(catalogPath, 'utf8');
    expect(catalog).not.toContain('ZCode 配色');
    expect(catalog).toContain('主题已统一在设置 → 外观管理，本卡仅保留记录');
  });
});

describe('Q3-4 专家页去作用域词 / 去重', () => {
  it('卡片与详情状态文案去掉「同租户共享 / 同租户可用 / 同租户可见」', () => {
    expect(expertsIndex).not.toContain('同租户');
    expect(expertDialog).not.toContain('同租户');
    expect(expertDialog).not.toContain('可见范围');
  });

  it('页头不再重复 h1「专家」，分类封面条与骨架不渲染', () => {
    const tpl = expertsIndex.slice(expertsIndex.indexOf('<template>'), expertsIndex.indexOf('<script'));
    expect(tpl).not.toContain('<h1>专家</h1>');
    expect(tpl).not.toContain('ex-covers');
    expect(tpl).not.toContain('ex-cover');
    expect(tpl).not.toContain('v-for="c in covers"');
    expect(expertsIndex).toContain('点卡片看详情，卡片页脚可直接召唤');
  });
});

describe('Q3-5 能力中心：查看器折成一行 / 去平台级 / 去哈希版本 / 去跨租户不可见', () => {
  it('能力库与能力中心都用一行说明代替 4 张占位卡，原因常量用「暂未提供」', () => {
    for (const src of [skillLibraryVue, capsIndex]) {
      expect(src).not.toContain('v-for="v in NOT_PORTED_VIEWERS"');
      expect(src).toContain('这里只保留一行说明，不再摆占位卡');
    }
    expect(skillLibraryTs).toContain("export const NOT_PORTED_REASON = '暂未提供';");
  });

  it('能力中心右上角去掉「平台级」', () => {
    const scopeLine = fnBody(capsIndex, 'const scopeText = computed', '\n');
    expect(scopeLine).not.toContain('平台级');
  });

  it('技能版本只显示可读版本号：内置 sha256 标识不外露；跨租户不可见已删', () => {
    expect(skillInstallVue).toContain('readableSkillVersion(');
    expect(skillInstallVue).not.toContain('跨租户不可见');
    expect(skillLibraryTs).toContain('export function readableSkillVersion(');
  });
});

describe('Q3-6 模型设置页脚与左栏用量项', () => {
  it('模型设置页脚只留「保存后立即生效。」', () => {
    const foot = fnBody(modelPanel, '<p class="msp-foot">', '</p>');
    expect(foot).toContain('保存后立即生效。');
    expect(foot).not.toContain('当前租户');
    expect(foot).not.toContain('读写同一张表');
  });

  it('设置左栏用量项去掉「（本人）」后缀', () => {
    const groups = buildSettingsNavGroups({ userId: 1, roles: ['superadmin'], permissions: ['*:*:*'], mode: 'org', runtimeAccess: 'edit' });
    const item = groups[0].items.find((i) => i.key === 'usage-self');
    expect(item?.label).toBe('用量与成本');
  });
});

describe('Q4 能力中心概览页（/agent/caps）接线', () => {
  it('嵌入工作台时渲染概览（数量 + 去设置管理入口），旧六节管理只在非嵌入地址保留', () => {
    const tpl = capsIndex.slice(capsIndex.indexOf('<template>'), capsIndex.indexOf('<script'));
    expect(tpl).toContain('v-if="embedded"');
    expect(tpl).toContain('overviewItems');
    expect(tpl).toContain('it.actionLabel');
    expect(tpl).toMatch(/v-if="embedded"[\s\S]*overviewItems[\s\S]*<SkillLibrary/);
    expect(capsIndex).toContain('buildCapsOverviewItems(');
    // 数字来自现有接口
    expect(capsIndex).toContain('listKbKnowledgeBases(');
  });
});
