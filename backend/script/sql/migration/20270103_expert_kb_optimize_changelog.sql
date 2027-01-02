-- ============================================================
-- 2027-01-03 更新日志：专家包与知识库优化批（板 20261231-expert-kb-optimize-board v1.7，Q1/Q3/Q4/Q5/Q6）
-- 可重复执行：按 version 唯一索引防重（ON CONFLICT (version) WHERE del_flag='0' DO NOTHING）
-- 基线说明：更新日志条目自 v1.11.3 起由增量迁移 / 页面发布维护，baseline 不收录。
-- 状态：以草稿（status='0'）落库，由维护者在「更新日志」页过目后发布；条目按人话写，最多 3 条。
-- 部署前核对（只读）：SELECT version FROM dcs_changelog WHERE version='v1.22.0' AND del_flag='0';
--   正式库 2027-01-03 只读核对时最新为 v1.21.1。若执行前该版本号已被页面发布的条目占用，
--   DO NOTHING 会整条跳过而不报错——届时改版本号与 log_id 后再发。
-- 回滚：DELETE FROM dcs_changelog WHERE log_id=2027010312000000001 AND version='v1.22.0';
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2027010312000000001,
     'v1.22.0',
     '审慎专家先查知识库、文档列表标来源、额度用完可直接换模型',
     '[{"type":"new","text":"审慎专家（健康医疗、社工个案、金融财务）每轮回答前，系统先查一遍绑定的知识库，回答下方列出参考了哪些资料；知识库打不开时给出阻断提示，不再硬答。首次选用审慎专家时，用不挡操作的提醒卡代替顶部横幅。"},{"type":"new","text":"知识库文档列表同时显示本系统上传和外部上传的文档：外部上传的标「外部上传」，只读，需到知识库服务里管理；知识库服务暂不可用时，仍显示本系统上传的文档并给出提示。"},{"type":"optimize","text":"当天或免费额度用完时，提示卡可直接「换一个模型」或「再问一次」，默认模型可用时还有「用默认模型再问一次」；不会悄悄替你换模型或自动重发，普通限流仍按秒等待。新任务沿用上次使用的模型，选择器里标出「默认」与「上次使用」。"}]'::text,
     '["000000"]'::text,
     '0',
     CURRENT_TIMESTAMP,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;
