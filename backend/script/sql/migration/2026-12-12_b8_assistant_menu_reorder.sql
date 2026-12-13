-- 2026-12-12 板 B8-1：AI 助手左侧菜单重排 + 统一命名（只改 menu_name / order_num）
--
-- 使用类在前（会话 / 记忆 / 文档）→ 配置类居中（能力 / 管理）→ 审计最后。
-- 不动 path / component / perms / parent_id：路由与权限串保持原样，旧链接照旧可访问。
-- 可重复执行（只按 menu_id 覆盖这两列）。
--
-- 回滚 SQL（原值反向更新；在同一个库执行即可恢复）：
-- UPDATE public.sys_menu SET menu_name = 'AI助手会话', order_num = 1 WHERE menu_id = 11920;
-- UPDATE public.sys_menu SET menu_name = '智能体能力', order_num = 2 WHERE menu_id = 12063;
-- UPDATE public.sys_menu SET menu_name = '写操作审计', order_num = 3 WHERE menu_id = 11936;
-- UPDATE public.sys_menu SET menu_name = '文档转换',   order_num = 4 WHERE menu_id = 11997;
-- UPDATE public.sys_menu SET menu_name = 'AI助手管理', order_num = 5 WHERE menu_id = 11927;
-- UPDATE public.sys_menu SET menu_name = 'AI助手记忆', order_num = 102 WHERE menu_id = 11928;

UPDATE public.sys_menu SET menu_name = 'AI 助手会话', order_num = 1 WHERE menu_id = 11920;
UPDATE public.sys_menu SET menu_name = 'AI 助手记忆', order_num = 2 WHERE menu_id = 11928;
UPDATE public.sys_menu SET menu_name = '文档转换', order_num = 3 WHERE menu_id = 11997;
UPDATE public.sys_menu SET menu_name = '智能体能力', order_num = 4 WHERE menu_id = 12063;
UPDATE public.sys_menu SET menu_name = 'AI 助手管理', order_num = 5 WHERE menu_id = 11927;
UPDATE public.sys_menu SET menu_name = '写操作审计', order_num = 6 WHERE menu_id = 11936;
