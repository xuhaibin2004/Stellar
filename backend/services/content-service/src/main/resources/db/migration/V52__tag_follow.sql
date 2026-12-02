-- =============================================================
-- V52：标签关注（读扩散：关注流实时查询，不向 t_notification 写扩散）
-- 背景：V51 之后标签可以停用、可以有别名，但用户仍然只能「看到」标签，不能「订阅」它；
--       关注某个技术方向的用户没有稳定的入口，热门榜又只反映历史累积热度。
-- 本迁移只加一列计数与一张关系表：
--   * 关注流按「关注关系 + t_post_tag / t_question_tag」实时查询，每发一帖不向关注者写
--     t_notification（写扩散会随关注人数线性放大写放大，与公告模块采用读扩散的理由一致）；
--   * follower_count 是冗余计数，关注 / 取关增量维护，合并与账号清理时用 COUNT 重算防漂移。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- 注意：不写索引级 COMMENT——H2 2.3.x 的 CREATE TABLE ... KEY 不支持索引级注释（42001），
--       与 V51 的既有取舍一致；列级 COMMENT 全部保留。
-- =============================================================

-- 1) 关注人数（关注 +1 / 取消 -1；合并与账号清理时 COUNT 重算）
ALTER TABLE t_tag
    ADD COLUMN follower_count INT NOT NULL DEFAULT 0
        COMMENT '关注人数（关注 +1 / 取消 -1；合并与账号清理时 COUNT 重算）' AFTER question_count;

-- 2) 关注关系表：uk_tag_follow 是并发幂等的最后一道防线（应用层先锁 user_id 区间再判上限）
CREATE TABLE t_tag_follow
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT   NOT NULL COMMENT '关注者用户 ID',
    tag_id     BIGINT   NOT NULL COMMENT '标签 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间（我的关注列表按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_follow (user_id, tag_id),
    KEY idx_tag_follow_user_created (user_id, created_at, id),
    KEY idx_tag_follow_tag (tag_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签关注关系';
