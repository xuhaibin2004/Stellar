-- =============================================================
-- V49：同目标关联举报自动收敛的加速索引
-- 背景：举报受理（resolve）与管理员直接隐藏/删除内容后的联动收敛
--       需要按「目标 + PENDING 状态」定位同目标其余待审工单并批量收敛，
--       V5 的 idx_target (target_type, target_id) 不含 status，
--       大量历史已处理举报会拖慢收敛扫表。
-- 只加索引：不改既有列语义、不回填数据；V5 / V28 建表脚本保持不可变。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- =============================================================

-- 1) t_report：收敛扫表 WHERE target_type = ? AND target_id = ? AND status = 'PENDING'
--    （前缀命中既有 idx_target；status + id 使收敛锁序稳定按 id 升序）
ALTER TABLE t_report
    ADD INDEX idx_report_target_status_id (target_type, target_id, status, id);
