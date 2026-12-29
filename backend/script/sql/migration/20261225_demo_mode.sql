-- 演示模式（简化板 v2.0，2026-12-25 回执）增量迁移：参数行 + 演示成员角色与收窄授权 + 演示账号与专属额度
-- 0 条表结构变更（不改任何表/字段/索引）；全部语句幂等、可重复执行。
-- 说明：
--   1) demo.enabled 总开关行默认 false：系统设置页网页改 true/false 立即生效（走 ISysConfigService 缓存刷新），不重启后端；
--   2) 演示成员角色 demo_member（role_id=9100000101）按下方显式 menu_id 白名单授权，不授系统管理/平台运营/自动化/能力中心；
--   3) 演示账号 demo（user_id=9100000004）直接由本迁移幂等创建——库里存的是一串随机口令的 BCrypt 哈希（明文已丢弃、无人知道，
--      访客只走 /auth/demo/login 不验密码；管理员要手工登可在「用户管理」重置密码）。口令本身绝不写进 SQL / git。

BEGIN;

-- 1) 总开关参数（默认关）
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (2125500000000000001, '000000', '演示模式开关', 'demo.enabled', 'false', 'N', NULL, 1, now(), NULL, NULL,
        '演示模式总开关：true 开（登录页显示「进入演示」横条），false 关（隐藏入口、拒绝演示登录）；在系统设置页拨动开关即改此项，不用重启')
ON CONFLICT (tenant_id, config_key) DO NOTHING;

-- 2) 演示成员角色（del_flag 固定 '0'；pwd_change_required 只对 sys_user 有意义，且 '0' 同时兼容 boolean 与 char 列）
INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, remark)
VALUES (9100000101, '000000', '演示成员', 'demo_member', 9, '5', 'f', 'f', '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '演示模式专用角色：画像与分析只读、任务中心基础、AI 助手会话；不能改登录方式')
ON CONFLICT (role_id) DO NOTHING;

-- 3) 收窄该角色的菜单与权限（先删该角色旧授权再按显式 menu_id 白名单插，不用 perms 反查以免误带 9001/12075）
DELETE FROM public.sys_role_menu WHERE role_id = 9100000101;

-- 2026-12-28 Q5：11928（后台记忆）改为租户配置页，不再授予演示成员（与 20261228_memory_menu_split.sql 一致）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 9100000101, m.menu_id FROM public.sys_menu m
WHERE m.menu_id = ANY(ARRAY[12000,11986,9070,11979,11980,11981,9000,9005,9020,9040,11930,11920,11921,12060,12081,9150,11960]::bigint[]) AND m.status = '0'
ON CONFLICT DO NOTHING;

-- 若 user_id=9100000004 曾被软删占坑（且当前没有同名活跃 demo），先复活该行为正常 demo，避免主键冲突被静默跳过
UPDATE public.sys_user SET del_flag = '0', status = '0', user_name = 'demo', pwd_change_required = '0', update_time = now()
WHERE user_id = 9100000004 AND del_flag <> '0' AND tenant_id = '000000'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user x WHERE x.tenant_id = '000000' AND x.user_name = 'demo' AND x.del_flag = '0');

-- 4) 演示账号本体（user_id=9100000004；已存在同名账号时不重复建，不覆盖已有密码）
INSERT INTO public.sys_user (user_id, tenant_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar, password, status, del_flag, create_dept, create_by, create_time, pwd_change_required, remark)
SELECT 9100000004, '000000', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1),
       'demo', '演示账号', 'sys_user', 'demo@smartdock.example', NULL, '0', NULL, '$2b$10$/l0DQbQi7E9wwQPJxBgkZeW5H002d3UIK5CvFt3/4nr5nV5fMZHZy',
       '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '0',
       '演示模式共用账号：访客一键进入，不能改密码/手机号/邮箱/第三方绑定；数据每天 04:00 自动复原'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0')
  AND EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 9100000101 AND r.del_flag = '0')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO public.sys_user_role (user_id, role_id)
SELECT u.user_id, 9100000101 FROM public.sys_user u
WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 9100000101 AND r.del_flag = '0')
ON CONFLICT DO NOTHING;

-- 5) 专属额度覆盖：30 回合/天 + 10 次联网搜索/天（仅 demo 用户）
INSERT INTO public.assistant_user_quota (id, tenant_id, user_id, round_limit_override, websearch_limit_override, unlimited, disabled, create_dept, create_by, create_time, update_by, update_time)
SELECT 2125500000000000101, u.tenant_id, u.user_id, 30, 10, 0, '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), 1, now()
FROM public.sys_user u
WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0'
ON CONFLICT (tenant_id, user_id) DO UPDATE SET round_limit_override = 30, websearch_limit_override = 10, disabled = '0', unlimited = 0, update_time = now();

COMMIT;
