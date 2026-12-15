-- ============================================================
-- 2026-12-15 用户纠偏：智能体工作台左栏对齐 ZCode 极简
-- 业务模块开关页从工作台左栏移到企业后台「平台运营 / 平台设置 / 业务模块」。
-- 只新增菜单行与授权，不改旧表、不删数据；可重复执行。
-- ============================================================

INSERT INTO public.sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, module_key,
    create_dept, create_by, create_time, update_by, update_time, remark
)
VALUES (
    12074, '业务模块', 12071, 3, 'business-modules', 'smartdock/agent/modules/index', NULL,
    '1', '0', 'C', '0', '0', 'smartdock:module:edit', 'layout', 'core',
    103, 1, now(), NULL, NULL, '业务模块开关页：从工作台左栏移到企业后台「平台设置」'
)
ON CONFLICT (menu_id) DO UPDATE SET
    menu_name = EXCLUDED.menu_name,
    parent_id = EXCLUDED.parent_id,
    order_num = EXCLUDED.order_num,
    path = EXCLUDED.path,
    component = EXCLUDED.component,
    perms = EXCLUDED.perms,
    icon = EXCLUDED.icon,
    module_key = 'core',
    status = '0',
    update_time = CURRENT_TIMESTAMP;

-- 超管角色(1)补绑定；平台管理员等拿过 12073 权限点的角色一并补页面授权
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, 12074
FROM public.sys_role r
WHERE r.role_id = 1 AND r.role_key = 'superadmin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 12074);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12074
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12073
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12074);

-- 菜单树只下发「父亲也在授权里」的节点：给拿到业务模块页的角色补齐父目录与祖先
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, p.menu_id
FROM public.sys_role_menu rm
CROSS JOIN (VALUES (12071), (6), (1)) AS p(menu_id)
WHERE rm.menu_id = 12074
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = p.menu_id);
