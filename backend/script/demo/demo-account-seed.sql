-- 演示账号 demo 与角色补建/补权脚本（幂等；可选——正常部署已由 migration/20261225_demo_mode.sql 自动建号）
-- 用法：psql -v ON_ERROR_STOP=1 -f backend/script/demo/demo-account-seed.sql
-- 说明：
--   1) 不接收任何密码变量：新用户密码列固定写死一个随机口令的 BCrypt 哈希（明文已丢弃），访客一键进入不验密码；
--      已存在的 demo 用户不会被改密码（ON CONFLICT DO NOTHING）。管理员要改密码在后台「用户管理 → 重置密码」。
--   2) pwd_change_required 统一写 '0'（PostgreSQL 的 boolean 与 char 列都能收 '0'），无自定义变量。
--   3) 角色菜单与 migration/20261225_demo_mode.sql 的显式 menu_id 白名单一致（2026-12-28 Q5 起两者均不含 11928，后台记忆仅管理员可见）。
--   4) 2026-12-29 演示痕迹清理口径：本目录脚本不重建演示敏感词/client/信用代码/孤儿钱包/测试会话/转换任务；
--      这些种子在 baseline 02_reference.sql / 03_identity.sql 已修正，存量库由 migration/20261229_pages_defect_audit_02/04 清理；
--      客户端登录只按 client_id（e5cd7e4891bf95d1d19206ce24a7b32e）查客户端，baseline 中 client_secret 已改占位 ******，不影响演示登录与种子脚本。

BEGIN;

INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, remark)
VALUES (2125500000000000001, '000000', '演示模式开关', 'demo.enabled', 'false', 'N', NULL, 1, now(), '演示模式总开关：true 开，false 关；在系统设置页拨动开关即改此项，不用重启')
ON CONFLICT (tenant_id, config_key) DO NOTHING;

INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, remark)
VALUES (9100000101, '000000', '演示成员', 'demo_member', 9, '5', 'f', 'f', '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '演示模式专用角色：画像与分析只读、任务中心基础、AI 助手会话；不能改登录方式')
ON CONFLICT (role_id) DO NOTHING;

DELETE FROM public.sys_role_menu WHERE role_id = 9100000101;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 9100000101, m.menu_id FROM public.sys_menu m
WHERE m.menu_id = ANY(ARRAY[12000,11986,9070,11979,11980,11981,9000,9005,9020,9040,11930,11920,11921,12060,12081,9150,11960]::bigint[]) AND m.status = '0'
ON CONFLICT DO NOTHING;

-- 若 user_id=9100000004 曾被软删占坑（且当前没有同名活跃 demo），先复活该行为正常 demo，避免主键冲突被静默跳过
UPDATE public.sys_user SET del_flag = '0', status = '0', user_name = 'demo', pwd_change_required = '0', update_time = now()
WHERE user_id = 9100000004 AND del_flag <> '0' AND tenant_id = '000000'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user x WHERE x.tenant_id = '000000' AND x.user_name = 'demo' AND x.del_flag = '0');

INSERT INTO public.sys_user (user_id, tenant_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar, password, status, del_flag, create_dept, create_by, create_time, pwd_change_required, remark)
SELECT 9100000004, '000000', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1),
       'demo', '演示账号', 'sys_user', 'demo@smartdock.example', NULL, '0', NULL, '$2b$10$/l0DQbQi7E9wwQPJxBgkZeW5H002d3UIK5CvFt3/4nr5nV5fMZHZy',
       '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '0',
       '演示模式共用账号：访客一键进入，不能改密码/手机号/邮箱/第三方绑定；数据每天 04:00 自动复原'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO public.sys_user_role (user_id, role_id)
SELECT u.user_id, 9100000101 FROM public.sys_user u
WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0'
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_user_quota (id, tenant_id, user_id, round_limit_override, websearch_limit_override, unlimited, disabled, create_dept, create_by, create_time, update_by, update_time)
SELECT 2125500000000000101, u.tenant_id, u.user_id, 30, 10, 0, '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), 1, now()
FROM public.sys_user u
WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0'
ON CONFLICT (tenant_id, user_id) DO UPDATE SET round_limit_override = 30, websearch_limit_override = 10, disabled = '0', unlimited = 0, update_time = now();

COMMIT;
