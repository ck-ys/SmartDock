-- 角色菜单绑定：
-- 5 成员=验证过的收窄集；6 租户管理员=成员集+任务管理/画像/审核队列；7 文件审核员=风控审核族
-- role 5 成员
-- 2026-11-13（题 6 越权）：原块把 system:user:* / role / menu / dept / post / dict / notice /
-- config / oss / client / operlog / logininfor 全套共 76 项都授给了「成员」，等于把成员配成管理员：
-- user001 打开 /system/user 时工具栏新增/修改/删除/更多全部渲染（列表接口还返回 200）。
-- 成员只保留日常权限：任务中心（待办/消息/看板）+ 系统支持（公告/更新日志）+ AI 助手；
-- 系统管理整族收回。超管(1)/租户管理员(6)/文件审核员(7) 的绑定不受影响。
-- 对应迁移：migration/2026-11-13_remove_member_manage_perms.sql
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (5, 9000),
  (5, 9005),
  (5, 9020),
  (5, 9150),
  (5, 9160),
  (5, 9161),
  (5, 9040),
  (5, 11920),
  (5, 11921),
  (5, 11922),
  (5, 11923),
  (5, 11928),
  (5, 11930),
  (5, 11960),
  (5, 11961);

-- role 6 租户管理员(全审 glm53 P1: 补 smartdock:task:add/edit/publish 三按钮 11963/11964/11965,
-- 否则租户管理员的发布人主流程整体 403)
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (6, 1),
  (6, 100),
  (6, 101),
  (6, 102),
  (6, 103),
  (6, 104),
  (6, 105),
  (6, 106),
  (6, 107),
  (6, 108),
  (6, 118),
  (6, 123),
  (6, 130),
  (6, 131),
  (6, 133),
  (6, 500),
  (6, 501),
  (6, 1001),
  (6, 1002),
  (6, 1003),
  (6, 1004),
  (6, 1005),
  (6, 1006),
  (6, 1007),
  (6, 1008),
  (6, 1009),
  (6, 1010),
  (6, 1011),
  (6, 1012),
  (6, 1013),
  (6, 1014),
  (6, 1015),
  (6, 1016),
  (6, 1017),
  (6, 1018),
  (6, 1019),
  (6, 1020),
  (6, 1021),
  (6, 1022),
  (6, 1023),
  (6, 1024),
  (6, 1025),
  (6, 1026),
  (6, 1027),
  (6, 1028),
  (6, 1029),
  (6, 1030),
  (6, 1031),
  (6, 1032),
  (6, 1033),
  (6, 1034),
  (6, 1035),
  (6, 1036),
  (6, 1037),
  (6, 1038),
  (6, 1039),
  (6, 1040),
  (6, 1041),
  (6, 1042),
  (6, 1043),
  (6, 1044),
  (6, 1045),
  (6, 1050),
  (6, 1061),
  (6, 1062),
  (6, 1063),
  (6, 1064),
  (6, 1065),
  (6, 1600),
  (6, 1601),
  (6, 1602),
  (6, 1603),
  (6, 1620),
  (6, 1621),
  (6, 1622),
  (6, 1623),
  (6, 9000),
  (6, 9001), (6, 11963), (6, 11964), (6, 11965),
  (6, 9005),
  (6, 9020),
  (6, 9150),
  (6, 9160),
  (6, 9161),
  (6, 9170),
  (6, 9171),
  (6, 9172),
  (6, 9040),
  (6, 9070),
  (6, 11920),
  (6, 11921),
  (6, 11922),
  (6, 11923),
  (6, 11928),
  (6, 11930),
  (6, 11960),
  (6, 11961),
  (6, 11970);

-- role 7 文件审核员（N3：公告 + 更新日志只读，与 migration 的“所有有效角色”口径一致）
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (7, 1602),
  (7, 9007),
  (7, 9101),
  (7, 9102),
  (7, 9103),
  (7, 9150),
  (7, 9160),
  (7, 9161);

-- 2026-10-19 画像管理按钮权限(超级管理员 / 租户管理员)
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (1, 11971), (1, 11972),
  (6, 11971), (6, 11972);

-- 2026-10-19 画像协议 / 事件 Schema 权限(超级管理员 / 租户管理员)
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (1, 11973), (1, 11974), (1, 11975), (1, 11976),
  (6, 11973), (6, 11974), (6, 11975), (6, 11976);

-- 2026-10-19 画像工作室(维度/规则治理)
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (1, 11977), (1, 11978), (1, 11979),
  (6, 11977), (6, 11978), (6, 11979);

-- 2026-10-19 画像 RFM / 分群 / 低分复核
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (1, 11980), (1, 11981), (1, 11982), (1, 11983), (1, 11984), (1, 11985),
  (6, 11980), (6, 11981), (6, 11982), (6, 11983), (6, 11984), (6, 11985);



-- 2026-10-20 菜单 IA：画像与分析独立顶级组（双引擎定位；迁移自任务中心）
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (1, 12000),
  (6, 12000);

-- 2026-10-20 批11 安全合规：合规中心 + 列级权限按钮（只授超管；列级三权限不授普通角色=默认打码视图）
INSERT INTO sys_role_menu (role_id, menu_id) VALUES
  (1, 12010), (1, 12011), (1, 12012), (1, 12013), (1, 12014),
  (1, 12015), (1, 12016), (1, 12017);

-- 画像方向重构第一批: 折叠组目录 12018 授权(超管+member, 与其子菜单一致)
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12018 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 12018);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12018 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12018);

-- 画像方向重构第一批(三审 glm53/dspro 回修): 折叠组/宿主补绑与死角色清理,
-- 与 migration/2026-10-27_direction_b1_menu_collapse.sql 第 7-8 步同构(适配既有绑定)
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12018 FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11979, 11980, 11981, 12001, 12010, 12002, 11989)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12018);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12001 FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12002, 11989)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12001);
-- 低分复核(11982)→用户画像(9070) 宿主保证: 只授过复核没授过画像页的角色补画像页入口
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9070 FROM public.sys_role_menu rm
WHERE rm.menu_id = 11982
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9070);
-- 12019(来源改名停用)「跟随 11989 授权」块已随单源重构批末移除: 该按钮位与后端写端点一并退役,
-- 升级库由 migration/2026-10-28_singlesource_m1_closeout.sql 负责 DELETE 清理
DELETE FROM public.sys_role_menu rm
WHERE rm.menu_id = 12018
  AND NOT EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = rm.role_id);

-- 单源重构第一批(题4): 引擎管理页签对租户管理员开放
-- 修复权限错位: 发布按钮 profile:event:publish(11971)授了角色1+6, 页签入口 profile:engine:query(11989)只授角色1,
-- 租户管理员有发布权却进不去测试发送页(死按钮)。只开页面与页签, 重算/Schema/来源改写按钮不随此开放。
-- 与 migration/2026-10-28_singlesource_m1_engine_tab.sql 同构(升级库/全新装口径一致)
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12001 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12001);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11989 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 11989);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12020 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12020);

-- 批3(2026-11-03): 智能体工作台入口 agentws:workspace:use(12060) 按「已绑 AI 助手会话 11920」派生
-- （全新装=角色 5/6；与 migration/2026-11-03_agent_workspace_menu.sql 同构，升级库/全新装口径一致）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12060
FROM public.sys_role_menu rm
JOIN public.sys_role r ON r.role_id = rm.role_id
WHERE rm.menu_id = 11920
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12060);

-- 工作台设置页审计分节（2026-11-05 拍板 A3/题5 乙）：F 型权限行 12061 显式授给管理员
-- （租户管理员 + 自定义 admin 角色），成员角色 5 不授；业务审计菜单 11936 当时保持 0 绑定，
-- 2026-12-11 Q7 起改为授给「已有 11927 的租户管理员」（见本文件末尾批 3 段）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, 12061
FROM public.sys_role r
WHERE r.role_key IN ('admin', 'tenant_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 12061);

-- 自动化任务（2026-11-05 拍板 题3 甲：全员可建、只看自己的）：权限载体 12062 按
-- 「已绑 AI 助手会话 11920」派生（成员/租户管理员都有；与 migration 同口径）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12062
FROM public.sys_role_menu rm
JOIN public.sys_role r ON r.role_id = rm.role_id
WHERE rm.menu_id = 11920
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12062);

-- 2026-11-25 钱包/额度体验批 Q9=案1：租户管理员（role 6）授「本单位只读」；
-- 2026-12-11 计费批 Q14=1 新增 9105 余额兜底开关（smartdock:wallet:fallback）。
-- 2026-12-16 Q4-1 商业化 P0 收回：9097 钱包充值（直接加余额）、11941 积分订阅与加油包（直接买套餐）
--   不再授租户管理员——改走「充值申请 12079 + 平台管理员确认入账 12080」；授权本块在文件末尾统一补。
-- 只授七项：账户与账单 9067 / 钱包流水 9068 / 积分套餐 11940 / 余额兜底开关 9105，
-- 外加平台运营目录 6（由末尾 Q4 块与 12072 一并补链）。
-- 仍有意不授：9098 扣减、9099 冻结、11942 改价与赠送。
-- 安全前提：后端已按登录租户强制收窄（TenantWalletLedgerService / TenantWalletService / AiCreditController）。
-- 对应迁移：migration/2026-11-25_wallet_ledger_date_index_and_tenant_admin.sql、
--          migration/2026-12-11_billing_two_layer.sql、migration/20261216_q4_cost_billing_p0.sql
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, m.menu_id
FROM (VALUES (6), (9067), (9068), (11940), (9105)) AS m(menu_id)
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 6 AND x.menu_id = m.menu_id);

-- 2026-11-26 额度三级管控批 Q19=案1：租户管理员补授「企业自己管额度」闭环的 4 项
-- 11927 管理（页面，perms=smartdock:assistant:config）+ 11935 额度操作（该页里的按钮，
-- perms=smartdock:assistant:quota:edit）+ 9060 AI 模型与钥匙（perms=smartdock:ai:list，只授看）
-- + 11940 积分套餐（已在上一段授过，此处幂等重列）。
-- 页面和页里的按钮一起授——只授按钮会造出「能改额度、看不见页面」的半授权。
-- 有意不授：9060 页内的新增/编辑/删除（smartdock:ai:add/edit/remove）、11940 的订阅/改价
-- （11941/11942）——租户管理员只能看，不能接模型、不能改价。
-- 前置（本批已修）：9060 的 /ai-config/list 非超管强制本租户；11927 带出的 MCP 列表按租户收窄。
-- 按 role_key 授（不写死 role_id），与 04_role_menu.sql:227 先例同口径。
-- 对应迁移：migration/2026-11-26_quota_three_tier_credit_columns.sql
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (11927), (11935), (11940), (9060)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ============================================================
-- 2026-12-11 UI 批 1 · 菜单 IA 迁移后的角色授权补链（与 migration/2026-12-11_ui_batch1_menu_ia.sql 同步）
-- 必须放在本文件末尾：这些语句按「角色已有哪些子项」派生分组/祖先授权，
-- 02_reference.sql 先于本文件执行时 sys_role_menu 还是空的，派生会全部落空（2026-12-11 回归席 P1）。
-- ============================================================
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 12070 FROM public.sys_role_menu rm WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 2 FROM public.sys_role_menu rm WHERE rm.menu_id IN (500, 501, 109, 113, 117, 120, 12010, 12001) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 9180 FROM public.sys_role_menu rm WHERE rm.menu_id IN (9150, 9160, 9170) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 12071 FROM public.sys_role_menu rm WHERE rm.menu_id IN (121, 122, 9060, 9066, 9069, 11940) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 12072 FROM public.sys_role_menu rm WHERE rm.menu_id IN (9067, 9068, 9096) ON CONFLICT DO NOTHING;
-- 祖先补链：只补直接父节点不够，getRouters 从 parent_id=0 建树；缺 1/6 会让整块分组被丢弃
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 1 FROM public.sys_role_menu rm WHERE rm.menu_id IN (2, 9180, 12070) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 6 FROM public.sys_role_menu rm WHERE rm.menu_id IN (12071, 12072) ON CONFLICT DO NOTHING;

-- ============================================================
-- 2026-12-11 UI 批 3 · Q7 能力中心授权（与 migration/2026-12-11_ui_batch3_caps_menu.sql 同步）
-- ============================================================
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 11920 FROM public.sys_role_menu rm WHERE rm.menu_id = 12063 ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 12063 FROM public.sys_role_menu rm WHERE rm.menu_id IN (11920, 11927, 11936) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT DISTINCT rm.role_id, 11930 FROM public.sys_role_menu rm WHERE rm.menu_id = 12063 ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) SELECT r.role_id, m.menu_id FROM public.sys_role r CROSS JOIN (VALUES (12040), (11936)) AS m(menu_id) WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0' AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927) ON CONFLICT DO NOTHING;

-- 平台转向（2026-12-14）：模块开关权限点 12073 与迁移同口径，先补给超管角色(1)再让平台管理员照抄
-- （超管本来 *:*:* 全放行，补这行只为角色页/菜单树可见；漏掉会让新装库 platform_admin 少 smartdock:module:edit）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12073 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 12073);

-- 2026-12-15 用户纠偏：业务模块页(12074)从工作台左栏移到企业后台「平台设置」；父目录与祖先一并补，
-- 平台管理员照抄超管授权时才能把整条菜单树带过去。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id FROM (VALUES (12074), (12071), (6), (1)) AS m(menu_id)
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id);

-- 平台转向（2026-12-14）：组织形态（Org）下的「平台管理员」角色——账号 1 之外的平台管理员。
-- 菜单授权照抄超级管理员角色此刻的授权（含 smartdock:module:edit），拿到角色就能进模块设置。
-- 没有任何账号默认带这个角色：要谁当平台管理员，由超管在角色管理里分配。
INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 8, '000000', '平台管理员', 'platform_admin', 2, '1', false, false, '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), NULL, NULL,
       '平台管理员（组织形态）：可改各租户的业务模块开关与平台配置'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 8 OR role_key = 'platform_admin');
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id);

-- ============================================================
-- 2026-12-16 Q3-1 系统设置入口角色授权（与 migration/20261216_q3_system_settings_menu.sql 同步）
-- 12075 以 12060(agentws:workspace:use) 为载体派生，但只给管理角色/owner/admin（超管保留）；
-- 成员角色 5 一律收回：2026-12-17 工单明确 12075 不给普通成员（只保留后台管理角色/超管/平台管理员）。
-- 先确保超管角色 1 有 12060，再给符合条件且持有 12060 的角色授 12075，并补父节点 1；
-- 最后删除非管理角色误持有的 12075（存量库此前派生给 role 5 的行在此收回）。
-- ============================================================
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12060
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12060)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12060);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12075
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12060
  AND (rm.role_id = 1 OR EXISTS (
        SELECT 1 FROM public.sys_role r
        WHERE r.role_id = rm.role_id AND r.del_flag = '0'
          AND r.role_key IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin')))
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12075)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12075)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12075
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id = 12075
  AND r.role_id <> 1
  AND COALESCE(r.role_key, '') NOT IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin');

-- ============================================================
-- 2026-12-16 Q9-1 菜单结构重排后的角色授权复核（与 migration/20261216_q9_menu_rules.sql 同步）
-- 1) 删除空目录 108/12018 遗留绑定；
-- 2) 9020 移到任务中心 9000：持有 9020 的角色补 9000；
-- 3) 三个 L 文字分隔（12070/2/9180）与 11910 只授给「该组至少有 1 个页面」的角色，避免空标题；
-- 4) 风控页面挂回 9080：持有子页的角色补 9080，11910 文字分隔按页面派生；
-- 5) 系统(1) 下直接页面/分隔/新入口全部补父节点 1。
-- 注意：搬移/改类后必须按「角色现有页面」反推，不能照搬旧目录授权。
-- ============================================================
DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9000
FROM public.sys_role_menu rm
WHERE rm.menu_id = 9020
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9000)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9000)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12070)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12070)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 12010, 113, 117, 12001, 120)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 2)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 2)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9180)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9180)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11910
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9082, 9086, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11910)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11910)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9080
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9081, 9082, 9085, 9086, 9007, 9091, 11900, 11910, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9080)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9080)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12075, 12070, 2, 9180, 100, 101, 102, 103, 104, 105, 106, 107, 118, 123, 130, 131, 133, 500, 501, 109, 113, 117, 120, 12010, 12001, 9150, 9160, 9170)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;

-- ============================================================
-- 2026-12-16 Q4-1 成本可见性 + 商业化 P0-1 角色授权（与 migration/20261216_q4_cost_billing_p0.sql 同步）
-- 必须放在 platform_admin 照抄超管授权之前：角色 1 先拿到全部新权限行与页面，平台管理员一并抄走。
-- ============================================================
-- 1) 成本看板默认所有人可见：9066 页面 + 12076 本人查看 + 祖先链 12071/6/1 给所有有效角色
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (9066), (12076), (12071), (6), (1)) AS m(menu_id)
WHERE r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- 2) 租户管理员/owner/平台管理员 + 自定义 admin：本租户查看 12077 + 充值申请 12079 + 充值订单页 9096
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12077), (12079), (9096), (12072), (6), (1)) AS m(menu_id)
WHERE (r.role_id = 1 OR r.role_key IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin'))
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- 3) 平台管理员/超管专属：平台跨租户查看 12078 + 充值确认入账 12080（租户管理员一律不授）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12078), (12080)) AS m(menu_id)
WHERE (r.role_id = 1 OR r.role_key IN ('superadmin', 'platform_admin'))
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- 4) 商业化 P0-1 收回：除超管(角色 1)与平台管理员(role_key=platform_admin)外，
--    所有角色（含 tenant_admin / admin）收回 9097 钱包充值（直接加余额）与 11941 积分订阅与加油包（直接买套餐）。
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id IN (9097, 11941)
  AND r.role_id <> 1
  AND r.role_key <> 'platform_admin';

-- ============================================================
-- 2026-12-17 Q20-1 数据保留说明菜单角色授权（与 migration/2026-12-17_settings_scope_lifecycle_scope_wallet.sql 同步）
-- 全员可读（perms=smartdock:assistant:use）：按持有 AI 助手会话入口(11920)派生，
-- 超管(1)显式保留 11930 祖先 + 12081；平台管理员(8)跟随超管同步；不白送只勾 11936 的角色。
-- ============================================================
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (11930), (12081)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12081
FROM public.sys_role_menu rm
WHERE rm.menu_id = 11920
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12081)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12081)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12081
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11930)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11930)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (11930), (12081)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 2026-12-19 子智能体 + 联网搜索：12082 写权限点（与 migration/20261219_subagent_search.sql 同步）
-- 超管显式保留；持有 11927（管理）的租户管理员角色派生（与 12040 skill:edit 同口径）；
-- 平台管理员（8）由文件末尾「照抄超管（1）」整段带过去。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12082
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = 12082)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12082);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12082)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 2026-12-19 子智能体 + 联网搜索：租户套餐 menu_ids 补链（与 migration/20261219_subagent_search.sql 同步）
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '12082' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927'];

-- 2026-12-21 专家模式一期：12083 专家审核权限点（与 migration/20261221_expert_autoread.sql 同步）
-- 超管显式保留；持有 11927（管理）的租户管理员角色派生（与 12040/12082 同口径）；
-- 平台管理员（8）由文件末尾「照抄超管（1）」整段带过去。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12083
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = 12083)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12083);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12083)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 2026-12-21 专家模式一期：租户套餐 menu_ids 补链（与 migration/20261221_expert_autoread.sql 同步）
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '12083' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927'];

-- 平台管理员角色（8）照抄超管（1）此刻的全部授权，必须放在 Q3/Q9 补链之后
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;

-- ============================================================
-- 2026-12-26 菜单重排角色授权（与 migration/20261226_admin_menu_refactor.sql 同步）
-- 平台运营补父 6 / 系统三组补组与祖先 1 / 风控补 9080 / AI 补 11930 /
-- 公告 107+9150 给管理角色 / 成员 5 旧路由授权保持不动（侧栏 6 页由前端过滤）/ 清旧容器绑定。
-- ============================================================
-- 7) 平台运营：任何持有被移动页/旧容器/按钮的角色补授父节点 6（先补后删旧绑定）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12071, 12072, 121, 122, 12074, 9060, 9066, 9069, 11940, 9067, 9068, 9096, 12073)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 6)
ON CONFLICT DO NOTHING;

-- 8) 系统三组恢复可折叠容器：持有组内任一直属子页的角色补对应组 M id 与祖先 1
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12070)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12070)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 12010, 113, 117, 12001, 120)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 2)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 2)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9180)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9180)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12075, 107, 133, 131, 130, 12070, 2, 9180, 100, 101, 102, 103, 104, 105, 106, 118, 123, 500, 501, 109, 12010, 113, 117, 12001, 120, 9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 1)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;

-- 9) 风控：持有 11910 或 9082/9086/11911 的角色补授 9080
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9080
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11910, 9082, 9086, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9080)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9080)
ON CONFLICT DO NOTHING;

-- 10) AI 助手：持有 11920/12081 的角色补授 11930
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11920, 12081)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11930)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11930)
ON CONFLICT DO NOTHING;

-- 11) 公告权限：107 通知公告 + 9150 公告 确保超管/租户管理员/平台管理员拥有（成员不授 107）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (107), (9150)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (107), (9150)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin', 'platform_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 12) 成员角色(5)：旧路由授权保持不动（拍板 Q7-1 / Q5-1）
--     Q7-1：工作台已经能做的会话、记忆、能力中心不在侧栏重复，但旧地址仍可直达；
--     因此不删除成员已有的 11920（会话）/ 11928（记忆）/ 12063（能力中心）及其父 11930。
--     成员侧栏只显示 6 页由前端 memberNav.ts 过滤实现；本段也不新增 107 / 12081 等管理页授权。
--     2026-12-28 Q5 更新：11928 已改授租户长期记忆页，并在文末 20261228_MEMORY_ROLE_MENU 块从成员角色收回；以上为 20261226 当时口径。

-- 13) 删除被删菜单 12071/12072/11910 的遗留角色绑定
DELETE FROM public.sys_role_menu WHERE menu_id IN (12071, 12072, 11910);

-- 14) 平台管理员角色(8) 照抄超管(1) 此刻全部授权（含新增的 107/6/8 链路）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r
CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;

-- 15) 租户套餐 menu_ids 同步（终审 P1）：剔除被删菜单 12071/12072/11910，
--     按套餐里持有的子页补齐新父节点/祖先，避免新建租户或同步套餐后丢页面或产生孤儿绑定。
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE((
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '6'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['121','122','12074','9060','9066','9069','11940','9067','9068','9096','12073']
    UNION ALL SELECT '12070' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['100','101','102','103','104','105','106','118','123']
    UNION ALL SELECT '2'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['500','501','109','12010','113','117','12001','120']
    UNION ALL SELECT '9180'  WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['9150','9160','9170']
    UNION ALL SELECT '9080'  WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['9081','9085','9007','9091','11900','9082','9086','11911']
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920','12081','11928','12063','11927','11997','11936']
    UNION ALL SELECT '1'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['12075','107','133','131','130','12070','2','9180','100','101','102','103','104','105','106','118','123','500','501','109','12010','113','117','12001','120','9150','9160','9170']
  ) u
  WHERE x <> '' AND x NOT IN ('12071', '12072', '11910')
), '')
WHERE COALESCE(p.menu_ids, '') <> '';

-- 演示模式「演示成员」角色与收窄授权（2026-12-25；与 migration/20261225_demo_mode.sql 同一显式 menu_id 白名单，2026-12-28 Q5 起两者均不含 11928；08 迁移会重算授权并补齐 07 之后创建的菜单）
INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, remark)
VALUES (9100000101, '000000', '演示成员', 'demo_member', 9, '5', 'f', 'f', '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '演示模式专用角色：画像与分析只读、任务中心基础、AI 助手会话；不能改登录方式')
ON CONFLICT (role_id) DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 9100000101, m.menu_id FROM public.sys_menu m
WHERE m.menu_id = ANY(ARRAY[12000,11986,9070,11979,11980,11981,9000,9005,9020,9040,11930,11920,11921,12060,12081,9150,11960]::bigint[]) AND m.status = '0'
ON CONFLICT DO NOTHING;

-- ==== 20261228_MEMORY_ROLE_MENU_START (2026-12-28 企业后台「记忆」菜单拆分角色/套餐同步；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
BEGIN;
-- 与 migration/20261228_memory_menu_split.sql 的角色/套餐段严格同步
-- 1) 持 11927（AI 助手管理）的角色幂等补授 11928；2) 角色 6（租户管理员）显式保留 11928；
-- 3) 收回不持 11927 且非角色 6 的普通成员角色（角色 5、演示成员 9100000101 等）对 11928 的绑定；
-- 4) 租户套餐 menu_ids：含 11927 的保留/补齐 11928，不含 11927 的移除 11928。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11928
FROM public.sys_role_menu rm
WHERE rm.menu_id = 11927
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11928)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11928
WHERE EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 6)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 6 AND x.menu_id = 11928)
ON CONFLICT DO NOTHING;
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id = 11928
  AND rm.role_id <> 6
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11927);
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE((
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '11928' WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11927,%'
  ) u
  WHERE x <> ''
    AND (x <> '11928' OR (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11927,%')
), '')
WHERE COALESCE(p.menu_ids, '') <> '';
COMMIT;
-- ==== 20261228_MEMORY_ROLE_MENU_END ====

-- ==== 20261230_PRICING_CENTER_ROLE_MENU_START (2026-12-30 定价中心角色/套餐授权同步；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
BEGIN;
-- 与 migration/20261230_pricing_center.sql 的角色/套餐段严格同步
-- 1) 超管(1) 与 platform_admin（含 role 8）授 6、12084、12085、12086、11940、11941；
-- 2) 持有旧页 9060 或 9069 的所有角色补 12084 与父节点 6；
-- 3) 所有启用的 tenant_admin 角色授 11940、11941 与父节点 6（含 role 6）；
-- 4) 租户套餐 menu_ids：含 9060 或 9069 的补父节点 6 与 12084；含 11940 的追加 11941（均幂等、不重复）。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12084
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9060, 9069)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12084)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12084)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9060, 9069)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 6)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (6), (11940), (11941)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',6'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') ~ ',(9060|9069),'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,6,%';
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',12084'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') ~ ',(9060|9069),'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,12084,%';
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',11941'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11940,%'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,11941,%';
COMMIT;
-- ==== 20261230_PRICING_CENTER_ROLE_MENU_END ====
