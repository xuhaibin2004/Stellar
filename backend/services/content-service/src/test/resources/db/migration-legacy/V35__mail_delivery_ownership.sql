-- V35：邮件投递租约与投递结果未知状态
-- claim_token / lease_until 防止过期 worker 覆盖新 worker；delivery_started_at 防止不确定投递被自动重发。

ALTER TABLE t_email_outbox
    ADD COLUMN claim_token VARCHAR(36) NULL COMMENT '当前投递 worker 的独占认领令牌' AFTER status,
    ADD COLUMN lease_until DATETIME NULL COMMENT '当前投递租约截止时间' AFTER claim_token,
    ADD COLUMN delivery_started_at DATETIME NULL COMMENT '本次投递开始接受邮件的时间' AFTER lease_until,
    ADD KEY idx_status_lease (status, lease_until),
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        COMMENT 'PENDING / SENDING / DELIVERY_UNKNOWN / SENT / FAILED / SKIPPED';

UPDATE t_email_outbox
SET status = 'DELIVERY_UNKNOWN',
    attempts = GREATEST(attempts, 1),
    claim_token = NULL,
    lease_until = NULL,
    updated_at = CURRENT_TIMESTAMP
WHERE status = 'SENDING';
