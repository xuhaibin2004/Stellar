-- V34：事务性 Outbox / 消费端 Inbox / 治理审计状态机
--
-- 背景：跨服务通知、声望/计数同步、治理审计此前依赖 @Async + AFTER_COMMIT + fail-open，
-- 下游重启或线程池满时事件永久丢失；治理处置还在本地事务内调用远端，存在审计分裂。
-- 本迁移提供与业务事务同提交的 Outbox，以及消费端按 event_id 幂等的 Inbox。

CREATE TABLE t_event_outbox
(
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '自增主键（投递顺序）',
    event_id      CHAR(36)     NOT NULL COMMENT '事件唯一 ID（消费端幂等键）',
    producer      VARCHAR(32)  NOT NULL COMMENT '生产服务：content / identity / governance',
    topic         VARCHAR(32)  NOT NULL COMMENT 'IDENTITY_COMMAND / NOTIFICATION_EVENT / MODERATION_AUDIT / SSE_DISCONNECT',
    event_type    VARCHAR(64)  NOT NULL COMMENT '事件类型（命令名 / NotificationEventTypes）',
    aggregate_key VARCHAR(96)  NOT NULL COMMENT '聚合键：同一 key 严格保序',
    payload       MEDIUMTEXT   NOT NULL COMMENT 'JSON 载荷',
    status        VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / SENT / SKIPPED / FAILED',
    attempts      INT          NOT NULL DEFAULT 0 COMMENT '已尝试次数',
    next_retry_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可投递时间',
    claim_id      CHAR(36)     NULL COMMENT '当前认领实例令牌',
    last_error    VARCHAR(500) NULL COMMENT '最近一次失败原因（脱敏截断）',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    sent_at       DATETIME     NULL COMMENT '成功投递时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_outbox_event (event_id),
    KEY idx_event_outbox_claim (producer, status, next_retry_at),
    KEY idx_event_outbox_aggregate (aggregate_key, status, id),
    KEY idx_event_outbox_created (created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='跨服务事件 Outbox（与业务事务同提交）';

CREATE TABLE t_event_inbox
(
    consumer    VARCHAR(32) NOT NULL COMMENT '消费服务/消费者标识',
    event_id    CHAR(36)    NOT NULL COMMENT '已处理事件 ID',
    received_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (consumer, event_id),
    KEY idx_event_inbox_received (received_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='消费端事件幂等表';

ALTER TABLE t_moderation_log
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS'
        COMMENT 'PENDING / SUCCESS / FAILED / UNKNOWN：远端动作结果状态' AFTER detail,
    ADD COLUMN error VARCHAR(255) NULL COMMENT '失败/未知原因（脱敏截断）' AFTER status,
    ADD KEY idx_moderation_log_status_created (status, created_at);
