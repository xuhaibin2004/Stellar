-- 每日创作配额（V32）：用数据库条件更新保证多实例并发不超限。
-- 三类评论共用 COMMENT 一行，避免各表单独统计导致 3 倍限额。

CREATE TABLE t_content_daily_quota
(
    user_id    BIGINT      NOT NULL COMMENT '作者用户 ID',
    quota_date DATE        NOT NULL COMMENT '配额日期',
    quota_type VARCHAR(16) NOT NULL COMMENT 'POST / QUESTION / ANSWER / COMMENT',
    used       INT         NOT NULL DEFAULT 0 COMMENT '当日已提交次数',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (user_id, quota_date, quota_type),
    KEY idx_quota_date (quota_date)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='每日创作配额';

-- 回填当日已有内容，避免上线当天用户重新获得一份配额。
INSERT INTO t_content_daily_quota (user_id, quota_date, quota_type, used)
SELECT user_id, CURRENT_DATE, quota_type, SUM(cnt)
FROM (
    SELECT author_id AS user_id, 'POST' AS quota_type, COUNT(*) AS cnt
    FROM t_post
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id AS user_id, 'QUESTION' AS quota_type, COUNT(*) AS cnt
    FROM t_question
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id AS user_id, 'ANSWER' AS quota_type, COUNT(*) AS cnt
    FROM t_answer
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id AS user_id, 'COMMENT' AS quota_type, COUNT(*) AS cnt
    FROM t_comment
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id AS user_id, 'COMMENT' AS quota_type, COUNT(*) AS cnt
    FROM t_question_comment
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id AS user_id, 'COMMENT' AS quota_type, COUNT(*) AS cnt
    FROM t_answer_comment
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
) x
GROUP BY user_id, quota_type
ON DUPLICATE KEY UPDATE used = GREATEST(used, VALUES(used));
