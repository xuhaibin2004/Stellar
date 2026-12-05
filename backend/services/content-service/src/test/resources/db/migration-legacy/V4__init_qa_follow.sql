-- =============================================================
-- V4：问答域 + 关注/粉丝初始化
-- 约定与 V1–V3 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT 雪花 ID；
--       utf8mb4_0900_ai_ci；DATETIME 默认值由数据库维护；InnoDB。
-- 只增不改：V1/V2/V3 已执行脚本不动，本脚本只做「加列 + 加表」。
-- 历史数据无需回填：此前没有问答与关注，新增计数列默认 0 即为正确值。
-- =============================================================

-- -------------------------------------------------------------
-- 1) 用户统计（本轮起维护）
--    分三条 ALTER，避免对同一表连续加列时的顺序歧义（AFTER 依赖前一条已生效）。
--    answer_count 为 V1 既有列，本轮起由问答域真实维护（此前恒 0）。
-- -------------------------------------------------------------
ALTER TABLE t_user
    ADD COLUMN question_count INT NOT NULL DEFAULT 0 COMMENT '提问数（提问 +1 / 删除问题 -1）' AFTER answer_count;

ALTER TABLE t_user
    ADD COLUMN follower_count INT NOT NULL DEFAULT 0 COMMENT '粉丝数（被关注 +1 / 取消关注 -1）' AFTER question_count;

ALTER TABLE t_user
    ADD COLUMN following_count INT NOT NULL DEFAULT 0 COMMENT '关注数（关注 +1 / 取消关注 -1，上限 500）' AFTER follower_count;

-- -------------------------------------------------------------
-- 2) 板块 / 标签的问答计数
--    与 post_count 分开维护，避免「帖子 + 问题」两种内容混算；
--    热门标签排序取 post_count + question_count（口径变化见 TagService.listHot 注释）。
-- -------------------------------------------------------------
ALTER TABLE t_board
    ADD COLUMN question_count INT NOT NULL DEFAULT 0 COMMENT '已发布问题数（提问 +1 / 删除问题 -1）' AFTER post_count;

ALTER TABLE t_tag
    ADD COLUMN question_count INT NOT NULL DEFAULT 0 COMMENT '关联已发布问题数（提问 +1 / 删除问题 -1）' AFTER post_count;

-- -------------------------------------------------------------
-- 3) 通知：问答跳转字段
--    同样拆成两条 ALTER；type 注释更新为「本轮启用」的完整集合。
-- -------------------------------------------------------------
ALTER TABLE t_notification
    ADD COLUMN question_id BIGINT NULL COMMENT '跳转用问题 ID（问答通知）' AFTER comment_id;

ALTER TABLE t_notification
    ADD COLUMN answer_id BIGINT NULL COMMENT '跳转定位用回答 ID（回答 / 采纳通知）' AFTER question_id;

ALTER TABLE t_notification
    MODIFY COLUMN type VARCHAR(24) NOT NULL
        COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / SYSTEM';

-- -------------------------------------------------------------
-- 4) 问题（独立表，不复用 t_post；板块与标签复用 content 模块）
--    accepted_answer_id 非空即「已解决」，与 t_answer.is_accepted 同事务维护。
--    status 的 HIDDEN 仅预留（治理轮启用），公开查询必须显式带 status='PUBLISHED'。
--    hot_score 权重：浏览 1 / 回答 20 / 采纳 50（无时间衰减）。
-- -------------------------------------------------------------
CREATE TABLE t_question
(
    id                 BIGINT       NOT NULL COMMENT '雪花 ID',
    author_id          BIGINT       NOT NULL COMMENT '提问者用户 ID',
    board_id           BIGINT       NOT NULL COMMENT '所属板块 ID（复用 t_board）',
    title              VARCHAR(120) NOT NULL COMMENT '标题，5-120 字符',
    summary            VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成',
    content_md         MEDIUMTEXT   NOT NULL COMMENT 'Markdown 原文（不存 HTML）',
    status             VARCHAR(16)  NOT NULL DEFAULT 'PUBLISHED' COMMENT 'PUBLISHED / HIDDEN（HIDDEN 仅预留，治理轮启用）',
    accepted_answer_id BIGINT       NULL COMMENT '采纳的回答 ID；非空即已解决',
    answer_count       INT          NOT NULL DEFAULT 0 COMMENT '未删除回答数（回答 +1 / 删除回答 -1）',
    view_count         INT          NOT NULL DEFAULT 0 COMMENT '浏览数（按「问题 + 查看者 + 自然日」去重）',
    hot_score          INT          NOT NULL DEFAULT 0 COMMENT '热度分：浏览+1、回答+20、采纳+50（无时间衰减）',
    last_edited_at     DATETIME     NULL COMMENT '发布后编辑时间（从未编辑为 NULL）',
    created_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted            TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_board_created (board_id, status, created_at) COMMENT '板块内问题列表',
    KEY idx_author_created (author_id, created_at) COMMENT '某人的问题 / 关注流',
    KEY idx_status_created (status, created_at) COMMENT '全站最新问题',
    KEY idx_status_hot (status, hot_score) COMMENT '全站热门问题',
    KEY idx_status_answer (status, answer_count) COMMENT '未回答 / 已回答筛选'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题';

-- -------------------------------------------------------------
-- 5) 回答
--    不做 UNIQUE(question_id, is_accepted)：MySQL 无部分唯一索引，多个 0 会互相冲突。
--    采纳唯一性由应用在事务内同时更新 t_question.accepted_answer_id 与两条回答的 is_accepted 保证。
-- -------------------------------------------------------------
CREATE TABLE t_answer
(
    id             BIGINT     NOT NULL COMMENT '雪花 ID',
    question_id    BIGINT     NOT NULL COMMENT '所属问题 ID',
    author_id      BIGINT     NOT NULL COMMENT '回答者用户 ID',
    content_md     MEDIUMTEXT NOT NULL COMMENT 'Markdown 原文（不存 HTML）',
    status         VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED' COMMENT 'PUBLISHED / HIDDEN（HIDDEN 仅预留）',
    is_accepted    TINYINT    NOT NULL DEFAULT 0 COMMENT '是否被采纳：0 否 / 1 是',
    last_edited_at DATETIME   NULL COMMENT '发布后编辑时间',
    created_at     DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at     DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        TINYINT    NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_question_created (question_id, created_at) COMMENT '问题下回答分页',
    KEY idx_author_created (author_id, created_at) COMMENT '某人的回答 / 删除问题时按作者分组',
    KEY idx_question_accepted (question_id, is_accepted) COMMENT '采纳置顶排序'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答';

-- -------------------------------------------------------------
-- 6) 问题-标签关联（标签复用 t_tag；编辑问题时全量覆盖：先删后插）
-- -------------------------------------------------------------
CREATE TABLE t_question_tag
(
    id          BIGINT   NOT NULL COMMENT '雪花 ID',
    question_id BIGINT   NOT NULL COMMENT '问题 ID',
    tag_id      BIGINT   NOT NULL COMMENT '标签 ID（复用 t_tag）',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_question_tag (question_id, tag_id),
    KEY idx_tag (tag_id) COMMENT '按标签筛选问题'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题标签关联';

-- -------------------------------------------------------------
-- 7) 关注关系
--    唯一键是幂等的最后一道防线（并发双请求不重复计数）；
--    取消关注为物理删除，便于再次关注；禁止关注自己由应用层校验。
-- -------------------------------------------------------------
CREATE TABLE t_user_follow
(
    id          BIGINT   NOT NULL COMMENT '雪花 ID',
    follower_id BIGINT   NOT NULL COMMENT '关注者用户 ID',
    followee_id BIGINT   NOT NULL COMMENT '被关注者用户 ID',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间（列表按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_follow (follower_id, followee_id),
    KEY idx_followee (followee_id, created_at) COMMENT '粉丝列表',
    KEY idx_follower (follower_id, created_at) COMMENT '关注列表'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户关注关系';

-- -------------------------------------------------------------
-- 8) 问题浏览去重（与 t_post_view_daily 同构，但独立建表：语义清晰优先）
--    viewer_key：登录用户 u:{userId}；游客 g:{sha256(ip) 十六进制小写}
--    uk 冲突即「当天已看过」，不计数；不做定期清理（idx_date 为后续清理预留）。
-- -------------------------------------------------------------
CREATE TABLE t_question_view_daily
(
    id          BIGINT      NOT NULL COMMENT '雪花 ID',
    question_id BIGINT      NOT NULL COMMENT '问题 ID',
    viewer_key  VARCHAR(80) NOT NULL COMMENT '查看者标识：u:{userId} 或 g:{sha256(ip)}',
    view_date   DATE        NOT NULL COMMENT '服务器时区（Asia/Shanghai）自然日',
    created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_question_viewer_date (question_id, viewer_key, view_date),
    KEY idx_date (view_date) COMMENT '为后续清理任务预留'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题按日浏览去重';
