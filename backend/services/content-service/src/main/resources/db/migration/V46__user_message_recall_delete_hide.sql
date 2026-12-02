-- =============================================================
-- V46：用户端私信扩展（撤回 / 单向删除 / 会话按侧隐藏与清屏水位）
-- 背景：私信此前只有管理员软删（DELETED），用户无法撤回自己发送的消息、
--       无法单向整理自己的收件箱、也无法隐藏会话。本轮在 t_message 增加撤回
--       时间与双侧单向删除标记，在 t_conversation 镜像 a_unread/b_unread 的
--       对称建模增加按侧隐藏、清屏水位与按侧末条覆写列（对方列零改动），
--       并为「我可见的会话列表」补 UNION ALL 双路索引。
-- 只加列与索引：不改既有列语义、不回填数据；V8 建表脚本保持不可变。
-- 使用独立 ALTER TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL。
-- =============================================================

-- 1) t_message：补充撤回时间与双侧单向删除标记，扩展 status 注释
ALTER TABLE t_message
    ADD COLUMN recalled_at DATETIME NULL COMMENT '发送者撤回时间' AFTER read_at;

ALTER TABLE t_message
    ADD COLUMN deleted_by_sender TINYINT NOT NULL DEFAULT 0 COMMENT '发送者单向删除：0 否 / 1 是' AFTER status;

ALTER TABLE t_message
    ADD COLUMN deleted_by_receiver TINYINT NOT NULL DEFAULT 0 COMMENT '接收者单向删除：0 否 / 1 是' AFTER deleted_by_sender;

ALTER TABLE t_message
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'NORMAL'
        COMMENT 'NORMAL / RECALLED（发送者撤回） / DELETED（管理员删除）';

-- 2) t_conversation：按侧隐藏、清屏水位及预览辅助字段（镜像 a_unread / b_unread 对称建模）
ALTER TABLE t_conversation
    ADD COLUMN a_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'A 侧隐藏会话：0 否 / 1 是' AFTER b_unread;

ALTER TABLE t_conversation
    ADD COLUMN b_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'B 侧隐藏会话：0 否 / 1 是' AFTER a_hidden;

ALTER TABLE t_conversation
    ADD COLUMN a_cleared_before_id BIGINT NULL COMMENT 'A 侧清屏水位（<= 该 ID 的消息对 A 不可见）' AFTER b_hidden;

ALTER TABLE t_conversation
    ADD COLUMN b_cleared_before_id BIGINT NULL COMMENT 'B 侧清屏水位（<= 该 ID 的消息对 B 不可见）' AFTER a_cleared_before_id;

ALTER TABLE t_conversation
    ADD COLUMN last_message_sender_id BIGINT NULL COMMENT '最后一条共享消息的发送者 ID' AFTER last_message_preview;

ALTER TABLE t_conversation
    ADD COLUMN last_message_status VARCHAR(16) NULL COMMENT '最后一条共享消息状态：NORMAL / RECALLED / DELETED' AFTER last_message_sender_id;

-- 当某侧单向删除了当前 last_message_id 时，仅覆写该侧看到的末条摘要；收到新消息时置 NULL 恢复共享口径
ALTER TABLE t_conversation
    ADD COLUMN a_override_last_message_id BIGINT NULL COMMENT 'A 侧局部覆写末条消息 ID（0 表示 A 侧无可见消息）' AFTER last_message_status;

ALTER TABLE t_conversation
    ADD COLUMN a_override_last_message_at DATETIME NULL COMMENT 'A 侧局部覆写末条时间（用于排序回退）' AFTER a_override_last_message_id;

ALTER TABLE t_conversation
    ADD COLUMN a_override_last_message_preview VARCHAR(120) NULL COMMENT 'A 侧局部覆写末条预览' AFTER a_override_last_message_at;

ALTER TABLE t_conversation
    ADD COLUMN b_override_last_message_id BIGINT NULL COMMENT 'B 侧局部覆写末条消息 ID（0 表示 B 侧无可见消息）' AFTER a_override_last_message_preview;

ALTER TABLE t_conversation
    ADD COLUMN b_override_last_message_at DATETIME NULL COMMENT 'B 侧局部覆写末条时间' AFTER b_override_last_message_id;

ALTER TABLE t_conversation
    ADD COLUMN b_override_last_message_preview VARCHAR(120) NULL COMMENT 'B 侧局部覆写末条预览' AFTER b_override_last_message_at;

-- 3) 会话可见列表双路索引（支撑 UNION ALL 消除 OR 扫描）
ALTER TABLE t_conversation
    ADD INDEX idx_a_visible_time (user_a_id, a_hidden, last_message_at, id);

ALTER TABLE t_conversation
    ADD INDEX idx_b_visible_time (user_b_id, b_hidden, last_message_at, id);
