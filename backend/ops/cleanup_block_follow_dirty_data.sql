-- =============================================================
-- 存量「拉黑 ∩ 关注」脏数据清理脚本
--
-- 背景：全局屏蔽上线前可能存在同一条 t_user_follow 关系同时命中
--       t_user_block（任一方向）的历史数据。写路径已保证不再新增，
--       但历史行仍会让双方通过关注流看到彼此动态，需要人工清洗。
--
-- 重要：
--   1. 本脚本不进入 Flyway，避免启动期对大表长时间持锁。
--   2. 请在业务低峰期、确认备份后执行；建议先用只读账号跑第 1 步预览。
--   3. 使用 mysql 命令行执行（依赖 DELIMITER 定义存储过程）：
--        mysql -h <host> -u <user> -p <database> < cleanup_block_follow_dirty_data.sql
--   4. 脚本会创建临时表记录受影响用户 ID，并在同一会话内完成删除与计数重算；
--      请勿中途断开连接，否则临时表丢失，需要重新执行第 1、2 步。
-- =============================================================

-- -------------------------------------------------------------
-- 1) 排查预览：既是拉黑关系又互关的行
--    先记录 f.id 与受影响用户 ID 集合，便于后续对账与回滚定位。
-- -------------------------------------------------------------

-- 1.1 明细预览（按需调整 LIMIT / 翻页）
SELECT f.id,
       f.follower_id,
       f.followee_id,
       f.created_at
FROM t_user_follow f
WHERE EXISTS (SELECT 1
              FROM t_user_block b
              WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                 OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id))
ORDER BY f.id
LIMIT 1000;

-- 1.2 受影响行数统计
SELECT COUNT(*) AS dirty_follow_rows
FROM t_user_follow f
WHERE EXISTS (SELECT 1
              FROM t_user_block b
              WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                 OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id));

-- 1.3 受影响用户数统计（关注方与被关注方取并集）
SELECT COUNT(*) AS affected_users
FROM (SELECT f.follower_id AS user_id
      FROM t_user_follow f
      WHERE EXISTS (SELECT 1
                    FROM t_user_block b
                    WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                       OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id))
      UNION
      SELECT f.followee_id AS user_id
      FROM t_user_follow f
      WHERE EXISTS (SELECT 1
                    FROM t_user_block b
                    WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                       OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id))) t;

-- -------------------------------------------------------------
-- 2) 记录受影响用户 ID 集合（删除前必须先落临时表）
-- -------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS tmp_block_follow_affected_users;

CREATE TEMPORARY TABLE tmp_block_follow_affected_users (
    user_id BIGINT NOT NULL PRIMARY KEY
) ENGINE = InnoDB;

INSERT IGNORE INTO tmp_block_follow_affected_users (user_id)
SELECT f.follower_id
FROM t_user_follow f
WHERE EXISTS (SELECT 1
              FROM t_user_block b
              WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                 OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id))
UNION
SELECT f.followee_id
FROM t_user_follow f
WHERE EXISTS (SELECT 1
              FROM t_user_block b
              WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                 OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id));

-- -------------------------------------------------------------
-- 3) 分批删除
--    MySQL 8.0 不支持 DELETE ... JOIN ... LIMIT，使用单表 DELETE + EXISTS，
--    每批 1000 行，循环至 ROW_COUNT() = 0。
-- -------------------------------------------------------------
DROP PROCEDURE IF EXISTS sp_cleanup_block_follow_dirty;

DELIMITER $$

CREATE PROCEDURE sp_cleanup_block_follow_dirty()
BEGIN
    DECLARE deleted_rows INT DEFAULT 1;

    WHILE deleted_rows > 0 DO
        DELETE FROM t_user_follow
        WHERE EXISTS (SELECT 1
                      FROM t_user_block b
                      WHERE (b.blocker_id = t_user_follow.follower_id
                             AND b.blocked_id = t_user_follow.followee_id)
                         OR (b.blocker_id = t_user_follow.followee_id
                             AND b.blocked_id = t_user_follow.follower_id))
        LIMIT 1000;

        SET deleted_rows = ROW_COUNT();
        SELECT deleted_rows AS deleted_in_batch;
    END WHILE;
END$$

DELIMITER ;

CALL sp_cleanup_block_follow_dirty();

DROP PROCEDURE IF EXISTS sp_cleanup_block_follow_dirty;

-- -------------------------------------------------------------
-- 4) 重算受影响用户的粉丝数 / 关注数
--    只更新第 2 步记录的用户集合，避免全表 UPDATE 长时间持锁。
-- -------------------------------------------------------------
UPDATE t_user u
    JOIN tmp_block_follow_affected_users a ON a.user_id = u.id
SET u.follower_count  = (SELECT COUNT(*)
                         FROM t_user_follow f
                         WHERE f.followee_id = u.id),
    u.following_count = (SELECT COUNT(*)
                         FROM t_user_follow f
                         WHERE f.follower_id = u.id);

-- 4.1 可选：全量重算（数据量大时建议按 id 分段，避免一次性锁全表）
-- UPDATE t_user u SET
--     u.follower_count  = (SELECT COUNT(*) FROM t_user_follow f WHERE f.followee_id = u.id),
--     u.following_count = (SELECT COUNT(*) FROM t_user_follow f WHERE f.follower_id = u.id);

-- 4.2 可选：分段重算（示例：每段 10000 个用户）
-- UPDATE t_user u SET
--     u.follower_count  = (SELECT COUNT(*) FROM t_user_follow f WHERE f.followee_id = u.id),
--     u.following_count = (SELECT COUNT(*) FROM t_user_follow f WHERE f.follower_id = u.id)
-- WHERE u.id >= <startId> AND u.id < <endId>;

-- -------------------------------------------------------------
-- 5) 校验：脏数据应为 0，且计数与真实行数一致
-- -------------------------------------------------------------
SELECT COUNT(*) AS remaining_dirty_follow_rows
FROM t_user_follow f
WHERE EXISTS (SELECT 1
              FROM t_user_block b
              WHERE (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
                 OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id));

SELECT COUNT(*) AS mismatched_users
FROM t_user u
    JOIN tmp_block_follow_affected_users a ON a.user_id = u.id
WHERE u.follower_count <> (SELECT COUNT(*) FROM t_user_follow f WHERE f.followee_id = u.id)
   OR u.following_count <> (SELECT COUNT(*) FROM t_user_follow f WHERE f.follower_id = u.id);

DROP TEMPORARY TABLE IF EXISTS tmp_block_follow_affected_users;

-- -------------------------------------------------------------
-- 6) 缓存说明
--    UserSnapshotCache 使用以下 Redis 键，TTL 5–10 分钟：
--      cache:user:followees:{userId}
--      cache:user:snapshot:{userId}
--      cache:user:brief:{userId}
--    计数重算后如需立即生效，可按受影响用户清理对应键：
--      redis-cli DEL cache:user:followees:{userId} \
--                    cache:user:snapshot:{userId} \
--                    cache:user:brief:{userId}
--    否则等待 TTL 自然过期即可。
-- -------------------------------------------------------------
