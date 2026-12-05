-- =============================================================
-- V2：内容域初始化（t_board / t_tag / t_post / t_post_tag）
-- 约定与 V1 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT（板块种子用固定小 ID 便于演示）；
--       utf8mb4_0900_ai_ci（排序规则本身不区分大小写，标签唯一键天然按大小写不敏感去重）；
--       逻辑删除 deleted 仅 t_post 需要（板块/标签/关联由应用维护，不删除）
-- =============================================================

-- 板块（本轮由种子数据提供 5 个，无后台管理入口；post_count 由应用在发布/删除时维护）
CREATE TABLE t_board
(
    id          BIGINT       NOT NULL COMMENT '固定小 ID（1-5），便于演示与外链',
    slug        VARCHAR(32)  NOT NULL COMMENT 'URL 标识，如 backend',
    name        VARCHAR(32)  NOT NULL COMMENT '展示名',
    description VARCHAR(255) NULL COMMENT '板块简介',
    sort_order  INT          NOT NULL DEFAULT 0 COMMENT '升序展示',
    post_count  INT          NOT NULL DEFAULT 0 COMMENT '已发布帖子数（发布 +1 / 删除 -1）',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_slug (slug)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='板块';

-- 标签（发帖时自由输入、自动创建；孤立标签 post_count=0 保留，不做清理）
CREATE TABLE t_tag
(
    id         BIGINT      NOT NULL COMMENT '雪花 ID',
    name       VARCHAR(20) NOT NULL COMMENT '标签名；utf8mb4_0900_ai_ci 下唯一键不区分大小写',
    post_count INT         NOT NULL DEFAULT 0 COMMENT '关联已发布帖子数（发布 +1 / 删除 -1）',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_name (name)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子标签';

-- 帖子（Markdown 只存原文，不存 HTML：渲染与消毒都在前端，避免两份存储不一致）
-- status 与 deleted 并存：MyBatis-Plus 逻辑删除自动带 deleted=0；
-- 公开查询（列表/搜索/详情）还必须显式带 status='PUBLISHED'，杜绝草稿泄漏
CREATE TABLE t_post
(
    id             BIGINT       NOT NULL COMMENT '雪花 ID',
    author_id      BIGINT       NOT NULL COMMENT '作者用户 ID',
    board_id       BIGINT       NOT NULL COMMENT '所属板块 ID',
    title          VARCHAR(120) NOT NULL DEFAULT '' COMMENT '标题；草稿可为空',
    summary        VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成',
    content_md     MEDIUMTEXT   NOT NULL COMMENT 'Markdown 原文',
    status         VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / PUBLISHED / HIDDEN / DELETED（HIDDEN、DELETED 本轮仅保留语义：删除由逻辑删除覆盖，HIDDEN 无操作入口）',
    view_count     INT          NOT NULL DEFAULT 0 COMMENT '浏览数（详情页原子自增，作者本人也计数）',
    comment_count  INT          NOT NULL DEFAULT 0 COMMENT '评论数（评论轮次启用，本轮恒 0）',
    like_count     INT          NOT NULL DEFAULT 0 COMMENT '点赞数（预留，本轮恒 0）',
    favorite_count INT          NOT NULL DEFAULT 0 COMMENT '收藏数（预留，本轮恒 0）',
    is_pinned      TINYINT      NOT NULL DEFAULT 0 COMMENT '置顶（版主操作预留，本轮无入口）',
    is_featured    TINYINT      NOT NULL DEFAULT 0 COMMENT '加精（版主操作预留，本轮无入口）',
    published_at   DATETIME     NULL COMMENT '首次发布时间（发布后不再变化）',
    last_edited_at DATETIME     NULL COMMENT '发布后每次内容修改更新',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_author_created (author_id, created_at) COMMENT '我的帖子',
    KEY idx_board_pub (board_id, status, published_at) COMMENT '板块列表',
    KEY idx_status_pub (status, published_at) COMMENT '首页列表/搜索',
    KEY idx_published_at (published_at) COMMENT '排序回退'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子';

-- 帖子-标签关联（更新帖子标签时全量覆盖：先删后插，同一事务）
CREATE TABLE t_post_tag
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    post_id    BIGINT   NOT NULL COMMENT '帖子 ID',
    tag_id     BIGINT   NOT NULL COMMENT '标签 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_tag (post_id, tag_id),
    KEY idx_tag (tag_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子-标签关联';

-- 板块种子数据（固定 ID 1-5，sort_order 按 10 递增；仅板块，帖子演示数据用接口/测试创建，不入迁移脚本）
INSERT INTO t_board (id, slug, name, description, sort_order)
VALUES (1, 'general', '综合讨论', '技术之外的闲聊与技术杂谈', 10),
       (2, 'backend', '后端开发', 'Java、Spring、数据库与架构', 20),
       (3, 'frontend', '前端开发', 'Vue、React、工程化与浏览器', 30),
       (4, 'algorithm', '算法与数据结构', '算法题解、复杂度与面试准备', 40),
       (5, 'career', '职场与成长', '面试、晋升、学习方法与职业规划', 50);
