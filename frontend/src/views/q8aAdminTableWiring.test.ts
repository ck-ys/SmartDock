/**
 * Q8A 企业后台表格列宽 + 枚举中文化接线守卫（20261228 agent-admin-ui-audit · A8）
 *
 * 覆盖 4 页（只做源码 / 纯函数断言，node 环境不依赖浏览器）：
 * - 参数设置 system/config/index.vue：关键列补宽度，长文本保留 tooltip，1440 内容区预算内
 * - 菜单管理 system/menu/index.vue：创建时间 / 权限标识 / 组件路径补宽度与 tooltip
 * - 在线用户 monitor/online/index.vue：会话编号 / 登录时间 / 各关键列补宽度，1440 关键列完整
 * - 合规中心 smartdock/profile/compliance.vue：maskRule 走 maskRules 中文映射，未知值保留原值
 */
import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

vi.mock('@/api/smartdock/core/profile', () => ({
  listPiiFields: vi.fn(),
  savePiiField: vi.fn(),
  deletePiiField: vi.fn(),
  previewDeletion: vi.fn(),
  executeDeletion: vi.fn(),
  listDeletionLogs: vi.fn(),
  listExportLogs: vi.fn()
}));
vi.mock('@/composables/useProfileSources', () => ({
  useSourceOptions: () => ({ list: [], ensureSources: vi.fn() })
}));
vi.mock('@/components/OperationsPageHeader/index.vue', () => ({ default: { template: '<div />' } }));
vi.mock('@/utils/permission', () => ({ checkPermi: () => true }));

import { MASK_RULES, maskRuleLabel } from './smartdock/profile/compliance.vue';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8').replace(/\r\n/g, '\n');

/** 1440 桌面内容区预算（侧栏 + 页边距后约 1110px），列宽合计不得超过它 */
const WIDTH_BUDGET_1440 = 1110;

function templateOf(src: string): string {
  const start = src.indexOf('<template>');
  const script = src.indexOf('<script', start);
  expect(start, '找不到 <template>').toBeGreaterThanOrEqual(0);
  expect(script, '找不到 <script>').toBeGreaterThan(start);
  return src.slice(start, script);
}

function styleOf(src: string): string {
  const m = src.match(/<style[^>]*>([\s\S]*?)<\/style>/);
  expect(m, '找不到 <style>').not.toBeNull();
  return m![1];
}

function columnsOf(rel: string): string[] {
  const tpl = templateOf(read(rel));
  return [...tpl.matchAll(/<el-table-column\b[^>]*>/g)].map((m) => m[0]);
}

function attr(tag: string, name: string): string | undefined {
  const m = tag.match(new RegExp(`(?:^|\\s)${name}="([^"]*)"`));
  return m?.[1];
}

function numAttr(tag: string, name: string): number {
  const v = attr(tag, name);
  return v ? Number(v) : 0;
}

/** 列的有效宽度：固定 width 优先，否则取 min-width */
function colWidth(tag: string): number {
  return numAttr(tag, 'width') || numAttr(tag, 'min-width');
}

function colByLabel(cols: string[], label: string): string {
  const hit = cols.find((tag) => tag.includes(`label="${label}"`));
  expect(hit, `找不到列「${label}」`).toBeTruthy();
  return hit!;
}

function sumWidths(cols: string[]): number {
  return cols.reduce((sum, tag) => sum + colWidth(tag), 0);
}

function tableMinWidth(rel: string): number {
  const m = styleOf(read(rel)).match(/\.dcs-ops-table-wrap\s*:deep\(\.el-table\)\s*\{[\s\S]*?min-width:\s*(\d+)px/);
  return m ? Number(m[1]) : 0;
}

describe('Q8A · 参数设置表格列宽', () => {
  const rel = 'system/config/index.vue';
  const cols = columnsOf(rel);

  it('参数名称 / 参数键名 / 参数键值 / 备注 有足够 min-width 且保留 tooltip', () => {
    for (const [label, min] of [
      ['参数名称', 170],
      ['参数键名', 180],
      ['参数键值', 110],
      ['备注', 150]
    ] as const) {
      const col = colByLabel(cols, label);
      expect(numAttr(col, 'min-width'), `${label} 应补 min-width ≥ ${min}`).toBeGreaterThanOrEqual(min);
      expect(col, `${label} 长文本应保留 show-overflow-tooltip`).toContain('show-overflow-tooltip');
    }
  });

  it('创建时间 / 系统内置 / 操作有固定宽度，1440 下不被挤压', () => {
    expect(numAttr(colByLabel(cols, '创建时间'), 'width')).toBeGreaterThanOrEqual(170);
    expect(numAttr(colByLabel(cols, '系统内置'), 'width')).toBeGreaterThanOrEqual(80);
    expect(numAttr(colByLabel(cols, '操作'), 'width')).toBeGreaterThanOrEqual(120);
  });

  it('列宽合计在 1440 内容区预算内，横向滚动兜底 min-width 同步；不再有零宽度弹性列', () => {
    const sum = sumWidths(cols);
    expect(sum, `列宽合计 ${sum}px 超过 1440 预算 ${WIDTH_BUDGET_1440}px`).toBeLessThanOrEqual(WIDTH_BUDGET_1440);
    expect(tableMinWidth(rel), '横向滚动兜底应覆盖列宽合计').toBeGreaterThanOrEqual(sum);
    for (const tag of cols.filter((t) => !t.includes('v-if="false"'))) {
      expect(colWidth(tag), `列缺少宽度：${tag}`).toBeGreaterThan(0);
    }
  });
});

describe('Q8A · 菜单管理表格列宽', () => {
  const rel = 'system/menu/index.vue';
  const cols = columnsOf(rel);

  it('创建时间给固定宽度并带 tooltip，不再折成两行', () => {
    const col = colByLabel(cols, '创建时间');
    expect(numAttr(col, 'width'), '创建时间应有 ≥ 170 的固定宽度').toBeGreaterThanOrEqual(170);
    expect(col, '创建时间应带 show-overflow-tooltip').toContain('show-overflow-tooltip');
  });

  it('菜单名称 / 权限标识 / 组件路径 / 操作 有足够宽度与 tooltip', () => {
    const name = colByLabel(cols, '菜单名称');
    expect(colWidth(name), '菜单名称列宽应 ≥ 150').toBeGreaterThanOrEqual(150);
    expect(name).toContain('show-overflow-tooltip');

    for (const [label, min] of [
      ['权限标识', 150],
      ['组件路径', 150]
    ] as const) {
      const col = colByLabel(cols, label);
      expect(numAttr(col, 'min-width'), `${label} 应补 min-width ≥ ${min}`).toBeGreaterThanOrEqual(min);
      expect(col, `${label} 应保留 show-overflow-tooltip`).toContain('show-overflow-tooltip');
    }
    expect(numAttr(colByLabel(cols, '操作'), 'width')).toBeGreaterThanOrEqual(150);
  });

  it('列宽合计在 1440 内容区预算内，横向滚动兜底 min-width 同步；不再有零宽度弹性列', () => {
    const sum = sumWidths(cols);
    expect(sum, `列宽合计 ${sum}px 超过 1440 预算 ${WIDTH_BUDGET_1440}px`).toBeLessThanOrEqual(WIDTH_BUDGET_1440);
    expect(tableMinWidth(rel), '横向滚动兜底应覆盖列宽合计').toBeGreaterThanOrEqual(sum);
    for (const tag of cols) {
      expect(colWidth(tag), `列缺少宽度：${tag}`).toBeGreaterThan(0);
    }
  });
});

describe('Q8A · 在线用户表格列宽', () => {
  const rel = 'monitor/online/index.vue';
  const cols = columnsOf(rel);

  it('会话编号加宽且保留完整 tokenId tooltip；登录时间加宽并带 tooltip', () => {
    const token = colByLabel(cols, '会话编号');
    expect(numAttr(token, 'width'), '会话编号应从 120 加宽到 ≥ 130').toBeGreaterThanOrEqual(130);
    expect(templateOf(read(rel))).toContain(':content="scope.row.tokenId"');

    const loginTime = colByLabel(cols, '登录时间');
    expect(numAttr(loginTime, 'width')).toBeGreaterThanOrEqual(180);
    expect(loginTime, '登录时间应带 show-overflow-tooltip').toContain('show-overflow-tooltip');
  });

  it('关键列都补了宽度，不再被弹性列挤扁', () => {
    for (const [label, min] of [
      ['登录名称', 90],
      ['设备类型', 80],
      ['所属部门', 100],
      ['主机', 120],
      ['登录地点', 90],
      ['操作系统', 110],
      ['浏览器', 80],
      ['操作', 70]
    ] as const) {
      const col = colByLabel(cols, label);
      expect(colWidth(col), `${label} 应补宽度 ≥ ${min}`).toBeGreaterThanOrEqual(min);
    }
    for (const label of ['登录名称', '所属部门', '主机', '登录地点', '操作系统', '浏览器']) {
      expect(colByLabel(cols, label), `${label} 应保留 tooltip`).toContain('show-overflow-tooltip');
    }
  });

  it('列宽合计在 1440 内容区预算内，横向滚动兜底 min-width 同步；不再有零宽度弹性列', () => {
    const sum = sumWidths(cols);
    expect(sum, `列宽合计 ${sum}px 超过 1440 预算 ${WIDTH_BUDGET_1440}px`).toBeLessThanOrEqual(WIDTH_BUDGET_1440);
    expect(tableMinWidth(rel), '横向滚动兜底应覆盖列宽合计').toBeGreaterThanOrEqual(sum);
    for (const tag of cols) {
      expect(colWidth(tag), `列缺少宽度：${tag}`).toBeGreaterThan(0);
    }
  });
});

describe('Q8A · 合规中心 maskRule 中文化', () => {
  const rel = 'smartdock/profile/compliance.vue';

  it('maskRule 映射纯函数：六个枚举都转中文，未知值保留原值，空值给占位', () => {
    expect(typeof maskRuleLabel, 'compliance.vue 应导出 maskRuleLabel 纯函数').toBe('function');
    expect(MASK_RULES).toHaveLength(6);
    expect(maskRuleLabel('MOBILE')).toBe('手机号（留前3后4）');
    expect(maskRuleLabel('EMAIL')).toBe('邮箱（留首字符与域名）');
    expect(maskRuleLabel('IP')).toBe('IP（末两段打码）');
    expect(maskRuleLabel('TERM')).toBe('整段打码');
    expect(maskRuleLabel('EDGE')).toBe('留首尾各一字符');
    expect(maskRuleLabel('FULL')).toBe('全打码');
    expect(maskRuleLabel('CUSTOM_RULE')).toBe('CUSTOM_RULE');
    expect(maskRuleLabel('')).toBe('-');
    expect(maskRuleLabel(undefined)).toBe('-');
    // 同类场景：映射表里每个规则都自动转中文，不依赖逐条硬编码
    for (const rule of MASK_RULES) {
      expect(maskRuleLabel(rule.value), `${rule.value} 未映射到 ${rule.label}`).toBe(rule.label);
    }
    expect(maskRuleLabel(' MOBILE ')).toBe('手机号（留前3后4）');
  });

  it('表格规则列走中文映射，不再直接渲染裸枚举；编辑下拉复用同一份映射', () => {
    const src = read(rel);
    const tpl = templateOf(src);
    expect(tpl).not.toContain('{{ row.maskRule }}');
    expect(tpl).toMatch(/\{\{\s*maskRuleText\(row\.maskRule\)\s*\}\}/);
    expect(tpl).toContain('v-for="o in maskRules"');
    expect(tpl).toContain(':label="o.label"');
    expect(tpl).toContain(':value="o.value"');
  });

  it('规则列加宽并带 tooltip，中文标签不被挤没', () => {
    const cols = columnsOf(rel);
    const col = colByLabel(cols, '规则');
    expect(colWidth(col)).toBeGreaterThanOrEqual(140);
    expect(col).toContain('show-overflow-tooltip');
  });
});
