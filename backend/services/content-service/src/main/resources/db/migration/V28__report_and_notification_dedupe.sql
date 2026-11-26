-- =============================================================
-- V28：举报 PENDING 状态条件唯一索引 & 站内通知并发去重唯一索引（RACE-02 / RACE-05）
-- 只增不改：先对历史可能存在的并发重复 PENDING 举报收敛，再建唯一约束。
-- =============================================================

-- 1) 历史并发重复 PENDING 举报收敛（保留最新一条，旧重复记录置为 REJECTED）
UPDATE t_report r
    JOIN (
        SELECT reporter_id, target_type, target_id, MAX(id) AS keep_id
        FROM t_report
        WHERE status = 'PENDING'
        GROUP BY reporter_id, target_type, target_id
        HAVING COUNT(*) > 1
    ) dup ON r.reporter_id = dup.reporter_id
        AND r.target_type = dup.target_type
        AND r.target_id = dup.target_id
        AND r.status = 'PENDING'
        AND r.id < dup.keep_id
SET r.status      = 'REJECTED',
    r.handled_at  = NOW(),
    r.handle_note = '历史并发重复待处理工单自动收敛';

-- 2) 举报工单 PENDING 状态条件唯一索引（MySQL 8.4 虚拟生成列；非 PENDING 映射为 NULL 允许多次举报）
ALTER TABLE t_report
    ADD COLUMN pending_active TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN 1 ELSE NULL END) VIRTUAL
        COMMENT '待处理去重标记：仅 PENDING 为 1，其余为 NULL（不触发唯一索引碰撞）' AFTER status,
    ADD UNIQUE KEY uk_pending_report (reporter_id, target_type, target_id, pending_active);

-- 3) 站内通知并发去重唯一索引（仅 dedupe=true 的通知生成 dedupe_key，其余保持 NULL 允许多行并存）
ALTER TABLE t_notification
    ADD COLUMN dedupe_key VARCHAR(200) NULL
        COMMENT '幂等去重键：仅 dedupe=true 的通知生成（recipient:actor:type:targets），其余 NULL' AFTER digest_id,
    ADD UNIQUE KEY uk_notification_dedupe (dedupe_key);
