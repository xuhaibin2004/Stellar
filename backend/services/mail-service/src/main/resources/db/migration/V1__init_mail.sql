-- =============================================================
-- stellar_mail 基线建表脚本（垂直拆分 Phase 5）
--
-- 邮件 outbox / 偏好 / 退订令牌 / 投递抑制
-- 表数量：4
--
-- 来源：由原 content-service 集中管理的 V1..V57 合并 / 切分而来，只保留本域表；
--      ALTER 全部折叠进 CREATE TABLE，存量回填语句移到
--      backend/docs/migration/vertical_split_data_migration.sql。
-- 方言：MySQL 8.0 与 H2 2.x（MODE=MySQL）双兼容——
--      1) 不写 VIRTUAL 关键字（MySQL 生成列默认即 VIRTUAL，H2 不认该关键字）；
--      2) 索引级 COMMENT 挪到表前的注释块（H2 不支持 CREATE TABLE 内的索引注释）；
--      3) 重名索引在本脚本内加 `_<表名>` 后缀（H2 索引名是 schema 级唯一，MySQL 是表级）。
--      全文索引是 MySQL 专有语法，单独放在 db/migration-mysql。
-- =============================================================

-- -------------------------------------------------------------
-- t_email_preference
-- 索引说明：
--   uk_user：每人至多一行；无行视为总开关关闭
CREATE TABLE t_email_preference
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    enabled TINYINT NOT NULL DEFAULT 0 COMMENT '邮件总开关：1 开 / 0 关（无行 = 关闭）',
    comment_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '评论与回复：1 开 / 0 关',
    mention_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '@提醒：1 开 / 0 关',
    qa_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '问答（被回答 / 被采纳）：1 开 / 0 关',
    follow_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '关注：1 开 / 0 关',
    digest_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '通知摘要：1 开 / 0 关',
    quiet_enabled TINYINT NOT NULL DEFAULT 0 COMMENT '邮件免打扰：1 开 / 0 关',
    quiet_start TIME NOT NULL DEFAULT '22:00:00' COMMENT '免打扰开始时间（Asia/Shanghai，分钟精度）',
    quiet_end TIME NOT NULL DEFAULT '08:00:00' COMMENT '免打扰结束时间（Asia/Shanghai，分钟精度）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件通知偏好';

-- -------------------------------------------------------------
-- t_email_outbox
-- 索引说明：
--   uk_dedupe：同一通知 / 同一封测试邮件只入队一次
--   idx_status_next：调度器取待投递
--   idx_user_created：每用户小时限流
--   idx_status_created：保留期清理
--   idx_email_outbox_created：近 7 天投递窗口
--   idx_email_outbox_status_sent：发信趋势
CREATE TABLE t_email_outbox
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NULL COMMENT '接收者用户 ID；NULL = 注册验证码（账号尚未创建）',
    to_email VARCHAR(254) NOT NULL COMMENT '收件邮箱快照（PII；注册邮箱，本轮只读）',
    category VARCHAR(16) NOT NULL COMMENT 'COMMENT / MENTION / QA / FOLLOW / DIGEST / SECURITY / TEST',
    transactional TINYINT NOT NULL DEFAULT 0 COMMENT '1 = 事务性账号邮件（跳过邮件偏好复查）',
    template_code VARCHAR(64) NOT NULL COMMENT '模板码：通知类 / 账号安全类（两步验证轮次扩宽）',
    subject VARCHAR(200) NOT NULL COMMENT '主题（已去换行、截断）',
    body_text TEXT NOT NULL COMMENT '纯文本正文',
    body_html TEXT NULL COMMENT 'HTML 正文；TEST / SECURITY 也生成',
    unsubscribe_url VARCHAR(500) NULL COMMENT '退订链接（SECURITY / TEST 为 NULL）',
    one_click_url VARCHAR(500) NULL COMMENT 'RFC 8058 一键退订端点 URL（SECURITY / TEST 为 NULL）',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / DELIVERY_UNKNOWN / SENT / FAILED / SKIPPED',
    claim_token VARCHAR(36) NULL COMMENT '当前投递 worker 的独占认领令牌',
    lease_until DATETIME NULL COMMENT '当前投递租约截止时间',
    delivery_started_at DATETIME NULL COMMENT '本次投递开始接受邮件的时间',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已尝试次数',
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可投递时间（退避）',
    deferred_until DATETIME NULL COMMENT '免打扰延迟投递截止时间；NULL 表示未因静默时段延期',
    last_error VARCHAR(200) NULL COMMENT '最近一次失败原因（已脱敏、截断）',
    failure_class VARCHAR(16) NULL COMMENT '硬退信分类：PERMANENT；NULL=瞬时或未失败（第二十四轮新增）',
    dedupe_key VARCHAR(80) NOT NULL COMMENT '幂等键：N:{notificationId} / D:{digestId} / T:{userId}:{uuid}',
    notification_id BIGINT NULL COMMENT '来源站内通知 ID（测试邮件为 NULL；摘要邮件为 DIGEST 通知 ID 或 NULL）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '入队时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    sent_at DATETIME NULL COMMENT '投递成功时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_dedupe (dedupe_key),
    KEY idx_status_next (status, next_attempt_at, id),
    KEY idx_user_created (user_id, created_at),
    KEY idx_status_created (status, created_at),
    KEY idx_email_outbox_created (created_at),
    KEY idx_email_outbox_status_sent (status, sent_at),
    KEY idx_status_lease (status, lease_until)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件 outbox（含 PII，保留 30 天）';

-- -------------------------------------------------------------
-- t_email_unsubscribe_token
-- 索引说明：
--   uk_token：token 全局唯一
--   idx_user_category：复用未使用 token
CREATE TABLE t_email_unsubscribe_token
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    token VARCHAR(64) NOT NULL COMMENT '32 字节随机数的 base64url（43 字符）',
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    category VARCHAR(16) NOT NULL COMMENT 'COMMENT / MENTION / QA / FOLLOW / DIGEST（退订链接所属类别）',
    expires_at DATETIME NOT NULL COMMENT '过期时间（默认 90 天）',
    used_at DATETIME NULL COMMENT '使用时间；非空即已失效',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_token (token),
    KEY idx_user_category (user_id, category, used_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件退订 token';

-- -------------------------------------------------------------
-- t_email_suppression
-- 索引说明：
--   uk_email：每地址至多一行；重复硬退信幂等
--   idx_user：按用户查询（预留）
CREATE TABLE t_email_suppression
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    email VARCHAR(254) NOT NULL COMMENT '抑制邮箱（归一化小写）',
    user_id BIGINT NULL COMMENT '退信时的收件用户 ID；地址无主时为 NULL',
    reason VARCHAR(24) NOT NULL COMMENT '抑制原因：BOUNCE_PERMANENT',
    outbox_id BIGINT NULL COMMENT '触发抑制的 outbox 行 ID（溯源）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_email (email),
    KEY idx_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件投递抑制列表';
