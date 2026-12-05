-- =============================================================
-- V45：用户登录历史自主查询复合索引
-- 背景：t_login_audit 此前只增不查（V26/V38），本轮开放 GET /api/account/login-history，
--       需要覆盖 WHERE user_id = ? [AND result = ?] ORDER BY created_at DESC, id DESC
--       的稳定分页索引（同秒内多条事件由 id 决序）。
-- 只做索引调整：不改列、不回填数据；审计表按 30 天定期物理清理，写放大极微。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- =============================================================

-- 1) 全量翻页：user_id 等值 + created_at/id 倒序，免 filesort
ALTER TABLE t_login_audit
    ADD INDEX idx_user_created_id (user_id, created_at, id);

-- 2) 按结果筛选翻页：user_id + result 等值 + created_at/id 倒序
ALTER TABLE t_login_audit
    ADD INDEX idx_user_result_created_id (user_id, result, created_at, id);

-- 3) 旧索引 idx_user_time(user_id, created_at) 被上面的覆盖索引含前缀取代
ALTER TABLE t_login_audit
    DROP INDEX idx_user_time;
