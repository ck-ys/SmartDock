import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

const page = read('views/monitor/operlog/index.vue');
const formStart = page.indexOf('<el-form ref="queryFormRef"');
const formEnd = page.indexOf('</el-form>', formStart);
const filterForm = page.slice(formStart, formEnd);
const popoverStart = filterForm.indexOf('<el-popover');
const beforePopover = filterForm.slice(0, popoverStart);
const popover = filterForm.slice(popoverStart);

describe('操作日志 · 筛选一条 + 更多筛选接线', () => {
  it('主筛选条只留操作人 + 操作时间；其余条件收进「更多筛选」弹层', () => {
    expect(beforePopover).toContain('label="操作人"');
    expect(beforePopover).not.toContain('操作人员');
    expect(beforePopover).toContain('v-model="queryParams.operName"');
    expect(beforePopover).toContain('label="操作时间"');
    expect(beforePopover).toContain('v-model="dateRange"');
    expect(beforePopover).not.toContain('v-model="queryParams.operIp"');
    expect(beforePopover).not.toContain('v-model="queryParams.title"');
    expect(beforePopover).not.toContain('v-model="queryParams.businessType"');
    expect(beforePopover).not.toContain('v-model="queryParams.status"');
  });

  it('「更多筛选」按钮带已选数量徽标，弹层保留全部原有表单项与绑定', () => {
    expect(popover).toContain('<el-popover');
    expect(popover).toContain('trigger="click"');
    expect(popover).toContain('更多筛选');
    expect(popover).toContain('moreFilterCount');
    expect(popover).toContain('more-filter-badge');
    expect(popover).toMatch(/label="操作地址"[\s\S]{0,240}queryParams\.operIp/);
    expect(popover).toMatch(/label="系统模块"[\s\S]{0,240}queryParams\.title/);
    expect(popover).toMatch(/label="类型"[\s\S]{0,360}queryParams\.businessType/);
    expect(popover).toMatch(/label="状态"[\s\S]{0,360}queryParams\.status/);
    expect(popover).toContain('v-for="dict in sys_oper_type"');
    expect(popover).toContain('v-for="dict in sys_common_status"');
  });

  it('弹层「搜索 / 重置」复用原 handleQuery / resetQuery，重置清空全部条件回第一页', () => {
    expect(popover).toMatch(/@click="applyMoreFilters"[^>]*>\s*搜索\s*<\/el-button>/);
    expect(popover).toMatch(/@click="resetMoreFilters"[^>]*>\s*重置\s*<\/el-button>/);
    const apply = page.slice(page.indexOf('const applyMoreFilters ='), page.indexOf('const resetMoreFilters ='));
    expect(apply).toContain('handleQuery()');
    expect(apply).toContain('moreFilterPopoverRef.value?.hide?.()');
    const resetMore = page.slice(page.indexOf('const resetMoreFilters ='), page.indexOf('/** 多选框选中数据 */'));
    expect(resetMore).toContain('resetQuery()');
    expect(resetMore).toContain('moreFilterPopoverRef.value?.hide?.()');
    const reset = page.slice(page.indexOf('const resetQuery = () => {'), page.indexOf('const applyMoreFilters ='));
    expect(reset).toContain("dateRange.value = ['', ''];");
    expect(reset).toContain("queryParams.value.operIp = '';");
    expect(reset).toContain("queryParams.value.title = '';");
    expect(reset).toContain("queryParams.value.businessType = '';");
    expect(reset).toContain("queryParams.value.status = '';");
    expect(reset).toContain('queryParams.value.pageNum = 1;');
    // 失败 / 空态下表格没挂载：sort() 不触发重载，必须直接 getList()
    expect(reset).toMatch(/if \(!operLogTableRef\.value\) \{[\s\S]{0,160}getList\(\);[\s\S]{0,40}return;\s*\}/);
    expect(reset.indexOf('getList();')).toBeLessThan(reset.indexOf('operLogTableRef.value.sort('));
    expect(reset).toContain('queryParams.value.orderByColumn = defaultSort.value.prop;');
    expect(reset).toContain('queryParams.value.isAsc = defaultSort.value.order;');
  });

  it('active 计数走纯函数；请求参数名与接口路径保持不变', () => {
    expect(page).toContain("import { countOperLogMoreFilters } from './filterBar';");
    expect(page).toMatch(/const moreFilterCount = computed\(\(\) =>[\s\S]{0,260}countOperLogMoreFilters\(/);
    expect(page).toContain('list(proxy?.addDateRange(queryParams.value, dateRange.value))');
    for (const key of ['operIp', 'title', 'operName', 'businessType', 'status']) {
      expect(page).toContain(`queryParams.${key}`);
    }
    expect(page).toContain('@click="handleQuery"');
    expect(page).toContain('@click="resetQuery"');
  });
});
