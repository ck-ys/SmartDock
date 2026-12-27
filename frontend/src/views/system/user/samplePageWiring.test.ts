/**
 * 用户管理页 Q6-1 样板接线守卫：
 * 页头一行（主操作 / 筛选 / 列宽预算 / 状态文字+圆点 / 操作列留 2 个直按钮 + 更多 / 失败四态）。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

describe('用户管理 · Q6-1 样板', () => {
  const page = read('views/system/user/index.vue');
  const mainTable = page.slice(page.indexOf('<el-table v-loading="loading" class="ui-table dcs-table-only"'), page.indexOf('</el-table>'));
  const header = page.slice(page.indexOf('<OperationsPageHeader'), page.indexOf('</OperationsPageHeader>'));

  it('页头一行：标题 + 副标题 + 最多一个主操作「新增用户」', () => {
    expect(page).toContain("import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue'");
    expect(page).toContain('<div class="dcs-ops-page">');
    expect(header).toContain('title="用户管理"');
    expect(header).toContain('subtitle="账号、部门与角色维护"');
    expect(header).toContain('<template #actions>');
    expect(header).toContain('新增用户');
    expect(header).toContain('@click="handleAdd()"');
    expect(header).toContain("v-has-permi=\"['system:user:add']\"");
  });

  it('表格列宽预算：默认列走纯函数，编号/级别/创建时间默认收起，操作列不再 fixed 压住状态列，宽到「编辑 删除 更多」不折行', () => {
    expect(page).toContain("from './utils/tablePolicy'");
    expect(page).toContain('defaultUserColumnVisibility(window.innerWidth)');
    expect(mainTable).not.toContain('fixed="right"');
    // 操作列 160 时真机量到内容 137px > 可用 136px，「更多」折到第二行（2026-12-26 活体抓到）；176 是按真实按钮宽度算出来的
    expect(mainTable).toContain('label="操作" width="176"');
    expect(mainTable).not.toContain('label="操作" width="160"');
    expect(page).toContain('min-width="170"');
    expect(page).toContain('min-width="110"');
  });

  it('状态列：保留开关交互，同时用文字 + 小圆点清晰标识启用/停用', () => {
    expect(mainTable).toContain('userStatusMeta(scope.row.status)');
    expect(mainTable).toContain('status-dot');
    expect(mainTable).toContain(':disabled="isProtectedUser(scope.row)"');
    expect(mainTable).toContain('el-switch');
  });

  it('操作列只留编辑/删除两个直按钮 + 「更多」下拉，权限与保护账号判断不丢', () => {
    expect(mainTable).toContain('hasUserRowMoreActions(scope.row)');
    expect(mainTable).toContain('el-dropdown');
    expect(mainTable).toContain('更多');
    expect(mainTable).toContain('>编辑</el-button>');
    expect(mainTable).toContain('>删除</el-button>');
    expect(mainTable).toContain('重置密码');
    expect(mainTable).toContain('分配角色');
    expect(mainTable).toContain('转交负责人');
    expect(mainTable).toContain('离场清理');
    expect(mainTable).toContain('v-if="!isProtectedUser(scope.row)"');
  });

  it('四态与失败重试：ListState 接 listError + retry，列表加载 try/catch/finally 不伪装空态', () => {
    expect(page).toContain("import ListState from '@/components/ListState/index.vue'");
    expect(page).toContain(':error="listError"');
    expect(page).toContain('@retry="getList"');
    const getList = page.slice(page.indexOf('const getList = async () => {'), page.indexOf('/** UI八条Q6'));
    expect(getList).toContain('try {');
    expect(getList).toContain('listError.value = true;');
    expect(getList).toContain('} finally {');
    expect(getList).toContain('loading.value = false;');
  });
});
