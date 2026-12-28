-- ============================================================
-- 2026-12-28 企业后台「记忆」菜单拆分（拍板 Q5 方案 1）
-- 1) 菜单 11928「记忆」从个人记忆页改为租户长期记忆管理页：
--    component: smartdock/assistant/memory/index -> smartdock/assistant/memory/TenantMemoryAdmin
--    perms:     smartdock:assistant:use -> smartdock:assistant:config
--    path 保持 memory（URL /ai/memory）；remark 更新为租户长期记忆设置。
-- 2) 角色授权：持 11927（AI 助手管理）的角色幂等补授 11928（含租户管理员角色 6）；
--    角色 6 显式保留 11928；收回不持 11927 且非角色 6 的普通成员角色（角色 5、演示成员 9100000101 等）对 11928 的绑定。
-- 3) 租户套餐 menu_ids：含 11927 的套餐保留/补齐 11928，不含 11927 的套餐移除 11928。
-- 可重复执行：UPDATE 按 menu_id 定位；INSERT 带 NOT EXISTS/ON CONFLICT；DELETE 条件幂等；套餐重建用 string_agg(DISTINCT)。
-- 基线同步：baseline/02_reference.sql 的 20261228_MEMORY_MENU_START 块；
--           baseline/04_role_menu.sql 末尾的 20261228_MEMORY_ROLE_MENU_START 块。
-- SysMenuStructureTest 校验基线/迁移同步、幂等与逆操作。
-- 锁影响：只改 sys_menu / sys_role_menu / sys_tenant_package 三张元数据小表，短事务；建议低峰执行。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 菜单 11928 终态
UPDATE public.sys_menu
SET component = 'smartdock/assistant/memory/TenantMemoryAdmin',
    perms = 'smartdock:assistant:config',
    remark = '租户长期记忆设置（长期记忆总开关/自动记/自动整理）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 11928;

-- 2) 角色授权：持 11927（AI 助手管理）的角色幂等补授 11928
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11928
FROM public.sys_role_menu rm
WHERE rm.menu_id = 11927
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11928)
ON CONFLICT DO NOTHING;

-- 3) 角色 6（租户管理员）显式保留 11928
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11928
WHERE EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 6)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 6 AND x.menu_id = 11928)
ON CONFLICT DO NOTHING;

-- 4) 收回不持 11927 且非角色 6 的普通成员角色（角色 5 成员、演示成员 9100000101 等）对 11928 的绑定
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id = 11928
  AND rm.role_id <> 6
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11927);

-- 5) 租户套餐 menu_ids：含 11927 的套餐保留/补齐 11928，不含 11927 的套餐移除 11928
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

-- ============================================================
-- 逆操作（回滚用，默认注释不执行；需要回滚时取消注释后执行）
-- 说明：
--   1) 菜单 11928 恢复为原个人记忆页（component / perms / remark 改回旧值）；
--   2) 恢复角色 5（成员）对 11928 的绑定；演示成员角色 9100000101 当前白名单（20261225 起）不含 11928，不再无条件补回，
--      若执行前备份显示演示角色原有 11928，请按备份恢复；
--   3) 收回本次按 11927 派生给其它角色的 11928（角色 6 原有绑定保留；若该角色执行前原本就有 11928，请按执行前备份核对）；
--   4) 套餐 menu_ids：含 11927 的套餐补回 11928；不含 11927 的套餐历史值无法从当前数据反推，
--      如需精确回滚请用执行前备份的 sys_tenant_package 快照恢复。
-- ============================================================
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 1) 菜单恢复旧值
-- UPDATE public.sys_menu SET component = 'smartdock/assistant/memory/index', perms = 'smartdock:assistant:use', remark = '本人记忆(试点期空态)', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
-- -- 2) 恢复角色 5 与演示成员对 11928 的绑定
-- INSERT INTO public.sys_role_menu (role_id, menu_id)
-- SELECT 5, 11928
-- WHERE EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 5)
--   AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
--   AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 5 AND x.menu_id = 11928)
-- ON CONFLICT DO NOTHING;
-- -- 3) 收回本次派生给持 11927 角色的 11928（角色 6 保留）
-- DELETE FROM public.sys_role_menu rm
-- USING public.sys_role r
-- WHERE r.role_id = rm.role_id
--   AND rm.menu_id = 11928
--   AND rm.role_id <> 6
--   AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11927);
-- -- 4) 套餐 menu_ids：含 11927 的补回 11928（其余套餐请按执行前备份恢复）
-- UPDATE public.sys_tenant_package p
-- SET menu_ids = (
--   SELECT string_agg(DISTINCT x, ',')
--   FROM (
--     SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
--     UNION ALL SELECT '11928' WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11927,%'
--   ) u
--   WHERE x <> ''
-- )
-- WHERE COALESCE(p.menu_ids, '') <> '';
-- COMMIT;
