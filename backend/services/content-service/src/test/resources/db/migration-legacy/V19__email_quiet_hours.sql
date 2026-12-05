-- =============================================================
-- V19：邮件免打扰与静默时段（只增不改）
-- 只加 4 列；不新建表、不建索引、不回填、不写种子数据。
--   1) 偏好增加 quiet_enabled / quiet_start / quiet_end
--      - 默认关闭，既有用户行为不变
--      - 时间按 Asia/Shanghai 解释，只到分钟
--   2) outbox 增加 deferred_until
--      - 记录“因静默时段主动延期”的截止时间
--      - 与 next_attempt_at 的重试退避区分，偏好变更时可定向释放
-- =============================================================

ALTER TABLE t_email_preference
    ADD COLUMN quiet_enabled TINYINT NOT NULL DEFAULT 0
        COMMENT '邮件免打扰：1 开 / 0 关' AFTER digest_enabled;

ALTER TABLE t_email_preference
    ADD COLUMN quiet_start TIME NOT NULL DEFAULT '22:00:00'
        COMMENT '免打扰开始时间（Asia/Shanghai，分钟精度）' AFTER quiet_enabled;

ALTER TABLE t_email_preference
    ADD COLUMN quiet_end TIME NOT NULL DEFAULT '08:00:00'
        COMMENT '免打扰结束时间（Asia/Shanghai，分钟精度）' AFTER quiet_start;

ALTER TABLE t_email_outbox
    ADD COLUMN deferred_until DATETIME NULL
        COMMENT '免打扰延迟投递截止时间；NULL 表示未因静默时段延期' AFTER next_attempt_at;
