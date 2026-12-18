-- ============================================================
-- 2026-12-16 Q3-1 企业后台「系统设置」菜单入口
-- 对应拍板：20261215-business-direction-board.html Q3
-- 1) 系统(1) 下新增页面 12075 系统设置，落地页 SettingsGateway 转唯一设置壳
--    /agent/settings?scope=tenant；path 用 settings（动态路由 /system/settings），
--    不改用 agent/settings（会与静态 /agent 路由冲突），不复制第二套设置表单。
-- 2) 角色授权：以 12060(agentws:workspace:use) 为载体派生，但只给管理角色/owner/admin
--    （superadmin/platform_admin/admin/tenant_admin，超管角色 1 保留）；成员角色 5 收回。
--    先保证超管(1)有 12060，再给符合条件且持有 12060 的角色授 12075，补齐父节点 1；
--    最后删除非管理角色误持有的 12075（存量库此前派生给 role 5 的行在此收回）。
-- 可重复执行：INSERT ... ON CONFLICT DO UPDATE / NOT EXISTS。
-- 基线与本迁移严格同步：baseline/02_reference.sql 的 Q3_Q9_MENU_START 块、
-- baseline/04_role_menu.sql 的 Q3-1 段；SysMenuStructureTest 校验同步。
-- ============================================================

-- 1) 系统设置入口菜单（核心模块，不进模块开关）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12075, '系统设置', 1, 1, 'settings', 'smartdock/agent/SettingsGateway', '{"scope":"tenant"}', '1', '0', 'C', '0', '0', 'agentws:workspace:use', 'tool', 'core', 103, 1, now(), NULL, NULL, 'Q3-1：后台系统设置入口→/agent/settings?scope=tenant（落地页转唯一设置壳，不复制第二套表单）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- 2) 角色授权：超管补 12060 -> 符合管理角色条件且持有 12060 的角色补 12075 -> 补父节点 1 -> 收回非管理角色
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

-- 3) 平台管理员(8)照抄超管(1)授权
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;
