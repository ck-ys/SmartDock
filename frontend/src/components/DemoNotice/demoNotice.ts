/**
 * 「演示环境」提示条（演示模式板 Q7-1，2026-12-24 回执；第二批 Q8-1，2027-01-01 回执）：文案与判定都在这一个文件，各处共用。
 * 只算「显不显示」，不发请求、不碰用户 store 实例。
 */

/** 演示数据每天复原的时间点：细条上的「每天 04:00 复原」与规则浮层共用这一个值 */
export const DEMO_RESET_TIME = '04:00';

/** 细条上的那句话（固定文案，不带具体额度数字——额度是可配的，写死了会和实际对不上） */
export const DEMO_NOTICE_TEXT = `每天 ${DEMO_RESET_TIME} 复原`;

/** 细条上「演示规则」点开后的三行说明：能做什么 / 不能做什么 / 数据会复原（只取拍板页已定的事实） */
export const DEMO_RULES: ReadonlyArray<{ lead: string; text: string }> = [
  { lead: '可以体验', text: '对话、建任务、试用专家团，查看画像与分析。' },
  { lead: '不开放', text: '系统管理（用户、角色、模型钥匙、额度、模块开关）。' },
  { lead: '数据会复原', text: `这个账号多人共用，AI 每天有次数上限；你改的内容每天 ${DEMO_RESET_TIME} 自动还原。` }
];

/** 细条高度（拍板页定的 36px）：工作台壳按它扣布局，改这里要同步改 noticeLayout 的期望值 */
export const DEMO_NOTICE_HEIGHT_PX = 36;

/** 当前登录人是不是演示账号 → 显不显示细条。只认后端下发的 true，其余一律不显示 */
export function shouldShowDemoNotice(user: { demoAccount?: boolean } | null | undefined): boolean {
  return user?.demoAccount === true;
}
