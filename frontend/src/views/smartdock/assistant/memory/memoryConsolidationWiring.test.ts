import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

/**
 * 记忆页 P3 接线守卫：纯逻辑由 memoryConsolidation.test.ts 覆盖，这里守「界面真的接上了」：
 * 体检条「上次整理」、整理记录折叠区（默认折叠、每批一卡、改了什么、按状态按钮）、
 * 接口失败不打扰页面、动作确认与刷新。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const memory = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('记忆页 P3：体检条「上次整理」', () => {
  it('数据取 overview.consolidation.lastAt，走 consolidationLastText；空值不显示（同一条件控制分隔符）', () => {
    const computedBlock = fnBody(
      memory,
      'const consolidationLastTextValue = computed(',
      'const recentAutoListText = computed('
    );
    expect(computedBlock).toContain('consolidationLastText(overview.value?.consolidation?.lastAt)');
    const row = fnBody(memory, '<div class="mem-health-row">', 'class="mem-health-note"');
    expect(row).toContain('v-if="consolidationLastTextValue"');
    expect(row).toContain('上次整理 {{ consolidationLastTextValue }}');
    // 分隔符和文案包在同一个不折行组里，390 换行时不会留下孤零零的一根竖线
    expect(row).toMatch(
      /class="mem-health-group"[\s\S]*?class="mem-health-sep"[\s\S]*?上次整理 \{\{ consolidationLastTextValue \}\}/
    );
    expect(memory).toMatch(/\.mem-health-group\s*\{[\s\S]*?display:\s*inline-flex;[\s\S]*?white-space:\s*nowrap;/);
  });
});

describe('记忆页 P3：整理记录加载与失败边界', () => {
  it('load() 成功后调 loadConsolidation()；接口返回归一成数组', () => {
    const load = fnBody(memory, 'async function load()', 'async function loadList()');
    expect(load).toContain('loadConsolidation()');
    const loadCons = fnBody(memory, 'async function loadConsolidation(', 'async function loadPref(');
    expect(loadCons).toContain('listAssistantMemoryConsolidation()');
    expect(loadCons).toContain('normalizeConsolidationBatches(');
    expect(loadCons).toContain('consolidationBatches.value =');
  });

  it('接口失败 / 404 吞掉错误、当空数组，不弹 toast 也不把整页弄失败', () => {
    const loadCons = fnBody(memory, 'async function loadConsolidation(', 'async function loadPref(');
    expect(loadCons).toContain('try {');
    expect(loadCons).toContain('catch');
    expect(loadCons).toContain('consolidationBatches.value = []');
    expect(loadCons).not.toContain('ElMessage');
    expect(loadCons).not.toContain('errorMsg');
  });
});

describe('记忆页 P3：「整理记录」折叠区', () => {
  it('位置在列表/历史之后、页脚之前；默认折叠（details 无 open），有数据才渲染', () => {
    const sectionAt = memory.indexOf('data-mem-consol="section"');
    expect(sectionAt).toBeGreaterThanOrEqual(0);
    expect(sectionAt).toBeGreaterThan(memory.indexOf('class="mem-arch"'));
    expect(sectionAt).toBeLessThan(memory.indexOf('class="mem-foot"'));
    const tag = memory.slice(memory.lastIndexOf('<details', sectionAt), memory.indexOf('>', sectionAt) + 1);
    expect(tag).toContain('v-if="consolidationBatches.length > 0"');
    expect(tag).not.toMatch(/\sopen(\s|=|>)/);
    const section = fnBody(memory, 'data-mem-consol="section"', '</details>');
    expect(section).toContain('整理记录（{{ consolidationBatches.length }} 批）');
    expect(section).toContain('data-mem-consol="card"');
    expect(section).toContain(':key="String(c.id)"');
  });

  it('每批卡片：时间、触发原因、状态文字徽章、摘要、改了什么', () => {
    const section = fnBody(memory, 'data-mem-consol="section"', 'class="mem-foot"');
    expect(section).toContain('consolidationCardTime(c.createdAt)');
    expect(section).toContain('consolidationReasonLabel(c.triggerReason)');
    expect(section).toContain('consolidationStatusLabel(c.status)');
    expect(section).toContain('class="mem-consol-status"');
    expect(section).toContain('consolidationStatusTone(c.status)');
    expect(section).toContain('consolidationSummaryFallback(c)');
    expect(section).toContain('v-if="hasConsolidationChanges(c)"');
    expect(section).toContain('<summary>改了什么</summary>');
    expect(section).toContain('consolidationMerges(c)');
    expect(section).toContain('consolidationMemoryTitle(m.keeperTitle, m.keeperId)');
    expect(section).toContain('consolidationAbsorbed(m)');
    expect(section).toContain('consolidationMemoryTitle(a.title, a.id)');
    expect(section).toContain(':title="a.content || a.title || \'\'"');
    expect(section).toContain('consolidationAfterText(m.after)');
    expect(section).toContain('改成：');
    expect(section).toContain('consolidationArchived(c)');
    expect(section).toContain('consolidationRuleDedup(c)');
    expect(section).toContain('consolidationGoneText(g.content)');
    expect(section).toContain('consolidationGone(r)');
  });

  it('状态徽章是文字标签（有色底 + 边框，不是纯色圆点），颜色走现有 Element 标签色系', () => {
    const style = fnBody(memory, '.mem-consol-status {', '/* 空态 / 无权限');
    expect(style).toContain('border: 1px solid transparent');
    expect(style).toContain('&.preview');
    expect(style).toContain('--el-color-primary-light-9');
    expect(style).toContain('&.applied');
    expect(style).toContain('--el-color-success-light-9');
    expect(style).toContain('&.failed');
    expect(style).toContain('--el-color-danger-light-9');
  });
});

describe('记忆页 P3：按状态显示按钮与动作接线', () => {
  it('三个按钮带 data-mem-consol 标记，显隐走 consolidationVisibleActions，同一时间只许一个动作在跑', () => {
    const section = fnBody(memory, 'data-mem-consol="section"', 'class="mem-foot"');
    expect(section).toContain('consolidationActionAllowed(c, \'apply\')');
    expect(section).toContain('data-mem-consol="apply"');
    expect(section).toContain('>应用<');
    expect(section).toContain('consolidationActionAllowed(c, \'discard\')');
    expect(section).toContain('data-mem-consol="discard"');
    expect(section).toContain('>丢弃<');
    expect(section).toContain('consolidationActionAllowed(c, \'restore\')');
    expect(section).toContain('data-mem-consol="restore"');
    expect(section).toContain('撤销本次整理');
    expect(section).toContain(':loading="isConsolidationBusy(c.id,');
    expect(section).toContain(':disabled="!!consolidationBusy"');
    expect(memory).toContain('consolidationVisibleActions(');
    expect(memory).toContain('function consolidationActionAllowed(');
    expect(memory).toContain('function isConsolidationBusy(');
  });

  it('动作先确认再调接口：应用 / 丢弃 / 撤销文案逐字；成功用后端人话提示并刷新列表、历史、概览与整理记录', () => {
    const handler = fnBody(memory, 'async function onConsolidationAction(', 'async function refreshAfterConsolidation(');
    expect(handler).toContain('if (consolidationBusy.value) return;');
    expect(handler).toContain('ElMessageBox.confirm(');
    expect(handler).toContain("'把这一批整理应用到记忆里？'");
    expect(handler).toContain("'丢掉这一批，不改动任何记忆？'");
    expect(handler).toContain("'把这一批整理还原回去？'");
    const confirmAt = handler.indexOf('ElMessageBox.confirm(');
    expect(confirmAt).toBeLessThan(handler.indexOf('applyAssistantMemoryConsolidation('));
    expect(confirmAt).toBeLessThan(handler.indexOf('discardAssistantMemoryConsolidation('));
    expect(confirmAt).toBeLessThan(handler.indexOf('restoreAssistantMemoryConsolidation('));
    expect(handler).toContain('consolidationBusy.value = `${String(c.id)}:${action}`');
    expect(handler).toContain('consolidationBusy.value = \'\'');
    expect(handler).toContain('unwrap<string>(');
    expect(handler).toContain('ElMessage.success(');
    expect(handler).toContain("memoryErrorText(e, '操作失败，请稍后再试')");
    expect(handler).toContain('refreshAfterConsolidation()');
    const refresh = fnBody(memory, 'async function refreshAfterConsolidation(', 'onMounted(load)');
    expect(refresh).toContain('loadList()');
    expect(refresh).toContain('loadHistory()');
    expect(refresh).toContain('loadConsolidation()');
    expect(refresh).toContain('refreshOverview()');
  });

  it('API 新函数与纯函数都从对应模块引入', () => {
    expect(memory).toContain('listAssistantMemoryConsolidation');
    expect(memory).toContain('applyAssistantMemoryConsolidation');
    expect(memory).toContain('discardAssistantMemoryConsolidation');
    expect(memory).toContain('restoreAssistantMemoryConsolidation');
    expect(memory).toContain('consolidationLastText');
    expect(memory).toContain('consolidationSummaryFallback');
  });
});
