package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.NotificationDigest;
import com.stellarloft.notification.support.DigestGroupRow;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

public interface NotificationDigestMapper extends BaseMapper<NotificationDigest> {

    /**
     * 窗口内未读通知按「原始 type」聚合：
     * item_count = 该类型条数；样本列 / 跳转列取该类型最新一条（created_at DESC, id DESC）。
     * 显式排除 DIGEST，避免「摘要的摘要」。
     */
    @Select("""
            SELECT type,
                   item_count,
                   actor_id,
                   content,
                   post_id,
                   comment_id,
                   question_id,
                   answer_id,
                   answer_comment_id,
                   question_comment_id,
                   latest_at
            FROM (
                SELECT type,
                       COUNT(*) OVER (PARTITION BY type) AS item_count,
                       actor_id,
                       content,
                       post_id,
                       comment_id,
                       question_id,
                       answer_id,
                       answer_comment_id,
                       question_comment_id,
                       created_at AS latest_at,
                       ROW_NUMBER() OVER (PARTITION BY type ORDER BY created_at DESC, id DESC) AS rn
                FROM t_notification
                WHERE recipient_id = #{userId}
                  AND is_read = 0
                  AND type <> 'DIGEST'
                  AND created_at >= #{start}
                  AND created_at < #{end}
            ) t
            WHERE rn = 1
            ORDER BY item_count DESC, type ASC
            """)
    List<DigestGroupRow> aggregateGroups(@Param("userId") Long userId,
                                         @Param("start") LocalDateTime start,
                                         @Param("end") LocalDateTime end);

    /** 窗口内不同触发者数；actor_id 为 NULL 的系统通知不计入 COUNT(DISTINCT) */
    @Select("""
            SELECT COUNT(DISTINCT actor_id)
            FROM t_notification
            WHERE recipient_id = #{userId}
              AND is_read = 0
              AND type <> 'DIGEST'
              AND created_at >= #{start}
              AND created_at < #{end}
            """)
    long countActors(@Param("userId") Long userId,
                     @Param("start") LocalDateTime start,
                     @Param("end") LocalDateTime end);

    /** 上一份摘要（不区分频率）：用于把窗口起点推到上一份的 periodEnd，避免重复统计 */
    @Select("""
            SELECT *
            FROM t_notification_digest
            WHERE user_id = #{userId}
            ORDER BY period_end DESC, id DESC
            LIMIT 1
            """)
    NotificationDigest findLatestByUser(@Param("userId") Long userId);

    /** 并发撞 uk_user_period 后的当前读；必须在事务内调用 */
    @Select("""
            SELECT *
            FROM t_notification_digest
            WHERE user_id = #{userId}
              AND period_end = #{periodEnd}
            FOR UPDATE
            """)
    NotificationDigest lockByUserAndPeriodEnd(@Param("userId") Long userId,
                                              @Param("periodEnd") LocalDateTime periodEnd);
}