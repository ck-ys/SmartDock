-- ============================================================
-- 2026-12-27 更新日志：企业后台 + 工作台界面缺陷清零（板 20261227-ui-defect-audit v1.1）
-- 可重复执行：按 version 唯一索引防重（ON CONFLICT (version) WHERE del_flag='0' DO NOTHING）
-- 基线说明：更新日志条目自 v1.11.3 起由增量迁移 / 页面发布维护，baseline 不收录。
-- 回滚：DELETE FROM dcs_changelog WHERE log_id=2026122712000000001 AND version='v1.16.2';
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2026122712000000001,
     'v1.16.2',
     '企业后台与工作台体验清理：46 处界面缺陷修复、文案人话化、菜单图标区分',
     '[{"type":"fix","text":"后台和工作台的 46 处界面小毛病修掉了：设置页空列表按钮能点、知识库连接能取消、删除确认默认停在「取消」、手机窄屏下角色/租户套餐/风控规则/页签不再被截；我的消息能看全文，悬浮助手球不再压住最后一行。"},{"type":"optimize","text":"首页和文案更贴近使用者：成员首页换成「从这里开始」三件事，后台页头统一为标题加一行说明；数据源显示名改为「业务事件」，扩展市场版本号与更新日志一致，菜单和侧栏图标区分开，页面标签页标题跟着页面变。"},{"type":"optimize","text":"密钥与计费页更好认：钥匙圆点改中性色并用文字说明状态，最后一把钥匙有不可删提示，危险按钮统一红色；用量与成本、账户与账单的指标卡与空态文案整理一致。"}]'::text,
     '["000000"]'::text,
     '1',
     CURRENT_TIMESTAMP,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;
