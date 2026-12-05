-- =============================================================
-- stellar_content 基线建表脚本（垂直拆分 Phase 5）
--
-- 板块 / 帖子 / 问答 / 评论 / 标签 / 互动 / 浏览 / 配额 / 投影 / 上传 / 事件
-- 表数量：26
--
-- 来源：由原 content-service 集中管理的 V1..V57 合并 / 切分而来，只保留本域表；
--      ALTER 全部折叠进 CREATE TABLE，存量回填语句移到
--      backend/docs/migration/vertical_split_data_migration.sql。
-- 方言：MySQL 8.0 与 H2 2.x（MODE=MySQL）双兼容——
--      1) 不写 VIRTUAL 关键字（MySQL 生成列默认即 VIRTUAL，H2 不认该关键字）；
--      2) 索引级 COMMENT 挪到表前的注释块（H2 不支持 CREATE TABLE 内的索引注释）；
--      3) 重名索引在本脚本内加 `_<表名>` 后缀（H2 索引名是 schema 级唯一，MySQL 是表级）。
--      全文索引是 MySQL 专有语法，单独放在 db/migration-mysql。
-- =============================================================

-- 索引重名改名（仅本脚本内，MySQL 语义不变）：
--   t_post_favorite.uk_post_user → uk_post_user_post_favorite
--   t_post_favorite.idx_user → idx_user_post_favorite
--   t_post_favorite.idx_user_created → idx_user_created_post_favorite
--   t_question.idx_author_created → idx_author_created_question
--   t_question.idx_status_created → idx_status_created_question
--   t_question.idx_status_hot → idx_status_hot_question
--   t_answer.idx_author_created → idx_author_created_answer
--   t_answer.idx_status_created → idx_status_created_answer
--   t_question_tag.idx_tag → idx_tag_question_tag
--   t_question_view_daily.idx_date → idx_date_question_view_daily
--   t_answer_vote.idx_user → idx_user_answer_vote
--   t_answer_comment.idx_root_created → idx_root_created_answer_comment
--   t_answer_comment.idx_author → idx_author_answer_comment
--   t_question_comment.idx_root_created → idx_root_created_question_comment
--   t_question_comment.idx_author → idx_author_question_comment
--   t_answer_comment_vote.idx_user → idx_user_answer_comment_vote
--   t_question_comment_vote.idx_user → idx_user_question_comment_vote
--   t_comment_vote.uk_comment_user → uk_comment_user_comment_vote
--   t_comment_vote.idx_user → idx_user_comment_vote

-- -------------------------------------------------------------
-- t_board
CREATE TABLE t_board
(
    id BIGINT NOT NULL COMMENT '固定小 ID（1-5），便于演示与外链',
    slug VARCHAR(32) NOT NULL COMMENT 'URL 标识，如 backend',
    name VARCHAR(32) NOT NULL COMMENT '展示名',
    description VARCHAR(255) NULL COMMENT '板块简介',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '升序展示',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用：前台不可见、新内容不可选，既有内容仍可访问',
    post_count INT NOT NULL DEFAULT 0 COMMENT '已发布帖子数（发布 +1 / 删除 -1）',
    question_count INT NOT NULL DEFAULT 0 COMMENT '已发布问题数（提问 +1 / 删除问题 -1）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_slug (slug)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='板块';

-- -------------------------------------------------------------
-- t_tag
CREATE TABLE t_tag
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    name VARCHAR(20) NOT NULL COMMENT '标签名；utf8mb4_0900_ai_ci 下唯一键不区分大小写',
    post_count INT NOT NULL DEFAULT 0 COMMENT '关联已发布帖子数（发布 +1 / 删除 -1）',
    question_count INT NOT NULL DEFAULT 0 COMMENT '关联已发布问题数（提问 +1 / 删除问题 -1）',
    follower_count INT NOT NULL DEFAULT 0 COMMENT '关注人数（关注 +1 / 取消 -1；合并与账号清理时 COUNT 重算）',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用：前台不推荐、新内容不可选，既有内容与旧链接仍可访问',
    description VARCHAR(200) NULL COMMENT '标签简介（管理员维护，可空）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_name (name),
    KEY idx_tag_active_hot (is_active, post_count, question_count)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子标签';

-- -------------------------------------------------------------
-- t_post
-- 索引说明：
--   idx_author_created：我的帖子
--   idx_board_pub：板块列表
--   idx_status_pub：首页列表/搜索
--   idx_published_at：排序回退
--   idx_status_created：待审队列：先提交先审
CREATE TABLE t_post
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    author_id BIGINT NOT NULL COMMENT '作者用户 ID',
    board_id BIGINT NOT NULL COMMENT '所属板块 ID',
    title VARCHAR(120) NOT NULL DEFAULT '' COMMENT '标题；草稿可为空',
    summary VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成',
    content_md MEDIUMTEXT NOT NULL COMMENT 'Markdown 原文',
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / PENDING(待审核) / REJECTED(未通过) / PUBLISHED / HIDDEN',
    view_count INT NOT NULL DEFAULT 0 COMMENT '浏览数（详情页原子自增，作者本人也计数）',
    comment_count INT NOT NULL DEFAULT 0 COMMENT '评论数（含回复；顶级评论级联删除时按 1+回复数 扣减）',
    like_count INT NOT NULL DEFAULT 0 COMMENT '点赞数（首次点赞 +1 / 取消点赞 -1）',
    favorite_count INT NOT NULL DEFAULT 0 COMMENT '收藏数（首次收藏 +1 / 取消收藏 -1）',
    hot_score INT NOT NULL DEFAULT 0 COMMENT '热度分：浏览+1、点赞+5、收藏+10、评论+15（无时间衰减）',
    is_pinned TINYINT NOT NULL DEFAULT 0 COMMENT '置顶（版主操作预留，本轮无入口）',
    is_featured TINYINT NOT NULL DEFAULT 0 COMMENT '加精（版主操作预留，本轮无入口）',
    is_locked TINYINT NOT NULL DEFAULT 0 COMMENT '锁定后禁止新评论：0 否 / 1 是',
    review_note VARCHAR(255) NULL COMMENT '审核未通过原因（作者可见）；通过时清空',
    reviewed_at DATETIME NULL COMMENT '最近一次审核时间',
    published_at DATETIME NULL COMMENT '首次发布时间（发布后不再变化）',
    last_edited_at DATETIME NULL COMMENT '发布后每次内容修改更新',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_author_created (author_id, created_at),
    KEY idx_board_pub (board_id, status, published_at),
    KEY idx_status_pub (status, published_at),
    KEY idx_published_at (published_at),
    KEY idx_status_created (status, created_at),
    KEY idx_status_hot (status, hot_score)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子';

-- -------------------------------------------------------------
-- t_post_tag
CREATE TABLE t_post_tag
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    post_id BIGINT NOT NULL COMMENT '帖子 ID',
    tag_id BIGINT NOT NULL COMMENT '标签 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_tag (post_id, tag_id),
    KEY idx_tag (tag_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子-标签关联';

-- -------------------------------------------------------------
-- t_comment
-- 索引说明：
--   idx_post_root：帖子评论列表（顶级分页）
--   idx_root_created：某条评论下的回复
--   idx_author：按作者查询
--   idx_comment_created：评论趋势
CREATE TABLE t_comment
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    post_id BIGINT NOT NULL COMMENT '所属帖子 ID',
    author_id BIGINT NOT NULL COMMENT '评论作者 ID',
    root_id BIGINT NULL COMMENT '所属顶级评论 ID；顶级评论为 NULL',
    parent_id BIGINT NULL COMMENT '直接回复的评论 ID（顶级或回复）；顶级评论为 NULL',
    reply_to_user_id BIGINT NULL COMMENT '被回复评论的作者 ID（冗余，用于展示「回复 @昵称」）',
    content VARCHAR(1000) NOT NULL COMMENT '纯文本内容，不做 Markdown/HTML 解析',
    upvote_count INT NOT NULL DEFAULT 0 COMMENT '赞同数（第二十三轮新增）',
    downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第二十三轮新增）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（暂无编辑功能，字段预留）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_post_root (post_id, root_id, created_at),
    KEY idx_root_created (root_id, created_at),
    KEY idx_author (author_id),
    KEY idx_comment_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='评论（两级）';

-- -------------------------------------------------------------
-- t_post_like
-- 索引说明：
--   idx_user：我点赞过的（预留）
--   idx_post_like_created：点赞窗口
CREATE TABLE t_post_like
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    post_id BIGINT NOT NULL COMMENT '帖子 ID',
    user_id BIGINT NOT NULL COMMENT '点赞用户 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_user (post_id, user_id),
    KEY idx_user (user_id),
    KEY idx_user_created (user_id, created_at),
    KEY idx_post_like_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子点赞';

-- -------------------------------------------------------------
-- t_post_favorite
-- 索引说明：
--   idx_user_post_favorite：我的收藏分页
--   idx_post_favorite_created：收藏窗口
CREATE TABLE t_post_favorite
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    post_id BIGINT NOT NULL COMMENT '帖子 ID',
    user_id BIGINT NOT NULL COMMENT '收藏用户 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间（我的收藏按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_user_post_favorite (post_id, user_id),
    KEY idx_user_post_favorite (user_id),
    KEY idx_user_created_post_favorite (user_id, created_at),
    KEY idx_post_favorite_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子收藏';

-- -------------------------------------------------------------
-- t_post_view_daily
-- 索引说明：
--   idx_date：为后续清理任务预留
CREATE TABLE t_post_view_daily
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    post_id BIGINT NOT NULL COMMENT '帖子 ID',
    viewer_key VARCHAR(80) NOT NULL COMMENT '查看者标识：u:{userId} 或 g:{sha256(ip)}',
    view_date DATE NOT NULL COMMENT '服务器时区（Asia/Shanghai）自然日',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_viewer_date (post_id, viewer_key, view_date),
    KEY idx_date (view_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子按日浏览去重';

-- -------------------------------------------------------------
-- t_question
-- 索引说明：
--   idx_board_created：板块内问题列表
--   idx_author_created_question：某人的问题 / 关注流
--   idx_status_created_question：全站最新问题
--   idx_status_hot_question：全站热门问题
--   idx_status_answer：未回答 / 已回答筛选
CREATE TABLE t_question
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    author_id BIGINT NOT NULL COMMENT '提问者用户 ID',
    board_id BIGINT NOT NULL COMMENT '所属板块 ID（复用 t_board）',
    title VARCHAR(120) NOT NULL COMMENT '标题，5-120 字符',
    summary VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成',
    content_md MEDIUMTEXT NOT NULL COMMENT 'Markdown 原文（不存 HTML）',
    status VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED' COMMENT 'PENDING(待审核) / PUBLISHED / REJECTED(未通过) / HIDDEN',
    accepted_answer_id BIGINT NULL COMMENT '采纳的回答 ID；非空即已解决',
    is_pinned TINYINT NOT NULL DEFAULT 0 COMMENT '置顶：0 否 / 1 是（列表排序首位）',
    is_featured TINYINT NOT NULL DEFAULT 0 COMMENT '加精：0 否 / 1 是',
    is_locked TINYINT NOT NULL DEFAULT 0 COMMENT '锁定后禁止新回答：0 否 / 1 是',
    review_note VARCHAR(255) NULL COMMENT '审核未通过原因（作者可见）；通过时清空',
    reviewed_at DATETIME NULL COMMENT '最近一次审核时间',
    answer_count INT NOT NULL DEFAULT 0 COMMENT '可见回答数（PUBLISHED 且未删除）：写回答 +1 / 隐藏或公开态删除 -1',
    comment_count INT NOT NULL DEFAULT 0 COMMENT '评论数（含回复；顶级评论删除按 1+回复数 扣减）',
    view_count INT NOT NULL DEFAULT 0 COMMENT '浏览数（按「问题 + 查看者 + 自然日」去重）',
    hot_score INT NOT NULL DEFAULT 0 COMMENT '热度分：浏览+1、回答+20、采纳+50（无时间衰减）',
    last_edited_at DATETIME NULL COMMENT '发布后编辑时间（从未编辑为 NULL）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_board_created (board_id, status, created_at),
    KEY idx_author_created_question (author_id, created_at),
    KEY idx_status_created_question (status, created_at),
    KEY idx_status_hot_question (status, hot_score),
    KEY idx_status_answer (status, answer_count)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题';

-- -------------------------------------------------------------
-- t_answer
-- 索引说明：
--   idx_question_created：问题下回答分页
--   idx_author_created_answer：某人的回答 / 删除问题时按作者分组
--   idx_question_accepted：采纳置顶排序
--   idx_status_created_answer：待审队列：先提交先审
--   idx_answer_status_created：回答趋势
CREATE TABLE t_answer
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    question_id BIGINT NOT NULL COMMENT '所属问题 ID',
    author_id BIGINT NOT NULL COMMENT '回答者用户 ID',
    content_md MEDIUMTEXT NOT NULL COMMENT 'Markdown 原文（不存 HTML）',
    status VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED' COMMENT 'PENDING(待审核) / PUBLISHED / REJECTED(未通过) / HIDDEN',
    review_note VARCHAR(255) NULL COMMENT '审核未通过原因（作者可见）；通过时清空',
    reviewed_at DATETIME NULL COMMENT '最近一次审核时间',
    is_accepted TINYINT NOT NULL DEFAULT 0 COMMENT '是否被采纳：0 否 / 1 是',
    upvote_count INT NOT NULL DEFAULT 0 COMMENT '赞同数（第十七轮新增）',
    downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第十七轮新增）',
    comment_count INT NOT NULL DEFAULT 0 COMMENT '评论数（含回复；顶级评论删除按 1+回复数 扣减）',
    last_edited_at DATETIME NULL COMMENT '发布后编辑时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_question_created (question_id, created_at),
    KEY idx_author_created_answer (author_id, created_at),
    KEY idx_question_accepted (question_id, is_accepted),
    KEY idx_status_created_answer (status, created_at),
    KEY idx_answer_status_created (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答';

-- -------------------------------------------------------------
-- t_question_tag
-- 索引说明：
--   idx_tag_question_tag：按标签筛选问题
CREATE TABLE t_question_tag
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    question_id BIGINT NOT NULL COMMENT '问题 ID',
    tag_id BIGINT NOT NULL COMMENT '标签 ID（复用 t_tag）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_question_tag (question_id, tag_id),
    KEY idx_tag_question_tag (tag_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题标签关联';

-- -------------------------------------------------------------
-- t_question_view_daily
-- 索引说明：
--   idx_date_question_view_daily：为后续清理任务预留
CREATE TABLE t_question_view_daily
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    question_id BIGINT NOT NULL COMMENT '问题 ID',
    viewer_key VARCHAR(80) NOT NULL COMMENT '查看者标识：u:{userId} 或 g:{sha256(ip)}',
    view_date DATE NOT NULL COMMENT '服务器时区（Asia/Shanghai）自然日',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_question_viewer_date (question_id, viewer_key, view_date),
    KEY idx_date_question_view_daily (view_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题按日浏览去重';

-- -------------------------------------------------------------
-- t_answer_vote
-- 索引说明：
--   idx_user_answer_vote：我投票过的（预留）
--   idx_answer_vote_created：投票窗口 / 趋势
CREATE TABLE t_answer_vote
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    answer_id BIGINT NOT NULL COMMENT '回答 ID',
    user_id BIGINT NOT NULL COMMENT '投票用户 ID',
    value TINYINT NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_answer_user (answer_id, user_id),
    KEY idx_user_answer_vote (user_id),
    KEY idx_answer_vote_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答投票';

-- -------------------------------------------------------------
-- t_answer_comment
-- 索引说明：
--   idx_answer_root：回答评论列表（顶级分页）
--   idx_root_created_answer_comment：某条顶级评论下的回复
--   idx_author_answer_comment：按作者查询
--   idx_answer_comment_created：回答评论趋势
CREATE TABLE t_answer_comment
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    answer_id BIGINT NOT NULL COMMENT '所属回答 ID',
    author_id BIGINT NOT NULL COMMENT '评论作者 ID',
    root_id BIGINT NULL COMMENT '所属顶级评论 ID；顶级评论为 NULL',
    parent_id BIGINT NULL COMMENT '直接回复的评论 ID（顶级或回复）；顶级评论为 NULL',
    reply_to_user_id BIGINT NULL COMMENT '被回复评论的作者 ID（冗余，用于「回复 @昵称」）',
    content VARCHAR(1000) NOT NULL COMMENT '纯文本内容，不做 Markdown/HTML 解析',
    upvote_count INT NOT NULL DEFAULT 0 COMMENT '赞同数（第二十二轮新增）',
    downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第二十二轮新增）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（暂无编辑功能，字段预留）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_answer_root (answer_id, root_id, created_at),
    KEY idx_root_created_answer_comment (root_id, created_at),
    KEY idx_author_answer_comment (author_id),
    KEY idx_answer_comment_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答评论（两级）';

-- -------------------------------------------------------------
-- t_question_comment
-- 索引说明：
--   idx_question_root：问题评论列表（顶级分页）
--   idx_root_created_question_comment：某条顶级评论下的回复
--   idx_author_question_comment：按作者查询
--   idx_question_comment_created：问题评论趋势
CREATE TABLE t_question_comment
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    question_id BIGINT NOT NULL COMMENT '所属问题 ID',
    author_id BIGINT NOT NULL COMMENT '评论作者 ID',
    root_id BIGINT NULL COMMENT '所属顶级评论 ID；顶级评论为 NULL',
    parent_id BIGINT NULL COMMENT '直接回复的评论 ID（顶级或回复）；顶级评论为 NULL',
    reply_to_user_id BIGINT NULL COMMENT '被回复评论的作者 ID（冗余，用于「回复 @昵称」）',
    content VARCHAR(1000) NOT NULL COMMENT '纯文本内容，不做 Markdown/HTML 解析',
    upvote_count INT NOT NULL DEFAULT 0 COMMENT '赞同数（第二十三轮新增）',
    downvote_count INT NOT NULL DEFAULT 0 COMMENT '反对数（第二十三轮新增）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（暂无编辑功能，字段预留）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_question_root (question_id, root_id, created_at),
    KEY idx_root_created_question_comment (root_id, created_at),
    KEY idx_author_question_comment (author_id),
    KEY idx_question_comment_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题评论（两级）';

-- -------------------------------------------------------------
-- t_answer_comment_vote
-- 索引说明：
--   idx_user_answer_comment_vote：我投票过的（预留）
--   idx_answer_comment_vote_created：投票窗口 / 趋势
CREATE TABLE t_answer_comment_vote
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    answer_comment_id BIGINT NOT NULL COMMENT '回答评论 ID',
    user_id BIGINT NOT NULL COMMENT '投票用户 ID',
    value TINYINT NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_comment_user (answer_comment_id, user_id),
    KEY idx_user_answer_comment_vote (user_id),
    KEY idx_answer_comment_vote_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='回答评论投票';

-- -------------------------------------------------------------
-- t_question_comment_vote
-- 索引说明：
--   idx_user_question_comment_vote：我投票过的（预留）
--   idx_question_comment_vote_created：投票窗口 / 趋势
CREATE TABLE t_question_comment_vote
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    question_comment_id BIGINT NOT NULL COMMENT '问题评论 ID',
    user_id BIGINT NOT NULL COMMENT '投票用户 ID',
    value TINYINT NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_question_comment_user (question_comment_id, user_id),
    KEY idx_user_question_comment_vote (user_id),
    KEY idx_question_comment_vote_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='问题评论投票';

-- -------------------------------------------------------------
-- t_comment_vote
-- 索引说明：
--   idx_user_comment_vote：我投票过的（预留）
--   idx_comment_vote_created：投票窗口 / 趋势
CREATE TABLE t_comment_vote
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    comment_id BIGINT NOT NULL COMMENT '帖子评论 ID',
    user_id BIGINT NOT NULL COMMENT '投票用户 ID',
    value TINYINT NOT NULL COMMENT '投票值：1 赞同 / -1 反对',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近切换时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_comment_user_comment_vote (comment_id, user_id),
    KEY idx_user_comment_vote (user_id),
    KEY idx_comment_vote_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子评论投票';

-- -------------------------------------------------------------
-- t_content_daily_quota
CREATE TABLE t_content_daily_quota
(
    user_id BIGINT NOT NULL COMMENT '作者用户 ID',
    quota_date DATE NOT NULL COMMENT '配额日期',
    quota_type VARCHAR(16) NOT NULL COMMENT 'POST / QUESTION / ANSWER / COMMENT',
    used INT NOT NULL DEFAULT 0 COMMENT '当日已提交次数',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (user_id, quota_date, quota_type),
    KEY idx_quota_date (quota_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='每日创作配额';

-- -------------------------------------------------------------
-- t_view_flush_receipt
CREATE TABLE t_view_flush_receipt
(
    receipt_token VARCHAR(64) NOT NULL,
    content_type VARCHAR(16) NOT NULL,
    content_id BIGINT NOT NULL,
    delta BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    applied_at DATETIME(3) NULL,
    PRIMARY KEY (receipt_token),
    KEY idx_view_flush_content (content_type, content_id, created_at),
    KEY idx_view_flush_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT ='浏览增量回刷幂等回执';

-- -------------------------------------------------------------
-- t_tag_alias
CREATE TABLE t_tag_alias
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    alias VARCHAR(20) NOT NULL COMMENT '别名；utf8mb4_0900_ai_ci 下唯一键不区分大小写，与 t_tag.name 同口径',
    tag_id BIGINT NOT NULL COMMENT '指向的规范标签 ID',
    source VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL（管理员添加）/ MERGE（合并时由源标签名自动生成）',
    merged_from_tag_id BIGINT NULL COMMENT 'source=MERGE 时记录被合并掉的源标签 ID（旧链接溯源用）',
    created_by BIGINT NULL COMMENT '操作管理员 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_alias (alias),
    KEY idx_tag_alias_tag (tag_id),
    KEY idx_tag_alias_merged_from (merged_from_tag_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签别名（输入别名时归一到规范标签）';

-- -------------------------------------------------------------
-- t_tag_follow
CREATE TABLE t_tag_follow
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '关注者用户 ID',
    tag_id BIGINT NOT NULL COMMENT '标签 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间（我的关注列表按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_follow (user_id, tag_id),
    KEY idx_tag_follow_user_created (user_id, created_at, id),
    KEY idx_tag_follow_tag (tag_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签关注关系';

-- -------------------------------------------------------------
-- t_content_user_projection
CREATE TABLE t_content_user_projection
(
    user_id BIGINT NOT NULL COMMENT '用户 ID（跨域业务主键，非本域雪花）',
    username VARCHAR(64) NULL COMMENT '用户名（展示 / 搜索命中）',
    nickname VARCHAR(64) NULL COMMENT '昵称',
    avatar_url VARCHAR(500) NULL COMMENT '头像地址',
    role VARCHAR(16) NULL COMMENT '角色：USER / MODERATOR / ADMIN',
    status VARCHAR(16) NOT NULL COMMENT '状态：ACTIVE / DISABLED / BANNED',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '用户是否已注销：0 否 / 1 是',
    version BIGINT NOT NULL DEFAULT 0 COMMENT '事件版本（单调递增，防乱序覆盖）',
    updated_at DATETIME NOT NULL COMMENT '投影最后更新时间',
    PRIMARY KEY (user_id),
    KEY idx_cup_status_deleted (status, deleted, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='内容域用户只读投影（identity 事件同步）';

-- -------------------------------------------------------------
-- t_user_upload（本服务独立副本：拆库后不再共享物理表）
-- 索引说明：
--   idx_user_service：按用户回收
CREATE TABLE t_user_upload
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '上传用户 ID',
    service VARCHAR(16) NOT NULL COMMENT '所属服务：identity / content',
    path VARCHAR(500) NOT NULL COMMENT '公开相对路径，如 /uploads/avatars/xxx.png',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登记时间',
    PRIMARY KEY (id),
    KEY idx_user_service (user_id, service)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户上传文件归属';

-- -------------------------------------------------------------
-- t_event_outbox（本服务独立副本：拆库后不再共享物理表）
CREATE TABLE t_event_outbox
(
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键（投递顺序）',
    event_id CHAR(36) NOT NULL COMMENT '事件唯一 ID（消费端幂等键）',
    producer VARCHAR(32) NOT NULL COMMENT '生产服务：content / identity / governance',
    topic VARCHAR(32) NOT NULL COMMENT 'IDENTITY_COMMAND / NOTIFICATION_EVENT / MODERATION_AUDIT / SSE_DISCONNECT',
    event_type VARCHAR(64) NOT NULL COMMENT '事件类型（命令名 / NotificationEventTypes）',
    aggregate_key VARCHAR(96) NOT NULL COMMENT '聚合键：同一 key 严格保序',
    payload MEDIUMTEXT NOT NULL COMMENT 'JSON 载荷',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / SENT / SKIPPED / FAILED',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已尝试次数',
    next_retry_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可投递时间',
    claim_id CHAR(36) NULL COMMENT '当前认领实例令牌',
    last_error VARCHAR(500) NULL COMMENT '最近一次失败原因（脱敏截断）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    sent_at DATETIME NULL COMMENT '成功投递时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_outbox_event (event_id),
    KEY idx_event_outbox_claim (producer, status, next_retry_at),
    KEY idx_event_outbox_aggregate (aggregate_key, status, id),
    KEY idx_event_outbox_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='跨服务事件 Outbox（与业务事务同提交）';

-- -------------------------------------------------------------
-- t_event_inbox（本服务独立副本：拆库后不再共享物理表）
CREATE TABLE t_event_inbox
(
    consumer VARCHAR(32) NOT NULL COMMENT '消费服务/消费者标识',
    event_id CHAR(36) NOT NULL COMMENT '已处理事件 ID',
    received_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (consumer, event_id),
    KEY idx_event_inbox_received (received_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='消费端事件幂等表';

-- 种子数据：t_board
INSERT INTO t_board (id, slug, name, description, sort_order) VALUES (1, 'general', '综合讨论', '技术之外的闲聊与技术杂谈', 10), (2, 'backend', '后端开发', 'Java、Spring、数据库与架构', 20), (3, 'frontend', '前端开发', 'Vue、React、工程化与浏览器', 30), (4, 'algorithm', '算法与数据结构', '算法题解、复杂度与面试准备', 40), (5, 'career', '职场与成长', '面试、晋升、学习方法与职业规划', 50);
