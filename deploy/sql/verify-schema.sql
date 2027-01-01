-- 建表自检：跑完 00..08 后执行，输出应为 0 行（没有 missing_table）
-- 用法：psql -d smartdock -f deploy/sql/verify-schema.sql
-- 期望清单 = backend/script/sql/baseline/01_schema.sql + 07_analytics.sql 里建的全部表（160 张）。
-- 改了基线就按这两份重新列一遍（建表语句里的表名，一张一行）；后端测试 DeploySqlSyncTest 逐张核对，
-- 改了 baseline 它会红。口径见 deploy/sql/initdb/README.md，别顺手手改这份清单。
-- 排除迁移自建的备份表与白名单 dcs_changelog 之外无 dcs_ 名。
WITH expected(t) AS (VALUES
  ('agentscope.agentscope_sessions'),
  ('agentscope.agentscope_snapshots'),
  ('agentscope.agentscope_store'),
  ('agentscope.p0_probe_audit'),
  ('agentscope.p0_probe_ledger'),
  ('agentscope.p0_probe_run_registry'),
  ('agentscope.p0_probe_usage'),
  ('agentscope.p0_probe_wallet'),
  ('public.ai_config'),
  ('public.ai_credit_ledger'),
  ('public.ai_credit_plan'),
  ('public.ai_credit_subscription'),
  ('public.ai_doc_domain'),
  ('public.ai_model_capability'),
  ('public.ai_model_health'),
  ('public.ai_model_price'),
  ('public.ai_provider_access'),
  ('public.ai_provider_rate'),
  ('public.ai_search_service'),
  ('public.ai_usage'),
  ('public.analytics_custom_report'),
  ('public.analytics_daily'),
  ('public.analytics_funnel'),
  ('public.analytics_rebuild_log'),
  ('public.analytics_replay_task'),
  ('public.analytics_session'),
  ('public.analytics_visitor_first_seen'),
  ('public.assistant_action'),
  ('public.assistant_announcement'),
  ('public.assistant_attachment'),
  ('public.assistant_blocked_capability'),
  ('public.assistant_cleanup_report'),
  ('public.assistant_compaction'),
  ('public.assistant_config'),
  ('public.assistant_conversation'),
  ('public.assistant_conversation_share'),
  ('public.assistant_conversion_setting'),
  ('public.assistant_conversion_task'),
  ('public.assistant_conversion_worker'),
  ('public.assistant_expert_package'),
  ('public.assistant_expert_package_import'),
  ('public.assistant_expert_package_version'),
  ('public.assistant_expert_review'),
  ('public.assistant_expert_team'),
  ('public.assistant_expert_team_member'),
  ('public.assistant_expert_team_run'),
  ('public.assistant_favorite'),
  ('public.assistant_feedback'),
  ('public.assistant_folder'),
  ('public.assistant_memory'),
  ('public.assistant_memory_auto_task'),
  ('public.assistant_memory_consolidation_batch'),
  ('public.assistant_memory_pref'),
  ('public.assistant_message'),
  ('public.assistant_model_setting'),
  ('public.assistant_run'),
  ('public.assistant_run_issue'),
  ('public.assistant_runtime_setting'),
  ('public.assistant_sandbox_config'),
  ('public.assistant_script_job'),
  ('public.assistant_skill'),
  ('public.assistant_skill_audit'),
  ('public.assistant_skill_install_request'),
  ('public.assistant_skill_library_item'),
  ('public.assistant_skill_library_source'),
  ('public.assistant_skill_self_install_policy'),
  ('public.assistant_skill_usage'),
  ('public.assistant_subagent_def'),
  ('public.assistant_subagent_event'),
  ('public.assistant_subagent_run'),
  ('public.assistant_user_pref'),
  ('public.assistant_user_quota'),
  ('public.assistant_web_search_log'),
  ('public.assistant_workspace_trash'),
  ('public.audit'),
  ('public.automation'),
  ('public.automation_run'),
  ('public.captcha_log'),
  ('public.dcs_changelog'),
  ('public.feedback'),
  ('public.file_guard_log'),
  ('public.file_review'),
  ('public.file_review_config'),
  ('public.kb_call_log'),
  ('public.kb_connection'),
  ('public.kb_document'),
  ('public.mcp_call_log'),
  ('public.mcp_server'),
  ('public.notice'),
  ('public.profile_deletion_log'),
  ('public.profile_engine_config'),
  ('public.profile_event'),
  ('public.profile_event_archive'),
  ('public.profile_export_log'),
  ('public.profile_identity_link'),
  ('public.profile_identity_merge'),
  ('public.profile_model_config_snapshot'),
  ('public.profile_model_run'),
  ('public.profile_model_snapshot'),
  ('public.profile_pii_field'),
  ('public.profile_protocol'),
  ('public.profile_reach_batch'),
  ('public.profile_reach_item'),
  ('public.profile_recalc_batch'),
  ('public.profile_review'),
  ('public.profile_review_queue'),
  ('public.profile_scenario_template'),
  ('public.profile_schema_registry'),
  ('public.profile_score_dimension'),
  ('public.profile_score_model'),
  ('public.profile_score_rule'),
  ('public.profile_score_snapshot'),
  ('public.profile_segment'),
  ('public.profile_segment_member'),
  ('public.profile_segment_run'),
  ('public.profile_source_config'),
  ('public.profile_subject'),
  ('public.risk_action'),
  ('public.risk_event'),
  ('public.risk_rule'),
  ('public.risk_whitelist'),
  ('public.sensitive_word'),
  ('public.service_charge_rule'),
  ('public.submission'),
  ('public.sys_client'),
  ('public.sys_config'),
  ('public.sys_deployment'),
  ('public.sys_dept'),
  ('public.sys_dict_data'),
  ('public.sys_dict_type'),
  ('public.sys_extension'),
  ('public.sys_extension_install'),
  ('public.sys_extension_source'),
  ('public.sys_logininfor'),
  ('public.sys_menu'),
  ('public.sys_module'),
  ('public.sys_module_audit'),
  ('public.sys_notice'),
  ('public.sys_notice_read'),
  ('public.sys_oper_log'),
  ('public.sys_oss'),
  ('public.sys_oss_config'),
  ('public.sys_post'),
  ('public.sys_role'),
  ('public.sys_role_dept'),
  ('public.sys_role_menu'),
  ('public.sys_social'),
  ('public.sys_tenant'),
  ('public.sys_tenant_package'),
  ('public.sys_user'),
  ('public.sys_user_invite'),
  ('public.sys_user_post'),
  ('public.sys_user_role'),
  ('public.task'),
  ('public.task_field'),
  ('public.tenant_billing_mode'),
  ('public.tenant_wallet'),
  ('public.tenant_wallet_ledger'),
  ('public.wallet_alert_state'),
  ('public.wallet_payment_order'),
  ('public.word_fp_feedback')
)

SELECT t AS missing_table FROM expected WHERE to_regclass(t) IS NULL ORDER BY t;

-- 项目工作区（20261220）关键列自检：输出应为 0 行（没有 missing_column）
-- 期望列 = assistant_conversation.folder_id + assistant_folder.icon（表本身已在上面的清单里）。
SELECT c AS missing_column
FROM unnest(ARRAY[
    'public.assistant_conversation.folder_id',
    'public.assistant_folder.icon'
]) AS c
WHERE NOT EXISTS (
    SELECT 1
      FROM information_schema.columns col
     WHERE col.table_schema || '.' || col.table_name || '.' || col.column_name = c
)
ORDER BY c;

-- 专家模式一期（20261221）+ 二期（20261222）关键列自检：输出应为 0 行（没有 missing_column）
-- 期望列 = 会话记专家的那一列 + 子智能体定义上的 11 个新列 + 二期 icon
--（分类 / 标签 / 示例问法 / 发布状态 / 归属 / 来源 / 版本 / 快照 / 哈希 / 乐观锁 / 发布时间 / 图标；
--  表本身已在上面的清单里；存量库升级漏跑 20261221_expert_autoread.sql 或 20261222_expert_icon.sql 时这里会报）。
SELECT c AS missing_column
FROM unnest(ARRAY[
    'public.assistant_conversation.expert_id',
    'public.assistant_subagent_def.category',
    'public.assistant_subagent_def.tags',
    'public.assistant_subagent_def.quick_prompts',
    'public.assistant_subagent_def.publish_status',
    'public.assistant_subagent_def.owner_id',
    'public.assistant_subagent_def.source_kind',
    'public.assistant_subagent_def.version',
    'public.assistant_subagent_def.published_snapshot',
    'public.assistant_subagent_def.snapshot_sha256',
    'public.assistant_subagent_def.lock_version',
    'public.assistant_subagent_def.published_at',
    'public.assistant_subagent_def.icon',
    'public.assistant_expert_review.operator_id',
    'public.assistant_expert_review.snapshot_sha256'
]) AS c
WHERE NOT EXISTS (
    SELECT 1
      FROM information_schema.columns col
     WHERE col.table_schema || '.' || col.table_name || '.' || col.column_name = c
)
ORDER BY c;

-- 专家模式一期（20261221）权限点自检：输出应为 0 行（没有 missing_permission）
-- 期望 = sys_menu 12083「专家审核」smartdock:assistant:expert:review；迁移第 7 段漏跑时这里会报。
SELECT 'public.sys_menu 12083 smartdock:assistant:expert:review' AS missing_permission
WHERE NOT EXISTS (
    SELECT 1 FROM public.sys_menu WHERE menu_id = 12083 AND perms = 'smartdock:assistant:expert:review'
);

-- 外接知识库（20261223）关键列自检：输出应为 0 行（没有 missing_column）
-- 期望列 = 专家绑定列 + 3 张知识库表的安全/状态/台账关键列；表本身已在上面的清单里；
-- 存量库升级漏跑 20261223_weknora_kb.sql 时这里会报。
SELECT c AS missing_column
FROM unnest(ARRAY[
    'public.assistant_subagent_def.kb_binding',
    'public.kb_connection.credential_ciphertext',
    'public.kb_connection.config_json',
    'public.kb_connection.allow_private_network',
    'public.kb_document.upload_status',
    'public.kb_document.content_hash',
    'public.kb_call_log.query_hash',
    'public.kb_call_log.status'
]) AS c
WHERE NOT EXISTS (
    SELECT 1
      FROM information_schema.columns col
     WHERE col.table_schema || '.' || col.table_name || '.' || col.column_name = c
)
ORDER BY c;

-- 专家包导入（20261223）关键列自检：输出应为 0 行（没有 missing_column）
-- 期望列 = 3 张新表关键列 + 既有专家/技能表新增的包来源列；表本身已在上面的清单里；
-- 存量库升级漏跑 20261223_expert_package.sql 时这里会报。
SELECT c AS missing_column
FROM unnest(ARRAY[
    'public.assistant_expert_package.package_id',
    'public.assistant_expert_package.content_hash',
    'public.assistant_expert_package.manifest_json',
    'public.assistant_expert_package_version.content_hash',
    'public.assistant_expert_package_version.files_json',
    'public.assistant_expert_package_version.scan_json',
    'public.assistant_expert_package_import.status',
    'public.assistant_expert_package_import.findings_json',
    'public.assistant_subagent_def.package_id',
    'public.assistant_subagent_def.package_version',
    'public.assistant_skill.package_id',
    'public.assistant_skill.package_version',
    'public.assistant_skill.origin_sha256'
]) AS c
WHERE NOT EXISTS (
    SELECT 1
      FROM information_schema.columns col
     WHERE col.table_schema || '.' || col.table_name || '.' || col.column_name = c
)
ORDER BY c;

-- 专家、知识库与专门领域正式化（20261228）关键列自检：输出应为 0 行（没有 missing_column）
-- 期望列 = 专家包来源分级列 + 专家知识库强制列 + 检索日志问题文本列；表本身已在上面的清单里；
-- 存量库升级漏跑 20261228_expert_kb_formal.sql 时这里会报。
SELECT c AS missing_column
FROM unnest(ARRAY[
    'public.assistant_expert_package.certification',
    'public.assistant_subagent_def.kb_enforced',
    'public.kb_call_log.query_text'
]) AS c
WHERE NOT EXISTS (
    SELECT 1
      FROM information_schema.columns col
     WHERE col.table_schema || '.' || col.table_name || '.' || col.column_name = c
)
ORDER BY c;

-- 检索日志保留期清理索引自检（20261228）：输出应为 0 行（没有 missing_index）
SELECT 'public.idx_kb_call_log_time' AS missing_index
WHERE NOT EXISTS (
    SELECT 1
      FROM pg_indexes
     WHERE schemaname = 'public' AND indexname = 'idx_kb_call_log_time'
);

-- 审慎专家先查触发方式与当天免费额度码自检（20261231）：输出应为 0 行（没有 missing_schema_item）
-- 期望 = kb_call_log.trigger_type 列 + 两个检查约束（trigger_type 含 SYSTEM/TOOL、issue.code 含 quota_daily）；
-- 存量库升级漏跑 20261231_assistant_run_issue_code_quota_daily.sql / 20261231_kb_call_log_trigger_type.sql 时这里会报。
SELECT item AS missing_schema_item
FROM unnest(ARRAY[
    'column:public.kb_call_log.trigger_type',
    'constraint:public.kb_call_log.ck_kb_call_log_trigger_type',
    'constraint:public.assistant_run_issue.ck_asst_issue_code'
]) AS item
WHERE NOT EXISTS (
    SELECT 1
      FROM information_schema.columns col
     WHERE 'column:' || col.table_schema || '.' || col.table_name || '.' || col.column_name = item
)
AND NOT EXISTS (
    SELECT 1
      FROM pg_constraint con
      JOIN pg_class rel ON rel.oid = con.conrelid
      JOIN pg_namespace ns ON ns.oid = rel.relnamespace
     WHERE 'constraint:' || ns.nspname || '.' || rel.relname || '.' || con.conname = item
       AND (item NOT IN ('constraint:public.assistant_run_issue.ck_asst_issue_code',
                         'constraint:public.kb_call_log.ck_kb_call_log_trigger_type')
            OR (item = 'constraint:public.assistant_run_issue.ck_asst_issue_code'
                AND pg_get_constraintdef(con.oid) LIKE '%quota_daily%')
            OR (item = 'constraint:public.kb_call_log.ck_kb_call_log_trigger_type'
                AND pg_get_constraintdef(con.oid) LIKE '%SYSTEM%'
                AND pg_get_constraintdef(con.oid) LIKE '%TOOL%'))
)
ORDER BY item;
