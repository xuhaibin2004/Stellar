-- =============================================================
-- V3：互动域初始化（评论 / 点赞 / 收藏 / 通知 / 浏览去重 + 热度分）
-- 约定与 V1/V2 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT 雪花 ID；
--       utf8mb4_0900_ai_ci；DATETIME 默认值由数据库维护。
-- 只增不改：V1/V2 已执行脚本不动，本脚本只做「加列 + 加表 + 回填」。
-- =============================================================

-- -------------------------------------------------------------
-- 1) 帖子表：新增热度分
--    排序口径：hot = is_pinned DESC, hot_score DESC, published_at DESC, id DESC
--    权重：浏览 1 / 点赞 5 / 收藏 10 / 评论 15（无时间衰减，后续轮次再评估）
-- -------------------------------------------------------------
ALTER TABLE t_post
    ADD COLUMN hot_score INT NOT NULL DEFAULT 0 COMMENT '热度分：浏览+1、点赞+5、收藏+10、评论+15（无时间衰减）' AFTER favorite_count;

-- 历史数据回填：与后续原子 UPDATE 的口径保持完全一致
UPDATE t_post
SET hot_score = view_count + like_count * 5 + favorite_count * 10 + comment_count * 15;

-- 三个计数列的历史注释写着「本轮恒 0」，本轮起由应用维护，改为真实语义
ALTER TABLE t_post
    MODIFY COLUMN comment_count INT NOT NULL DEFAULT 0 COMMENT '评论数（含回复；顶级评论级联删除时按 1+回复数 扣减）',
    MODIFY COLUMN like_count INT NOT NULL DEFAULT 0 COMMENT '点赞数（首次点赞 +1 / 取消点赞 -1）',
    MODIFY COLUMN favorite_count INT NOT NULL DEFAULT 0 COMMENT '收藏数（首次收藏 +1 / 取消收藏 -1）';

-- -------------------------------------------------------------
-- 2) 评论（两级：顶级评论 + 回复；回复可回复回复，但展示统一挂到顶级评论下）
--    root_id 与 parent_id 均为 NULL → 顶级评论
--    reply_to_user_id 为冗余字段：避免列表展示「回复 @xxx」时反查父评论
-- -------------------------------------------------------------
CREATE TABLE t_comment
(
    id               BIGINT        NOT NULL COMMENT '雪花 ID',
    post_id          BIGINT        NOT NULL COMMENT '所属帖子 ID',
    author_id        BIGINT        NOT NULL COMMENT '评论作者 ID',
    root_id          BIGINT        NULL COMMENT '所属顶级评论 ID；顶级评论为 NULL',
    parent_id        BIGINT        NULL COMMENT '直接回复的评论 ID（顶级或回复）；顶级评论为 NULL',
    reply_to_user_id BIGINT        NULL COMMENT '被回复评论的作者 ID（冗余，用于展示「回复 @昵称」）',
    content          VARCHAR(1000) NOT NULL COMMENT '纯文本内容，不做 Markdown/HTML 解析',
    created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（暂无编辑功能，字段预留）',
    deleted          TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_post_root (post_id, root_id, created_at) COMMENT '帖子评论列表（顶级分页）',
    KEY idx_root_created (root_id, created_at) COMMENT '某条评论下的回复',
    KEY idx_author (author_id) COMMENT '按作者查询'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='评论（两级）';

-- -------------------------------------------------------------
-- 3) 点赞 / 收藏
--    唯一键是幂等的最后一道防线：应用层先查后插，撞唯一键按「已存在」处理。
--    取消点赞/收藏是物理删除（便于再次点赞），不加逻辑删除列。
-- -------------------------------------------------------------
CREATE TABLE t_post_like
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    post_id    BIGINT   NOT NULL COMMENT '帖子 ID',
    user_id    BIGINT   NOT NULL COMMENT '点赞用户 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_user (post_id, user_id),
    KEY idx_user (user_id) COMMENT '我点赞过的（预留）'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子点赞';

CREATE TABLE t_post_favorite
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    post_id    BIGINT   NOT NULL COMMENT '帖子 ID',
    user_id    BIGINT   NOT NULL COMMENT '收藏用户 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间（我的收藏按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_user (post_id, user_id),
    KEY idx_user (user_id) COMMENT '我的收藏分页'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子收藏';

-- -------------------------------------------------------------
-- 4) 站内通知
--    content 为服务端生成的文案快照（含昵称与帖子标题），后续改名/改标题不回溯更新。
--    actor_id 为 NULL 表示系统通知（本轮无入口，仅保留类型）。
-- -------------------------------------------------------------
CREATE TABLE t_notification
(
    id           BIGINT       NOT NULL COMMENT '雪花 ID',
    recipient_id BIGINT       NOT NULL COMMENT '接收者用户 ID',
    actor_id     BIGINT       NULL COMMENT '触发者用户 ID（系统通知为 NULL）',
    type         VARCHAR(24)  NOT NULL COMMENT 'COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / SYSTEM',
    post_id      BIGINT       NULL COMMENT '跳转用帖子 ID',
    comment_id   BIGINT       NULL COMMENT '跳转定位用评论 ID（评论/回复通知）',
    content      VARCHAR(255) NOT NULL COMMENT '服务端生成的文案快照',
    is_read      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已读：0 否 / 1 是',
    read_at      DATETIME     NULL COMMENT '已读时间',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_recipient_read (recipient_id, is_read, id) COMMENT '未读数与未读列表',
    KEY idx_recipient_created (recipient_id, id) COMMENT '全部通知倒序分页'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='站内通知';

-- -------------------------------------------------------------
-- 5) 浏览去重（帖子 + 查看者 + 自然日）
--    viewer_key：登录用户 u:{userId}；游客 g:{sha256(ip) 十六进制小写}
--    uk 冲突即「当天已看过」，不计数；不提供浏览明细查询，也不做定期清理（后续轮次）。
-- -------------------------------------------------------------
CREATE TABLE t_post_view_daily
(
    id         BIGINT      NOT NULL COMMENT '雪花 ID',
    post_id    BIGINT      NOT NULL COMMENT '帖子 ID',
    viewer_key VARCHAR(80) NOT NULL COMMENT '查看者标识：u:{userId} 或 g:{sha256(ip)}',
    view_date  DATE        NOT NULL COMMENT '服务器时区（Asia/Shanghai）自然日',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_post_viewer_date (post_id, viewer_key, view_date),
    KEY idx_date (view_date) COMMENT '为后续清理任务预留'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='帖子按日浏览去重';
