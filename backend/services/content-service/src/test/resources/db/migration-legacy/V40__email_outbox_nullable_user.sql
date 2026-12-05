-- V40：注册邮箱验证码邮件不依赖用户行
-- 发码发生在建号之前，此时 t_user 里还没有对应账号，因此 t_email_outbox.user_id 必须允许 NULL。
-- 只放宽可空性：不改数据类型、不动索引、不回填既有数据；存量行 user_id 仍全部非空。

ALTER TABLE t_email_outbox
    MODIFY COLUMN user_id BIGINT NULL COMMENT '接收者用户 ID；NULL = 注册验证码（账号尚未创建）';
