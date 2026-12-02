package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.notification.converter.NotificationDigestScheduleConverter;
import com.stellarloft.notification.entity.NotificationDigestSchedule;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

public interface NotificationDigestScheduleMapper extends BaseMapper<NotificationDigestSchedule> {

    @Select("""
            SELECT id, period, last_user_id, status, lease_owner, lease_until, updated_at
            FROM t_notification_digest_schedule
            WHERE id = 1
            """)
    NotificationDigestScheduleRow selectRow();

    /** Row 的状态校验与实体转换只保留在此入口，避免调度器直接解释 DB 字符串。 */
    default NotificationDigestSchedule selectSchedule() {
        return NotificationDigestScheduleConverter.toEntity(selectRow());
    }

    @Update("""
            UPDATE t_notification_digest_schedule
            SET last_user_id = CASE WHEN period = #{period} THEN last_user_id ELSE 0 END,
                period = #{period},
                status = 'RUNNING',
                lease_owner = #{owner},
                lease_until = #{leaseUntil},
                updated_at = #{now}
            WHERE id = 1
              AND (period IS NULL OR period <> #{period} OR status <> 'DONE')
              AND (status <> 'RUNNING' OR lease_until IS NULL OR lease_until < #{now})
            """)
    int claimLease(@Param("period") LocalDateTime period,
                   @Param("owner") String owner,
                   @Param("leaseUntil") LocalDateTime leaseUntil,
                   @Param("now") LocalDateTime now);

    @Update("""
            UPDATE t_notification_digest_schedule
            SET status = 'IDLE', lease_owner = NULL, lease_until = NULL, updated_at = #{now}
            WHERE id = 1 AND period = #{period} AND status = 'RUNNING'
              AND lease_owner = #{owner} AND lease_until >= #{now}
            """)
    int yieldLease(@Param("period") LocalDateTime period, @Param("owner") String owner,
                   @Param("now") LocalDateTime now);

    /** 当前持有者续租；过期、被抢占或状态变化均返回 0。 */
    @Update("""
            UPDATE t_notification_digest_schedule
            SET lease_until = #{leaseUntil},
                updated_at = #{now}
            WHERE id = 1
              AND period = #{period}
              AND status = 'RUNNING'
              AND lease_owner = #{owner}
              AND lease_until >= #{now}
            """)
    int renewLease(@Param("period") LocalDateTime period,
                   @Param("owner") String owner,
                   @Param("leaseUntil") LocalDateTime leaseUntil,
                   @Param("now") LocalDateTime now);

    @Update("""
            UPDATE t_notification_digest_schedule
            SET last_user_id = #{userId},
                lease_until = #{leaseUntil},
                updated_at = #{now}
            WHERE id = 1
              AND period = #{period}
              AND status = 'RUNNING'
              AND lease_owner = #{owner}
              AND lease_until >= #{now}
            """)
    int advanceCursor(@Param("period") LocalDateTime period,
                      @Param("owner") String owner,
                      @Param("userId") long userId,
                      @Param("leaseUntil") LocalDateTime leaseUntil,
                      @Param("now") LocalDateTime now);

    @Update("""
            UPDATE t_notification_digest_schedule
            SET status = 'DONE',
                lease_owner = NULL,
                lease_until = NULL,
                updated_at = #{now}
            WHERE id = 1
              AND period = #{period}
              AND status = 'RUNNING'
              AND lease_owner = #{owner}
              AND lease_until >= #{now}
            """)
    int finish(@Param("period") LocalDateTime period,
               @Param("owner") String owner,
               @Param("now") LocalDateTime now);
}
