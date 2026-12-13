-- 2026-12-13：agentscope_store.item_key 由 varchar(255) 加宽到 varchar(2048)
--
-- 背景：AgentScope 的 PostgresDialect 建表字面量是 VARCHAR(2048)（上游 #3464 / 7d84cff0，
--       2026-11-09；ckys3 与官方 2.1.0-beta2 都是），框架只校验列名、从不 ALTER 已有表。
--       本仓 baseline 与正式库一直是 255。当前 WorkspaceManager 走 LocalFilesystem、
--       agentscope_store 0 行，所以没炸；将来启用 JDBC 远端工作区 / harness JDBC 会话日志时，
--       超过 255 字符的 key 会报 value too long for type character varying(255)。
--
-- 幂等：表或列不存在时跳过；列已是 2048 时 ALTER 为同类型空操作，可重复执行。
-- 回滚（仅当没有超过 255 字符的 key 时可行；否则回滚会因截断失败，须先清理超长行）：
--   ALTER TABLE agentscope.agentscope_store ALTER COLUMN item_key TYPE varchar(255);

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM information_schema.columns
         WHERE table_schema = 'agentscope'
           AND table_name = 'agentscope_store'
           AND column_name = 'item_key'
    ) THEN
        ALTER TABLE agentscope.agentscope_store ALTER COLUMN item_key TYPE varchar(2048);
    END IF;
END $$;
