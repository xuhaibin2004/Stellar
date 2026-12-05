-- 第十四轮（README 第十五轮）：账号安全（邮箱验证 / 换绑 / 找回密码）
-- 只增不改：V1–V13 不动；本脚本只加 2 列 + 新建 1 张表，不删任何索引、不写种子数据。

-- 6.1 用户表加验证时间：只加列、不回填，存量账号全部保持 NULL（未验证）
ALTER TABLE t_user
    ADD COLUMN email_verified_at DATETIME NULL COMMENT '邮箱验证时间；NULL = 未验证' AFTER email;

-- 6.2 outbox 加事务性标记：默认 0，既有行与通知邮件新行投递行为完全不变
ALTER TABLE t_email_outbox
    ADD COLUMN transactional TINYINT NOT NULL DEFAULT 0
        COMMENT '1 = 事务性账号邮件（跳过邮件偏好复查）' AFTER category;

-- 6.3 账号令牌表：三种用途共表；没有 deleted 列，消费 / 失效用 used_at 表达
CREATE TABLE t_account_token
(
    id         BIGINT       NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT       NOT NULL COMMENT '所属用户 ID',
    purpose    VARCHAR(24)  NOT NULL COMMENT '用途：VERIFY_EMAIL / CHANGE_EMAIL / RESET_PASSWORD',
    token_hash CHAR(64)     NOT NULL COMMENT 'SHA-256(token) 十六进制，不存明文',
    new_email  VARCHAR(128) NULL COMMENT 'VERIFY_EMAIL = 签发时的当前邮箱；CHANGE_EMAIL = 新邮箱；RESET_PASSWORD = NULL',
    expires_at DATETIME     NOT NULL COMMENT '过期时间',
    used_at    DATETIME     NULL COMMENT '使用 / 失效时间；NULL = 仍可用',
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_token_hash (token_hash),
    KEY idx_user_purpose (user_id, purpose, used_at),
    KEY idx_expires (expires_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='账号安全一次性令牌';