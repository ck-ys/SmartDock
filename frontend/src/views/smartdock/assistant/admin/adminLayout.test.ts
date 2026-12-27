import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const SHELL = fs.readFileSync(path.resolve(HERE, 'components/AdminShell.vue'), 'utf8');
const NAV = fs.readFileSync(path.resolve(HERE, 'components/AdminNav.vue'), 'utf8');

/**
 * 管理页 1C 版式接线（板 B3/B5/B6/B7，2026-12-12；Q2-1 页签化，2026-12-13）。
 * 纯读源码钉结构：页面真实观感在真机截图里验，这里防「后来又把顺序/列头/子标签/导航壳改回去」。
 */

describe('导航：六项顶部页签，不再是左导轨（Q2-1 + 二期 Q4-1）', () => {
  it('壳层没有左导轨/品牌块，页签插槽在页头', () => {
    expect(SHELL).not.toContain('sadm-shell-rail');
    expect(SHELL).not.toContain('sadm-shell-brand');
    expect(SHELL).toContain('<div class="sadm-shell-tabs"><slot name="nav" /></div>');
    expect(SHELL).toMatch(/\.sadm-shell-tabs\s*\{[^}]*border-bottom:\s*1px solid var\(--dcs-border-color-light\);/);
  });

  it('六项标签与旧 tab key 一一对应（key 不换，第 6 项是 agents）', () => {
    for (const s of [
      "key: 'overview', label: '总览'",
      "key: 'caps', label: '能力与权限'",
      "key: 'rules', label: '规则与预算'",
      "key: 'runtime', label: '运行与存储'",
      "key: 'ops', label: '运营与审计'",
      "key: 'agents', label: '智能体与专家'"
    ]) {
      expect(SRC).toContain(s);
    }
    const nav = SRC.slice(SRC.indexOf('const navItems = computed'), SRC.indexOf('/** 运营页内子标签'));
    expect([...nav.matchAll(/key: '(\w+)'/g)].map((m) => m[1])).toEqual(['overview', 'caps', 'rules', 'runtime', 'ops', 'agents']);
  });

  it('第 6 项只在 canConfig 下出现，并带待审核数角标位', () => {
    const nav = SRC.slice(SRC.indexOf('const navItems = computed'), SRC.indexOf('/** 运营页内子标签'));
    const tail = nav.slice(nav.indexOf("key: 'ops'"));
    expect(tail).toContain('if (canConfig.value)');
    expect(tail).toContain("key: 'agents', label: '智能体与专家'");
    expect(tail).toContain('badge');
  });

  it('第 6 项 agents 的 push 确实在 canConfig 分支内；角标仅在 badge 为非空正数时带上', () => {
    const nav = SRC.slice(SRC.indexOf('const navItems = computed'), SRC.indexOf('/** 运营页内子标签'));
    const blocks: string[] = [];
    let from = 0;
    while (true) {
      const at = nav.indexOf('if (canConfig.value) {', from);
      if (at < 0) break;
      const open = nav.indexOf('{', at);
      let depth = 0;
      for (let i = open; i < nav.length; i++) {
        if (nav[i] === '{') depth++;
        else if (nav[i] === '}') {
          depth--;
          if (depth === 0) {
            blocks.push(nav.slice(open + 1, i));
            break;
          }
        }
      }
      from = at + 1;
    }
    const agentsBlock = blocks.find((b) => b.includes("key: 'agents'"));
    expect(agentsBlock).toBeDefined();
    expect(agentsBlock).toContain('agentsPendingCount.value');
    expect(agentsBlock).toContain("...(badge !== null && badge > 0 ? { badge } : {})");
    expect([...nav.matchAll(/key: 'agents'/g)].length).toBe(1);
  });

  it('onAgentsPendingCount：只收有限数字，其余归一成 null（不把 NaN / 字符串传给角标）', () => {
    const at = SRC.indexOf('function onAgentsPendingCount(');
    expect(at).toBeGreaterThan(-1);
    const fn = SRC.slice(at, SRC.indexOf('\n}', at));
    expect(fn).toContain("typeof count === 'number' && Number.isFinite(count) ? count : null");
  });

  it('页签真的接到 AdminNav 与 jumpTo（接线断了要红）', () => {
    expect(SRC).toContain('<AdminNav :items="navItems" :model-value="tab" @select="jumpTo" />');
    const jump = SRC.slice(SRC.indexOf('async function jumpTo('), SRC.indexOf('/* ===== 能力清单'));
    expect(jump).toContain('tab.value = name;');
    expect(jump).toContain('onTabChange(name);');
  });

  it('第 6 个页签接到 AdminAgentsPane：懒加载 + 待审核数回传', () => {
    expect(SRC).toContain("import AdminAgentsPane from './components/AdminAgentsPane.vue';");
    expect(SRC).toContain('<AdminAgentsPane ref="agentsPaneRef" @pending-count="onAgentsPendingCount" />');
    expect(SRC).toMatch(/v-show="tab === 'agents'"\s+v-if="canConfig"/);
    const tabChange = SRC.slice(SRC.indexOf('function onTabChange('), SRC.indexOf('/* ===== 用户额度页签'));
    expect(tabChange).toContain("if (name === 'agents' && canConfig.value)");
    expect(tabChange).toContain('agentsPaneRef.value?.ensureLoaded()');
  });

  it('AdminNav 支持可选数字角标（0 / 空不渲染）', () => {
    expect(NAV).toContain('badge?: number');
    expect(NAV).toContain('v-if="it.badge && it.badge > 0"');
    expect(NAV).toContain('sadm-nav-badge');
  });

  it('页签横排、选中项用底边高亮，不再画组标题/两行说明', () => {
    expect(NAV).toMatch(/\.sadm-nav\s*\{[^}]*display:\s*flex;[^}]*overflow-x:\s*auto;/);
    expect(NAV).toMatch(/\.sadm-nav-item\.on::after\s*\{[^}]*left:\s*0;[^}]*right:\s*0;[^}]*height:\s*2px;[^}]*background:\s*var\(--el-color-primary\);/);
    expect(NAV).not.toContain('sadm-nav-group');
    expect(NAV).not.toContain('sadm-nav-tx');
  });
});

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

describe('390 不裁切（2026-12-12 视觉复查 + 2026-12-13 页签化回归）', () => {
  it('壳层不再左右分栏，主区只受容器最大宽度约束', () => {
    expect(SHELL).toMatch(/\.sadm-shell\s*\{[^}]*max-width:\s*1120px;/);
    expect(SHELL).toMatch(/\.sadm-shell-main\s*\{[^}]*min-width:\s*0;/);
    expect(SHELL).not.toMatch(/@media \(max-width: 992px\)/);
  });

  it('页签自身横滑，390 不把页面撑宽', () => {
    expect(NAV).toMatch(/\.sadm-nav\s*\{[^}]*overflow-x:\s*auto;/);
    expect(NAV).toMatch(/\.sadm-nav-item\s*\{[^}]*flex:\s*none;/);
    expect(NAV).toMatch(/\.sadm-nav-item b\s*\{[^}]*white-space:\s*nowrap;/);
  });

  it('能力表滚动容器自身限宽（否则整块面板被撑到 600+）', () => {
    expect(SRC).toMatch(/\.dcs-as-admin \.cap-tbl\s*\{[^}]*width:\s*100%;[^}]*max-width:\s*100%;[^}]*min-width:\s*0;/);
  });
});

describe('页头与文案（工单5 N-03/N-01）', () => {
  it('页头是「AI 助手管理 + 一行说明」，不再叫旧的「管理」', () => {
    expect(SRC).toContain('title="AI 助手管理"');
    expect(SRC).not.toMatch(/<AdminShell[^>]*\stitle="管理"/);
    expect(SRC).toMatch(/<AdminShell[\s\S]{0,300}\sdesc="[^"]+"/);
    expect(SHELL).toContain('$slots.actions');
  });
  it('筛选按钮统一叫「搜索」，不再写「查询」', () => {
    expect(SRC).not.toMatch(/>查询<\/el-button>/);
    expect((SRC.match(/>搜索<\/el-button>/g) || []).length).toBeGreaterThanOrEqual(2);
  });
});
