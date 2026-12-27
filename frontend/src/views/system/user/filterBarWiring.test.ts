import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

const page = read('views/system/user/index.vue');
const formStart = page.indexOf('<el-form ref="queryFormRef"');
const formEnd = page.indexOf('</el-form>', formStart);
const filterForm = page.slice(formStart, formEnd);
const popoverStart = filterForm.indexOf('<el-popover');
const beforePopover = filterForm.slice(0, popoverStart);
const popover = filterForm.slice(popoverStart);

describe('用户管理 · 筛选一条 + 更多筛选接线', () => {
  it('主筛选条只留登录账号 + 状态；其余条件收进「更多筛选」弹层', () => {
    expect(beforePopover).toContain('v-model="queryParams.userName"');
    expect(beforePopover).toContain('prop="userName"');
    expect(beforePopover).toContain('v-model="queryParams.status"');
    expect(beforePopover).toContain('prop="status"');
    expect(beforePopover).not.toContain('v-model="queryParams.nickName"');
    expect(beforePopover).not.toContain('v-model="queryParams.phonenumber"');
    expect(beforePopover).not.toContain('v-model="dateRange"');
  });

  it('「更多筛选」按钮带已选数量徽标，弹层保留全部原有表单项与绑定', () => {
    expect(popover).toContain('<el-popover');
    expect(popover).toContain('trigger="click"');
    expect(popover).toContain('更多筛选');
    expect(popover).toContain('moreFilterCount');
    expect(popover).toContain('more-filter-badge');
    expect(popover).toContain('v-model="queryParams.nickName"');
    expect(popover).toContain('v-model="queryParams.phonenumber"');
    expect(popover).toContain('v-model="dateRange"');
    expect(popover).toMatch(/label="用户昵称"[\s\S]{0,240}queryParams\.nickName/);
    expect(popover).toMatch(/label="手机号码"[\s\S]{0,240}queryParams\.phonenumber/);
    expect(popover).toMatch(/label="创建时间"[\s\S]{0,320}v-model="dateRange"/);
  });

  it('弹层「搜索 / 重置」复用原 handleQuery / resetQuery，重置清空全部条件回第一页', () => {
    expect(popover).toMatch(/@click="applyMoreFilters"[^>]*>\s*搜索\s*<\/el-button>/);
    expect(popover).toMatch(/@click="resetMoreFilters"[^>]*>\s*重置\s*<\/el-button>/);
    const apply = page.slice(page.indexOf('const applyMoreFilters ='), page.indexOf('const resetMoreFilters ='));
    expect(apply).toContain('handleQuery()');
    expect(apply).toContain('moreFilterPopoverRef.value?.hide?.()');
    const resetMore = page.slice(page.indexOf('const resetMoreFilters ='), page.indexOf('/** 删除按钮操作 */'));
    expect(resetMore).toContain('resetQuery()');
    expect(resetMore).toContain('moreFilterPopoverRef.value?.hide?.()');
    const reset = page.slice(page.indexOf('const resetQuery = () => {'), page.indexOf('const applyMoreFilters ='));
    expect(reset).toContain("dateRange.value = ['', ''];");
    expect(reset).toContain("queryParams.value.nickName = '';");
    expect(reset).toContain("queryParams.value.phonenumber = '';");
    expect(reset).toContain('queryParams.value.pageNum = 1;');
    expect(reset).toContain('handleQuery();');
  });

  it('active 计数走纯函数；请求参数名与接口路径保持不变', () => {
    expect(page).toContain("import { countUserMoreFilters } from './filterBar';");
    expect(page).toMatch(/const moreFilterCount = computed\(\(\) =>[\s\S]{0,240}countUserMoreFilters\(/);
    expect(page).toContain('api.listUser(proxy?.addDateRange(queryParams.value, dateRange.value))');
    for (const binding of ['queryParams.userName', 'queryParams.nickName', 'queryParams.phonenumber', 'queryParams.status', 'dateRange']) {
      expect(page).toContain(binding);
    }
    expect(page).toContain("v-model=\"queryParams.userName\"");
    expect(page).toContain('@click="handleQuery"');
    expect(page).toContain('@click="resetQuery"');
  });
});
