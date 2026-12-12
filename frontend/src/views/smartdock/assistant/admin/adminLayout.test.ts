import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const SHELL = fs.readFileSync(path.resolve(HERE, 'components/AdminShell.vue'), 'utf8');

/**
 * 管理页 1C 版式接线（板 B3/B5/B6/B7，2026-12-12）。
 * 纯读源码钉结构：页面真实观感在真机截图里验，这里防「后来又把顺序/列头/子标签改回去」。
 */

describe('总览：告警优先（板 B5）', () => {
  it('顺序是 需要处理 → 最近在发生什么 → 运行健康 / 常用入口', () => {
    const order = ['title="需要处理"', 'title="最近在发生什么"', 'title="运行健康"', 'title="常用入口"'];
    const idx = order.map((s) => SRC.indexOf(s));
    expect(idx.every((i) => i > -1)).toBe(true);
    expect([...idx].sort((a, b) => a - b)).toEqual(idx);
  });

  it('5 个数字改用 StatTile（卡片网格语义），费用仍按 ¥ 显示', () => {
    expect(SRC.match(/<StatTile /g)?.length).toBe(5);
    expect(SRC).toContain(`'¥' + Number(stats.monthCost ?? 0).toFixed(2)`);
  });
});

describe('能力页：可搜索的分组表（板 B6）', () => {
  it('列头三列：能力 / 可用范围 / 风险', () => {
    expect(SRC).toContain('class="cap-colhead"');
    for (const t of ['>能力<', '>可用范围<', '>风险<']) expect(SRC).toContain(t);
  });

  it('行是四列网格（勾选 / 能力 / 可用范围 / 风险），行高 54', () => {
    expect(SRC).toContain('grid-template-columns: 22px minmax(0, 1fr) auto 56px;');
    expect(SRC).toMatch(/\.cap-row\s*\{[^}]*min-height:\s*54px;/);
    expect(SRC).toContain('class="cap-risk"');
  });

  it('工具条吸顶、批量条仍吸底（勾选/未保存都在）', () => {
    expect(SRC).toMatch(/\.cap-bar\s*\{[^}]*position:\s*sticky;/);
    expect(SRC).toContain('class="cap-dock"');
    expect(SRC).toContain('class="cap-batch"');
    expect(SRC).toContain('class="cap-save"');
  });

  it('390 只横滑表格：表格自身 overflow-x，页宽不被撑破', () => {
    expect(SRC).toMatch(/@media \(max-width: 760px\)/);
    expect(SRC).toMatch(/\.dcs-as-admin \.cap-tbl\s*\{[^}]*overflow-x:\s*auto;/);
  });
});

describe('规则页：分组卡 + 设置行（板 B3）', () => {
  it('租户设置是 SectionCard + SettingRow，危险操作单独一行', () => {
    expect(SRC).toContain('title="租户设置"');
    expect(SRC).toContain('<SettingRow danger title="停用助手"');
    // 危险动作不再和总开关并排（旧 descriptions 的第二行已移除）
    expect(SRC).not.toContain('<el-descriptions-item label="停用助手">');
  });
});

describe('运营页：页内四子标签（板 B7）', () => {
  it('四个子标签 + 计数来源', () => {
    expect(SRC).toContain('v-for="t in opsTabs"');
    for (const k of ["key: 'audit'", "key: 'feedback'", "key: 'log'", "key: 'ann'"]) expect(SRC).toContain(k);
    expect(SRC).toContain('auditStats.value.real');
    expect(SRC).toContain('fbTotal.value');
    expect(SRC).toContain('logTotal.value');
    expect(SRC).toContain('annRows.value.length');
  });

  it('每张表只在对应子标签下渲染（一次只看一张）', () => {
    expect(SRC).toContain(`v-if="canConfig && opsTab === 'audit'"`);
    expect(SRC).toContain(`v-if="canFeedback && opsTab === 'feedback'"`);
    expect(SRC).toContain(`v-if="canConfig && opsTab === 'log'"`);
    expect(SRC).toContain(`v-if="canConfig && opsTab === 'ann'"`);
  });
});

describe('390 不裁切（2026-12-12 视觉复查回归）', () => {
  it('壳层纵向时主区拉满容器，不按内容最大宽度撑开', () => {
    expect(SHELL).toMatch(/@media \(max-width: 992px\)[\s\S]*?\.sadm-shell\s*\{[^}]*align-items:\s*stretch;/);
    expect(SHELL).toMatch(/@media \(max-width: 992px\)[\s\S]*?\.sadm-shell-main\s*\{[^}]*width:\s*100%;[^}]*max-width:\s*100%;/);
  });

  it('能力表滚动容器自身限宽（否则整块面板被撑到 600+）', () => {
    expect(SRC).toMatch(/\.dcs-as-admin \.cap-tbl\s*\{[^}]*width:\s*100%;[^}]*max-width:\s*100%;[^}]*min-width:\s*0;/);
  });
});
