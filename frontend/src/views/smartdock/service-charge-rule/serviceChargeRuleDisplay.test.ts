import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { serviceCodeLabel, serviceCodeQueryValue, serviceNameLabel } from './serviceChargeRuleDisplay';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.1 余额兜底策略服务码/服务名说人话', () => {
  it('服务码复用共享中文映射', () => {
    expect(serviceCodeLabel('AI_PROFILE_SCORE')).toBe('画像评分');
    expect(serviceCodeLabel('AI_PROFILE_EMBEDDING')).toBe('向量化');
  });

  it('搜索框输入中文服务名可映射回后端服务码', () => {
    expect(serviceCodeQueryValue('画像评分')).toBe('AI_PROFILE_SCORE');
    expect(serviceCodeQueryValue(' 评分润色 ')).toBe('AI_SCORE_ENHANCE');
    expect(serviceCodeQueryValue('AI_PROFILE_SCORE')).toBe('AI_PROFILE_SCORE');
    expect(serviceCodeQueryValue('')).toBe('');
  });

  it('服务名去掉「(Phase4相似检索)」内部阶段备注', () => {
    expect(serviceNameLabel('用户画像向量化(Phase4相似检索)')).toBe('用户画像向量化');
    expect(serviceNameLabel('AI画像评分')).toBe('AI画像评分');
    expect(serviceNameLabel('')).toBe('');
  });
});

describe('Q4.19/Q7.1/Q8.7 余额兜底策略页面接线', () => {
  const page = read('views/smartdock/service-charge-rule/index.vue');

  it('首列不再显示 18 位规则 ID', () => {
    expect(page).not.toContain('label="规则ID"');
    expect(page).not.toContain('row.ruleId }}</span>');
  });

  it('服务码列走共享映射、搜索占位给真实中文名、服务名去 Phase4', () => {
    expect(page).toContain('serviceCodeLabel(row.serviceCode)');
    expect(page).toContain('serviceCodeQueryValue(queryParams.serviceCode)');
    expect(page).toContain('serviceNameLabel(row.serviceName)');
    expect(page).not.toContain('AI_CALL / PROFILE_DIAGNOSE');
    expect(page).not.toContain('Phase4相似检索');
  });

  it('390 窄屏横滑提示 + 右侧渐隐', () => {
    expect(page).toContain('<p class="mobile-scroll-hint">← 左右滑动查看全部列 →</p>');
    expect(page).toContain('table-scroll-shell');
    expect(page).toContain('@scroll.passive="onTableScroll"');
    expect(page).toMatch(/linear-gradient\(to right, transparent, var\(--app-surface\) 85%\)/);
    // 表格自身撑宽后由外层容器滚动（Element Plus 内层滚动不触发外层 scroll 事件）
    expect(page).toContain('table-scroll-shell :deep(.el-table)');
    expect(page).toContain('min-width: 780px');
    expect(page).toMatch(/watch\(viewportWidth[\s\S]{0,60}updateTableAtEnd/);
  });

  it('余额兜底策略与套餐与加油包的余额兜底开关叫法区分', () => {
    expect(page).toContain('title="余额兜底策略"');
    expect(page).toContain('钱包余额不足时怎么办');
    expect(page).toContain('「套餐与加油包」');
    expect(page).toContain('「定价中心」');
    expect(page).not.toContain('「积分套餐」');
  });
});
