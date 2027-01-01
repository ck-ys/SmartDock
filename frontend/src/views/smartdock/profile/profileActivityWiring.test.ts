/**
 * Q4-1 活跃分析接线守卫（源码级，不依赖浏览器对象）：
 * - 页头按实际响应显示图表区间，且只在活跃页签显示「最多 90 天」
 * - 图下会话构成使用「次」与对应日期，不再把会话数写成人数
 * - 慢响应防错：请求序号只让最后一次响应回填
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

function activitySection(tpl: string): string {
  const start = tpl.indexOf('name="activity"');
  expect(start, '找不到活跃分析页签').toBeGreaterThanOrEqual(0);
  const end = tpl.indexOf('name="sessions"', start);
  expect(end, '找不到使用明细页签').toBeGreaterThan(start);
  return tpl.slice(start, end);
}

describe('Q4-1 活跃分析', () => {
  const src = read('analytics.vue');
  const tpl = templateOf(src);
  const pane = activitySection(tpl);

  it('活跃页头日期取响应范围，且「最多 90 天」只在活跃页签出现', () => {
    expect(src).toContain('activityHeaderText(activityData)');
    expect(tpl).toContain("tab === 'activity'");
    expect(tpl).toContain('v-if="tab === \'activity\'"');
    expect(tpl).toContain('最多 90 天');
    expect(tpl).toContain(':max="analyticsDayLimit(tab)"');
    expect(src).toContain('analyticsDayLimit');
    expect(src).toContain('clampAnalyticsDays');
  });

  it('图下用「会话构成」「首次会话 / 回访会话」，单位为次并显示对应日期', () => {
    expect(pane).toContain('activityCompositionText(activityData?.newVsReturning)');
    expect(pane).not.toContain('新用户');
    expect(pane).not.toContain('老用户');
    expect(pane).not.toContain('最新一天（');
    expect(pane).not.toContain('}} 人');
    expect(pane).toContain('周活看 7 天，月活看 30 天');
  });

  it('慢响应不回填旧请求，失败也只标最新请求', () => {
    expect(src).toContain('activityReqSeq');
    expect(src).toContain('const seq = ++activityReqSeq');
    expect(src).toContain('if (seq === activityReqSeq) activityData.value = data');
    expect(src).toContain('if (seq === activityReqSeq) loadErrors.activity = true');
    expect(src).toContain('if (seq === activityReqSeq) activityLoading.value = false');
    expect(src).not.toContain("loadActivity = wrapLoad('activity', loadActivity)");
  });

  it('接口类型包含响应实际区间字段', () => {
    const api = fs.readFileSync(path.resolve(HERE, '../../../api/smartdock/core/analytics.ts'), 'utf8');
    const iface = api.match(/export interface AnalyticsActivity \{([\s\S]*?)\}/)?.[1] || '';
    expect(iface).toMatch(/from:\s*string/);
    expect(iface).toMatch(/to:\s*string/);
  });
});
