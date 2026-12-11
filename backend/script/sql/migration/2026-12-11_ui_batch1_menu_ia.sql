-- 2026-12-11 UI 批 1 · Q1 菜单 IA「三系统合一」
-- 目标：8 个顶级模块 → 6 个；49 个可见叶子一个不丢；旧的三套「系统」合并为一套，
--       用三个不可点的分组标题（后台管理 / 运行监控 / 支持与反馈）承接原菜单。
-- 幂等：可重复执行（INSERT ... ON CONFLICT / 固定 menu_id + 按 id 更新）。
-- 数据面：只动 sys_menu / sys_role_menu，不动业务表。
-- 说明：分组标题节点 path='#'、component=NULL、menu_type='M'；视觉渲染（不可点、不展开）
--       由前端 SidebarItem 的分组分支实现，本迁移只负责数据。

BEGIN;

-- 1) 顶级「系统管理」收成「系统」，保留原 id=1 与 path=system
UPDATE sys_menu
SET menu_name = '系统',
    path = 'system',
    order_num = 1,
    update_time = CURRENT_TIMESTAMP,
    remark = 'UI批1：三合一后的唯一系统入口'
WHERE menu_id = 1;

-- 2) 复用原「系统监控」id=2 作为「运行监控」分组标题（不可点、不展开、不占 URL 段）
UPDATE sys_menu
SET menu_name = '运行监控',
    parent_id = 1,
    order_num = 2,
    path = '#',
    component = NULL,
    query_param = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = '#',
    update_time = CURRENT_TIMESTAMP,
    remark = 'UI批1：分组标题（原系统监控），不可点'
WHERE menu_id = 2;

-- 3) 复用原「系统支持」id=9180 作为「支持与反馈」分组标题
UPDATE sys_menu
SET menu_name = '支持与反馈',
    parent_id = 1,
    order_num = 3,
    path = '#',
    component = NULL,
    query_param = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = '#',
    update_time = CURRENT_TIMESTAMP,
    remark = 'UI批1：分组标题（原系统支持），不可点'
WHERE menu_id = 9180;

-- 4) 新增三个分组标题：后台管理 / 平台设置 / 租户账单与用量
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12070, '后台管理', 1, 1, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（系统/后台管理），不可点'),
  (12071, '平台设置', 6, 1, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（平台运营/平台设置），不可点'),
  (12072, '租户账单与用量', 6, 2, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（平台运营/租户账单与用量），不可点')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  parent_id = EXCLUDED.parent_id,
  order_num = EXCLUDED.order_num,
  path = EXCLUDED.path,
  component = EXCLUDED.component,
  menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible,
  status = EXCLUDED.status,
  update_time = CURRENT_TIMESTAMP,
  remark = EXCLUDED.remark;

-- 5) 后台管理（原系统管理下 9 个可见叶子；隐藏/功能项保持原位）
UPDATE sys_menu SET parent_id = 12070, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123);

-- 6) 运行监控（日志 2 + 监控 4 + 合规 1 + 引擎运维 1）
UPDATE sys_menu SET parent_id = 2, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (500, 501, 109, 113, 117, 120, 12010, 12001);

-- 7) 支持与反馈（公告 / 更新日志 / 反馈）
UPDATE sys_menu SET parent_id = 9180, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (9150, 9160, 9170);

-- 8) 平台设置（租户 2 + AI 模型 1 + 余额兜底 1 + 积分套餐 1）
UPDATE sys_menu SET parent_id = 12071, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (121, 122, 9060, 9069, 11940);

-- 9) 租户账单与用量（账户与账单 / AI 用量 / 钱包流水 / 充值订单）
UPDATE sys_menu SET parent_id = 12072, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (9067, 9066, 9068, 9096);

-- 10) 画像工作室 / RFM / 分群挪回「画像与分析」一级（不再挂在引擎与运维下）
UPDATE sys_menu SET parent_id = 12000, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (11979, 11980, 11981);

-- 11) 旧容器隐藏：日志管理（子项已上移）、引擎与运维（子项已迁空）
UPDATE sys_menu SET visible = '1', update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (108, 12018);

-- 12) 新分组标题补角色授权：凡持有该分组任一子菜单的角色，都补上父节点授权
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070 FROM sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2 FROM sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 113, 117, 120, 12010, 12001)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180 FROM sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12071 FROM sys_role_menu rm
WHERE rm.menu_id IN (121, 122, 9060, 9069, 11940)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12072 FROM sys_role_menu rm
WHERE rm.menu_id IN (9067, 9066, 9068, 9096)
ON CONFLICT DO NOTHING;

-- 13) 祖先补链：分组改挂后，父节点 1/6 必须同时授权。
--     只补直接父节点不够——getRouters 从 parent_id=0 建树，角色 5/7 原先只持有 9180 子树、
--     不持有 1，整块「支持与反馈」会被丢弃（2026-12-11 数据边界审查 P1）。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1 FROM sys_role_menu rm
WHERE rm.menu_id IN (2, 9180, 12070)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6 FROM sys_role_menu rm
WHERE rm.menu_id IN (12071, 12072)
ON CONFLICT DO NOTHING;

-- 14) 排序去撞号（审查 P2）：同父同 order_num 时后端没有 tie-breaker，
--     /system 的目录 redirect 取 children[0]，隐藏的 131/130 可能排到 12070/2 前面。
--     给受影响父节点一个确定顺序；隐藏项挪到队尾（不影响侧栏可见顺序）。
UPDATE sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12070;
UPDATE sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 2;
UPDATE sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9180;
UPDATE sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE sys_menu SET order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 108;
UPDATE sys_menu SET order_num = 91, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE sys_menu SET order_num = 92, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;

UPDATE sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;

-- 15) /insight 目录落点固定（回归席 P2）：11979-81 迁到 12000 后与 11986 同 order=1，
--     getRouters 只按 parent_id, order_num 排序，目录 redirect 取 children[0] 由数据库返回顺序决定。
--     11986 数据分析保持首项，9070 用户画像原位次，11979-81 顺延（11979 原 order=2 会与 9070 撞号，
--     同 order 无 tie-breaker，必须显式错开）。
UPDATE sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11986;
UPDATE sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
UPDATE sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
UPDATE sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;

-- 16) 租户套餐 menu_ids 补链（回归席 P1）：分组迁移只改了已有角色授权，存量套餐里仍是旧叶子 ID；
--     新建租户（createTenantRole）与「同步套餐」（syncTenantPackage）按套餐原样复制授权，
--     父分组不在 menu_ids 里就会丢孤儿，新租户侧栏整片缺失。按「含哪个分组的子项就补哪个分组」追加，
--     再补顶级祖先 1/6；不相关的分组不塞（避免出现空分组标题）。可重复执行。
UPDATE sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '12070' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['100','101','102','103','104','105','106','118','123']
    UNION ALL SELECT '2'     WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['500','501','109','113','117','120','12010','12001']
    UNION ALL SELECT '9180'  WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['9150','9160','9170']
    UNION ALL SELECT '12071' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['121','122','9060','9069','11940']
    UNION ALL SELECT '12072' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['9067','9066','9068','9096']
    UNION ALL SELECT '1'     WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['100','101','102','103','104','105','106','118','123','500','501','109','113','117','120','12010','12001','9150','9160','9170']
    UNION ALL SELECT '6'     WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['121','122','9060','9069','11940','9067','9066','9068','9096']
  ) u
  WHERE x <> ''
)
WHERE COALESCE(p.menu_ids, '') <> '';

COMMIT;
