-- =============================================================
-- 第二十五轮（README）：账号注销与数据导出
-- 1) t_account_export：异步导出任务（一人一份在途，状态机 + zip 文件溯源）
-- 2) 注销本身零 DDL：复用 t_user 既有 @TableLogic deleted 列
-- =============================================================

CREATE TABLE t_account_export
(
    id           BIGINT       NOT NULL COMMENT '雪花 ID',
    user_id      BIGINT       NOT NULL COMMENT '发起导出的用户 ID',
    status       VARCHAR(16)  NOT NULL COMMENT '状态：PENDING / RUNNING / COMPLETED / FAILED',
    file_path    VARCHAR(500) NULL COMMENT 'zip 文件相对路径（COMPLETED 后可下载）',
    file_size    BIGINT       NULL COMMENT 'zip 字节数',
    error        VARCHAR(200) NULL COMMENT '失败原因（FAILED 时；已脱敏）',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发起时间',
    completed_at DATETIME     NULL COMMENT '完成 / 失败时间',
    PRIMARY KEY (id),
    KEY idx_user_created (user_id, created_at) COMMENT '按用户查最新导出'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='账号数据导出任务';
