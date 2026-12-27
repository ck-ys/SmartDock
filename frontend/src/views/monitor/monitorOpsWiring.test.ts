/**
 * 20261227 工单 3 · 运行监控页接线守卫：
 * - OPS-01：登录日志 / 操作日志删除确认写名字
 * - LOG-01：登录日志收掉低价值列，关键列给够宽度不省略，手机滑动提示保留
 * - Q8：操作日志「操作人员」→「操作人」，「清空」→「清空日志」，「查询」→「搜索」
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('OPS-01 · 日志页删除确认写名字', () => {
  it('登录日志：删单条/多条都写用户名，不再只堆编号', () => {
    const page = read('views/monitor/logininfor/index.vue');
    expect(page).toContain("import { buildDeleteConfirmMessage } from '../../system/deleteConfirm';");
    expect(page).toContain('selectedRows');
    expect(page).toContain("buildDeleteConfirmMessage('登录日志'");
    expect(page).toContain('name: item.userName');
    expect(page).toContain('id: item.infoId');
    expect(page).not.toContain('是否确认删除');
    expect(page).not.toContain('访问编号为');
  });

  it('操作日志：删单条/多条都写操作人，不再只堆编号', () => {
    const page = read('views/monitor/operlog/index.vue');
    expect(page).toContain("import { buildDeleteConfirmMessage } from '../../system/deleteConfirm';");
    expect(page).toContain('selectedRows');
    expect(page).toContain("buildDeleteConfirmMessage('操作日志'");
    expect(page).toContain('name: item.operName || item.title');
    expect(page).toContain('id: item.operId');
    expect(page).not.toContain('是否确认删除');
    expect(page).not.toContain('日志编号为');
  });
});

describe('LOG-01 · 登录日志桌面版收列 + 关键列不省略', () => {
  const page = read('views/monitor/logininfor/index.vue');
  const tableStart = page.indexOf('<el-table');
  const table = page.slice(tableStart, page.indexOf('</el-table>', tableStart));

  it('低价值列（访问编号/客户端/设备类型/登录地点/操作系统/浏览器）不再显示', () => {
    for (const label of ['访问编号', '客户端', '设备类型', '登录地点', '操作系统', '浏览器']) {
      expect(table, `不应再展示低价值列 ${label}`).not.toContain(`label="${label}"`);
    }
  });

  it('关键列 用户名称/地址/登录状态/描述/访问时间 全在，且描述不再单行省略', () => {
    for (const label of ['用户名称', '地址', '登录状态', '描述', '访问时间']) {
      expect(table).toContain(`label="${label}"`);
    }
    expect(page).toContain('min-width="260"');
    expect(page).toContain('width="180"');
    // 不再对关键列挂 show-overflow-tooltip 造成省略号
    const userNameCol = table.slice(table.indexOf('label="用户名称"'), table.indexOf('label="地址"'));
    const addrCol = table.slice(table.indexOf('label="地址"'), table.indexOf('label="登录状态"'));
    const msgCol = table.slice(table.indexOf('label="描述"'), table.indexOf('label="访问时间"'));
    expect(userNameCol).not.toContain('show-overflow-tooltip');
    expect(addrCol).not.toContain('show-overflow-tooltip');
    expect(msgCol).not.toContain('show-overflow-tooltip');
  });

  it('访问时间列固定宽、不再被弹性列顶到最右产生异常留白；手机滑动提示保留', () => {
    const timeCol = table.slice(table.indexOf('label="访问时间"'));
    expect(timeCol).toContain('width="180"');
    expect(page).toContain('table-scroll-hint');
    expect(page).toContain('isNarrow');
  });
});

describe('Q8 · 操作日志叫法与按钮', () => {
  const page = read('views/monitor/operlog/index.vue');

  it('列 / 筛选 / 列设置里的「操作人员」统一为「操作人」', () => {
    expect(page).not.toContain('操作人员');
    expect(page).toContain('label="操作人"');
    expect(page).toContain('placeholder="请输入操作人"');
    expect(page).toContain('label: \'操作人\'');
  });

  it('红色「清空」改叫「清空日志」，保留 danger 样式与二次确认，「搜索」「重置」保留', () => {
    expect(page).toContain('>清空日志</el-button>');
    expect(page).not.toContain('>清空</el-button>');
    expect(page).toMatch(/type="danger"[\s\S]{0,160}handleClean[\s\S]{0,80}清空日志/);
    expect(page).toContain('是否确认清空所有操作日志');
    expect(page).toMatch(/@click="handleQuery">搜索<\/el-button>/);
    expect(page).toMatch(/@click="resetQuery">重置<\/el-button>/);
  });

  it('更多筛选弹层动作按钮叫「搜索」不叫「查询」', () => {
    expect(page).toMatch(/@click="applyMoreFilters"[^>]*>\s*搜索\s*<\/el-button>/);
    expect(page).not.toMatch(/@click="applyMoreFilters"[^>]*>\s*查询\s*<\/el-button>/);
  });

  it('已有筛选条测试同步断言「操作人 / 搜索」', () => {
    const test = read('views/monitor/operlog/filterBarWiring.test.ts');
    expect(test).toContain('label="操作人"');
    expect(test).not.toContain('label="操作人员"');
    expect(test).toMatch(/applyMoreFilters"[\s\S]{0,80}搜索/);
  });
});
