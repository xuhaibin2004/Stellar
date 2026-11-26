CREATE TABLE t_notification_digest_schedule
(
    id          TINYINT     NOT NULL COMMENT '单行调度状态，固定为 1',
    period      DATETIME   NULL COMMENT '当前调度小时槽位',
    last_user_id BIGINT     NOT NULL DEFAULT 0 COMMENT '已处理的最后一个用户 ID',
    status      VARCHAR(16) NOT NULL DEFAULT 'IDLE' COMMENT 'IDLE / RUNNING / DONE',
    lease_owner VARCHAR(128) NULL COMMENT '当前租约持有者',
    lease_until DATETIME   NULL COMMENT '租约到期时间',
    updated_at  DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_status_lease (status, lease_until)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='通知摘要单行调度状态';

INSERT INTO t_notification_digest_schedule (id, period, last_user_id, status, lease_owner, lease_until)
VALUES (1, NULL, 0, 'IDLE', NULL, NULL);
