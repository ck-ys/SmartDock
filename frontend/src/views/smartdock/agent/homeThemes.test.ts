/**
 * C6 首页主题变体接线守卫（2026-12-26）：5 套主题由 settingsStore.workbenchTheme 驱动。
 * 读 index.vue 源码钉住：模板原版 / 方案分支、字号与列宽只消费 B 席变量、方案三 1440 四列 / 390 两列细线卡、
 * 顶部提示条三套方案降噪、样式无字面色值 / 无档外字号字面量，且共用逻辑（权限 / 三态 / 点击预填）不回退。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8').replace(/\r\n/g, '\n');

const vue = read('index.vue');
const template = vue.slice(0, vue.indexOf('<script'));
const script = vue.slice(vue.indexOf('<script'), vue.indexOf('<style'));
const style = vue.slice(vue.indexOf('<style'));

const ORIG_SELECTOR = "html[data-ws-theme='orig-light'],\nhtml[data-ws-theme='orig-dark']";
const SCHEME1_SELECTOR = "html[data-ws-theme='scheme-1']";
const SCHEME2_SELECTOR = "html[data-ws-theme='scheme-2']";
const SCHEME3_SELECTOR = "html[data-ws-theme='scheme-3']";

/** 取 <style> 里某个主题根块（从选择器开始到下一个顶层 html[data-ws-theme= 之前） */
function blockOf(selector: string): string {
  const start = style.indexOf(selector);
  expect(start, `样式里找不到主题块 ${selector}`).toBeGreaterThan(-1);
  const rest = style.slice(start + selector.length);
  const next = rest.search(/\nhtml\[data-ws-theme=/);
  return next === -1 ? rest : rest.slice(0, next);
}

describe('C6 首页主题：5 套主题共用一套中文短句卡片（2026-12-27 Q1-1）', () => {
  it('模板不再按原版 / 方案分叉，主题判定不再参与卡片渲染', () => {
    expect(script).toContain("import { homeCardView } from './homeCardCopy';");
    expect(script).not.toContain('isOriginalWorkbenchTheme');
    expect(script).not.toContain('originalTheme');
    expect(template).not.toContain("=== 'orig-light'");
    expect(template).not.toContain("=== 'scheme-3'");
  });
});

describe('Q1 首页卡片统一：5 套主题走 homeCardView，副标题改实话，加换一批（2026-12-27）', () => {
  const cardsStart = template.indexOf('<section class="ag-chips-wrap"');
  const cardsEnd = template.indexOf('</section>', cardsStart);
  const cardsTpl = cardsStart > -1 && cardsEnd > cardsStart ? template.slice(cardsStart, cardsEnd) : '';

  it('卡片区 5 套主题共用同一份 DOM：一律 homeCardView 中文短句 + 线性图标，不再有字母图标 / 原文说明分支', () => {
    expect(cardsTpl).toContain('<IconSpan :name="homeCardView(s).icon" :size="14" />');
    expect(cardsTpl).toContain('{{ homeCardView(s).title }}');
    expect(cardsTpl).toContain('{{ homeCardView(s).desc }}');
    expect(cardsTpl).not.toContain('s.name.slice(0, 1)');
    expect(cardsTpl).not.toContain('{{ s.desc }}');
    expect(cardsTpl).not.toContain('v-if="originalTheme"');
  });

  it('卡片保留不可用原因、aria/title 文案与点击/悬停预填接线', () => {
    expect(cardsTpl).toContain('暂不可用 · {{ s.disabledReason }}');
    expect(cardsTpl).toContain('@click="pick(s)"');
    expect(cardsTpl).toContain('@mouseenter="onCardEnter(s)"');
    expect(cardsTpl).toContain('@mouseleave="onCardLeave(s)"');
    expect(cardsTpl).toContain('aria-disabled="!s.available"');
  });

  it('副标题改成实话：@ 引用任务、/ 调技能，不再说 @ 带文件', () => {
    expect(template).toContain('选一张卡，或直接说要做的事；@ 引用任务、/ 调技能。卡片只帮填进输入框，不会自动发送。');
    expect(template).not.toContain('@ 带文件');
    expect(template).toContain('今天帮你做点什么');
  });

  it('卡片只填进输入框、不自动发送；全部技能一步直达技能清单', () => {
    expect(script).toContain('wsRef.value?.setDraft(sentenceOf(s));');
    expect(script).not.toMatch(/function pick\(s: SkillCandoRow\)[\s\S]{0,400}?emit\('send'/);
    expect(template).toContain('@click="go(\'/agent/settings?s=skills\')"');
  });

  it('卡片区有「换一批」：只轮换卡片池，不引入分时问候和插件推荐', () => {
    // DSFlash D-09：删除未授权分组标题「试试这些」，只保留板上列出的「换一批」
    expect(cardsTpl).not.toContain('试试这些');
    expect(cardsTpl).toContain('@click="nextCardBatch"');
    expect(cardsTpl).toContain('换一批');
    expect(cardsTpl).toContain('v-for="s in visibleCards"');
    expect(script).toContain("import { buildCardPool, cardBatch, nextCardOffset, hasNextCardBatch, sortAvailableFirst } from '@/components/Assistant/homeCards';");
    expect(script).toContain('buildCardPool(');
    expect(script).toContain('sortAvailableFirst(cardBatch(cardPool.value, cardOffset.value))');
    expect(script).toContain('nextCardOffset(');
    expect(vue).not.toMatch(/早上好|下午好|晚上好|分时问候|插件推荐/);
  });
});

describe('C6 共用逻辑不回退（v9 权限 / 三态 / 预填）', () => {
  it('权限守卫与无权限说明仍在', () => {
    expect(vue).toContain('canUseAssistant');
    expect(vue).toContain('当前账号没有使用 AI 助手的权限——找管理员开通后再试。');
    expect(vue).toContain('v-if="canUseAssistant && visibleCards.length"');
  });
  it('加载骨架屏 / 失败重试 / 空态仍在', () => {
    expect(template).toContain('ag-cards-skeleton');
    expect(template).toContain('v-else-if="loading"');
    expect(template).toContain('v-else-if="failed"');
    expect(template).toContain('@click="loadSkillStrip()"');
    expect(template).toContain('{{ stripEmptyText }}');
  });
  it('技能条开启引导、全部技能入口与不可用计数仍在', () => {
    expect(template).toContain('<ModuleEnableGuide');
    expect(template).toContain('@click="go(\'/agent/settings?s=skills\')"');
    expect(template).toContain('unavailableSkillCount');
  });
  it('悬停 / 点击预填与深链、提示条高度逻辑仍在', () => {
    expect(script).toContain('wsRef.value?.setGhostText(sentenceOf(s));');
    expect(script).toContain('wsRef.value?.setDraft(sentenceOf(s));');
    expect(script).toContain('wsRef.value?.focusComposer();');
    expect(template).toContain("'--notice-h': noticeHeight");
    expect(style).toContain('var(--notice-h, 0px)');
    expect(vue).toContain('<DefaultPwdNotice');
    expect(vue).toContain('<BillingClosedNotice />');
  });
});

describe('C6 字号与列宽：只消费 B 席的 --ws-home-title-size / --ws-home-col-max', () => {
  it('页面里不重复定义这两个变量', () => {
    expect(style).not.toMatch(/--ws-home-title-size\s*:/);
    expect(style).not.toMatch(/--ws-home-col-max\s*:/);
  });

  it('原版浅 / 深：34px 标题 + 672 列宽', () => {
    const block = blockOf(ORIG_SELECTOR);
    expect(block).toContain('font-size: var(--ws-home-title-size, 34px);');
    expect(block).toContain('max-width: var(--ws-home-col-max, 672px);');
  });

  it('方案一：34px 标题 + 720 列宽，留白收紧', () => {
    const block = blockOf(SCHEME1_SELECTOR);
    expect(block).toContain('font-size: var(--ws-home-title-size, 34px);');
    expect(block).toContain('max-width: var(--ws-home-col-max, 720px);');
    // 留白收紧：副标题与卡片区上边距比基础（方案二/原版）更紧
    expect(block).toMatch(/\.ag-sub\s*\{[^}]*margin-top:\s*6px;/);
    expect(block).toMatch(/\.ag-chips-wrap\s*\{[^}]*margin-top:\s*12px;/);
    expect(style).toMatch(/@media \(min-width: 993px\)\s*\{[\s\S]*?data-ws-theme='scheme-1'[\s\S]*?--ag-lift: clamp\(0px, 1\.8vh, 20px\);/);
  });

  it('方案二：30px 标题 + 720 列宽，卡片保持现状（不在主题块改卡片基线）', () => {
    const block = blockOf(SCHEME2_SELECTOR);
    expect(block).toContain('font-size: var(--ws-home-title-size, 30px);');
    expect(block).toContain('max-width: var(--ws-home-col-max, 720px);');
    expect(block).not.toMatch(/\.ag-card\s*\{/);
  });

  it('方案三：28px 标题 + 720 列宽', () => {
    const block = blockOf(SCHEME3_SELECTOR);
    expect(block).toContain('font-size: var(--ws-home-title-size, 28px);');
    expect(block).toContain('max-width: var(--ws-home-col-max, 720px);');
  });
});

describe('C6 方案三：1440 四列细线卡 / 390 两列', () => {
  it('桌面四列并排 + 细线卡（白底 1px 边框、无明显阴影）', () => {
    const block = blockOf(SCHEME3_SELECTOR);
    expect(block).toContain('grid-template-columns: repeat(4, minmax(0, 1fr));');
    expect(block).toMatch(/\.ag-card\s*\{[^}]*border:\s*1px solid var\(--app-border\);/);
    expect(block).toMatch(/\.ag-card\s*\{[^}]*background:\s*var\(--app-surface\);/);
    expect(block).toMatch(/\.ag-card\s*\{[^}]*box-shadow:\s*none;/);
    expect(block).toMatch(/\.ag-card:hover\s*\{[^}]*box-shadow:\s*none;/);
  });

  it('390 手机档仍为两列', () => {
    expect(style).toMatch(
      /@media \(max-width: 992px\)\s*\{[\s\S]*?data-ws-theme='scheme-3'\]\s*\.ag-cards\s*\{\s*grid-template-columns:\s*repeat\(2,\s*minmax\(0,\s*1fr\)\);/
    );
  });

  it('390 手机档卡片高度统一 96px（覆盖主题块的 106 / 112px）', () => {
    const media = style.slice(style.indexOf('@media (max-width: 992px)'));
    expect(media).toMatch(/html\[data-ws-theme\]\s+\.ag-card\s*\{\s*min-height:\s*96px;/);
  });
});

describe('C6 顶部公告 / 提醒条：方案一 / 二安静细条、方案三一条细线', () => {
  for (const [label, selector] of [
    ['方案一', SCHEME1_SELECTOR],
    ['方案二', SCHEME2_SELECTOR],
    ['方案三', SCHEME3_SELECTOR]
  ] as const) {
    it(`${label} 对现有默认密码 / 计费提示条与页内提示条降噪（不改功能与高度）`, () => {
      const block = blockOf(selector);
      expect(block).toMatch(/:deep\(\.dpn\)/);
      expect(block).toMatch(/:deep\(\.bcn\)/);
      expect(block).toMatch(/\.ag-alert/);
      expect(block).toContain('border-bottom: 1px solid var(--app-border);');
      expect(block).toContain('color: var(--app-muted);');
    });
  }
  it('方案三是一条细线（白底），方案一 / 二用安静底', () => {
    expect(blockOf(SCHEME3_SELECTOR)).toMatch(/\.ag-alert\s*\{[^}]*background:\s*var\(--app-surface\);/);
    expect(blockOf(SCHEME1_SELECTOR)).toMatch(/\.ag-alert\s*\{[^}]*background:\s*var\(--app-raised\);/);
    expect(blockOf(SCHEME2_SELECTOR)).toMatch(/\.ag-alert\s*\{[^}]*background:\s*var\(--app-raised\);/);
  });
});

describe('C6 样式护栏：不写字面色值 / 档外字号字面量', () => {
  const FONT_OK = new Set(['12px', '13px', '14px', '15px', '20px', '26px']);
  const declStyle = style.replace(/\/\*[\s\S]*?\*\//g, '');
  it('index.vue 样式区没有 hex / rgb() / hsl() 字面色值', () => {
    expect(declStyle).not.toMatch(/#[0-9a-fA-F]{3,8}\b/);
    expect(declStyle).not.toMatch(/\b(?:rgba?|hsla?)\(/);
  });
  it('所有 font-size 要么是 var(--...)，要么落在六档白名单内', () => {
    const bad: string[] = [];
    for (const m of style.matchAll(/font-size\s*:\s*([^;}\n]+)/g)) {
      const v = m[1].trim().replace(/\s+/g, ' ');
      if (/^\d/.test(v) && !FONT_OK.has(v)) bad.push(v);
    }
    expect(bad).toEqual([]);
  });
  it('恢复的原版卡仍用令牌（--bd / --panel / --app-raised），不写死颜色', () => {
    const block = blockOf(ORIG_SELECTOR);
    expect(block).toContain('border: 1px solid var(--bd);');
    expect(block).toContain('background: var(--panel);');
    expect(block).toContain('background: var(--app-raised);');
  });
});
