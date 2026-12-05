-- V27：用户第三方 OAuth 账号绑定表（支持 GitHub 等平台扩展）
-- 只增不改；物理删除（解绑 / 注销时直接删除，立即释放唯一键）；不持久化第三方 access_token。
CREATE TABLE t_user_oauth_account
(
    id                  BIGINT       NOT NULL COMMENT '雪花 ID',
    user_id             BIGINT       NOT NULL COMMENT '所属本系统用户 ID',
    provider            VARCHAR(32)  NOT NULL COMMENT '第三方平台标识：GITHUB 等（大写）',
    provider_user_id    VARCHAR(64)  NOT NULL COMMENT '第三方平台不可变用户 ID（如 GitHub numeric id）',
    provider_username   VARCHAR(128) NULL COMMENT '第三方平台用户名 / login（仅展示快照）',
    provider_email      VARCHAR(128) NULL COMMENT '第三方平台已验证邮箱快照（可空）',
    provider_avatar_url VARCHAR(255) NULL COMMENT '第三方平台头像 URL 快照（可空）',
    created_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次绑定时间',
    updated_at          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近同步时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_provider_uid (provider, provider_user_id),
    UNIQUE KEY uk_user_provider (user_id, provider),
    KEY idx_user_id (user_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户第三方 OAuth 账号绑定';
