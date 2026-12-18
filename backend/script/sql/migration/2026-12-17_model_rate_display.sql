-- 2026-12-17 模型倍率展示：厂商倍率表 + 平台标准轮成本种子
--
-- 口径（模型倍率板 Q1-1 / Q2-1）：
--   - 平台统一「标准轮成本」默认 0.05 元/轮，落 sys_config 平台行（tenant_id='000000'，
--     config_key='ai.rate.standard-round-cost'）；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。
--   - 每租户每厂商一个「厂商倍率」默认 1.00，范围 0.01–100，落 ai_provider_rate；多把钥匙共用同一个厂商倍率。
--   - 最终显示倍率 = 厂商倍率 × 模型倍率（模型一轮成本 ÷ 标准轮成本，两位小数）。
--   - 本批只展示，不改钱包/积分实际扣费。
--
-- 可重复执行：CREATE TABLE IF NOT EXISTS / CREATE UNIQUE INDEX IF NOT EXISTS /
-- sys_config 按 tenant_id + config_key 判不存在再插。整段事务内成功或回滚。
-- 方言：PostgreSQL 17。
--
-- 回滚：
--   DELETE FROM public.sys_config
--    WHERE tenant_id = '000000' AND config_key = 'ai.rate.standard-round-cost';
--   DROP TABLE IF EXISTS public.ai_provider_rate;

BEGIN;

-- ============================================================
-- 1. 厂商倍率表（实体 com.smartdock.aibilling.domain.model.AiProviderRate）
--    唯一索引按「未删除行」部分唯一，软删后同租户同厂商可重新配置。
-- ============================================================
CREATE TABLE IF NOT EXISTS public.ai_provider_rate (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    provider character varying(32) NOT NULL,
    provider_multiplier numeric(8,4) DEFAULT 1.0000 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'pk_ai_provider_rate'
           AND conrelid = 'public.ai_provider_rate'::regclass
    ) THEN
        ALTER TABLE public.ai_provider_rate
            ADD CONSTRAINT pk_ai_provider_rate PRIMARY KEY (id);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'ck_ai_provider_rate_multiplier'
           AND conrelid = 'public.ai_provider_rate'::regclass
    ) THEN
        ALTER TABLE public.ai_provider_rate
            ADD CONSTRAINT ck_ai_provider_rate_multiplier
            CHECK (((provider_multiplier >= 0.01) AND (provider_multiplier <= 100)));
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_provider_rate_tp
    ON public.ai_provider_rate USING btree (tenant_id, provider)
    WHERE (del_flag = '0'::bpchar);

-- ============================================================
-- 2. 平台标准轮成本种子（默认 0.05 元/轮）
-- ============================================================
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 2112170000000000001, '000000', '模型倍率-标准轮成本（元/轮）', 'ai.rate.standard-round-cost', '0.05', 'N', NULL, 1, '2026-12-17 00:00:00', NULL, NULL,
       '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。本批只展示，不改扣费'
 WHERE NOT EXISTS (
       SELECT 1 FROM public.sys_config
        WHERE tenant_id = '000000' AND config_key = 'ai.rate.standard-round-cost'
 );

COMMIT;
