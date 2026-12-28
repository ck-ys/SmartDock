-- ============================================================
-- 2026-12-28 更新日志：专家、知识库与专门领域正式化（板 20261228-expert-kb-formal v1.17.0）
-- 可重复执行：按 version 唯一索引防重（ON CONFLICT (version) WHERE del_flag='0' DO NOTHING）
-- 基线说明：更新日志条目自 v1.11.3 起由增量迁移 / 页面发布维护，baseline 不收录。
-- 回滚：DELETE FROM dcs_changelog WHERE log_id=2026122812000000001 AND version='v1.17.0';
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2026122812000000001,
     'v1.17.0',
     '专家包扩充与来源分级、知识库检索引用可查、审慎专家拒绝硬答',
     '[{"type":"new","text":"专家包新增 4 个专家包（金融与财务、企业管理、文档与办公、计划与项目管理），另有 3 个包升级到新版本（产品与需求、研究与调研、健康与医疗）；每个包都附了验收记录（10 道验收题 + 7 项基础自检）。"},{"type":"optimize","text":"专家包加了来源分级（官方精选 / 社区验证 / 自导入），详情里能看到来源仓库和分级；健康与医疗、社工与个案、金融与财务三个审慎领域会写明免责声明与禁止事项，安装前需要确认。"},{"type":"new","text":"知识库页新增「检索与引用」区：可查看最近检索记录、问题文本、命中条数、延迟和结果（日志保留 90 天）；新装或升级后的审慎专家必须绑定知识库，知识库不可用时直接拒绝回答，不再硬答（存量审慎专家暂不改变行为）。"}]'::text,
     '["000000"]'::text,
     '1',
     CURRENT_TIMESTAMP,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;
