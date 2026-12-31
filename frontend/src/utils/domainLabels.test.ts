import { describe, expect, it } from 'vitest';
import {
  analyticsBrowserLabel,
  analyticsDeviceLabel,
  analyticsEventLabel,
  cleanupTableLabel,
  noticeTypeLabel,
  profileCalcModeLabel,
  profileConditionOpLabel,
  profileFieldLabel,
  profileIdentityTypeLabel,
  profileOperatorLabel,
  profileRuleStatusLabel,
  profileWindowLabel,
  riskEventTypeLabel,
  riskRuleScopeLabel,
  sensitiveCategoryLabel,
  serviceCodeLabel,
  whitelistTypeLabel
} from './domainLabels';

describe('domainLabels', () => {
  it('服务码全部映射成中文，未知值保留原文', () => {
    expect(serviceCodeLabel('AI_PROFILE_SCORE')).toBe('画像评分');
    expect(serviceCodeLabel('ADMIN_GIFT')).toBe('开户赠送');
    expect(serviceCodeLabel('AI_CREDIT_SUBSCRIBE')).toBe('套餐与加油包订阅扣款');
    expect(serviceCodeLabel('UNKNOWN_X')).toBe('UNKNOWN_X');
    expect(serviceCodeLabel(null)).toBe('—');
  });

  it('风控枚举走中文映射', () => {
    expect(riskEventTypeLabel('SENSITIVE_WORD')).toBe('敏感词命中');
    expect(riskRuleScopeLabel('GLOBAL')).toBe('全局兜底策略');
    expect(riskRuleScopeLabel('EVENT')).toBe('按事件类型累计');
    expect(sensitiveCategoryLabel('GENERAL')).toBe('通用');
    expect(whitelistTypeLabel('USER')).toBe('用户白名单');
  });

  it('画像枚举与字段改写成人话', () => {
    expect(profileCalcModeLabel('EVENT_AGG')).toBe('事件聚合');
    expect(profileCalcModeLabel('STRATEGY')).toBe('业务规则计算');
    expect(profileRuleStatusLabel('PUBLISHED')).toBe('已发布');
    expect(profileConditionOpLabel('LT')).toBe('低于');
    expect(profileConditionOpLabel('GTE')).toBe('不低于');
    expect(profileFieldLabel('totalScore')).toBe('总分');
    expect(profileFieldLabel('dimension.level')).toBe('维度：level');
    expect(profileFieldLabel('property.city')).toBe('属性：city');
    expect(profileIdentityTypeLabel('user')).toBe('用户');
    expect(profileOperatorLabel('AVG')).toBe('平均');
    expect(profileWindowLabel('rolling-30d')).toBe('近 30 天滚动');
  });

  it('分析事件名、终端与浏览器未知项不再显示 (未知) 100%', () => {
    expect(analyticsEventLabel('page_view')).toBe('页面浏览');
    expect(analyticsEventLabel('dcs.task_run')).toBe('业务采集事件');
    expect(analyticsEventLabel('custom.event')).toBe('custom.event');
    expect(analyticsDeviceLabel('(未知)')).toBe('未识别设备');
    expect(analyticsDeviceLabel('')).toBe('未识别设备');
    expect(analyticsBrowserLabel('(未知)')).toBe('未识别浏览器');
    expect(analyticsBrowserLabel('chrome')).toBe('Chrome');
  });

  it('清理报告内部表名与消息类型映射', () => {
    expect(cleanupTableLabel('assistant_message')).toBe('助手消息');
    expect(cleanupTableLabel('automation')).toBe('自动化任务');
    expect(cleanupTableLabel('custom_table')).toBe('custom_table');
    expect(noticeTypeLabel('DAILY_DIGEST')).toBe('每日摘要');
    expect(noticeTypeLabel('WHAT')).toBe('通知');
  });
});
