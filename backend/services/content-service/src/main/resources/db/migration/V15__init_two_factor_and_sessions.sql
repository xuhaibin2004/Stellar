-- 两步验证与登录设备管理（V15）：t_user 加 2FA 三列；t_user_token 加设备两列；
-- 新建 t_user_recovery_code（恢复码只存 SHA-256）。只增不改，无种子数据。

ALTER TABLE t_user
    ADD COLUMN totp_secret VARCHAR(255) NULL
        COMMENT 'AES-GCM 加密的 TOTP 种子（v1:...）；NULL = 未设置' AFTER email_verified_at,
    ADD COLUMN totp_enabled_at DATETIME NULL
        COMMENT '两步验证启用时间；NULL = 未启用' AFTER totp_secret,
    ADD COLUMN totp_last_used_step BIGINT NULL
        COMMENT '最近一次成功校验的 TOTP 时间步，防同一码重放' AFTER totp_enabled_at;

ALTER TABLE t_user_token
    ADD COLUMN device_id VARCHAR(64) NULL
        COMMENT '客户端生成的设备标识（X-Device-Id）' AFTER ip,
    ADD COLUMN last_used_at DATETIME NULL
        COMMENT '最近一次使用（签发 / 刷新 / 登出）时间' AFTER device_id,
    ADD KEY idx_user_active (user_id, revoked_at, expires_at);

CREATE TABLE t_user_recovery_code
(
    id         BIGINT      NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT      NOT NULL COMMENT '所属用户 ID',
    code_hash  CHAR(64)    NOT NULL COMMENT 'SHA-256(规范化恢复码) 十六进制，不存明文',
    used_at    DATETIME    NULL COMMENT '使用时间；NULL = 未使用',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_code (user_id, code_hash),
    KEY idx_user_used (user_id, used_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='两步验证恢复码';

-- 两步验证轮次的 3 个账号安全邮件模板码（TWO_FACTOR_ENABLED=18 / TWO_FACTOR_DISABLED=19 /
-- RECOVERY_CODES_REGENERATED=27）超过 V13 的 template_code VARCHAR(16)，扩到 64。
ALTER TABLE t_email_outbox
    MODIFY COLUMN template_code VARCHAR(64) NOT NULL
        COMMENT '模板码：通知类 / 账号安全类（两步验证轮次扩宽）';
