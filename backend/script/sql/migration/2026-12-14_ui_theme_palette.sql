-- 平台转向 Q4（2026-12-14）：外观色板用户偏好
--
-- 优先级：包默认（暖纸 warm）→ 租户默认（sys_config 参数键 ui.theme.palette）→ 用户选择（本列）。
-- 空 = 跟随租户默认；取值只有 warm / cool，认不出的值按「没选」处理。
-- 可重复执行：ADD COLUMN IF NOT EXISTS。
ALTER TABLE public.sys_user
    ADD COLUMN IF NOT EXISTS theme_palette character varying(16) DEFAULT NULL::character varying;

COMMENT ON COLUMN public.sys_user.theme_palette IS '外观色板偏好：warm/cool，空=跟随租户默认';
