-- =============================================================
-- V56：用户「被采纳回答数」列（采纳榜解耦）
--
-- 背景：identity-service 的采纳榜原先直接 JOIN content 域的 t_answer，
-- 物理拆库后必然缺表。改为与 post_count / answer_count / question_count
-- 完全同构的本地计数列，由 content-service 采纳链路经 Outbox 异步同步。
--
-- 索引 idx_user_accepted_leaderboard 供采纳榜
-- 「deleted / status 过滤 + accepted_answer_count 倒序 + id 升序」使用；
-- 与仓库既有约定一致，不在索引里写 DESC（MySQL 8 与 H2 都有兼容差异）。
-- =============================================================

ALTER TABLE t_user
    ADD COLUMN accepted_answer_count INT NOT NULL DEFAULT 0
        COMMENT '被采纳回答数（内容域轮次维护）' AFTER answer_count;

CREATE INDEX idx_user_accepted_leaderboard
    ON t_user (deleted, status, accepted_answer_count, id);

-- 存量回填：过渡期 5 服务共库时 t_answer 与 t_user 同库，可直接聚合；
-- 物理拆库后由 docs/migration/vertical_split_data_migration.sql 承担同样的回填。
UPDATE t_user u
SET u.accepted_answer_count = (
    SELECT COUNT(*)
    FROM t_answer a
    WHERE a.author_id = u.id
      AND a.deleted = 0
      AND a.is_accepted = 1
);
