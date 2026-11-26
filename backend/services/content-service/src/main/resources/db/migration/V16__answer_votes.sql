-- =============================================================
-- 第十七轮（README）：回答投票与排序
-- 1) t_answer 加赞同 / 反对计数（无历史数据，DEFAULT 0 即正确值，无需回填）
-- 2) t_answer_vote：一人一票（value 1/-1），镜像 t_post_like——
--    物理删除、无 deleted 列、uk(answer_id, user_id)
-- =============================================================

ALTER TABLE t_answer
    ADD COLUMN upvote_count   INT NOT NULL DEFAULT 0 COMMENT '赞同数（第十七轮新增）' AFTER is_accepted,
    ADD COLUMN downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第十七轮新增）' AFTER upvote_count;

CREATE TABLE t_answer_vote
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    answer_id  BIGINT   NOT NULL COMMENT '回答 ID',
    user_id    BIGINT   NOT NULL COMMENT '投票用户 ID',
    value      TINYINT  NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_answer_user (answer_id, user_id),
    KEY idx_user (user_id) COMMENT '我投票过的（预留）'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答投票';
