-- 登录审计（V26）：记录登录成功 / 失败 / 封禁 / 限流 / 待 2FA 五类结果。
-- 保密纪律：只存脱敏账号（a***@example.com / 138****5678 / st***），不存明文账号、密码、令牌、验证码；
-- client_ip 存完整值仅用于取证，不返回前端、不打印日志。只增不改，无种子数据。
CREATE TABLE t_login_audit
(
    id             BIGINT      NOT NULL COMMENT '雪花 ID',
    user_id        BIGINT      NULL COMMENT '命中的用户 ID；账号不存在或未认证时为 NULL',
    account_masked VARCHAR(64) NOT NULL COMMENT '脱敏账号（绝不存明文）',
    result         VARCHAR(16) NOT NULL COMMENT 'SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED',
    reason         VARCHAR(32) NULL COMMENT '细分原因：BAD_CREDENTIALS / ACCOUNT_DISABLED / TOO_MANY_REQUESTS / TWO_FACTOR_* 等',
    client_ip      VARCHAR(45) NOT NULL COMMENT '客户端 IP（最长 45，兼容 IPv6）；仅取证用，不对外返回',
    user_agent     VARCHAR(255) NULL COMMENT '截断后的 User-Agent',
    created_at     DATETIME    NOT NULL COMMENT '发生时间',
    PRIMARY KEY (id),
    KEY idx_account_time (account_masked, created_at),
    KEY idx_ip_time (client_ip, created_at),
    KEY idx_user_time (user_id, created_at),
    KEY idx_created (created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='登录审计：成功 / 失败 / 封禁 / 限流 / 待两步验证';
