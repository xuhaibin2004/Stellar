-- =============================================================
-- V7：激励与成长（声望账本 + 徽章定义与用户徽章）
-- 约定与 V1–V6 一致：表名 t_ 前缀 + 单数蛇形；主键 BIGINT 雪花 ID；
--       utf8mb4_0900_ai_ci；DATETIME 默认值由数据库维护；InnoDB。
-- 只增不改：V1–V6 已执行脚本不动，本脚本只做「加列 + 加表 + 种子」。
-- 历史数据无需回填：reputation 默认 0 即正确历史值（互动声望从本轮起才累积）；
--       t_reputation_log 只增不改，SUM(delta) 必须等于 t_user.reputation。
-- 本脚本不写入任何用户数据或演示徽章记录。
-- =============================================================

-- -------------------------------------------------------------
-- 1) 用户声望列
--    等级（L1–L6）由本列在读取时实时计算，不落库（避免冗余列漂移）。
-- -------------------------------------------------------------
ALTER TABLE t_user
    ADD COLUMN reputation INT NOT NULL DEFAULT 0
        COMMENT '声望值：互动获得与管理处置扣减的累计，下限 0（等级由本列实时计算，不落库）'
        AFTER like_received_count;

-- -------------------------------------------------------------
-- 2) 声望明细账本（只增不改）
--    每次声望实际变更（受 0 下限截断后）都写一行；applied=0 不写行。
--    硬不变量：任意用户 SUM(delta) == t_user.reputation。
-- -------------------------------------------------------------
CREATE TABLE t_reputation_log
(
    id          BIGINT      NOT NULL COMMENT '雪花 ID',
    user_id     BIGINT      NOT NULL COMMENT '声望归属用户 ID',
    action      VARCHAR(32) NOT NULL COMMENT '见 ReputationAction 枚举',
    delta       INT         NOT NULL COMMENT '实际变更值（受 0 下限截断后；为 0 时不写行）',
    target_type VARCHAR(16) NULL COMMENT 'POST / QUESTION / ANSWER；无目标时为 NULL',
    target_id   BIGINT      NULL COMMENT '目标内容 ID（前端据此跳转）',
    created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
    PRIMARY KEY (id),
    KEY idx_user_created (user_id, created_at) COMMENT '个人声望明细（时间倒序）',
    KEY idx_created (created_at) COMMENT '全局审计/清理预留'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='声望明细（只增不改，SUM(delta) 必须等于 t_user.reputation）';

-- -------------------------------------------------------------
-- 3) 徽章定义（8 个固定小 ID 种子，便于前端与种子维护）
-- -------------------------------------------------------------
CREATE TABLE t_badge
(
    id          BIGINT      NOT NULL COMMENT '固定小 ID（1-8），便于前端与种子维护',
    code        VARCHAR(32) NOT NULL COMMENT '程序判定用唯一编码',
    name        VARCHAR(32) NOT NULL COMMENT '展示名',
    description VARCHAR(200) NOT NULL COMMENT '获得条件说明',
    icon        VARCHAR(16) NOT NULL COMMENT '图标字符（emoji）',
    sort_order  INT         NOT NULL DEFAULT 0 COMMENT '升序展示',
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='徽章定义';

-- -------------------------------------------------------------
-- 4) 用户徽章（只增不撤）
--    唯一键 uk_user_badge 是并发授予幂等的最后一道防线。
-- -------------------------------------------------------------
CREATE TABLE t_user_badge
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT   NOT NULL COMMENT '用户 ID',
    badge_id   BIGINT   NOT NULL COMMENT '徽章 ID（t_badge.id）',
    awarded_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '授予时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_badge (user_id, badge_id) COMMENT '同一徽章只授予一次',
    KEY idx_badge (badge_id) COMMENT '按徽章统计获得人数'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户徽章（只增不撤）';

-- -------------------------------------------------------------
-- 5) 徽章种子（8 个，固定 ID）
-- -------------------------------------------------------------
INSERT INTO t_badge (id, code, name, description, icon, sort_order)
VALUES (1, 'FIRST_POST', '初来乍到', '发布第一篇帖子', '🌱', 10),
       (2, 'FIRST_QUESTION', '好学善问', '提出第一个问题', '❓', 20),
       (3, 'FIRST_ANSWER', '乐于助人', '写下第一个回答', '🤝', 30),
       (4, 'FIRST_ACCEPTED', '被认可', '回答首次被采纳', '✅', 40),
       (5, 'POSTS_10', '笔耕不辍', '累计发布 10 篇帖子', '✍️', 50),
       (6, 'ANSWERS_10', '答疑十问', '累计回答 10 个问题', '💬', 60),
       (7, 'FOLLOWERS_10', '小有名气', '粉丝达到 10 人', '🌟', 70),
       (8, 'REPUTATION_500', '声名鹊起', '声望达到 500', '🏆', 80);
