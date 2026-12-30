import { describe, expect, it } from 'vitest';
import { riskRuleDescriptionText, riskRuleEventTypeText, riskRuleScopeText } from './riskRulePresentation';

describe('风控规则展示文案（Q4.2）', () => {
  it('GLOBAL 行事件类型显示中文「全局汇总策略」', () => {
    expect(riskRuleEventTypeText('GLOBAL', 'GLOBAL')).toBe('全局汇总策略');
    expect(riskRuleEventTypeText('TASK_CONTENT_RISK', 'EVENT')).toBe('任务内容风险');
  });

  it('全局汇总策略英文说明改中文', () => {
    expect(riskRuleDescriptionText('Global aggregate risk policy', 'GLOBAL')).toBe('全部事件总分兜底定级');
    expect(riskRuleDescriptionText('全局汇总策略说明', 'GLOBAL')).toBe('全局汇总策略说明');
  });

  it('规则范围走共享中文映射', () => {
    expect(riskRuleScopeText('GLOBAL')).toBe('全局兜底策略');
    expect(riskRuleScopeText('EVENT')).toBe('按事件类型累计');
  });
});
