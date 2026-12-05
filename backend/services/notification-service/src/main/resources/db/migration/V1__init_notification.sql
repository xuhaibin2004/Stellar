-- =============================================================
-- stellar_notification 基线建表脚本（垂直拆分 Phase 5）
--
-- 站内通知 / 摘要 / 偏好 / 私信 / 事件
-- 表数量：9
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

-- 索引重名改名（仅本脚本内，MySQL 语义不变）：
--   t_notification_digest_setting.uk_user → uk_user_notification_digest_setting

-- -------------------------------------------------------------
-- t_notification
-- 索引说明：
--   idx_recipient_read：未读数与未读列表
--   idx_recipient_created：全部通知倒序分页
CREATE TABLE t_notification
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    recipient_id BIGINT NOT NULL COMMENT '接收者用户 ID',
    actor_id BIGINT NULL COMMENT '触发者用户 ID（系统通知为 NULL）',
    type VARCHAR(24) NOT NULL COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / VOTE_ANSWER / ANSWER_COMMENT / REPLY_ANSWER_COMMENT / COMMENT_QUESTION / REPLY_QUESTION_COMMENT / REPORT_RESULT / CONTENT_MODERATED / CONTENT_REVIEWED / ACCOUNT_PUNISHED / BADGE_EARNED / MENTION / DIGEST / SYSTEM',
    post_id BIGINT NULL COMMENT '跳转用帖子 ID',
    comment_id BIGINT NULL COMMENT '跳转定位用评论 ID（评论/回复通知）',
    question_id BIGINT NULL COMMENT '跳转用问题 ID（问答通知）',
    answer_id BIGINT NULL COMMENT '跳转定位用回答 ID（回答 / 采纳通知）',
    answer_comment_id BIGINT NULL COMMENT '跳转定位用回答评论 ID（回答评论 / 回复通知）',
    question_comment_id BIGINT NULL COMMENT '跳转定位用问题评论 ID（问题评论 / 回复通知）',
    digest_id BIGINT NULL COMMENT '摘要通知关联的摘要 ID（仅 DIGEST 类型）',
    dedupe_key VARCHAR(200) NULL COMMENT '幂等去重键：仅 dedupe=true 的通知生成（recipient:actor:type:targets），其余 NULL',
    content VARCHAR(255) NOT NULL COMMENT '服务端生成的文案快照',
    is_read TINYINT NOT NULL DEFAULT 0 COMMENT '是否已读：0 否 / 1 是',
    read_at DATETIME NULL COMMENT '已读时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_recipient_read (recipient_id, is_read, id),
    KEY idx_recipient_created (recipient_id, id),
    UNIQUE KEY uk_notification_dedupe (dedupe_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='站内通知';

-- -------------------------------------------------------------
-- t_conversation
-- 索引说明：
--   uk_pair：两人之间唯一会话
--   idx_a_time：A 的会话列表
--   idx_b_time：B 的会话列表
CREATE TABLE t_conversation
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_a_id BIGINT NOT NULL COMMENT '参与者 A（约定为较小的用户 ID）',
    user_b_id BIGINT NOT NULL COMMENT '参与者 B（约定为较大的用户 ID）',
    last_message_id BIGINT NULL COMMENT '最后一条消息 ID',
    last_message_at DATETIME NULL COMMENT '最后消息时间（列表排序）',
    last_message_preview VARCHAR(120) NOT NULL DEFAULT '' COMMENT '最后消息摘要（60 字以内，删除后置为占位文案）',
    last_message_sender_id BIGINT NULL COMMENT '最后一条共享消息的发送者 ID',
    last_message_status VARCHAR(16) NULL COMMENT '最后一条共享消息状态：NORMAL / RECALLED / DELETED',
    a_override_last_message_id BIGINT NULL COMMENT 'A 侧局部覆写末条消息 ID（0 表示 A 侧无可见消息）',
    a_override_last_message_at DATETIME NULL COMMENT 'A 侧局部覆写末条时间（用于排序回退）',
    a_override_last_message_preview VARCHAR(120) NULL COMMENT 'A 侧局部覆写末条预览',
    b_override_last_message_id BIGINT NULL COMMENT 'B 侧局部覆写末条消息 ID（0 表示 B 侧无可见消息）',
    b_override_last_message_at DATETIME NULL COMMENT 'B 侧局部覆写末条时间',
    b_override_last_message_preview VARCHAR(120) NULL COMMENT 'B 侧局部覆写末条预览',
    a_unread INT NOT NULL DEFAULT 0 COMMENT 'A 侧未读数',
    b_unread INT NOT NULL DEFAULT 0 COMMENT 'B 侧未读数',
    a_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'A 侧隐藏会话：0 否 / 1 是',
    b_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'B 侧隐藏会话：0 否 / 1 是',
    a_cleared_before_id BIGINT NULL COMMENT 'A 侧清屏水位（<= 该 ID 的消息对 A 不可见）',
    b_cleared_before_id BIGINT NULL COMMENT 'B 侧清屏水位（<= 该 ID 的消息对 B 不可见）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pair (user_a_id, user_b_id),
    KEY idx_a_time (user_a_id, last_message_at),
    KEY idx_b_time (user_b_id, last_message_at),
    INDEX idx_a_visible_time (user_a_id, a_hidden, last_message_at, id),
    INDEX idx_b_visible_time (user_b_id, b_hidden, last_message_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='一对一私信会话';

-- -------------------------------------------------------------
-- t_message
-- 索引说明：
--   idx_conversation_id：会话内按 ID 倒序游标分页
--   idx_receiver_read：未读对账
CREATE TABLE t_message
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    conversation_id BIGINT NOT NULL COMMENT '会话 ID',
    sender_id BIGINT NOT NULL COMMENT '发送者',
    receiver_id BIGINT NOT NULL COMMENT '接收者',
    content VARCHAR(1000) NOT NULL COMMENT '纯文本内容（trim 后 1-1000 字）',
    is_read TINYINT NOT NULL DEFAULT 0 COMMENT '接收者是否已读：0 否 / 1 是',
    read_at DATETIME NULL COMMENT '读取时间',
    recalled_at DATETIME NULL COMMENT '发送者撤回时间',
    status VARCHAR(16) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / RECALLED（发送者撤回） / DELETED（管理员删除）',
    deleted_by_sender TINYINT NOT NULL DEFAULT 0 COMMENT '发送者单向删除：0 否 / 1 是',
    deleted_by_receiver TINYINT NOT NULL DEFAULT 0 COMMENT '接收者单向删除：0 否 / 1 是',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
    PRIMARY KEY (id),
    KEY idx_conversation_id (conversation_id, id),
    KEY idx_receiver_read (receiver_id, is_read)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='私信消息';

-- -------------------------------------------------------------
-- t_notification_preference
-- 索引说明：
--   uk_user：每人至多一行；无行视为全部开启
CREATE TABLE t_notification_preference
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    mention_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '@提醒：1 开 / 0 关',
    comment_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '评论与回复：1 开 / 0 关',
    interaction_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '点赞与收藏：1 开 / 0 关',
    follow_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '关注：1 开 / 0 关',
    qa_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '问答（被回答 / 被采纳）：1 开 / 0 关',
    badge_enabled TINYINT NOT NULL DEFAULT 1 COMMENT '徽章：1 开 / 0 关',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知偏好';

-- -------------------------------------------------------------
-- t_notification_digest_setting
-- 索引说明：
--   uk_user_notification_digest_setting：每人至多一行；无行视为关闭
--   idx_due：调度器按小时查到期用户
CREATE TABLE t_notification_digest_setting
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    enabled TINYINT NOT NULL DEFAULT 0 COMMENT '是否开启摘要：1 开 / 0 关（无行 = 关闭）',
    frequency VARCHAR(8) NOT NULL DEFAULT 'DAILY' COMMENT 'DAILY / WEEKLY',
    delivery_hour TINYINT NOT NULL DEFAULT 9 COMMENT '生成小时（0-23，Asia/Shanghai）',
    delivery_day_of_week TINYINT NOT NULL DEFAULT 1 COMMENT '每周生成日：1 周一 … 7 周日（仅 WEEKLY 使用）',
    last_generated_at DATETIME NULL COMMENT '最近一次调度生成时间（手动生成不更新）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_notification_digest_setting (user_id),
    KEY idx_due (enabled, delivery_hour, frequency)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要设置';

-- -------------------------------------------------------------
-- t_notification_digest
-- 索引说明：
--   uk_user_period：同一用户同一小时最多一份摘要
CREATE TABLE t_notification_digest
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '接收者用户 ID',
    frequency VARCHAR(8) NOT NULL COMMENT 'DAILY / WEEKLY（生成时的频率快照）',
    period_start DATETIME NOT NULL COMMENT '统计窗口开始（含）',
    period_end DATETIME NOT NULL COMMENT '统计窗口结束（不含；截断到小时）',
    notification_count INT NOT NULL COMMENT '窗口内未读通知数',
    actor_count INT NOT NULL COMMENT '窗口内不同触发者数（actor 为空的系统通知不计）',
    group_count INT NOT NULL COMMENT '摘要分组数（≤12）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '生成时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_period (user_id, period_end)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要头';

-- -------------------------------------------------------------
-- t_notification_digest_item
-- 索引说明：
--   uk_digest_group：同一摘要同一分组只有一行
CREATE TABLE t_notification_digest_item
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    digest_id BIGINT NOT NULL COMMENT '摘要 ID',
    group_key VARCHAR(16) NOT NULL COMMENT 'COMMENT / INTERACTION / QA / FOLLOW / MENTION / BADGE / REVIEW / MODERATION / PUNISHMENT / REPORT / SYSTEM / OTHER',
    item_count INT NOT NULL COMMENT '该分组未读通知数',
    actor_id BIGINT NULL COMMENT '最近一条未读通知的触发者（系统通知为 NULL）',
    sample_content VARCHAR(255) NOT NULL COMMENT '最近一条未读通知的文案快照',
    post_id BIGINT NULL COMMENT '最近一条未读通知的跳转帖子 ID',
    comment_id BIGINT NULL COMMENT '最近一条未读通知的定位评论 ID',
    question_id BIGINT NULL COMMENT '最近一条未读通知的跳转问题 ID',
    answer_id BIGINT NULL COMMENT '最近一条未读通知的定位回答 ID',
    answer_comment_id BIGINT NULL COMMENT '最新样本通知的回答评论 ID',
    question_comment_id BIGINT NULL COMMENT '最新样本通知的问题评论 ID',
    latest_at DATETIME NOT NULL COMMENT '该分组最近一条未读通知时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_digest_group (digest_id, group_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要分组快照';

-- -------------------------------------------------------------
-- t_notification_digest_schedule
CREATE TABLE t_notification_digest_schedule
(
    id TINYINT NOT NULL COMMENT '单行调度状态，固定为 1',
    period DATETIME NULL COMMENT '当前调度小时槽位',
    last_user_id BIGINT NOT NULL DEFAULT 0 COMMENT '已处理的最后一个用户 ID',
    status VARCHAR(16) NOT NULL DEFAULT 'IDLE' COMMENT 'IDLE / RUNNING / DONE',
    lease_owner VARCHAR(128) NULL COMMENT '当前租约持有者',
    lease_until DATETIME NULL COMMENT '租约到期时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_status_lease (status, lease_until)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要单行调度状态';

-- -------------------------------------------------------------
-- t_event_inbox（本服务独立副本：拆库后不再共享物理表）
CREATE TABLE t_event_inbox
(
    consumer VARCHAR(32) NOT NULL COMMENT '消费服务/消费者标识',
    event_id CHAR(36) NOT NULL COMMENT '已处理事件 ID',
    received_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (consumer, event_id),
    KEY idx_event_inbox_received (received_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='消费端事件幂等表';

-- 种子数据：t_notification_digest_schedule
INSERT INTO t_notification_digest_schedule (id, period, last_user_id, status, lease_owner, lease_until) VALUES (1, NULL, 0, 'IDLE', NULL, NULL);
