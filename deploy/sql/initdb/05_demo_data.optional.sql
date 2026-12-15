-- ============================================================================
-- SmartDock 基线种子 · 开箱演示数据（可选）
-- 包含四个演示账号（admin / user001~user003，默认口令 admin123）及其角色绑定，
-- 以及一条已发布的日常任务 + 四类字段，让新部署打开「我的待办」就有东西可玩。
-- 默认不加载：需要演示数据时手动执行本文件；生产安装不要执行。
-- 前置: 01_schema.sql → 03_identity.sql；可与 04_role_menu.sql 并行（无外键依赖）。
-- 账号口令哈希与 DefaultPasswordDetector 里的出厂哈希一致；改这里要同步改那个类。
-- ============================================================================

-- 演示账号: admin(超管) + 三名演示成员（口令均为 admin123, BCrypt）
INSERT INTO sys_user (user_id, tenant_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar, password, status, del_flag, login_ip, create_dept, create_by, create_time)
VALUES
  (1,           '000000', 100, 'admin',  '管理员',  'sys_user', 'admin@smartdock.example', '13800000001', '1', NULL, '$2a$10$8lSEujW0TtEQN4FwxZc6t.pq9D6bjHCQW/2lQrnUyHjIVny6kzS0O', '0', '0', NULL, 103, 1, now()),
  (9100000001,  '000000', 201, 'user001', '张三', 'sys_user', 'user001@smartdock.example', NULL, '0', NULL, '$2a$10$8lSEujW0TtEQN4FwxZc6t.pq9D6bjHCQW/2lQrnUyHjIVny6kzS0O', '0', '0', NULL, 103, 1, now()),
  (9100000002,  '000000', 201, 'user002', '李四', 'sys_user', 'user002@smartdock.example', NULL, '0', NULL, '$2a$10$8lSEujW0TtEQN4FwxZc6t.pq9D6bjHCQW/2lQrnUyHjIVny6kzS0O', '0', '0', NULL, 103, 1, now()),
  (9100000003,  '000000', 202, 'user003', '王五', 'sys_user', 'user003@smartdock.example', NULL, '0', NULL, '$2a$10$8lSEujW0TtEQN4FwxZc6t.pq9D6bjHCQW/2lQrnUyHjIVny6kzS0O', '0', '0', NULL, 103, 1, now());

INSERT INTO sys_user_role (user_id, role_id) VALUES
  (1, 1),
  (9100000001, 5),
  (9100000002, 5),
  (9100000003, 5);

-- 演示任务: 办公用品领用登记（发布人=admin, 面向三名演示成员, 收集中）
INSERT INTO public.task (id, tenant_id, title, description, publisher_user_id, status, deadline, publish_time, assignee_user_ids, audit_mode, auditor_user_ids, create_dept, create_by, create_time)
VALUES (9200000000000000001, '000000', '办公用品领用登记',
        '本周办公用品领用登记：填写领用物品与数量，管理员汇总后统一采购发放。',
        1, 'COLLECTING', NULL, now(), '[9100000001, 9100000002, 9100000003]'::jsonb,
        'PUBLISHER', '[]'::jsonb, 103, 1, now());

-- 四类字段各一：文本 / 数字 / 单选 / 多选（options 为 JSON 数组）
INSERT INTO public.task_field (id, tenant_id, task_id, field_code, field_name, field_type, required, options, order_num, create_time) VALUES
  (9200000000000000011, '000000', 9200000000000000001, 'purpose',    '领用用途', 'text',   '1', '[]'::jsonb,                                            1, now()),
  (9200000000000000012, '000000', 9200000000000000001, 'quantity',   '领用数量', 'number', '1', '[]'::jsonb,                                            2, now()),
  (9200000000000000013, '000000', 9200000000000000001, 'item_type',  '物品类型', 'select', '1', '["中性笔", "笔记本", "便签纸", "文件夹", "订书机"]'::jsonb, 3, now()),
  (9200000000000000014, '000000', 9200000000000000001, 'urgency',    '紧急程度', 'multi_select',  '0', '["当天需要", "本周内", "不急"]'::jsonb,                  4, now());
