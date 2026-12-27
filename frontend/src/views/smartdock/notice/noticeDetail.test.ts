import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const src = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');

/**
 * 工单5 MSG-02：我的消息正文原来只显示一行（全部省略号）、行不能点、没有「查看全文」。
 * 现在正文表格两行截断、手机卡片三行截断，并提供「查看全文」按钮打开对话框看完整标题/正文/时间；
 * 加载 / 空态 / 筛选态保持原样。
 */
describe('我的消息 · 查看全文（MSG-02）', () => {
  it('正文最多两行（line-clamp），不再强制单行 nowrap', () => {
    const contentRule = src.slice(src.indexOf('.notice-cell--content'), src.indexOf('.notice-cell--content') + 300);
    expect(contentRule).toContain('-webkit-line-clamp: 2;');
    expect(contentRule).toContain('-webkit-box-orient: vertical;');
    expect(contentRule).toContain('white-space: normal;');
    expect(contentRule).toContain('overflow-wrap: anywhere;');
    // 单行规则仍留给标题列，不被删掉
    expect(src).toMatch(/\.notice-cell\s*\{[^}]*white-space:\s*nowrap;/);
  });

  it('表格行与手机卡片都提供「查看全文」触发器（至少 2 处），点开走 openDetail(row)', () => {
    expect((src.match(/查看全文/g) || []).length).toBeGreaterThanOrEqual(2);
    expect(src).toContain('@click.stop="openDetail(row)">查看全文</el-button>');
    expect(src).toContain('@click="openDetail(row)">查看全文</el-button>');
    expect(src).toContain('openDetail(row)');
    const openDetail = src.slice(src.indexOf('const openDetail'), src.indexOf('const openDetail') + 200);
    expect(openDetail).toMatch(/viewing\.value\s*=\s*row/);
  });

  it('对话框展示完整标题、正文、时间；append-to-body 且宽度收在 390 内', () => {
    expect(src).toContain('<el-dialog v-model="detailVisible"');
    expect(src).toContain('append-to-body');
    expect(src).toMatch(/width="min\(560px,\s*92vw\)"/);
    const dialog = src.slice(src.indexOf('<el-dialog'), src.indexOf('</el-dialog>'));
    expect(dialog).toContain('typeBadge(viewing.noticeType)');
    expect(dialog).toContain('{{ viewing.title }}');
    expect(dialog).toContain('{{ viewing.content }}');
    expect(dialog).toContain('{{ viewing.createTime }}');
    // 手机卡片正文同样限制行数，长文不把卡片撑爆
    expect(src).toContain('class="dcs-card-field__value notice-card-content"');
    expect(src).toMatch(/\.notice-card-content\s*\{[^}]*-webkit-line-clamp:\s*3;/);
  });

  it('页头仍是「我的消息 + 一行说明」，加载 / 空态 / 筛选态保留', () => {
    expect(src).toContain('title="我的消息"');
    expect(src).toContain('subtitle="任务分派、审核结果与系统提醒都在这里"');
    expect(src).toContain('v-loading="loading"');
    expect(src).toContain('暂无消息');
    expect(src).toContain('没有符合条件的消息');
    expect(src).toContain('本页全部已读');
    expect(src).not.toContain('>查询<');
  });
});
