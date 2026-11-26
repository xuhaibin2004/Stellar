package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.entity.NotificationDigestSetting;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface NotificationDigestSettingMapper extends BaseMapper<NotificationDigestSetting> {

    /**
     * 到期用户：小时 / 星期匹配 + 本小时尚未生成；afterUserId 做游标分页。
     *
     * <p>「每天 / 每周最多一次」由 delivery_hour + delivery_day_of_week 的槽位条件保证，
     * last_generated_at 只负责「本小时不重复跑」——不要写成「近 7 天未生成」，
     * 否则用户从 DAILY 切 WEEKLY 时会被昨天的 last_generated_at 挡住，最多延迟 6 天才出第一份周报。
     *
     * <p>这是 MyBatis script 文本块，SQL 里的小于号使用实体转义。
     */
    @Select("""
            <script>
            SELECT user_id
            FROM t_notification_digest_setting
            WHERE enabled = 1
              AND delivery_hour = #{hour}
              AND (frequency = 'DAILY' OR delivery_day_of_week = #{dayOfWeek})
              AND user_id &gt; #{afterUserId}
              AND (last_generated_at IS NULL OR last_generated_at &lt; #{slotStart})
            <if test="excludedUserIds != null and !excludedUserIds.isEmpty()">
              AND user_id NOT IN
              <foreach collection="excludedUserIds" item="excludedUserId" open="(" separator="," close=")">#{excludedUserId}</foreach>
            </if>
            ORDER BY user_id
            LIMIT #{limit}
            </script>
            """)
    List<Long> findDueUserIds(@Param("hour") int hour,
                              @Param("dayOfWeek") int dayOfWeek,
                              @Param("slotStart") LocalDateTime slotStart,
                              @Param("afterUserId") long afterUserId,
                              @Param("limit") int limit,
                              @Param("excludedUserIds") Collection<Long> excludedUserIds);

    /** 当前游标后的待处理候选数；只产生无标签聚合值，不把 user_id 放入指标标签。 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_notification_digest_setting
            WHERE enabled = 1
              AND delivery_hour = #{hour}
              AND (frequency = 'DAILY' OR delivery_day_of_week = #{dayOfWeek})
              AND user_id &gt; #{afterUserId}
              AND (last_generated_at IS NULL OR last_generated_at &lt; #{slotStart})
            <if test="excludedUserIds != null and !excludedUserIds.isEmpty()">
              AND user_id NOT IN
              <foreach collection="excludedUserIds" item="excludedUserId" open="(" separator="," close=")">#{excludedUserId}</foreach>
            </if>
            </script>
            """)
    long countDueUserIds(@Param("hour") int hour,
                         @Param("dayOfWeek") int dayOfWeek,
                         @Param("slotStart") LocalDateTime slotStart,
                         @Param("afterUserId") long afterUserId,
                         @Param("excludedUserIds") Collection<Long> excludedUserIds);

    /** 条件抢占：只有「本小时还没生成」才能推进 last_generated_at；返回 0 表示别的实例已抢到。 */
    @Update("""
            UPDATE t_notification_digest_setting
            SET last_generated_at = #{now}
            WHERE user_id = #{userId}
              AND enabled = 1
              AND (last_generated_at IS NULL OR last_generated_at < #{slotStart})
            """)
    int claim(@Param("userId") Long userId,
              @Param("now") LocalDateTime now,
              @Param("slotStart") LocalDateTime slotStart);
}