-- =============================================================
-- 第十八轮（README）：回答评论与讨论串
-- 1) t_answer 加评论计数（含回复；无历史数据，DEFAULT 0 即正确值）
-- 2) t_answer_comment：镜像 t_comment，两级评论 + 逻辑删除
-- 3) t_notification 加 answer_comment_id + 扩展 type 注释
-- =============================================================

ALTER TABLE t_answer
    ADD COLUMN comment_count INT NOT NULL DEFAULT 0
        COMMENT '评论数（含回复；顶级评论删除按 1+回复数 扣减）' AFTER downvote_count;

CREATE TABLE t_answer_comment
(
    id               BIGINT        NOT NULL COMMENT '雪花 ID',
    answer_id        BIGINT        NOT NULL COMMENT '所属回答 ID',
    author_id        BIGINT        NOT NULL COMMENT '评论作者 ID',
    root_id          BIGINT        NULL COMMENT '所属顶级评论 ID；顶级评论为 NULL',
    parent_id        BIGINT        NULL COMMENT '直接回复的评论 ID（顶级或回复）；顶级评论为 NULL',
    reply_to_user_id BIGINT        NULL COMMENT '被回复评论的作者 ID（冗余，用于「回复 @昵称」）',
    content          VARCHAR(1000) NOT NULL COMMENT '纯文本内容，不做 Markdown/HTML 解析',
    created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（暂无编辑功能，字段预留）',
    deleted          TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_answer_root (answer_id, root_id, created_at) COMMENT '回答评论列表（顶级分页）',
    KEY idx_root_created (root_id, created_at) COMMENT '某条顶级评论下的回复',
    KEY idx_author (author_id) COMMENT '按作者查询'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答评论（两级）';

ALTER TABLE t_notification
    ADD COLUMN answer_comment_id BIGINT NULL
        COMMENT '跳转定位用回答评论 ID（回答评论 / 回复通知）' AFTER answer_id;

ALTER TABLE t_notification
    MODIFY COLUMN type VARCHAR(24) NOT NULL
        COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / VOTE_ANSWER / ANSWER_COMMENT / REPLY_ANSWER_COMMENT / REPORT_RESULT / CONTENT_MODERATED / CONTENT_REVIEWED / ACCOUNT_PUNISHED / BADGE_EARNED / MENTION / DIGEST / SYSTEM';
