-- =============================================================
-- V29：账号导出归档（多实例下载）
-- 导出 ZIP 落共享 MySQL，任意 identity 实例均可下载；保留期与 t_account_export 一致。
-- =============================================================

CREATE TABLE t_account_export_archive
(
    export_id  BIGINT    NOT NULL COMMENT '导出任务 ID（t_account_export.id）',
    user_id    BIGINT    NOT NULL COMMENT '发起导出的用户 ID',
    content    LONGBLOB  NOT NULL COMMENT 'ZIP 字节内容',
    size       BIGINT    NOT NULL COMMENT 'ZIP 字节数',
    created_at DATETIME  NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '归档时间',
    PRIMARY KEY (export_id),
    KEY idx_user_created (user_id, created_at) COMMENT '按用户清理'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='账号导出 ZIP 归档';
