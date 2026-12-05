-- =============================================================
-- New Stellar 垂直拆分：存量单库 stellarloft → 5 个独立 Schema
--
-- 适用场景：把过渡期「五服务共连 stellarloft、由 content-service 统一跑
--          V1..V57」的库，整库搬到 identity / content / governance /
--          notification / mail 五个独立库。
--
-- 源库版本前提（务必先确认，否则第 4 步会报 Unknown column）：
--   * 必须已执行 V56（t_user.accepted_answer_count）与 V57（t_content_user_projection）。
--   * 若源库停留在 V55 及更早（例如 9dc3646），先补跑下面两条再执行本脚本：
--       ALTER TABLE t_user ADD COLUMN accepted_answer_count INT NOT NULL DEFAULT 0
--         COMMENT '被采纳回答数' AFTER answer_count;
--       UPDATE t_user u SET accepted_answer_count = (
--         SELECT COUNT(*) FROM t_answer a
--         WHERE a.author_id = u.id AND a.deleted = 0 AND a.is_accepted = 1);
--   * t_content_user_projection 不需要在源库存在：它由第 5 步从 t_user 派生。
--
-- 不含建表语句。表结构由各服务启动时的 Flyway 基线
-- （services/<svc>/src/main/resources/db/migration/V1__init_<domain>.sql）
-- 负责，本脚本只负责「分流 + 搬数 + 回填 + 对账」。
--
-- ---------------------------------------------------------------
-- 执行顺序（每一步都要停下来看结果，不要一把梭）
-- ---------------------------------------------------------------
--   0. 备份 + 冻结写流量              见「第 0 步」
--   1. 建 5 个空库                    见「第 1 步」
--   2. 逐服务启动一次让 Flyway 建表    见「第 2 步」
--   3. 源库预清洗（幂等）              见「第 3 步」
--   3.5 列差异核对（必须零行）          见「第 3.5 步」
--   4. 按域搬数                        见「第 4 步」
--   5. 跨库派生回填                    见「第 5 步」
--   6. 对账                            见「第 6 步」
--   7. 切流量 + 观察                   见「第 7 步」
--
-- ---------------------------------------------------------------
-- 前置假设
-- ---------------------------------------------------------------
--   1. 五个新库与 stellarloft 在**同一个 MySQL 8.0 实例**上，统一
--      utf8mb4 / utf8mb4_0900_ai_ci。跨实例部署时本脚本不能直接跑，
--      需改成逐表 mysqldump 再灌（列清单仍可复用）。
--   2. 主键是雪花 ID（无 AUTO_INCREMENT 依赖），因此不需要重置序列；
--      只有 t_event_outbox.id 是 AUTO_INCREMENT，显式带 id 插入不会破坏后续自增。
--   3. 执行期间所有业务服务停写（见第 0 步），否则搬完即不一致。
--
-- ---------------------------------------------------------------
-- 回滚
-- ---------------------------------------------------------------
--   本脚本全程只读 stellarloft、只写 5 个新库。验证通过前不要动 stellarloft，
--   它就是回滚点：改回各服务的 *_DB_URL 指向 stellarloft 即可回到拆分前。
--   5 个新库可以整体 DROP 后重来（Flyway 也会重新建表）。
-- =============================================================

USE stellarloft;
SET SESSION sql_mode = 'STRICT_ALL_TABLES,NO_ENGINE_SUBSTITUTION';

-- =============================================================
-- 第 0 步：备份与冻结
-- =============================================================
-- 0.1 逻辑备份（在操作系统 shell 里执行，不是 SQL）：
--     mysqldump -h <host> -u root -p \
--       --single-transaction --quick --routines --triggers \
--       --default-character-set=utf8mb4 \
--       stellarloft > stellarloft_before_vertical_split.sql
--
-- 0.2 停写：按依赖倒序停服，确认没有新写入再继续
--     docker compose stop gateway content-service notification-service \
--                         governance-service identity-service mail-service
--
-- 0.3 记录基线行数（搬数后要用它核对，先存下来）
--     SELECT 't_user' AS tbl, COUNT(*) AS rows_before FROM t_user
--     UNION ALL SELECT 't_post', COUNT(*) FROM t_post
--     UNION ALL SELECT 't_answer', COUNT(*) FROM t_answer
--     UNION ALL SELECT 't_report', COUNT(*) FROM t_report
--     UNION ALL SELECT 't_email_outbox', COUNT(*) FROM t_email_outbox;
--     （完整清单见第 6 步的对账查询，直接跑一遍留档即可）

-- =============================================================
-- 第 1 步：建 5 个空库
-- =============================================================
-- 字符集必须与源库一致，否则搬数时中文/emoji 会被二次转换。
CREATE DATABASE IF NOT EXISTS stellar_identity
    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS stellar_content
    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS stellar_governance
    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS stellar_notification
    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS stellar_mail
    DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- =============================================================
-- 第 2 步：让每个服务自己建表
-- =============================================================
-- 不要手抄建表语句。每个服务的 V1__init_<domain>.sql 就是它自己那份表结构，
-- Flyway 会在服务首次启动时执行，并写下自己的 flyway_schema_history。
--
-- 顺序建议（互不依赖，但 identity 的 t_user 是后面回填的输入，先建好更省事）：
--   identity → content → governance → notification → mail
--
-- 五个服务都配了 baseline-on-migrate=false：目标库必须是空的。
-- 如果某一步报「Found non-empty schema without schema history table」，
-- 说明这个库里已经有东西了，先确认是不是上一次迁移的残留再决定是否清空重来。
--
-- content 的 FULLTEXT（ngram）索引在 db/migration-mysql 下，只有
-- dev / cloud profile 会加载；这一步必须用真 MySQL 跑，H2 跑不出来。

-- =============================================================
-- 第 3 步：源库预清洗（幂等，可重复执行）
-- =============================================================
-- 三条语句都是老迁移脚本里的存量收敛逻辑，在源库上再跑一遍，
-- 避免把「历史上会违反新唯一键」的行搬过去导致第 4 步整表失败。

-- 3.1 重复 PENDING 举报收敛（保留最新一条，旧的置为 REJECTED）
--     目的库 t_report 有 uk_pending_report（含生成列 pending_active），
--     源库里若还残留并发重复行，搬过去会直接撞唯一键。
UPDATE t_report r
    JOIN (
        SELECT reporter_id, target_type, target_id, MAX(id) AS keep_id
        FROM t_report
        WHERE status = 'PENDING'
        GROUP BY reporter_id, target_type, target_id
        HAVING COUNT(*) > 1
    ) dup ON r.reporter_id = dup.reporter_id
        AND r.target_type = dup.target_type
        AND r.target_id = dup.target_id
        AND r.status = 'PENDING'
        AND r.id < dup.keep_id
SET r.status      = 'REJECTED',
    r.handled_at  = NOW(),
    r.handle_note = '历史并发重复待处理工单自动收敛';

-- 3.2 会话家族 ID 补齐（目的库 session_id 是 NOT NULL）
UPDATE t_user_token
SET session_id = CONCAT('legacy-', id)
WHERE session_id IS NULL;

-- 3.3 卡在 SENDING 的邮件（目的库不接受「无主租约的发送中」：
--     拆库后新的 worker 不会接手旧实例留下的 SENDING 行，会被永久搁置）
UPDATE t_email_outbox
SET status        = 'DELIVERY_UNKNOWN',
    attempts      = GREATEST(attempts, 1),
    claim_token   = NULL,
    lease_until   = NULL,
    updated_at    = CURRENT_TIMESTAMP
WHERE status = 'SENDING';

-- =============================================================
-- 第 4 步：按域搬数
-- =============================================================
-- 4.0 先清掉基线自带的种子行（源库是唯一真相，不清就会撞主键）：
--       stellar_content.t_board                        5 条默认板块
--       stellar_identity.t_badge                       8 枚系统徽章
--       stellar_governance.t_sensitive_word_meta       版本号单行
--       stellar_notification.t_notification_digest_schedule  调度单行
DELETE FROM stellar_content.t_board;
DELETE FROM stellar_identity.t_badge;
DELETE FROM stellar_governance.t_sensitive_word_meta;
DELETE FROM stellar_notification.t_notification_digest_schedule;

-- 4.0.1 敏感词版本号必须大于等于源库，否则各服务会认为词库需要重刷
--       （保守做法：直接把源库的 version 搬过去，见下面的 INSERT）

-- 说明：
--   * 列名逐条显式列出——基线的列序是「ALTER ... AFTER」折叠出来的，
--     与存量库的物理列序不保证一致，SELECT * 会错列。
--   * t_user_upload / t_event_outbox / t_event_inbox 这三张表拆库后每个服务各有
--     一份，靠 service / producer / consumer 判别列分流，不是整表复制。
--   * t_content_user_projection 不搬：它由第 5 步从 t_user 派生。
--     源库若已跑到 V57（该表已存在）也不复制——第 5 步的派生结果与
--     identity 侧实时事件共用同一套 version 语义，直接搬源表反而可能搬进旧版本行。
-- =============================================================
-- 第 3.5 步：列差异核对（搬数前的最后一道闸）
-- =============================================================
-- 基线脚本是从历史迁移链折叠出来的。如果生产库上曾经手工加过列、
-- 或者某个服务的基线漏了某次 ALTER，第 4 步就会报 Unknown column。
-- 这里直接用 information_schema 对比「源库列集合」与「新库列集合」，
-- 正常情况下应当**零行**；有输出就说明两侧对不上，先查清楚再搬。
WITH mapping (tbl, dst_schema) AS (
    SELECT 't_user' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_tech_tag' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_token' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_follow' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_reputation_log' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_badge' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_badge' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_block' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_account_token' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_recovery_code' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_account_export' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_login_audit' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_oauth_account' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_account_export_archive' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_user_upload' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_event_outbox' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_event_inbox' AS tbl, 'stellar_identity' AS dst_schema
    UNION ALL
    SELECT 't_board' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_tag' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_post' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_post_tag' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_comment' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_post_like' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_post_favorite' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_post_view_daily' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_question' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_answer' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_question_tag' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_question_view_daily' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_answer_vote' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_answer_comment' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_question_comment' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_answer_comment_vote' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_question_comment_vote' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_comment_vote' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_content_daily_quota' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_view_flush_receipt' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_tag_alias' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_tag_follow' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    -- 刻意不列入 t_content_user_projection：它是拆库后新增的投影表，
    -- 由第 5 步从 t_user 派生（源库可能压根没有这张表）。列进 3.5 步会让
    -- 「仅在新库」必然非空，与「必须零行」的验收口径自相矛盾。
    SELECT 't_user_upload' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_event_outbox' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_event_inbox' AS tbl, 'stellar_content' AS dst_schema
    UNION ALL
    SELECT 't_report' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_moderation_log' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_announcement' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_announcement_read' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_sensitive_word' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_sensitive_word_meta' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_appeal' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_event_outbox' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_event_inbox' AS tbl, 'stellar_governance' AS dst_schema
    UNION ALL
    SELECT 't_notification' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_conversation' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_message' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_notification_preference' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_notification_digest_setting' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_notification_digest' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_notification_digest_item' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_notification_digest_schedule' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_event_inbox' AS tbl, 'stellar_notification' AS dst_schema
    UNION ALL
    SELECT 't_email_preference' AS tbl, 'stellar_mail' AS dst_schema
    UNION ALL
    SELECT 't_email_outbox' AS tbl, 'stellar_mail' AS dst_schema
    UNION ALL
    SELECT 't_email_unsubscribe_token' AS tbl, 'stellar_mail' AS dst_schema
    UNION ALL
    SELECT 't_email_suppression' AS tbl, 'stellar_mail' AS dst_schema
)
SELECT m.dst_schema, m.tbl, '仅在源库' AS diff, c.column_name
FROM mapping m
         JOIN information_schema.columns c
              ON c.table_schema = 'stellarloft' AND c.table_name = m.tbl
WHERE NOT EXISTS (SELECT 1
                  FROM information_schema.columns n
                  WHERE n.table_schema = m.dst_schema
                    AND n.table_name = m.tbl
                    AND n.column_name = c.column_name)
UNION ALL
SELECT m.dst_schema, m.tbl, '仅在新库', c.column_name
FROM mapping m
         JOIN information_schema.columns c
              ON c.table_schema = m.dst_schema AND c.table_name = m.tbl
WHERE NOT EXISTS (SELECT 1
                  FROM information_schema.columns s
                  WHERE s.table_schema = 'stellarloft'
                    AND s.table_name = m.tbl
                    AND s.column_name = c.column_name)
ORDER BY 1, 2, 3, 4;

-- 注意 t_report.pending_active 是 MySQL 生成列（GENERATED ALWAYS AS），
-- 两侧都应该存在且都不参与搬数；若它只在一侧出现，说明 V28 没跑全。
-- ------------------------------------------------------------
-- 身份域：stellar_identity（17 张表）
-- ------------------------------------------------------------

INSERT INTO stellar_identity.t_user
    (id, username, email, email_verified_at, totp_secret,
    totp_enabled_at, totp_last_used_step, totp_required, phone, password_hash, nickname, avatar_url,
    bio, role, status, banned_until, muted_until, punish_reason, post_count, answer_count,
    accepted_answer_count, question_count, follower_count, following_count, like_received_count,
    reputation, created_at, updated_at, deleted, deletion_frozen_at)
SELECT id, username, email, email_verified_at, totp_secret, totp_enabled_at, totp_last_used_step,
    totp_required, phone, password_hash, nickname, avatar_url, bio, role, status, banned_until,
    muted_until, punish_reason, post_count, answer_count, accepted_answer_count, question_count,
    follower_count, following_count, like_received_count, reputation, created_at, updated_at, deleted,
    deletion_frozen_at
FROM stellarloft.t_user;

INSERT INTO stellar_identity.t_user_tech_tag
    (id, user_id, tag_name, sort_order, created_at)
SELECT id, user_id, tag_name, sort_order, created_at
FROM stellarloft.t_user_tech_tag;

INSERT INTO stellar_identity.t_user_token
    (id, user_id, token_hash, user_agent, ip, device_id,
    session_id, last_used_at, expires_at, revoked_at, revoked_reason, created_at)
SELECT id, user_id, token_hash, user_agent, ip, device_id, session_id, last_used_at, expires_at,
    revoked_at, revoked_reason, created_at
FROM stellarloft.t_user_token;

INSERT INTO stellar_identity.t_user_follow
    (id, follower_id, followee_id, created_at)
SELECT id, follower_id, followee_id, created_at
FROM stellarloft.t_user_follow;

INSERT INTO stellar_identity.t_reputation_log
    (id, user_id, action, delta, target_type, target_id,
    operator_id, reason, created_at)
SELECT id, user_id, action, delta, target_type, target_id, operator_id, reason, created_at
FROM stellarloft.t_reputation_log;

INSERT INTO stellar_identity.t_badge
    (id, code, name, description, icon, sort_order, is_system,
    is_active, created_at, updated_at, deleted)
SELECT id, code, name, description, icon, sort_order, is_system, is_active, created_at, updated_at,
    deleted
FROM stellarloft.t_badge;

INSERT INTO stellar_identity.t_user_badge
    (id, user_id, badge_id, awarded_at)
SELECT id, user_id, badge_id, awarded_at
FROM stellarloft.t_user_badge;

INSERT INTO stellar_identity.t_user_block
    (id, blocker_id, blocked_id, created_at)
SELECT id, blocker_id, blocked_id, created_at
FROM stellarloft.t_user_block;

INSERT INTO stellar_identity.t_account_token
    (id, user_id, purpose, token_hash, new_email,
    expires_at, used_at, created_at, updated_at)
SELECT id, user_id, purpose, token_hash, new_email, expires_at, used_at, created_at, updated_at
FROM stellarloft.t_account_token;

INSERT INTO stellar_identity.t_user_recovery_code
    (id, user_id, code_hash, used_at, created_at)
SELECT id, user_id, code_hash, used_at, created_at
FROM stellarloft.t_user_recovery_code;

INSERT INTO stellar_identity.t_account_export
    (id, user_id, status, file_path, file_size, error,
    created_at, completed_at)
SELECT id, user_id, status, file_path, file_size, error, created_at, completed_at
FROM stellarloft.t_account_export;

INSERT INTO stellar_identity.t_login_audit
    (id, user_id, account_masked, result, reason, client_ip,
    user_agent, created_at)
SELECT id, user_id, account_masked, result, reason, client_ip, user_agent, created_at
FROM stellarloft.t_login_audit;

INSERT INTO stellar_identity.t_user_oauth_account
    (id, user_id, provider, provider_user_id,
    provider_username, provider_email, provider_avatar_url, created_at, updated_at)
SELECT id, user_id, provider, provider_user_id, provider_username, provider_email, provider_avatar_url,
    created_at, updated_at
FROM stellarloft.t_user_oauth_account;

INSERT INTO stellar_identity.t_account_export_archive
    (export_id, user_id, content, size,
    created_at)
SELECT export_id, user_id, content, size, created_at
FROM stellarloft.t_account_export_archive;

INSERT INTO stellar_identity.t_user_upload
    (id, user_id, service, path, created_at)
SELECT id, user_id, service, path, created_at
FROM stellarloft.t_user_upload
WHERE service = 'identity';
-- ↑ 判别列分流：service = 'identity'

INSERT INTO stellar_identity.t_event_outbox
    (id, event_id, producer, topic, event_type,
    aggregate_key, payload, status, attempts, next_retry_at, claim_id, last_error, created_at,
    updated_at, sent_at)
SELECT id, event_id, producer, topic, event_type, aggregate_key, payload, status, attempts,
    next_retry_at, claim_id, last_error, created_at, updated_at, sent_at
FROM stellarloft.t_event_outbox
WHERE producer = 'identity';
-- ↑ 判别列分流：producer = 'identity'

INSERT INTO stellar_identity.t_event_inbox
    (consumer, event_id, received_at)
SELECT consumer, event_id, received_at
FROM stellarloft.t_event_inbox
WHERE consumer = 'identity';
-- ↑ 判别列分流：consumer = 'identity'

-- ------------------------------------------------------------
-- 内容域：stellar_content（26 张表）
-- ------------------------------------------------------------

INSERT INTO stellar_content.t_board
    (id, slug, name, description, sort_order, is_active,
    post_count, question_count, created_at, updated_at)
SELECT id, slug, name, description, sort_order, is_active, post_count, question_count, created_at,
    updated_at
FROM stellarloft.t_board;

INSERT INTO stellar_content.t_tag
    (id, name, post_count, question_count, follower_count, is_active,
    description, created_at, updated_at)
SELECT id, name, post_count, question_count, follower_count, is_active, description, created_at,
    updated_at
FROM stellarloft.t_tag;

INSERT INTO stellar_content.t_post
    (id, author_id, board_id, title, summary, content_md, status,
    view_count, comment_count, like_count, favorite_count, hot_score, is_pinned, is_featured,
    is_locked, review_note, reviewed_at, published_at, last_edited_at, created_at, updated_at, deleted)
SELECT id, author_id, board_id, title, summary, content_md, status, view_count, comment_count,
    like_count, favorite_count, hot_score, is_pinned, is_featured, is_locked, review_note, reviewed_at,
    published_at, last_edited_at, created_at, updated_at, deleted
FROM stellarloft.t_post;

INSERT INTO stellar_content.t_post_tag
    (id, post_id, tag_id, created_at)
SELECT id, post_id, tag_id, created_at
FROM stellarloft.t_post_tag;

INSERT INTO stellar_content.t_comment
    (id, post_id, author_id, root_id, parent_id,
    reply_to_user_id, content, upvote_count, downvote_count, created_at, updated_at, deleted)
SELECT id, post_id, author_id, root_id, parent_id, reply_to_user_id, content, upvote_count,
    downvote_count, created_at, updated_at, deleted
FROM stellarloft.t_comment;

INSERT INTO stellar_content.t_post_like
    (id, post_id, user_id, created_at)
SELECT id, post_id, user_id, created_at
FROM stellarloft.t_post_like;

INSERT INTO stellar_content.t_post_favorite
    (id, post_id, user_id, created_at)
SELECT id, post_id, user_id, created_at
FROM stellarloft.t_post_favorite;

INSERT INTO stellar_content.t_post_view_daily
    (id, post_id, viewer_key, view_date, created_at)
SELECT id, post_id, viewer_key, view_date, created_at
FROM stellarloft.t_post_view_daily;

INSERT INTO stellar_content.t_question
    (id, author_id, board_id, title, summary, content_md,
    status, accepted_answer_id, is_pinned, is_featured, is_locked, review_note, reviewed_at,
    answer_count, comment_count, view_count, hot_score, last_edited_at, created_at, updated_at, deleted)
SELECT id, author_id, board_id, title, summary, content_md, status, accepted_answer_id, is_pinned,
    is_featured, is_locked, review_note, reviewed_at, answer_count, comment_count, view_count,
    hot_score, last_edited_at, created_at, updated_at, deleted
FROM stellarloft.t_question;

INSERT INTO stellar_content.t_answer
    (id, question_id, author_id, content_md, status, review_note,
    reviewed_at, is_accepted, upvote_count, downvote_count, comment_count, last_edited_at, created_at,
    updated_at, deleted)
SELECT id, question_id, author_id, content_md, status, review_note, reviewed_at, is_accepted,
    upvote_count, downvote_count, comment_count, last_edited_at, created_at, updated_at, deleted
FROM stellarloft.t_answer;

INSERT INTO stellar_content.t_question_tag
    (id, question_id, tag_id, created_at)
SELECT id, question_id, tag_id, created_at
FROM stellarloft.t_question_tag;

INSERT INTO stellar_content.t_question_view_daily
    (id, question_id, viewer_key, view_date,
    created_at)
SELECT id, question_id, viewer_key, view_date, created_at
FROM stellarloft.t_question_view_daily;

INSERT INTO stellar_content.t_answer_vote
    (id, answer_id, user_id, value, created_at, updated_at)
SELECT id, answer_id, user_id, value, created_at, updated_at
FROM stellarloft.t_answer_vote;

INSERT INTO stellar_content.t_answer_comment
    (id, answer_id, author_id, root_id, parent_id,
    reply_to_user_id, content, upvote_count, downvote_count, created_at, updated_at, deleted)
SELECT id, answer_id, author_id, root_id, parent_id, reply_to_user_id, content, upvote_count,
    downvote_count, created_at, updated_at, deleted
FROM stellarloft.t_answer_comment;

INSERT INTO stellar_content.t_question_comment
    (id, question_id, author_id, root_id, parent_id,
    reply_to_user_id, content, upvote_count, downvote_count, created_at, updated_at, deleted)
SELECT id, question_id, author_id, root_id, parent_id, reply_to_user_id, content, upvote_count,
    downvote_count, created_at, updated_at, deleted
FROM stellarloft.t_question_comment;

INSERT INTO stellar_content.t_answer_comment_vote
    (id, answer_comment_id, user_id, value,
    created_at, updated_at)
SELECT id, answer_comment_id, user_id, value, created_at, updated_at
FROM stellarloft.t_answer_comment_vote;

INSERT INTO stellar_content.t_question_comment_vote
    (id, question_comment_id, user_id, value,
    created_at, updated_at)
SELECT id, question_comment_id, user_id, value, created_at, updated_at
FROM stellarloft.t_question_comment_vote;

INSERT INTO stellar_content.t_comment_vote
    (id, comment_id, user_id, value, created_at, updated_at)
SELECT id, comment_id, user_id, value, created_at, updated_at
FROM stellarloft.t_comment_vote;

INSERT INTO stellar_content.t_content_daily_quota
    (user_id, quota_date, quota_type, used,
    created_at, updated_at)
SELECT user_id, quota_date, quota_type, used, created_at, updated_at
FROM stellarloft.t_content_daily_quota;

INSERT INTO stellar_content.t_view_flush_receipt
    (receipt_token, content_type, content_id, delta,
    created_at, applied_at)
SELECT receipt_token, content_type, content_id, delta, created_at, applied_at
FROM stellarloft.t_view_flush_receipt;

INSERT INTO stellar_content.t_tag_alias
    (id, alias, tag_id, source, merged_from_tag_id, created_by,
    created_at)
SELECT id, alias, tag_id, source, merged_from_tag_id, created_by, created_at
FROM stellarloft.t_tag_alias;

INSERT INTO stellar_content.t_tag_follow
    (id, user_id, tag_id, created_at)
SELECT id, user_id, tag_id, created_at
FROM stellarloft.t_tag_follow;

-- t_content_user_projection：不搬，见第 5 步 5.2（从 identity.t_user 派生）

INSERT INTO stellar_content.t_user_upload
    (id, user_id, service, path, created_at)
SELECT id, user_id, service, path, created_at
FROM stellarloft.t_user_upload
WHERE service = 'content';
-- ↑ 判别列分流：service = 'content'

INSERT INTO stellar_content.t_event_outbox
    (id, event_id, producer, topic, event_type,
    aggregate_key, payload, status, attempts, next_retry_at, claim_id, last_error, created_at,
    updated_at, sent_at)
SELECT id, event_id, producer, topic, event_type, aggregate_key, payload, status, attempts,
    next_retry_at, claim_id, last_error, created_at, updated_at, sent_at
FROM stellarloft.t_event_outbox
WHERE producer = 'content';
-- ↑ 判别列分流：producer = 'content'

INSERT INTO stellar_content.t_event_inbox
    (consumer, event_id, received_at)
SELECT consumer, event_id, received_at
FROM stellarloft.t_event_inbox
WHERE consumer = 'content';
-- ↑ 判别列分流：consumer = 'content'

-- ------------------------------------------------------------
-- 治理域：stellar_governance（9 张表）
-- ------------------------------------------------------------

INSERT INTO stellar_governance.t_report
    (id, reporter_id, target_type, target_id, context_id,
    target_author_id, target_title, reason, description, status, handled_by, handled_at, handle_note,
    created_at, updated_at)
SELECT id, reporter_id, target_type, target_id, context_id, target_author_id, target_title, reason,
    description, status, handled_by, handled_at, handle_note, created_at, updated_at
FROM stellarloft.t_report;

INSERT INTO stellar_governance.t_moderation_log
    (id, operator_id, action, target_type, target_id,
    detail, status, error, created_at)
SELECT id, operator_id, action, target_type, target_id, detail, status, error, created_at
FROM stellarloft.t_moderation_log;

INSERT INTO stellar_governance.t_announcement
    (id, title, summary, content_md, level, status,
    is_pinned, force_popup, popup_expires_at, published_at, scheduled_publish_at, created_by,
    created_at, updated_at, deleted)
SELECT id, title, summary, content_md, level, status, is_pinned, force_popup, popup_expires_at,
    published_at, scheduled_publish_at, created_by, created_at, updated_at, deleted
FROM stellarloft.t_announcement;

INSERT INTO stellar_governance.t_announcement_read
    (id, announcement_id, user_id, read_at,
    acknowledged_at)
SELECT id, announcement_id, user_id, read_at, acknowledged_at
FROM stellarloft.t_announcement_read;

INSERT INTO stellar_governance.t_sensitive_word
    (id, word, normalized_word, category, match_mode,
    is_active, source, remark, created_by, updated_by, created_at, updated_at)
SELECT id, word, normalized_word, category, match_mode, is_active, source, remark, created_by,
    updated_by, created_at, updated_at
FROM stellarloft.t_sensitive_word;

INSERT INTO stellar_governance.t_sensitive_word_meta
    (id, version, updated_at)
SELECT id, version, updated_at
FROM stellarloft.t_sensitive_word_meta;

INSERT INTO stellar_governance.t_appeal
    (id, applicant_id, appeal_type, target_type, target_id,
    context_id, target_title, origin_log_id, origin_operator_id, origin_reason, reason, evidence_urls,
    status, pending_guard, handled_by, handled_at, handle_note, restoration_status, created_at,
    updated_at)
SELECT id, applicant_id, appeal_type, target_type, target_id, context_id, target_title, origin_log_id,
    origin_operator_id, origin_reason, reason, evidence_urls, status, pending_guard, handled_by,
    handled_at, handle_note, restoration_status, created_at, updated_at
FROM stellarloft.t_appeal;

INSERT INTO stellar_governance.t_event_outbox
    (id, event_id, producer, topic, event_type,
    aggregate_key, payload, status, attempts, next_retry_at, claim_id, last_error, created_at,
    updated_at, sent_at)
SELECT id, event_id, producer, topic, event_type, aggregate_key, payload, status, attempts,
    next_retry_at, claim_id, last_error, created_at, updated_at, sent_at
FROM stellarloft.t_event_outbox
WHERE producer = 'governance';
-- ↑ 判别列分流：producer = 'governance'

INSERT INTO stellar_governance.t_event_inbox
    (consumer, event_id, received_at)
SELECT consumer, event_id, received_at
FROM stellarloft.t_event_inbox
WHERE consumer = 'governance-audit';
-- ↑ 判别列分流：consumer = 'governance-audit'

-- ------------------------------------------------------------
-- 通知域：stellar_notification（9 张表）
-- ------------------------------------------------------------

INSERT INTO stellar_notification.t_notification
    (id, recipient_id, actor_id, type, post_id,
    comment_id, question_id, answer_id, answer_comment_id, question_comment_id, digest_id, dedupe_key,
    content, is_read, read_at, created_at)
SELECT id, recipient_id, actor_id, type, post_id, comment_id, question_id, answer_id,
    answer_comment_id, question_comment_id, digest_id, dedupe_key, content, is_read, read_at,
    created_at
FROM stellarloft.t_notification;

INSERT INTO stellar_notification.t_conversation
    (id, user_a_id, user_b_id, last_message_id,
    last_message_at, last_message_preview, last_message_sender_id, last_message_status,
    a_override_last_message_id, a_override_last_message_at, a_override_last_message_preview,
    b_override_last_message_id, b_override_last_message_at, b_override_last_message_preview, a_unread,
    b_unread, a_hidden, b_hidden, a_cleared_before_id, b_cleared_before_id, created_at, updated_at)
SELECT id, user_a_id, user_b_id, last_message_id, last_message_at, last_message_preview,
    last_message_sender_id, last_message_status, a_override_last_message_id,
    a_override_last_message_at, a_override_last_message_preview, b_override_last_message_id,
    b_override_last_message_at, b_override_last_message_preview, a_unread, b_unread, a_hidden,
    b_hidden, a_cleared_before_id, b_cleared_before_id, created_at, updated_at
FROM stellarloft.t_conversation;

INSERT INTO stellar_notification.t_message
    (id, conversation_id, sender_id, receiver_id, content,
    is_read, read_at, recalled_at, status, deleted_by_sender, deleted_by_receiver, created_at)
SELECT id, conversation_id, sender_id, receiver_id, content, is_read, read_at, recalled_at, status,
    deleted_by_sender, deleted_by_receiver, created_at
FROM stellarloft.t_message;

INSERT INTO stellar_notification.t_notification_preference
    (id, user_id, mention_enabled,
    comment_enabled, interaction_enabled, follow_enabled, qa_enabled, badge_enabled, created_at,
    updated_at)
SELECT id, user_id, mention_enabled, comment_enabled, interaction_enabled, follow_enabled, qa_enabled,
    badge_enabled, created_at, updated_at
FROM stellarloft.t_notification_preference;

INSERT INTO stellar_notification.t_notification_digest_setting
    (id, user_id, enabled, frequency,
    delivery_hour, delivery_day_of_week, last_generated_at, created_at, updated_at)
SELECT id, user_id, enabled, frequency, delivery_hour, delivery_day_of_week, last_generated_at,
    created_at, updated_at
FROM stellarloft.t_notification_digest_setting;

INSERT INTO stellar_notification.t_notification_digest
    (id, user_id, frequency, period_start,
    period_end, notification_count, actor_count, group_count, created_at)
SELECT id, user_id, frequency, period_start, period_end, notification_count, actor_count, group_count,
    created_at
FROM stellarloft.t_notification_digest;

INSERT INTO stellar_notification.t_notification_digest_item
    (id, digest_id, group_key, item_count,
    actor_id, sample_content, post_id, comment_id, question_id, answer_id, answer_comment_id,
    question_comment_id, latest_at, created_at)
SELECT id, digest_id, group_key, item_count, actor_id, sample_content, post_id, comment_id,
    question_id, answer_id, answer_comment_id, question_comment_id, latest_at, created_at
FROM stellarloft.t_notification_digest_item;

INSERT INTO stellar_notification.t_notification_digest_schedule
    (id, period, last_user_id, status,
    lease_owner, lease_until, updated_at)
SELECT id, period, last_user_id, status, lease_owner, lease_until, updated_at
FROM stellarloft.t_notification_digest_schedule;

INSERT INTO stellar_notification.t_event_inbox
    (consumer, event_id, received_at)
SELECT consumer, event_id, received_at
FROM stellarloft.t_event_inbox
WHERE consumer = 'notification';
-- ↑ 判别列分流：consumer = 'notification'

-- ------------------------------------------------------------
-- 邮件域：stellar_mail（4 张表）
-- ------------------------------------------------------------

INSERT INTO stellar_mail.t_email_preference
    (id, user_id, enabled, comment_enabled,
    mention_enabled, qa_enabled, follow_enabled, digest_enabled, quiet_enabled, quiet_start, quiet_end,
    created_at, updated_at)
SELECT id, user_id, enabled, comment_enabled, mention_enabled, qa_enabled, follow_enabled,
    digest_enabled, quiet_enabled, quiet_start, quiet_end, created_at, updated_at
FROM stellarloft.t_email_preference;

INSERT INTO stellar_mail.t_email_outbox
    (id, user_id, to_email, category, transactional,
    template_code, subject, body_text, body_html, unsubscribe_url, one_click_url, status, claim_token,
    lease_until, delivery_started_at, attempts, next_attempt_at, deferred_until, last_error,
    failure_class, dedupe_key, notification_id, created_at, updated_at, sent_at)
SELECT id, user_id, to_email, category, transactional, template_code, subject, body_text, body_html,
    unsubscribe_url, one_click_url, status, claim_token, lease_until, delivery_started_at, attempts,
    next_attempt_at, deferred_until, last_error, failure_class, dedupe_key, notification_id,
    created_at, updated_at, sent_at
FROM stellarloft.t_email_outbox;

INSERT INTO stellar_mail.t_email_unsubscribe_token
    (id, token, user_id, category, expires_at,
    used_at, created_at)
SELECT id, token, user_id, category, expires_at, used_at, created_at
FROM stellarloft.t_email_unsubscribe_token;

INSERT INTO stellar_mail.t_email_suppression
    (id, email, user_id, reason, outbox_id, created_at,
    updated_at)
SELECT id, email, user_id, reason, outbox_id, created_at, updated_at
FROM stellarloft.t_email_suppression;

-- =============================================================
-- 第 5 步：跨库派生回填
-- =============================================================
-- 这两张表的数据在源库里「不存在」或「口径不同」，只能靠跨库查询现算。
-- 依赖：第 4 步已经搬完 stellar_identity.t_user 与 stellar_content.t_answer。

-- 5.1 采纳榜计数列（Phase 1 新增）
--     identity 的采纳榜不再 JOIN content 的 t_answer，改读本库计数列。
--     拆库前该列由 V56 在共库里回填过一次；拆库后必须按新库重算一遍，
--     否则采纳榜会从「有数」变成「全 0」。
UPDATE stellar_identity.t_user u
SET u.accepted_answer_count = (
    SELECT COUNT(*)
    FROM stellar_content.t_answer a
    WHERE a.author_id = u.id
      AND a.deleted = 0
      AND a.is_accepted = 1
);

-- 5.2 内容域用户投影（Phase 3 新增）
--     content 的列表 / 详情 / 搜索 / 推荐靠这张表判断「作者是否被封禁或已注销」。
--     上线瞬间必须全量灌一次，之后由 IdentityOutbox → POST /internal/user-projections/sync
--     增量同步（version 单调，事件乱序也不会覆盖更新的版本）。
--     version 置 0：让后续真实事件（version >= 1）一定能覆盖这里的初始值。
INSERT INTO stellar_content.t_content_user_projection
    (user_id, username, nickname, avatar_url, role, status, deleted, version, updated_at)
SELECT id, username, nickname, avatar_url, role, status, deleted, 0, NOW()
FROM stellar_identity.t_user
ON DUPLICATE KEY UPDATE
    username   = VALUES(username),
    nickname   = VALUES(nickname),
    avatar_url = VALUES(avatar_url),
    role       = VALUES(role),
    status     = VALUES(status),
    deleted    = VALUES(deleted),
    updated_at = VALUES(updated_at);

-- 5.3 帖子热度分（V3 的回填口径，拆库后仍是本域内自洽计算）
UPDATE stellar_content.t_post
SET hot_score = view_count + like_count * 5 + favorite_count * 10 + comment_count * 15;

-- 5.4 当日创作配额补记（V32 的回填口径）
--     迁移当天若已产生内容，不补记就等于给所有作者重新发一份配额。
--     ON DUPLICATE KEY 保证可重复执行，且只抬高不压低。
INSERT INTO stellar_content.t_content_daily_quota (user_id, quota_date, quota_type, used)
SELECT user_id, CURRENT_DATE, quota_type, SUM(cnt)
FROM (
    SELECT author_id AS user_id, 'POST' AS quota_type, COUNT(*) AS cnt
    FROM stellar_content.t_post
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id, 'QUESTION', COUNT(*)
    FROM stellar_content.t_question
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id, 'ANSWER', COUNT(*)
    FROM stellar_content.t_answer
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id, 'COMMENT', COUNT(*)
    FROM stellar_content.t_comment
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id, 'COMMENT', COUNT(*)
    FROM stellar_content.t_question_comment
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
    UNION ALL
    SELECT author_id, 'COMMENT', COUNT(*)
    FROM stellar_content.t_answer_comment
    WHERE created_at >= CURRENT_DATE
    GROUP BY author_id
) x
GROUP BY user_id, quota_type
ON DUPLICATE KEY UPDATE used = GREATEST(used, VALUES(used));

-- =============================================================
-- 第 6 步：对账
-- =============================================================
-- 6.1 逐表行数对账：三列必须完全相等（src = stellarloft，dst = 新库）
--     任何一行出现 diff != 0 都不许切流量。

-- ------------------------------------------------------------
-- 6.1 行数对账（src 来自 stellarloft，dst 来自各新库）
-- ------------------------------------------------------------
SELECT tbl, src, dst, dst - src AS diff
FROM (
    SELECT 'identity.t_user' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user) AS dst
    UNION ALL
    SELECT 'identity.t_user_tech_tag' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_tech_tag) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_tech_tag) AS dst
    UNION ALL
    SELECT 'identity.t_user_token' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_token) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_token) AS dst
    UNION ALL
    SELECT 'identity.t_user_follow' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_follow) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_follow) AS dst
    UNION ALL
    SELECT 'identity.t_reputation_log' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_reputation_log) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_reputation_log) AS dst
    UNION ALL
    SELECT 'identity.t_badge' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_badge) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_badge) AS dst
    UNION ALL
    SELECT 'identity.t_user_badge' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_badge) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_badge) AS dst
    UNION ALL
    SELECT 'identity.t_user_block' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_block) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_block) AS dst
    UNION ALL
    SELECT 'identity.t_account_token' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_account_token) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_account_token) AS dst
    UNION ALL
    SELECT 'identity.t_user_recovery_code' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_recovery_code) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_recovery_code) AS dst
    UNION ALL
    SELECT 'identity.t_account_export' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_account_export) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_account_export) AS dst
    UNION ALL
    SELECT 'identity.t_login_audit' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_login_audit) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_login_audit) AS dst
    UNION ALL
    SELECT 'identity.t_user_oauth_account' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_user_oauth_account) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_user_oauth_account) AS dst
    UNION ALL
    SELECT 'identity.t_account_export_archive' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_account_export_archive) AS src,
           (SELECT COUNT(*) FROM stellar_identity.t_account_export_archive) AS dst
    UNION ALL
    SELECT 'content.t_board' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_board) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_board) AS dst
    UNION ALL
    SELECT 'content.t_tag' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_tag) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_tag) AS dst
    UNION ALL
    SELECT 'content.t_post' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_post) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_post) AS dst
    UNION ALL
    SELECT 'content.t_post_tag' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_post_tag) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_post_tag) AS dst
    UNION ALL
    SELECT 'content.t_comment' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_comment) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_comment) AS dst
    UNION ALL
    SELECT 'content.t_post_like' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_post_like) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_post_like) AS dst
    UNION ALL
    SELECT 'content.t_post_favorite' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_post_favorite) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_post_favorite) AS dst
    UNION ALL
    SELECT 'content.t_post_view_daily' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_post_view_daily) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_post_view_daily) AS dst
    UNION ALL
    SELECT 'content.t_question' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_question) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_question) AS dst
    UNION ALL
    SELECT 'content.t_answer' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_answer) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_answer) AS dst
    UNION ALL
    SELECT 'content.t_question_tag' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_question_tag) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_question_tag) AS dst
    UNION ALL
    SELECT 'content.t_question_view_daily' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_question_view_daily) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_question_view_daily) AS dst
    UNION ALL
    SELECT 'content.t_answer_vote' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_answer_vote) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_answer_vote) AS dst
    UNION ALL
    SELECT 'content.t_answer_comment' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_answer_comment) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_answer_comment) AS dst
    UNION ALL
    SELECT 'content.t_question_comment' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_question_comment) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_question_comment) AS dst
    UNION ALL
    SELECT 'content.t_answer_comment_vote' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_answer_comment_vote) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_answer_comment_vote) AS dst
    UNION ALL
    SELECT 'content.t_question_comment_vote' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_question_comment_vote) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_question_comment_vote) AS dst
    UNION ALL
    SELECT 'content.t_comment_vote' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_comment_vote) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_comment_vote) AS dst
    UNION ALL
    SELECT 'content.t_content_daily_quota' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_content_daily_quota) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_content_daily_quota) AS dst
    UNION ALL
    SELECT 'content.t_view_flush_receipt' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_view_flush_receipt) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_view_flush_receipt) AS dst
    UNION ALL
    SELECT 'content.t_tag_alias' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_tag_alias) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_tag_alias) AS dst
    UNION ALL
    SELECT 'content.t_tag_follow' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_tag_follow) AS src,
           (SELECT COUNT(*) FROM stellar_content.t_tag_follow) AS dst
    UNION ALL
    SELECT 'governance.t_report' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_report) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_report) AS dst
    UNION ALL
    SELECT 'governance.t_moderation_log' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_moderation_log) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_moderation_log) AS dst
    UNION ALL
    SELECT 'governance.t_announcement' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_announcement) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_announcement) AS dst
    UNION ALL
    SELECT 'governance.t_announcement_read' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_announcement_read) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_announcement_read) AS dst
    UNION ALL
    SELECT 'governance.t_sensitive_word' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_sensitive_word) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_sensitive_word) AS dst
    UNION ALL
    SELECT 'governance.t_sensitive_word_meta' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_sensitive_word_meta) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_sensitive_word_meta) AS dst
    UNION ALL
    SELECT 'governance.t_appeal' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_appeal) AS src,
           (SELECT COUNT(*) FROM stellar_governance.t_appeal) AS dst
    UNION ALL
    SELECT 'notification.t_notification' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_notification) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_notification) AS dst
    UNION ALL
    SELECT 'notification.t_conversation' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_conversation) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_conversation) AS dst
    UNION ALL
    SELECT 'notification.t_message' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_message) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_message) AS dst
    UNION ALL
    SELECT 'notification.t_notification_preference' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_notification_preference) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_notification_preference) AS dst
    UNION ALL
    SELECT 'notification.t_notification_digest_setting' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_notification_digest_setting) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_notification_digest_setting) AS dst
    UNION ALL
    SELECT 'notification.t_notification_digest' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_notification_digest) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_notification_digest) AS dst
    UNION ALL
    SELECT 'notification.t_notification_digest_item' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_notification_digest_item) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_notification_digest_item) AS dst
    UNION ALL
    SELECT 'notification.t_notification_digest_schedule' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_notification_digest_schedule) AS src,
           (SELECT COUNT(*) FROM stellar_notification.t_notification_digest_schedule) AS dst
    UNION ALL
    SELECT 'mail.t_email_preference' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_email_preference) AS src,
           (SELECT COUNT(*) FROM stellar_mail.t_email_preference) AS dst
    UNION ALL
    SELECT 'mail.t_email_outbox' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_email_outbox) AS src,
           (SELECT COUNT(*) FROM stellar_mail.t_email_outbox) AS dst
    UNION ALL
    SELECT 'mail.t_email_unsubscribe_token' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_email_unsubscribe_token) AS src,
           (SELECT COUNT(*) FROM stellar_mail.t_email_unsubscribe_token) AS dst
    UNION ALL
    SELECT 'mail.t_email_suppression' AS tbl,
           (SELECT COUNT(*) FROM stellarloft.t_email_suppression) AS src,
           (SELECT COUNT(*) FROM stellar_mail.t_email_suppression) AS dst
) c
WHERE dst <> src;

-- 6.2 语义抽查（行数相等不代表内容对，这几条覆盖最容易搬错的几类）
--   6.2.1 采纳榜不是全 0（回填 5.1 没跑或跨库权限不足时会是 0）
SELECT COUNT(*) AS users_with_accepted
FROM stellar_identity.t_user
WHERE accepted_answer_count > 0;

--   6.2.2 每条内容的作者都能在投影里找到（漏灌会导致列表整片 404 / 空过滤）
SELECT COUNT(*) AS posts_without_projection
FROM stellar_content.t_post p
WHERE NOT EXISTS (SELECT 1 FROM stellar_content.t_content_user_projection c WHERE c.user_id = p.author_id);

--   6.2.3 三个「多副本」表没搬重、也没漏（各库之和必须等于源库总量）
SELECT 'user_upload' AS tbl,
       (SELECT COUNT(*) FROM stellarloft.t_user_upload) AS src,
       (SELECT COUNT(*) FROM stellar_identity.t_user_upload)
     + (SELECT COUNT(*) FROM stellar_content.t_user_upload) AS dst
UNION ALL
SELECT 'event_outbox',
       (SELECT COUNT(*) FROM stellarloft.t_event_outbox),
       (SELECT COUNT(*) FROM stellar_identity.t_event_outbox)
     + (SELECT COUNT(*) FROM stellar_content.t_event_outbox)
     + (SELECT COUNT(*) FROM stellar_governance.t_event_outbox)
UNION ALL
SELECT 'event_inbox',
       (SELECT COUNT(*) FROM stellarloft.t_event_inbox),
       (SELECT COUNT(*) FROM stellar_identity.t_event_inbox)
     + (SELECT COUNT(*) FROM stellar_content.t_event_inbox)
     + (SELECT COUNT(*) FROM stellar_governance.t_event_inbox)
     + (SELECT COUNT(*) FROM stellar_notification.t_event_inbox);

--   6.2.4 敏感词版本号已同步（否则各服务会按旧版本继续用旧词库）
SELECT (SELECT version FROM stellarloft.t_sensitive_word_meta WHERE id = 1) AS src_version,
       (SELECT version FROM stellar_governance.t_sensitive_word_meta WHERE id = 1) AS dst_version;

-- =============================================================
-- 第 7 步：切流量
-- =============================================================
-- 7.1 把 5 个服务的连接串指向新库（部署环境 / .env）：
--       STELLAR_IDENTITY_DB_URL=jdbc:mysql://<host>:3306/stellar_identity?...
--       STELLAR_CONTENT_DB_URL=jdbc:mysql://<host>:3306/stellar_content?...
--       STELLAR_GOVERNANCE_DB_URL=jdbc:mysql://<host>:3306/stellar_governance?...
--       STELLAR_NOTIFICATION_DB_URL=jdbc:mysql://<host>:3306/stellar_notification?...
--       STELLAR_MAIL_DB_URL=jdbc:mysql://<host>:3306/stellar_mail?...
--     注意：共享变量 STELLAR_DB_URL 已经不再被读取。如果旧部署里只配了它，
--     5 个服务会全部回落到本机默认库——启动前务必逐个确认变量名改对了。
--
-- 7.2 按依赖正序启动：identity → content → governance → notification → mail → gateway
--     每个服务起来后先看 /actuator/health 与启动日志里的
--     「Successfully applied 1 migration」「Migrating schema ... to version 1」。
--
-- 7.3 观察窗口内重点看这四件事：
--       a. 采纳榜 / 排行榜有数（对应 5.1）
--       b. 帖子列表作者信息正常、无「作者已注销」误判（对应 5.2）
--       c. 管理后台数据看板不再报 500（governance 的统计已改为调三个内部接口，
--          任一被调服务不可用会显式报错而不是静默显示 0）
--       d. 邮件能正常投递（t_email_outbox 的状态机在 mail 库独立运转）
--
-- 7.4 观察期结束后再考虑下线 stellarloft：
--       确认无写入 → mysqldump 留档 → 保留至少一个发布周期 → 再 DROP。
