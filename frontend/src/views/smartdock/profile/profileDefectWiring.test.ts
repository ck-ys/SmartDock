/**
 * WS-D1 缺陷修复接线守卫（源码级，不依赖浏览器对象）
 *
 * 覆盖工单：Q4.5 / Q4.6 / Q4.7 / Q4.8 / Q4.13 / Q4.15 / Q4.16 / Q4.18 /
 * Q4.25 / Q4.27 / Q5.1 / Q5.2 / Q5.3 / Q5.4 / Q7.1。
 * Q5.6 的目标文件（views/smartdock/audit/index.vue、api/smartdock/core/submission.ts）
 * 不属于 WS-D1 独占可写范围，见 report.md「跨流依赖」节。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (file: string) => fs.readFileSync(path.join(HERE, file), 'utf8').replace(/\r\n/g, '\n');

function templateOf(src: string): string {
  const start = src.indexOf('<template>');
  const script = src.indexOf('<script', start);
  expect(start, '找不到 <template>').toBeGreaterThanOrEqual(0);
  expect(script, '找不到 <script>').toBeGreaterThan(start);
  return src.slice(start + '<template>'.length, script);
}

function styleOf(src: string): string {
  const m = src.match(/<style[^>]*>([\s\S]*?)<\/style>/);
  expect(m, '找不到 <style>').not.toBeNull();
  return m![1];
}

/** 仅保留模板静态可见文本：去掉注释、插值表达式与标签（含属性） */
function staticTextOf(tpl: string): string {
  return tpl
    .replace(/<!--[\s\S]*?-->/g, ' ')
    .replace(/\{\{[\s\S]*?\}\}/g, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function countOf(text: string, needle: string): number {
  return text.split(needle).length - 1;
}

describe('Q4.5 / Q4.7 / Q4.27 / Q5.1 画像分群', () => {
  const src = read('segments.vue');
  const tpl = templateOf(src);

  it('规则摘要改用共享中文映射，输入提示不再列英文字段名', () => {
    expect(src).toContain('segmentsRuleSummary(parseRule(');
    expect(src).not.toContain('`${c.field} ${c.op}');
    expect(tpl).not.toContain('字段支持 totalScore / eventCount / lastEventDays / property.xxx / dimension.xxx');
    expect(tpl).toContain('字段名：总分 / 事件数 / 距上次事件天数 / dimension.xxx / property.xxx');
    expect(tpl).not.toContain('维度.xxx / 属性.xxx');
  });

  it('主体显示改人话（管理员（用户 1）），不再拼接 raw subjectType', () => {
    expect(tpl).toContain('subjectDisplayLabel(row)');
    expect(tpl).not.toContain('{{ row.subjectType }} · {{ row.subjectId }}');
    expect(tpl).not.toContain('{{ row.subjectType }}');
  });

  it('运行记录收起 runId 技术列，状态改中文', () => {
    expect(tpl).not.toContain('label="运行 ID"');
    expect(tpl).not.toContain('prop="runId"');
    expect(tpl).toContain('runStatusLabel(row.status)');
    expect(tpl).not.toContain('{{ row.status }}');
  });

  it('Q5.1 评估时间与成员数仍按接口字段动态展示，不写死旧值', () => {
    expect(tpl).toContain('segment.memberCount');
    expect(tpl).toContain('segment.lastEvalTime');
    expect(src).toContain('memberCount');
    expect(src).toContain('lastEvalTime');
  });
});

describe('Q4.6 / Q4.27 画像工作室', () => {
  const src = read('studio.vue');
  const tpl = templateOf(src);
  const visible = staticTextOf(tpl);

  it('EVENT_AGG / STRATEGY / PUBLISHED / DRAFT / revision 按映射改中文', () => {
    expect(tpl).toContain('profileCalcModeLabel(');
    expect(tpl).toContain('profileRuleStatusLabel(');
    expect(tpl).toContain('ruleRevisionLabel(');
    expect(tpl).toContain('ruleVersionLabel(');
    expect(visible).not.toMatch(/EVENT_AGG|STRATEGY|PUBLISHED|DRAFT|v1-builtin|revision/i);
    expect(visible).not.toContain('业务 Bean');
    expect(tpl).not.toContain('{{ row.calcMode }}');
    expect(tpl).not.toContain('{{ row.status }}');
    expect(tpl).not.toContain('{{ currentRule.ruleVersion }}');
    expect(tpl).not.toContain('revision {{ currentRule.revision }}');
    expect(tpl).not.toContain('>DRAFT<');
  });

  it('calc_config 开关、占位与确认文案改人话', () => {
    expect(tpl).not.toContain('calc_config');
    expect(tpl).toContain('直接编辑计算配置');
    expect(tpl).toContain('计算配置 JSON');
    expect(src).toContain('直接编辑计算配置');
    expect(src).not.toContain('直接编辑 calc_config');
  });
});

describe('Q4.7 / Q5.2 画像 RFM', () => {
  const src = read('rfm.vue');
  const tpl = templateOf(src);

  it('主体与内置模型说明改人话', () => {
    expect(tpl).toContain('subjectDisplayLabel(row)');
    expect(tpl).toContain('subjectTypeLabel(subjectDetail.latest.subjectType)');
    expect(tpl).toContain('profileModelCodeLabel(currentModel)');
    expect(tpl).toContain('profileModelRemark(currentModel?.remark)');
    expect(tpl).not.toContain('{{ row.subjectType }} · {{ row.subjectId }}');
    expect(tpl).not.toContain('{{ currentModel?.remark || \'无说明\' }}');
  });

  it('Q5.2 最近计算时间与近 30 天趋势按接口动态展示', () => {
    expect(tpl).toContain('overview.lastCalcTime');
    expect(tpl).toContain('trendDays');
    expect(src).toContain('getModelTrend(modelId.value, trendDays)');
  });
});

describe('Q4.8 合规中心', () => {
  const src = read('compliance.vue');
  const tpl = templateOf(src);

  it('PII 全部改敏感字段，主体类型与删除状态改中文', () => {
    expect(tpl).not.toContain('PII');
    expect(tpl).toContain('敏感字段清单');
    expect(tpl).toContain('还没有敏感字段规则');
    expect(tpl).toContain('编辑敏感字段');
    expect(tpl).toContain('新增敏感字段');
    expect(tpl).toContain('subjectTypeLabel(row.subjectType)');
    expect(tpl).toContain('deletionStatusLabel(row.status)');
    expect(tpl).not.toContain('{{ row.subjectType }}');
    expect(tpl).not.toContain('{{ row.status }}');
  });
});

describe('Q4.13 / Q4.18 引擎运维', () => {
  it('OpsPane 数据保留期标签改按数据源', () => {
    const tpl = templateOf(read('ops/OpsPane.vue'));
    expect(tpl).toContain('数据保留期（按数据源）');
    expect(tpl).not.toContain('数据保留期（本源）');
  });

  it('AdminPane 页签改协议格式，去掉 ProfileScoreEngine 内部类名', () => {
    const tpl = templateOf(read('ops/AdminPane.vue'));
    expect(tpl).toContain('label="协议格式"');
    expect(tpl).not.toContain('协议与 Schema');
    expect(tpl).not.toContain('ProfileScoreEngine');
  });

  it('ops.vue 页头副标题改协议格式', () => {
    const tpl = templateOf(read('ops.vue'));
    expect(tpl).toContain('协议格式与测试发送');
    expect(tpl).not.toContain('协议 Schema 与测试发送');
  });
});

describe('Q4.15 / Q5.4 数据分析', () => {
  const src = read('analytics.vue');
  const tpl = templateOf(src);
  const visible = staticTextOf(tpl);

  it('事件名走共享中文映射，模板不再出现裸英文事件名', () => {
    expect(src).toContain('analyticsEventLabel');
    expect(src).toContain('analyticsDeviceLabel');
    expect(src).toContain('analyticsBrowserLabel');
    expect(tpl).toContain('analyticsEventLabel(step.eventName)');
    expect(tpl).toContain('analyticsEventLabel(item.eventName)');
    expect(tpl).not.toContain('page_view');
    expect(tpl).not.toContain('search / keyword');
    expect(tpl).not.toContain('user.login');
    expect(visible).not.toMatch(/page_view|user\.login/);
    expect(visible).toContain('页面浏览');
  });

  it('终端 / 浏览器未知项单独展示，不再直接渲染 raw deviceType/browser', () => {
    expect(src).toContain('splitAnalyticsBreakdown(');
    expect(tpl).toContain('breakdownRows(block.type)');
    expect(tpl).toContain('breakdownUnknown(block.type)');
    expect(tpl).toContain('analyticsDeviceLabel(sessionDetail.session.deviceType');
    expect(tpl).toContain('analyticsBrowserLabel(sessionDetail.session.browser');
    expect(tpl).not.toContain('sessionDetail.session.deviceType ||');
    expect(tpl).not.toContain('sessionDetail.session.browser ||');
  });

  it('Q4-1 纯未知按原行显示各自次数人数不求和，收起空表/导入/点行提示，混合保留真行，加载与失败不冒充零条', () => {
    expect(src).toContain('summarizeAnalyticsBreakdown');
    const start = tpl.indexOf("breakdownView(block.type).state === 'unknown-only'");
    const end = tpl.indexOf('<div v-else-if=', start);
    expect(start).toBeGreaterThanOrEqual(0);
    expect(end).toBeGreaterThan(start);
    const unknownOnly = tpl.slice(start, end);
    expect(unknownOnly).toContain('v-for="(u, ui) in breakdownView(block.type).unknown"');
    expect(unknownOnly).toContain('{{ formatNumber(u.events) }} 次事件 · {{ formatNumber(u.uv) }} 人');
    expect(unknownOnly).toContain('breakdownView(block.type).reason');
    expect(unknownOnly).not.toContain('unknownEvents');
    expect(unknownOnly).not.toContain('unknownUv');
    expect(src).not.toContain('unknownEvents');
    expect(src).not.toContain('unknownUv');
    const view = read('profileView.ts');
    expect(view).not.toContain('unknownEvents');
    expect(view).not.toContain('unknownUv');
    expect(view).not.toContain('split.unknown.reduce');
    expect(tpl).toContain("breakdownView(block.type).state === 'loading' || breakdownView(block.type).state === 'error'");
    expect(tpl).toContain('v-if="breakdownRows(block.type).length"');
  });
});

describe('Q4.16 画像详情', () => {
  const src = read('detail.vue');
  const tpl = templateOf(src);
  const visible = staticTextOf(tpl);

  it('来源 / 身份 / 规则版本 / 状态 / 时间窗 / 算子 / 满分值改中文', () => {
    expect(src).toContain("from '@/utils/domainLabels'");
    expect(src).toContain('profileIdentityTypeLabel');
    expect(src).toContain('profileRuleStatusLabel');
    expect(src).toContain('profileOperatorLabel');
    expect(src).toContain('profileWindowLabel');
    expect(tpl).toContain('ruleVersionLabel(');
    expect(tpl).toContain('profileWindowLabel(row.tags?.window)');
    expect(tpl).toContain('profileOperatorLabel(');
    expect(visible).not.toContain('scoreMax');
    expect(visible).toContain('满分值归一化到 100 后加权');
    expect(tpl).not.toContain('快照 {{ h.snapshotId }}');
  });

  it('事实标签 key 改中文并收起原始快照 ID', () => {
    expect(src).toContain('profileFactTagLabel(');
    expect(src).not.toContain('`${dim.dimName} · ${key}=${text}`');
    expect(src).not.toContain('${key}=${text}');
  });

  it('维度列不再直接渲染内部 dimCode，只显示中文维度名（无中文名时才回退）', () => {
    expect(tpl).toContain('{{ row.dimName || row.dimCode }}');
    expect(tpl).not.toContain('<span class="dim-code">{{ row.dimCode }}</span>');
  });
});

describe('Q4.25 / Q5.3 画像列表', () => {
  const src = read('index.vue');
  const tpl = templateOf(src);

  it('依据抽屉身份类型走共享映射，状态改用互斥纯函数', () => {
    expect(tpl).toContain('profileIdentityTypeLabel(basisData.subjectType)');
    expect(tpl).toContain('profileStatusLabel(row)');
    expect(src).toContain('profileStatusLabel');
    expect(tpl).not.toContain('{{ basisData.subjectType }}');
  });
});

describe('Q7.1 390 表格统一横向滚动提示与右侧渐隐', () => {
  const cases: Array<[string, number]> = [
    ['compliance.vue', 3],
    ['ops/OpsPane.vue', 2],
    ['ops/AdminPane.vue', 1]
  ];

  for (const [file, expectedTables] of cases) {
    it(`${file}：每个表格都有提示 + 右侧渐隐样式`, () => {
      const src = read(file);
      const tpl = templateOf(src);
      const style = styleOf(src);
      const tableCount = (tpl.match(/<el-table(?=[\s>])/g) || []).length;
      expect(tableCount).toBe(expectedTables);
      expect(countOf(tpl, 'mobile-scroll-hint')).toBe(expectedTables);
      expect(tpl).toContain('← 左右滑动查看全部列 →');
      expect(style).toContain('max-width: 992px');
      expect(style).toContain('mask-image');
      expect(style).toContain('linear-gradient');
    });
  }
});
