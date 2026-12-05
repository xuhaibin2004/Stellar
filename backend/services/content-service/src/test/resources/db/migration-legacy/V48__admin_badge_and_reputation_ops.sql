-- =============================================================
-- V48：徽章管理增强 & 声望账本人工调整可追溯字段
-- 背景：徽章此前仅内部 Feign 可授予（管理后台无 CRUD/手颁/回收），
--       声望人工调分缺少操作人与原因，审计不可追溯。
-- 只加列 + 种子标记 + 加索引：V7 建表脚本保持不可变；
--       t_reputation_log 的 SUM(delta) == t_user.reputation 不变量不变。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- =============================================================

-- 1) t_badge：系统内置保护位、启用开关、时间戳与逻辑删除
ALTER TABLE t_badge
    ADD COLUMN is_system TINYINT NOT NULL DEFAULT 0 COMMENT '系统内置规则徽章（不可删/不可改 code/不可停用）：1 是 / 0 否' AFTER sort_order;

ALTER TABLE t_badge
    ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：1 启用 / 0 停用（停用后不可新授予）' AFTER is_system;

ALTER TABLE t_badge
    ADD COLUMN created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间' AFTER is_active;

ALTER TABLE t_badge
    ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间' AFTER created_at;

ALTER TABLE t_badge
    ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是（uk_code 全局唯一，code 一经创建永久占坑）' AFTER updated_at;

-- 把 V7 预置的 8 枚系统自动规则徽章标为系统内置
UPDATE t_badge
SET is_system = 1
WHERE id IN (1, 2, 3, 4, 5, 6, 7, 8)
   OR code IN ('FIRST_POST', 'FIRST_QUESTION', 'FIRST_ANSWER', 'FIRST_ACCEPTED',
               'POSTS_10', 'ANSWERS_10', 'FOLLOWERS_10', 'REPUTATION_500');

ALTER TABLE t_badge
    ADD INDEX idx_badge_active_sort (deleted, is_active, sort_order, id);

-- 2) t_reputation_log：管理员人工调分（ADMIN_ADJUST）的操作人与原因
ALTER TABLE t_reputation_log
    ADD COLUMN operator_id BIGINT NULL COMMENT '操作人用户 ID；自动声望事件为 NULL，仅 ADMIN_ADJUST 写入' AFTER target_id;

ALTER TABLE t_reputation_log
    ADD COLUMN reason VARCHAR(255) NULL COMMENT '管理员人工调分原因；自动声望事件为 NULL' AFTER operator_id;

ALTER TABLE t_reputation_log
    MODIFY COLUMN action VARCHAR(32) NOT NULL COMMENT '见 ReputationAction 枚举（含 ADMIN_ADJUST）';
