-- 2026-12-13 板 Q1：AI 助手左侧菜单最终口径（四项短名 + 隐藏文档转换/审计）
--
-- 目标（拍板页 Q1-1）：
--   会话 1 / 记忆 2 / 能力中心 4 / 管理 5；文档转换(11997) 与写操作审计(11936) 设 visible='1'（侧栏不显示，
--   页面/路由/权限不动，直接链接照旧可用；文档转换从「管理 → 运行与存储」进入，审计从「能力中心 → 审计」进入）。
--   只勾了 11936 的自定义角色/套餐也补 12063（否则审计入口随 11936 一起失联），但不连带补 11920（不白送 use 权限）；
--   只勾 11997 的角色仍需另勾 11927「管理」才能从界面打开转换页（11997 只授超管，正常不会出现）。
--   12 库当前缺 12063（智能体能力/能力中心），本迁移补齐菜单行 + role_menu + 11930 祖先 + 套餐 menu_ids。
--
-- 顺序：必须排在 2026-12-12_b8_assistant_menu_reorder.sql 之后（B8 只改名称/排序，本迁移覆盖为最终值）。
-- 幂等：固定 menu_id + ON CONFLICT / 只按 menu_id 更新；可重复执行。
--
-- 回滚（按需，非自动）：
--   UPDATE public.sys_menu SET menu_name='AI 助手会话', order_num=1 WHERE menu_id=11920;
--   UPDATE public.sys_menu SET menu_name='AI 助手记忆', order_num=2 WHERE menu_id=11928;
--   UPDATE public.sys_menu SET menu_name='智能体能力', order_num=4 WHERE menu_id=12063;
--   UPDATE public.sys_menu SET menu_name='AI 助手管理', order_num=5 WHERE menu_id=11927;
--   UPDATE public.sys_menu SET visible='0' WHERE menu_id IN (11997,11936);
--   仅对「原本没有 12063」的库（如 12 测试栈）：DELETE FROM public.sys_role_menu WHERE menu_id=12063;
--                                                         DELETE FROM public.sys_menu WHERE menu_id=12063;
--   套餐 menu_ids 与 11920/11930 回填不自动回滚（只增不删，保留入口更安全；要撤需按执行前备份还原）。

BEGIN;

-- 1) 能力中心菜单行（12 缺；新基线/存量库已有 12063 时只覆盖名称/排序/更新时间，不动 path/component/perms 等列）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12063, '能力中心', 11930, 4, 'assistant-caps', 'smartdock/assistant/caps/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:caps', 'component', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q1 能力中心：技能/工具/MCP/记忆/审计/自动化六节，?s= 直达')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  order_num = EXCLUDED.order_num,
  update_time = CURRENT_TIMESTAMP;

-- 2) 四项短名 + 最终排序（B8 的「AI 助手…」前缀在这里去掉；11997/11936 保留 order，只隐藏）
UPDATE public.sys_menu SET menu_name = '会话', order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11920;
UPDATE public.sys_menu SET menu_name = '记忆', order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
UPDATE public.sys_menu SET menu_name = '管理', order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET visible = '1', update_time = CURRENT_TIMESTAMP WHERE menu_id IN (11997, 11936);

-- 3) 授权链：先给「已有能力中心」的角色补会话入口（存量 12063 缺 11920 的库），
--    再按 11920/11927/11936 补能力中心，最后补 11930 祖先。
--    顺序不能反：若先补 12063，只勾 11936 的角色会被下面的 11920 反向补链白送 use 权限。
--    （补链顺序与 2026-12-11_ui_batch3_caps_menu.sql 一致；本迁移多补 11936 分支与 11920 反向顺序；
--    getRouters 从 parent_id=0 建树，缺 11930 整块会被丢弃）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11920
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12063
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11920, 11927, 11936)
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

-- 4) 租户套餐补链：新建租户/同步套餐按 menu_ids 原样复制，缺 12063/11930 会把上面授的权限整片丢掉。
--    只含 11936 的套餐补 12063/11930（审计入口），不补 11920；11920 仍只跟随 11927（管理）出现。
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*'))) AS x
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920', '11927', '11936']
    UNION ALL SELECT '12063' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920', '11927', '11936']
    UNION ALL SELECT '11920' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920', '11927', '11936'];

COMMIT;
