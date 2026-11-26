-- =============================================================
-- V6：先审后发（PENDING 状态机）+ 公告 + 板块停用开关
-- 约定与 V1–V5 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT 雪花 ID；
--       utf8mb4_0900_ai_ci；DATETIME 默认值由数据库维护；InnoDB。
-- 只增不改：V1–V5 已执行脚本不动，本脚本只做「加列 + 改注释 + 加索引 + 加表」。
-- 历史数据无需回填：status 的新值（PENDING / REJECTED）由应用写入，
--       历史行保持原值即可；review_note / reviewed_at 默认 NULL 即正确值；
--       t_board.is_active 默认 1 让存量板块保持可见。
-- 本脚本不写入任何管理员账号或演示公告。
-- =============================================================

-- -------------------------------------------------------------
-- 1) 帖子：审核字段
--    状态机 DRAFT → PENDING → PUBLISHED；PENDING → REJECTED；
--    REJECTED 编辑后重新判定。AFTER 依赖前一条已生效，必须逐条执行。
-- -------------------------------------------------------------
ALTER TABLE t_post
    ADD COLUMN review_note VARCHAR(255) NULL COMMENT '审核未通过原因（作者可见）；通过时清空' AFTER is_locked;

ALTER TABLE t_post
    ADD COLUMN reviewed_at DATETIME NULL COMMENT '最近一次审核时间' AFTER review_note;

ALTER TABLE t_post
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        COMMENT 'DRAFT / PENDING(待审核) / REJECTED(未通过) / PUBLISHED / HIDDEN';

ALTER TABLE t_post
    ADD KEY idx_status_created (status, created_at) COMMENT '待审队列：先提交先审';

-- -------------------------------------------------------------
-- 2) 问题：审核字段（问题无草稿，创建即 PENDING 或 PUBLISHED）
-- -------------------------------------------------------------
ALTER TABLE t_question
    ADD COLUMN review_note VARCHAR(255) NULL COMMENT '审核未通过原因（作者可见）；通过时清空' AFTER is_locked;

ALTER TABLE t_question
    ADD COLUMN reviewed_at DATETIME NULL COMMENT '最近一次审核时间' AFTER review_note;

ALTER TABLE t_question
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED'
        COMMENT 'PENDING(待审核) / PUBLISHED / REJECTED(未通过) / HIDDEN';

-- 待审队列索引沿用 V4 已建的 idx_status_created (status, created_at)，本脚本不再重复创建
-- （MySQL 索引名表内唯一，重复创建会报 1061 Duplicate key name）。

-- -------------------------------------------------------------
-- 3) 回答：审核字段
-- -------------------------------------------------------------
ALTER TABLE t_answer
    ADD COLUMN review_note VARCHAR(255) NULL COMMENT '审核未通过原因（作者可见）；通过时清空' AFTER status;

ALTER TABLE t_answer
    ADD COLUMN reviewed_at DATETIME NULL COMMENT '最近一次审核时间' AFTER review_note;

ALTER TABLE t_answer
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED'
        COMMENT 'PENDING(待审核) / PUBLISHED / REJECTED(未通过) / HIDDEN';

ALTER TABLE t_answer
    ADD KEY idx_status_created (status, created_at) COMMENT '待审队列：先提交先审';

-- -------------------------------------------------------------
-- 4) 板块：停用开关（只停用不删除：前台不可见、新内容不可选，既有内容仍可访问）
-- -------------------------------------------------------------
ALTER TABLE t_board
    ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1
        COMMENT '1 启用 / 0 停用：前台不可见、新内容不可选，既有内容仍可访问' AFTER sort_order;

-- -------------------------------------------------------------
-- 5) 站内公告
--    正文只存 Markdown 原文（渲染与消毒在前端）；summary 由服务端从 Markdown
--    生成（列表 / 横幅不读正文大字段）。状态机 DRAFT → PUBLISHED → ARCHIVED → PUBLISHED。
-- -------------------------------------------------------------
CREATE TABLE t_announcement
(
    id           BIGINT       NOT NULL COMMENT '雪花 ID',
    title        VARCHAR(120) NOT NULL COMMENT '标题',
    summary      VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成（复用 MarkdownSummary）',
    content_md   MEDIUMTEXT   NOT NULL COMMENT 'Markdown 原文（不存 HTML）',
    level        VARCHAR(16)  NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / IMPORTANT（前台横幅强调）',
    status       VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / PUBLISHED / ARCHIVED',
    is_pinned    TINYINT      NOT NULL DEFAULT 0 COMMENT '1 时优先展示（横幅与列表首位）',
    published_at DATETIME     NULL COMMENT '发布时间；草稿为 NULL，归档保留原值',
    created_by   BIGINT       NOT NULL COMMENT '创建人（ADMIN）用户 ID',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_status_pinned_time (status, is_pinned, published_at) COMMENT '公开列表与横幅',
    KEY idx_created_by (created_by)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='站内公告';
