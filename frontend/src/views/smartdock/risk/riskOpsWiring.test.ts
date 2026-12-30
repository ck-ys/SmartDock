/**
 * 20261227 工单 3 · 风控页面接线守卫：
 * - M390-02：规则配置手机上改成卡片（事件类型/说明/单次分值/窗口/阈值/操作），1440 桌面表格不变
 * - RISK-01：事件流水 / 自动处置筛选「标签在上、输入在下」，用户 ID(精确) 不再被压住
 * - Q8：页内筛选按钮叫「搜索」；敏感词库 / 机检开关页头跟着菜单新名
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('M390-02 · 规则配置手机卡片', () => {
  const page = read('views/smartdock/risk/rules.vue');

  it('用真实宽度判断走条件渲染：手机卡片、桌面原表格', () => {
    expect(page).toContain('useWindowSize');
    expect(page).toContain('const { width: viewportWidth } = useWindowSize();');
    expect(page).toContain('const isMobile = computed(() =>');
    expect(page).toContain('v-if="!isMobile"');
    expect(page).toMatch(/v-else[\s\S]{0,160}rule-cards/);
    expect(page).toContain('<el-table v-loading="loading" :data="rules"');
  });

  it('卡片逐项显示：事件类型 / 说明 / 单次分值 / 窗口 / 阈值 / 启用 / 操作', () => {
    const cardStart = page.indexOf('class="rule-cards"');
    expect(cardStart).toBeGreaterThan(0);
    const cards = page.slice(cardStart, page.indexOf('<!-- Req 7.2', cardStart));
    for (const text of [
      'riskRuleEventTypeText(row.eventType, row.ruleScope)',
      'riskRuleDescriptionText(row.description, row.ruleScope)',
      '单次分值',
      '窗口(分钟)',
      'thresholdL1',
      'thresholdL2',
      'thresholdL3',
      'thresholdL4',
      '已启用',
      'onSave(row)',
      'onDelete(row)'
    ]) {
      expect(cards, `手机卡片缺少 ${text}`).toContain(text);
    }
    expect(cards).toContain('v-for="row in rules"');
    expect(cards).toContain('rule-card');
  });

  it('卡片补空态；桌面表格的固定操作列与字段绑定保留', () => {
    expect(page).toContain('暂无风控规则');
    expect(page).toContain('fixed="right"');
    expect(page).toContain('row.weight');
    expect(page).toContain('row.windowMinutes');
  });
});

describe('RISK-01 · 筛选项标签在上、输入在下', () => {
  for (const file of ['views/smartdock/risk/events.vue', 'views/smartdock/risk/actions.vue']) {
    it(`${file}：筛选 form 用 label-position="top" 且按钮底部对齐`, () => {
      const page = read(file);
      expect(page).toMatch(/<el-form[^>]*class="ui-toolbar filter-form"[^>]*label-position="top"|<el-form[^>]*label-position="top"[^>]*class="ui-toolbar filter-form"/);
      expect(page).toMatch(/\.filter-form\s*\{[\s\S]{0,160}align-items:\s*flex-end/);
      expect(page).toContain('用户ID');
      expect(page).toContain('(精确)');
    });
  }
});

describe('Q8 · 风控页搜索按钮与页头新名', () => {
  it('列表筛选按钮统一叫「搜索」', () => {
    for (const file of ['views/smartdock/risk/events.vue', 'views/smartdock/risk/actions.vue', 'views/smartdock/risk/sensitive-word.vue']) {
      const page = read(file);
      expect(page).toMatch(/@click="onSearch">搜索<\/el-button>/);
      expect(page).not.toMatch(/@click="onSearch">查询<\/el-button>/);
    }
  });

  it('敏感词库页头标题不再写「内容安全词库」', () => {
    const page = read('views/smartdock/risk/sensitive-word.vue');
    expect(page).toContain('title="敏感词库"');
    expect(page).not.toContain('内容安全词库');
  });

  it('机检开关页头标题不再写旧菜单名，开关文案同步', () => {
    const page = read('views/smartdock/risk/content-config.vue');
    expect(page).toContain('title="机检开关"');
    expect(page).not.toContain('title="内容机检"');
    expect(page).toContain('机检总开关');
    expect(page).not.toContain('内容机检总开关');
  });

  it('总览页前往该页的按钮文案跟着新菜单名', () => {
    const page = read('views/smartdock/risk/dashboard.vue');
    expect(page).not.toContain('去内容机检设置');
    expect(page).toContain('去机检开关设置');
  });
});

describe('20261229 Q3.1 · 风控大盘死链修正', () => {
  it('3 处「去机检开关设置」跳真实路由常量 /risk/content-config', () => {
    const page = read('views/smartdock/risk/dashboard.vue');
    const routes = read('views/smartdock/risk/riskRoutes.ts');
    expect(routes).toContain("'/risk/content-config'");
    expect(page).toContain("import { RISK_ROUTE_CONTENT_CONFIG } from './riskRoutes';");
    expect((page.match(/router\.push\(RISK_ROUTE_CONTENT_CONFIG\)/g) || []).length).toBe(3);
    expect(page).not.toContain('/risk/config/content-config');
  });
});

describe('20261229 Q3.6/Q3.7 · 机检开关与风控大盘口径', () => {
  it('机检开关说明写「重启后恢复当前部署默认档」，不写死观察模式', () => {
    const page = read('views/smartdock/risk/content-config.vue');
    expect(page).toContain('重启后恢复当前部署默认档');
    expect(page).not.toContain('重启后恢复配置文件默认档');
    expect(page).not.toContain('观察模式，只记不拦');
    expect(page).not.toContain('关（默认）');
  });

  it('风控大盘删掉「接入前为 0」，改近 7 天口径', () => {
    const page = read('views/smartdock/risk/dashboard.vue');
    expect(page).not.toContain('接入前为 0');
    expect(page).toContain('近 7 天文件审核驳回事件');
  });
});

describe('20261229 Q4.2/Q4.3/Q4.4/Q4.26/Q5.8/Q5.10 · 风控页人话与口径', () => {
  it('规则页 GLOBAL / 英文说明走中文映射，新增弹窗不再提示英文枚举', () => {
    const page = read('views/smartdock/risk/rules.vue');
    expect(page).toContain('riskRuleEventTypeText');
    expect(page).toContain('riskRuleDescriptionText');
    expect(page).not.toContain('输入新英文枚举');
    expect(page).not.toContain('GLOBAL 行是全部事件总分');
  });

  it('白名单页副标题与类型列走共享中文映射', () => {
    const page = read('views/smartdock/risk/whitelist.vue');
    expect(page).toContain("import { whitelistTypeLabel } from '@/utils/domainLabels';");
    expect(page).toContain('whitelistTypeLabel(row.listType)');
    expect(page).not.toContain('USER 使用数字 ID');
  });

  it('敏感词分类走共享映射，弹窗占位不再出现英文枚举', () => {
    const page = read('views/smartdock/risk/sensitive-word.vue');
    expect(page).toContain("import { SENSITIVE_CATEGORY_LABELS, sensitiveCategoryLabel } from '@/utils/domainLabels';");
    expect(page).toContain('sensitiveCategoryLabel(row.category)');
    expect(page).not.toContain('GENERAL / POLITICS / ABUSE');
    expect(page).not.toContain('placeholder="GENERAL"');
    expect(page).not.toContain('`${label} (${key})`');
  });

  it('敏感词统计叫「当前生效规则数」并标明观察模式未拦截', () => {
    const page = read('views/smartdock/risk/sensitive-word.vue');
    expect(page).toContain('当前生效规则数');
    expect(page).toContain('当前观察模式未拦截');
    expect(page).toContain('拦截已启用（命中阻断词将拒绝提交）');
    expect(page).toContain('getContentConfigState');
    expect(page).toContain('contentBlockEnabled');
    expect(page).not.toContain('命中即拒绝提交');
  });

  it('Q8.6 敏感词备注按接口数据原样展示（去演示前缀由数据清理负责）', () => {
    const page = read('views/smartdock/risk/sensitive-word.vue');
    expect(page).toContain("row.remark || '发送前实时检测'");
  });
});
