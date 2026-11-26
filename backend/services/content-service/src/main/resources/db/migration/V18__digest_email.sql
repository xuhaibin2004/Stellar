-- =============================================================
-- V18：邮件摘要投递（只增不改）
-- 只加 1 列 + 4 处注释；不新建表、不建索引、不回填、不写种子数据。
-- 摘要邮件是「已开启邮件通知 + 已开启摘要」之后的附加通道：
--   1) 偏好增加 digest_enabled（默认 1，与四类开关一致；总开关仍默认关闭）
--   2) outbox / 退订 token 的 category 注释追加 DIGEST
--   3) outbox dedupe_key 注释追加 D:{digestId}
--   4) outbox notification_id 注释说明摘要邮件可为 NULL
-- =============================================================

ALTER TABLE t_email_preference
    ADD COLUMN digest_enabled TINYINT NOT NULL DEFAULT 1
        COMMENT '通知摘要：1 开 / 0 关' AFTER follow_enabled;

ALTER TABLE t_email_outbox
    MODIFY COLUMN category VARCHAR(16) NOT NULL
        COMMENT 'COMMENT / MENTION / QA / FOLLOW / DIGEST / SECURITY / TEST';

ALTER TABLE t_email_outbox
    MODIFY COLUMN dedupe_key VARCHAR(80) NOT NULL
        COMMENT '幂等键：N:{notificationId} / D:{digestId} / T:{userId}:{uuid}';

ALTER TABLE t_email_outbox
    MODIFY COLUMN notification_id BIGINT NULL
        COMMENT '来源站内通知 ID（测试邮件为 NULL；摘要邮件为 DIGEST 通知 ID 或 NULL）';

ALTER TABLE t_email_unsubscribe_token
    MODIFY COLUMN category VARCHAR(16) NOT NULL
        COMMENT 'COMMENT / MENTION / QA / FOLLOW / DIGEST（退订链接所属类别）';
