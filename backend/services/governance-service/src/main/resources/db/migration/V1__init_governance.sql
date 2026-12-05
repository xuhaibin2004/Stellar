-- =============================================================
-- stellar_governance 基线建表脚本（垂直拆分 Phase 5）
--
-- 举报 / 审核日志 / 公告 / 敏感词 / 申诉 / 事件
-- 表数量：9
--
-- 来源：由原 content-service 集中管理的 V1..V57 合并 / 切分而来，只保留本域表；
--      ALTER 全部折叠进 CREATE TABLE，存量回填语句移到
--      backend/docs/migration/vertical_split_data_migration.sql。
-- 方言：MySQL 8.0 与 H2 2.x（MODE=MySQL）双兼容——
--      1) 不写 VIRTUAL 关键字（MySQL 生成列默认即 VIRTUAL，H2 不认该关键字）；
--      2) 索引级 COMMENT 挪到表前的注释块（H2 不支持 CREATE TABLE 内的索引注释）；
--      3) 重名索引在本脚本内加 `_<表名>` 后缀（H2 索引名是 schema 级唯一，MySQL 是表级）。
--      全文索引是 MySQL 专有语法，单独放在 db/migration-mysql。
-- =============================================================

-- 索引重名改名（仅本脚本内，MySQL 语义不变）：
--   t_moderation_log.idx_target → idx_target_moderation_log

-- -------------------------------------------------------------
-- t_report
-- 索引说明：
--   idx_status_created：审核队列（先到先审）
--   idx_target：同一目标的举报 / 待处理去重
--   idx_reporter_created：我的举报
--   idx_handled_by：按处理人追溯
CREATE TABLE t_report
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    reporter_id BIGINT NOT NULL COMMENT '举报人用户 ID',
    target_type VARCHAR(16) NOT NULL COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER / MESSAGE',
    target_id BIGINT NOT NULL COMMENT '目标 ID',
    context_id BIGINT NULL COMMENT '跳转父内容：评论→帖子 ID；回答→问题 ID；其余 NULL',
    target_author_id BIGINT NULL COMMENT '目标作者 / 被举报用户 ID（快照）',
    target_title VARCHAR(200) NULL COMMENT '目标摘要快照：标题 / 评论与回答前 80 字 / 用户昵称',
    reason VARCHAR(24) NOT NULL COMMENT 'SPAM / ADVERTISEMENT / ABUSE / PORNOGRAPHY / ILLEGAL / OTHER',
    description VARCHAR(500) NULL COMMENT '举报补充说明（trim 后为空存 NULL）',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / ACCEPTED / REJECTED',
    pending_active TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN 1 ELSE NULL END) COMMENT '待处理去重标记：仅 PENDING 为 1，其余为 NULL（不触发唯一索引碰撞）',
    handled_by BIGINT NULL COMMENT '处理人用户 ID',
    handled_at DATETIME NULL COMMENT '处理时间',
    handle_note VARCHAR(500) NULL COMMENT '处理备注',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_status_created (status, created_at),
    KEY idx_target (target_type, target_id),
    KEY idx_reporter_created (reporter_id, created_at),
    KEY idx_handled_by (handled_by),
    UNIQUE KEY uk_pending_report (reporter_id, target_type, target_id, pending_active),
    INDEX idx_report_target_status_id (target_type, target_id, status, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='举报工单';

-- -------------------------------------------------------------
-- t_moderation_log
-- 索引说明：
--   idx_operator_created：按操作人筛选
--   idx_created：时间倒序分页
--   idx_target_moderation_log：按目标追溯处置历史
CREATE TABLE t_moderation_log
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    operator_id BIGINT NOT NULL COMMENT '操作人用户 ID',
    action VARCHAR(32) NOT NULL COMMENT 'REPORT_RESOLVE / POST_* / QUESTION_* / ANSWER_* / COMMENT_DELETE / USER_*',
    target_type VARCHAR(16) NOT NULL COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER / REPORT / MESSAGE / ANNOUNCEMENT / BOARD / TAG',
    target_id BIGINT NOT NULL COMMENT '目标 ID',
    detail VARCHAR(500) NULL COMMENT '原因 / 备注 / 结果摘要',
    status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'PENDING / SUCCESS / FAILED / UNKNOWN：远端动作结果状态',
    error VARCHAR(255) NULL COMMENT '失败/未知原因（脱敏截断）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
    PRIMARY KEY (id),
    KEY idx_operator_created (operator_id, created_at),
    KEY idx_created (created_at),
    KEY idx_target_moderation_log (target_type, target_id),
    KEY idx_moderation_log_status_created (status, created_at),
    INDEX idx_mod_log_target_created_id (target_type, target_id, created_at, id),
    INDEX idx_mod_log_created_id (created_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='治理操作日志';

-- -------------------------------------------------------------
-- t_announcement
-- 索引说明：
--   idx_status_pinned_time：公开列表与横幅
CREATE TABLE t_announcement
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    title VARCHAR(120) NOT NULL COMMENT '标题',
    summary VARCHAR(300) NOT NULL DEFAULT '' COMMENT '列表摘要，服务端从 Markdown 生成（复用 MarkdownSummary）',
    content_md MEDIUMTEXT NOT NULL COMMENT 'Markdown 原文（不存 HTML）',
    level VARCHAR(16) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / IMPORTANT（前台横幅强调）',
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / SCHEDULED / PUBLISHED / ARCHIVED',
    is_pinned TINYINT NOT NULL DEFAULT 0 COMMENT '1 时优先展示（横幅与列表首位）',
    force_popup TINYINT NOT NULL DEFAULT 0 COMMENT '是否对在线/新登录用户强制弹窗：0 否 / 1 是',
    popup_expires_at DATETIME NULL COMMENT '强制弹窗有效截止时间；NULL 表示发布期内持续对未确认用户生效',
    published_at DATETIME NULL COMMENT '发布时间；草稿为 NULL，归档保留原值',
    scheduled_publish_at DATETIME NULL COMMENT '定时发布时间；仅 status=SCHEDULED 时非空',
    created_by BIGINT NOT NULL COMMENT '创建人（ADMIN）用户 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    PRIMARY KEY (id),
    KEY idx_status_pinned_time (status, is_pinned, published_at),
    KEY idx_created_by (created_by),
    INDEX idx_ann_status_scheduled (status, scheduled_publish_at),
    INDEX idx_ann_popup (status, force_popup, deleted, popup_expires_at, is_pinned, published_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='站内公告';

-- -------------------------------------------------------------
-- t_announcement_read
CREATE TABLE t_announcement_read
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    announcement_id BIGINT NOT NULL COMMENT '公告 ID（t_announcement.id）',
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    read_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次阅读时间',
    acknowledged_at DATETIME NULL COMMENT '强制弹窗确认时间（未弹窗确认时为 NULL）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ann_user (announcement_id, user_id),
    KEY idx_user_read (user_id, read_at),
    KEY idx_ann_ack (announcement_id, acknowledged_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='公告用户已读与弹窗确认记录';

-- -------------------------------------------------------------
-- t_sensitive_word
CREATE TABLE t_sensitive_word
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    word VARCHAR(64) NOT NULL COMMENT '管理员录入词条（去首尾空白）',
    normalized_word VARCHAR(64) NOT NULL COMMENT '归一化词条（NFKC + 去零宽 + 小写；唯一键防变体重复）',
    category VARCHAR(24) NOT NULL DEFAULT 'OTHER' COMMENT '分类：ABUSE / PORNOGRAPHY / ILLEGAL / ADVERTISEMENT / SPAM / OTHER',
    match_mode VARCHAR(16) NOT NULL DEFAULT 'CONTAINS' COMMENT '匹配模式：CONTAINS（子串）/ WHOLE_WORD（ASCII 整词边界）',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1 启用 / 0 停用（停用后不参与拦截，保留记录）',
    source VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL（单个录入）/ IMPORT（批量导入）',
    remark VARCHAR(200) NULL COMMENT '管理员备注（误杀说明/来源工单等）',
    created_by BIGINT NOT NULL COMMENT '创建管理员 ID',
    updated_by BIGINT NOT NULL COMMENT '最近修改管理员 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sensitive_word_norm (normalized_word),
    KEY idx_sensitive_word_active_id (is_active, id),
    KEY idx_sensitive_word_cat_active (category, is_active, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='动态敏感词词库';

-- -------------------------------------------------------------
-- t_sensitive_word_meta
CREATE TABLE t_sensitive_word_meta
(
    id TINYINT NOT NULL COMMENT '固定主键 1（串行化写事务版本递增，防止并发提交版本号倒挂）',
    version BIGINT NOT NULL DEFAULT 1 COMMENT '单调递增词库版本号（任一增删改/启停/导入提交前 +1）',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近变更时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='动态敏感词词库全局版本元数据';

-- -------------------------------------------------------------
-- t_appeal
CREATE TABLE t_appeal
(
    id BIGINT NOT NULL COMMENT '雪花主键',
    applicant_id BIGINT NOT NULL COMMENT '申诉人用户 ID',
    appeal_type VARCHAR(24) NOT NULL COMMENT 'USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE',
    target_type VARCHAR(16) NOT NULL COMMENT 'USER / POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT',
    target_id BIGINT NOT NULL COMMENT '申诉目标 ID（账号类为 applicant_id，内容类为内容 ID）',
    context_id BIGINT NULL COMMENT '跳转父内容 ID（评论→帖子，回答/问题评论→问题，其余 NULL）',
    target_title VARCHAR(200) NULL COMMENT '提交时目标摘要快照（标题/前80字/昵称）',
    origin_log_id BIGINT NULL COMMENT '关联的最近一条原治理审计日志 ID（t_moderation_log.id）',
    origin_operator_id BIGINT NULL COMMENT '原处置/处罚操作人 ID（用于回避校验）',
    origin_reason VARCHAR(255) NULL COMMENT '提交时原处罚/驳回原因快照',
    reason VARCHAR(1000) NOT NULL COMMENT '用户申诉理由（10-1000 字）',
    evidence_urls TEXT NULL COMMENT '可选举证链接/内部路径 JSON 数组（最多 5 条，严禁存外链 XSS）',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN',
    pending_guard BIGINT NULL COMMENT '并发防重卫兵：PENDING/PROCESSING 时填 1，终态置 NULL（配合唯一索引保证同目标仅 1 条在途）',
    handled_by BIGINT NULL COMMENT '审理人用户 ID',
    handled_at DATETIME NULL COMMENT '审理完成时间',
    handle_note VARCHAR(255) NULL COMMENT '审理结论说明（驳回必填 1-255 字，通过可选）',
    restoration_status VARCHAR(24) NULL COMMENT '联动恢复结果：NONE / RESTORED / ALREADY_RESTORED / MANUAL_REQUIRED / FAILED',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_appeal_active_guard (applicant_id, appeal_type, target_type, target_id, pending_guard),
    KEY idx_appeal_status_created (status, created_at, id),
    KEY idx_appeal_applicant_created (applicant_id, created_at, id),
    KEY idx_appeal_target (target_type, target_id, status),
    KEY idx_appeal_type_status_created (appeal_type, status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户申诉工单表';

-- -------------------------------------------------------------
-- t_event_outbox（本服务独立副本：拆库后不再共享物理表）
CREATE TABLE t_event_outbox
(
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键（投递顺序）',
    event_id CHAR(36) NOT NULL COMMENT '事件唯一 ID（消费端幂等键）',
    producer VARCHAR(32) NOT NULL COMMENT '生产服务：content / identity / governance',
    topic VARCHAR(32) NOT NULL COMMENT 'IDENTITY_COMMAND / NOTIFICATION_EVENT / MODERATION_AUDIT / SSE_DISCONNECT',
    event_type VARCHAR(64) NOT NULL COMMENT '事件类型（命令名 / NotificationEventTypes）',
    aggregate_key VARCHAR(96) NOT NULL COMMENT '聚合键：同一 key 严格保序',
    payload MEDIUMTEXT NOT NULL COMMENT 'JSON 载荷',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / SENT / SKIPPED / FAILED',
    attempts INT NOT NULL DEFAULT 0 COMMENT '已尝试次数',
    next_retry_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下次可投递时间',
    claim_id CHAR(36) NULL COMMENT '当前认领实例令牌',
    last_error VARCHAR(500) NULL COMMENT '最近一次失败原因（脱敏截断）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    sent_at DATETIME NULL COMMENT '成功投递时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_outbox_event (event_id),
    KEY idx_event_outbox_claim (producer, status, next_retry_at),
    KEY idx_event_outbox_aggregate (aggregate_key, status, id),
    KEY idx_event_outbox_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='跨服务事件 Outbox（与业务事务同提交）';

-- -------------------------------------------------------------
-- t_event_inbox（本服务独立副本：拆库后不再共享物理表）
CREATE TABLE t_event_inbox
(
    consumer VARCHAR(32) NOT NULL COMMENT '消费服务/消费者标识',
    event_id CHAR(36) NOT NULL COMMENT '已处理事件 ID',
    received_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (consumer, event_id),
    KEY idx_event_inbox_received (received_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='消费端事件幂等表';

-- 种子数据：t_sensitive_word_meta
INSERT INTO t_sensitive_word_meta (id, version) VALUES (1, 1);
