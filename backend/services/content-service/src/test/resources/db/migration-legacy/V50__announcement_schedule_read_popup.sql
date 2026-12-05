-- =============================================================
-- V50：公告定时发布 + 强制弹窗控制 + 用户已读/确认记录
-- 背景：t_announcement 此前只有 DRAFT / PUBLISHED / ARCHIVED 手动状态机，
--       无定时发布、无用户已读记录，IMPORTANT 重要公告也无法对
--       在线 / 新登录用户强制弹窗。全站公告列表缓存（ann:published / ann:latest）
--       继续只存游客视角骨架，用户已读 / 确认态由 t_announcement_read
--       在内存拼装（杜绝共享缓存跨用户串号）。
-- 只加列 + 加索引 + 建用户维度小表：V6 建表脚本保持不可变；
--       严禁向 t_notification 写扩散（弹窗走 Outbox + SSE 全站广播双保险）。
-- 使用独立 ALTER TABLE / CREATE TABLE 语句，兼容 MySQL 8.0 与 H2 MODE=MySQL；
--       索引级 COMMENT 子句按 V47~V49 口径并入本注释，不进 DDL。
-- =============================================================

-- 1) t_announcement：定时发布时间、强制弹窗开关与截止时间；status 说明扩充 SCHEDULED
--    idx_ann_status_scheduled：定时发布到期扫表（WHERE status='SCHEDULED' AND scheduled_publish_at <= now）
--    idx_ann_popup：登录 / 刷新拉取待确认弹窗（PUBLISHED + force_popup + 弹窗截止窗口 + 横幅排序）
ALTER TABLE t_announcement
    ADD COLUMN scheduled_publish_at DATETIME NULL COMMENT '定时发布时间；仅 status=SCHEDULED 时非空' AFTER published_at;

ALTER TABLE t_announcement
    ADD COLUMN force_popup TINYINT NOT NULL DEFAULT 0 COMMENT '是否对在线/新登录用户强制弹窗：0 否 / 1 是' AFTER is_pinned;

ALTER TABLE t_announcement
    ADD COLUMN popup_expires_at DATETIME NULL COMMENT '强制弹窗有效截止时间；NULL 表示发布期内持续对未确认用户生效' AFTER force_popup;

ALTER TABLE t_announcement
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        COMMENT 'DRAFT / SCHEDULED / PUBLISHED / ARCHIVED';

ALTER TABLE t_announcement
    ADD INDEX idx_ann_status_scheduled (status, scheduled_publish_at);

ALTER TABLE t_announcement
    ADD INDEX idx_ann_popup (status, force_popup, deleted, popup_expires_at, is_pinned, published_at);

-- 2) 公告已读与重要弹窗确认记录表（用户维度小表；uk_ann_user 保证读 / 确认幂等）
CREATE TABLE t_announcement_read
(
    id              BIGINT   NOT NULL COMMENT '雪花 ID',
    announcement_id BIGINT   NOT NULL COMMENT '公告 ID（t_announcement.id）',
    user_id         BIGINT   NOT NULL COMMENT '用户 ID',
    read_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次阅读时间',
    acknowledged_at DATETIME NULL COMMENT '强制弹窗确认时间（未弹窗确认时为 NULL）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ann_user (announcement_id, user_id),
    KEY idx_user_read (user_id, read_at),
    KEY idx_ann_ack (announcement_id, acknowledged_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='公告用户已读与弹窗确认记录';
