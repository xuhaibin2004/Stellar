-- =============================================================
-- V11：推荐流用的普通索引（不建表 / 不加列 / 不写数据）
-- 1) 帖子热门候选池：WHERE status='PUBLISHED' ORDER BY hot_score DESC
--    （既有 idx_status_pub(status, published_at) 继续支撑「近期候选池」）
-- 2) 兴趣画像：近 180 天点赞 / 收藏按 user + created_at 过滤
-- 既有 idx_board_pub / idx_tag / uk_post_tag 支撑相关推荐；
-- 既有 uk_post_user 支撑「排除已点赞 / 已收藏」的 NOT EXISTS。
--
-- 只加索引：迁移前后各表行数不变；索引名在各自表内唯一
-- （t_post_like 与 t_post_favorite 可同名 idx_user_created，不同表互不冲突）。
-- idx_status_hot 只服务推荐候选池：既有「热门」查询按 is_pinned DESC, hot_score DESC
-- 排序（索引前缀是 status），本轮不改该查询。
-- =============================================================

ALTER TABLE t_post
    ADD KEY idx_status_hot (status, hot_score);

ALTER TABLE t_post_like
    ADD KEY idx_user_created (user_id, created_at);

ALTER TABLE t_post_favorite
    ADD KEY idx_user_created (user_id, created_at);
