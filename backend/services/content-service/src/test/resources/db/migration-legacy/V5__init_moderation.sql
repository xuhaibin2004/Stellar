-- =============================================================
-- V5：治理域（举报 / 审核 / 内容处置 / 处罚 / 审计）初始化
-- 约定与 V1–V4 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT 雪花 ID；
--       utf8mb4_0900_ai_ci；DATETIME 默认值由数据库维护；InnoDB。
-- 只增不改：V1–V4 已执行脚本不动，本脚本只做「加列 + 改注释 + 加表」。
-- 历史数据无需回填：标志列默认 0、处罚时间列默认 NULL 即为正确值。
-- 本脚本不写入任何管理员账号：角色提升由运维用 SQL 手工执行（见 README）。
-- =============================================================

-- -------------------------------------------------------------
-- 1) 帖子：锁定（is_pinned / is_featured 为 V2 既有列，本轮启用操作入口）
--    锁定后禁止新评论，已有评论保留。
-- -------------------------------------------------------------
ALTER TABLE t_post
    ADD COLUMN is_locked TINYINT NOT NULL DEFAULT 0 COMMENT '锁定后禁止新评论：0 否 / 1 是' AFTER is_featured;

-- -------------------------------------------------------------
-- 2) 问题：置顶 / 加精 / 锁定
--    分三条 ALTER，避免同表连续加列时的顺序歧义（AFTER 依赖前一条已生效）。
--    锁定后禁止新回答，已有回答保留。
-- -------------------------------------------------------------
ALTER TABLE t_question
    ADD COLUMN is_pinned TINYINT NOT NULL DEFAULT 0 COMMENT '置顶：0 否 / 1 是（列表排序首位）' AFTER accepted_answer_id;

ALTER TABLE t_question
    ADD COLUMN is_featured TINYINT NOT NULL DEFAULT 0 COMMENT '加精：0 否 / 1 是' AFTER is_pinned;

ALTER TABLE t_question
    ADD COLUMN is_locked TINYINT NOT NULL DEFAULT 0 COMMENT '锁定后禁止新回答：0 否 / 1 是' AFTER is_featured;

-- 回答数口径变更：由「未删除回答数」改为「可见回答数（PUBLISHED 且未删除）」。
-- 隐藏回答 -1 / 恢复 +1，删除问题级联时只按可见数扣减问题侧计数。
ALTER TABLE t_question
    MODIFY COLUMN answer_count INT NOT NULL DEFAULT 0
        COMMENT '可见回答数（PUBLISHED 且未删除）：写回答 +1 / 隐藏或公开态删除 -1';

-- -------------------------------------------------------------
-- 3) 用户：处罚信息
--    banned_until 为 NULL 且 status=BANNED 表示永久封禁；
--    muted_until 为 NULL 表示未禁言。到期由应用惰性解除（无定时任务）。
-- -------------------------------------------------------------
ALTER TABLE t_user
    ADD COLUMN banned_until DATETIME NULL COMMENT '封禁到期时间；NULL 且 status=BANNED 表示永久' AFTER status;

ALTER TABLE t_user
    ADD COLUMN muted_until DATETIME NULL COMMENT '禁言到期时间；NULL 表示未禁言' AFTER banned_until;

ALTER TABLE t_user
    ADD COLUMN punish_reason VARCHAR(255) NULL COMMENT '最近一次处罚原因' AFTER muted_until;

-- -------------------------------------------------------------
-- 4) 通知：类型注释扩展为含三类治理通知（列宽 VARCHAR(24) 足够，最长 CONTENT_MODERATED 17 字符）
--    治理通知复用既有 postId / commentId / questionId / answerId 做跳转，不加新列。
-- -------------------------------------------------------------
ALTER TABLE t_notification
    MODIFY COLUMN type VARCHAR(24) NOT NULL
        COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / REPORT_RESULT / CONTENT_MODERATED / ACCOUNT_PUNISHED / SYSTEM';

-- -------------------------------------------------------------
-- 5) 举报工单
--    不建唯一键：MySQL 无部分唯一索引，无法只对 status='PENDING' 唯一，
--    「同一用户对同一目标只有一条待处理举报」由应用层预检查保证（并发窗口写进已知取舍）。
--    target_title / target_author_id / context_id 是提交时快照，目标被删后仍可回溯。
-- -------------------------------------------------------------
CREATE TABLE t_report
(
    id               BIGINT       NOT NULL COMMENT '雪花 ID',
    reporter_id      BIGINT       NOT NULL COMMENT '举报人用户 ID',
    target_type      VARCHAR(16)  NOT NULL COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER',
    target_id        BIGINT       NOT NULL COMMENT '目标 ID',
    context_id       BIGINT       NULL COMMENT '跳转父内容：评论→帖子 ID；回答→问题 ID；其余 NULL',
    target_author_id BIGINT       NULL COMMENT '目标作者 / 被举报用户 ID（快照）',
    target_title     VARCHAR(200) NULL COMMENT '目标摘要快照：标题 / 评论与回答前 80 字 / 用户昵称',
    reason           VARCHAR(24)  NOT NULL COMMENT 'SPAM / ADVERTISEMENT / ABUSE / PORNOGRAPHY / ILLEGAL / OTHER',
    description      VARCHAR(500) NULL COMMENT '举报补充说明（trim 后为空存 NULL）',
    status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / ACCEPTED / REJECTED',
    handled_by       BIGINT       NULL COMMENT '处理人用户 ID',
    handled_at       DATETIME     NULL COMMENT '处理时间',
    handle_note      VARCHAR(500) NULL COMMENT '处理备注',
    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_status_created (status, created_at) COMMENT '审核队列（先到先审）',
    KEY idx_target (target_type, target_id) COMMENT '同一目标的举报 / 待处理去重',
    KEY idx_reporter_created (reporter_id, created_at) COMMENT '我的举报',
    KEY idx_handled_by (handled_by) COMMENT '按处理人追溯'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='举报工单';

-- -------------------------------------------------------------
-- 6) 治理操作日志（只增不改、不提供删除接口，仅 ADMIN 可查）
--    与业务动作同一事务写入：写日志失败则动作回滚（严格审计优先）。
-- -------------------------------------------------------------
CREATE TABLE t_moderation_log
(
    id          BIGINT       NOT NULL COMMENT '雪花 ID',
    operator_id BIGINT       NOT NULL COMMENT '操作人用户 ID',
    action      VARCHAR(32)  NOT NULL COMMENT 'REPORT_RESOLVE / POST_* / QUESTION_* / ANSWER_* / COMMENT_DELETE / USER_*',
    target_type VARCHAR(16)  NOT NULL COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER / REPORT',
    target_id   BIGINT       NOT NULL COMMENT '目标 ID',
    detail      VARCHAR(500) NULL COMMENT '原因 / 备注 / 结果摘要',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
    PRIMARY KEY (id),
    KEY idx_operator_created (operator_id, created_at) COMMENT '按操作人筛选',
    KEY idx_created (created_at) COMMENT '时间倒序分页',
    KEY idx_target (target_type, target_id) COMMENT '按目标追溯处置历史'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='治理操作日志';