-- =============================================================
-- V8：私信（屏蔽关系 + 一对一会话 + 消息）
-- 约定与 V1–V7 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT 雪花 ID；
--       utf8mb4_0900_ai_ci；DATETIME 默认值由数据库维护；InnoDB。
-- 只增不改：V1–V7 已执行脚本不动，本脚本只做「加表 + 注释」。
-- 会话唯一性：两人之间只有一个会话，(user_a_id, user_b_id) 按用户 ID
--       升序归一化后落库，uk_pair 兜底并发首条消息。
-- 未读不变量：a_unread / b_unread 必须等于该侧
--       COUNT(t_message WHERE receiver_id = 该侧 AND is_read = 0)
--       （不按 status 过滤：已删除但未读的占位消息仍计入）。
-- 消息删除：管理员软删为 status='DELETED'，内容保留供审计，接口返回占位。
-- 本脚本不写入任何演示会话或消息。
-- =============================================================

-- 1) 用户屏蔽关系（单向记录，双向禁止私信）
CREATE TABLE t_user_block
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    blocker_id BIGINT   NOT NULL COMMENT '拉黑发起人',
    blocked_id BIGINT   NOT NULL COMMENT '被拉黑用户',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '拉黑时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_blocker_blocked (blocker_id, blocked_id) COMMENT '重复拉黑幂等',
    KEY idx_blocked (blocked_id) COMMENT '被谁拉黑（发送前双向校验）'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户屏蔽关系（单向记录，双向禁止私信）';

-- 2) 一对一私信会话
CREATE TABLE t_conversation
(
    id                   BIGINT       NOT NULL COMMENT '雪花 ID',
    user_a_id            BIGINT       NOT NULL COMMENT '参与者 A（约定为较小的用户 ID）',
    user_b_id            BIGINT       NOT NULL COMMENT '参与者 B（约定为较大的用户 ID）',
    last_message_id      BIGINT       NULL COMMENT '最后一条消息 ID',
    last_message_at      DATETIME     NULL COMMENT '最后消息时间（列表排序）',
    last_message_preview VARCHAR(120) NOT NULL DEFAULT '' COMMENT '最后消息摘要（60 字以内，删除后置为占位文案）',
    a_unread             INT          NOT NULL DEFAULT 0 COMMENT 'A 侧未读数',
    b_unread             INT          NOT NULL DEFAULT 0 COMMENT 'B 侧未读数',
    created_at           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pair (user_a_id, user_b_id) COMMENT '两人之间唯一会话',
    KEY idx_a_time (user_a_id, last_message_at) COMMENT 'A 的会话列表',
    KEY idx_b_time (user_b_id, last_message_at) COMMENT 'B 的会话列表'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='一对一私信会话';

-- 3) 私信消息
CREATE TABLE t_message
(
    id              BIGINT        NOT NULL COMMENT '雪花 ID',
    conversation_id BIGINT        NOT NULL COMMENT '会话 ID',
    sender_id       BIGINT        NOT NULL COMMENT '发送者',
    receiver_id     BIGINT        NOT NULL COMMENT '接收者',
    content         VARCHAR(1000) NOT NULL COMMENT '纯文本内容（trim 后 1-1000 字）',
    is_read         TINYINT       NOT NULL DEFAULT 0 COMMENT '接收者是否已读：0 否 / 1 是',
    read_at         DATETIME      NULL COMMENT '读取时间',
    status          VARCHAR(16)   NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / DELETED（管理员删除）',
    created_at      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
    PRIMARY KEY (id),
    KEY idx_conversation_id (conversation_id, id) COMMENT '会话内按 ID 倒序游标分页',
    KEY idx_receiver_read (receiver_id, is_read) COMMENT '未读对账'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='私信消息';

-- 4) 举报目标类型注释扩展（只改注释，不改列宽、不加索引）
ALTER TABLE t_report
    MODIFY COLUMN target_type VARCHAR(16) NOT NULL
        COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER / MESSAGE';

ALTER TABLE t_moderation_log
    MODIFY COLUMN target_type VARCHAR(16) NOT NULL
        COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER / REPORT / MESSAGE / ANNOUNCEMENT / BOARD / TAG';
