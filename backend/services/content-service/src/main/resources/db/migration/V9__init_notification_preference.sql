-- =============================================================
-- V9：通知偏好（@提醒与通知偏好轮次）
-- 只增不改：V1–V8 不动；本脚本只新建一张表 + 修改 t_notification.type 注释。
-- 无行 = 全部默认开启；GET 不建行，PUT 首次写入。
-- 治理与安全类通知（REPORT_RESULT / CONTENT_MODERATED / ACCOUNT_PUNISHED /
-- CONTENT_REVIEWED / SYSTEM）不受本表影响，始终投递。
-- 本脚本不写入任何演示用户 / 偏好行。
-- =============================================================

-- 1) 通知偏好（每人至多一行；无行视为六项全开）
CREATE TABLE t_notification_preference
(
    id                  BIGINT   NOT NULL COMMENT '雪花 ID',
    user_id             BIGINT   NOT NULL COMMENT '用户 ID',
    mention_enabled     TINYINT  NOT NULL DEFAULT 1 COMMENT '@提醒：1 开 / 0 关',
    comment_enabled     TINYINT  NOT NULL DEFAULT 1 COMMENT '评论与回复：1 开 / 0 关',
    interaction_enabled TINYINT  NOT NULL DEFAULT 1 COMMENT '点赞与收藏：1 开 / 0 关',
    follow_enabled      TINYINT  NOT NULL DEFAULT 1 COMMENT '关注：1 开 / 0 关',
    qa_enabled          TINYINT  NOT NULL DEFAULT 1 COMMENT '问答（被回答 / 被采纳）：1 开 / 0 关',
    badge_enabled       TINYINT  NOT NULL DEFAULT 1 COMMENT '徽章：1 开 / 0 关',
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user (user_id) COMMENT '每人至多一行；无行视为全部开启'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知偏好';

-- 2) t_notification.type 注释扩展（只改注释，不加列、不加宽）
ALTER TABLE t_notification
    MODIFY COLUMN type VARCHAR(24) NOT NULL
        COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / REPORT_RESULT / CONTENT_MODERATED / ACCOUNT_PUNISHED / CONTENT_REVIEWED / BADGE_EARNED / MENTION / SYSTEM';
