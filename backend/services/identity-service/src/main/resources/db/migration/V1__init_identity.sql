-- =============================================================
-- stellar_identity 基线建表脚本（垂直拆分 Phase 5）
--
-- 用户 / 账号安全 / 徽章声望 / 登录审计 / 上传 / 事件
-- 表数量：17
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
--   t_user_token.idx_user_id → idx_user_id_user_token
--   t_account_token.uk_token_hash → uk_token_hash_account_token
--   t_account_export.idx_user_created → idx_user_created_account_export
--   t_login_audit.idx_created → idx_created_login_audit
--   t_user_oauth_account.idx_user_id → idx_user_id_user_oauth_account
--   t_account_export_archive.idx_user_created → idx_user_created_account_export_archive

-- -------------------------------------------------------------
-- t_user
-- 索引说明：
--   idx_user_created_at：注册趋势
--   idx_user_status_banned_until：生效封禁 / 过期封禁过滤
--   idx_user_muted_until：到期禁言扫描 / 活跃禁言统计
CREATE TABLE t_user
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    username VARCHAR(32) NOT NULL COMMENT '用户名，3-20 位字母/数字/下划线，统一小写存储',
    email VARCHAR(128) NULL COMMENT '邮箱，统一小写存储，可空',
    email_verified_at DATETIME NULL COMMENT '邮箱验证时间；NULL = 未验证',
    totp_secret VARCHAR(255) NULL COMMENT 'AES-GCM 加密的 TOTP 种子（v1:...）；NULL = 未设置',
    totp_enabled_at DATETIME NULL COMMENT '两步验证启用时间；NULL = 未启用',
    totp_last_used_step BIGINT NULL COMMENT '最近一次成功校验的 TOTP 时间步，防同一码重放',
    totp_required TINYINT NOT NULL DEFAULT 0 COMMENT '管理员强制两步验证：1 = 登录必须先完成两步验证注册；用户不可自行关闭（第二十七轮新增）',
    phone VARCHAR(20) NULL COMMENT '手机号，可空',
    password_hash VARCHAR(100) NOT NULL COMMENT 'BCrypt(strength 10) 哈希，永不出库',
    nickname VARCHAR(32) NOT NULL COMMENT '展示昵称，注册时默认取用户名',
    avatar_url VARCHAR(255) NULL COMMENT '头像相对路径，如 /uploads/avatars/xxx.png',
    bio VARCHAR(255) NULL COMMENT '个人简介',
    role VARCHAR(16) NOT NULL DEFAULT 'USER' COMMENT '角色：USER / MODERATOR / ADMIN',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE / DISABLED / BANNED',
    banned_until DATETIME NULL COMMENT '封禁到期时间；NULL 且 status=BANNED 表示永久',
    muted_until DATETIME NULL COMMENT '禁言到期时间；NULL 表示未禁言',
    punish_reason VARCHAR(255) NULL COMMENT '最近一次处罚原因',
    post_count INT NOT NULL DEFAULT 0 COMMENT '发帖数（内容域轮次维护）',
    answer_count INT NOT NULL DEFAULT 0 COMMENT '回答数（内容域轮次维护）',
    accepted_answer_count INT NOT NULL DEFAULT 0 COMMENT '被采纳回答数（内容域轮次维护）',
    question_count INT NOT NULL DEFAULT 0 COMMENT '提问数（提问 +1 / 删除问题 -1）',
    follower_count INT NOT NULL DEFAULT 0 COMMENT '粉丝数（被关注 +1 / 取消关注 -1）',
    following_count INT NOT NULL DEFAULT 0 COMMENT '关注数（关注 +1 / 取消关注 -1，上限 500）',
    like_received_count INT NOT NULL DEFAULT 0 COMMENT '获赞数（内容域轮次维护）',
    reputation INT NOT NULL DEFAULT 0 COMMENT '声望值：互动获得与管理处置扣减的累计，下限 0（等级由本列实时计算，不落库）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是',
    deletion_frozen_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username),
    UNIQUE KEY uk_email (email),
    UNIQUE KEY uk_phone (phone),
    KEY idx_user_created_at (created_at),
    KEY idx_user_status_banned_until (status, banned_until),
    KEY idx_user_muted_until (muted_until),
    KEY idx_user_accepted_leaderboard (deleted, status, accepted_answer_count, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户';

-- -------------------------------------------------------------
-- t_user_tech_tag
CREATE TABLE t_user_tech_tag
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '所属用户 ID',
    tag_name VARCHAR(32) NOT NULL COMMENT '标签文本，存储前由应用层去空白、去重',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '展示顺序，从 0 开始',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_user_id (user_id),
    UNIQUE KEY uk_user_tag (user_id, tag_name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户技术栈标签';

-- -------------------------------------------------------------
-- t_user_token
CREATE TABLE t_user_token
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '所属用户 ID',
    token_hash CHAR(64) NOT NULL COMMENT 'SHA-256(refresh token) 十六进制，不存明文',
    user_agent VARCHAR(255) NULL COMMENT '签发时的 User-Agent（登录设备管理预留）',
    ip VARCHAR(45) NULL COMMENT '签发时的客户端 IP（预留，兼容 IPv6）',
    device_id VARCHAR(64) NULL COMMENT '客户端生成的设备标识（X-Device-Id）',
    session_id VARCHAR(36) NOT NULL COMMENT '会话家族 ID（同一登录设备轮换后不变）',
    last_used_at DATETIME NULL COMMENT '最近一次使用（签发 / 刷新 / 登出）时间',
    expires_at DATETIME NOT NULL COMMENT '过期时间',
    revoked_at DATETIME NULL COMMENT '吊销时间（登出或轮换时写入）',
    revoked_reason VARCHAR(32) NULL COMMENT '吊销原因：ROTATED / LOGOUT / SESSION_REVOKED / ALL',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_user_id_user_token (user_id),
    UNIQUE KEY uk_token_hash (token_hash),
    KEY idx_user_active (user_id, revoked_at, expires_at),
    KEY idx_session (session_id),
    KEY idx_user_token_expires_id (expires_at, id),
    KEY idx_user_token_revoked_id (revoked_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户刷新令牌';

-- -------------------------------------------------------------
-- t_user_follow
-- 索引说明：
--   idx_followee：粉丝列表
--   idx_follower：关注列表
CREATE TABLE t_user_follow
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    follower_id BIGINT NOT NULL COMMENT '关注者用户 ID',
    followee_id BIGINT NOT NULL COMMENT '被关注者用户 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间（列表按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_follow (follower_id, followee_id),
    KEY idx_followee (followee_id, created_at),
    KEY idx_follower (follower_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户关注关系';

-- -------------------------------------------------------------
-- t_reputation_log
-- 索引说明：
--   idx_user_created：个人声望明细（时间倒序）
--   idx_created：全局审计/清理预留
CREATE TABLE t_reputation_log
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '声望归属用户 ID',
    action VARCHAR(32) NOT NULL COMMENT '见 ReputationAction 枚举（含 ADMIN_ADJUST）',
    delta INT NOT NULL COMMENT '实际变更值（受 0 下限截断后；为 0 时不写行）',
    target_type VARCHAR(16) NULL COMMENT 'POST / QUESTION / ANSWER；无目标时为 NULL',
    target_id BIGINT NULL COMMENT '目标内容 ID（前端据此跳转）',
    operator_id BIGINT NULL COMMENT '操作人用户 ID；自动声望事件为 NULL，仅 ADMIN_ADJUST 写入',
    reason VARCHAR(255) NULL COMMENT '管理员人工调分原因；自动声望事件为 NULL',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    PRIMARY KEY (id),
    KEY idx_user_created (user_id, created_at),
    KEY idx_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='声望明细（只增不改，SUM(delta) 必须等于 t_user.reputation）';

-- -------------------------------------------------------------
-- t_badge
CREATE TABLE t_badge
(
    id BIGINT NOT NULL COMMENT '固定小 ID（1-8），便于前端与种子维护',
    code VARCHAR(32) NOT NULL COMMENT '程序判定用唯一编码',
    name VARCHAR(32) NOT NULL COMMENT '展示名',
    description VARCHAR(200) NOT NULL COMMENT '获得条件说明',
    icon VARCHAR(16) NOT NULL COMMENT '图标字符（emoji）',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '升序展示',
    is_system TINYINT NOT NULL DEFAULT 0 COMMENT '系统内置规则徽章（不可删/不可改 code/不可停用）：1 是 / 0 否',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：1 启用 / 0 停用（停用后不可新授予）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是（uk_code 全局唯一，code 一经创建永久占坑）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code),
    INDEX idx_badge_active_sort (deleted, is_active, sort_order, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='徽章定义';

-- -------------------------------------------------------------
-- t_user_badge
-- 索引说明：
--   uk_user_badge：同一徽章只授予一次
--   idx_badge：按徽章统计获得人数
CREATE TABLE t_user_badge
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '用户 ID',
    badge_id BIGINT NOT NULL COMMENT '徽章 ID（t_badge.id）',
    awarded_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '授予时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_badge (user_id, badge_id),
    KEY idx_badge (badge_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户徽章（只增不撤）';

-- -------------------------------------------------------------
-- t_user_block
-- 索引说明：
--   uk_blocker_blocked：重复拉黑幂等
CREATE TABLE t_user_block
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    blocker_id BIGINT NOT NULL COMMENT '拉黑发起人',
    blocked_id BIGINT NOT NULL COMMENT '被拉黑用户',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '拉黑时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_blocker_blocked (blocker_id, blocked_id),
    INDEX idx_blocked_blocker (blocked_id, blocker_id),
    INDEX idx_blocker_created (blocker_id, created_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户屏蔽关系（单向记录，双向全局阻断社交写互动与登录态读隔离）';

-- -------------------------------------------------------------
-- t_account_token
-- 索引说明：
--   idx_account_token_pending：待确认注销
CREATE TABLE t_account_token
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '所属用户 ID',
    purpose VARCHAR(24) NOT NULL COMMENT '用途：VERIFY_EMAIL / CHANGE_EMAIL / RESET_PASSWORD',
    token_hash CHAR(64) NOT NULL COMMENT 'SHA-256(token) 十六进制，不存明文',
    new_email VARCHAR(128) NULL COMMENT 'VERIFY_EMAIL = 签发时的当前邮箱；CHANGE_EMAIL = 新邮箱；RESET_PASSWORD = NULL',
    expires_at DATETIME NOT NULL COMMENT '过期时间',
    used_at DATETIME NULL COMMENT '使用 / 失效时间；NULL = 仍可用',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_token_hash_account_token (token_hash),
    KEY idx_user_purpose (user_id, purpose, used_at),
    KEY idx_expires (expires_at),
    KEY idx_account_token_pending (purpose, used_at, expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='账号安全一次性令牌';

-- -------------------------------------------------------------
-- t_user_recovery_code
CREATE TABLE t_user_recovery_code
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '所属用户 ID',
    code_hash CHAR(64) NOT NULL COMMENT 'SHA-256(规范化恢复码) 十六进制，不存明文',
    used_at DATETIME NULL COMMENT '使用时间；NULL = 未使用',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_code (user_id, code_hash),
    KEY idx_user_used (user_id, used_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='两步验证恢复码';

-- -------------------------------------------------------------
-- t_account_export
-- 索引说明：
--   idx_user_created_account_export：按用户查最新导出
--   idx_account_export_created：导出窗口
CREATE TABLE t_account_export
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '发起导出的用户 ID',
    status VARCHAR(16) NOT NULL COMMENT '状态：PENDING / RUNNING / COMPLETED / FAILED',
    file_path VARCHAR(500) NULL COMMENT 'zip 文件相对路径（COMPLETED 后可下载）',
    file_size BIGINT NULL COMMENT 'zip 字节数',
    error VARCHAR(200) NULL COMMENT '失败原因（FAILED 时；已脱敏）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发起时间',
    completed_at DATETIME NULL COMMENT '完成 / 失败时间',
    PRIMARY KEY (id),
    KEY idx_user_created_account_export (user_id, created_at),
    KEY idx_account_export_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='账号数据导出任务';

-- -------------------------------------------------------------
-- t_login_audit
CREATE TABLE t_login_audit
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NULL COMMENT '命中的用户 ID；账号不存在或未认证时为 NULL',
    account_masked VARCHAR(64) NOT NULL COMMENT '脱敏账号（绝不存明文）',
    result VARCHAR(16) NOT NULL COMMENT 'SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED',
    reason VARCHAR(32) NULL COMMENT '细分原因：BAD_CREDENTIALS / ACCOUNT_DISABLED / TOO_MANY_REQUESTS / TWO_FACTOR_* 等',
    client_ip VARCHAR(45) NOT NULL COMMENT '客户端 IP（最长 45，兼容 IPv6）；仅取证用，不对外返回',
    user_agent VARCHAR(255) NULL COMMENT '截断后的 User-Agent',
    created_at DATETIME NOT NULL COMMENT '发生时间',
    PRIMARY KEY (id),
    KEY idx_account_time (account_masked, created_at),
    KEY idx_ip_time (client_ip, created_at),
    KEY idx_created_login_audit (created_at),
    KEY idx_login_audit_created_id (created_at, id),
    INDEX idx_user_created_id (user_id, created_at, id),
    INDEX idx_user_result_created_id (user_id, result, created_at, id),
    INDEX idx_login_audit_result_created_id (result, created_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='登录审计：成功 / 失败 / 封禁 / 限流 / 待两步验证';

-- -------------------------------------------------------------
-- t_user_oauth_account
CREATE TABLE t_user_oauth_account
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '所属本系统用户 ID',
    provider VARCHAR(32) NOT NULL COMMENT '第三方平台标识：GITHUB 等（大写）',
    provider_user_id VARCHAR(64) NOT NULL COMMENT '第三方平台不可变用户 ID（如 GitHub numeric id）',
    provider_username VARCHAR(128) NULL COMMENT '第三方平台用户名 / login（仅展示快照）',
    provider_email VARCHAR(128) NULL COMMENT '第三方平台已验证邮箱快照（可空）',
    provider_avatar_url VARCHAR(255) NULL COMMENT '第三方平台头像 URL 快照（可空）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次绑定时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近同步时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_provider_uid (provider, provider_user_id),
    UNIQUE KEY uk_user_provider (user_id, provider),
    KEY idx_user_id_user_oauth_account (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户第三方 OAuth 账号绑定';

-- -------------------------------------------------------------
-- t_account_export_archive
-- 索引说明：
--   idx_user_created_account_export_archive：按用户清理
CREATE TABLE t_account_export_archive
(
    export_id BIGINT NOT NULL COMMENT '导出任务 ID（t_account_export.id）',
    user_id BIGINT NOT NULL COMMENT '发起导出的用户 ID',
    content LONGBLOB NOT NULL COMMENT 'ZIP 字节内容',
    size BIGINT NOT NULL COMMENT 'ZIP 字节数',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '归档时间',
    PRIMARY KEY (export_id),
    KEY idx_user_created_account_export_archive (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='账号导出 ZIP 归档';

-- -------------------------------------------------------------
-- t_user_upload（本服务独立副本：拆库后不再共享物理表）
-- 索引说明：
--   idx_user_service：按用户回收
CREATE TABLE t_user_upload
(
    id BIGINT NOT NULL COMMENT '雪花 ID',
    user_id BIGINT NOT NULL COMMENT '上传用户 ID',
    service VARCHAR(16) NOT NULL COMMENT '所属服务：identity / content',
    path VARCHAR(500) NOT NULL COMMENT '公开相对路径，如 /uploads/avatars/xxx.png',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登记时间',
    PRIMARY KEY (id),
    KEY idx_user_service (user_id, service)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户上传文件归属';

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

-- 种子数据：t_badge
INSERT INTO t_badge (id, code, name, description, icon, sort_order) VALUES (1, 'FIRST_POST', '初来乍到', '发布第一篇帖子', '🌱', 10), (2, 'FIRST_QUESTION', '好学善问', '提出第一个问题', '❓', 20), (3, 'FIRST_ANSWER', '乐于助人', '写下第一个回答', '🤝', 30), (4, 'FIRST_ACCEPTED', '被认可', '回答首次被采纳', '✅', 40), (5, 'POSTS_10', '笔耕不辍', '累计发布 10 篇帖子', '✍️', 50), (6, 'ANSWERS_10', '答疑十问', '累计回答 10 个问题', '💬', 60), (7, 'FOLLOWERS_10', '小有名气', '粉丝达到 10 人', '🌟', 70), (8, 'REPUTATION_500', '声名鹊起', '声望达到 500', '🏆', 80);

-- 系统内置徽章标记（原 V48 的 UPDATE 折叠进种子）
UPDATE t_badge SET is_system = 1
 WHERE code IN ('FIRST_POST', 'FIRST_QUESTION', 'FIRST_ANSWER', 'FIRST_ACCEPTED',
               'POSTS_10', 'ANSWERS_10', 'FOLLOWERS_10', 'REPUTATION_500');
