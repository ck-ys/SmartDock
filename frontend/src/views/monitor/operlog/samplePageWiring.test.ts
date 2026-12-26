/**
 * 操作日志页 Q6-1 样板接线守卫：
 * 补页头一行、失败态 + 重试、列宽预算（去掉固定列与 1120 最小宽）、状态文字 + 小圆点、列设置默认收起日志编号。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

describe('操作日志 · Q6-1 样板', () => {
  const page = read('views/monitor/operlog/index.vue');
  const mainTable = page.slice(page.indexOf('<el-table'), page.indexOf('</el-table>'));

  it('补统一页头：OperationsPageHeader 标题 + 副标题，内容根走 dcs-ops-page', () => {
    expect(page).toContain("import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue'");
    expect(page).toContain('<div class="dcs-ops-page">');
    expect(page).toContain('<OperationsPageHeader');
    expect(page).toContain('title="操作日志"');
    expect(page).toMatch(/<OperationsPageHeader[\s\S]{0,200}subtitle="[^"]+"/);
  });

  it('失败态：ListState + listError + 重试，getList 改 try/catch/finally 不把 500 显示成暂无', () => {
    expect(page).toContain("import ListState from '@/components/ListState/index.vue'");
    expect(page).toContain(':error="listError"');
    expect(page).toContain('@retry="getList"');
    expect(page).toContain('const listError = ref(false);');
    const getList = page.slice(page.indexOf('const getList = async () => {'), page.indexOf('/** 操作日志类型字典翻译 */'));
    expect(getList).toContain('try {');
    expect(getList).toContain('listError.value = true;');
    expect(getList).toContain('operlogList.value = [];');
    expect(getList).toContain('} finally {');
    expect(getList).toContain('loading.value = false;');
  });

  it('列宽预算：去掉固定操作列与 1120px 最小宽，日志编号默认收起可列设置开回，消耗时间列宽保底', () => {
    expect(page).toContain("from './operlogDisplay'");
    expect(page).toContain('defaultOperlogColumnVisibility()');
    expect(page).toContain(':columns="columns"');
    expect(mainTable).not.toContain('fixed="right"');
    expect(page).not.toContain('min-width: 1120px');
    expect(mainTable).toMatch(/label="消耗时间"[\s\S]{0,220}width="105"/);
    expect(mainTable).toContain('class-name="ui-num"');
    expect(mainTable).toContain('width="165"');
  });

  it('状态列用文字 + 小圆点，操作列保留查看详情入口', () => {
    expect(mainTable).toContain('operlogStatusMeta(scope.row.status)');
    expect(mainTable).toContain('status-dot');
    expect(mainTable).toContain('handleView(scope.row)');
  });

  it('窄屏滑动提示保留（390 可左右滑动，不伪装成无列）', () => {
    expect(page).toContain('table-scroll-hint');
    expect(page).toContain('isNarrow');
  });
});
