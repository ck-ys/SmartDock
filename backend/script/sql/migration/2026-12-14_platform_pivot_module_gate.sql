-- 2026-12-14 平台转向 · 业务模块开关 + 部署形态（拍板板 v3.10.1 · STEP 0 状态与契约）
--
-- 一个安装包，五个业务模块（画像 / 计费 / 风控 / 任务 / 文件安全）全部编在包里，默认全关；
-- 开关只改 sys_module.status，不删数据、不装卸 jar。状态按请求直读数据库，不做本地缓存，多实例天然一致。
--
-- 与 baseline/01_schema.sql、02_reference.sql、07_analytics.sql 同步。可重复执行：
--   建表 IF NOT EXISTS；约束按名幂等；列 ADD COLUMN IF NOT EXISTS；行 ON CONFLICT / NOT EXISTS。
--
-- 老库升级口径（不替用户做减法）：
--   1) 菜单先全部落 core（DDL 默认值），再按业务菜单 ID 回填五个模块；
--      「我的消息」(9020) 挪到「系统」(1) 下、「AI用量明细」(9066) 挪到「平台设置」(12071) 下
--      （两个都是核心页，不能跟着业务模块的目录一起消失）；
--   2) 每个租户补五行；status 按「本租户角色已获授的业务菜单」还原——有超管用户的租户全开，
--      只授过部分业务菜单的租户只开对应模块，刻意去掉过某模块菜单的租户不会被重新打开；
--   3) 存量「任务开但画像关 / 文件安全开但风控关」补开被依赖模块，写 migration_dependency_repair 审计；
--   4) sys_deployment 缺行时补一行：多租户或多用户按 org（最保守，不隐藏任何管理页），否则 solo；
--   5) 缺 file_review_config 的租户补一行（enabled=1 / guard_mode=OBSERVE），输出补行计数。
--
-- 回滚（按需）：本迁移不删不改任何存量业务表。回退 = 停服后
--   DROP TABLE IF EXISTS public.sys_module_audit, public.sys_module, public.sys_deployment;
--   ALTER TABLE public.sys_menu DROP COLUMN IF EXISTS module_key;  DELETE FROM public.sys_menu WHERE menu_id = 12073;
--   UPDATE public.sys_menu SET parent_id = 9000, order_num = 3, path = 'notice' WHERE menu_id = 9020;  -- 我的消息挪回任务中心
--   UPDATE public.sys_menu SET parent_id = 12072, order_num = 5 WHERE menu_id = 9066;  -- AI用量明细挪回租户账单与用量
--   （前端链接同步改回 /smartdock/notice）
-- 回退旧包（无模块闸）等于五个模块对所有人重新可用——回退前先导出开关状态：
--   SELECT tenant_id, module_key, status FROM public.sys_module ORDER BY 1, 2;

BEGIN;

-- ============================================================
-- 1) 三张新表
-- ============================================================
CREATE TABLE IF NOT EXISTS public.sys_module (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    module_key character varying(32) NOT NULL,
    status character(1) DEFAULT '1'::bpchar NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_by bigint,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_module PRIMARY KEY (id)
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_module'::regclass AND conname = 'uk_sys_module_tenant_key') THEN
        ALTER TABLE ONLY public.sys_module ADD CONSTRAINT uk_sys_module_tenant_key UNIQUE (tenant_id, module_key);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_module'::regclass AND conname = 'ck_sys_module_status') THEN
        ALTER TABLE ONLY public.sys_module ADD CONSTRAINT ck_sys_module_status CHECK (status IN ('0', '1'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_module'::regclass AND conname = 'ck_sys_module_key') THEN
        ALTER TABLE ONLY public.sys_module
            ADD CONSTRAINT ck_sys_module_key CHECK (module_key IN ('profile', 'billing', 'risk', 'mission', 'file_security'));
    END IF;
END $$;

COMMENT ON TABLE public.sys_module IS '业务模块开关（每租户五行，缺行按关处理）：status 0=开 1=关';
COMMENT ON COLUMN public.sys_module.module_key IS 'profile 画像 / billing 计费 / risk 风控 / mission 任务 / file_security 文件安全';

CREATE TABLE IF NOT EXISTS public.sys_module_audit (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    module_key character varying(32) NOT NULL,
    action character varying(16) NOT NULL,
    before_status character(1) NOT NULL,
    after_status character(1) NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    batch_id character varying(64),
    actor_user_id bigint,
    actor_ip character varying(64),
    reason character varying(64) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_module_audit PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_sys_module_audit_batch ON public.sys_module_audit USING btree (tenant_id, batch_id);
CREATE INDEX IF NOT EXISTS idx_sys_module_audit_time ON public.sys_module_audit USING btree (tenant_id, created_at);

COMMENT ON TABLE public.sys_module_audit IS '业务模块开关审计（与状态同事务，只增不删）';
COMMENT ON COLUMN public.sys_module_audit.action IS 'ENABLE 打开 / DISABLE 关闭';
COMMENT ON COLUMN public.sys_module_audit.reason IS '开关原因；系统动作用固定值 close_all / restore_last / apply_recommended:<preset> / migration_dependency_repair';

CREATE TABLE IF NOT EXISTS public.sys_deployment (
    id bigint NOT NULL,
    mode character varying(16) NOT NULL,
    owner_user_id bigint,
    version bigint DEFAULT 0 NOT NULL,
    confirmed_at timestamp(6),
    updated_by bigint,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_deployment PRIMARY KEY (id),
    CONSTRAINT ck_sys_deployment_single_row CHECK (id = 1),
    CONSTRAINT ck_sys_deployment_mode CHECK (mode IN ('solo', 'shared', 'org'))
);
-- 已经建过这张表的库（本迁移早期版本跑过）：补 confirmed_at 列；新库由上面的建表语句直接带上
ALTER TABLE public.sys_deployment ADD COLUMN IF NOT EXISTS confirmed_at timestamp(6);

COMMENT ON TABLE public.sys_deployment IS '部署形态（全局单行 id=1）：solo 单人 / shared 小团队 / org 组织；version 乐观锁';
COMMENT ON COLUMN public.sys_deployment.owner_user_id IS '平台 owner（solo / shared 必有；第一个账号）；org 可空';
COMMENT ON COLUMN public.sys_deployment.confirmed_at IS 'owner 确认过形态的时间；空 = 还没确认过（新装首启 / 老库升级后），前端弹一次形态向导';

-- ============================================================
-- 2) sys_menu.module_key：NOT NULL DEFAULT 'core'，值域 = core + 五个模块 key
-- ============================================================
ALTER TABLE public.sys_menu ADD COLUMN IF NOT EXISTS module_key character varying(32) DEFAULT 'core'::character varying NOT NULL;

UPDATE public.sys_menu SET module_key = 'core' WHERE module_key IS NULL OR module_key = '';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_menu'::regclass AND conname = 'ck_sys_menu_module_key') THEN
        ALTER TABLE public.sys_menu
            ADD CONSTRAINT ck_sys_menu_module_key CHECK (module_key IN ('core', 'profile', 'billing', 'risk', 'mission', 'file_security'));
    END IF;
END $$;

COMMENT ON COLUMN public.sys_menu.module_key IS '所属模块：core=核心(不随业务模块开关) / profile 画像 / billing 计费 / risk 风控 / mission 任务 / file_security 文件安全；模块关闭时该菜单不进路由';

-- ============================================================
-- 3) 菜单归属回填（按 ID，与 baseline/02_reference.sql、07_analytics.sql 同一份清单）
-- ============================================================
UPDATE public.sys_menu SET module_key = 'core' WHERE module_key NOT IN ('core', 'profile', 'billing', 'risk', 'mission', 'file_security');

UPDATE public.sys_menu SET module_key = 'profile' WHERE menu_id IN (9070, 11901, 11971, 11972, 11973, 11974, 11975, 11976, 11977, 11978, 11979, 11980, 11981, 11982, 11983, 11984, 11985, 11986, 11987, 11988, 11989, 11990, 11991, 11992, 11993, 11994, 11995, 12000, 12001, 12002, 12003, 12004, 12005, 12006, 12010, 12011, 12012, 12013, 12014, 12015, 12016, 12017, 12018, 12020, 12021);
UPDATE public.sys_menu SET module_key = 'billing' WHERE menu_id IN (9067, 9068, 9069, 9096, 9097, 9098, 9099, 9105, 9143, 9144, 9145, 11940, 11941, 11942, 12072);
UPDATE public.sys_menu SET module_key = 'risk' WHERE menu_id IN (9080, 9081, 9082, 9085, 9086, 9091, 9092, 9093, 9094, 9095, 11900, 11902, 11903, 11904, 11905, 11906, 11907, 11908, 11909, 11910, 11911);
UPDATE public.sys_menu SET module_key = 'file_security' WHERE menu_id IN (9007, 9101, 9102, 9103, 9104);
UPDATE public.sys_menu SET module_key = 'mission' WHERE menu_id IN (9000, 9001, 9005, 9030, 9040, 11960, 11962, 11963, 11964, 11965, 11966, 11970);

-- 「我的消息」(9020) 挪出「任务中心」：notice 表由助手日报、自动化、更新日志发布、钱包告警等核心功能共写，
-- 页面是核心页；留在任务模块的目录下会随模块关闭一起消失。挪到「系统」(1) 下，path 改 my-notice
-- （「系统」下已有 path = notice 的「通知公告」(107)，不能撞路由）。父目录 1 各角色本来就已获授，不用补授权行。
UPDATE public.sys_menu
SET parent_id = 1, order_num = 1, path = 'my-notice', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9020 AND (parent_id <> 1 OR path <> 'my-notice');

-- 「AI用量明细」(9066) 挪出「租户账单与用量」(12072)，与上面「我的消息」同一类：它是核心页（AI 基础设施留核心，
-- 计费关闭时用量照记，见 2026-12-14_pivot_b3_usage_billing_state.sql），却挂在计费模块的目录下——计费一关，
-- 它跟着目录一起从菜单里消失（2026-12-14 活体实测），而「AI 模型与钥匙」页头的「用量明细」按钮写死跳 /tenant/ai-usage。
-- 挪到核心目录「平台设置」(12071)、排在「AI 模型与钥匙」后面；两个目录的 path 都是 #、同在「平台运营」下，路由不变。
UPDATE public.sys_menu
SET parent_id = 12071, order_num = 5, update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9066 AND parent_id <> 12071;

-- 拿过这一页的角色补授新父目录（菜单树只下发「父亲也在授权里」的节点）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12071 FROM public.sys_role_menu rm WHERE rm.menu_id IN (9066) ON CONFLICT DO NOTHING;

-- ============================================================
-- 4) 模块开关权限按钮行（smartdock:module:edit），挂「平台设置」(12071) 下
--    只授平台超管与 Org 平台管理员：租户角色（member / tenant_admin / file_reviewer）一律不授
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12073, '业务模块开关', 12071, 99, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:module:edit', '#', 'core', 103, 1, now(), NULL, NULL, '平台转向：打开/关闭业务模块、套用组合、恢复上次组合')
ON CONFLICT (menu_id) DO UPDATE SET
    menu_name = EXCLUDED.menu_name,
    parent_id = EXCLUDED.parent_id,
    perms = EXCLUDED.perms,
    module_key = 'core',
    status = '0',
    update_time = CURRENT_TIMESTAMP;

-- 超管角色(1) 补绑定（没有这一行时）：超管本来 *:*:* 全放行，补上只为角色页/菜单树里看得到这个权限点
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, 12073
FROM public.sys_role r
WHERE r.role_id = 1 AND r.role_key = 'superadmin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 12073);

-- 平台转向（2026-12-14）：组织形态（Org）下的「平台管理员」角色——账号 1 之外的平台管理员。
-- 菜单授权照抄超级管理员角色此刻的授权（含 smartdock:module:edit），拿到角色就能进模块设置。
-- 没有任何账号默认带这个角色：要谁当平台管理员，由超管在角色管理里分配。
INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 8, '000000', '平台管理员', 'platform_admin', 2, '1', false, false, '0', '0', 103, 1, now(), NULL, NULL,
       '平台管理员（组织形态）：可改各租户的业务模块开关与平台配置'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 8 OR role_key = 'platform_admin');
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id);

-- ============================================================
-- 5) 每个租户五行（含停用租户；已有行不动）
--    status：本租户有启用超管用户 → 开；否则本租户任一角色获授过该模块的菜单 → 开；否则关
--    id 用「毫秒时间戳 ×1000 + 行号」：每次执行都不同，重跑或以后补行不会撞主键
-- ============================================================
INSERT INTO public.sys_module (id, tenant_id, module_key, status, version, updated_by, updated_at)
SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint * 1000 + row_number() OVER (),
       t.tenant_id,
       m.module_key,
       CASE WHEN EXISTS (
                SELECT 1
                FROM public.sys_user_role ur
                JOIN public.sys_role r ON r.role_id = ur.role_id AND r.tenant_id = t.tenant_id
                                       AND r.role_key = 'superadmin' AND r.del_flag = '0' AND r.status = '0'
                JOIN public.sys_user u ON u.user_id = ur.user_id AND u.del_flag = '0' AND u.status = '0'
            )
            OR EXISTS (
                SELECT 1
                FROM public.sys_role r
                JOIN public.sys_role_menu x ON x.role_id = r.role_id
                JOIN public.sys_menu mn ON mn.menu_id = x.menu_id AND mn.module_key = m.module_key
                WHERE r.tenant_id = t.tenant_id AND r.del_flag = '0'
            )
            THEN '0' ELSE '1' END,
       0, 1, now()
FROM public.sys_tenant t
CROSS JOIN (VALUES ('profile'), ('billing'), ('risk'), ('mission'), ('file_security')) AS m(module_key)
WHERE NOT EXISTS (
    SELECT 1 FROM public.sys_module s WHERE s.tenant_id = t.tenant_id AND s.module_key = m.module_key
);

-- ============================================================
-- 6) 存量硬依赖违例修复：任务→画像、文件安全→风控
--    依赖者开着而被依赖模块关着 → 补开被依赖模块并写审计；两者都关的保持关闭，不补
-- ============================================================
WITH repaired AS (
    UPDATE public.sys_module m
    SET status = '0', version = m.version + 1, updated_by = 1, updated_at = CURRENT_TIMESTAMP
    WHERE m.status = '1'
      AND (
            (m.module_key = 'profile' AND EXISTS (
                SELECT 1 FROM public.sys_module d
                WHERE d.tenant_id = m.tenant_id AND d.module_key = 'mission' AND d.status = '0'))
         OR (m.module_key = 'risk' AND EXISTS (
                SELECT 1 FROM public.sys_module d
                WHERE d.tenant_id = m.tenant_id AND d.module_key = 'file_security' AND d.status = '0'))
      )
    RETURNING m.tenant_id, m.module_key, m.version
)
INSERT INTO public.sys_module_audit (id, tenant_id, module_key, action, before_status, after_status, version, batch_id, actor_user_id, actor_ip, reason, created_at)
SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint * 1000 + 500 + row_number() OVER (),
       tenant_id, module_key, 'ENABLE', '1', '0', version, NULL, 1, NULL, 'migration_dependency_repair', now()
FROM repaired;

-- ============================================================
-- 7) 部署形态：缺行才补。多租户或多用户 → org（最保守，不隐藏任何管理页，由 owner 在设置页确认）；
--    单用户单租户 → solo。owner = 第一个启用超管账号，没有就取最小 user_id
-- ============================================================
INSERT INTO public.sys_deployment (id, mode, owner_user_id, version, updated_by, updated_at)
SELECT 1,
       CASE WHEN (SELECT count(*) FROM public.sys_tenant WHERE del_flag = '0') > 1
              OR (SELECT count(*) FROM public.sys_user WHERE del_flag = '0' AND status = '0') > 1
            THEN 'org' ELSE 'solo' END,
       COALESCE(
           (SELECT min(ur.user_id)
            FROM public.sys_user_role ur
            JOIN public.sys_role r ON r.role_id = ur.role_id AND r.role_key = 'superadmin' AND r.del_flag = '0'
            JOIN public.sys_user u ON u.user_id = ur.user_id AND u.del_flag = '0' AND u.status = '0'),
           (SELECT min(u.user_id) FROM public.sys_user u WHERE u.del_flag = '0' AND u.status = '0')
       ),
       0, 1, now()
WHERE NOT EXISTS (SELECT 1 FROM public.sys_deployment WHERE id = 1);

-- ============================================================
-- 8) 文件安全：缺 file_review_config 的租户补默认行（检测并记录、不阻断）
--    没有这一行时 FileReviewConfigService.getEffective() 返回 enabled=0，审查闸会直接放行
-- ============================================================
INSERT INTO public.file_review_config (config_id, tenant_id, enabled, categories, create_dept, create_by, create_time, update_by, update_time, guard_mode, guard_whitelist, guard_deep_scan_max_mb)
SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint * 1000 + 800 + row_number() OVER (),
       t.tenant_id, '1', 'DOCUMENT,IMAGE', 103, 1, now(), NULL, NULL, 'OBSERVE', NULL, 50
FROM public.sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM public.file_review_config c WHERE c.tenant_id = t.tenant_id);

COMMIT;

-- 迁移后对账（手工执行，非必须）：
--   SELECT 'rows_per_tenant', count(*) FROM public.sys_module;              -- 应 = 租户数 × 5
--   SELECT tenant_id, status, count(*) FROM public.sys_module GROUP BY 1, 2 ORDER BY 1, 2;
--   SELECT 'bad_menu_keys', count(*) FROM public.sys_menu WHERE module_key IS NULL
--        OR module_key NOT IN ('core','profile','billing','risk','mission','file_security');   -- 应 = 0
--   SELECT 'repair_rows', count(*) FROM public.sys_module_audit WHERE reason = 'migration_dependency_repair';
--   SELECT 'deployment', mode, owner_user_id FROM public.sys_deployment;      -- 应恰好 1 行
