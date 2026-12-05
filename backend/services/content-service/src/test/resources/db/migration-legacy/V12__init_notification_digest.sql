-- =============================================================
-- V12：通知摘要（每日 / 每周站内简报）
-- 只增不改：V1–V11 不动；本脚本新建 3 张表 + 给 t_notification 加 1 列 / 改 type 注释。
-- 不写任何演示用户 / 设置 / 摘要数据。
-- =============================================================

-- 1) 摘要设置（每人至多一行；无行 = 未开启）
--    与 V9 的 t_notification_preference 刻意相反：
--    通知偏好「无行 = 六项全开」，摘要「无行 = 关闭」，因为摘要是新增的额外消息。
CREATE TABLE t_notification_digest_setting
(
    id                   BIGINT     NOT NULL COMMENT '雪花 ID',
    user_id              BIGINT     NOT NULL COMMENT '用户 ID',
    enabled              TINYINT    NOT NULL DEFAULT 0 COMMENT '是否开启摘要：1 开 / 0 关（无行 = 关闭）',
    frequency            VARCHAR(8) NOT NULL DEFAULT 'DAILY' COMMENT 'DAILY / WEEKLY',
    delivery_hour        TINYINT    NOT NULL DEFAULT 9 COMMENT '生成小时（0-23，Asia/Shanghai）',
    delivery_day_of_week TINYINT    NOT NULL DEFAULT 1 COMMENT '每周生成日：1 周一 … 7 周日（仅 WEEKLY 使用）',
    last_generated_at    DATETIME   NULL COMMENT '最近一次调度生成时间（手动生成不更新）',
    created_at           DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at           DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user (user_id) COMMENT '每人至多一行；无行视为关闭',
    KEY idx_due (enabled, delivery_hour, frequency) COMMENT '调度器按小时查到期用户'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要设置';

-- 2) 摘要头（一份摘要一行；uk_user_period 保证同一用户同一小时最多一份）
CREATE TABLE t_notification_digest
(
    id                 BIGINT     NOT NULL COMMENT '雪花 ID',
    user_id            BIGINT     NOT NULL COMMENT '接收者用户 ID',
    frequency          VARCHAR(8) NOT NULL COMMENT 'DAILY / WEEKLY（生成时的频率快照）',
    period_start       DATETIME   NOT NULL COMMENT '统计窗口开始（含）',
    period_end         DATETIME   NOT NULL COMMENT '统计窗口结束（不含；截断到小时）',
    notification_count INT        NOT NULL COMMENT '窗口内未读通知数',
    actor_count        INT        NOT NULL COMMENT '窗口内不同触发者数（actor 为空的系统通知不计）',
    group_count        INT        NOT NULL COMMENT '摘要分组数（≤12）',
    created_at         DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '生成时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_period (user_id, period_end) COMMENT '同一用户同一小时最多一份摘要'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要头';

-- 3) 摘要分组快照（一份摘要最多 12 行；样本 / 目标列取该组最近一条通知）
CREATE TABLE t_notification_digest_item
(
    id             BIGINT       NOT NULL COMMENT '雪花 ID',
    digest_id      BIGINT       NOT NULL COMMENT '摘要 ID',
    group_key      VARCHAR(16)  NOT NULL COMMENT 'COMMENT / INTERACTION / QA / FOLLOW / MENTION / BADGE / REVIEW / MODERATION / PUNISHMENT / REPORT / SYSTEM / OTHER',
    item_count     INT          NOT NULL COMMENT '该分组未读通知数',
    actor_id       BIGINT       NULL COMMENT '最近一条未读通知的触发者（系统通知为 NULL）',
    sample_content VARCHAR(255) NOT NULL COMMENT '最近一条未读通知的文案快照',
    post_id        BIGINT       NULL COMMENT '最近一条未读通知的跳转帖子 ID',
    comment_id     BIGINT       NULL COMMENT '最近一条未读通知的定位评论 ID',
    question_id    BIGINT       NULL COMMENT '最近一条未读通知的跳转问题 ID',
    answer_id      BIGINT       NULL COMMENT '最近一条未读通知的定位回答 ID',
    latest_at      DATETIME     NOT NULL COMMENT '该分组最近一条未读通知时间',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_digest_group (digest_id, group_key) COMMENT '同一摘要同一分组只有一行'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要分组快照';

-- 4) 摘要通知的跳转列（只加列，不动既有列 / 索引；没有按 digest_id 反查通知的查询，不加索引）
ALTER TABLE t_notification
    ADD COLUMN digest_id BIGINT NULL COMMENT '摘要通知关联的摘要 ID（仅 DIGEST 类型）' AFTER answer_id;

-- 5) 类型注释追加 DIGEST（VARCHAR(24) 足够，DIGEST 6 字符；列宽与既有数据不变）
ALTER TABLE t_notification
    MODIFY COLUMN type VARCHAR(24) NOT NULL
        COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / REPORT_RESULT / CONTENT_MODERATED / ACCOUNT_PUNISHED / CONTENT_REVIEWED / BADGE_EARNED / MENTION / DIGEST / SYSTEM';
