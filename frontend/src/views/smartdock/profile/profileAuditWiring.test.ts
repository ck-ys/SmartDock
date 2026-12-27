/**
 * 工单 4 接线守卫：画像 / 写操作审计 / 引擎运维 / 数据源显示名（Q6 / Q7 / Q8 对应部分）
 *
 * 这些断言都是源码结构断言（node 环境不依赖浏览器对象）：
 * - RFM 工具条单行：次要动作收进「更多」下拉，.config-toolbar 允许折行
 * - 引擎运维回放表：操作列不固定、列宽合计收进容器
 * - 写操作审计筛选条：1440 单行预算、有 flex 布局与按钮间距归零
 * - 文案清理：数据源「业务事件」、studio / ops / compliance / AdminPane 不含旧代号与内部话
 * - Q8 词表：查询→搜索、清空只给删数据、页头统一 OperationsPageHeader
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

function templateOf(src: string): string {
  const start = src.indexOf('<template>');
  const script = src.indexOf('<script', start);
  expect(start, '找不到 <template>').toBeGreaterThanOrEqual(0);
  expect(script, '找不到 <script>').toBeGreaterThan(start);
  return src.slice(start + '<template>'.length, script);
}

function styleOf(src: string): string {
  const m = src.match(/<style[^>]*>([\s\S]*?)<\/style>/);
  expect(m, '找不到 <style>').not.toBeNull();
  return m![1];
}

/** 提取样式规则体；规则不存在时返回空串，让断言给出清晰失败而不是整组崩掉 */
function ruleOf(text: string, selector: string): string {
  const start = text.indexOf(selector);
  if (start < 0) return '';
  const open = text.indexOf('{', start + selector.length - 1);
  const end = text.indexOf('}', open < 0 ? start : open);
  if (open < 0 || end < 0) return '';
  return text.slice(open + 1, end);
}

function between(text: string, startMarker: string, endMarker: string): string {
  const start = text.indexOf(startMarker);
  expect(start, `找不到 ${startMarker}`).toBeGreaterThanOrEqual(0);
  const end = text.indexOf(endMarker, start + startMarker.length);
  expect(end, `找不到 ${endMarker}`).toBeGreaterThan(start);
  return text.slice(start + startMarker.length, end);
}

/** 提取带嵌套 <template> 的插槽块（按 <template> 深度配对，避免被内层 </template> 提前截断） */
function templateBlock(text: string, opener: string): string {
  const start = text.indexOf(opener);
  expect(start, `找不到 ${opener}`).toBeGreaterThanOrEqual(0);
  let i = start + opener.length;
  let depth = 1;
  while (i < text.length) {
    const nextOpen = text.indexOf('<template', i);
    const nextClose = text.indexOf('</template>', i);
    expect(nextClose, `找不到 ${opener} 的闭合标签`).toBeGreaterThanOrEqual(0);
    if (nextOpen >= 0 && nextOpen < nextClose) {
      depth++;
      i = nextOpen + '<template'.length;
    } else {
      depth--;
      if (depth === 0) return text.slice(start + opener.length, nextClose);
      i = nextClose + '</template>'.length;
    }
  }
  throw new Error(`未闭合：${opener}`);
}

const SCOPE_PAGES = [
  'views/smartdock/profile/index.vue',
  'views/smartdock/profile/detail.vue',
  'views/smartdock/profile/analytics.vue',
  'views/smartdock/profile/segments.vue',
  'views/smartdock/profile/studio.vue',
  'views/smartdock/profile/rfm.vue',
  'views/smartdock/profile/compliance.vue',
  'views/smartdock/profile/ops.vue',
  'views/smartdock/audit/index.vue',
  'views/smartdock/assistant/audit/index.vue',
  'views/smartdock/service-charge-rule/index.vue'
];

const WORD_BUTTON_PAGES = [
  'views/smartdock/profile/index.vue',
  'views/smartdock/profile/analytics.vue',
  'views/smartdock/profile/segments.vue',
  'views/smartdock/profile/rfm.vue',
  'views/smartdock/profile/review/ReviewPanel.vue',
  'views/smartdock/assistant/audit/index.vue'
];

describe('RFM 工具条单行（RFM-01）', () => {
  const src = read('views/smartdock/profile/rfm.vue');
  const tpl = templateOf(src);
  const actions = templateBlock(tpl, '<template #actions>');

  it('次要动作收进「更多」下拉，常用筛选与主操作留在外面', () => {
    expect(actions).toContain('<el-dropdown');
    const main = actions.slice(0, actions.indexOf('<el-dropdown'));
    const dropdown = templateBlock(actions, '<template #dropdown>');
    const script = src.slice(src.indexOf('<script'));

    for (const command of ['edit', 'delete', 'compare', 'snapshots']) {
      expect(dropdown, `「更多」下拉应有 command="${command}"`).toContain(`command="${command}"`);
    }
    expect(script).toContain("command === 'edit'");
    expect(script).toContain("openModelDialog('edit')");
    expect(script).toContain("command === 'delete'");
    expect(script).toContain('removeCurrent()');
    expect(script).toContain("command === 'compare'");
    expect(script).toContain("command === 'snapshots'");
    for (const handler of ['openModelDialog', 'removeCurrent', 'openCompare', 'openSnapshots']) {
      expect(main, `${handler} 不应留在工具条首行`).not.toContain(handler);
    }
    for (const handler of ['createNewModel', 'runCurrent', 'runDryRun', 'publishCurrent', 'loadAll']) {
      expect(main, `主操作 ${handler} 应留在工具条首行`).toContain(handler);
    }
    expect(main.match(/<el-select\b/g) ?? []).toHaveLength(2);
    expect(actions.match(/<el-button\b/g) ?? [], '首行按钮不超过 6 个（含「更多」触发按钮）').toHaveLength(6);
    expect(actions).toContain('更多');
  });

  it('.config-toolbar 允许折行并留出间距', () => {
    const rule = ruleOf(styleOf(src), '.config-toolbar {');
    expect(rule, '找不到 .config-toolbar 规则').not.toBe('');
    expect(rule).toContain('flex-wrap: wrap');
    expect(rule).toContain('gap:');
  });
});

describe('引擎运维回放任务表收进容器（OPS-02）', () => {
  const src = read('views/smartdock/profile/ops/OpsPane.vue');
  const tpl = templateOf(src);
  const table = between(tpl, '<el-table v-loading="loading" class="ui-table" :data="tasks">', '</el-table>');
  const columns = [...table.matchAll(/<el-table-column\b[^>]*>/g)].map((m) => m[0]);
  const widthOf = (tag: string, attr: 'width' | 'min-width') => {
    const m = tag.match(new RegExp(`${attr}="(\\d+)"`));
    return m ? Number(m[1]) : 0;
  };
  const minTotal = columns.reduce((sum, tag) => sum + (widthOf(tag, 'min-width') || widthOf(tag, 'width')), 0);
  const actionColumn = columns.find((tag) => tag.includes('label="操作"')) || '';

  it('列宽最小合计不超过容器预算（约 1104px 内容区减余量）', () => {
    expect(columns.length, '回放表列数').toBeGreaterThanOrEqual(7);
    expect(minTotal, `回放表列宽最小合计 ${minTotal}px 超过 1050px 预算`).toBeLessThanOrEqual(1050);
  });

  it('操作列不再固定右侧，避免压在「对账」列上', () => {
    expect(actionColumn).not.toMatch(/fixed="right"/);
  });

  it('表格与卡片在容器内可收缩（max-width: 100%）', () => {
    const style = styleOf(src);
    const tableRule = ruleOf(style, '.ops-pane :deep(.el-table) {');
    expect(tableRule, '找不到回放表规则').not.toBe('');
    expect(tableRule).toContain('max-width: 100%');
    expect(style).toContain('min-width: 0');
  });
});

describe('写操作审计筛选条 1440 单行（AUD-01）', () => {
  const src = read('views/smartdock/assistant/audit/index.vue');
  const tpl = templateOf(src);
  const firstFilterRow = between(tpl, '<div class="filter-row">', '</div>');
  const style = styleOf(src);

  it('筛选控件与「导出 CSV」同一行：1440 内容区宽度预算内', () => {
    expect(firstFilterRow).toContain('导出 CSV');
    const inlineWidths = [...firstFilterRow.matchAll(/style="width:\s*(\d+)px/g)].map((m) => Number(m[1]));
    const buttonLabels = [...firstFilterRow.matchAll(/<el-button\b[^>]*>([\s\S]*?)<\/el-button>/g)].map((m) =>
      m[1].replace(/\s+/g, ' ').trim()
    );
    // 按钮宽度估算（默认 14px 字号 + 左右 15px 内边距 + 图标 20px 口径）
    const buttonWidth = (label: string) => (label === '导出 CSV' ? 102 : 82);
    const buttonTotal = buttonLabels.reduce((sum, label) => sum + buttonWidth(label), 0);
    const controlCount = inlineWidths.length + buttonLabels.length;
    const total = inlineWidths.reduce((a, b) => a + b, 0) + buttonTotal + (controlCount - 1) * 8;
    expect(inlineWidths.length, '筛选控件数（输入 / 下拉 / 时间）').toBe(4);
    expect(buttonLabels).toEqual(['搜索', '重置', '导出 CSV']);
    expect(total, `筛选条总宽约 ${total}px，超过 1440 内容区预算 1104px`).toBeLessThanOrEqual(1104);
  });

  it('筛选条使用 flex 间距，小屏可折行且按钮不叠双倍外边距', () => {
    const filterRule = ruleOf(style, '.filter-row {');
    expect(filterRule, '缺少 .filter-row 布局规则').not.toBe('');
    expect(filterRule).toContain('display: flex');
    expect(filterRule).toContain('flex-wrap: wrap');
    expect(filterRule).toContain('gap: 8px');
    const buttonReset = ruleOf(style, '.filter-row :deep(.el-button + .el-button) {');
    expect(buttonReset, '缺少按钮外边距归零规则').not.toBe('');
    expect(buttonReset).toContain('margin-left: 0');
  });
});

describe('Q7 文案清理', () => {
  it('ops.vue 副标题去掉改造史，不再含原三页合一 / dcs', () => {
    const tpl = templateOf(read('views/smartdock/profile/ops.vue'));
    expect(tpl).not.toContain('原三页合一');
    expect(tpl).not.toMatch(/\bdcs\b/i);
    expect(tpl).toContain('画像引擎的运维都收在这一页：回放重算与数据保留、引擎健康巡检、协议 Schema 与测试发送。动作全部留痕可查。');
  });

  it('studio.vue 指标说明去掉 dcs 代号，口径不变', () => {
    const src = read('views/smartdock/profile/studio.vue');
    expect(src).not.toContain('dcs 内置');
    expect(src).toMatch(/desc:\s*'最近 30 天干活次数'/);
    expect(src).toMatch(/desc:\s*'审核通过 ÷ 任务发布'/);
    expect(src).toContain("targetEvent: 'data.submitted'");
    expect(src).toContain("numeratorEvent: 'data.audit_passed'");
    expect(src).toContain("denominatorEvent: 'task.published'");
  });

  it('合规中心去掉「查询出参」开发话，AdminPane 去掉「演示数据」备注', () => {
    const compliance = read('views/smartdock/profile/compliance.vue');
    expect(compliance).not.toContain('查询出参');
    expect(compliance).toContain('查询结果');
    const adminPane = read('views/smartdock/profile/ops/AdminPane.vue');
    expect(adminPane).not.toContain('演示数据');
    expect(adminPane).toContain('不要用它伪造业务数据');
  });

  it('归属文件中不再出现旧数据源显示名 / 旧代号说明', () => {
    for (const rel of [
      'composables/useProfileSources.ts',
      ...SCOPE_PAGES,
      'views/smartdock/profile/ops/OpsPane.vue',
      'views/smartdock/profile/ops/AdminPane.vue',
      'views/smartdock/profile/ops/HealthPane.vue',
      'views/smartdock/profile/review/ReviewPanel.vue',
      'views/smartdock/profile/AccessGuideCard.vue'
    ]) {
      const src = read(rel);
      expect(src, `${rel} 不应含「dcs 数据采集」`).not.toContain('dcs 数据采集');
      expect(src, `${rel} 不应含「dcs 内置」`).not.toContain('dcs 内置');
      expect(src, `${rel} 不应含「原三页合一」`).not.toContain('原三页合一');
    }
  });
});

describe('Q8 词表与页头统一', () => {
  it('筛选提交按钮统一叫「搜索」，不再有「查询」按钮', () => {
    for (const rel of WORD_BUTTON_PAGES) {
      const tpl = templateOf(read(rel));
      expect(tpl, `${rel} 仍有「查询」按钮`).not.toMatch(/<el-button\b[^>]*>\s*查询\s*<\/el-button>/);
      expect(tpl, `${rel} 应有「搜索」按钮`).toContain('>搜索</el-button>');
    }
  });

  it('analytics CSV 文本框的清除按钮不再叫「清空」（非删数据）', () => {
    const tpl = templateOf(read('views/smartdock/profile/analytics.vue'));
    const button = between(tpl, '<el-button @click="csvText = \'\'">', '</el-button>');
    expect(button.trim()).not.toBe('清空');
    expect(button.trim()).toBe('清除文本');
  });

  it('全归属目录不出现「操作人员」，统一「操作人」', () => {
    for (const rel of [
      ...SCOPE_PAGES,
      'views/smartdock/profile/ops/OpsPane.vue',
      'views/smartdock/profile/ops/AdminPane.vue',
      'views/smartdock/profile/ops/HealthPane.vue',
      'views/smartdock/profile/review/ReviewPanel.vue'
    ]) {
      expect(read(rel), `${rel} 出现「操作人员」`).not.toContain('操作人员');
    }
  });

  it('所有页面级页面统一使用 OperationsPageHeader，页面自身不再另写 h1', () => {
    for (const rel of SCOPE_PAGES) {
      const src = read(rel);
      expect(src, `${rel} 未 import OperationsPageHeader`).toContain(
        "import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';"
      );
      const tpl = templateOf(src);
      expect(tpl.match(/<OperationsPageHeader\b/g) ?? [], `${rel} 应恰好一个页头`).toHaveLength(1);
      expect(tpl, `${rel} 不应另写 <h1>`).not.toMatch(/<h1\b/);
    }
  });
});
