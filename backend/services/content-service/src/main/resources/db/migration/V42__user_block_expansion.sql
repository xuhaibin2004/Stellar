-- =============================================================
-- V42：全局屏蔽（Block）查询索引扩域
-- 背景：P1 读路径需要「反向查谁拉黑了我」与「按拉黑时间分页」，
--       V8 只提供 uk_blocker_blocked(blocker_id, blocked_id) 与 idx_blocked(blocked_id)。
-- 只做索引调整：不改列、不回填数据。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- =============================================================

-- 1) 反向覆盖索引：blocked_id = ? 时直接带出 blocker_id，避免回表
ALTER TABLE t_user_block
    ADD INDEX idx_blocked_blocker (blocked_id, blocker_id);

-- 2) 旧单列索引被上面的覆盖索引完全取代
ALTER TABLE t_user_block
    DROP INDEX idx_blocked;

-- 3) 已屏蔽列表分页：blocker_id 等值 + created_at/id 倒序
ALTER TABLE t_user_block
    ADD INDEX idx_blocker_created (blocker_id, created_at, id);
