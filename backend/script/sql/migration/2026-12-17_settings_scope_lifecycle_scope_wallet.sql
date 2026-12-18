-- 2026-12-17 Q13/Q20/Q21/Q22/Q4-1/生命周期暂停/Q3：设置范围补 DDL
--
-- 覆盖清单：
--   Q13 草稿/置顶：assistant_conversation.is_draft、is_pinned + 列表/清理索引
--   Q20 数据保留：assistant_cleanup_report 新表 + 索引；菜单 12081「数据保留说明」+ 角色/套餐同步
--   Q22-1⑤ 跨租户审计：assistant_action 4 列 + 查询索引；sys_oper_log 3 列
--   Q21 无限额度配套：tenant_billing_mode.daily_call_cap（unlimited 三列见 2026-12-17_q8_...）
--   Q4-1 充值凭证：wallet_payment_order.voucher_no + (tenant_id, voucher_no) 部分唯一索引
--   生命周期暂停：automation.pause_reason
--   Q3-1 系统设置入口：12075 只留管理角色/超管/平台管理员，收回成员角色 5
--   Q17 运行环境 11996：现状仅显式授角色 1（平台管理员由 04/q9 照抄，部署 owner 走 seesAllMenus/平台管理员权限），
--       符合「超管/owner 可写、普通成员不可见」；本迁移不新增 11996 授权。
--
-- 可重复执行：列 ADD COLUMN IF NOT EXISTS、表 CREATE TABLE IF NOT EXISTS、约束按 pg_constraint 判存在、
-- 索引 CREATE INDEX IF NOT EXISTS、授权 ON CONFLICT/NOT EXISTS、删除按固定条件；整段事务内成功或回滚。
-- 方言：PostgreSQL 17。索引未用 CONCURRENTLY（事务内 SHARE 锁，存量表量级小；大表请在低峰窗口执行）。
--
-- 对存量数据影响（执行前先跑预检查）：
--   1) assistant_conversation 两列 NOT NULL DEFAULT '0'：旧行逻辑取值 '0'（非草稿、非置顶），PG 11+ 快速默认不重写表。
--   2) assistant_action 新增列：platform_admin 旧行取 '0'，其余三列 NULL；audit/action 查询侧已有回退。
--   3) assistant_cleanup_report 为新表（空表），不改存量行。
--   4) 钱包唯一索引：同租户若存在重复的非空 voucher_no（未删除订单）则建索引失败并整事务回滚；
--      按预检查先清理/置空重复值。本迁移不改写任何 wallet_payment_order 行。
--   5) 菜单/角色：新增 1 行 sys_menu(12081)；按持有 11920 的角色 + 超管 + 平台管理员授予 12081；
--      从非管理角色删除 12075（含 role 5）。删除行数 = 预检查 2 的结果行数；不改 sys_role 表。
--   6) 套餐：仅当 sys_tenant_package.menu_ids 已含 11920 时补 11930/12081，不动其它套餐。
--
-- 预检查（只读）：
--   SELECT current_database(), current_schema();
--   -- 钱包凭证重复（应为 0 行；有行须先处理）
--   SELECT tenant_id, voucher_no, count(*) AS cnt, min(order_id) AS min_id, max(order_id) AS max_id
--     FROM public.wallet_payment_order
--    WHERE voucher_no IS NOT NULL AND del_flag = '0'
--    GROUP BY tenant_id, voucher_no HAVING count(*) > 1;
--   -- 将被收回 12075 的非管理角色行
--   SELECT rm.role_id, r.role_name, r.role_key
--     FROM public.sys_role_menu rm LEFT JOIN public.sys_role r ON r.role_id = rm.role_id
--    WHERE rm.menu_id = 12075 AND rm.role_id <> 1
--      AND COALESCE(r.role_key, '') NOT IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin');
--   -- 菜单现状
--   SELECT menu_id, menu_name, parent_id, order_num, path, component, perms, visible
--     FROM public.sys_menu WHERE menu_id IN (11996, 12075, 12081) ORDER BY menu_id;
--   SELECT menu_id, count(*) FROM public.sys_role_menu WHERE menu_id IN (11920, 12075, 11996) GROUP BY menu_id ORDER BY menu_id;
--
-- 回滚（按需；会丢新增列数据，执行前备份。若 20261216_q4 已执行，voucher_no 归 q4 所有，不要在此删除 voucher_no）：
--   DROP INDEX IF EXISTS public.uk_wallet_payment_order_tenant_voucher;
--   ALTER TABLE public.wallet_payment_order DROP COLUMN IF EXISTS voucher_no;
--   DROP INDEX IF EXISTS public.idx_asst_conv_active_list;
--   DROP INDEX IF EXISTS public.idx_asst_conv_draft_cleanup;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS is_pinned;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS is_draft;
--   DROP TABLE IF EXISTS public.assistant_cleanup_report;
--   DROP INDEX IF EXISTS public.idx_asst_act_tenant_time;
--   DROP INDEX IF EXISTS public.idx_asst_act_tenant_user;
--   DROP INDEX IF EXISTS public.idx_asst_act_create_time;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS platform_admin;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS target_tenant_id;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS login_tenant_id;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS operator_name;
--   ALTER TABLE public.automation DROP COLUMN IF EXISTS pause_reason;
--   ALTER TABLE public.tenant_billing_mode DROP COLUMN IF EXISTS daily_call_cap;
--   ALTER TABLE public.sys_oper_log DROP COLUMN IF EXISTS target_tenant_id;
--   ALTER TABLE public.sys_oper_log DROP COLUMN IF EXISTS login_tenant_id;
--   ALTER TABLE public.sys_oper_log DROP COLUMN IF EXISTS real_oper_name;
--   DELETE FROM public.sys_role_menu WHERE menu_id = 12081;
--   DELETE FROM public.sys_menu WHERE menu_id = 12081;
--   -- 回滚 12075 收回（仅当确认回滚前角色 5 曾有该授权时手工执行）：
--   -- INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (5, 12075) ON CONFLICT DO NOTHING;

BEGIN;

-- ============================================================
-- 1. Q13 会话草稿/置顶（实体 AssistantConversation；mapper insertDraftIgnore / promoteDraft / deleteExpired /
--    selectStaleDrafts / selectExpiringSoon / updatePinned）
-- ============================================================
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS is_draft character varying(1) DEFAULT '0'::character varying NOT NULL;
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS is_pinned character varying(1) DEFAULT '0'::character varying NOT NULL;
COMMENT ON COLUMN public.assistant_conversation.is_draft IS 'Q13 草稿会话标记：1=首建未发送草稿（列表/统计/配额不出现），0=正式会话';
COMMENT ON COLUMN public.assistant_conversation.is_pinned IS 'Q13 置顶标记：1=置顶（保留期清理豁免），0=否';

-- 列表页：WHERE tenant_id=? AND user_id=? AND del_flag='0' AND is_draft='0' [AND status=?] ORDER BY last_message_time DESC, id DESC
CREATE INDEX IF NOT EXISTS idx_asst_conv_active_list
    ON public.assistant_conversation USING btree (tenant_id, user_id, status, last_message_time DESC, id DESC)
    WHERE ((del_flag = '0'::bpchar) AND (is_draft = '0'::character varying));
-- 草稿 7 天清理：WHERE is_draft='1' AND del_flag='0' AND is_pinned='0' AND create_time < now()-N days
CREATE INDEX IF NOT EXISTS idx_asst_conv_draft_cleanup
    ON public.assistant_conversation USING btree (create_time)
    WHERE ((is_draft = '1'::character varying) AND (del_flag = '0'::bpchar) AND (is_pinned = '0'::character varying));

-- ============================================================
-- 2. Q20 个人数据清理报告（实体 CleanupReport；mapper insert/listOwned/listAllOwned/selectPage/countPage/export）
--    tenant_id 显式列，所有查询按 tenant_id 过滤；表不启用租户插件的隐式条件。
-- ============================================================
CREATE TABLE IF NOT EXISTS public.assistant_cleanup_report (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint,
    requested_by bigint,
    mode character varying(32),
    table_counts text,
    file_count integer DEFAULT 0,
    transferred_automations integer DEFAULT 0,
    cancelled_automations integer DEFAULT 0,
    retention_until timestamp without time zone,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'assistant_cleanup_report_pk'
           AND conrelid = 'public.assistant_cleanup_report'::regclass
    ) THEN
        ALTER TABLE public.assistant_cleanup_report
            ADD CONSTRAINT assistant_cleanup_report_pk PRIMARY KEY (id);
    END IF;
END $$;
-- 管理员列表：WHERE tenant_id=? ORDER BY create_time DESC, id DESC
CREATE INDEX IF NOT EXISTS idx_asst_cleanup_report_tenant_time
    ON public.assistant_cleanup_report USING btree (tenant_id, create_time DESC, id DESC);
-- 本人报告：WHERE tenant_id=? AND user_id=? ORDER BY create_time DESC, id DESC
CREATE INDEX IF NOT EXISTS idx_asst_cleanup_report_tenant_user_time
    ON public.assistant_cleanup_report USING btree (tenant_id, user_id, create_time DESC, id DESC);
COMMENT ON TABLE public.assistant_cleanup_report IS 'Q20-1 个人数据清理报告：每次个人内容清除留一份可查/可导出的审计记录';
COMMENT ON COLUMN public.assistant_cleanup_report.table_counts IS '各表清除计数 JSON（表名→行数）';
COMMENT ON COLUMN public.assistant_cleanup_report.retention_until IS '财务/审计匿名化记录保留截止日';

-- ============================================================
-- 3. Q22-1⑤ 动作账本跨租户操作留痕（实体 AssistantAction；mapper insert/selectLogPage/selectAuditPage/
--    selectForUser/deleteExpired 等显式 tenant_id 条件）
-- ============================================================
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS operator_name character varying(64);
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS login_tenant_id character varying(20);
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS target_tenant_id character varying(20);
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS platform_admin character(1) DEFAULT '0'::bpchar;
COMMENT ON COLUMN public.assistant_action.operator_name IS 'Q22 真实操作人显示名（跨租户写操作留痕；旧行空，查询侧回退 sys_user 昵称）';
COMMENT ON COLUMN public.assistant_action.login_tenant_id IS 'Q22 操作人登录租户（跨租户写操作留痕；旧行空，查询侧回退 sys_user 租户）';
COMMENT ON COLUMN public.assistant_action.target_tenant_id IS 'Q22 被操作的目标租户（跨租户写操作行与 tenant_id 同值）';
COMMENT ON COLUMN public.assistant_action.platform_admin IS 'Q22 平台管理员标记：1=是/0=否';

CREATE INDEX IF NOT EXISTS idx_asst_act_tenant_time
    ON public.assistant_action USING btree (tenant_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_asst_act_tenant_user
    ON public.assistant_action USING btree (tenant_id, user_id, id DESC);
-- 保留期清理：deleteExpired 按 create_time 物理删（无租户条件，跨租户扫描）
CREATE INDEX IF NOT EXISTS idx_asst_act_create_time
    ON public.assistant_action USING btree (create_time);

-- ============================================================
-- 4. 生命周期暂停原因（实体 Automation @TableName("automation")；mapper pause/resume/transfer/claimDue：
--    pause_reason IS NULL 才可被调度领取）
-- ============================================================
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS pause_reason character varying(255);
COMMENT ON COLUMN public.automation.pause_reason IS '生命周期暂停原因（停用/删号/租户停用等；NULL=未因生命周期暂停）';

-- ============================================================
-- 5. Q21 计费关闭时每日调用兜底上限（实体 TenantBillingMode.dailyCallCap；
--    mapper selectDailyCallCap / upsertDailyCallCap 按 tenant_id 读写）
-- ============================================================
ALTER TABLE public.tenant_billing_mode
    ADD COLUMN IF NOT EXISTS daily_call_cap integer;
COMMENT ON COLUMN public.tenant_billing_mode.daily_call_cap IS 'Q21 计费模块关闭时的每日 AI 调用次数兜底上限；NULL=不设上限';

-- ============================================================
-- 6. Q22-1⑤ 操作日志跨租户留痕（实体 SysOperLog；LogAspect/OperLogTraceSupport 写入，
--    mapper selectPageOperLogList 可按 real_oper_name 模糊、login_tenant_id/target_tenant_id 精确过滤）
--    未加索引：属低频可选筛选，避免给审计大表增加写放大。
-- ============================================================
ALTER TABLE public.sys_oper_log
    ADD COLUMN IF NOT EXISTS real_oper_name character varying(50);
ALTER TABLE public.sys_oper_log
    ADD COLUMN IF NOT EXISTS login_tenant_id character varying(20);
ALTER TABLE public.sys_oper_log
    ADD COLUMN IF NOT EXISTS target_tenant_id character varying(20);
COMMENT ON COLUMN public.sys_oper_log.real_oper_name IS 'Q22 跨租户写操作真实操作人显示名';
COMMENT ON COLUMN public.sys_oper_log.login_tenant_id IS 'Q22 跨租户写操作登录租户';
COMMENT ON COLUMN public.sys_oper_log.target_tenant_id IS 'Q22 跨租户写操作目标租户';

-- ============================================================
-- 7. Q4-1 充值凭证号唯一（WalletPaymentOrderService.add 校验 + DuplicateKeyException 兜底）
--    注意：本迁移按字典序先于 20261216_q4_cost_billing_p0.sql 执行，这里自带 voucher_no 加列（q4 再 ADD IF NOT EXISTS 无副作用）。
-- ============================================================
ALTER TABLE public.wallet_payment_order
    ADD COLUMN IF NOT EXISTS voucher_no character varying(64);
COMMENT ON COLUMN public.wallet_payment_order.voucher_no IS 'Q4-1：充值申请付款凭证号（转账回单号或流水号，最多 64 字）';
CREATE UNIQUE INDEX IF NOT EXISTS uk_wallet_payment_order_tenant_voucher
    ON public.wallet_payment_order USING btree (tenant_id, voucher_no)
    WHERE ((voucher_no IS NOT NULL) AND (del_flag = '0'::bpchar));

-- ============================================================
-- 8. Q20-1 数据保留说明页菜单（挂在 AI 助手目录 11930 order 7，与 baseline/02_reference.sql 同步）
--    全员可读本人数据：perms=smartdock:assistant:use
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12081, '数据保留说明', 11930, 7, 'assistant-retention', 'smartdock/assistant/retention/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:use', 'time', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q20-1：保留期说明与本人数据导出/删除；挂在 AI 助手目录，数据按人归属')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- 9. 角色授权（与 baseline/04_role_menu.sql 同步）
-- 9a) 12081：超管显式保留 11930 祖先 + 12081；持有 AI 助手会话入口(11920)的角色派生；平台管理员跟随超管。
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

-- 9b) 12075 系统设置：只给管理角色/owner/admin（role_id=1 或 role_key ∈ superadmin/platform_admin/admin/tenant_admin），
--     存量库里此前派生给成员角色 5 的授权在此收回；q3 迁移稍后执行时同口径幂等（菜单尚未存在时跳过授予，删除仍生效）。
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

-- 10. 套餐模板补链：新建租户/套餐同步按 menu_ids 原样复制；仅给已含 11920（助手会话）的套餐补 11930/12081。
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*'))) AS x
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920']
    UNION ALL SELECT '12081' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920']
  ) u
  WHERE x <> ''
)
WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920'];

COMMIT;
