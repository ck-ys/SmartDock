-- ============================================================================
-- SmartDock 基线种子 · 核心身份块（手工合成）
-- 机构/人员/租户/OSS/钱包 全部为演示数据，不含任何真实单位与个人信息。
-- 前置: 01_schema.sql; 同文件序执行: 02_reference.sql → 04_role_menu.sql
-- 首装账号走首启页 / 环境变量口令创建（见部署文档），本文件不预置任何账号；
-- 演示账号（admin / user001~user003，含默认口令）在 05_demo_data.optional.sql，默认不加载。
-- ============================================================================

-- 租户: 仅默认演示租户
INSERT INTO sys_tenant (id, tenant_id, contact_user_name, contact_phone, company_name, license_number, address, intro, domain, remark, package_id, expire_time, account_count, status, del_flag, create_dept, create_by, create_time, update_by, update_time, responsibility_enabled)
VALUES (1, '000000', '演示管理员', '13800000000', '演示单位', NULL, '演示地址', 'SmartDock 演示租户', NULL, NULL, NULL, NULL, 100, '0', '0', 103, 1, now(), NULL, NULL, '0');

-- 部门: 合成组织树（演示单位 → 职能部门 → 业务组）
INSERT INTO sys_dept (dept_id, tenant_id, parent_id, ancestors, dept_name, dept_category, order_num, leader, phone, email, status, del_flag, create_dept, create_by, create_time)
VALUES
  (100, '000000', 0,   '0',           '演示单位',   '01', 0, NULL, NULL, NULL, '0', '0', 103, 1, now()),
  (200, '000000', 100, '0,100',       '综合管理部', '02', 1, NULL, NULL, NULL, '0', '0', 103, 1, now()),
  (201, '000000', 200, '0,100,200',   '信息技术部', '02', 1, NULL, NULL, NULL, '0', '0', 103, 1, now()),
  (202, '000000', 200, '0,100,200',   '产品研发部', '02', 2, NULL, NULL, NULL, '0', '0', 103, 1, now()),
  (300, '000000', 100, '0,100',       '市场运营部', '03', 2, NULL, NULL, NULL, '0', '0', 103, 1, now());

-- 角色: 5 成员 / 6 租户管理员 / 7 文件审核员（1 超级管理员在 02_seed_tables.sql）
INSERT INTO sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, remark)
VALUES
  (5, '000000', '成员',       'member',         5, '5', 'f', 'f', '0', '0', 103, 1, now(), '成员角色: 待办/消息/看板 + AI 助手'),
  (6, '000000', '租户管理员', 'tenant_admin',   6, '2', 'f', 'f', '0', '0', 103, 1, now(), '租户管理员: 成员全部 + 任务管理/审核队列/画像'),
  (7, '000000', '文件审核员', 'file_reviewer',  7, '5', 'f', 'f', '0', '0', 103, 1, now(), '文件安全审核员');

-- OSS: 公有云演示配置(minio 指向本机 docker-compose 默认) —— 密钥均为占位
INSERT INTO sys_oss_config (oss_config_id, tenant_id, config_key, access_key, secret_key, bucket_name, prefix, endpoint, domain, is_https, region, status, ext1, remark, create_dept, create_by, create_time)
VALUES
  (1, '000000', 'minio',  'minioadmin',          'minioadmin',          'smartdock', '', '127.0.0.1:9000', '', '0', '', '0', '1', NULL, 103, 1, now()),
  (2, '000000', 'qiniu',  'XXXXXXXXXXXXXXX',     'XXXXXXXXXXXXXXX',     'ruoyi',      '', 's3-cn-north-1.qiniucs.com', '', '0', '', '1', '0', NULL, 103, 1, now()),
  (3, '000000', 'aliyun', 'XXXXXXXXXXXXXXX',     'XXXXXXXXXXXXXXX',     'ruoyi',      '', 'oss-cn-beijing.aliyuncs.com', '', '0', '', '1', '0', NULL, 103, 1, now()),
  (4, '000000', 'qcloud', 'XXXXXXXXXXXXXXX',     'XXXXXXXXXXXXXXX',     'ruoyi',      '', 'cos.ap-beijing.myqcloud.com', '', '0', '', '1', '0', NULL, 103, 1, now());

-- 租户主钱包: 零余额起步（充值/赠送后变动）
INSERT INTO tenant_wallet (wallet_id, tenant_id, wallet_type, parent_wallet_id, balance_amount, frozen_amount, currency, status, low_balance_threshold, negative_allowed, remark, version, create_dept, create_by, create_time, del_flag)
VALUES (900000000000004001, '000000', 'MAIN', NULL, 0, 0, 'CNY', 'ACTIVE', 1, 0, '基线初始化', 0, 103, 1, now(), '0');

-- 内置子智能体定义: 默认租户 000000 两个内置项（与 migration/20261219_subagent_search.sql / followup 同口径；幂等）
-- id 确定性计算: md5('smartdock:subagent-def:' || tenant_id || ':' || slug) 前 15 位 hex 转 60 位正整数
-- source_kind（2026-12-21 专家模式一期加列）这里显式写 'builtin'：存量库由 migration/20261221_expert_autoread.sql 按 builtin='1' 回填
INSERT INTO public.assistant_subagent_def
    (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,
     allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,
     create_time, update_time, source_kind)
SELECT (('x' || substr(md5('smartdock:subagent-def:' || t.tenant_id || ':general-purpose'), 1, 15))::bit(60)::bigint),
       t.tenant_id, 'general-purpose', '通用执行', '#2f5fd0', NULL, NULL,
       '通用执行子智能体：按父会话工具与权限完成交给你的任务',
       'all', '[]'::jsonb,
       '你是子智能体，只完成交给你的任务',
       '0', '1', '1', 0, '0', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'builtin'
FROM public.sys_tenant t
WHERE t.tenant_id = '000000'
  AND COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'general-purpose' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_subagent_def
    (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,
     allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,
     create_time, update_time, source_kind)
SELECT (('x' || substr(md5('smartdock:subagent-def:' || t.tenant_id || ':explore'), 1, 15))::bit(60)::bigint),
       t.tenant_id, 'explore', '只读探索', '#2f5fd0', NULL, NULL,
       '只读探索子智能体：检索与阅读会话文件，不写不改',
       'custom', '["read_file","grep_files","glob_files","list_files","read_attachment"]'::jsonb,
       '只读检索，不写文件',
       '0', '1', '1', 1, '0', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'builtin'
FROM public.sys_tenant t
WHERE t.tenant_id = '000000'
  AND COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'explore' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;
