-- =============================================================
-- V41：补充禁言到期扫表索引
-- 背景：identity-service 的 UserPunishmentExpiryJob 每分钟扫描一次「已到期禁言」，
--       条件为 muted_until IS NOT NULL AND muted_until <= now。正常用户 muted_until
--       绝大多数为 NULL，选择性极高，走单列范围索引即可，不需要 (status, muted_until)
--       复合索引（status 只有三个取值，前置它反而降低选择率）。
-- 注：V5 里「到期由应用惰性解除（无定时任务）」的注释已过时；迁移脚本只增不改，
--     以本脚本与 UserPunishmentExpiryJob 为准。
-- 只加索引：不改列、不回填数据。
-- =============================================================

ALTER TABLE t_user
    ADD KEY idx_user_muted_until (muted_until) COMMENT '到期禁言扫描 / 活跃禁言统计';
