-- 2026-12-11 UI 批 3 · Q7 智能体能力中心（六节一门）
-- 背景：技能正文埋在「AI 助手管理 → 能力」页 2.2 屏后的默认折叠区；MCP 只在工作台设置；
--       两本「审计」同名不同物。本迁移只做菜单与授权，页面与入口改动在前端同批提交。
-- 幂等：可重复执行（固定 menu_id + ON CONFLICT / 按 id 更新）。
-- 数据面：动 sys_menu / sys_role_menu 的授权，以及 sys_tenant_package.menu_ids（套餐模板补链）；
--         不动任何业务数据表。

BEGIN;

-- 1) 新增「智能体能力」页面（/ai/assistant-caps）
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12063, '智能体能力', 11930, 2, 'assistant-caps', 'smartdock/assistant/caps/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:caps', 'component', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q7 能力中心：技能/工具/MCP/记忆/审计/自动化六节，?s= 直达')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  parent_id = EXCLUDED.parent_id,
  order_num = EXCLUDED.order_num,
  path = EXCLUDED.path,
  component = EXCLUDED.component,
  menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible,
  status = EXCLUDED.status,
  perms = EXCLUDED.perms,
  icon = EXCLUDED.icon,
  update_time = CURRENT_TIMESTAMP,
  remark = EXCLUDED.remark;

-- 2) AI 助手菜单顺序：会话 1 / 能力 2 / 写操作审计 3 / 文档转换 4 / 管理台 5（管理台让位给能力中心；
--    11927 不能再用 4，11997 文档转换已占 4，同 order 无第二排序键会撞号）
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;

-- 3) 页面入口按「已绑 AI 助手会话 11920 或 AI 助手管理 11927」派生（成员与租户管理员都能进；内容按权限裁剪）。
--    2026-12-11 回归审查 P1：只认 11920 会漏掉「有管理权、没有会话入口」的存量角色，能力中心打不开。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12063
FROM sys_role_menu rm
WHERE rm.menu_id IN (11920, 11927)
ON CONFLICT DO NOTHING;

-- 3b) 反向补链：拿到能力中心但没 11920 的角色，各节数据端点都要求 assistant:use，补上会话入口。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11920
FROM sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

-- 4) 祖先补链：getRouters 从 parent_id=0 建树，缺 11930 整块「AI 助手」会被丢弃
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

-- 5) 能力中心里的「改」与「看账」：技能编辑 12040、写操作审计 11936 授给租户管理员。
--    只授给已经有 11927（AI 助手管理）的角色：没有宿主菜单的角色不塞 skill:edit，
--    否则会造出「能盲写、不能读、看不到页面」的半授权（2026-10-28 迁移已点名此坑）。
--    'admin' 不是本仓角色（角色只有 superadmin/member/tenant_admin/file_reviewer），不再写死分支。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN (VALUES (12040), (11936)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin'
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927)
ON CONFLICT DO NOTHING;

-- 6) 租户套餐 menu_ids 补链（2026-12-11 审查 P1）：新建租户与「同步套餐」按套餐原样复制授权，
--    套餐里没有 12063/11930/12040/11936 时，上面按现有角色授出去的权限会在同步时整片丢掉。
--    规则：含 11920 或 11927 的套餐补 11930 + 12063；含 11927 的再补 11920 + 12040 + 11936
--    （能力中心各节数据端点要 assistant:use，缺 11920 会页面能开、数据全 403）。
--    可重复执行（string_agg(DISTINCT …)）。
UPDATE sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '11930' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11920', '11927']
    UNION ALL SELECT '12063' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11920', '11927']
    UNION ALL SELECT '11920' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
    UNION ALL SELECT '12040' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
    UNION ALL SELECT '11936' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11920', '11927'];

COMMIT;
