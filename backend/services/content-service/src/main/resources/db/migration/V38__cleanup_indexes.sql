-- V38：身份数据小批量清理索引。
ALTER TABLE t_user_token
    ADD KEY idx_user_token_expires_id (expires_at, id),
    ADD KEY idx_user_token_revoked_id (revoked_at, id);

ALTER TABLE t_login_audit
    ADD KEY idx_login_audit_created_id (created_at, id);
