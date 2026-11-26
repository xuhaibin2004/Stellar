-- =============================================================
-- 第二十四轮（README）：退信 / 投诉处理
-- 1) t_email_outbox 加失败分类与一键退订 URL（均为可空列，存量行为 NULL）
-- 2) t_email_suppression：按邮箱地址的投递抑制（uk_email 幂等，物理行，无 deleted 列）
-- =============================================================

ALTER TABLE t_email_outbox
    ADD COLUMN failure_class VARCHAR(16) NULL COMMENT '硬退信分类：PERMANENT；NULL=瞬时或未失败（第二十四轮新增）' AFTER last_error,
    ADD COLUMN one_click_url VARCHAR(500) NULL COMMENT 'RFC 8058 一键退订端点 URL（SECURITY / TEST 为 NULL）' AFTER unsubscribe_url;

CREATE TABLE t_email_suppression
(
    id         BIGINT       NOT NULL COMMENT '雪花 ID',
    email      VARCHAR(254) NOT NULL COMMENT '抑制邮箱（归一化小写）',
    user_id    BIGINT       NULL COMMENT '退信时的收件用户 ID；地址无主时为 NULL',
    reason     VARCHAR(24)  NOT NULL COMMENT '抑制原因：BOUNCE_PERMANENT',
    outbox_id  BIGINT       NULL COMMENT '触发抑制的 outbox 行 ID（溯源）',
    created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间',
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_email (email) COMMENT '每地址至多一行；重复硬退信幂等',
    KEY idx_user (user_id) COMMENT '按用户查询（预留）'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='邮件投递抑制列表';
