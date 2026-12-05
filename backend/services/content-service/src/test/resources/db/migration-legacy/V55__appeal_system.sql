-- =============================================================
-- V55：用户申诉（Appeal）工单表
-- 背景：补齐治理闭环的最后一环——用户可对封禁 / 禁言 / 内容隐藏 / 驳回 / 删除
--       提交申诉，由版主/管理员按权限与回避规则审理、联动恢复并全链路审计通知。
-- 参照 t_report 的设计哲学：申诉是治理凭证，不设 deleted 逻辑删除列，只流转状态不删除；
--       提交时持久化快照，确保原内容删除或处罚过期后仍可回溯。
-- 并发防重设计（pending_guard）：MySQL 8.0 与 H2 MODE=MySQL 对 UNIQUE KEY 中的 NULL 均视为
--       不冲突。在途态（PENDING / PROCESSING）将 pending_guard = 1，终态（APPROVED / REJECTED /
--       WITHDRAWN）将 pending_guard = NULL。无需依赖 MySQL 专属函数索引即可在 MySQL 与 H2 上
--       100% 原子防止同一用户对同一目标并发提交多条在途申诉。
-- 只增不改：不影响 V1–V54 已执行脚本；本脚本只新建一张表。
-- =============================================================

CREATE TABLE t_appeal
(
    id                 BIGINT        NOT NULL COMMENT '雪花主键',
    applicant_id       BIGINT        NOT NULL COMMENT '申诉人用户 ID',
    appeal_type        VARCHAR(24)   NOT NULL COMMENT 'USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE',
    target_type        VARCHAR(16)   NOT NULL COMMENT 'USER / POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT',
    target_id          BIGINT        NOT NULL COMMENT '申诉目标 ID（账号类为 applicant_id，内容类为内容 ID）',
    context_id         BIGINT        NULL COMMENT '跳转父内容 ID（评论→帖子，回答/问题评论→问题，其余 NULL）',
    target_title       VARCHAR(200)  NULL COMMENT '提交时目标摘要快照（标题/前80字/昵称）',
    origin_log_id      BIGINT        NULL COMMENT '关联的最近一条原治理审计日志 ID（t_moderation_log.id）',
    origin_operator_id BIGINT        NULL COMMENT '原处置/处罚操作人 ID（用于回避校验）',
    origin_reason      VARCHAR(255)  NULL COMMENT '提交时原处罚/驳回原因快照',
    reason             VARCHAR(1000) NOT NULL COMMENT '用户申诉理由（10-1000 字）',
    evidence_urls      TEXT          NULL COMMENT '可选举证链接/内部路径 JSON 数组（最多 5 条，严禁存外链 XSS）',
    status             VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN',
    pending_guard      BIGINT        NULL COMMENT '并发防重卫兵：PENDING/PROCESSING 时填 1，终态置 NULL（配合唯一索引保证同目标仅 1 条在途）',
    handled_by         BIGINT        NULL COMMENT '审理人用户 ID',
    handled_at         DATETIME      NULL COMMENT '审理完成时间',
    handle_note        VARCHAR(255)  NULL COMMENT '审理结论说明（驳回必填 1-255 字，通过可选）',
    restoration_status VARCHAR(24)   NULL COMMENT '联动恢复结果：NONE / RESTORED / ALREADY_RESTORED / MANUAL_REQUIRED / FAILED',
    created_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    updated_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_appeal_active_guard (applicant_id, appeal_type, target_type, target_id, pending_guard),
    KEY idx_appeal_status_created (status, created_at, id),
    KEY idx_appeal_applicant_created (applicant_id, created_at, id),
    KEY idx_appeal_target (target_type, target_id, status),
    KEY idx_appeal_type_status_created (appeal_type, status, created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户申诉工单表';
