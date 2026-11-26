-- =============================================================
-- V13：邮件通知（偏好 / outbox / 退订 token）
-- 只增不改：V1–V12 不动；本脚本只新建 3 张表，不 ALTER 既有表、不写种子数据。
-- 收件邮箱来自 t_user.email（注册信息，本轮只读、不验证、不改）。
-- t_email_outbox 含收件邮箱与正文（PII），保留期 30 天，由 EmailDispatcher 分批清理。
-- =============================================================

-- 1) 邮件偏好（每人至多一行；无行 = 总开关关闭，四类默认开启）
--    与 V9 的 t_notification_preference 刻意相反：站内通知「无行 = 六项全开」，
--    邮件「无行 = 总开关关闭、四类开关视为开启」，因为邮件是新增的额外消息，默认 opt-in。
CREATE TABLE t_email_preference
(
    id              BIGINT   NOT NULL COMMENT '雪花 ID',
    user_id         BIGINT   NOT NULL COMMENT '用户 ID',
    enabled         TINYINT  NOT NULL DEFAULT 0 COMMENT '邮件总开关：1 开 / 0 关（无行 = 关闭）',
    comment_enabled TINYINT  NOT NULL DEFAULT 1 COMMENT '评论与回复：1 开 / 0 关',
    mention_enabled TINYINT  NOT NULL DEFAULT 1 COMMENT '@提醒：1 开 / 0 关',
    qa_enabled      TINYINT  NOT NULL DEFAULT 1 COMMENT '问答（被回答 / 被采纳）：1 开 / 0 关',
    follow_enabled  TINYINT  NOT NULL DEFAULT 1 COMMENT '关注：1 开 / 0 关',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user (user_id) COMMENT '每人至多一行；无行视为总开关关闭'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件通知偏好';

-- 2) 邮件 outbox（事务性投递队列；一行一封邮件）
--    status: PENDING / SENDING / SENT / FAILED / SKIPPED
--    dedupe_key: N:{notificationId} / T:{userId}:{uuid}，唯一键保证不重复入队
CREATE TABLE t_email_outbox
(
    id              BIGINT       NOT NULL COMMENT '雪花 ID',
    user_id         BIGINT       NOT NULL COMMENT '接收者用户 ID',
    to_email        VARCHAR(254) NOT NULL COMMENT '收件邮箱快照（PII；注册邮箱，本轮只读）',
    category        VARCHAR(16)  NOT NULL COMMENT 'COMMENT / MENTION / QA / FOLLOW / SECURITY / TEST',
    template_code   VARCHAR(16)  NOT NULL COMMENT '模板编码（当前等于 category）',
    subject         VARCHAR(200) NOT NULL COMMENT '主题（已去换行、截断）',
    body_text       TEXT         NOT NULL COMMENT '纯文本正文',
    body_html       TEXT         NULL COMMENT 'HTML 正文；TEST / SECURITY 也生成',
    unsubscribe_url VARCHAR(500) NULL COMMENT '退订链接（SECURITY / TEST 为 NULL）',
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / SENT / FAILED / SKIPPED',
    attempts        INT          NOT NULL DEFAULT 0 COMMENT '已尝试次数',
    next_attempt_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可投递时间（退避）',
    last_error      VARCHAR(200) NULL COMMENT '最近一次失败原因（已脱敏、截断）',
    dedupe_key      VARCHAR(80)  NOT NULL COMMENT '幂等键：N:{notificationId} / T:{userId}:{uuid}',
    notification_id BIGINT       NULL COMMENT '来源站内通知 ID（测试邮件为 NULL）',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '入队时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    sent_at         DATETIME     NULL COMMENT '投递成功时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_dedupe (dedupe_key) COMMENT '同一通知 / 同一封测试邮件只入队一次',
    KEY idx_status_next (status, next_attempt_at, id) COMMENT '调度器取待投递',
    KEY idx_user_created (user_id, created_at) COMMENT '每用户小时限流',
    KEY idx_status_created (status, created_at) COMMENT '保留期清理'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件 outbox（含 PII，保留 30 天）';

-- 3) 退订 token（一次性；GET 只展示，POST 才生效）
CREATE TABLE t_email_unsubscribe_token
(
    id         BIGINT      NOT NULL COMMENT '雪花 ID',
    token      VARCHAR(64) NOT NULL COMMENT '32 字节随机数的 base64url（43 字符）',
    user_id    BIGINT      NOT NULL COMMENT '用户 ID',
    category   VARCHAR(16) NOT NULL COMMENT 'COMMENT / MENTION / QA / FOLLOW（退订链接所属类别）',
    expires_at DATETIME    NOT NULL COMMENT '过期时间（默认 90 天）',
    used_at    DATETIME    NULL COMMENT '使用时间；非空即已失效',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_token (token) COMMENT 'token 全局唯一',
    KEY idx_user_category (user_id, category, used_at) COMMENT '复用未使用 token'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件退订 token';
