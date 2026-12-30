/**
 * 风控规则页展示文案（Q4.2）：
 * - GLOBAL 行是全部事件总分的聚合兜底规则，事件类型列不能直接印 GLOBAL；
 * - 种子里的英文说明 Global aggregate risk policy 在页面层兜底翻成中文（存量库未迁移时也不露英文）；
 * - 规则范围复用共享字典的 riskRuleScopeLabel。
 */
import { riskEventTypeLabel, riskRuleScopeLabel } from '@/utils/domainLabels';

const GLOBAL_SCOPE_TEXT = '全局汇总策略';
const GLOBAL_DESCRIPTION_TEXT = '全部事件总分兜底定级';
const GLOBAL_DESCRIPTION_EN = 'global aggregate risk policy';

export const riskRuleScopeText = (scope?: string | null): string => riskRuleScopeLabel(scope);

export const riskRuleEventTypeText = (eventType?: string | null, ruleScope?: string | null): string => {
  const raw = String(eventType ?? '').trim();
  if (String(ruleScope ?? '').trim() === 'GLOBAL' || raw.toUpperCase() === 'GLOBAL') return GLOBAL_SCOPE_TEXT;
  if (!raw) return '—';
  return riskEventTypeLabel(raw);
};

export const riskRuleDescriptionText = (description?: string | null, ruleScope?: string | null): string => {
  const raw = String(description ?? '').trim();
  if (!raw) return String(ruleScope ?? '').trim() === 'GLOBAL' ? GLOBAL_DESCRIPTION_TEXT : '—';
  if (raw.toLowerCase() === GLOBAL_DESCRIPTION_EN) return GLOBAL_DESCRIPTION_TEXT;
  return raw;
};
