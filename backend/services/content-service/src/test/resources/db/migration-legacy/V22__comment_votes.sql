-- =============================================================
-- 第二十三轮（README）：问题评论与帖子评论投票推广
-- 1) t_question_comment / t_comment 各加赞同 / 反对计数（无历史数据，DEFAULT 0 即正确值，无需回填）
-- 2) t_question_comment_vote / t_comment_vote：一人一票（value 1/-1），镜像 t_answer_comment_vote——
--    物理删除、无 deleted 列；三类评论不共用一张多态投票表（评估结论，取舍 268）
-- =============================================================

ALTER TABLE t_question_comment
    ADD COLUMN upvote_count   INT NOT NULL DEFAULT 0 COMMENT '赞同数（第二十三轮新增）' AFTER content,
    ADD COLUMN downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第二十三轮新增）' AFTER upvote_count;

ALTER TABLE t_comment
    ADD COLUMN upvote_count   INT NOT NULL DEFAULT 0 COMMENT '赞同数（第二十三轮新增）' AFTER content,
    ADD COLUMN downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第二十三轮新增）' AFTER upvote_count;

CREATE TABLE t_question_comment_vote
(
    id                  BIGINT   NOT NULL COMMENT '雪花 ID',
    question_comment_id BIGINT   NOT NULL COMMENT '问题评论 ID',
    user_id             BIGINT   NOT NULL COMMENT '投票用户 ID',
    value               TINYINT  NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_question_comment_user (question_comment_id, user_id),
    KEY idx_user (user_id) COMMENT '我投票过的（预留）'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题评论投票';

CREATE TABLE t_comment_vote
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    comment_id BIGINT   NOT NULL COMMENT '帖子评论 ID',
    user_id    BIGINT   NOT NULL COMMENT '投票用户 ID',
    value      TINYINT  NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_comment_user (comment_id, user_id),
    KEY idx_user (user_id) COMMENT '我投票过的（预留）'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子评论投票';
