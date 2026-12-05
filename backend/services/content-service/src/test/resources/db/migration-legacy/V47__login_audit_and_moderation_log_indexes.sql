-- =============================================================
-- V47：登录审计与治理操作日志的管理端检索索引
-- 背景：t_login_audit 管理端此前完全盲区（无法按 result + 时间窗排查
--       撞库与 user_id IS NULL 探测样本），t_moderation_log 缺少
--       「按目标 + 时间」与「全域时间游标导出」的复合索引。
-- 只加索引：不改既有列语义、不回填数据；V26 / V5 建表脚本保持不可变。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- =============================================================

-- 1) t_login_audit：覆盖管理端按「结果 + 时间范围」与全局倒序分页
--    （V26 已有 idx_ip_time / idx_account_time，V38 已有 idx_login_audit_created_id，
--     V45 已有 idx_user_created_id / idx_user_result_created_id）
ALTER TABLE t_login_audit
    ADD INDEX idx_login_audit_result_created_id (result, created_at, id);

-- 2) t_moderation_log：按目标追溯（target_type, target_id 前缀命中既有 idx_target）
--    与全域时间区间翻页 / 游标导出（严格按 (created_at DESC, id DESC) / id < lastId）
ALTER TABLE t_moderation_log
    ADD INDEX idx_mod_log_target_created_id (target_type, target_id, created_at, id);

ALTER TABLE t_moderation_log
    ADD INDEX idx_mod_log_created_id (created_at, id);
